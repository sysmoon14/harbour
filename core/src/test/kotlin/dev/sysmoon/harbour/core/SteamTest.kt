package dev.sysmoon.harbour.core

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** What Harbour asks the plugin on the PC, of something that answers as it does. */
class SteamTest {
    private val me = Passport.make()
    private val them = Passport.make()
    private val lines = AtomicInteger()
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var known = true
    @Volatile private var hangUp = false
    private val said = mutableMapOf<String, String>()

    private val server = (SSLContext.getInstance("TLS").apply {
        val keys = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); setKeyEntry("pc", them.key, CharArray(0), arrayOf(them.cert)) }
        val anyone = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = Unit
        }
        init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, CharArray(0)) }.keyManagers, arrayOf(anyone), null)
    }.serverSocketFactory.createServerSocket(0, 50, InetAddress.getLoopbackAddress()) as SSLServerSocket).apply { wantClientAuth = true }

    private val ear = thread(isDaemon = true) { while (true) { val s = runCatching { server.accept() }.getOrNull() ?: break; lines.incrementAndGet(); thread(isDaemon = true) { runCatching { serve(s as SSLSocket) } } } }
    @After fun stop() = server.close()

    private fun serve(s: SSLSocket) = s.use {
        val from = s.inputStream.bufferedReader()
        while (true) {
            val first = from.readLine() ?: return@use
            val more = generateSequence { from.readLine().takeIf { it.isNotEmpty() } }.associate { it.substringBefore(": ").lowercase() to it.substringAfter(": ") }
            val body = CharArray(more["content-length"]?.toInt() ?: 0).also { if (it.isNotEmpty()) from.read(it) }.concatToString()
            // Made up before it answers, as whoever asked may change it as soon as they hear.
            val last = hangUp
            val shown = runCatching { s.session.peerCertificates[0] }.getOrNull()
            assertTrue("x-harbour" in more)
            val (how, path) = first.split(' ')
            asked += "$how $path$body"
            val open = path == "/" || path == "/pair"
            val answer = said[path]
            val code = if (!open && !(known && shown == me.cert)) 401 else if (answer == null) 404 else 200
            val out = answer.orEmpty().toByteArray().takeIf { code == 200 } ?: ByteArray(0)
            s.outputStream.write("HTTP/1.1 $code OK\r\nContent-Length: ${out.size}\r\nETag: \"abc\"\r\nConnection: keep-alive\r\n\r\n".toByteArray() + out)
            s.outputStream.flush()
            if (last) return@use
        }
    }

    private fun pc(cert: Passport? = them) = GamingPc("a", "Apollo", "127.0.0.1", cert = cert?.let { Base64.getEncoder().encodeToString(it.cert.encoded) }.orEmpty())
    private fun steam(cert: Passport? = them) = Steam(me, pc(cert), server.localPort)
    private fun fails(what: () -> Unit) = runCatching(what).exceptionOrNull()!!

    @Test fun `the library, as the PC has it`() {
        said["/library"] = """{"games":[{"id":"15013955706812366848","app":3495708971,"name":"Mario Kart World","installed":true,"art":"chl-1a2b"},
            {"id":"570","app":570,"name":"Dota 2","sort":"Dota","installed":true,"steam":true,"played":1788025796,"minutes":54.5,"released":1373328000,"score":81,"couch":true}],"hidden":[400],"collections":[{"name":"To finish","games":["570","15013955706812366848"]}]}"""
        val l = steam().library()
        assertEquals("abc", l.mark); assertEquals(setOf(400L), l.hidden)
        assertEquals(SteamGame("15013955706812366848", 3495708971, "Mario Kart World", here = true, art = "chl-1a2b"), l.games[0])
        assertEquals(SteamGame("570", 570, "Dota 2", "Dota", true, true, 1788025796, 54, 1373328000, 81, true), l.games[1])
        assertEquals("steam:15013955706812366848/logo/1a2b", l.games[0].picture(Shot.LOGO))
        assertEquals(listOf(GameSet("To finish", setOf("570", "15013955706812366848"))), l.sets)
        assertTrue("an older plugin doesn't say", SteamLibrary.read("""{"games":[],"hidden":[]}""", "").sets.isEmpty())
        SteamLibrary.load(l.save()).let { assertEquals(l.games, it.games); assertEquals(l.sets, it.sets); assertEquals(l.hidden, it.hidden); assertEquals(l.mark, it.mark) }
        assertEquals("", l.games[0].picture(Shot.WIDE)); assertEquals("", l.games[1].picture(Shot.COVER))
    }

    @Test fun `one line does for everything, and another is found when it has gone`() {
        said["/now"] = """{"library":"abc","taken":{"570":"Alex"}}"""; said["/art/570/cover"] = "a picture"; said["/about/570"] = """{"text":"Two teams.","by":"Valve","tags":["MOBA"]}"""
        val s = steam()
        assertEquals(mapOf("570" to "Alex"), s.now().taken)
        assertArrayEquals("a picture".toByteArray(), s.picture("steam:570/cover/1a2b"))
        assertEquals(GameAbout("Two teams.", "Valve", listOf("MOBA")), s.about("570"))
        assertEquals(1, lines.get())
        assertEquals(404, (fails { s.about("1") } as PcSaysNo).code)
        hangUp = true
        s.now(); s.now(); hangUp = false; s.now()
        assertEquals("abc", s.now().mark)
        assertEquals(3, lines.get())
        s.hangUp(); s.now(); assertEquals(4, lines.get())
        assertEquals(GameAbout("a", "b", listOf("c"), "d"), GameAbout.load(GameAbout("a", "b", listOf("c"), "d").save()))
    }

    @Test fun `it's for a TV that's paired, with the PC it was paired with`() {
        said["/library"] = """{"games":[]}"""
        known = false
        assertTrue(fails { steam().library() } is NotPaired)
        known = true
        assertTrue("somebody else's certificate", fails { steam(me).library() } is NotPaired)
        assertTrue(steam().library().games.isEmpty())
        // One that is being closed can still take whoever is just arriving.
        server.close(); ear.join()
        assertTrue(fails { steam().library() } is IOException)
    }

    @Test fun `before that it can only ask to be let in`() {
        said["/"] = """{"harbour":2,"name":"Apollo","pairs":true}"""; said["/pair"] = """{"ok":true}"""
        val s = steam(null)
        assertTrue(s.asks())
        assertEquals(null, s.ask("0412", "Snug TV"))
        assertEquals("""POST /pair{"pin":"0412","name":"Snug TV"}""", asked.last())
        said["/pair"] = """{"ok":false,"why":"no"}"""; assertEquals(Refusal.NO, s.ask("0412", "Snug TV"))
        said["/pair"] = """{"ok":false,"why":"off"}"""; assertEquals(Refusal.NOBODY, s.ask("0412", "Snug TV"))
        said["/"] = """{"harbour":2,"pairs":false}"""; assertFalse(s.asks())
        assertTrue(fails { s.library() } is NotPaired)
    }
}
