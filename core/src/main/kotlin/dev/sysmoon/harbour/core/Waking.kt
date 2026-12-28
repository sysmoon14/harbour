package dev.sysmoon.harbour.core

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Finding a gaming PC in the house, and waking it. Not on the main thread. */
object Waking {
    /** Six of the highest byte, then its address sixteen times over: what a sleeping network card listens for. */
    fun packet(mac: String): ByteArray? {
        val m = mac.split(':', '-').mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray()
        if (m.size != 6 || m.all { it == 0.toByte() }) return null
        return ByteArray(6) { -1 } + (0 until 16).fold(ByteArray(0)) { all, _ -> all + m }
    }

    /** To everybody, because it may have a new address, and to where it was, because Wi-Fi often only passes on what's sent to one. */
    fun wake(pc: GamingPc) {
        val packet = packet(pc.mac) ?: return
        val to = listOfNotNull(runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull(), runCatching { InetAddress.getByName(pc.address) }.getOrNull()) + here().mapNotNull { it.broadcast }
        runCatching {
            DatagramSocket().use { s ->
                s.broadcast = true
                for (a in to.distinct()) for (port in listOf(9, 7, 47009)) runCatching { s.send(DatagramPacket(packet, packet.size, a, port)) }
            }
        }
    }

    /** Every PC in the house with games to stream, or only the one that is [known], wherever it is now, and then as soon as it's found. */
    fun look(me: Passport, known: GamingPc? = null, ports: List<Int> = known?.let { listOf(it.port) } ?: Sunshine.PORTS, near: List<String> = near()): List<GamingPc> {
        val pool = Executors.newFixedThreadPool(64)
        try {
            val found = ArrayList<GamingPc>()
            for (f in near.flatMap { a -> ports.map { port -> pool.submit(Callable { at(me, a, port) }) } }) {
                val pc = runCatching { f.get() }.getOrNull() ?: continue
                if (known == null) found += pc else if (pc.id == known.id) return listOf(pc)
            }
            return found.distinctBy { it.id }.sortedBy { it.name.lowercase() }
        } finally { pool.shutdownNow() }
    }

    /** What's at an address somebody typed, which can have the port after it. */
    fun at(me: Passport, typed: String): List<GamingPc> {
        val port = typed.substringAfterLast(':', "").toIntOrNull()?.takeIf { typed.count { c -> c == ':' } == 1 && it in 1..65535 }
        return (if (port != null) listOf(port) else Sunshine.PORTS).mapNotNull { at(me, if (port != null) typed.substringBeforeLast(':') else typed, it) }.distinctBy { it.id }
    }

    /** What's at [address], if it is a gaming PC. */
    fun at(me: Passport, address: String, port: Int): GamingPc? {
        if (!Sunshine.knock(address, port)) return null
        val i = runCatching { Sunshine(me, GamingPc("", "", address, port = port)).info() }.getOrNull() ?: return null
        return GamingPc(i.id, i.name, address, i.mac, port = port, secure = i.secure)
    }

    /** Every address beside this TV's own. A bigger network than most houses have is only looked at close by. */
    fun near(): List<String> = here().flatMap { a -> beside(a.address.address, a.networkPrefixLength.toInt()) }.distinct()

    internal fun beside(own: ByteArray, prefix: Int): List<String> {
        val me = own.fold(0) { n, b -> (n shl 8) or (b.toInt() and 0xFF) }
        val mask = -1 shl (32 - prefix.coerceIn(22, 30))
        return (((me and mask) + 1) until (me or mask.inv())).filter { it != me }.map { n -> (3 downTo 0).joinToString(".") { "${(n shr (it * 8)) and 0xFF}" } }
    }

    private fun here() = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { runCatching { it.isUp && !it.isLoopback && !it.isPointToPoint }.getOrDefault(false) }
            .flatMap { it.interfaceAddresses }.filter { (it.address as? Inet4Address)?.isSiteLocalAddress == true }
    }.getOrDefault(emptyList())
}
