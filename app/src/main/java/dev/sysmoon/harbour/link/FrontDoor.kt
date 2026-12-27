package dev.sysmoon.harbour.link

import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.sysmoon.harbour.HomeActivity
import dev.sysmoon.harbour.core.Called
import dev.sysmoon.harbour.core.Leaving
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.live.Viewer

/** Which app this TV opens on: after a power cut, an update, or Back out of an app. */
object FrontDoor {
    fun ours(context: Context): Boolean =
        context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == context.packageName

    /**
     * Opens the home screen. When Harbour is the TV's home screen it has to be asked for the way Android does it:
     * asked for by name, Android makes a second copy beside its own.
     */
    fun open(context: Context, with: Intent.() -> Unit = {}) {
        val home = if (ours(context)) Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(context.packageName) else Intent(context, HomeActivity::class.java)
        context.startActivity(home.apply(with).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    /** What a note was about: a channel, a football match, a title in Silo, which opens here with its menu up, or what's leaving. */
    fun follow(context: Context, address: String) = open(context) {
        val what = Uri.decode(address.substringAfterLast('/'))
        when {
            address.startsWith("silo:") -> putExtra(HomeActivity.ABOUT, address.removePrefix("silo:"))
            address.startsWith(Leaving.OPENS) -> putExtra(HomeActivity.LEAVING, true)
            address.startsWith(LiveCards.CHANNEL) -> putExtra(HomeActivity.CHANNEL, what)
            address.startsWith(LiveCards.MATCH) -> putExtra(HomeActivity.MATCH, what)
        }
    }

    /** What an address from outside points to: see [Called]. */
    fun call(context: Context, what: Called) = open(context) {
        when (what) {
            is Called.Channel -> putExtra(HomeActivity.SAID, what.said.toTypedArray())
            is Called.Last -> Viewer.last()?.let { putExtra(HomeActivity.CHANNEL, LiveCards.channel(it)) }
            is Called.Guide -> putExtra(HomeActivity.GUIDE, true)
            is Called.Football -> putExtra(HomeActivity.MATCH, what.match.orEmpty())
        }
    }

    /**
     * Has Harbour answer to Ferry's addresses, unless Ferry is here to do it. Whatever opens those, a card or something in Home Assistant,
     * goes on working once Ferry has gone. Not for the main thread.
     */
    fun standIn(context: Context) {
        val name = ComponentName(context, "dev.sysmoon.harbour.link.FerryCaller")
        val want = if (Ferry.installed) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        if (context.packageManager.getComponentEnabledSetting(name) != want) context.packageManager.setComponentEnabledSetting(name, want, PackageManager.DONT_KILL_APP)
    }

    /** Android's own question, whether to use Harbour. False if this TV doesn't have one. */
    fun ask(from: Activity, code: Int): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val roles = from.getSystemService(RoleManager::class.java) ?: return false
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME)) return false
        @Suppress("DEPRECATION") return runCatching { from.startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), code) }.isSuccess
    }

    /** The TV's list of home screens. */
    fun choose(from: Activity): Boolean = runCatching { from.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }.isSuccess
}
