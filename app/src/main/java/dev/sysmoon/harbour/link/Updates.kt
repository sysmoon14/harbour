package dev.sysmoon.harbour.link

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import dev.sysmoon.harbour.BuildConfig
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Release
import dev.sysmoon.harbour.core.Releases
import java.io.File
import java.security.MessageDigest

/**
 * New versions of Harbour, from its page on GitHub. Nothing is fetched until you ask for it, and Android
 * asks you too. Android also refuses any build that isn't signed with the key this one was.
 */
class Updates(private val context: Context) {
    /** A version newer than this one, if there is. */
    var ready: Release? = null
        private set
    /** What to say about versions in settings. */
    var line = "Harbour ${BuildConfig.VERSION_NAME}"
        private set
    /** This TV gets versions that are still being tried out. */
    val early: Boolean get() = Hub.prefs.getBoolean("update.early", false)
    private var at = 0L
    private var busy = false
    private val was = Hub.prefs.getString("update.was", "").orEmpty()

    init { if (was != BuildConfig.VERSION_NAME) Hub.prefs.edit().putString("update.was", BuildConfig.VERSION_NAME).apply() }

    /** A few times a day, and whenever you ask. [then] runs on the main thread, true if GitHub answered. */
    fun look(now: Boolean = false, then: (Boolean) -> Unit = {}) {
        val time = SystemClock.elapsedRealtime()
        if (busy || !now && at > 0 && time - at < EVERY) return
        at = time
        val early = early
        Hub.background("Updates") {
            val found = runCatching { Releases.newest(Net.text("$BASE/repos/${Releases.REPO}/releases?per_page=10", mapOf("Accept" to "application/vnd.github+json")), early) }
                .onFailure { Log.w("Harbour", "Updates: ${it.message}") }
            Hub.main.post {
                if (found.isFailure) at = time - EVERY + SOON
                else {
                    ready = found.getOrNull()?.takeIf { Releases.newer(it.version, BuildConfig.VERSION_NAME) }
                    line = ready?.let { "You have ${BuildConfig.VERSION_NAME}. New: ${it.title}" } ?: "Harbour ${BuildConfig.VERSION_NAME}, the latest version"
                    Hub.changed()
                }
                then(found.isSuccess)
            }
        }
    }

    /** Something worth saying once: that there is a new version, or that this is one. [settings] is whether they can get to settings. A child may not, and then a new version waits for somebody who can. */
    fun news(settings: Boolean = true): String? {
        if (was.isNotEmpty() && !welcomed && was != BuildConfig.VERSION_NAME) { welcomed = true; return "Harbour is now ${BuildConfig.VERSION_NAME}" }
        val r = ready?.takeIf { settings } ?: return null
        if (Hub.prefs.getString("update.told", "") == r.version) return null
        Hub.prefs.edit().putString("update.told", r.version).apply()
        return "Harbour ${r.version} is ready, in settings"
    }
    private var welcomed = false
    /** Whether this is the first run of this version. */
    val fresh get() = was != BuildConfig.VERSION_NAME

    /** Fetches it and hands it to Android, which asks before putting it on. The first time, Android has to be told Harbour may. */
    fun install(say: (String) -> Unit) {
        val r = ready ?: return
        if (busy || !may() && permit()) return
        busy = true
        answer = say
        say("Fetching Harbour ${r.version}. It closes to update, then comes back.")
        Thread({
            val sent = runCatching { fetch(r).let { hand(it, wants(it)) } }.onFailure { Log.w("Harbour", "Update: ${it.message}") }.isSuccess
            Hub.main.post { if (!sent) { busy = false; say("Couldn't fetch the update. Try again later.") } }
        }, "update").start()
    }

    private fun may() = context.packageManager.canRequestPackageInstalls()

    /** Opens the switch in Android's settings. Android closes Harbour when it is turned on, so what we were doing is written down. */
    private fun permit(): Boolean {
        val home = front ?: return false
        Hub.errand = true
        if (runCatching { home.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))) }.isFailure) {
            // Android's installer asks for itself, less neatly.
            Hub.errand = false
            return false
        }
        asking = true
        Hub.prefs.edit().putLong(ASKED, System.currentTimeMillis()).apply()
        Toast.makeText(context, Prompt.plain("Turn on Harbour, then press [Back]"), Toast.LENGTH_LONG).show()
        return true
    }
    private var asking = false

    /** The home screen is back. If that is from the switch, and it's on, the update carries on. True if Harbour was closed in between, so nobody has come home. */
    fun carryOn(say: (String) -> Unit): Boolean {
        val asked = Hub.prefs.getLong(ASKED, 0L)
        if (asked == 0L) return false
        Hub.prefs.edit().remove(ASKED).apply()
        val closed = !asking
        asking = false
        if (System.currentTimeMillis() - asked !in 0..PATIENCE || !may()) return false
        if (ready != null) install(say)
        else look(now = true) { ok -> if (ready != null) install(say) else if (!ok) say("GitHub isn't answering. Try again later.") }
        return closed
    }

    private fun fetch(r: Release): File {
        val dir = File(context.cacheDir, "update")
        val file = File(dir, "harbour-${r.version}.apk")
        dir.mkdirs()
        dir.listFiles()?.forEach { if (!it.name.startsWith(file.name)) it.delete() }
        if (!file.exists() || !whole(file, r)) {
            file.delete()
            check(Net.download(r.apk, file, 64L * 1024 * 1024) { true }) { "it stopped part way" }
            if (!whole(file, r)) { file.delete(); error("it isn't what GitHub said it would be") }
        }
        return file
    }

    private fun whole(file: File, r: Release) = (r.size == 0L || file.length() == r.size) && (r.sha256.isEmpty() || r.sha256 == MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) })

    /**
     * What Android should make ready as it puts [apk] on, which is what the Play Store sends along too. Without it a new
     * version is slow to open until Android gets round to it, some night soon. Newer Androids want it another way.
     */
    private fun wants(apk: File) = if (Build.VERSION.SDK_INT <= 30) runCatching { Releases.wants(apk) }.getOrNull() else null

    private fun hand(apk: File, wants: ByteArray?) {
        given = apk.takeIf { wants != null }
        val installer = context.packageManager.packageInstaller
        // Left over from a time nobody answered.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val how = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // You've just said yes. Newer Androids let an app that installed itself leave it at that.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(how)
        installer.openSession(id).use { s ->
            s.openWrite(Releases.FILE, 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            wants?.let { w -> s.openWrite(Releases.WANTS, 0, w.size.toLong()).use { out -> out.write(w); s.fsync(out) } }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            s.commit(PendingIntent.getBroadcast(context, id, Intent(context, Answer::class.java), flags).intentSender)
        }
    }

    /** What was handed over with something extra. If Android won't have it, it might without. */
    private var given: File? = null
    private var answer: (String) -> Unit = {}

    /** How Android got on with it. If all went well this app has already been replaced. */
    class Answer : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = Hub.updates.heard(i)
    }

    private fun heard(i: Intent) {
        val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        busy = false
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            val home = front
            // Gone to watch something in the meantime: never in front of that. It is still in settings.
            if (ask == null || home == null) context.packageManager.packageInstaller.let { p -> runCatching { p.abandonSession(i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0)) } }
            else {
                Hub.errand = true
                val asked = runCatching { home.startActivity(ask) }.isSuccess
                Hub.prefs.edit().putBoolean(BACK, asked).apply()
                if (!asked) { Hub.errand = false; answer("Android wouldn't open the installer") }
            }
            return
        }
        // This can reach the new version before anything else in it has started, and there's still the way back to find.
        if (status == PackageInstaller.STATUS_SUCCESS) return
        Hub.prefs.edit().remove(BACK).apply()
        if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
            Log.w("Harbour", "Update: $status ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            val plain = given.takeIf { status == PackageInstaller.STATUS_FAILURE_INVALID }
            if (plain != null) {
                busy = true
                Thread({ if (runCatching { hand(plain, null) }.isFailure) Hub.main.post { busy = false; answer(REFUSED) } }, "update").start()
            } else answer(if (status == PackageInstaller.STATUS_FAILURE_CONFLICT) "That build has a different key, so Android won't put it over this one" else REFUSED)
        }
    }

    /** True once, straight after an update you asked for here. Android shows whatever was open before Harbour, and you were in Harbour. */
    fun back(): Boolean {
        if (!Hub.prefs.getBoolean(BACK, false)) return false
        Hub.prefs.edit().remove(BACK).apply()
        return was != BuildConfig.VERSION_NAME
    }

    /** The home screen, while it is the one being looked at. */
    var front: Activity? = null

    companion object {
        private const val REFUSED = "Android wouldn't install the update"
        private const val BACK = "update.back"
        private const val ASKED = "update.asked"
        /** Long enough to find a switch. After that it's someone coming home. */
        private const val PATIENCE = 5 * 60_000L
        private const val EVERY = 6 * 3600_000L
        private const val SOON = 10 * 60_000L
        @JvmField var BASE = "https://api.github.com"
    }
}
