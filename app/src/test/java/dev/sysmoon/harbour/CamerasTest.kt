package dev.sysmoon.harbour

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.setup.SetupActions
import dev.sysmoon.harbour.ui.Doorstep
import dev.sysmoon.harbour.ui.Dock
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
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
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration

/** Cameras in the panel and full screen, and the doorbell over whatever is on, against a stand-in Home Assistant. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class CamerasTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val house = PretendHouse().apply {
        put("light.lamp", "on", """{"friendly_name":"Den Lamp","brightness":102,"supported_color_modes":["brightness"]}""")
        put("climate.den", "heat", """{"friendly_name":"Den Heating","current_temperature":19.5,"temperature":20}""")
        put("camera.front", "idle", """{"friendly_name":"Front","supported_features":2,"access_token":"SECRET"}""")
        put("camera.back", "idle", """{"friendly_name":"Back Camera Main stream","supported_features":2}""")
        put("camera.bell", "idle", """{"friendly_name":"Bell Snapshots fluent","supported_features":0}""")
        put("binary_sensor.bell_visitor", "off", """{"friendly_name":"Bell Visitor"}""")
        put("binary_sensor.front_person", "off", """{"friendly_name":"Front Person"}""")
    }
    private lateinit var server: StandIn
    private val actions = SetupActions { true }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what\n" + house.asked.joinToString("\n"))
    }

    /** Glass remembers what was last behind it, and that may have been another test's picture. */
    @Before fun clearGlass() = dev.sysmoon.harbour.ui.Glass.behind(null)

    private fun shot(view: View, name: String, w: Int = 1920, h: Int = 1080) {
        looper.idleFor(Duration.ofMillis(400))
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        repeat(2) { view.draw(Canvas(b)); looper.idleFor(Duration.ofMillis(300)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun <T : View> find(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it), type) } }

    private fun send(to: (KeyEvent) -> Unit, vararg codes: Int) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        to(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); to(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0))
    }

    @Before fun connect() {
        Later.start(looper)
        // Used once here, on the test's own thread: the first picture decoded on another one crashes this test machine.
        val scene = System.getenv("HARBOUR_SCENE")?.let { BitmapFactory.decodeFile(it) } ?: Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF335577.toInt()) }
        house.picture = ByteArrayOutputStream().also { Bitmap.createScaledBitmap(scene, 1280, 720, true).compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        BitmapFactory.decodeByteArray(house.picture, 0, house.picture!!.size)
        server = StandIn(on = house::answer)
        Hub.prefs.edit().putString("bg.mode", "PLAIN").putString("ha.url", server.url).putString("ha.token", "ha-token").commit()
        Hub.house.pictures.clear()
        actions.route("/api/room", JSONObject().put("room", "Den").put("chips", JSONArray(listOf("light.lamp", "climate.den"))))
        actions.route("/api/cameras", JSONObject().put("cameras", JSONArray(listOf("camera.front", "camera.back", "camera.bell", "nonsense")))
            .put("callers", JSONArray("""[{"sensor":"binary_sensor.bell_visitor","name":"Bell","ring":true,"camera":"camera.bell","full":"camera.front","on":true},{"sensor":"binary_sensor.front_person","name":"Front","ring":false,"camera":"camera.front","full":"camera.front","on":false}]""")))
        looper.idle()
    }

    @After fun leave() {
        Hub.prefs.edit().clear().commit()
        Hub.house.restart()
        looper.idleFor(Duration.ofSeconds(61))
        server.close()
    }

    private fun stills(camera: String) = house.asked.count { it.startsWith("still $camera ") }

    @Test fun `cameras under the controls, one opens full screen, and the battery one is left asleep`() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val root = c.get().window.decorView
        System.getenv("HARBOUR_SCENE")?.let { val b = BitmapFactory.decodeFile(it); find(root, Backdrop::class.java)!!.show(b, Art.frosted(b, dev.sysmoon.harbour.ui.Shade.DARK)) }
        until("cameras") { Hub.cameras.map { it.name } == listOf("Front", "Back", "Bell") }
        assertEquals("nothing is fetched until someone looks", 0, house.asked.size)
        looper.idleFor(Duration.ofSeconds(1))
        send({ c.get().dispatchKeyEvent(it) }, KeyEvent.KEYCODE_DPAD_DOWN)
        val panel = find(root, Dock::class.java)!!
        assertTrue(panel.up); assertTrue(panel.spoken, panel.spoken.startsWith("Lamp, On"))
        until("pictures") { Hub.house.pictures.cameras == setOf("camera.front", "camera.back") }
        until("they move") { stills("camera.front") >= 2 }
        assertEquals("not woken for a glance", 0, stills("camera.bell"))
        assertTrue(house.asked.none { "SECRET" in it })
        // The power button, with the panel up.
        root.dispatchWindowVisibilityChanged(View.GONE)
        Thread.sleep(400); looper.idle()
        val asleep = house.asked.size
        Thread.sleep(1_900); looper.idle()
        assertEquals("nobody's looking", asleep, house.asked.size)
        root.dispatchWindowVisibilityChanged(View.VISIBLE)
        until("and on again") { house.asked.size > asleep }
        send({ c.get().dispatchKeyEvent(it) }, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)
        shot(root, "v4-panel"); assertEquals("Back, Camera, OK: Full screen", panel.spoken)
        send({ c.get().dispatchKeyEvent(it) }, KeyEvent.KEYCODE_DPAD_CENTER)
        val sent = shadowOf(c.get()).nextStartedActivity
        assertEquals(CameraActivity::class.java.name, sent.component!!.className); assertEquals("camera.back", sent.getStringExtra("camera"))
        send({ c.get().dispatchKeyEvent(it) }, KeyEvent.KEYCODE_BACK)
        assertFalse(panel.up)
        looper.idleFor(Duration.ofSeconds(3)); Thread.sleep(300)
        val quiet = house.asked.size
        looper.idleFor(Duration.ofSeconds(10)); Thread.sleep(1_800)
        assertEquals("nothing is fetched once it's closed", quiet, house.asked.size)
        c.pause().stop().destroy()
    }

    @Test fun `a battery camera's last picture is there next time, without waking it`() {
        val kept = File(Hub.app.filesDir, "seen/camera.bell.jpg")
        Hub.house.pictures.put("camera.front", BitmapFactory.decodeByteArray(house.picture, 0, house.picture!!.size), battery = false)
        Hub.house.pictures.put("camera.bell", BitmapFactory.decodeByteArray(house.picture, 0, house.picture!!.size), battery = true)
        until("kept") { kept.length() > 0 }
        assertFalse("the others have a new one in a moment", File(Hub.app.filesDir, "seen/camera.front.jpg").exists())
        kept.setLastModified(System.currentTimeMillis() - 86_400_000L)
        Hub.house.pictures.clear()
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        until("cameras") { Hub.cameras.size == 3 }
        looper.idleFor(Duration.ofSeconds(1))
        send({ c.get().dispatchKeyEvent(it) }, KeyEvent.KEYCODE_DPAD_DOWN)
        until("yesterday's picture") { "camera.bell" in Hub.house.pictures }
        assertEquals(640, Hub.house.pictures["camera.bell"]!!.width)
        assertEquals(kept.lastModified(), Hub.house.pictures.at("camera.bell"))
        assertEquals("and it slept through", 0, stills("camera.bell"))
        shot(c.get().window.decorView, "v5-bell")
        c.pause().stop().destroy()
    }

    @Test fun `full screen shows pictures while video starts, keeps them if it can't, and changes camera`() {
        val c = Robolectric.buildActivity(CameraActivity::class.java, CameraActivity.of(Hub.app, "camera.front")).setup()
        val root = c.get().window.decorView
        until("asks for video") { "stream camera.front" in house.asked }
        until("pictures meanwhile") { stills("camera.front") >= 3 }
        assertTrue(house.asked.any { it == "still camera.front width=1280&height=720" })
        shot(root, "v4-camera")
        send({ c.get().dispatchKeyEvent(it) }, KeyEvent.KEYCODE_DPAD_LEFT)
        until("round to the last one") { stills("camera.bell") >= 1 }
        assertFalse("never asks a battery camera for video", "stream camera.bell" in house.asked)
        val before = stills("camera.front")
        Thread.sleep(700)
        assertTrue("and leaves the first alone", stills("camera.front") - before <= 1)
        send({ c.get().dispatchKeyEvent(it) }, KeyEvent.KEYCODE_BACK)
        assertTrue(c.get().isFinishing)
        c.pause().stop().destroy()
    }

    private fun windows(s: Context) = Shadow.extract<ShadowWindowManagerImpl>(s.getSystemService(WindowManager::class.java)).views

    @Test fun `the doorbell appears over anything, never takes a press, and holding Home opens the camera`() {
        val screen = shadowOf(Hub.app.getSystemService(android.os.PowerManager::class.java)) as ShadowPowerManager
        screen.turnScreenOn(true)
        val c = Robolectric.buildService(RemoteService::class.java).create()
        val s = c.get()
        fun call(name: String, vararg a: Any?) = RemoteService::class.java.declaredMethods.first { it.name == name }.apply { isAccessible = true }.invoke(s, *a)
        call("onServiceConnected")
        until("listens with nobody looking") { house.listening == 1 }
        house.put("binary_sensor.front_person", "on")
        looper.idleFor(Duration.ofMillis(300)); Thread.sleep(200); looper.idle()
        assertTrue("people are off", windows(s).isEmpty())

        house.put("binary_sensor.bell_visitor", "on")
        until("the card") { windows(s).singleOrNull() is Doorstep }
        val card = windows(s).single() as Doorstep
        val flags = (card.layoutParams as WindowManager.LayoutParams).flags
        assertTrue(flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0 && flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        assertFalse("every other button still goes to the film", call("onKeyEvent", KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)) as Boolean)
        until("its picture") { "camera.bell" in Hub.house.pictures }
        (card.layoutParams as WindowManager.LayoutParams).let { assertEquals("at the top, in the middle", android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL, it.gravity) }
        shot(card, "v4-doorbell", Doorstep.W.toInt(), Doorstep.H.toInt())

        call("onKeyEvent", KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HOME)); looper.idleFor(Duration.ofMillis(600))
        call("onKeyEvent", KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HOME)); looper.idle()
        val sent: Intent = shadowOf(s).nextStartedActivity
        assertEquals("camera.front", sent.getStringExtra("camera")); assertNull("and not home as well", shadowOf(s).nextStartedActivity)
        assertTrue(windows(s).isEmpty())

        house.put("binary_sensor.bell_visitor", "off"); Thread.sleep(8_100); house.put("binary_sensor.bell_visitor", "on")
        until("again for the next visitor") { windows(s).size == 1 }
        call("toggle"); assertEquals("the panel is up as well", 2, windows(s).size)
        call("onKeyEvent", KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HOME)); looper.idleFor(Duration.ofMillis(600))
        call("onKeyEvent", KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HOME)); looper.idle()
        assertEquals("camera.front", shadowOf(s).nextStartedActivity.getStringExtra("camera"))
        until("and it makes way for the picture") { windows(s).isEmpty() }

        house.put("binary_sensor.bell_visitor", "off"); Thread.sleep(8_100); house.put("binary_sensor.bell_visitor", "on")
        until("and the one after") { windows(s).size == 1 }
        looper.idleFor(Duration.ofSeconds(21))
        until("goes by itself") { windows(s).isEmpty() }

        screen.turnScreenOn(false)
        s.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        looper.idleFor(Duration.ofSeconds(61))
        until("stops listening when the TV is off") { house.put("light.lamp", "off", "{}"); house.listening == 0 }
        call("onUnbind", null as Intent?)
        assertNull(Hub.overlay)
    }

    @Test fun `on the home screen the doorbell needs no service`() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        until("connected") { house.listening == 1 }
        house.put("binary_sensor.bell_visitor", "on")
        val card = find(c.get().window.decorView, Doorstep::class.java)!!
        until("the card") { card.visibility == View.VISIBLE && card.notice?.camera == "camera.bell" }
        c.pause().stop().destroy()
    }

    @Test fun `the phone page is offered cameras and bells`() {
        val found = actions.route("/api/house", JSONObject().put("url", server.url).put("token", "ha-token"))
        val cameras = found.getJSONArray("cameras").let { a -> List(a.length()) { a.getJSONObject(it) } }
        assertEquals("the doorbell first, by its own name", listOf("camera.bell" to "Bell", "camera.front" to "Front"), cameras.map { it.getString("id") to it.getString("name") })
        assertEquals(listOf(true to false, false to true), cameras.map { it.getBoolean("bell") to it.getBoolean("live") })
        assertEquals("the same without giving the token again", found.toString(), actions.route("/api/house/look", JSONObject()).toString())
        assertEquals(listOf("Bell" to true, "Front" to false), found.getJSONArray("callers").let { a -> List(a.length()) { a.getJSONObject(it) } }.map { it.getString("name") to it.getBoolean("on") })
        assertEquals("""["camera.front","camera.back","camera.bell"]""", actions.route("/api/state", JSONObject()).getJSONObject("house").getJSONArray("cameras").toString())
    }
}
