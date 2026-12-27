package dev.sysmoon.harbour.tv.home

import dev.sysmoon.harbour.tv.data.MqttConfig
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class MqttLinkTest {
    private val broker = Broker("sesame")
    /** A real one, for trying this against by hand: MQTT_PORT=1883. */
    private val cfg = MqttConfig(true, "127.0.0.1", System.getenv("MQTT_PORT")?.toInt() ?: broker.port, "tv", "sesame")
    /** Somewhere of its own each time, as a real one keeps things. */
    private val at = "t" + java.util.UUID.randomUUID().toString().take(6)
    private fun until(what: String, ok: () -> Boolean) { repeat(300) { if (ok()) return; Thread.sleep(10) }; throw AssertionError("Never happened: $what. ${broker.said}") }
    @After fun stop() = broker.close()

    @Test fun whatIsSaidIsKeptAndHeard() = runBlocking {
        val heard = CopyOnWriteArrayList<MqttLink.Heard>()
        val a = MqttLink(cfg, "a"); val b = MqttLink(cfg, "b")
        a.connect("$at/up"); b.connect()
        a.publish("$at/up", "online"); a.publish("$at/once", "gone", keep = false)
        b.subscribe("$at/#") { heard += it }
        until("what was kept") { heard.any { it.topic == "$at/up" && it.text == "online" && it.kept } }
        assertTrue(heard.none { it.topic == "$at/once" })
        val long = "Caf\u00e9 \u2013 " + "x".repeat(40_000)
        a.publish("$at/new", long)
        until("something new") { heard.any { it.topic == "$at/new" && it.text == long && !it.kept } }
        // Many at once each get their own answer.
        (1..200).map { n -> async { a.publish("$at/many", "$n") } }.awaitAll()
        until("all of them") { heard.count { it.topic == "$at/many" } == 200 }
        a.close("$at/up"); until("goodbye") { heard.any { it.topic == "$at/up" && it.text == "offline" && !it.kept } }
        assertFalse(a.up); assertTrue(runCatching { a.publish("$at/up", "x") }.isFailure)
        b.close()
    }

    @Test fun oneThatVanishesIsSaidToBeOffline() = runBlocking {
        val heard = CopyOnWriteArrayList<MqttLink.Heard>()
        val b = MqttLink(cfg, "b"); b.connect(); b.subscribe("$at/#") { heard += it }
        val a = MqttLink(cfg, "a"); a.connect("$at/up"); a.publish("$at/up", "online")
        // The same TV again, before the broker knew the first had gone.
        val again = MqttLink(cfg, "a"); again.connect("$at/up"); again.publish("$at/up", "online")
        withTimeout(5_000) { a.lost.await() }
        until("offline, and then online") { heard.map { it.text } == listOf("online", "offline", "online") }
        again.close(); b.close()
    }

    @Test fun whyNotInPlainWords() = runBlocking {
        fun why(c: MqttConfig) = runBlocking { MqttLink.reason(runCatching { MqttLink(c, "x").connect() }.exceptionOrNull()!!, c) }
        assertEquals("The broker didn\u2019t accept the username or password", why(cfg.copy(password = "wrong")))
        val shut = java.net.ServerSocket(0).use { it.localPort }
        assertEquals("Nothing answered at 127.0.0.1:$shut", why(cfg.copy(port = shut)))
        val web = java.net.ServerSocket(0); Thread { runCatching { web.accept().getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()) } }.start()
        assertTrue("MQTT" in why(cfg.copy(port = web.localPort))); web.close()
    }

    @Test fun longerEachTimeUntilItHolds() {
        var now = 1_000L
        val r = Retry { now }
        assertEquals(listOf(1_000L, 2_000L, 5_000L, 15_000L, 15_000L), List(5) { r.next() })
        r.connected(); now += 5_000; assertEquals("let go again at once", 15_000L, r.next())
        r.connected(); now += 61_000; assertEquals(1_000L, r.next())
    }
}
