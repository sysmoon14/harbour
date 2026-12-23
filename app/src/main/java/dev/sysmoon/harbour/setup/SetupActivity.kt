package dev.sysmoon.harbour.setup

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.RemoteService
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import java.net.Inet4Address
import java.net.NetworkInterface

/** Shows the address and PIN for the phone page, and what is connected so far. */
class SetupActivity : Activity() {
    private var server: SetupServer? = null
    private lateinit var view: SetupView
    private val poll = object : Runnable {
        override fun run() { view.invalidate(); Hub.main.postDelayed(this, 1_000) }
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
        server = SetupServer(this).also { it.start(); view.pin = it.pin }
        Hub.io.execute {
            val ip = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }
            Hub.main.post { view.address = if (ip == null) "Connect this TV to your network first" else "http://${ip.hostAddress}:${SetupServer.PORT}" }
        }
        poll.run()
    }

    override fun onStop() {
        Hub.main.removeCallbacks(poll)
        server?.stop()
        server = null
        Hub.gate.release("setup")
        // Left for somewhere other than home, so coming home later is coming home.
        if (Hub.onHome == null) Hub.askWho = true
        super.onStop()
    }

    override fun onKeyUp(code: Int, e: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            return true
        }
        return super.onKeyUp(code, e)
    }
}

private class SetupView(context: Context) : Layer(context) {
    var pin = ""
    var address = ""
    private val title = Kit.text(Kit.display, 84f, Kit.TEXT, -2f)
    /** The plain face, with no joined letters: people copy this by eye. */
    private val big = Kit.text(Kit.strong, 58f, Kit.GOLD)
    private val words = Kit.text(Kit.body, 32f, Kit.TEXT)
    private val quiet = Kit.text(Kit.body, 28f, Kit.MUTED)
    private val name = Kit.text(Kit.strong, 32f, Kit.TEXT)
    private val on = Kit.fill(Kit.GOLD)
    private val off = Kit.fill(0xFF2A3B54.toInt())

    override fun paint(c: Canvas) {
        c.drawColor(Kit.INK)
        c.drawText("Set up from your phone", 96f, 210f, title)
        c.drawText("Open this address in your phone's browser", 96f, 330f, words)
        c.drawText(address, 96f, 415f, big)
        c.drawText("Then enter this PIN", 96f, 530f, words)
        c.drawText(pin, 96f, 615f, big)
        val rows = listOf(
            Triple("Home Assistant", Hub.house.ready, if (Hub.house.ready) Hub.house.room else "Lights, heating and doors"),
            Triple("Silo", Hub.silo.ready, if (Hub.silo.ready) Hub.silo.profiles.joinToString(", ") { it.name } else "Films and shows"),
            Triple("Ferry", !Hub.prefs.getString("ferry.token", "").isNullOrEmpty(), "Live TV favourites"),
            Triple("Immich", Hub.immich.ready, if (Hub.immich.ready) "${Hub.backdrops.ready.count { it.kind == SceneKind.OWN }} photos for the screensaver" else "Your photos as the screensaver"),
            Triple("Home button", RemoteService.running, if (RemoteService.running) "Tap for home, hold for the room" else "OK opens accessibility settings"),
        )
        rows.forEachIndexed { i, (label, ready, note) ->
            val y = 330f + i * 130f
            c.drawCircle(1212f, y - 10f, 12f, if (ready) on else off)
            c.drawText(label, 1250f, y, name)
            c.drawText(note, 1250f, y + 44f, quiet)
        }
        c.drawText("The page closes when you leave this screen.", 96f, 980f, quiet)
    }
}
