package dev.sysmoon.harbour

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.PowerManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import dev.sysmoon.harbour.core.Post
import com.limelight.binding.input.ControllerHandler
import dev.sysmoon.harbour.game.Line
import dev.sysmoon.harbour.link.FrontDoor
import dev.sysmoon.harbour.ui.Aloud
import dev.sysmoon.harbour.ui.Dock
import dev.sysmoon.harbour.ui.Doorstep
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Murmur
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.Speakers
import dev.sysmoon.harbour.ui.direction

/**
 * The Home button. A tap brings up the home screen; holding it raises this
 * room's controls over whatever is playing.
 *
 * It sees button presses and nothing else: it cannot read the screen. Every
 * other button is passed straight on. While it runs Android keeps the app in
 * memory, so home is always a warm start.
 *
 * Android waits half a second for each answer, then lets its own launcher have
 * the press as well. So the answer always goes first and the work follows it.
 */
class RemoteService : AccessibilityService() {
    private var sheet: Sheet? = null
    private var holding = false
    private var card: Doorstep? = null
    private val raise = Runnable {
        holding = true
        // While someone's at the door, or a note is up about something to watch, holding Home means that.
        val up = card?.notice
        when {
            up == null || up.full.isEmpty() && up.opens.isEmpty() -> toggle()
            up.full.isNotEmpty() -> { away(); close(); FrontDoor.rouse(this); Hub.errand = Hub.onHome != null; startActivity(CameraActivity.of(this, up.full)) }
            else -> { away(); close(); FrontDoor.follow(this, up.opens) }
        }
    }
    private val home = Runnable { goHome() }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_HOME && e.keyCode != KeyEvent.KEYCODE_BUTTON_MODE) return false
        if (e.device?.let(ControllerHandler::isPad) == true && guide(e)) return true
        if (e.keyCode != KeyEvent.KEYCODE_HOME) return false
        when {
            e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 -> { holding = false; Hub.main.postDelayed(raise, HOLD_MS) }
            e.action == KeyEvent.ACTION_UP -> {
                Hub.main.removeCallbacks(raise)
                if (!holding) Hub.main.postAtFrontOfQueue(home)
            }
        }
        return true
    }

    /** Whose controller has its own button down, for a game. */
    private var guiding: Int? = null

    /**
     * Some TVs make Home of a controller's own button. A Shield does it to every one, just after this, and tells no game. While there's a
     * game on it's the game's, and the remote still has a Home button. Whoever got the press gets the end of it.
     */
    private fun guide(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (guiding == e.deviceId) { if (!down) { guiding = null; Line.guide(e.deviceId, false) }; return true }
        if (!down || !Line.guide(e.deviceId, true)) return false
        guiding = e.deviceId
        return true
    }

    private fun goHome() {
        close()
        FrontDoor.rouse(this)
        if (Hub.homePressed?.invoke() != true) FrontDoor.open(this)
    }

    private fun toggle() { if (sheet != null || side != null) close() else sheet = Sheet(this, ::close) { lead -> close(); side = Side(this, lead, ::close).also { it.open() } }.also { it.open() } }

    /** Which speakers the music is on, over whatever is. */
    private var side: Side? = null

    private fun close() {
        sheet?.dismiss()
        sheet = null
        side?.dismiss()
        side = null
    }

    // A few words over a film or a game, which nobody has to do anything about.

    private var murmur: Murmur? = null

    private fun murmur(what: String) {
        if (!awake) return
        val windows = getSystemService(WindowManager::class.java)
        val shown = murmur ?: Murmur(this.also(Kit::load), lone = true).also { view ->
            val k = resources.displayMetrics.widthPixels / 1920f
            val place = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, (Murmur.H * k).toInt(), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT)
            place.gravity = Gravity.BOTTOM
            place.title = "Harbour words"
            view.gone = ::quiet
            windows.addView(view, place)
            murmur = view
        }
        shown.say(what)
    }

    private fun quiet() {
        val view = murmur ?: return
        murmur = null
        view.visibility = View.GONE
        runCatching { getSystemService(WindowManager::class.java).removeView(view) }
    }

    // The door. Home Assistant is listened to while the TV is on, and only if something here is turned on.

    private var listening = false
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { awake = intent.action == Intent.ACTION_SCREEN_ON; if (awake) Hub.tags.woke(); attend(); if (awake) catchUp() }
    }
    private var awake = false
    /** What came due, or came in, while the TV was off. */
    private fun catchUp() { Hub.live.take(); Hub.wishes.watch(soon = true) }
    private val onData: () -> Unit = { attend() }

    private fun attend() {
        val want = awake && Hub.house.guarding
        if (!awake) away()
        if (want == listening) return
        listening = want
        if (want) Hub.house.watch() else Hub.house.unwatch()
    }

    private fun knock(post: Post) {
        // A TV that is off stays off.
        if (!awake || card == null && post is Post.Clear) return
        val windows = getSystemService(WindowManager::class.java)
        val shown = card ?: Doorstep(this.also(Kit::load), lone = true, ::away).also { view ->
            val k = resources.displayMetrics.widthPixels / 1920f
            // Seen, never pressed: every button still goes to the app underneath.
            val place = WindowManager.LayoutParams((Doorstep.W * k).toInt(), (Doorstep.H * k).toInt(), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT)
            place.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            place.title = "Harbour notice"
            view.alpha = 0f
            windows.addView(view, place)
            card = view
        }
        shown.post(post)
    }

    private fun away() {
        val view = card ?: return
        card = null
        view.visibility = View.GONE
        runCatching { getSystemService(WindowManager::class.java).removeView(view) }
    }

    override fun onServiceConnected() {
        running = true
        Hub.overlay = ::knock
        Hub.overMurmur = ::murmur
        Hub.listen(onData)
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        awake = getSystemService(PowerManager::class.java).isInteractive
        attend()
        catchUp()
        if (Hub.updates.back() && awake) Hub.main.post(home)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        running = false
        Hub.overlay = null
        Hub.overMurmur = null
        quiet()
        Hub.forget(onData)
        runCatching { unregisterReceiver(screen) }
        awake = false
        attend()
        close()
        return false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        const val HOLD_MS = 420L
        var running = false
            private set
    }
}

/** This room's controls over any app. The app underneath keeps playing. */
private class Sheet(context: Context, private val close: () -> Unit, speakers: (String) -> Unit) : FrameLayout(context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val panel = Dock(context.also(Kit::load), lone = true, speakers = speakers) { close(); Hub.errand = Hub.onHome != null; context.startActivity(CameraActivity.of(context, it.entity)) }.also { if (Kit.young) it.dress() }
    private val place = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, 0, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
    private var held = false
    /** Closes when the button comes up, so the app underneath never sees half a press. */
    private var leaving = false
    private val onData: () -> Unit = { draw() }
    private val away = Runnable { close() }

    init {
        addView(panel)
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
    }

    private val reader = Aloud(this) { panel.spoken }

    fun open() {
        panel.show(Hub.house.room, Hub.chips, Hub.cameras, Hub.house.note, Hub.music.house())
        place.height = height()
        place.gravity = Gravity.BOTTOM
        place.title = "Harbour room controls"
        windows.addView(this, place)
        requestFocus()
        panel.post { panel.raise(true); reader.look() }
        Hub.listen(onData)
        Hub.music.listen(onData)
        Hub.house.watch()
        draw()
        linger()
    }

    fun dismiss() {
        removeCallbacks(away)
        Hub.forget(onData)
        Hub.music.forget(onData)
        Hub.house.unwatch()
        // Slides away with nothing in its way: buttons are the app's again at once.
        panel.closed = { visibility = View.GONE; runCatching { windows.removeView(this) } }
        if (!isAttachedToWindow || !panel.up) return panel.closed()
        place.flags = place.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { windows.updateViewLayout(this, place) }
        panel.raise(false)
    }

    private fun linger() { removeCallbacks(away); postDelayed(away, 12_000) }
    private fun height() = (resources.displayMetrics.widthPixels * (panel.tall + 8f) / 1920f).toInt()

    private fun draw() {
        reader.look()
        if (!panel.show(Hub.house.room, Hub.chips, Hub.cameras, Hub.house.note, Hub.music.house()) || !isAttachedToWindow) return
        // Only ever taller while it is open: shrinking would cut the glass off as it settles.
        val next = height()
        if (next <= place.height) return
        place.height = next
        windows.updateViewLayout(this, place)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (down) linger()
        reader.look()
        val dir = direction(e.keyCode)
        when {
            dir != null -> if (down) { if (!panel.move(dir) && e.repeatCount == 0) leaving = true } else if (leaving) close()
            e.keyCode in OK -> {
                if (down && e.repeatCount == 0) held = false
                else if (down && !held && (e.isLongPress || e.eventTime - e.downTime >= 500)) { held = true; panel.press(long = true) }
                else if (!down && !held) panel.press(long = false)
            }
            e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE -> if (!down && !panel.back()) close()
            else -> return super.dispatchKeyEvent(e)
        }
        return true
    }
}

/** The speakers, over any app. */
private class Side(context: Context, private val lead: String, private val close: () -> Unit) : FrameLayout(context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val panel = Speakers(context.also(Kit::load)).also { if (Kit.young) it.dress() }
    private val place = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
    private val onMusic: () -> Unit = { panel.again(); reader.look() }
    private val away = Runnable { close() }

    init {
        addView(panel)
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
    }

    private val reader = Aloud(this) { if (panel.open) panel.spoken else "" }

    fun open() {
        place.title = "Harbour speakers"
        windows.addView(this, place)
        requestFocus()
        panel.post { panel.show(lead); reader.look() }
        Hub.music.listen(onMusic)
        linger()
    }

    fun dismiss() {
        removeCallbacks(away)
        Hub.music.forget(onMusic)
        panel.closed = { visibility = View.GONE; runCatching { windows.removeView(this) } }
        if (!isAttachedToWindow || !panel.open) return panel.closed()
        place.flags = place.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { windows.updateViewLayout(this, place) }
        panel.close()
    }

    private fun linger() { removeCallbacks(away); postDelayed(away, 20_000) }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (down) linger()
        reader.look()
        val dir = direction(e.keyCode)
        when {
            dir != null -> if (down) panel.move(dir)
            e.keyCode in OK -> if (down && e.repeatCount == 0) panel.press()
            // It goes as the button comes up, so the app underneath never sees half a press.
            e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE -> if (!down) close()
            else -> return super.dispatchKeyEvent(e)
        }
        return true
    }
}
