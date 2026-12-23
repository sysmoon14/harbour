package dev.sysmoon.harbour.link

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/** Which app this TV opens on: after a power cut, an update, or Back out of an app. */
object FrontDoor {
    fun ours(context: Context): Boolean =
        context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == context.packageName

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
