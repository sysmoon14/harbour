package dev.sysmoon.harbour.tv.home

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A very small MQTT broker for tests: it keeps what it's told to, passes the rest on, and says a client's last words for it. */
class Broker(private val password: String? = null) : Closeable {
    private val server = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    val port get() = server.localPort
    val kept = ConcurrentHashMap<String, String>()
    /** Everything that has been said, in order, by whichever name. */
    val said = CopyOnWriteArrayList<Triple<String, String, String>>()
    private val here = CopyOnWriteArrayList<Client>()
    val clients get() = here.map { it.name }

    inner class Client(private val s: Socket) {
        var name = ""; var will: Pair<String, String>? = null; val wants = CopyOnWriteArrayList<String>()
        private val out = DataOutputStream(s.getOutputStream())
        fun send(head: Int, body: ByteArray) = synchronized(out) {
            out.write(head); var left = body.size
            do { val b = left and 0x7F; left = left shr 7; out.write(if (left > 0) b or 0x80 else b) } while (left > 0)
            out.write(body); out.flush()
        }
        fun drop() = s.close()
        /** Its last words have been said. */
        val gone = CountDownLatch(1)
        fun run() = try { talk() } catch (_: Exception) { } finally { here -= this; s.close(); will?.let { (t, m) -> tell(name, t, m, true) }; gone.countDown() }
        private fun talk() {
            val i = DataInputStream(s.getInputStream().buffered())
            while (true) {
                val head = i.readUnsignedByte()
                var size = 0; var shift = 0
                while (true) { val b = i.readUnsignedByte(); size = size or (b and 0x7F shl shift); shift += 7; if (b and 0x80 == 0) break }
                val body = ByteArray(size).also(i::readFully)
                val d = DataInputStream(body.inputStream())
                when (head shr 4) {
                    1 -> {
                        check(d.readUTF() == "MQTT" && d.readByte().toInt() == 4); val flags = d.readUnsignedByte(); d.readShort()
                        name = d.readUTF()
                        if (flags and 4 != 0) will = d.readUTF() to d.readUTF()
                        val key = if (flags and 0x80 != 0) { d.readUTF(); d.readUTF() } else null
                        if (password != null && key != password) { will = null; send(0x20, byteArrayOf(0, 5)); return }
                        // As a real one does: the old one is said to be gone before the new one is let in.
                        here.filter { it.name == name }.forEach { it.drop(); it.gone.await(5, TimeUnit.SECONDS) }
                        here += this; send(0x20, byteArrayOf(0, 0))
                    }
                    3 -> {
                        val topic = d.readUTF(); val number = if (head shr 1 and 3 > 0) d.readUnsignedShort() else 0
                        tell(name, topic, String(d.readBytes()), head and 1 != 0)
                        if (number > 0) send(0x40, byteArrayOf((number shr 8).toByte(), number.toByte()))
                    }
                    8 -> { val number = d.readUnsignedShort(); val t = d.readUTF(); wants += t; send(0x90, byteArrayOf((number shr 8).toByte(), number.toByte(), 1)); kept.filter { (k, _) -> matches(t, k) }.forEach { (k, v) -> pass(k, v, true) } }
                    12 -> send(0xD0, ByteArray(0))
                    14 -> { will = null; return }
                }
            }
        }
        fun pass(topic: String, text: String, old: Boolean) = send(0x32 or if (old) 1 else 0, ByteArrayOutputStream().also { DataOutputStream(it).run { writeUTF(topic); writeShort(7); write(text.toByteArray()) } }.toByteArray())
    }

    /** As if [who] had said it. */
    fun tell(who: String, topic: String, text: String, keep: Boolean) {
        said += Triple(who, topic, text)
        if (keep) { if (text.isEmpty()) kept -= topic else kept[topic] = text }
        here.filter { c -> c.wants.any { matches(it, topic) } }.forEach { runCatching { it.pass(topic, text, false) } }
    }
    fun drop(name: String) = here.filter { it.name == name }.forEach { it.drop() }
    private fun matches(pattern: String, topic: String): Boolean {
        val p = pattern.split('/'); val t = topic.split('/')
        for (i in p.indices) { if (p[i] == "#") return true; if (i >= t.size || p[i] != "+" && p[i] != t[i]) return false }
        return p.size == t.size
    }

    init { Thread { runCatching { while (true) { val s = server.accept(); Thread { Client(s).run() }.apply { isDaemon = true }.start() } } }.apply { isDaemon = true }.start() }
    override fun close() { server.close(); here.forEach { it.drop() } }
}
