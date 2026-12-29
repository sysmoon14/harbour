package dev.sysmoon.harbour.channels

import android.content.Context
import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.Tv
import kotlinx.coroutines.flow.flowOf
import java.io.File

/** All of it, and how to stop it. */
class Channels(folder: File, port: Int, pin: String? = null) {
    val kept = Kept(folder.apply { mkdirs() }.resolve("channels.json")).apply { if (pin != null) change { it.copy(pin = pin) } }
    /** Nobody is watching this one, so nothing ever has to wait. */
    val tv = Tv(Context(folder), busy = flowOf(false))
    private val visits = Visits()
    val silo = Silo(tv, kept)
    val web = Web(port, kept, silo, Streams(tv) { kept.now.ask }, Actions(tv, silo, kept, visits), visits)

    fun start() { tv.start(); web.start() }
    fun stop() { web.stop(); tv.close() }
}

fun main() {
    val folder = File(System.getenv("CONFIG") ?: "/config")
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8771
    val it = Channels(folder, port, System.getenv("PIN")?.trim()?.ifEmpty { null })
    Runtime.getRuntime().addShutdownHook(Thread { it.stop() })
    it.start()
    Logs.i("Channels", "Ready on port $port. The PIN for the page is ${it.kept.now.pin}")
}
