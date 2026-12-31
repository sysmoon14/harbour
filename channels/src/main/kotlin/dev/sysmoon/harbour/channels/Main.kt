package dev.sysmoon.harbour.channels

import android.content.Context
import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.Tv
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.io.File

/** All of it, and how to stop it. */
class Channels(folder: File, port: Int, pin: String? = null, vpn: (Kept) -> Vpn = ::Vpn) {
    val kept = Kept(folder.apply { mkdirs() }.resolve("channels.json"), pin)
    /** Nobody is watching this one, so nothing ever has to wait. */
    val vpn = vpn(kept)
    val tv = Tv(Context(folder), busy = flowOf(false), round = this.vpn::round)
    private val visits = Visits()
    val football = Football(tv, kept)
    private val relay = Relay({ kept.now.key }, this.vpn::round)
    val silo = Silo(tv, kept, football)
    private val streams = Streams(tv, round = { this.vpn.on }) { kept.now.ask }
    private val viewing = Viewing(kept)
    private val tvs = ForTvs(tv, silo, streams, this.vpn, Hints(tv, silo, viewing))
    val web = Web(port, kept, silo, streams, Actions(tv, silo, football, kept, visits, this.vpn, viewing), visits, this.vpn, relay, tvs)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start() { vpn.start(); tv.start(); tvs.begin(scope); web.start(); scope.launch { football.keepLooking() } }
    fun stop() { web.stop(); scope.cancel(); tv.close(); vpn.stop() }
}

fun main() {
    val folder = File(System.getenv("CONFIG") ?: "/config")
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8771
    val it = Channels(folder, port, System.getenv("PIN")?.trim()?.ifEmpty { null })
    Runtime.getRuntime().addShutdownHook(Thread { it.stop() })
    it.start()
    Logs.i("Channels", "Ready on port $port." + it.kept.now.let { m -> if (m.pin.isEmpty()) " Open its page to choose a PIN" else if (m.chosen) "" else " The PIN for the page is ${m.pin}. You can choose your own there" })
}
