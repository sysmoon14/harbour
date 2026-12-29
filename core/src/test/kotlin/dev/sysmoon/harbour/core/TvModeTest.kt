package dev.sysmoon.harbour.core

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class TvModeTest {
    private val ends = ArrayList<() -> Unit>()
    @After fun after() = ends.forEach { it() }

    /** A Philips TV, as far as this goes. It only lets in who it knows, and forgets each challenge after three goes. */
    private inner class Tv {
        val asked = CopyOnWriteArrayList<Triple<String, String, Boolean>>()
        var id = ""; var style = 23; var busy = false; var nonce = 0; var goes = 0
        private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val body = x.requestBody.readBytes().decodeToString(); val path = x.requestURI.path
                val a = x.requestHeaders.getFirst("Authorization").orEmpty(); fun part(k: String) = Regex("\\b$k=\"?([^\",]+)").find(a)?.groupValues?.get(1).orEmpty()
                val known = id.isNotEmpty() && part("nonce") == "n$nonce" && ++goes <= 3 && part("response") == md5(md5("$id:XTV:secret") + ":n$nonce:${part("nc")}:${part("cnonce")}:auth:" + md5("${x.requestMethod}:$path"))
                val open = path == "/6/system" || path == "/6/pair/request"
                asked += Triple(path, body, known)
                val (code, said) = when {
                    !open && !known -> { nonce++; goes = 0; x.responseHeaders.add("WWW-Authenticate", "Digest realm=\"XTV\", nonce=\"n$nonce\", qop=\"auth\", opaque=\"o\""); 401 to "no" }
                    path == "/6/system" -> 200 to """{"name":"TV"}"""
                    path == "/6/pair/request" -> if (busy) 200 to """{"error_id":"CONCURRENT_PAIRING"}""" else { id = JSONObject(body).getJSONObject("device").getString("id"); 200 to """{"error_id":"SUCCESS","auth_key":"secret","timestamp":1234,"timeout":60}""" }
                    path == "/6/pair/grant" -> 200 to if (JSONObject(body).getJSONObject("auth").getString("pin") == "4821") """{"error_id":"SUCCESS"}""" else """{"error_id":"INVALID_PIN"}"""
                    path.endsWith("/structure") -> 200 to """{"node":{"node_id":1,"data":{"nodes":[{"node_id":7,"context":"picture_style"},{"node_id":2,"data":{"nodes":[{"node_id":9,"context":"motion_style"}]}}]}}}"""
                    path.endsWith("/update") -> { style = JSONObject(body).getJSONArray("values").getJSONObject(0).getJSONObject("value").also { assertEquals(7, it.getInt("Nodeid")) }.getJSONObject("data").getInt("selected_item"); 200 to "" }
                    else -> 200 to """{"values":[{"value":{"Nodeid":9,"Controllable":${style != 6 && style != 12}}}]}"""
                }
                val b = said.toByteArray(); x.sendResponseHeaders(code, if (b.isEmpty()) -1 else b.size.toLong()); x.responseBody.use { it.write(b) }
            }
            start()
        }
        val url = "http://127.0.0.1:${server.address.port}"
        init { ends += { server.stop(0) } }
    }

    @Test fun `a Philips TV shows a code, and then does as it's told`() {
        val tv = Tv(); val p = Philips(tv.url); assertTrue(p.here())
        val a = p.begin()
        assertEquals("That isn't the code", runCatching { p.grant(a, "1111") }.exceptionOrNull()?.message)
        val pass = p.grant(p.begin(), "4821"); assertEquals(7 to 9, pass.style to pass.motion); assertEquals(pass, TvPass.load(pass.save()))
        val auth = JSONObject(tv.asked.last { it.first == "/6/pair/grant" }.second).getJSONObject("auth"); assertEquals(1234, auth.getInt("auth_timestamp")); assertEquals(20, Base64.getDecoder().decode(auth.getString("auth_signature")).size)
        // Another day.
        val q = Philips(tv.url, pass); assertFalse(q.gaming()); q.look(Philips.game(true)); assertEquals(12, tv.style); assertTrue(q.gaming())
        tv.asked.clear(); q.look(TvLook.AI.of(true)); assertEquals(24, tv.style); assertFalse("a new challenge is answered too", q.gaming())
        assertTrue("and mostly there's no being turned away", tv.asked.count { !it.third } <= 1)
        tv.id = "somebody else"; assertTrue(runCatching { q.look(6) }.exceptionOrNull() is Philips.Refused); assertEquals(24, tv.style)
        tv.busy = true; assertTrue(runCatching { p.begin() }.exceptionOrNull()!!.message!!.contains("another code"))
        assertFalse("any other TV", Philips("http://127.0.0.1:9").here()); assertNull(TvPass.load("{}"))
    }

    /** A TV's debugging. [knows] is whose key it has, and [yes] what somebody says when it asks. */
    private inner class Bridge(var yes: Boolean = true) {
        var knows: Pair<BigInteger, BigInteger>? = null
        val ran = CopyOnWriteArrayList<String>(); var questions = 0
        private val door = ServerSocket(0).also { ends += { it.close() } }
        val port = door.localPort
        init { thread(isDaemon = true) { while (!door.isClosed) runCatching { door.accept().use { talk(it) } } } }
        private fun talk(s: java.net.Socket) {
            val from = DataInputStream(s.getInputStream()); val to = s.getOutputStream(); val token = ByteArray(20) { it.toByte() }
            fun send(what: String, a: Int, b: Int, with: ByteArray) { val w = ByteBuffer.wrap(what.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).getInt(); to.write(ByteBuffer.allocate(24 + with.size).order(ByteOrder.LITTLE_ENDIAN).putInt(w).putInt(a).putInt(b).putInt(with.size).putInt(0).putInt(w.inv()).put(with).array()) }
            while (true) {
                val h = ByteBuffer.wrap(ByteArray(24).also(from::readFully)).order(ByteOrder.LITTLE_ENDIAN); val w = h.getInt(); val what = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(w).array().decodeToString()
                val a = h.getInt(); h.getInt(); val with = ByteArray(h.getInt()); val sum = h.getInt(); assertEquals(w.inv(), h.getInt()); from.readFully(with); assertEquals(with.sumOf { it.toInt() and 255 }, sum)
                when (what) {
                    "CNXN" -> send("AUTH", 1, 0, token)
                    "AUTH" -> if (a == 2) {
                        val k = knows; val plain = k?.let { BigInteger(1, with).modPow(it.second, it.first).toByteArray() }
                        if (plain != null && plain.size == 255 && plain[0] == 1.toByte() && plain.takeLast(20) == token.toList() && plain.takeLast(35).take(2) == listOf<Byte>(0x30, 0x21)) send("CNXN", 0, 4096, "device::".toByteArray()) else send("AUTH", 1, 0, token)
                    } else {
                        questions++
                        val b = ByteBuffer.wrap(Base64.getDecoder().decode(with.decodeToString().substringBefore(' '))).order(ByteOrder.LITTLE_ENDIAN); assertEquals(524, b.remaining()); assertEquals(64, b.getInt()); val inv = b.getInt()
                        fun big(): BigInteger { val w256 = ByteArray(256); b.get(w256); return BigInteger(1, w256.reversedArray()) }
                        val n = big(); val rr = big(); val e = b.getInt()
                        assertEquals("what saves Android some arithmetic is right", -1, n.toInt() * inv); assertEquals(BigInteger.TWO.pow(4096).mod(n), rr); assertEquals(65537, e)
                        if (!yes) return
                        knows = n to e.toBigInteger(); send("CNXN", 0, 4096, "device::".toByteArray())
                    }
                    "OPEN" -> { ran += with.decodeToString().removeSuffix("\u0000"); send("OKAY", 5, 1, ByteArray(0)); send("WRTE", 5, 1, "done".toByteArray()) }
                    "OKAY" -> { assertEquals(1, a); send("CLSE", 5, 1, ByteArray(0)); return }
                }
            }
        }
    }

    @Test fun `the TV's own command line, once somebody has said yes`() {
        val key = AdbKey.make(); val tv = Bridge()
        assertTrue("never asks in the middle of something", runCatching { Adb(key, tv.port).run("id") }.exceptionOrNull() is Adb.NotAllowed); assertEquals(0, tv.questions)
        tv.yes = false; assertTrue(runCatching { Adb(key, tv.port).run("id", 2_000) }.isFailure); assertTrue(tv.ran.isEmpty())
        tv.yes = true; assertEquals("done", Adb(key, tv.port).run("id", 2_000)); assertEquals(listOf("shell:id"), tv.ran.toList())
        assertEquals("asked once", "done", Adb(AdbKey.load(key.save())!!, tv.port).run("settings list system")); assertEquals(2, tv.questions)
        assertTrue("someone else", runCatching { Adb(AdbKey.make(), tv.port).run("id") }.exceptionOrNull() is Adb.NotAllowed)
        assertTrue("there isn't one", runCatching { Adb(key, 9).run("id") }.isFailure); assertNull(AdbKey.load("?"))
    }

    @Test fun `a Shield's list of games`() {
        val had = "com.nvidia.tegrazone3,com.limelight.noir"
        val on = GameList.with(had, "dev.sysmoon.harbour", true); assertEquals("$had,dev.sysmoon.harbour", on); assertEquals("not twice", on, GameList.with(on, "dev.sysmoon.harbour", true))
        assertTrue(GameList.has(on, "dev.sysmoon.harbour")); assertFalse("part of a name isn't it", GameList.has("dev.sysmoon.harbour.other", "dev.sysmoon.harbour"))
        assertEquals("as it was", had, GameList.with(on, "dev.sysmoon.harbour", false)); assertEquals("", GameList.with("dev.sysmoon.harbour", "dev.sysmoon.harbour", false))
        assertEquals("settings put system allm_enable_apps $had", GameList.command(had)); assertEquals("settings delete system allm_enable_apps", GameList.command("")); assertNull(GameList.command("a;reboot"))
    }
}
