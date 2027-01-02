package dev.sysmoon.harbour

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Socket
import dev.sysmoon.harbour.core.Sockets
import dev.sysmoon.harbour.link.Updates
import dev.sysmoon.harbour.setup.SetupActions
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.TopBar
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.security.MessageDigest
import java.time.Duration

/** The TV's own things: its inputs, its settings, which home screen it opens on, and keeping Harbour up to date. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30, 34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvScreensTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private var build = ByteArray(300_000) { (it * 31).toByte() }
    @Volatile private var print = MessageDigest.getInstance("SHA-256").digest(build).joinToString("") { "%02x".format(it) }
    @Volatile private var releases = "[]"
    @Volatile private var up = true
    private lateinit var github: StandIn
    private lateinit var c: ActivityController<HomeActivity>
    private val a get() = c.get()
    /** Held on to: newer Androids make a new one whenever nobody is, and it would have forgotten everything. */
    private lateinit var installer: PackageInstaller

    private fun release(v: String, early: Boolean = false) = """{"tag_name":"v$v","name":"Harbour $v","draft":false,"prerelease":$early,"assets":[{"name":"harbour.apk","size":${build.size},"digest":"sha256:$print","browser_download_url":"${github.url}/get/$v"}]}"""

    @Before fun start() {
        Later.start(looper)
        github = StandIn { r -> when {
            !up -> Answer(503)
            r.path == "/repos/sysmoon14/harbour/releases" -> Answer(200, releases)
            // The real one sends you somewhere else for the file.
            r.path.startsWith("/get/") -> Answer(302, location = "${github.url}/file")
            r.path == "/file" -> Answer(200, file = build)
            else -> Answer(404)
        } }
        Updates.BASE = github.url
        allow(true)
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").commit()
        for ((name, v) in listOf("ready" to null, "at" to 0L, "busy" to false)) Hub.updates.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.updates, v)
        bare()
    }

    @After fun stop() { if (::c.isInitialized) c.pause().stop().destroy(); github.close(); Hub.prefs.edit().clear().commit() }

    /** Android's "install unknown apps" switch for Harbour. */
    private fun allow(on: Boolean) = shadowOf(RuntimeApp.app.packageManager).setCanRequestPackageInstalls(on)
    private fun swap(updates: Updates) = Hub.javaClass.getDeclaredField("updates").apply { isAccessible = true }.set(null, updates)
    private fun home() { c = Robolectric.buildActivity(HomeActivity::class.java).setup(); installer = a.packageManager.packageInstaller; looper.idleFor(Duration.ofSeconds(1)) }
    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what\n" + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").joinToString("\n") { it.msg })
    }
    private fun key(vararg codes: Int, holdMs: Long = 40) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val above = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK; private val menu = KeyEvent.KEYCODE_MENU

    private fun <T : View> find(type: Class<T>): T = seek(a.window.decorView, type)!!
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    private val list get() = find(Chooser::class.java)
    private fun sent(): Intent? = shadowOf(a).nextStartedActivity
    /** Goes down the open list to [id] and presses OK. */
    private fun choose(id: String) { repeat(10) { if (list.picked?.id == id) return key(ok); key(down) }; throw AssertionError("no $id in the list") }

    /** Glass remembers what was last behind it, and that may have been another test's picture. */
    @Before fun clearGlass() = dev.sysmoon.harbour.ui.Glass.behind(null)

    private fun shot(name: String) {
        val view = a.window.decorView
        looper.idleFor(Duration.ofSeconds(1))
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(3) { view.draw(Canvas(b)); looper.idleFor(Duration.ofMillis(600)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name-${android.os.Build.VERSION.SDK_INT}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `the TV's inputs are a row under the apps, and OK switches to one`() {
        val apps = listOf("Silo", "Radio", "iPlayer").map { Card("app:$it", CardKind.APP, it, "App", big = it, target = "$it/.Main") }
        val sockets = Sockets.cards(listOf(Socket("com.tv/.hdmi/HW5", "HDMI 1", "", false), Socket("com.tv/.hdmi/HW6", "HDMI 2", "Blu-ray", false), Socket("com.tv/.hdmi/HW8", "HDMI 4", "Game Console", true)))
        home()
        Hub.lay(Hub.APPS, listOf(Row("only", "Your apps", apps), Row("inputs", "Inputs", sockets)), save = null); looper.idleFor(Duration.ofSeconds(1))
        // From the tabs, along to Apps and down.
        key(above, above, down, right, right, down); shot("tv-apps")
        // Moving an app leaves the row below alone.
        key(ok, holdMs = 700); choose("move"); key(right, down)
        assertEquals("nothing leaves the row while an app is in hand", "app", list.kind)
        key(back, down, right, right); shot("tv-inputs")
        key(ok)
        val i = sent()!!
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertEquals("content://android.media.tv/passthrough/com.tv%2F.hdmi%2FHW8", i.dataString)
    }

    @Test fun `settings has the TV's own, set-up, and versions`() {
        home()
        key(menu)
        assertTrue(list.open); assertEquals("settings", list.kind); shot("tv-settings")
        choose("tv"); assertEquals(Settings.ACTION_SETTINGS, sent()!!.action); assertFalse(list.open)
        key(menu); choose("phone"); assertTrue(sent()!!.component!!.className.endsWith("SetupActivity"))
        key(menu); choose("look")
        until("it has looked") { Hub.updates.line.endsWith("the latest version") }
        assertTrue("the list stays", list.open)
        key(back); assertFalse(list.open); assertNull(sent())
    }

    @Test fun `Android is asked to open on Harbour, or its own list is, where it can't be asked`() {
        // The launcher the TV came with.
        val other = ComponentName("com.other.launcher", "com.other.launcher.Home")
        shadowOf(org.robolectric.RuntimeEnvironment.getApplication().packageManager).apply {
            addActivityIfNotPresent(other)
            addIntentFilterForActivity(other, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT); priority = 9 })
        }
        home()
        key(menu); choose("ours")
        assertEquals("a TV without the question", Settings.ACTION_HOME_SETTINGS, sent()!!.action)
        shadowOf(a.getSystemService(RoleManager::class.java)).addAvailableRole(RoleManager.ROLE_HOME)
        key(menu); choose("ours")
        val ask = shadowOf(a).nextStartedActivityForResult
        assertEquals("android.app.role.action.REQUEST_ROLE", ask.intent.action)
        // Refused before anyone could have read it.
        while (sent() != null) Unit
        shadowOf(a).receiveResult(ask.intent, android.app.Activity.RESULT_CANCELED, null)
        assertEquals(Settings.ACTION_HOME_SETTINGS, sent()!!.action)
        key(menu); choose("ours")
        val again = shadowOf(a).nextStartedActivityForResult
        looper.idleFor(Duration.ofSeconds(4))
        while (sent() != null) Unit
        shadowOf(a).receiveResult(again.intent, android.app.Activity.RESULT_CANCELED, null)
        assertNull("someone said no, so that's that", sent())
    }

    @Test fun `once it is the home screen, settings offers a way back`() {
        home()
        key(menu); choose("other")
        assertEquals(Settings.ACTION_HOME_SETTINGS, sent()!!.action)
    }

    @Test fun `a new version says so once, waits in settings, and goes to Android whole`() {
        releases = "[${release("99.1.0")},${release("99.2.0", early = true)}]"
        home()
        until("it is found") { Hub.updates.ready != null }
        assertEquals("not one that's still being tried out", "99.1.0", Hub.updates.ready!!.version)
        looper.idleFor(Duration.ofSeconds(1))
        assertTrue(find(TopBar::class.java).news); shot("tv-update")
        assertNull("said once", Hub.updates.news())
        Hub.prefs.edit().remove("update.told").commit()
        assertNull("not to a child, who has no settings", Hub.updates.news(settings = false))
        assertEquals("it waits for a grown-up", "Harbour 99.1.0 is ready, in settings", Hub.updates.news())
        key(menu); shot("tv-update-settings")
        assertEquals("first in the list", "update", list.picked!!.id)
        key(ok)
        until("Android has it") { handedOver() }
        // The stand-in for Android answers at once, from that thread and with nothing in it. Let that go by first.
        until("nothing more to come") { Thread.getAllStackTraces().keys.none { it.name == "update" } }
        looper.idle()
        assertTrue("every byte", build.contentEquals(File(a.cacheDir, "update/harbour-99.1.0.apk").readBytes()))
        assertEquals("dev.sysmoon.harbour", installer.mySessions.single().appPackageName)

        // Android wants to ask first, and this screen is showing.
        val question = Intent("test.CONFIRM")
        val pending = Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION).putExtra(Intent.EXTRA_INTENT, question)
        Updates.Answer().onReceive(a, pending)
        assertEquals("test.CONFIRM", sent()!!.action)
        assertTrue("so coming back isn't coming home", Hub.errand)

        // It went on, and this is the new one starting: back to where you were.
        fun started() = Robolectric.setupService(RemoteService::class.java).let { s ->
            RemoteService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(s); looper.idle()
            shadowOf(s).nextStartedActivity.also { s.onUnbind(null) }
        }
        Hub.prefs.edit().putString("update.was", "0.0.1").commit()
        Updates.Answer().onReceive(a, Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS))
        val before = Hub.updates
        swap(Updates(RuntimeApp.app))
        assertEquals("Harbour is now ${BuildConfig.VERSION_NAME}", Hub.updates.news())
        assertEquals(HomeActivity::class.java.name, a.packageManager.resolveActivity(started()!!, 0)!!.activityInfo.name)
        assertNull("only that once", started())
        swap(before)
        // Off watching something: never in front of that.
        c.pause().stop()
        Updates.Answer().onReceive(a, pending)
        assertNull(shadowOf(RuntimeApp.app).nextStartedActivity)
        assertNotNull("still there to choose", Hub.updates.ready)
        c.restart().start().resume()
    }

    @Test fun `if Android won't have what's sent along with a build, the build goes again by itself`() {
        val whole = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(whole).use { z -> z.putNextEntry(java.util.zip.ZipEntry("assets/dexopt/baseline.prof")); z.write(ByteArray(900)) }
        build = whole.toByteArray()
        print = MessageDigest.getInstance("SHA-256").digest(build).joinToString("") { "%02x".format(it) }
        releases = "[${release("99.3.0")}]"
        home()
        until("it is found") { Hub.updates.ready != null }
        val said = mutableListOf<String>()
        Hub.updates.install { said += it }
        until("Android has it") { handedOver() }
        until("nothing more to come") { Thread.getAllStackTraces().keys.none { it.name == "update" } }
        // As above, that includes an answer with nothing in it.
        looper.idle(); said.clear()
        val first = installer.mySessions.single().sessionId
        val no = Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_INVALID)
        Updates.Answer().onReceive(a, no)
        // Off the main thread: it's the whole build again. Waited for without hearing that empty answer.
        Thread.getAllStackTraces().keys.filter { it.name == "update" }.forEach { it.join(10_000) }
        val second = installer.mySessions.single().sessionId
        if (android.os.Build.VERSION.SDK_INT > 30) { assertEquals("newer ones are sent the build alone", first, second); assertTrue("wouldn't" in said.last()); return }
        assertNotEquals("it was asked again", first, second)
        assertFalse("and nobody was bothered with it", said.any { "wouldn't" in it })
        Updates.Answer().onReceive(a, no)
        assertEquals("but not for ever", second, installer.mySessions.single().sessionId)
        assertTrue(said.last(), "wouldn't" in said.last())
    }

    @Test fun `the first time, Android's switch comes first and the update carries on after it`() {
        allow(false)
        releases = "[${release("99.1.0")}]"
        File(RuntimeApp.app.cacheDir, "update").deleteRecursively()
        home()
        until("it is found") { Hub.updates.ready != null }
        fun update() { key(menu); choose("update"); looper.idle() }
        fun away() { c.pause().stop() }
        fun again() { c.restart().start().resume(); looper.idleFor(Duration.ofSeconds(1)) }

        // Straight to the switch, with nothing fetched for a build that couldn't go on.
        update()
        sent()!!.let { assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, it.action); assertEquals("package:dev.sysmoon.harbour", it.dataString) }
        assertTrue("coming back isn't coming home", Hub.errand)
        assertFalse(File(a.cacheDir, "update").exists())
        // Left as it was: that's a no.
        away(); again()
        assertFalse(handedOver()); assertFalse(Hub.prefs.contains("update.asked"))

        // Turned on, and long forgotten by the time anyone comes home.
        update(); away(); allow(true)
        Hub.prefs.edit().putLong("update.asked", System.currentTimeMillis() - 6 * 60_000).commit()
        again()
        assertFalse(handedOver())

        // Turned on. Android closes Harbour for that, so it's a new one that comes back.
        allow(false); update(); away(); allow(true)
        val before = Hub.updates
        c.destroy(); swap(Updates(RuntimeApp.app))
        val asked = Hub.prefs.getLong("update.asked", 0L)
        assertTrue("nobody has come home", Hub.updates.carryOn {})
        assertFalse("said once", Hub.updates.carryOn {})
        until("that one has gone") { Hub.updates.ready != null && Thread.getAllStackTraces().keys.none { it.name == "update" } }
        installer = RuntimeApp.app.packageManager.packageInstaller
        fun clear() { installer.mySessions.forEach { installer.abandonSession(it.sessionId) }; assertFalse(handedOver()) }
        clear()
        swap(Updates(RuntimeApp.app)); Hub.prefs.edit().putLong("update.asked", asked).commit()
        home()
        until("Android has it") { handedOver() }
        until("nothing more to come") { Thread.getAllStackTraces().keys.none { it.name == "update" } }
        looper.idle()
        c.pause().stop().destroy(); swap(before); home()

        // A TV without that screen: Android's installer asks for itself.
        allow(false)
        until("it is found again") { Hub.updates.ready != null }
        c.pause().stop(); clear()
        Hub.updates.install {}
        until("Android has it") { handedOver() }
        assertFalse(Hub.prefs.contains("update.asked"))
        c.restart().start().resume()
    }

    @Test fun `a build that isn't what GitHub described never reaches Android`() {
        print = "0".repeat(64)
        releases = "[${release("99.1.0")}]"
        home()
        until("it is found") { Hub.updates.ready != null }
        val said = java.util.concurrent.CopyOnWriteArrayList<String>()
        Hub.updates.install { said += it }
        until("it gives up") { said.size == 2 }
        assertEquals(listOf("Fetching Harbour 99.1.0. It closes to update, then comes back.", "Couldn't fetch the update. Try again later."), said)
        assertEquals(0, installer.mySessions.size)
        assertEquals("and nothing is kept", 0, File(a.cacheDir, "update").listFiles()!!.size)
    }

    @Test fun `the first TV to try things gets them early, and no answer isn't no update`() {
        releases = "[${release("99.1.0")},${release("99.2.0", early = true)}]"
        home()
        until("it is found") { Hub.updates.ready?.version == "99.1.0" }
        val now = SetupActions { false }.route("/api/updates", JSONObject().put("early", true))
        assertTrue(now.getBoolean("early")); assertEquals(BuildConfig.VERSION_NAME, now.getString("version"))
        until("the early one") { Hub.updates.ready?.version == "99.2.0" }
        up = false
        var answered: Boolean? = null
        Hub.updates.look(now = true) { answered = it }
        until("no answer") { answered != null }
        assertFalse(answered!!)
        assertEquals("what was known still is", "99.2.0", Hub.updates.ready?.version)
    }

    private object RuntimeApp { val app get() = org.robolectric.RuntimeEnvironment.getApplication() }

    /** Android has been given a build and asked to put it on. */
    private fun handedOver(): Boolean {
        val shadow = shadowOf(installer)
        val sessions = shadow.javaClass.getDeclaredField("sessions").apply { isAccessible = true }.get(shadow) as Map<*, *>
        val s = shadowOf(sessions.values.lastOrNull() as PackageInstaller.Session? ?: return false)
        return s.javaClass.getDeclaredField("statusReceiver").apply { isAccessible = true }.get(s) != null
    }
}
