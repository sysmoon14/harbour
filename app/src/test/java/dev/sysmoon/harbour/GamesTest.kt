package dev.sysmoon.harbour

import android.app.Activity
import android.app.UiModeManager
import android.view.InputDevice
import android.hardware.display.DisplayManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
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
import com.limelight.binding.video.MediaCodecDecoderRenderer
import com.limelight.nvstream.NvConnectionListener
import com.limelight.nvstream.input.ControllerPacket
import com.limelight.nvstream.jni.MoonBridge
import com.limelight.preferences.PreferenceConfiguration
import dev.sysmoon.harbour.core.Agreed
import dev.sysmoon.harbour.core.GameHost
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.GameSet
import dev.sysmoon.harbour.core.GamingPc
import dev.sysmoon.harbour.core.HowToPlay
import dev.sysmoon.harbour.core.PcGame
import dev.sysmoon.harbour.core.PcInfo
import dev.sysmoon.harbour.core.PcSaysNo
import dev.sysmoon.harbour.core.Asking
import dev.sysmoon.harbour.core.Finding
import dev.sysmoon.harbour.core.GameAbout
import dev.sysmoon.harbour.core.Refusal
import dev.sysmoon.harbour.core.SteamGame
import dev.sysmoon.harbour.core.SteamHost
import dev.sysmoon.harbour.core.SteamLibrary
import dev.sysmoon.harbour.core.SteamNow
import dev.sysmoon.harbour.ui.DetailsPage
import dev.sysmoon.harbour.ui.LibraryPage
import dev.sysmoon.harbour.core.TvLook
import dev.sysmoon.harbour.core.TvPass
import dev.sysmoon.harbour.core.TvPicture
import dev.sysmoon.harbour.core.WrongPin
import dev.sysmoon.harbour.game.Den
import dev.sysmoon.harbour.game.Dial
import dev.sysmoon.harbour.game.GameActivity
import dev.sysmoon.harbour.game.GameSettings
import dev.sysmoon.harbour.game.Line
import dev.sysmoon.harbour.game.Streaming
import dev.sysmoon.harbour.game.TvMode
import dev.sysmoon.harbour.link.GamesLink
import dev.sysmoon.harbour.play.Panel
import dev.sysmoon.harbour.setup.SetupActions
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.Curtain
import dev.sysmoon.harbour.ui.Toast
import org.json.JSONObject
import org.junit.After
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodecList
import org.robolectric.shadows.ShadowSystemProperties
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
    /** Another device has something running, which only comes out when it's asked for something else. */
    @Volatile var busy = false
    /** It has been asked to start something, and takes until this is open. */
    @Volatile var shut: java.util.concurrent.CountDownLatch? = null
    override fun start(game: PcGame, running: Boolean, wish: HowToPlay, extra: String): Agreed { up(); asked += (if (running) "back to " else "start ") + game.id; shut?.await(); no?.let { throw it }; if (busy && "rlConfirmReplace=1" !in extra) throw PcSaysNo(410, "An app is already running"); busy = false; this.running = game.id; this.wish = wish; return Agreed(ByteArray(16), 1, "rtsp://x") }
    override fun quit() { up(); asked += "quit"; quitting?.await(); running = 0 }
    @Volatile var quitting: java.util.concurrent.CountDownLatch? = null
    override fun pair(pin: String, name: String): GamingPc { asked += "pair"; val end = SystemClock.elapsedRealtime(); val mine = lines; while (typed.isEmpty()) { Thread.sleep(10); if (end < 0) break; if (lines != mine) throw IOException("hung up") }; val t = typed; typed = ""; if (t != pin) throw WrongPin(); return pc.copy(cert = "cert") }
    @Volatile private var lines = 0
    override fun hangUp() { asked += "hung up"; lines++ }

    private fun box(top: Int, low: Int): ByteArray {
        val b = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        Canvas(b).drawRect(0f, 0f, 300f, 400f, android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 120f, 400f, top, low, android.graphics.Shader.TileMode.CLAMP) })
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}

/** The plugin on it, which isn't there unless a test says so. */
internal class FakeSteam(private val pc: FakePc) : SteamHost {
    @Volatile var there = false
    @Volatile var nods: Refusal? = Refusal.NOBODY
    @Volatile var asks = false
    @Volatile var taken = emptyMap<String, String>()
    @Volatile var library = SteamLibrary.NONE
    val asked = CopyOnWriteArrayList<String>()
    private fun up() { if (!there || !pc.awake) throw IOException("nobody") }
    override fun asks(): Boolean { up(); return asks }
    override fun library(): SteamLibrary { up(); asked += "library"; return library }
    override fun now(): SteamNow { up(); asked += "now"; return SteamNow(library.mark, taken) }
    override fun about(id: String): GameAbout { up(); asked += "about $id"; return GameAbout("Two teams of five fight over a map, and every match is another story. ".repeat(3), "Valve", listOf("MOBA", "Strategy", "Multiplayer")) }
    override fun ask(pin: String, name: String): Refusal? { up(); asked += "ask"; if (nods == null) pc.typed = pin; return nods }
    override fun picture(address: String): ByteArray {
        up(); asked += address
        val kind = address.split('/')[1]
        val (w, h) = when (kind) { "cover" -> 300 to 450; "wide" -> 920 to 430; "hero" -> 1920 to 1080; else -> 800 to 200 }
        val hue = (address.hashCode() and 0xFFFF) % 360f
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val p = android.graphics.Paint(1)
        if (kind == "logo") { p.textSize = 150f; p.color = -1; p.typeface = android.graphics.Typeface.DEFAULT_BOLD; c.drawText("LOGO", 40f, 160f, p) }
        else {
            p.shader = android.graphics.LinearGradient(0f, 0f, w * .4f, h.toFloat(), android.graphics.Color.HSVToColor(floatArrayOf(hue, .7f, .75f)), android.graphics.Color.HSVToColor(floatArrayOf((hue + 50) % 360, .8f, .25f)), android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p); p.shader = null; p.color = 0x55FFFFFF; c.drawCircle(w * .7f, h * .35f, h * .22f, p)
            if (kind != "hero") { p.color = -1; p.textSize = h * .11f; c.drawText(kind, w * .08f, h * .9f, p) }
            // Its edges, to see whether any of it has been cut off.
            if (kind == "wide") { p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = 8f; c.drawRect(14f, 14f, w - 14f, h - 14f, p) }
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}

/** A TV that can be told how to look: it keeps one style for HDR and one for everything else, as the real one does. */
internal class FakeTv : TvPicture {
    @Volatile var there = false
    @Volatile var hdr = false
    @Volatile var dead = false
    val styles = java.util.concurrent.ConcurrentHashMap(mapOf(false to 23, true to 24))
    val told = CopyOnWriteArrayList<String>()
    private fun up() { if (dead) throw IOException("no answer") }
    override fun here() = there
    override fun begin(): Asking { up(); told += "code"; return Asking("me", "key", "1") }
    override fun grant(a: Asking, code: String): TvPass { up(); if (code != "4821") throw IOException("That isn't the code"); return TvPass(a.id, a.key, 7, 9) }
    override fun look(style: Int) { up(); told += "$style"; styles[hdr] = style }
    override fun gaming(): Boolean { up(); return styles[hdr] in setOf(6, 12) }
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
    internal lateinit var steam: FakeSteam
    internal lateinit var tv: FakeTv
    /** What the TV's own command line was given, and whether anybody has said yes to that, or would. */
    protected val ran = CopyOnWriteArrayList<String>()
    @Volatile protected var allowed = false
    /** Said yes to, without ticking the box. */
    @Volatile protected var once = false
    @Volatile protected var yes = true
    protected lateinit var den: Den
    protected var at: ActivityController<out Activity>? = null
    protected val woken = CopyOnWriteArrayList<String>()
    protected val a get() = at!!.get()

    @Before fun start() {
        settled()
        Later.start(looper)
        Pads.clear(); ShadowBridge.clear()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, UsbDriverService::class.java))
        ShadowMediaCodecList.reset()
        for ((name, type) in listOf("c2.nvidia.avc.decoder" to "video/avc", "c2.nvidia.hevc.decoder" to "video/hevc"))
            ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName(name).setIsHardwareAccelerated(true).setCapabilities(MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(MediaFormat.createVideoFormat(type, 1920, 1080)).setProfileLevels(arrayOf(MediaCodecInfo.CodecProfileLevel())).setColorFormats(intArrayOf(1)).build()).build())
        pc = FakePc(apollo)
        Dial.to = { _, p -> pc.also { if (p.cert.isNotEmpty()) it.pc = p } }
        steam = FakeSteam(pc)
        tv = FakeTv(); Dial.tv = { tv }; ran.clear(); allowed = false; once = false; TvMode.pace = 0
        Dial.shell = { _, what, patience -> if (!allowed && patience == 0) throw dev.sysmoon.harbour.core.Adb.NotAllowed(); if (!yes) throw IOException("closed"); allowed = !once; ran += what
            Regex("settings put system (\\S+) (\\S+)").matchEntire(what)?.let { android.provider.Settings.System.putString(app.contentResolver, it.groupValues[1], it.groupValues[2]) }; "" }
        Dial.steam = { _, _ -> steam }
        Dial.wake = { woken += it.name; pc.awake = true }
        Dial.look = { _, _ -> if (pc.awake) listOf(apollo.copy(cert = "")) else emptyList() }
        Dial.at = { _, address -> listOf(apollo.copy(cert = "")).filter { address == it.address } }
        GameActivity.PAUSE = 20; GamesLink.PAUSE = 20
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").commit()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
        den = Den(app)
        den.forget()
        den.look = GameLook(); den.tv = null; den.listed = false; den.calm = TvLook.AI; den.owe(true, false); den.owe(false, false)
        dev.sysmoon.harbour.ui.Glass.behind(null)
    }

    @After fun stop() { at?.pause()?.stop()?.destroy(); Pads.clear(); den.forget(); Hub.prefs.edit().clear().commit() }

    /** Harbour starts afresh for each of these, and reads what it knew about the PC while they're under way. On a busy machine that came so late that it found the test's own, and put another list of games in its place. */
    private fun settled() {
        val all = java.util.concurrent.CyclicBarrier(3)
        fun here() = runCatching { all.await(20, java.util.concurrent.TimeUnit.SECONDS) }
        // Two threads do the reading, so with both of them here there's nothing left to read.
        repeat(2) { Hub.io.execute { here() } }
        here()
    }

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
    @Suppress("UNCHECKED_CAST") protected val rows get() = Chooser::class.java.getDeclaredField("choices").apply { isAccessible = true }.get(list) as List<dev.sysmoon.harbour.ui.Choice>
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
        if (had) { den.pc = apollo; den.games = pc.all; den.played = mapOf("3" to 5_000L) }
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
        assertEquals("[OK] Wake and play", Hub.cards(Hub.GAMES).first().hint)
        assertTrue(woken.isEmpty())
        key(above, above, down, right, right, right, down, right, right, right, right, ok)
        assertEquals(GameSettings.TOP, list.kind); shot("games-pc")
        // It's slow to. Asked again meanwhile, it's still the first time of asking.
        val by = java.util.concurrent.ConcurrentHashMap.newKeySet<Thread>(); Dial.wake = { woken += it.name; by += Thread.currentThread() }
        choose("wake"); assertEquals("Waking it\u2026", list.picked!!.label); shot("games-pc-waking")
        key(ok); val soon = woken.size; until("it goes on asking") { woken.size > soon + 4 }; assertEquals("and only one of them is", 1, by.size); pc.awake = true
        until("it's awake") { Hub.games.awake == true }
        assertEquals(listOf("Apollo"), woken.distinct()); assertFalse(Hub.games.waking)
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

    @Test fun `a Philips TV's game mode is set up with the code it shows`() {
        tv.there = true; tv.styles[false] = 6; tv.styles[true] = 12
        home(); key(KeyEvent.KEYCODE_MENU); choose(GameSettings.TOP)
        until("this TV has one") { rows.any { it.id == "mode" } }; assertEquals("Off", rows.first { it.id == "mode" }.note); assertTrue(rows.none { it.id == "calm" })
        choose("mode"); until("the TV shows it") { list.kind == GameSettings.CODE }; assertNull("it's nobody's PIN", list.person); shot("games-mode-code")
        "1111".forEach { key(KeyEvent.KEYCODE_0 + (it - '0')) }; until("that wasn't it") { list.complaint == "That isn't the code" }; assertEquals(0, list.digits); assertNull(den.tv)
        "4821".forEach { key(KeyEvent.KEYCODE_0 + (it - '0')) }; until("it's on") { list.kind == GameSettings.TOP && rows.any { it.id == "mode" && it.note == "On" } }
        assertEquals("me", den.tv!!.id); assertEquals("mode", list.picked!!.id); shot("games-mode-on")
        assertEquals("a TV that was left in it all the time isn't now", 23, tv.styles[false]); assertFalse(den.owes(false)); assertTrue("and HDR's turn comes with something in HDR", den.owes(true))
        choose("calm"); until("another") { den.calm == TvLook.NATURAL }; until("at once") { tv.styles[false] == 3 }; assertEquals("Natural", list.picked!!.note)
        key(above); choose("mode"); until("off again") { den.tv == null && rows.any { it.id == "mode" && it.note == "Off" } }; assertTrue(rows.none { it.id == "calm" })
        tv.dead = true; choose("mode"); until("it says so") { toast == "no answer" }; assertEquals(GameSettings.TOP, list.kind)
    }

    @Test fun `a Shield is told a game is coming before it opens`() {
        org.robolectric.shadows.ShadowBuild.setManufacturer("NVIDIA"); android.provider.Settings.System.putString(app.contentResolver, "allm_enable_apps", "com.limelight.noir,dev.sysmoon.harbour")
        home(); key(KeyEvent.KEYCODE_MENU); choose(GameSettings.TOP); until("it can") { rows.any { it.id == "mode" } }
        yes = false; choose("mode"); until("it said no") { list.kind == "gaming-allow" && list.picked!!.label == "OK" }; assertFalse(den.listed); shot("games-mode-no"); key(ok); assertEquals(GameSettings.TOP, list.kind)
        yes = true; once = true; choose("mode"); until("only for now") { list.kind == "gaming-allow" && list.picked!!.label == "OK" }; assertFalse(den.listed); shot("games-mode-once"); key(ok)
        once = false; choose("mode"); until("on") { den.listed && list.kind == GameSettings.TOP }
        fun apps() = android.provider.Settings.System.getString(app.contentResolver, "allm_enable_apps")
        until("only while there's a game") { apps() == "com.limelight.noir" }; key(back, back, back); assertFalse(list.open); looper.idleFor(Duration.ofSeconds(1))
        while (sent() != null) Unit
        key(above, above, down, right, right, right, down); looper.idleFor(Duration.ofSeconds(1)); key(ok); until("there it goes") { sent() != null }; assertEquals("com.limelight.noir,dev.sysmoon.harbour", apps())
        // Something went wrong with that game, and it never took itself off.
        at!!.pause().resume(); until("so it's done here") { apps() == "com.limelight.noir" }
        // And if the TV has stopped listening, the game still opens.
        yes = false; looper.idleFor(Duration.ofSeconds(1)); key(ok); until("all the same") { sent() != null }
    }

    @Test fun `with the plugin on the PC, one press there lets this TV in`() {
        steam.there = true; steam.asks = true; steam.nods = Refusal.NO
        home(had = false)
        key(KeyEvent.KEYCODE_MENU); choose(GameSettings.TOP)
        until("it's found") { list.picked?.id == "pc:apollo" }
        key(ok)
        until("somebody said no") { list.picked?.id == "again" }
        assertEquals("", Hub.games.pin); assertNull(Hub.games.pc)
        steam.nods = null
        key(ok)
        until("it's in") { Hub.games.pc != null }
        assertEquals(2, steam.asked.count { it == "ask" })
    }

    // With the plugin on it, there's the whole of Steam.

    private val dota = SteamGame("570", 570, "Dota 2", here = true, steam = true, played = 1_788_025_000, minutes = 5412, released = 1_373_328_000, score = 81, art = "chwl-1")
    private val kart = SteamGame("15013955706812366848", 3495708971, "Mario Kart World", here = true, played = 1_788_000_000, art = "cw-2")
    private val gone = SteamGame("1942280", 1942280, "Brotato", steam = true, released = 1_687_478_400, score = 96, couch = true, art = "chwl-3")
    /** A couple of games on the PC, plenty that could be, and one that Steam has been told to hide. */
    private fun shelf() {
        steam.there = true
        val names = listOf("Celeste", "Hades", "Hollow Knight", "Portal 2", "Stardew Valley", "Terraria", "Unravel Two", "Vampire Survivors", "Balatro", "Cuphead", "Dead Cells", "Factorio", "Inside", "Limbo", "Outer Wilds", "Rocket League", "Slay the Spire", "Subnautica", "Tunic", "Yakuza 0")
        steam.library = SteamLibrary(listOf(dota, kart, gone) + names.mapIndexed { i, n -> SteamGame("${1000 + i}", 1000L + i, n, here = i < 6, steam = true, minutes = i * 37, released = 1_400_000_000L + i * 20_000_000, couch = i % 4 == 0, art = "chwl-$i") }, setOf(400L), "one")
        pc.all = listOf(PcGame(1, "Desktop", uuid = "a"), PcGame(9, "Steam Big Picture", uuid = "b"), PcGame(7, "Dota 2", uuid = "c", from = "steam:570"), PcGame(8, "Mario Kart World", uuid = "d", from = "steam:3495708971"), PcGame(5, "Not For You", uuid = "e", from = "steam:400")) +
            names.take(6).mapIndexed { i, n -> PcGame(100 + i, n, uuid = "g$i", from = "steam:${1000 + i}") }
    }
    private fun library() { shelf(); home(); until("Steam's games are here") { Hub.games.games.size == 25 } }
    private fun toGames() { key(above, above, down, right, right, right, down); looper.idleFor(Duration.ofSeconds(1)) }
    private fun land(what: String) = until(what) { a.window.decorView.draw(Canvas(Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888))); Hub.art.lettered(Hub.games.all.first { it.title == "Dota 2" }) != null }

    @Test fun `with the plugin on the PC there's everything in Steam, but nothing it hides`() {
        library()
        val rows = Hub.shelves[Hub.GAMES]
        assertEquals(listOf("Recently played", "Ready to play", "Play together", "Also on Apollo"), rows.map { it.title })
        assertEquals(listOf("All 25 games", "Dota 2", "Mario Kart World", "Apollo"), rows[0].cards.map { it.title })
        assertEquals("10 installed on Apollo", rows[0].cards[0].meta)
        assertTrue(Hub.games.all.none { it.title == "Not For You" })
        toGames(); land("its pictures"); looper.idleFor(Duration.ofSeconds(3)); shot("games-library")
        // Its own hero is behind it, and its lettering is up as it opens.
        key(ok)
        val i = sent()!!
        assertEquals(7, i.getIntExtra("game", 0))
        assertTrue("its lettering", File(i.getStringExtra("logo")!!).exists())
        shot("games-library-opening")
        // It's all still there with the PC asleep and Harbour started again.
        assertEquals(25, dev.sysmoon.harbour.core.Game.all(den.games, den.library, den.played).size)
    }

    @Test fun `a game's card is the shape of its picture, wherever it is`() {
        shelf(); pc.running = 7; steam.taken = mapOf("1001" to "Alex"); home()
        until("one's running") { Hub.cards(Hub.GAMES).any { it.now == "Playing now" } }
        toGames(); land("its pictures"); until("its card") { Hub.shelves[Hub.GAMES].flatMap { it.cards }.filter { "/wide/" in it.art }.all { Hub.art.card(it) != null } }
        val made = Hub.art.card(Hub.games.all.first { it.title == "Dota 2" })!!
        assertTrue("it has its name on it", made.named)
        assertEquals("all of it is there", 920f / 430f, made.bitmap.width / made.bitmap.height.toFloat(), .02f)
        looper.idleFor(Duration.ofSeconds(1)); shot("games-shape")
        // Along to the end of a long row, where the highlighted one is always whole.
        key(down); repeat(9) { key(right) }; looper.idleFor(Duration.ofSeconds(1)); shot("games-shape-end")
        val games = Hub.games.all.toList()
        val browse = find(dev.sysmoon.harbour.ui.Browse::class.java)
        browse.search(false); browse.type("a"); browse.show(games.take(3), "9 results", under = listOf("Your games" to games.drop(3).take(6), "Apps" to Hub.cards(Hub.APPS).take(3)))
        until("all of those") { games.take(9).all { it.art.isEmpty() || Hub.art.card(it) != null } }
        browse.move(dev.sysmoon.harbour.core.Dir.RIGHT); repeat(6) { browse.move(dev.sysmoon.harbour.core.Dir.RIGHT) }
        looper.idleFor(Duration.ofSeconds(1)); shot("games-search")
        browse.close()
        try {
            dev.sysmoon.harbour.ui.Kit.dress(true)
            val rail = find(dev.sysmoon.harbour.ui.Rail::class.java)
            rail.dress(); looper.idleFor(Duration.ofSeconds(1)); shot("games-shape-child")
        } finally { dev.sysmoon.harbour.ui.Kit.dress(false) }
    }

    @Test fun `the collections made in Steam are there too, and a big one has a page`() {
        shelf()
        val l = steam.library
        steam.library = SteamLibrary(l.games + (0 until 30).map { SteamGame("${5000 + it}", 5000L + it, "Older game %02d".format(it), steam = true) }, l.hidden, "sets",
            listOf(GameSet("To finish", setOf("1942280", "570")), GameSet("Old ones", (5000 until 5030).map { "$it" }.toSet())))
        home(); until("Steam's games are here") { Hub.games.games.size == 55 }
        val rows = Hub.shelves[Hub.GAMES]
        assertEquals(listOf("Recently played", "Ready to play", "Play together", "To finish", "Old ones", "Also on Apollo"), rows.map { it.title })
        assertEquals(listOf("Dota 2", "Brotato"), rows[3].cards.map { it.title })
        toGames(); key(down, down, down); looper.idleFor(Duration.ofSeconds(1)); shot("games-collection")
        key(down); repeat(24) { key(right) }; key(ok)
        val page = find(LibraryPage::class.java)
        assertTrue(page.open); assertEquals("Older game 00", page.picked!!.title)
        looper.idleFor(Duration.ofSeconds(1)); shot("games-collection-page")
        // One that's gone from Steam is gone from here.
        key(back)
        steam.library = SteamLibrary(steam.library.games, l.hidden, "none")
        Hub.games.refresh(now = true)
        until("they're gone") { Hub.shelves[Hub.GAMES].none { it.title == "To finish" } }
    }

    @Test fun `going through them all, and one that isn't on the PC`() {
        library(); toGames()
        key(left, ok)
        val page = find(LibraryPage::class.java)
        assertTrue(page.open); assertEquals("Balatro", page.picked!!.title)
        until("the covers") { a.window.decorView.draw(Canvas(Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888))); steam.asked.count { "/cover/" in it } > 15 }
        shot("games-all")
        key(right, ok)
        val about = find(DetailsPage::class.java)
        assertTrue(about.open)
        until("what it's about") { about.now!!.about?.overview?.isNotEmpty() == true }
        assertEquals("Brotato", about.now!!.card.title)
        assertEquals(listOf("shop"), about.now!!.buttons.map { it.id }); assertEquals("Not installed", about.now!!.going)
        shot("games-about-gone")
        assertNull(sent())
        key(ok); assertEquals("Steam itself, to put it there", 9, sent()!!.getIntExtra("game", 0))
    }

    @Test fun `one that somebody else in the family is playing says so`() {
        shelf(); steam.taken = mapOf("570" to "Alex"); home()
        until("Steam has said so") { Hub.cards(Hub.GAMES).any { it.now == "In use" } }
        val c = Hub.cards(Hub.GAMES).first { it.title == "Dota 2" }
        assertTrue(c.meta, c.meta.startsWith("Alex is playing"))
        toGames(); key(ok)
        val about = find(DetailsPage::class.java)
        assertTrue("it says why, rather than starting it", about.open); assertNull(sent())
        until("what it's about") { about.now!!.about?.overview?.isNotEmpty() == true }
        assertEquals(listOf("ask", "play", "looks"), about.now!!.buttons.map { it.id }); assertEquals("Alex is playing", about.now!!.going)
        looper.idleFor(Duration.ofSeconds(3)); shot("games-about-taken")
        // They've finished.
        steam.taken = emptyMap()
        key(ok)
        until("it's free") { about.now!!.buttons.map { it.id } == listOf("play", "looks") }
        assertEquals("", about.now!!.going); shot("games-about")
        key(ok); assertEquals(7, sent()!!.getIntExtra("game", 0))
    }

    @Test fun `a page that's open hears that a game is free, though it's nowhere on the home screen`() {
        shelf()
        steam.library = SteamLibrary(steam.library.games + (0 until 30).map { SteamGame("${5000 + it}", 5000L + it, "Older game $it", here = true, steam = true, played = 1_787_000_000L - it, art = "c-$it") }, emptySet(), "two")
        pc.all = pc.all + (0 until 30).map { PcGame(500 + it, "Older game $it", uuid = "o$it", from = "steam:${5000 + it}") }
        steam.taken = mapOf("1005" to "")
        home(); until("Steam's games are here") { Hub.games.games.size > 50 }
        val c = Hub.games.all.first { it.title == "Terraria" }
        assertTrue("it isn't on any shelf", Hub.shelves[Hub.GAMES].none { r -> r.cards.any { it.title == "Terraria" } })
        a.javaClass.getDeclaredMethod("look", dev.sysmoon.harbour.core.Card::class.java).apply { isAccessible = true }.invoke(a, c)
        val about = find(DetailsPage::class.java)
        until("its page") { about.open && about.now!!.going == "Somebody else in the family is playing" }
        steam.taken = emptyMap()
        Hub.games.refresh(now = true)
        until("it's free") { about.now!!.going == "" && about.now!!.buttons.first().id == "play" }
    }

    @Test fun `its own picture is behind the home screen`() {
        shelf(); home(); until("Steam's games are here") { Hub.games.games.size == 25 }
        toGames()
        val director = a.javaClass.getDeclaredField("director").apply { isAccessible = true }.get(a) as dev.sysmoon.harbour.bg.Director
        val c = Hub.cards(Hub.GAMES).first { it.title == "Dota 2" }
        until("it's been made") { director.kept(c)!!.exists() }
        assertTrue(steam.asked.any { it.startsWith("steam:570/hero/") })
        until("it's up") { "${director.javaClass.getDeclaredField("up").apply { isAccessible = true }.get(director)}".startsWith("game steam:570/hero/") }
        looper.idleFor(Duration.ofSeconds(3)); shot("games-library-behind")
    }

    @Test fun `asleep it's all still there, and without the plugin it goes back to what there was`() {
        shelf(); den.library = steam.library; den.games = pc.all; den.pc = apollo; pc.awake = false
        home(had = false); until("it's here") { Hub.games.games.size == 25 }
        until("it's asleep") { Hub.games.awake == false }
        assertTrue(steam.asked.isEmpty())
        assertEquals("[OK] Wake and play", Hub.cards(Hub.GAMES).first { it.title == "Dota 2" }.hint)
        pc.awake = true; steam.there = false
        repeat(6) { n -> Hub.games.refresh(now = true); until("it has answered") { !Hub.games.javaClass.getDeclaredField("asking").apply { isAccessible = true }.getBoolean(Hub.games) }; if (n == 0) assertEquals("it may only be starting", 25, Hub.games.games.size) }
        assertEquals(11, Hub.games.games.size)
    }

    @Test fun `searching finds them wherever they are`() {
        library()
        key(above, above); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SEARCH)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SEARCH))
        assertEquals(listOf("Brotato"), Finding.here("brot", Hub.games.all.toList()).map { it.title })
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
        until("it says how many there are") { toast.startsWith("2 controllers. ") }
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
        assertEquals("Player 2 left", toast)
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

    @Test fun `a Shield doesn't get to make Home of a controller's own button in a game`() {
        Pads.plug(11); Pads.plug(12)
        val service = Robolectric.setupService(RemoteService::class.java)
        val hears = RemoteService::class.java.getDeclaredMethod("onKeyEvent", KeyEvent::class.java).apply { isAccessible = true }
        fun press(pad: Int, down: Boolean, code: Int = KeyEvent.KEYCODE_BUTTON_MODE) = hears.invoke(service, Pads.key(pad, code, down)) as Boolean
        // With nothing on, the TV can do as it likes with it.
        assertFalse(press(11, true)); assertFalse(press(11, false))
        play(); playing(); seen()
        until("the game has said it's on") { press(11, true) }
        looper.idleFor(Duration.ofMillis(100)); assertTrue(press(11, false)); looper.idle()
        assertEquals("a tap is Steam's", ControllerPacket.SPECIAL_BUTTON_FLAG, last(0).buttons and ControllerPacket.SPECIAL_BUTTON_FLAG); assertFalse(panel.open)
        looper.idleFor(Duration.ofMillis(300)); assertEquals(0, last(0).buttons)
        assertFalse("every other button goes straight there", press(11, true, KeyEvent.KEYCODE_BUTTON_A))
        assertTrue(press(12, true)); looper.idleFor(Duration.ofSeconds(1)); assertTrue("holding it is the menu", panel.open)
        assertTrue(press(12, false)); looper.idle(); assertTrue(panel.open)
        assertTrue(press(12, true)); looper.idle(); assertFalse(panel.open)
        // The end of a press goes where the start of it did, whatever has happened since.
        at!!.pause(); surfaceGone(); at!!.stop(); until("the game has gone") { !Line.playing }
        assertTrue(press(12, false)); assertFalse(press(12, true)); assertFalse(press(12, false))
        assertNull("nobody went home", shadowOf(service).peekNextStartedActivity())
    }

    @Test fun `it can be left running, or closed`() {
        play(); playing(); seen()
        until("it says there's nothing to play with") { toast == "No controller yet. Switch one on to join." }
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

    private fun stream() = a.javaClass.getDeclaredField("stream").apply { isAccessible = true }.get(a)
    /** The PC has stopped sending, without a word. */
    private fun drops(error: Int = -1) { val s = stream(); a.javaClass.getDeclaredMethod("broke", s.javaClass, Int::class.java).apply { isAccessible = true }.invoke(a, s, error) }
    private val lit get() = a.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    @Test fun `one that has gone to sleep in the middle of a game is left asleep until somebody asks`() {
        play(); playing(); seen(); looper.idleFor(Duration.ofSeconds(40))
        pc.awake = false; drops(); assertEquals("Lost Apollo for a moment", curtain.line)
        until("it gives it a moment") { panel.kind == "stuck" }
        assertEquals("Apollo isn't answering", panel.title()); shot("game-gone")
        assertTrue("they may have only just put it to sleep", woken.isEmpty())
        pick("again"); playing(starts = 2); assertEquals("now they've asked", listOf("Apollo"), woken.distinct())
        // Only the network, for a second.
        seen(); looper.idleFor(Duration.ofSeconds(40)); woken.clear(); drops(); playing(starts = 3); assertTrue(woken.isEmpty()); assertFalse(panel.open)
    }

    @Test fun `what's pressed on a controller while the game comes back is meant for the game`() {
        Pads.plug(11); Pads.remote(5); play(pad = 11); playing(); seen(); looper.idleFor(Duration.ofSeconds(40))
        drops(); key(KeyEvent.KEYCODE_BUTTON_B, pad = 11); key(back, pad = 11); assertFalse("they were only playing", a.isFinishing)
        playing(starts = 2); seen()
        key(back); pick("picture"); pick("tall:720"); key(KeyEvent.KEYCODE_BUTTON_B, pad = 11); assertFalse("nor out of the menu they've just left", a.isFinishing)
        playing(starts = 3); seen()
        drops(); looper.idleFor(Duration.ofSeconds(1)); key(back); assertTrue("the remote is how to leave", a.isFinishing)
        at!!.pause().stop().destroy()
        // Before there has been a game, B is as good as any way to change your mind.
        Pads.clear(); Pads.plug(11); pc.awake = false; Dial.wake = {}; play(pad = 11); until("waking") { curtain.line == "Waking Apollo" }
        key(KeyEvent.KEYCODE_BUTTON_B, pad = 11); assertTrue(a.isFinishing)
    }

    @Test fun `a question stays up whatever the controller's own button says, and lets the TV go to sleep`() {
        Pads.plug(11); pc.no = PcSaysNo(400, "Failed"); play(pad = 11); assertTrue(lit)
        until("it's said") { panel.kind == "stuck" }; assertFalse("nobody may be there", lit)
        until("the game has said it's on") { Line.guide(11, true) }; looper.idleFor(Duration.ofMillis(200)); Line.guide(11, false); looper.idle()
        assertTrue("there's nothing behind it", panel.open)
        // The door comes and goes. It's still up to them.
        val asked = pc.asked.count { it.startsWith("start") }
        at!!.pause().stop(); looper.idleFor(Duration.ofSeconds(30)); at!!.restart().start().resume(); looper.idleFor(Duration.ofSeconds(1))
        assertEquals("stuck", panel.kind); assertEquals(asked, pc.asked.count { it.startsWith("start") })
        pc.no = null; pick("again"); assertTrue(lit); playing(); seen(); assertTrue(lit)
    }

    @Test fun `backing out as it starts doesn't leave it running on the PC`() {
        val shut = java.util.concurrent.CountDownLatch(1); pc.shut = shut
        play(); until("it's on its way") { "start 3" in pc.asked }
        key(back); assertTrue(a.isFinishing); shut.countDown(); pc.shut = null
        until("closed again") { "quit" in pc.asked }; assertEquals(0, pc.running); assertTrue("nobody has played it", den.played.isEmpty())
        at!!.pause().stop().destroy()
        // It had got as far as being closed to make room, and no further.
        pc.asked.clear(); ShadowBridge.clear(); pc.running = 2; val slow = java.util.concurrent.CountDownLatch(1)
        play(); until("it asks") { panel.kind == "busy" }; steam.there = false; pc.quitting = slow
        pick("instead"); until("closing the other") { "quit" in pc.asked }; key(back); slow.countDown(); pc.quitting = null
        repeat(20) { looper.idleFor(Duration.ofMillis(50)); Thread.sleep(20) }
        assertTrue("and no other is begun", pc.asked.none { it.startsWith("start") })
        at!!.pause().stop().destroy()
        // One that was running already isn't theirs to close, nor is one they went Home from.
        pc.asked.clear(); ShadowBridge.clear(); pc.running = 3; val again = java.util.concurrent.CountDownLatch(1); pc.shut = again
        play(); until("going back to it") { "back to 3" in pc.asked }; key(back); again.countDown(); pc.shut = null
        repeat(20) { looper.idleFor(Duration.ofMillis(50)); Thread.sleep(20) }; assertEquals(3, pc.running); assertTrue("quit" !in pc.asked)
    }

    @Test fun `a blocked port isn't a PC that's asleep`() {
        ShadowBridge.shut = MoonBridge.ML_PORT_FLAG_TCP_48010 or MoonBridge.ML_PORT_FLAG_UDP_48010 or MoonBridge.ML_PORT_FLAG_UDP_48000
        play(); until("it's said") { panel.kind == "stuck" }
        assertEquals("Can't get through to Apollo", panel.title()); shot("game-blocked")
        assertEquals("It's awake, but its firewall may be blocking port TCP 48010.", panel.about())
        ShadowBridge.shut = MoonBridge.ML_PORT_FLAG_UDP_47999; pick("again"); until("the next one") { panel.kind == "stuck" }
        assertTrue(panel.about(), panel.about().endsWith("UDP 47999."))
    }

    @Test fun `a PC that's moved to a cable is woken by that`() {
        val now = apollo.copy(mac = "0A:0B:0C:0D:0E:0F")
        Dial.to = { _, _ -> pc.also { it.pc = now } }
        play(); playing(); until("it's written down") { den.pc?.mac == now.mac }; assertEquals("and nothing else is", apollo.copy(mac = now.mac), den.pc)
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

    @Test fun `what another device is playing isn't closed without asking either`() {
        pc.busy = true
        play()
        until("it asks") { panel.kind == "busy" }
        assertEquals("Something else is running", panel.title()); shot("game-busy-other")
        pick("instead"); playing()
        assertEquals(listOf("start 3", "start 3"), pc.asked.filter { it != "hung up" })
    }

    @Test fun `somebody else in the family has the last copy`() {
        steam.there = true; steam.taken = mapOf("570" to "Alex")
        pc.all = listOf(PcGame(3, "Dota 2", uuid = "x", from = "steam:570"))
        den.library = SteamLibrary(listOf(SteamGame("570", 570, "Dota 2", here = true, steam = true)), emptySet(), "one")
        play(title = "Dota 2")
        until("it says so") { panel.kind == "taken" }
        assertEquals("Alex is playing", panel.title()); shot("game-taken")
        assertTrue(pc.asked.none { it.startsWith("start") })
        pick("again"); until("it's still so") { panel.kind == "taken" && panel.open && steam.asked.count { it == "now" } == 2 }
        steam.taken = emptyMap()
        pick("again"); playing()
        until("it's remembered by what doesn't change") { den.played.keys == setOf("x") }
    }

    private fun sentAs() = a.javaClass.getDeclaredField("stream").apply { isAccessible = true }.get(a).let { s -> s.javaClass.getDeclaredField("decoder").apply { isAccessible = true }.get(s) }
        .let { d -> MediaCodecDecoderRenderer::class.java.getDeclaredField("prefs").apply { isAccessible = true }.get(d) as PreferenceConfiguration }.videoFormat

    @Test fun `what a stick says is heard at once, whatever has the remote`() {
        play(); playing(); seen()
        val root = a.window.decorView.let { v -> View::class.java.getDeclaredMethod("getViewRootImpl").apply { isAccessible = true }.invoke(v) }
        fun heard() = root.javaClass.getDeclaredField("mUnbufferedInputSource").apply { isAccessible = true }.getInt(root) and InputDevice.SOURCE_CLASS_JOYSTICK != 0
        assertTrue(heard())
        key(back); assertTrue(panel.open); assertTrue("with the menu open", heard())
        key(back); assertTrue("and gone again", heard())
    }

    @Test fun `a TV that has more lines than it says is sent as many as it can show`() {
        ShadowMediaCodecList.reset()
        for ((name, type) in listOf("c2.nvidia.avc.decoder" to "video/avc", "c2.nvidia.hevc.decoder" to "video/hevc"))
            ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName(name).setIsHardwareAccelerated(true).setCapabilities(MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(MediaFormat.createVideoFormat(type, 3840, 2160)).setProfileLevels(arrayOf(MediaCodecInfo.CodecProfileLevel().apply { profile = 1; level = 0x10000 })).setColorFormats(intArrayOf(1)).build()).build())
        shadowOf(app.getSystemService(UiModeManager::class.java)).currentModeType = Configuration.UI_MODE_TYPE_TELEVISION
        ShadowSystemProperties.override("vendor.display-size", "3840x2160")
        try { play(); playing(); assertEquals(2160, pc.wish!!.height) } finally { ShadowSystemProperties.reset() }
        assertEquals(PreferenceConfiguration.FormatOption.FORCE_HEVC, sentAs())
        assertEquals("one that hasn't", 1080, Streaming.screen(app, app.getSystemService(DisplayManager::class.java).getDisplay(0)))
        assertEquals("the newer way for a big one", PreferenceConfiguration.FormatOption.FORCE_HEVC, Streaming.preferences(GameLook(), 2160).videoFormat)
        assertEquals("and whatever suits for the rest", PreferenceConfiguration.FormatOption.AUTO, Streaming.preferences(GameLook(), 1080).videoFormat)
    }

    @Test fun `a TV that couldn't show it is sent something plainer, for a day or until it's told otherwise`() {
        den.look = GameLook(tall = 2160)
        den.plain = System.currentTimeMillis() + 3_600_000
        play(); playing()
        assertEquals(1080, pc.wish!!.height); assertFalse(pc.wish!!.hdr)
        assertEquals(PreferenceConfiguration.FormatOption.FORCE_H264, sentAs())
        den.look = GameLook(tall = 720); assertEquals(0, den.plain)
    }

    @Test fun `what the PC says of its HDR is kept for next time`() {
        play(); playing()
        val s = a.javaClass.getDeclaredField("stream").apply { isAccessible = true }.get(a)
        val news = a.javaClass.declaredClasses.first { it.simpleName == "News" }.declaredConstructors.first().apply { isAccessible = true }.newInstance(a, a.javaClass.getDeclaredField("turn").apply { isAccessible = true }.get(a), s) as NvConnectionListener
        val said = ByteArray(26) { it.toByte() }
        news.setHdrMode(true, said)
        until("it's kept") { said.contentEquals(den.hdr) }
        news.setHdrMode(false, null); looper.idle()
        assertTrue("going back to an ordinary picture says nothing of it", said.contentEquals(den.hdr))
        news.setHdrMode(true, null)
        until("it says nothing any more") { den.hdr == null }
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

    private fun hdr(on: Boolean) {
        val news = a.javaClass.declaredClasses.first { it.simpleName == "News" }.declaredConstructors.first().apply { isAccessible = true }.newInstance(a, a.javaClass.getDeclaredField("turn").apply { isAccessible = true }.get(a), a.javaClass.getDeclaredField("stream").apply { isAccessible = true }.get(a)) as NvConnectionListener
        news.setHdrMode(on, if (on) ByteArray(26) else null); looper.idle()
    }

    @Test fun `a Philips TV has its picture for games while there's one on, and its own after`() {
        den.tv = TvPass("me", "key", 7, 9); play(); playing(); assertTrue("not before there's a picture", tv.told.isEmpty())
        tv.hdr = true; hdr(true); seen(); until("in HDR") { tv.styles[true] == 12 }; assertEquals("the other is as it was", 23, tv.styles[false]); assertTrue("in case it all stops here", den.owes(true))
        // The game stops sending it, and then does again.
        tv.hdr = false; hdr(false); until("without") { tv.styles[false] == 6 }; tv.hdr = true; hdr(true)
        val stops = ShadowBridge.stops; key(back); pick("house")
        until("back to how it was") { tv.styles[true] == 24 }; until("and only then does the picture go") { a.isFinishing }; until("stopped") { ShadowBridge.stops == stops + 1 }
        assertFalse(den.owes(true)); assertTrue("which the home screen sees to", den.owes(false))
    }

    @Test fun `Home from a game puts the TV's picture back too, and a TV that says nothing keeps nobody waiting`() {
        den.tv = TvPass("me", "key", 7, 9); play(); playing(); seen(); until("a game's") { tv.styles[false] == 6 }
        at!!.pause(); assertEquals("before anything else is up", 23, tv.styles[false]); assertFalse(den.owes(false))
        // It was only the door.
        at!!.resume(); until("again") { tv.styles[false] == 6 }
        tv.dead = true; key(back); pick("house"); until("home all the same") { a.isFinishing }; assertTrue("for later", den.owes(false))
    }

    @Test fun `it doesn't say it's on when a Shield won't have it`() {
        den.listed = true; android.provider.Settings.System.putString(app.contentResolver, "allm_enable_apps", "a.b,dev.sysmoon.harbour")
        val m = TvMode(app); m.load(); assertTrue(m.on); m.settle(false); assertFalse(m.on); assertFalse(den.listed)
    }

    @Test fun `a Shield is shown the same key each time`() {
        // Android's own way with keys, which isn't quite what a computer does.
        assertTrue(java.security.KeyFactory.getInstance("RSA").provider.toString(), java.security.KeyFactory.getInstance("RSA").provider.name.contains("onscrypt") || java.security.KeyFactory.getInstance("RSA").provider.name.contains("OpenSSL"))
        val key = den.adb(); assertEquals(key.public, den.adb().public); assertArrayEquals(key.sign(ByteArray(20) { 7 }), den.adb().sign(ByteArray(20) { 7 }))
    }

    @Test fun `a game takes itself off a Shield's list as it goes`() {
        // It's been set up, so it has its key: making one can take longer than a game waits for the TV.
        den.adb()
        allowed = true; den.listed = true; android.provider.Settings.System.putString(app.contentResolver, "allm_enable_apps", "a.b,dev.sysmoon.harbour"); play(); playing(); seen()
        assertTrue(ran.isEmpty()); key(back); pick("house"); until("home") { a.isFinishing }; assertEquals("a.b", android.provider.Settings.System.getString(app.contentResolver, "allm_enable_apps"))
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
    @Suppress("UNCHECKED_CAST") private fun Panel.about() = (javaClass.getDeclaredField("about").apply { isAccessible = true }.get(this) as List<String>).joinToString(" ")
}
