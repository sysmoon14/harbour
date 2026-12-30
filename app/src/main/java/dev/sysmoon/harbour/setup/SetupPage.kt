package dev.sysmoon.harbour.setup

import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.link.Follow
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID

/**
 * Keeps the page for your phone: there while the set-up screen is showing, and for as long after that as you leave it on,
 * so that you can go back to the home screen and watch what you change happen. Main thread.
 */
object SetupPage {
    private var server: SetupServer? = null
    @Volatile private var showing = false
    private val stop = Runnable { settle() }

    /** Left on until it is turned off, even if the TV restarts. */
    val kept get() = Hub.prefs.getBoolean(KEPT, false)
    val pin get() = server?.takeIf { it.open }?.pin.orEmpty()
    /** Goes straight in, so it is only ever drawn as a code on the TV. Phones keep what follows the # to themselves. */
    fun link(address: String, page: String = "") = server?.takeIf { it.open }?.let { "$address/$page#${it.key}" }.orEmpty()

    fun show(on: Boolean) { showing = on; settle() }

    fun keep(on: Boolean) {
        // A phone that is already in stays in, and is let in again after a restart. Turned off, that way in is gone for good.
        Hub.prefs.edit().putBoolean(KEPT, on).apply { if (on) putString(KEY, server?.takeIf { it.open }?.key ?: fresh()) else remove(KEY) }.apply()
        Hub.main.removeCallbacks(stop)
        // If the phone turned it off, it is still waiting to hear that it worked.
        if (on || showing) settle() else Hub.main.postDelayed(stop, 600)
    }

    /** Open to a phone, there only for the TVs that follow this one, or not there at all. */
    fun settle() {
        val open = showing || kept
        val want = open || Follow.followers.isNotEmpty()
        if (if (want) server?.open == open else server == null) return
        server?.stop()
        // A page that has closed can't be got back into with what opened it.
        server = if (want) SetupServer(Hub.app, if (open) Hub.prefs.getString(KEY, null) ?: fresh() else fresh(), open) { showing }.also { it.start() } else null
    }

    private fun fresh() = UUID.randomUUID().toString().replace("-", "")

    /** On a worker. Where a phone in the house can find this TV, or null if it isn't on the network. A VPN on the TV has an address too, and no phone could get to that. */
    fun address(): String? = NetworkInterface.getNetworkInterfaces().toList().filter { runCatching { it.isUp && !it.isLoopback && !it.isPointToPoint }.getOrDefault(false) }.flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }?.let { "http://${it.hostAddress}:${SetupServer.PORT}" }

    private const val KEPT = "setup.kept"
    private const val KEY = "setup.key"
}
