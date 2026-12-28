package dev.sysmoon.harbour.setup

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.RemoteService
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Qr
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.direction

/** A code that takes your phone straight to the set-up page, and what is connected so far. */
class SetupActivity : Activity() {
    private lateinit var view: SetupView
    private val poll = object : Runnable {
        override fun run() { view.invalidate(); find(); Hub.main.postDelayed(this, 1_000) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Kit.load(this)
        view = SetupView(this)
        setContentView(view)
    }

    override fun onStart() {
        super.onStart()
        // Lets backgrounds and photos start arriving while you are still choosing.
        Hub.gate.hold("setup")
        SetupPage.show(true)
        view.pin = SetupPage.pin
        poll.run()
    }

    /** Looked for until it is there: this may be the first thing anyone does with a new TV. */
    private fun find() {
        if (view.address.isNotEmpty()) return
        Hub.io.execute { val at = runCatching { where() }.getOrNull(); Hub.main.post { if (at == null) view.lost = true else view.at(at, SetupPage.link(at, intent.getStringExtra(PAGE).orEmpty())) } }
    }

    override fun onStop() {
        Hub.main.removeCallbacks(poll)
        SetupPage.show(false)
        // The code has a new way in next time, unless the page stays on.
        view.at("", "")
        Hub.gate.release("setup")
        // Left for somewhere other than home, so coming home later is coming home.
        if (Hub.onHome == null) Hub.askWho = true
        super.onStop()
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        val dir = direction(code) ?: return if (code in OK) true else super.onKeyDown(code, e)
        if (dir == Dir.UP) view.move(-1) else if (dir == Dir.DOWN) view.move(1)
        return true
    }

    override fun onKeyUp(code: Int, e: KeyEvent): Boolean {
        if (code !in OK) return super.onKeyUp(code, e)
        when (view.picked) {
            Button.NETWORK -> open(Settings.ACTION_WIFI_SETTINGS, "Look for Network & Internet")
            Button.HOME -> open(Settings.ACTION_ACCESSIBILITY_SETTINGS, "Device Preferences, then Accessibility, then Harbour")
            Button.KEEP -> { SetupPage.keep(!SetupPage.kept); view.invalidate() }
        }
        return true
    }

    /** Some TVs answer to the name of one of these screens with one that only says they haven't got it. Theirs is inside the TV's own settings, and [found] says where. */
    private fun open(screen: String, found: String) {
        val straight = Intent(screen)
        val there = straight.resolveActivity(packageManager)
        if (there != null && "stub" !in there.flattenToString().lowercase() && runCatching { startActivity(straight) }.isSuccess) return
        if (runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }.isSuccess) Toast.makeText(this, found, Toast.LENGTH_LONG).show()
    }

    companion object {
        /** Which of the phone's pages the code goes to. */
        const val PAGE = "page"
        const val LIVE = "live"
        const val GAMES = "games"
        /** Tests are on whatever network they're on. */
        internal var where: () -> String? = SetupPage::address
    }
}

/** What can be done from the TV itself, from the top. */
private enum class Button { NETWORK, KEEP, HOME }

private class SetupView(context: Context) : Layer(context) {
    var pin = ""
    var address = ""
        private set
    private var code: Qr? = null
    /** It has looked, and this TV isn't on a network. Until then there's nothing to say about it. */
    var lost = false
        set(v) { if (field != v) { field = v; row = 0 } }
    private var row = 0
        set(v) { field = v; invalidate() }
    private val buttons get() = listOfNotNull(if (lost) Button.NETWORK else null, Button.KEEP, if (RemoteService.running) null else Button.HOME)
    val picked get() = buttons.let { it[row.coerceIn(it.indices)] }
    fun move(by: Int) { row = (row + by).coerceIn(buttons.indices) }

    fun at(address: String, link: String) {
        lost = false
        this.address = address
        code = if (link.isEmpty()) null else Qr.of(link)
        invalidate()
    }

    private val title = Kit.text(Kit.display, 72f, Kit.TEXT, -2f)
    /** The plain face, with no joined letters: people copy this by eye. */
    private val big = Kit.text(Kit.strong, 42f, Kit.GOLD)
    private val words = Kit.text(Kit.body, 32f, Kit.TEXT)
    private val quiet = Kit.text(Kit.body, 28f, Kit.MUTED)
    private val name = Kit.text(Kit.strong, 32f, Kit.TEXT)
    private val on = Kit.fill(Kit.GOLD)
    private val off = Kit.fill(0xFF2A3B54.toInt())
    private val plate = Kit.fill(0xFF14253B.toInt())
    private val paper = Kit.fill(0xFFFFFFFF.toInt())
    private val dark = Kit.fill(Kit.INK).apply { isAntiAlias = false }

    override fun paint(c: Canvas) {
        c.drawColor(Kit.INK)
        c.drawText("Set up from your phone", 92f, 168f, title)
        code?.let { q ->
            c.drawRoundRect(96f, 232f, 526f, 662f, 28f, 28f, paper)
            // Whole dots on the screen, or a camera sees stripes.
            val dot = kotlin.math.floor(430f * k / (q.size + 8)) / k
            val from = (430f - dot * q.size) / 2f
            for (y in 0 until q.size) for (x in 0 until q.size) if (q[x, y]) c.drawRect(96f + from + x * dot, 232f + from + y * dot, 96f + from + (x + 1) * dot, 232f + from + (y + 1) * dot, dark)
        }
        if (lost) {
            c.drawText("This TV isn't on your network yet.", 96f, 270f, words)
            c.drawText("Connect it, and the code for your phone appears here.", 96f, 318f, quiet)
        } else if (address.isNotEmpty()) {
            c.drawText("Point your phone's camera at this.", 576f, 270f, words)
            c.drawText("It goes straight in. Your phone needs", 576f, 318f, quiet)
            c.drawText("to be on the same Wi-Fi.", 576f, 356f, quiet)
            c.drawText("Or type this in its browser", 576f, 462f, quiet)
            c.drawText(address, 576f, 516f, big)
            c.drawText("and then this PIN", 576f, 586f, quiet)
            c.drawText(pin, 576f, 640f, big)
        }
        val rows = listOf(
            Triple("Home Assistant", Hub.house.ready, if (Hub.house.ready) Hub.house.room else "Lights, heating and doors"),
            Triple("Silo", Hub.silo.ready, if (Hub.silo.ready) Hub.silo.profiles.joinToString(", ") { it.name } else "Films and shows"),
            Triple("Live TV", Hub.live.here, if (Hub.live.here) Hub.live.mine.size.let { if (it == 1) "1 favourite" else "$it favourites" } else "Your channels, from a playlist"),
            Triple("Immich", Hub.immich.ready, if (Hub.immich.ready) "${Hub.backdrops.ready.count { it.kind == SceneKind.OWN }} photos for the screensaver" else "Your photos as the screensaver"),
            Triple("Home button", RemoteService.running, if (RemoteService.running) "Tap for home, hold for the room" else "Not on yet"),
        )
        rows.forEachIndexed { i, (label, ready, note) ->
            val y = 270f + i * 112f
            c.drawCircle(1272f, y - 10f, 12f, if (ready) on else off)
            c.drawText(label, 1310f, y, name)
            c.drawText(Kit.cut(note, quiet, 540f), 1310f, y + 42f, quiet)
        }
        // They stay at the foot of the screen, so one more goes above the rest.
        val from = if (lost) 626f else 730f
        val all = buttons
        all.forEachIndexed { i, b ->
            val y = from + i * 104f
            when (b) {
                Button.NETWORK -> button(c, b, y, "Connect to your network", "In the TV's settings")
                Button.KEEP -> button(c, b, y, "Keep the page on after you leave this screen", if (SetupPage.kept) "On" else "Off")
                Button.HOME -> button(c, b, y, "Turn on the Home button", "In the TV's accessibility settings")
            }
        }
        val y = from + all.size * 104f + 46f
        c.drawText(if (SetupPage.kept) "Go back to the home screen and watch your changes appear. Turn this off when you've finished." else "The page closes when you leave this screen.", 96f, y, quiet)
    }

    private fun button(c: Canvas, which: Button, y: Float, label: String, note: String) {
        val lit = picked == which
        c.drawRoundRect(96f, y, 1176f, y + 84f, 24f, 24f, if (lit) on else plate)
        name.color = if (lit) Kit.INK else Kit.TEXT
        quiet.color = if (lit) Kit.INK else Kit.MUTED
        c.drawText(label, 130f, y + 54f, name)
        c.drawText(note, 1142f - quiet.measureText(note), y + 53f, quiet)
        name.color = Kit.TEXT
        quiet.color = Kit.MUTED
    }
}
