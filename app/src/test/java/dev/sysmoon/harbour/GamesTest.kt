package dev.sysmoon.harbour

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import com.limelight.binding.input.driver.UsbDriverService
import com.limelight.nvstream.input.ControllerPacket
import com.limelight.nvstream.jni.MoonBridge
import dev.sysmoon.harbour.core.Agreed
import dev.sysmoon.harbour.core.GameHost
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.GamingPc
import dev.sysmoon.harbour.core.HowToPlay
import dev.sysmoon.harbour.core.PcGame
import dev.sysmoon.harbour.core.PcInfo
import dev.sysmoon.harbour.core.PcSaysNo
import dev.sysmoon.harbour.core.WrongPin
import dev.sysmoon.harbour.game.Den
import dev.sysmoon.harbour.game.Dial
import dev.sysmoon.harbour.game.GameActivity
import dev.sysmoon.harbour.game.GameSettings
import dev.sysmoon.harbour.game.Line
import dev.sysmoon.harbour.link.GamesLink
import dev.sysmoon.harbour.play.Panel
import dev.sysmoon.harbour.setup.SetupActions
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.Curtain
import dev.sysmoon.harbour.ui.Toast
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodecList
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** A PC that's only pretending, and what it has been asked. */
internal class FakePc(var pc: GamingPc) : GameHost {
    val asked = CopyOnWriteArrayList<String>()
    @Volatile var awake = true
    @Volatile var paired = true
    @Volatile var running = 0
    @Volatile var no: PcSaysNo? = null
    @Volatile var typed = ""
    @Volatile var wish: HowToPlay? = null
    @Volatile var all = listOf(PcGame(1, "Desktop"), PcGame(2, "Hades II"), PcGame(3, "It Takes Two"), PcGame(4, "Overcooked! All You Can Eat"))
    private fun up() { if (!awake) throw IOException("asleep") }
    override fun info(wait: Int): PcInfo { up(); return PcInfo(pc.id, pc.name, pc.mac, paired, running, "7.1.431.-1", "3.23.0.74", 0x301, pc.secure) }
    override fun games(knows: Boolean): List<PcGame> { up(); return all }
    override fun poster(id: Int): ByteArray? { up(); return if (id == 2) box(0xFF7A1F2B.toInt(), 0xFFE58A3C.toInt()) else if (id == 3) box(0xFF1E5E8C.toInt(), 0xFFF2C14E.toInt()) else box(0xFF808080.toInt(), 0xFF808080.toInt()) }
    override fun start(game: PcGame, running: Boolean, wish: HowToPlay, extra: String): Agreed { up(); asked += (if (running) "back to " else "start ") + game.id; no?.let { throw it }; this.running = game.id; this.wish = wish; return Agreed(ByteArray(16), 1, "rtsp://x") }
    override fun quit() { up(); asked += "quit"; running = 0 }
    override fun pair(pin: String, name: String): GamingPc { asked += "pair"; val end = SystemClock.elapsedRealtime(); while (typed.isEmpty()) { Thread.sleep(10); if (end < 0) break }; val t = typed; typed = ""; if (t != pin) throw WrongPin(); return pc.copy(cert = "cert") }
    override fun hangUp() { asked += "hung up" }

    private fun box(top: Int, low: Int): ByteArray {
        val b = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        Canvas(b).drawRect(0f, 0f, 300f, 400f, android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 120f, 400f, top, low, android.graphics.Shader.TileMode.CLAMP) })
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}

/** What both halves of it are tested with. Android 11's, as the controllers are. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi", shadows = [ShadowPad::class, ShadowPads::class, ShadowShake::class, ShadowBridge::class], instrumentedPackages = ["com.limelight.nvstream.jni"])
abstract class GamesCase {
    protected val looper = shadowOf(Looper.getMainLooper())
    protected val app get() = RuntimeEnvironment.getApplication()
    protected val apollo = GamingPc("apollo", "Apollo", "192.168.1.20", "02:11:22:33:44:55", "cert")
    internal lateinit var pc: FakePc
    protected lateinit var den: Den
    protected var at: ActivityController<out Activity>? = null
    protected val woken = CopyOnWriteArrayList<String>()
    protected val a get() = at!!.get()

    @Before fun start() {
        Later.start(looper)
        Pads.clear(); ShadowBridge.clear()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, UsbDriverService::class.java))
        ShadowMediaCodecList.reset()
        for ((name, type) in listOf("c2.nvidia.avc.decoder" to "video/avc", "c2.nvidia.hevc.decoder" to "video/hevc"))
            ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName(name).setIsHardwareAccelerated(true).setCapabilities(MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(MediaFormat.createVideoFormat(type, 1920, 1080)).setProfileLevels(arrayOf(MediaCodecInfo.CodecProfileLevel())).setColorFormats(intArrayOf(1)).build()).build())
        pc = FakePc(apollo)
        Dial.to = { _, p -> pc.also { if (p.cert.isNotEmpty()) it.pc = p } }
        Dial.wake = { woken += it.name; pc.awake = true }
        Dial.look = { _, _ -> if (pc.awake) listOf(apollo.copy(cert = "")) else emptyList() }
        Dial.at = { _, address -> listOf(apollo.copy(cert = "")).filter { address == it.address } }
        GameActivity.PAUSE = 20; GamesLink.PAUSE = 20
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").commit()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
        den = Den(app)
        den.forget()
        den.look = GameLook()
        dev.sysmoon.harbour.ui.Glass.behind(null)
    }

    @After fun stop() { at?.pause()?.stop()?.destroy(); Pads.clear(); den.forget(); Hub.prefs.edit().clear().commit() }

    protected fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what\nAsked: ${pc.asked}\n" + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").joinToString("\n") { it.msg + (it.throwable?.stackTraceToString() ?: "") })
    }
    protected fun key(vararg codes: Int, pad: Int = -1, holdMs: Long = 40) = codes.forEach { code ->
        val t = SystemClock.uptimeMillis()
        fun one(action: Int, at: Long, again: Int) = if (pad >= 0) Pads.key(pad, code, action == KeyEvent.ACTION_DOWN, again) else KeyEvent(t, at, action, code, again)
        a.dispatchKeyEvent(one(KeyEvent.ACTION_DOWN, t, 0))
        if (holdMs >= 500) a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        a.dispatchKeyEvent(one(KeyEvent.ACTION_UP, t + holdMs, 0))
    }
    protected val ok = KeyEvent.KEYCODE_DPAD_CENTER; protected val right = KeyEvent.KEYCODE_DPAD_RIGHT; protected val left = KeyEvent.KEYCODE_DPAD_LEFT
    protected val above = KeyEvent.KEYCODE_DPAD_UP; protected val down = KeyEvent.KEYCODE_DPAD_DOWN; protected val back = KeyEvent.KEYCODE_BACK
    protected fun <T : View> find(type: Class<T>): T = seek(a.window.decorView, type)!!
    protected fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    protected val list get() = find(Chooser::class.java)
    protected fun choose(id: String) { repeat(14) { if (list.picked?.id == id) return key(ok); key(down) }; throw AssertionError("no $id in the list") }
    protected fun sent(): Intent? = shadowOf(a).nextStartedActivity
    protected fun shot(name: String) {
        val view = a.window.decorView
        looper.idleFor(Duration.ofSeconds(1))
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(4) { view.draw(Canvas(b)); looper.idleFor(Duration.ofMillis(600)) }
        b.eraseColor(0xFF000000.toInt())
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name-30.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    protected val toast get() = find(Toast::class.java).let { t -> t.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(t) as String }
}

/** Games from a PC: their place on the home screen, and the PC in the settings. */
class GamesTest : GamesCase() {
    /** Harbour as it starts on a TV that already has a PC, or hasn't. */
    private fun home(had: Boolean = true) {
        if (had) { den.pc = apollo; den.games = pc.all; den.played = mapOf(3 to 5L) }
        Hub.javaClass.getDeclaredField("games").apply { isAccessible = true }.set(null, GamesLink(app))
        at = Robolectric.buildActivity(HomeActivity::class.java).setup()
        Hub.games.restore()
        looper.idleFor(Duration.ofSeconds(1))
        if (had) until("the PC has answered") { Hub.games.awake != null }
    }

    @Test fun `there are no games without a PC to play them on`() {
        home(had = false)
        assertTrue(Hub.GAMES in Hub.gone)
        Hub.games.refresh(now = true)
        assertTrue(Hub.cards(Hub.GAMES).isEmpty())
    }

    @Test fun `games have a tab of their own, and whoever pressed OK is player one`() {
        Pads.plug(11); Pads.plug(12)
        home()
        assertFalse(Hub.GAMES in Hub.gone)
        until("the boxes are here") { Hub.cards(Hub.GAMES).count { it.art.isNotEmpty() } == 2 }
        assertEquals("played last comes first", listOf("It Takes Two", "Desktop", "Hades II", "Overcooked! All You Can Eat", "Apollo"), Hub.cards(Hub.GAMES).map { it.title })
        // From the tabs, along past Live TV and Films & shows.
        key(above, above, down, right, right, right, down)
        looper.idleFor(Duration.ofSeconds(1)); shot("games")
        key(KeyEvent.KEYCODE_BUTTON_A, pad = 12)
        val i = sent()!!
        assertEquals(GameActivity::class.java.name, i.component!!.className)
        assertEquals(3, i.getIntExtra("game", 0))
        assertEquals("It Takes Two", i.getStringExtra("title"))
        assertEquals(12, i.getIntExtra("pad", -1))
        assertTrue("something to look at meanwhile", File(i.getStringExtra("behind")!!).exists())
        assertTrue(find(Curtain::class.java).up)
        shot("games-opening")
    }

    @Test fun `one that's running comes first, and holding OK can close it`() {
        pc.running = 4
        home()
        until("it's first") { Hub.cards(Hub.GAMES).first().title == "Overcooked! All You Can Eat" }
        key(above, above, down, right, right, right, down)
        key(ok, holdMs = 700)
        assertEquals("game", list.kind); shot("games-running")
        choose("close")
        until("it's closed") { "quit" in pc.asked && Hub.cards(Hub.GAMES).none { it.now.isNotEmpty() } }
        assertTrue(toast, toast.endsWith("is closed"))
    }

    @Test fun `asleep, its games are still there, and nothing wakes it but being asked to`() {
        pc.awake = false
        home()
        assertEquals(false, Hub.games.awake)
        assertEquals(5, Hub.cards(Hub.GAMES).size)
        assertEquals("OK wakes Apollo and plays it", Hub.cards(Hub.GAMES).first().hint)
        assertTrue(woken.isEmpty())
        key(above, above, down, right, right, right, down, right, right, right, right, ok)
        assertEquals(GameSettings.TOP, list.kind); shot("games-pc")
        choose("wake")
        until("it's awake") { Hub.games.awake == true }
        assertEquals(listOf("Apollo"), woken.distinct())
        key(back); assertFalse("it wasn't the settings that led here", list.open)
    }

    @Test fun `a PC is found, and lets this TV in once the PIN has been typed there`() {
        home(had = false)
        key(KeyEvent.KEYCODE_MENU); choose(GameSettings.TOP)
        until("it's found") { list.picked?.id == "pc:apollo" }
        shot("games-found"); key(ok)
        until("it has been asked") { "pair" in pc.asked }
        shot("games-pin")
        assertEquals(4, Hub.games.pin.length)
        pc.typed = "nope"
        until("that wasn't it") { list.picked?.id == "again" }
        shot("games-pin-wrong")
        key(ok)
        until("it has been asked again") { pc.asked.count { it == "pair" } == 2 }
        pc.typed = Hub.games.pin
        until("it's in") { Hub.games.pc != null }
        assertFalse(list.open)
        until("its games are here") { Hub.cards(Hub.GAMES).size == 5 }
        assertFalse(Hub.GAMES in Hub.gone)
        assertEquals("cert", den.pc!!.cert)
        // And its settings, from the TV's.
        key(KeyEvent.KEYCODE_MENU); choose(GameSettings.TOP); looper.idleFor(Duration.ofSeconds(1))
        key(right); assertEquals(2160, Hub.games.look.tall)
        until("it's kept") { den.look.tall == 2160 }
        choose("forget"); choose("forget")
        assertTrue(Hub.GAMES in Hub.gone)
        until("it's forgotten") { den.pc == null }
    }

    @Test fun `a phone can do all of that too`() {
        home(had = false)
        val phone = SetupActions { false }
        fun ask(path: String, vararg with: Pair<String, Any>): JSONObject {
            val out = java.util.concurrent.FutureTask { phone.route("/api/games/$path", JSONObject(mapOf(*with))).getJSONObject("games") }
            Thread(out).start()
            until("an answer") { out.isDone }
            return out.get()
        }
        assertEquals("Apollo", ask("find").getJSONArray("found").getJSONObject(0).getString("name"))
        assertTrue(runCatching { ask("find", "address" to "10.0.0.9") }.isFailure)
        assertEquals(1, ask("find", "address" to "http://192.168.1.20/").getJSONArray("found").length())
        val s = ask("pair", "id" to "apollo")
        assertEquals(4, s.getString("pin").length); assertEquals("Apollo", s.getString("to")); assertEquals("https://192.168.1.20:47990/pin", s.getString("page"))
        pc.typed = s.getString("pin")
        until("it's in") { Hub.games.pc != null }
        assertEquals("Apollo", ask("child", "on" to true).getString("name")); assertTrue(Hub.games.forChild)
        ask("forget"); assertNull(Hub.games.pc)
    }
}

/** The game itself: getting to it, everybody playing it, and its menu. */
class GameScreenTest : GamesCase() {
    private lateinit var holder: SurfaceHolder
    private val frame = Rect(0, 0, 1920, 1080)

    private fun play(game: Int = 3, title: String = "It Takes Two", pad: Int = -1) {
        den.pc = apollo; den.games = pc.all
        at = Robolectric.buildActivity(GameActivity::class.java, GameActivity.of(app, game, title, "", pad, false)).setup()
        val calls = shadowOf(find(SurfaceView::class.java)).fakeSurfaceHolder.callbacks.toList()
        val surface = Surface(android.graphics.SurfaceTexture(0))
        holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, m, args ->
            when (m.name) {
                "getSurface" -> surface
                "getSurfaceFrame" -> frame
                "setFixedSize" -> { frame.set(0, 0, args[0] as Int, args[1] as Int); calls.forEach { it.surfaceChanged(holder, 1, frame.width(), frame.height()) }; null }
                else -> null
            }
        } as SurfaceHolder
        calls.forEach { it.surfaceCreated(holder); it.surfaceChanged(holder, 1, frame.width(), frame.height()) }
    }
    private fun surfaceGone() = shadowOf(find(SurfaceView::class.java)).fakeSurfaceHolder.callbacks.toList().forEach { it.surfaceDestroyed(holder) }
    private val panel get() = find(Panel::class.java)
    private val curtain get() = find(Curtain::class.java)
    private fun pick(id: String) { repeat(14) { if (panel.picked?.id == id) return key(ok); key(down) }; throw AssertionError("no $id in ${panel.kind}") }
    private fun playing(starts: Int = 1) = until("it's playing") { ShadowBridge.starts == starts && ShadowBridge.arrived.isNotEmpty() || ShadowBridge.starts == starts && Pads.here.isEmpty() }
    /** The first of the picture. */
    private fun seen() { a.javaClass.getDeclaredMethod("arrived").apply { isAccessible = true }.invoke(a); looper.idleFor(Duration.ofSeconds(1)) }
    private fun last(player: Int) = ShadowBridge.states.last { it.number == player }

    @Test fun `everybody plays, and whoever chose it is player one`() {
        Pads.plug(11); Pads.plug(12); Pads.remote(5)
        play(pad = 12)
        playing()
        assertEquals(listOf("start 3"), pc.asked.filter { it.startsWith("start") })
        assertEquals("the PC knows how many before the game does", 2, pc.wish!!.pads)
        assertEquals(1920 to 1080, pc.wish!!.width to pc.wish!!.height)
        assertEquals(listOf(0, 1), ShadowBridge.arrived.sorted())
        until("it says how many there are") { toast.startsWith("2 controllers are playing.") }
        shot("game-starting")
        seen(); assertFalse(curtain.up)
        a.dispatchKeyEvent(Pads.key(12, KeyEvent.KEYCODE_BUTTON_A, true)); a.dispatchKeyEvent(Pads.key(11, KeyEvent.KEYCODE_BUTTON_B, true))
        a.dispatchGenericMotionEvent(Pads.sticks(11, MotionEvent.AXIS_X to -1f))
        assertEquals(ControllerPacket.A_FLAG, last(0).buttons)
        assertEquals(ControllerPacket.B_FLAG, last(1).buttons); assertTrue(last(1).x < -30_000); assertEquals(0, last(0).x)
        // Somebody turns up.
        Pads.plug(13)
        a.dispatchKeyEvent(Pads.key(13, KeyEvent.KEYCODE_BUTTON_X, true))
        assertEquals(ControllerPacket.X_FLAG, last(2).buttons); assertEquals("Player 3 joined", toast)
        assertFalse(a.isFinishing)
        Pads.unplug(11)
        assertEquals("Player 2's controller has gone", toast)
    }

    @Test fun `the remote's Back is the menu, and nothing pressed in it reaches the game`() {
        Pads.plug(11); Pads.plug(12, "DualSense Wireless Controller", Pads.SONY)
        play(pad = 11); playing(); seen()
        // Running along as it opens.
        a.dispatchKeyEvent(Pads.key(11, KeyEvent.KEYCODE_BUTTON_A, true)); a.dispatchGenericMotionEvent(Pads.sticks(12, MotionEvent.AXIS_Y to -1f))
        key(back)
        assertEquals("menu", panel.kind); assertTrue(panel.open)
        assertEquals("nobody is still running", 0, last(0).buttons); assertEquals(0, last(1).y)
        shot("game-menu")
        val before = ShadowBridge.sent.size
        a.dispatchKeyEvent(Pads.key(11, KeyEvent.KEYCODE_BUTTON_A, false))
        key(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_BUTTON_A, pad = 12)
        assertEquals("pads", panel.kind); shot("game-pads")
        assertEquals("Player 1", panel.picked!!.label)
        key(KeyEvent.KEYCODE_BUTTON_B, pad = 12); assertEquals("pad", panel.picked!!.id)
        // Closed by a press that the game never hears of.
        a.dispatchKeyEvent(Pads.key(12, KeyEvent.KEYCODE_BUTTON_B, true)); assertFalse(panel.open)
        a.dispatchKeyEvent(Pads.key(12, KeyEvent.KEYCODE_BUTTON_B, true, 1)); a.dispatchKeyEvent(Pads.key(12, KeyEvent.KEYCODE_BUTTON_B, false))
        assertEquals(before, ShadowBridge.sent.size)
        a.dispatchKeyEvent(Pads.key(12, KeyEvent.KEYCODE_BUTTON_B, true)); assertEquals(ControllerPacket.B_FLAG, last(1).buttons)
    }

    @Test fun `the Guide button opens it when held, wherever Android sends it`() {
        Pads.plug(11)
        play(); playing(); seen()
        a.dispatchKeyEvent(Pads.key(11, KeyEvent.KEYCODE_BUTTON_MODE, true)); looper.idleFor(Duration.ofSeconds(1))
        assertTrue(panel.open)
        a.dispatchKeyEvent(Pads.key(11, KeyEvent.KEYCODE_BUTTON_MODE, false)); assertTrue(panel.open)
        key(back); assertFalse(panel.open)
        // The TV took it for its own Home, and the Home button's service hands it back.
        until("the game has said it's on") { Line.guide(11, true) }
        looper.idleFor(Duration.ofSeconds(1)); Line.guide(11, false); looper.idle()
        assertTrue(panel.open)
        assertTrue(Line.playing)
        // Out of sight, it's the TV's again.
        at!!.pause(); surfaceGone(); at!!.stop()
        until("the TV has its button back") { !Line.guide(11, true) }
        assertFalse(Line.playing)
    }

    @Test fun `it can be left running, or closed`() {
        play(); playing(); seen()
        until("it says there's nothing to play with") { toast == "No controller is connected yet. Switch one on and it joins in." }
        key(back); pick("house")
        assertTrue(a.isFinishing)
        until("the stream has stopped") { ShadowBridge.stops == 1 }
        assertEquals(3, pc.running)
        at!!.pause().stop().destroy()

        ShadowBridge.clear(); play()
        until("it goes back to it") { "back to 3" in pc.asked }
        playing(); seen(); key(back); pick("power"); assertEquals("close", panel.kind); shot("game-close"); pick("close")
        until("it's closed") { a.isFinishing && "quit" in pc.asked }
        assertEquals(0, pc.running)
    }

    @Test fun `a PC that's asleep is woken`() {
        pc.awake = false
        Dial.wake = { woken += it.name; if (woken.size == 3) pc.awake = true }
        play()
        until("it says so") { curtain.line == "Waking Apollo" }
        shot("game-waking")
        playing()
        assertEquals(3, woken.size); assertEquals("", curtain.line)
    }

    @Test fun `one that's running already isn't closed without asking`() {
        pc.running = 2
        play()
        until("it asks") { panel.kind == "busy" }
        assertEquals("Hades II is running", panel.title()); shot("game-busy")
        assertTrue(pc.asked.none { it == "quit" })
        pick("instead"); playing()
        assertEquals(listOf("quit", "start 3"), pc.asked.filter { it != "hung up" })
        at!!.pause().stop().destroy()

        pc.asked.clear(); ShadowBridge.clear(); pc.running = 2
        play(); until("it asks") { panel.kind == "busy" }
        pick("other:2"); playing()
        assertEquals(listOf("back to 2"), pc.asked.filter { it != "hung up" })
    }

    @Test fun `what's wrong is said, and can be tried again`() {
        pc.no = PcSaysNo(400, "Failed to start the specified application")
        play()
        until("it's said") { panel.kind == "stuck" }
        shot("game-stuck")
        pc.no = null
        pick("again"); playing(); seen()
        // Then the PC hangs up, as when a game is closed over there.
        val news = a.javaClass.declaredClasses.first { it.simpleName == "News" }
        val s = a.javaClass.getDeclaredField("stream").apply { isAccessible = true }.get(a)
        a.javaClass.getDeclaredMethod("broke", s.javaClass, Int::class.java).apply { isAccessible = true }.invoke(a, s, MoonBridge.ML_ERROR_GRACEFUL_TERMINATION)
        assertTrue("$news", a.isFinishing)
    }

    @Test fun `it knows when this TV has been forgotten`() {
        pc.paired = false
        play()
        until("it's said") { panel.kind == "stuck" }
        assertEquals("Apollo doesn't know this TV", panel.title())
        pick("leave"); assertTrue(a.isFinishing)
    }

    @Test fun `a new picture starts the stream again, with everybody where they were`() {
        Pads.plug(11); Pads.plug(12)
        play(pad = 12); playing(); seen()
        key(back); pick("picture"); shot("game-picture")
        ShadowBridge.sent.clear()
        pick("tall:720"); assertFalse(panel.open)
        playing(starts = 2)
        assertEquals(720, pc.wish!!.height); assertEquals(720, den.look.tall)
        a.dispatchKeyEvent(Pads.key(12, KeyEvent.KEYCODE_BUTTON_A, true))
        assertEquals("still player one", ControllerPacket.A_FLAG, last(0).buttons)
    }

    @Test fun `the door comes and goes, and the game is still there`() {
        play(); playing(); seen()
        at!!.pause(); surfaceGone(); at!!.stop()
        until("nothing is left running here") { ShadowBridge.stops == 1 }
        at!!.restart().start().resume()
        shadowOf(find(SurfaceView::class.java)).fakeSurfaceHolder.callbacks.toList().forEach { it.surfaceChanged(holder, 1, 1920, 1080) }
        playing(starts = 2)
        assertTrue("back to 3" in pc.asked)
        // Much later, nobody was coming back to it.
        at!!.pause(); surfaceGone(); at!!.stop()
        looper.idleFor(Duration.ofMinutes(20))
        at!!.restart().start().resume()
        assertTrue(a.isFinishing)
    }

    @Test fun `a remote gets about on a desktop, and is nobody's player`() {
        Pads.remote(5)
        play(1, "Desktop"); until("it's playing") { ShadowBridge.starts == 1 }; looper.idleFor(Duration.ofSeconds(1)); seen()
        key(ok)
        assertEquals(listOf<Any?>(0x0D, -0x0D), ShadowBridge.said("key"))
        key(KeyEvent.KEYCODE_DPAD_LEFT); assertEquals(0x25, ShadowBridge.said("key")[2])
        assertTrue(ShadowBridge.arrived.isEmpty())
    }

    private fun Panel.title() = javaClass.getDeclaredField("title").apply { isAccessible = true }.get(this) as String
}
