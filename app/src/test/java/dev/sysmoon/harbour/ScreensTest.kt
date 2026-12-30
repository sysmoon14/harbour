package dev.sysmoon.harbour

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Chip
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.House
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.setup.SetupActivity
import dev.sysmoon.harbour.ui.Dock
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** The real screens, driven by the real buttons. Pictures of each go to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30, 34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class ScreensTest {
    private val looper = shadowOf(Looper.getMainLooper())

    /** The test clock starts again for each test, but the app's last press carries over. */
    @Before fun later() {
        Later.start(looper)
        Hub.askWho = false
        // Tests never fetch real backgrounds.
        Hub.prefs.edit().putString("bg.mode", "PLAIN").commit()
        // The app's memory outlives each test too.
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
        Hub.house.heard(emptyList<Chip>(), emptySet())
    }

    /** HARBOUR_SCENE is a picture to put behind the pictures of each screen. */
    private fun scene(root: View) {
        val file = System.getenv("HARBOUR_SCENE") ?: return
        fun find(v: View): Backdrop? = v as? Backdrop ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        val b = BitmapFactory.decodeFile(file); find(root)!!.show(b, Art.frosted(b, dev.sysmoon.harbour.ui.Shade.DARK))
    }

    private fun <T : View> find(v: View, type: Class<T>): T = seek(v, type)!!
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }

    private fun said(root: View) = find(root, dev.sysmoon.harbour.ui.Toast::class.java).let { v -> v.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(v) as String }

    private fun fill() {
        Hub.put(Hub.CARRY_ON, listOf(
            Card("movie:1", CardKind.TITLE, "The Grinch", "Silo", "2018 \u00b7 1 h 6 min left", "[OK] Resume", progress = .23f, target = "movie:1", position = 1199.4),
            Card("ep:1", CardKind.TITLE, "Bluey", "Silo", "Series 3, episode 22 \u00b7 Whale Watching", "[OK] Resume", progress = .6f, target = "ep:1"),
            Card("ep:2", CardKind.TITLE, "A title long enough that it has to be cut short somewhere near the edge", "Silo", "Series 1, episode 1", target = "ep:2")))
        Hub.put(Hub.LIVE, LiveCards.on(Wired.cards("""[{"id":"1","name":"BBC One","tvgId":"BBCOne.uk"},{"id":"2","name":"Channel 4","tvgId":"C4.uk"}]"""), mapOf("live:1" to LiveCards.Showing("The evening news", 0, 100, "", 0), "live:2" to LiveCards.Showing("A quiz", 40, 100, "", 0)), 70) { "21:30" } + LiveCards.links)
        Hub.prefs.edit().putString("ha.room", "Den").commit()
        Hub.house.heard(listOf("""{"entity_id":"light.den_lamp","state":"on","attributes":{"friendly_name":"Den Lamp","brightness":102,"supported_color_modes":["color_temp"]}}""",
            """{"entity_id":"light.den_ceiling","state":"off","attributes":{"friendly_name":"Den Ceiling"}}""",
            """{"entity_id":"climate.den","state":"heat","attributes":{"friendly_name":"Den Heating","current_temperature":20.8,"temperature":21,"hvac_action":"heating"}}""",
            """{"entity_id":"cover.garage","state":"closed","attributes":{"friendly_name":"Garage"}}""").map { House.chip(JSONObject(it), "Den") }, emptySet())
    }

    private fun HomeActivity.key(code: Int, holdMs: Long = 40) {
        val t = android.os.SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
    }

    /** Glass remembers what was last behind it, and that may have been another test's picture. */
    @Before fun clearGlass() = dev.sysmoon.harbour.ui.Glass.behind(null)

    private fun shot(view: View, name: String) {
        looper.idleFor(Duration.ofSeconds(1))
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        // Animations read the clock as they draw, so draw until they settle.
        repeat(3) { view.draw(Canvas(b)); looper.idleFor(Duration.ofMillis(600)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name-${android.os.Build.VERSION.SDK_INT}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `a name of any length stays inside its line of a menu`() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup(); val root = c.get().window.decorView
        val menu = find(root, dev.sysmoon.harbour.ui.Chooser::class.java)
        fun drawn(vararg of: dev.sysmoon.harbour.ui.Choice): Bitmap {
            menu.show("test", "A menu", "", dev.sysmoon.harbour.ui.Chooser.Shape.LIST, of.toList()); looper.idleFor(Duration.ofSeconds(1))
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)); root.layout(0, 0, 1920, 1080)
            val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
            repeat(4) { root.draw(Canvas(b)); looper.idleFor(Duration.ofMillis(300)) }
            b.eraseColor(0); root.draw(Canvas(b)); return b
        }
        fun Bitmap.part(x: IntRange) = IntArray(x.count() * 276).also { getPixels(it, 0, x.count(), x.first, 402, x.count(), 276) }
        val long = "The Extraordinary and Entirely True Adventures of a Lighthouse Keeper and Her Three Remarkable Dogs"
        fun three(name: String) = drawn(dev.sysmoon.harbour.ui.Choice("a", name), dev.sysmoon.harbour.ui.Choice("b", name, "3 of 10 watched"), dev.sysmoon.harbour.ui.Choice("c", name, "On", turns = true))
        val short = three("Lighthouse"); val cut = three(long)
        shot(root, "menu-long")
        assertArrayEquals("nothing runs past the end of the line", short.part(866..1919), cut.part(866..1919))
        // What's said after it is still all there: it's in the same place, and drawn the same.
        fun Bitmap.row(i: Int, x: IntRange) = IntArray(x.count() * 78).also { getPixels(it, 0, x.count(), x.first, 402 + 92 * i, x.count(), 78) }
        assertArrayEquals("3 of 10 watched", short.row(1, 650..895), cut.row(1, 650..895)); assertArrayEquals("On, and its arrows", short.row(2, 740..895), cut.row(2, 740..895))
        assertFalse("and the name goes most of the way there", short.row(1, 400..620).contentEquals(cut.row(1, 400..620)))
        c.pause().stop().destroy()
    }

    @Test fun home() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val a = c.get()
        val root = a.window.decorView
        scene(root); fill(); looper.idleFor(Duration.ofSeconds(1))
        shot(root, "home")
        a.key(KeyEvent.KEYCODE_DPAD_RIGHT); a.key(KeyEvent.KEYCODE_DPAD_DOWN)
        shot(root, "panel")
        a.key(KeyEvent.KEYCODE_DPAD_CENTER, holdMs = 600); a.key(KeyEvent.KEYCODE_DPAD_RIGHT); a.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        shot(root, "panel-dimming")
        a.key(KeyEvent.KEYCODE_BACK)
        assertTrue("back stops dimming first", find(root, Dock::class.java).up)
        a.key(KeyEvent.KEYCODE_DPAD_RIGHT); a.key(KeyEvent.KEYCODE_DPAD_RIGHT); a.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        a.key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("a tap must not open the garage", "Closed", Hub.chips[3].value)
        shot(root, "garage-tap")
        a.key(KeyEvent.KEYCODE_BACK)
        assertFalse("then back closes it", find(root, Dock::class.java).up)
        a.key(KeyEvent.KEYCODE_DPAD_DOWN); assertTrue(find(root, Dock::class.java).up)
        a.key(KeyEvent.KEYCODE_DPAD_UP); assertFalse("and so does up", find(root, Dock::class.java).up)
        a.key(KeyEvent.KEYCODE_DPAD_UP); a.key(KeyEvent.KEYCODE_DPAD_RIGHT); a.key(KeyEvent.KEYCODE_DPAD_DOWN)
        shot(root, "live")
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals("a release without a press does nothing", "", said(root))
        a.key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("the TV has only just come on", "Live TV is starting", said(root))
        assertNull(shadowOf(a).nextStartedActivity)
        looper.idleFor(Duration.ofMinutes(5))
        shot(root, "rest")
        a.key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertNull("the first press only wakes", shadowOf(a).nextStartedActivity)
        c.pause().stop().destroy()
    }

    @Test fun `the room's button is along the top, and goes straight to its controls`() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup(); val a = c.get(); val root = a.window.decorView
        scene(root); fill(); looper.idleFor(Duration.ofSeconds(1))
        val dock = find(root, Dock::class.java)
        a.key(KeyEvent.KEYCODE_DPAD_UP); a.key(KeyEvent.KEYCODE_DPAD_UP); repeat(4) { a.key(KeyEvent.KEYCODE_DPAD_RIGHT) }
        shot(root, "top-room"); assertFalse(dock.up)
        a.key(KeyEvent.KEYCODE_DPAD_CENTER); assertTrue(dock.up)
        a.key(KeyEvent.KEYCODE_BACK); assertFalse(dock.up)
        c.pause().stop().destroy()
    }

    @Test fun popular() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val a = c.get(); val root = a.window.decorView
        scene(root); fill()
        fun one(id: Int, name: String, on: String, match: String = "") = """{"channel":{"id":"$id","name":"$name","tvgId":"c$id","logo":null},"now":{"id":"$id","title":"$on","start":0,"stop":${100 + id * 7},"next":null,"nextStop":null},"match":${if (match.isEmpty()) "null" else "\"$match\""},"competition":${if (match.isEmpty()) "null" else "\"Premier League\""}}"""
        val p = Wired.popular("[" + listOf(one(1, "Sky Sports Main Event", "Live: Premier League football", "Leeds v Everton"), one(2, "BBC One", "The evening news"), one(3, "ITV1", "A drama with a long name, part one of two"), one(4, "Channel 4", "A quiz"), one(5, "BBC Two", "Nature"), one(6, "5", "A film")).joinToString(",") + "]")
        val mine = Hub.cards(Hub.LIVE)
        Hub.lay(Hub.LIVE, listOf(Row("only", "Your channels", mine), Row("popular", "Popular now", LiveCards.on(p.cards, p.showing, 60) { "21:45" })), save = null)
        a.key(KeyEvent.KEYCODE_DPAD_UP); a.key(KeyEvent.KEYCODE_DPAD_RIGHT); a.key(KeyEvent.KEYCODE_DPAD_DOWN)
        shot(root, "live-two")
        a.key(KeyEvent.KEYCODE_DPAD_DOWN)
        shot(root, "live-popular")
        assertFalse(find(root, Dock::class.java).up)
        c.pause().stop().destroy()
    }

    @Test fun firstRunPointsAtSetup() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val a = c.get()
        shot(a.window.decorView, "first-run")
        a.key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(SetupActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
    }

    /** Wherever these are run may have a network, or not. */
    private var network: String? = "http://192.168.1.20:8770"
    @Before fun plugged() { SetupActivity.where = { network } }
    @org.junit.After fun unplugged() { SetupActivity.where = dev.sysmoon.harbour.setup.SetupPage::address }

    @Test fun `with no network, the way to one comes first`() {
        network = null
        val c = Robolectric.buildActivity(SetupActivity::class.java).setup(); val a = c.get()
        fun press(vararg codes: Int) = codes.forEach { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, it)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, it)) }
        val pm = shadowOf(a.packageManager); val at = android.content.ComponentName("tv.settings", "tv.settings.Network")
        pm.addActivityIfNotPresent(at); pm.addIntentFilterForActivity(at, android.content.IntentFilter(android.provider.Settings.ACTION_WIFI_SETTINGS).apply { addCategory(android.content.Intent.CATEGORY_DEFAULT) })
        repeat(20) { Thread.sleep(20); looper.idleFor(Duration.ofMillis(100)) }
        shot(a.window.decorView, "setup-lost")
        press(KeyEvent.KEYCODE_DPAD_CENTER); assertEquals(android.provider.Settings.ACTION_WIFI_SETTINGS, shadowOf(a).nextStartedActivity.action)
        assertFalse(dev.sysmoon.harbour.setup.SetupPage.kept)
        // It's connected, and that button has done its job.
        network = "http://192.168.1.20:8770"
        repeat(20) { Thread.sleep(20); looper.idleFor(Duration.ofMillis(100)) }
        press(KeyEvent.KEYCODE_DPAD_CENTER); assertTrue(dev.sysmoon.harbour.setup.SetupPage.kept); assertNull(shadowOf(a).nextStartedActivity)
        press(KeyEvent.KEYCODE_DPAD_CENTER); assertFalse(dev.sysmoon.harbour.setup.SetupPage.kept)
        c.pause().stop().destroy()
    }

    @Test fun setup() {
        val c = Robolectric.buildActivity(SetupActivity::class.java).setup()
        shot(c.get().window.decorView, "setup")
        val view = SetupActivity::class.java.getDeclaredField("view").apply { isAccessible = true }.get(c.get()) as View
        view.javaClass.getDeclaredMethod("at", String::class.java, String::class.java).apply { isAccessible = true }.invoke(view, "http://192.168.1.20:8770", "http://192.168.1.20:8770/#0123456789abcdef0123456789abcdef")
        shot(c.get().window.decorView, "setup-code")
        c.pause().stop().destroy()
    }

    @Test fun `the button for the Home button goes where this TV keeps it`() {
        val c = Robolectric.buildActivity(SetupActivity::class.java).setup(); val a = c.get()
        val pm = shadowOf(a.packageManager)
        fun press(vararg codes: Int) = codes.forEach { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, it)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, it)) }
        fun there(name: String, action: String) { val at = android.content.ComponentName(name.substringBefore('/'), name.substringAfter('/')); pm.addActivityIfNotPresent(at); pm.addIntentFilterForActivity(at, android.content.IntentFilter(action).apply { addCategory(android.content.Intent.CATEGORY_DEFAULT) }) }
        press(KeyEvent.KEYCODE_DPAD_CENTER); assertTrue("the first button keeps the page on", dev.sysmoon.harbour.setup.SetupPage.kept); assertNull(shadowOf(a).peekNextStartedActivity())
        press(KeyEvent.KEYCODE_DPAD_CENTER); assertFalse(dev.sysmoon.harbour.setup.SetupPage.kept)
        there("tv.stubs/tv.stubs.Stubs\$SettingsStub", android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
        press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("not the screen that only says it can't", android.provider.Settings.ACTION_SETTINGS, shadowOf(a).nextStartedActivity.action)
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("Accessibility"))
        pm.removeActivity(android.content.ComponentName("tv.stubs", "tv.stubs.Stubs\$SettingsStub")); there("tv.settings/tv.settings.Accessibility", android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("straight there on a TV that has one", android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS, shadowOf(a).nextStartedActivity.action)
        c.pause().stop().destroy()
    }

    @Test fun `with animations turned off things are where they're going, and fades still fade`() {
        val view = View(Robolectric.buildActivity(SetupActivity::class.java).get())
        val moves = dev.sysmoon.harbour.ui.Glide(view, 0f, 200); val fades = dev.sysmoon.harbour.ui.Glide(view, 0f, 200, fades = true)
        fun speed(scale: Float) = org.robolectric.util.ReflectionHelpers.callStaticMethod<Unit>(android.animation.ValueAnimator::class.java, "setDurationScale", org.robolectric.util.ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale))
        moves.to(1f); looper.idleFor(Duration.ofMillis(60)); assertTrue(moves.step() < 1f); looper.idleFor(Duration.ofMillis(400)); assertEquals(1f, moves.step())
        speed(0f)
        try {
            moves.to(0f); fades.to(1f); looper.idleFor(Duration.ofMillis(60))
            assertEquals(0f, moves.step()); assertTrue(fades.step() < 1f)
            looper.idleFor(Duration.ofMillis(400)); assertEquals(1f, fades.step())
        } finally { speed(1f) }
    }

    @Test fun homeButton() {
        val s = Robolectric.setupService(RemoteService::class.java)
        val key = RemoteService::class.java.getDeclaredMethod("onKeyEvent", KeyEvent::class.java).apply { isAccessible = true }
        fun press(code: Int, action: Int) = key.invoke(s, KeyEvent(action, code)) as Boolean
        for (other in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_MEDIA_PLAY)) assertFalse(press(other, KeyEvent.ACTION_DOWN))
        assertTrue(press(KeyEvent.KEYCODE_HOME, KeyEvent.ACTION_DOWN)); looper.idleFor(Duration.ofMillis(80))
        assertTrue(press(KeyEvent.KEYCODE_HOME, KeyEvent.ACTION_UP))
        assertNull("Android gets its answer before any work starts", shadowOf(s).peekNextStartedActivity())
        looper.idle()
        val home: Intent = shadowOf(s).nextStartedActivity
        // This is the TV's home screen, so it's asked for as one: by name there would be two of it.
        assertNull(home.component); assertTrue(home.hasCategory(Intent.CATEGORY_HOME)); assertEquals(s.packageName, home.`package`)
        assertEquals(HomeActivity::class.java.name, s.packageManager.resolveActivity(home, 0)!!.activityInfo.name)
        press(KeyEvent.KEYCODE_HOME, KeyEvent.ACTION_DOWN); looper.idleFor(Duration.ofMillis(600)); press(KeyEvent.KEYCODE_HOME, KeyEvent.ACTION_UP)
        assertNull("holding raises the room, not home", shadowOf(s).nextStartedActivity)
    }
}
