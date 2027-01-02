package dev.sysmoon.harbour.game

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.ImageDecoder
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Messenger
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.limelight.binding.audio.AndroidAudioRenderer
import com.limelight.binding.input.ControllerHandler
import com.limelight.binding.input.KeyboardTranslator
import com.limelight.binding.input.driver.UsbDriverService
import com.limelight.binding.video.MediaCodecDecoderRenderer
import com.limelight.binding.video.MediaCodecHelper
import com.limelight.nvstream.NvConnection
import com.limelight.nvstream.NvConnectionListener
import com.limelight.nvstream.input.KeyboardPacket
import com.limelight.nvstream.jni.MoonBridge
import com.limelight.preferences.PreferenceConfiguration
import dev.sysmoon.harbour.HomeActivity
import dev.sysmoon.harbour.core.Agreed
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.GameCards
import dev.sysmoon.harbour.core.GameHost
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.GamingPc
import dev.sysmoon.harbour.core.HowToPlay
import dev.sysmoon.harbour.core.NotPaired
import dev.sysmoon.harbour.core.PcGame
import dev.sysmoon.harbour.core.PcInfo
import dev.sysmoon.harbour.core.PcSaysNo
import dev.sysmoon.harbour.core.ScreenMode
import dev.sysmoon.harbour.core.Seats
import dev.sysmoon.harbour.live.steady
import dev.sysmoon.harbour.play.Panel
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Curtain
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.Skin
import dev.sysmoon.harbour.ui.Toast
import dev.sysmoon.harbour.ui.direction
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * A game that's running on a PC in the house, full screen, in a process of its own.
 *
 * It wakes the PC if it's asleep, starts the game or goes back to it, and from then on everything everybody presses goes to
 * the PC, each controller as a player of its own. Holding Guide, or Back on the remote, brings up a menu. Leaving doesn't close
 * the game: it's still there on the PC, and on its card, until somebody says so.
 */
class GameActivity : Activity() {
    /** Everything it takes to be playing. */
    private class Stream(val conn: NvConnection, val decoder: Decoder, val pads: ControllerHandler, val since: Long = SystemClock.elapsedRealtime()) {
        @Volatile var begun = false
        /** There has been a picture. */
        var seen = false
        /** Moonlight's marks for the ports it couldn't get through, if that's what went wrong. */
        @Volatile var shut = 0
    }
    /** What has been agreed with the PC, waiting for somewhere to show it. */
    private class Ready(val plan: NvConnection.Plan, val prefs: PreferenceConfiguration, val decoder: Decoder, val look: GameLook, val hz: Float, val mode: ScreenMode?)
    /** Something else is running on it. */
    private class Busy(val game: Int) : IOException()
    /** [called] if it has been tried to wake it. */
    private class Asleep(val called: Boolean) : IOException()
    /** They've thought better of it, or something else is being done instead. */
    private class Never : IOException()
    /** Others in the family have every copy of it. */
    private class Taken(val who: String) : IOException()

    private val main = Handler(Looper.getMainLooper())
    /** What the PC is asked for, one thing after another. */
    private val asks = Executors.newSingleThreadExecutor()
    /** What the home screen is told. */
    private val tells = Executors.newSingleThreadExecutor()
    private lateinit var den: Den
    private lateinit var stage: FrameLayout
    private lateinit var video: SurfaceView
    private lateinit var curtain: Curtain
    private lateinit var figures: Figures
    private lateinit var panel: Panel
    private lateinit var toast: Toast
    private lateinit var keys: KeyboardTranslator
    private var wifi: WifiManager.WifiLock? = null

    private var game = 0
    private var title = ""
    private var pc: GamingPc? = null
    /** Whose controller chose the game. They're player one. */
    private var first = -1
    /** Who is which player. It outlasts a stream, so nobody swaps places when one starts again. */
    private val seats = Seats()
    private var look = GameLook()
    private var ready: Ready? = null
    private var stream: Stream? = null
    @Volatile private var host: GameHost? = null
    private var surface: SurfaceHolder? = null
    /** Each new go at it. News of an older one is let go. */
    @Volatile private var turn = 0
    private var gone = false
    /** When something else came over the game, and whether that was the TV going off. */
    private var left = 0L
    private var asleep = false
    /** It has already been tried again by itself. */
    private var retried = false
    /** They've been in this game, so what's pressed on a controller is meant for it, whether or not it's back yet. */
    private var played = false
    /** The PC has been asked to start it, and nobody has got as far as playing it. */
    @Volatile private var fresh = false
    private var struggling = 0L
    private var advised = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Skin.told(intent)
        Kit.load(this)
        Kit.dress(intent.getBooleanExtra(CHILD, false))
        den = Den(applicationContext)
        keys = KeyboardTranslator()
        video = SurfaceView(this)
        curtain = Curtain(this)
        figures = Figures(this)
        panel = Panel(this)
        toast = Toast(this)
        stage = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            listOf(video, figures, curtain, panel, toast).forEach(::addView)
            isFocusable = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
        }
        setContentView(stage)
        stage.requestFocus()
        @Suppress("DEPRECATION")
        stage.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        // The TV's own game mode, if it has one that Android can ask for.
        if (Build.VERSION.SDK_INT >= 30) window.setPreferMinimalPostProcessing(true)
        panel.onOpen = { on -> curtain.bare = on; if (on) toast.hush() else main.removeCallbacks(freshen) }
        video.holder.addCallback(shown)
        wifi = runCatching {
            applicationContext.getSystemService(WifiManager::class.java).createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Harbour game").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        asked(intent)
    }

    /**
     * Android keeps what a stick says until it's about to draw, which is half a frame of delay on average. Here it's to be heard
     * at once, as buttons are. It only takes this in once there's a window, and only the first time it's told.
     */
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Build.VERSION.SDK_INT >= 30) window.decorView.requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_JOYSTICK)
    }

    /** Another game was chosen while this one was still about. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Skin.told(intent)
        Kit.dress(intent.getBooleanExtra(CHILD, false))
        asked(intent)
    }

    private fun asked(i: Intent) {
        game = i.getIntExtra(GAME, 0)
        title = i.getStringExtra(TITLE).orEmpty()
        first = i.getIntExtra(PAD, -1)
        left = 0
        retried = false
        advised = false
        played = false
        fresh = false
        chosen = game
        curtain.title = title
        curtain.logo = i.getStringExtra(LOGO)?.takeIf { it.isNotEmpty() }?.let { runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(it))) }.getOrNull() }
        curtain.show(listOfNotNull(i.getStringExtra(BEHIND)?.takeIf { it.isNotEmpty() }?.let(::File)), solid = true)
        begin()
    }

    /** What's under the name while they wait. */
    private fun say(mine: Int, what: String) = main.post { if (mine == turn) curtain.line = what }

    // Getting to the game.

    /**
     * From the beginning, whatever was going on. [instead] is once they've said that what's running can be closed, and [anyway] that it's to be tried though
     * somebody else has it. By [itself], with nobody having asked, it doesn't wake the PC: they may have only just put it to sleep.
     */
    private fun begin(instead: Boolean = false, anyway: Boolean = false, itself: Boolean = false) {
        end()
        lost = false
        val mine = turn
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        panel.close()
        curtain.busy = true
        curtain.line = ""
        if (!curtain.up) { curtain.show(listOfNotNull(intent.getStringExtra(BEHIND)?.takeIf { it.isNotEmpty() }?.let(::File)), solid = true) }
        val pads = ControllerHandler.count()
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        asks.execute {
            val r = runCatching { arrange(mine, instead, anyway, itself, pads, display) }
            main.post { if (mine == turn && !gone) r.fold({ ready = it; go() }, ::refused) }
        }
    }

    private fun arrange(mine: Int, instead: Boolean, anyway: Boolean, itself: Boolean, pads: Int, display: Display?): Ready {
        telly.load()
        val look = den.look
        val safe = den.plain > System.currentTimeMillis()
        // How this TV would show it comes first, as the PC has to be told.
        MediaCodecHelper.initialize(applicationContext, chip)
        val modes = display?.supportedModes.orEmpty().map { ScreenMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
        val now = display?.mode?.let { ScreenMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
        val lines = look.lines(Streaming.screen(this, display)) { Streaming.able(it, look.fps) }.let { if (safe) minOf(1080, it) else it }
        // Some would rather the screen never blinked, and have told the TV so.
        val never = steady(this)
        val mode = if (now == null || never) now else ScreenMode.best(now, modes, lines, look.fps)
        val prefs = Streaming.preferences(look, lines)
        if (safe) prefs.videoFormat = PreferenceConfiguration.FormatOption.FORCE_H264
        val wanted = look.hdr && !safe && Streaming.hdr(display)
        val decoder = Decoder(mine, prefs, wanted)
        check(decoder.isAvcSupported || decoder.isHevcSupported) { "This TV can't show it" }
        val hdr = wanted && (decoder.isHevcMain10Hdr10Supported || decoder.isAv1Main10Supported)
        if (hdr) decoder.expectHdr(den.hdr)

        val known = den.pc ?: throw NotPaired()
        val (h, info, woken) = reach(mine, known, wake = !itself)
        val p = checkNotNull(pc)
        if (!info.paired) throw NotPaired()
        var running = info.game
        // Steam would only say so on a screen that's in another room, and nobody should close one game for another they can't have.
        if (running != game && !anyway) taken(p)?.let { throw Taken(it) }
        if (running != 0 && running != game) {
            if (!instead) throw Busy(running)
            if (mine != turn) throw Never()
            say(mine, "Closing ${called(running)}")
            h.quit()
            running = 0
        }
        say(mine, if (running == game) "" else "Starting on ${p.name}")
        val wish = HowToPlay(prefs.width, prefs.height, prefs.fps, hdr, Streaming.sound(look.speakers).surroundAudioInfo, pads, plain = info.plain && !Streaming.plus(display))
        val agreed = begin(mine, h, running == game, wish, instead, patient = woken)
        if (leaving) throw Never()
        tells.execute { den.played = den.played + ((den.games.firstOrNull { it.id == game }?.key ?: "$game") to System.currentTimeMillis()); Line.running(applicationContext, game) }
        var formats = MoonBridge.VIDEO_FORMAT_H264
        if (decoder.isHevcSupported) formats = formats or MoonBridge.VIDEO_FORMAT_H265 or if (hdr && decoder.isHevcMain10Hdr10Supported) MoonBridge.VIDEO_FORMAT_H265_MAIN10 else 0
        if (decoder.isAv1Supported) formats = formats or MoonBridge.VIDEO_FORMAT_AV1_MAIN8 or if (hdr && decoder.isAv1Main10Supported) MoonBridge.VIDEO_FORMAT_AV1_MAIN10 else 0
        val hz = mode?.hz ?: 60f
        Log.i("Harbour", "Game: ${prefs.width}x${prefs.height} at ${prefs.fps}, ${prefs.bitrate / 1000} Mbps${if (hdr) ", HDR" else ""}, on a screen at $hz Hz, with $pads controllers")
        return Ready(Streaming.plan(p, info, agreed, prefs, look.speakers, formats, hz), prefs, decoder, look, hz, mode?.takeIf { it != now })
    }

    /** The PC, awake. It's woken if it doesn't answer, if it may be, and looked for if it isn't where it was. The last of these is whether it had to be. */
    private fun reach(mine: Int, known: GamingPc, wake: Boolean): Triple<GameHost, PcInfo, Boolean> {
        val me = den.passport()
        var p = known
        fun at(it: GamingPc): GameHost { p = it; pc = it; return Dial.to(me, it).also { h -> host = h } }
        var h = at(known)
        fun here() = try { h.info().also { p = den.heard(p, it); pc = p } } catch (e: NotPaired) { throw e } catch (e: IOException) { null }
        here()?.let { return Triple(h, it, false) }
        if (wake) say(mine, "Waking ${p.name}")
        val began = SystemClock.elapsedRealtime()
        var looked = 0L
        while (mine == turn && SystemClock.elapsedRealtime() - began < if (wake) PATIENCE else A_MOMENT) {
            if (wake) Dial.wake(p)
            Thread.sleep(PAUSE)
            here()?.let { return Triple(h, it, wake) }
            // The router may have given it another address since.
            if (SystemClock.elapsedRealtime() - maxOf(began, looked) > LOOK_AFTER) {
                Dial.look(me, p).firstOrNull()?.takeIf { it.address != p.address }?.let { f -> h = at(p.copy(address = f.address, port = f.port, secure = f.secure)); den.pc = p }
                looked = SystemClock.elapsedRealtime()
            }
        }
        throw Asleep(wake)
    }

    /** Who has the last copy of it, or null if there's one to play or nobody can say. It isn't worth waiting long to hear. */
    private fun taken(p: GamingPc): String? {
        val app = den.games.firstOrNull { it.id == game }?.from?.removePrefix("steam:")?.toLongOrNull() ?: return null
        val id = den.library.games.firstOrNull { it.app == app }?.id ?: return null
        val said = FutureTask { Dial.steam(den.passport(), p).now().taken }
        Thread(said, "taken").apply { isDaemon = true }.start()
        return runCatching { said.get(WORTH, TimeUnit.MILLISECONDS)[id] }.getOrNull()
    }

    /** One that has only just woken may not have found its screen yet, so then it's asked a few times. */
    private fun begin(mine: Int, h: GameHost, running: Boolean, wish: HowToPlay, instead: Boolean, patient: Boolean): Agreed {
        var tries = if (patient) 5 else 2
        while (true) try {
            if (mine != turn) throw Never()
            if (!running) fresh = true
            // Rubylight only says what another device has running once something else is asked for, and this is how it's told that that can go.
            return h.start(den.games.firstOrNull { it.id == game } ?: PcGame(game, title), running, wish, MoonBridge.getLaunchUrlQueryParameters().orEmpty() + if (instead) "&rlConfirmReplace=1" else "")
        } catch (e: PcSaysNo) {
            fresh = false
            if (e.code == 410 && !instead) throw Busy(0)
            if (e.code != 503 || --tries == 0 || mine != turn) throw e
            Thread.sleep(PAUSE * 2)
        }
    }

    private fun called(id: Int) = den.games.firstOrNull { it.id == id }?.name ?: "another game"

    private fun refused(e: Throwable) {
        val name = pc?.name ?: "The PC"
        val mine = turn
        Log.w("Harbour", "Game: ${e.javaClass.simpleName} ${e.message}")
        when (e) {
            is Busy -> asks.execute {
                val other = called(e.game)
                main.post { if (mine == turn && !gone) halt("busy", if (e.game == 0) "Something else is running" else "$other is running", listOfNotNull(if (e.game == 0) null else Choice("other:${e.game}", "Resume"), Choice("instead", "Close it", "And play $title"), Choice("leave", "Not now")), "On $name", if (e.game == 0) "Another device started it. Closing it loses anything not saved." else "Closing it loses anything not saved.") }
            }
            is Taken -> halt("taken", GameCards.taken(e.who), listOf(Choice("again", "Check again"), Choice("anyway", "Play anyway"), Choice("leave", "Not now")), about = "Your Steam Family has no other copy.")
            is Asleep -> stuck("$name isn't answering", if (e.called) "Check it's on, and running Rubylight or Sunshine." else "It may have gone to sleep. Trying again wakes it.")
            is NotPaired -> stuck("$name doesn't know this TV", "Pair again in Settings, under Gaming PC.", again = false)
            is PcSaysNo -> stuck("$name wouldn't start it", e.message.orEmpty().ifEmpty { "It didn't say why." })
            else -> stuck("That didn't work", e.message?.takeIf { it.isNotBlank() && e is IllegalStateException } ?: "$name stopped answering.")
        }
    }

    /** It can't go on by itself. What to do about it is up to them. */
    private fun stuck(what: String, why: String, again: Boolean = true) =
        halt("stuck", what, listOfNotNull(if (again) Choice("again", "Try again") else null, Choice("leave", "Back to Harbour")), about = why)

    /** Nothing more happens until somebody has chosen. If nobody does, the TV may go to sleep as it would anywhere else. */
    private fun halt(kind: String, what: String, choices: List<Choice>, lead: String = "", about: String = "") {
        curtain.busy = false
        curtain.line = ""
        panel.show(kind, what, choices, lead = lead, about = about)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private val halted get() = panel.open && panel.kind in setOf("busy", "taken", "stuck")

    // The stream.

    /** Where it was being shown went while it was. */
    private var lost = false

    private val shown = object : SurfaceHolder.Callback {
        override fun surfaceCreated(h: SurfaceHolder) = Unit
        override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, t: Int) { surface = h; if (lost) begin() else go() }
        // Usually because they've left. If not there'll be another, and what was still being arranged can wait for that.
        override fun surfaceDestroyed(h: SurfaceHolder) { surface = null; if (stream != null) { end(); lost = true } }
    }

    /** Both halves are there: what was agreed, and somewhere to show it. */
    private fun go() {
        val r = ready ?: return
        val h = surface ?: return
        // It's stretched to the screen by the chip that shows it, which costs nothing. This comes back here if it changes anything.
        if (h.surfaceFrame.width() != r.prefs.width || h.surfaceFrame.height() != r.prefs.height) { if (sized != r) { sized = r; h.setFixedSize(r.prefs.width, r.prefs.height); return } }
        ready = null
        sized = null
        look = r.look
        val mine = turn
        PreferenceConfiguration.use(r.prefs)
        if (r.mode != null) window.attributes = window.attributes.apply { preferredDisplayModeId = r.mode.id }
        // Only a hint, and it can be going as this is said.
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) h.surface.setFrameRate(r.hz, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ALWAYS)
            else if (Build.VERSION.SDK_INT >= 30) h.surface.setFrameRate(r.hz, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
        }
        val conn = NvConnection(r.plan)
        val s = Stream(conn, r.decoder, ControllerHandler(this, conn, people, seats, r.prefs))
        stream = s
        hearing(true)
        r.decoder.setRenderTarget(h)
        curtain.line = ""
        // It says that it has begun a moment before anything can be sent, so it's this that counts.
        Thread({ val on = conn.start(AndroidAudioRenderer(applicationContext, false), r.decoder, News(mine, s)); main.post { if (mine == turn && !gone) if (on) began(s) else broke(s, 0) } }, "stream").start()
    }
    private var sized: Ready? = null

    /** Tells of its first pictures, which Moonlight's has no need to. */
    private inner class Decoder(private val mine: Int, prefs: PreferenceConfiguration, hdr: Boolean) : MediaCodecDecoderRenderer(this@GameActivity, prefs, { Log.e("Harbour", "Game: the decoder failed", it); plainly() }, 0, false, hdr, chip,
        { text -> main.post { if (mine == turn) figures.lines = if (look.figures) text.lines().filter { it.isNotBlank() } else emptyList() } }) {
        private var frames = 0
        /** It wouldn't have the picture at all. */
        @Volatile var refused = false
            private set
        override fun setup(format: Int, width: Int, height: Int, rate: Int): Int = super.setup(format, width, height, rate).also { if (it != 0) { refused = true; plainly() } }
        override fun submitDecodeUnit(data: ByteArray, length: Int, type: Int, number: Int, kind: Int, latency: Char, receivedUs: Long, queuedUs: Long): Int {
            val said = super.submitDecodeUnit(data, length, type, number, kind, latency, receivedUs, queuedUs)
            // The first of them takes a moment to come through.
            if (type == MoonBridge.BUFFER_TYPE_PICDATA && ++frames == 3) main.postDelayed({ if (mine == turn) arrived() }, 80)
            return said
        }
    }

    /** For a day: there may be a new version of something by then. Written down at once, as a decoder that fails in the middle of a game takes all of this with it. */
    private fun plainly() { runCatching { den.plain = System.currentTimeMillis() + 24 * 3_600_000L } }

    // The TV's own game mode.

    private val tv = Executors.newSingleThreadExecutor()
    private val telly by lazy { TvMode(applicationContext) }
    /** Whether the PC is sending HDR. */
    private var bright = false
    /** Which of those the TV has been told is a game, or null when it hasn't. */
    @Volatile private var gamed: Boolean? = null

    private fun gaming() {
        val b = bright
        if (!telly.on || gamed == b) return
        gamed = b
        tv.execute { telly.during(b) { gamed == b } }
    }

    /** Back to how it was, which has to be while there's still a picture. */
    private fun calm(then: () -> Unit = {}): Future<*> { val was = gamed; gamed = null; return tv.submit { telly.after(was); then() } }

    private fun arrived() {
        val s = stream ?: return
        s.seen = true
        played = true
        curtain.lift()
        gaming()
        Log.i("Harbour", "Game: a picture after ${SystemClock.elapsedRealtime() - s.since} ms")
    }

    /** What Moonlight's half has to say. Some of it comes many times a second, so that goes straight through. */
    private inner class News(private val mine: Int, private val s: Stream) : NvConnectionListener {
        private fun then(what: () -> Unit) { main.post { if (mine == turn && !gone) what() } }
        override fun stageStarting(stage: String) = Unit
        override fun stageComplete(stage: String) = Unit
        override fun stageFailed(stage: String, ports: Int, error: Int) { Log.w("Harbour", "Game: $stage failed, $error"); s.shut = ports }
        override fun connectionStarted() = Unit
        override fun connectionTerminated(error: Int) = then { broke(s, error) }
        override fun connectionStatusUpdate(status: Int) = then { struggles(status == MoonBridge.CONN_STATUS_POOR) }
        override fun displayMessage(message: String) = then { toast.say(message) }
        override fun displayTransientMessage(message: String) = then { toast.say(message) }
        override fun rumble(player: Short, low: Short, high: Short) = s.pads.handleRumble(player, low, high)
        override fun rumbleTriggers(player: Short, l: Short, r: Short) = s.pads.handleRumbleTriggers(player, l, r)
        override fun setHdrMode(on: Boolean, metadata: ByteArray?) {
            s.decoder.setHdrMode(on, metadata)
            then { bright = on; if (s.seen) gaming() }
            if (on) tells.execute { if (!den.hdr.contentEquals(metadata)) den.hdr = metadata }
        }
        override fun setMotionEventState(player: Short, type: Byte, hz: Short) = s.pads.handleSetMotionEventState(player, type, hz)
        override fun setControllerLED(player: Short, r: Byte, g: Byte, b: Byte) = s.pads.handleSetControllerLED(player, r, g, b)
    }

    /** The PC is listening, so everybody with a controller can be a player before the game goes looking for them. */
    private fun began(s: Stream) {
        if (stream !== s) return
        s.begun = true
        fresh = false
        quietly = true
        s.pads.joinAll(first)
        quietly = false
        usb = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, b: IBinder) { if (stream === s) (b as UsbDriverService.UsbDriverBinder).run { setListener(s.pads); start() } }
            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }.also { runCatching { bindService(Intent(this, UsbDriverService::class.java), it, Context.BIND_AUTO_CREATE) } }
        val n = s.pads.players().size
        asks.execute {
            val told = den.told
            if (told < 3) den.told = told + 1
            main.post { if (stream === s) toast.say(if (n == 0) "No controller yet. Switch one on to join." else (if (n > 1) "$n controllers. " else "") + if (told < 3) "Hold [Home] or press [Back] for the menu" else if (n > 1) "" else return@post) }
        }
    }
    private var usb: ServiceConnection? = null

    /** The PC has hung up, or stopped sending. */
    private fun broke(s: Stream, error: Int) {
        if (stream !== s) return
        val name = pc?.name ?: "The PC"
        // It was closed, over there or in its own menu.
        if (error == MoonBridge.ML_ERROR_GRACEFUL_TERMINATION && s.begun) { tells.execute { Line.running(applicationContext, 0) }; return leave() }
        Log.w("Harbour", "Game: the stream stopped, $error")
        val lasted = s.seen && SystemClock.elapsedRealtime() - s.since > 30_000
        if (lasted) retried = false
        // It was fine, so it's worth another go before saying anything.
        if (s.seen && !retried) { retried = true; begin(itself = true); curtain.line = "Lost $name for a moment"; return }
        // The TV couldn't show it. The next go asks for a plainer picture.
        if (s.decoder.refused && !retried) { retried = true; begin(itself = true); curtain.line = "Trying a plainer picture"; return }
        end()
        if (!curtain.up) curtain.show(emptyList(), solid = true)
        when (error) {
            MoonBridge.ML_ERROR_NO_VIDEO_TRAFFIC -> stuck("No picture came", "Check $name\u2019s firewall.")
            MoonBridge.ML_ERROR_NO_VIDEO_FRAME -> stuck("The picture never began", "Slow connection. Try a lower quality.")
            MoonBridge.ML_ERROR_UNEXPECTED_EARLY_TERMINATION, MoonBridge.ML_ERROR_PROTECTED_CONTENT -> stuck("$name stopped it", "It couldn't show its screen. Try again.")
            // It answered when it was asked for the game, so it isn't asleep.
            else -> if (!s.begun && s.shut != 0) stuck("Can't get through to $name", "It's awake, but its firewall may be blocking port ${door(s.shut)}.") else stuck("$name can't be reached", "It may have gone to sleep.")
        }
    }

    /** Which port that is. They're counted from the one the PC answers on, and Moonlight's marks are named for the usual one. */
    private fun door(shut: Int): String = (pc?.port ?: 47989).let { if (shut and MoonBridge.ML_PORT_FLAG_TCP_48010 != 0) "TCP ${it + 21}" else if (shut and MoonBridge.ML_PORT_FLAG_UDP_47999 != 0) "UDP ${it + 10}" else "UDP ${it + 9}" }

    /** Said once in a game, and only when it goes on for a while. */
    private fun struggles(on: Boolean) {
        main.removeCallbacks(advise)
        if (on && !advised) main.postDelayed(advise, 4_000)
    }
    private val advise = Runnable { advised = true; toast.say("Slow connection. Try a lower quality.") }

    /** Off the screen, and everything given back. The game goes on without it. */
    private fun end() {
        turn++
        ready = null
        sized = null
        main.removeCallbacks(advise)
        // Hanging up on it as it starts a game doesn't stop it, and then nobody would know whether it had.
        if (!fresh) host?.hangUp()
        figures.lines = emptyList()
        val s = stream ?: return
        stream = null
        hearing(false)
        usb?.let { runCatching { unbindService(it) } }
        usb = null
        quietly = true
        s.pads.destroy()
        quietly = false
        // Its screen may be going this moment, and it mustn't draw on it after that.
        s.decoder.prepareForStop()
        Thread({ s.conn.stop() }, "stream end").start()
    }

    /** Whatever was playing music stops for the game. Moonlight itself never asks for the sound, it only makes it. */
    private fun hearing(on: Boolean) { getSystemService(AudioManager::class.java).let { if (on) it.requestAudioFocus(ear) else it.abandonAudioFocusRequest(ear) } }
    private val ear by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener {}.build()
    }

    // Who's playing.

    /** They all come at once as a game begins, and that isn't news. */
    private var quietly = false

    private val people = object : ControllerHandler.Host {
        override fun openMenu() { if (panel.open) panel.close() else menu() }
        override fun playerChanged(who: ControllerHandler.Player, here: Boolean) {
            if (panel.kind == "pads") main.post { if (panel.kind == "pads") pads(who.number) }
            if (!quietly) toast.say(if (here) "Player ${who.number + 1} joined" else "Player ${who.number + 1} left")
        }
        override fun menuIsOpen() = panel.open
        override fun menuKey(keyCode: Int) { press(keyCode) }
    }

    /** Presses the Home button's service hands back, as the TV had taken them for its own. */
    private val line = Messenger(Handler(Looper.getMainLooper()) { m ->
        // With no game to go back to, it's all there is to choose from.
        if (m.what == Line.GUIDE) { if (panel.open) { if (m.arg2 == 1 && stream != null) panel.close() } else stream?.pads?.guide(m.arg1, m.arg2 == 1) }
        true
    })

    // The menu.

    private fun menu(at: String = "") {
        val s = stream ?: return
        // Going from one list to another, that has been done.
        if (!panel.open) { s.pads.letGo(); letGo(s) }
        val n = s.pads.players().size
        val all = listOf(
            Choice("play", "Resume"),
            Choice("pad", "Controllers", if (n == 0) "None" else "$n"),
            Choice("picture", "Picture", GameLook.size(look.tall).let { if (look.tall == 0) "Auto" else it }),
            Choice("facts", "Statistics", if (look.figures) "On" else "Off"),
            Choice("house", "Leave it running"),
            Choice("power", "Close the game"))
        panel.show("menu", "", all, all.indexOfFirst { it.id == at }.coerceAtLeast(0))
    }

    private fun pads(at: Int = 0) {
        val all = stream?.pads?.players().orEmpty()
        panel.show("pads", "Controllers", all.map { Choice("${it.number}", "Player ${it.number + 1}", it.name + if (it.mouse) " \u00b7 Working as the mouse" else "") }, all.indexOfFirst { it.number == at }.coerceAtLeast(0),
            about = if (all.isEmpty()) "Switch one on to join." else (if (all.size > 1) "" else "Switch another on to join. ") + "[OK] Mouse on or off")
        main.removeCallbacks(freshen)
        main.postDelayed(freshen, 1_000)
    }
    /** One can be switched on or off while they're looking. */
    private val freshen: Runnable = object : Runnable {
        private var last = ""
        override fun run() {
            if (panel.kind != "pads") return
            val now = stream?.pads?.players().orEmpty().joinToString { "${it.number} ${it.mouse}" }
            if (now != last) { last = now; pads(panel.picked?.id?.toIntOrNull() ?: 0) } else main.postDelayed(this, 1_000)
        }
    }

    private fun looks(at: String = "") {
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val fast = d?.supportedModes.orEmpty().any { it.refreshRate > 100 }
        val all = GameLook.TALL.map { Choice("tall:$it", GameLook.size(it), on = look.tall == it) } + listOfNotNull(
            Choice("rate", "Data", GameLook.much(look.mbps)),
            if (fast || look.fps > 60) Choice("fps", "Smoothness", GameLook.often(look.fps)) else null,
            if (Streaming.hdr(d)) Choice("hdr", "HDR", if (look.hdr) "On" else "Off") else null,
            Choice("sound", "Sound", GameLook.sound(look.speakers)))
        panel.show("looks", "Picture", all, all.indexOfFirst { it.id == at || at.isEmpty() && it.on == true }.coerceAtLeast(0), about = "The picture stops for a moment.")
    }

    /** From now on, and for every game. All but the figures need the stream to begin again. */
    private fun change(next: GameLook) {
        if (next == look) return panel.close()
        look = next
        asks.execute { den.look = next }
        begin()
    }

    private fun picked(c: Choice) {
        when (panel.kind) {
            "menu" -> when (c.id) {
                "play" -> panel.close()
                "pad" -> pads()
                "picture" -> looks()
                "facts" -> { look = look.copy(figures = !look.figures); PreferenceConfiguration.readPreferences(this).enablePerfOverlay = look.figures; if (!look.figures) figures.lines = emptyList(); val l = look; asks.execute { den.look = l }; menu("facts") }
                "house" -> leave()
                "power" -> panel.show("close", "Close $title?", listOf(Choice("stay", "Keep playing"), Choice("close", "Close it")), about = "Anything not saved is lost.")
            }
            "pads" -> { stream?.pads?.toggleMouse(c.id.toInt()); pads(c.id.toInt()) }
            "looks" -> when {
                c.id.startsWith("tall:") -> change(look.copy(tall = c.id.substringAfter(':').toInt()))
                c.id == "rate" -> panel.show("rate", "Data", GameLook.MBPS.map { Choice("$it", GameLook.much(it), on = it == look.mbps) }, GameLook.MBPS.indexOf(look.mbps), lead = "Higher needs a faster connection")
                c.id == "fps" -> change(look.copy(fps = if (look.fps > 60) 60 else 120))
                c.id == "hdr" -> change(look.copy(hdr = !look.hdr))
                c.id == "sound" -> panel.show("sound", "Sound", GameLook.SPEAKERS.map { Choice("$it", GameLook.sound(it), on = it == look.speakers) }, GameLook.SPEAKERS.indexOf(look.speakers))
            }
            "rate" -> change(look.copy(mbps = c.id.toInt()))
            "sound" -> change(look.copy(speakers = c.id.toInt()))
            "close" -> if (c.id == "close") close() else panel.close()
            "busy" -> when {
                c.id == "instead" -> begin(instead = true, anyway = true)
                c.id == "leave" -> leave()
                else -> { game = c.id.substringAfter(':').toInt(); panel.close(); val mine = game; asks.execute { val name = called(mine); main.post { if (game == mine) { title = name; curtain.title = name; curtain.logo = null } } }; begin() }
            }
            "taken" -> when (c.id) { "again" -> begin(); "anyway" -> begin(anyway = true); else -> leave() }
            "stuck" -> if (c.id == "again") begin() else leave()
        }
    }

    /** Back, or left, from a list. */
    private fun out() = when (panel.kind) {
        "menu" -> panel.close()
        "pads" -> menu("pad")
        "looks" -> menu("picture")
        "rate" -> looks("rate")
        "sound" -> looks("sound")
        "close" -> menu("power")
        else -> leave()
    }

    /** Ends it on the PC as well. */
    private fun close() {
        end()
        val mine = turn
        panel.close()
        curtain.title = title
        if (!curtain.up) curtain.show(emptyList(), solid = true)
        curtain.busy = true
        curtain.line = "Closing it on ${pc?.name}"
        val p = pc ?: return leave()
        asks.execute {
            val r = runCatching { Dial.to(den.passport(), p).also { host = it }.quit() }
            if (r.isSuccess) Line.running(applicationContext, 0)
            main.post { if (mine == turn && !gone) if (r.isSuccess) leave() else stuck("It's still running", "${p.name} didn't close it. Close it there.", again = false) }
        }
    }

    /** Back to the home screen, as it was. If it fell over meanwhile there isn't one, so a new one. */
    private fun leave() {
        if (leaving) return
        leaving = true
        if (!telly.on) return away()
        var gone = false
        val go = Runnable { if (!gone) { gone = true; away() } }
        calm { main.post(go) }
        main.postDelayed(go, TvMode.WORTH)
    }
    @Volatile private var leaving = false

    private fun away() {
        end()
        // Backed out of before it had begun, it isn't left running over there, unless by then it has been chosen again.
        val h = host; val it = game
        chosen = 0
        if (fresh && h != null) asks.execute { if (fresh && chosen != it) runCatching { if (h.info().game == it) h.quit(); Line.running(applicationContext, 0) } }
        val behind = runCatching { getSystemService(ActivityManager::class.java).appTasks.map { it.taskInfo } }.getOrNull()
        if (behind != null && behind.none { it.numActivities > 0 && it.baseActivity?.className == HomeActivity::class.java.name })
            startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(HomeActivity.AS_IT_WAS, true))
        finish()
    }

    // Presses.

    /** Buttons that have done their work here, by who pressed them. The game doesn't hear of them until they've been let go. */
    private val spent = HashSet<Pair<Int, Int>>()

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val once = down && e.repeatCount == 0
        val which = e.deviceId to e.keyCode
        if (e.keyCode in THE_TVS) return super.dispatchKeyEvent(e)
        if (once) spent.remove(which)
        if (panel.open) {
            if (once) { spent += which; press(e.keyCode) }
            // Held, it goes on down the list.
            else if (down && (direction(e.keyCode) == Dir.UP || direction(e.keyCode) == Dir.DOWN)) direction(e.keyCode)?.let(panel::move)
            else if (!down) spent.remove(which)
            return true
        }
        if (which in spent) { if (!down) spent.remove(which); return true }
        val s = stream?.takeIf { it.begun }
        val pad = e.device?.let(ControllerHandler::isPad) == true || KeyEvent.isGamepadButton(e.keyCode) || e.isFromSource(InputDevice.SOURCE_JOYSTICK)
        if (s == null) {
            // Nothing to play yet. They can only change their mind. If it's a game they were in, what's on a controller is still the game's.
            if (once) { spent += which; if (e.keyCode in BACK && !(played && pad)) leave() }
            return true
        }
        if (pad) return (if (down) s.pads.handleButtonDown(e) else s.pads.handleButtonUp(e)) || super.dispatchKeyEvent(e)
        if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_MENU) { if (once) { spent += which; menu() }; return true }
        // The remote, or a keyboard. A remote's arrows and OK are enough to get about on a desktop.
        val key = if (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) ENTER else keys.translate(e.keyCode, e.deviceId)
        if (key.toInt() == 0) return super.dispatchKeyEvent(e)
        var also = 0
        if (e.isShiftPressed) also = also or KeyboardPacket.MODIFIER_SHIFT.toInt()
        if (e.isCtrlPressed) also = also or KeyboardPacket.MODIFIER_CTRL.toInt()
        if (e.isAltPressed) also = also or KeyboardPacket.MODIFIER_ALT.toInt()
        if (e.isMetaPressed) also = also or KeyboardPacket.MODIFIER_META.toInt()
        if (down) pressed += key else pressed -= key
        s.conn.sendKeyboardInput(key, if (down) KeyboardPacket.KEY_DOWN else KeyboardPacket.KEY_UP, also.toByte(), 0)
        return true
    }

    /** What's held on a keyboard. The menu takes the letting go for itself, so the PC has to be told of it first. */
    private val pressed = HashSet<Short>()
    private fun letGo(s: Stream) { pressed.forEach { s.conn.sendKeyboardInput(it, KeyboardPacket.KEY_UP, 0, 0) }; pressed.clear() }

    private fun press(code: Int) {
        val dir = direction(code)
        when {
            dir == Dir.UP || dir == Dir.DOWN -> panel.move(dir)
            dir == Dir.LEFT || code in BACK -> out()
            code in OK -> panel.picked?.let(::picked)
            code == KeyEvent.KEYCODE_BUTTON_MODE || code == KeyEvent.KEYCODE_MENU -> if (stream != null) panel.close()
        }
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        // Left alone, Android makes arrows of a stick, which is what the menu wants.
        val s = stream?.takeIf { it.begun && !panel.open } ?: return super.dispatchGenericMotionEvent(e)
        if (e.isFromSource(InputDevice.SOURCE_JOYSTICK)) return s.pads.handleMotionEvent(e) || super.dispatchGenericMotionEvent(e)
        if (e.isFromSource(InputDevice.SOURCE_TOUCHPAD) && s.pads.tryHandleTouchpadEvent(e)) return true
        return super.dispatchGenericMotionEvent(e)
    }

    /** The room's controls have come up over it, or the door has. Nobody should go on running into a wall meanwhile. */
    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (!focused) stream?.pads?.letGo()
    }

    // Coming and going.

    /** Said again every so often, as the home screen can have been closed and started since, and then it has forgotten. */
    private val here: Runnable = Runnable { tells.execute { Line.on(applicationContext, line) }; main.postDelayed(here, 30_000) }

    /** Only while it can be seen: once it can't, a controller's own button is the TV's again. */
    override fun onStart() {
        super.onStart()
        here.run()
    }

    /** Coming back after something else came over it, such as the door. */
    override fun onResume() {
        super.onResume()
        if (left == 0L) { if (stream?.seen == true) gaming(); return }
        val back = !asleep && SystemClock.elapsedRealtime() - left < 5 * 60_000
        left = 0
        // The TV has been off, or this has been forgotten about: coming back to a game nobody asked for would be odd.
        if (!back) leave() else if (!halted) begin()
    }

    /** The last there'll be of its picture, so whatever comes next can wait a moment for the TV. */
    override fun onPause() {
        if (telly.on && !leaving) calm().let { runCatching { it.get(TvMode.WORTH / 2, TimeUnit.MILLISECONDS) } }
        super.onPause()
    }

    /** Home, usually. Nothing is left running here behind another app. The game waits on the PC. */
    override fun onStop() {
        lost = false
        main.removeCallbacks(here)
        tells.execute { Line.off(applicationContext, line) }
        if (!isFinishing) { left = SystemClock.elapsedRealtime(); asleep = !getSystemService(PowerManager::class.java).isInteractive }
        end()
        super.onStop()
    }

    override fun onDestroy() {
        gone = true
        end()
        main.removeCallbacksAndMessages(null)
        runCatching { wifi?.release() }
        asks.shutdown()
        tells.shutdown()
        tv.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val GAME = "game"
        private const val TITLE = "title"
        private const val BEHIND = "behind"
        private const val PAD = "pad"
        private const val CHILD = "child"
        private const val LOGO = "logo"
        /** As long as it's worth waiting to hear whether somebody else has it, in milliseconds. */
        private const val WORTH = 5_000L
        /** How long a PC has to wake up. */
        private const val PATIENCE = 60_000L
        /** And how long one that was there a moment ago has to come back. */
        private const val A_MOMENT = 15_000L
        /** The last one anybody chose, whichever of these it was for, until they've left it. */
        @Volatile private var chosen = 0
        internal var PAUSE = 1_000L
        private const val LOOK_AFTER = 12_000L
        /** What Windows calls it, and so Moonlight. */
        private const val ENTER: Short = 0x0D
        private val BACK = setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B)
        private val THE_TVS = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_TV_INPUT, KeyEvent.KEYCODE_ASSIST)
        private val chip by lazy(Streaming::chip)

        /** [behind] is a picture to have up meanwhile, [logo] its own lettering, and [pad] is the controller that chose it, or -1. */
        fun of(context: Context, game: Int, title: String, behind: String, pad: Int, child: Boolean, logo: String = ""): Intent =
            Intent(context, GameActivity::class.java).putExtra(GAME, game).putExtra(TITLE, title).putExtra(BEHIND, behind).putExtra(PAD, pad).putExtra(CHILD, child).putExtra(LOGO, logo).putExtra(Skin.KEY, Skin.chosen.id)
    }
}
