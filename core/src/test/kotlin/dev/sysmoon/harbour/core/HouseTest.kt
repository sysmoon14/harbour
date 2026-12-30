package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import java.util.Random
import kotlin.concurrent.thread

class HouseTest {
    private fun chip(json: String) = House.chip(JSONObject(json), "Den")

    @Test fun `dimming goes in tens and heating in its own steps`() {
        val lamp = chip("""{"entity_id":"light.a","state":"on","attributes":{"brightness":94,"supported_color_modes":["brightness"]}}""")
        assertEquals("On, 37%", lamp.value)
        assertEquals("On, 50%", House.turned(lamp, 1).value)
        assertEquals("On, 30%", House.turned(lamp, -1).value)
        val off = House.turned(lamp, -9)
        assertEquals("Off", off.value); assertFalse(off.lit); assertEquals("turn_on", off.call!!.service)
        assertEquals("turn_off", House.setting(off).first.service)
        assertEquals("On, 100%", House.turned(lamp, 40).value)
        assertEquals("""{"brightness_pct":50}""", House.setting(House.turned(lamp, 1)).second.apply { remove("entity_id") }.toString())
        val heat = chip("""{"entity_id":"climate.a","state":"heat","attributes":{"current_temperature":19,"temperature":20.5,"min_temp":7,"max_temp":21,"target_temp_step":0.5}}""")
        assertEquals("19\u00b0 now" to "21\u00b0", House.turned(heat, 3).let { it.value to it.big })
        assertEquals("set_temperature", House.setting(House.turned(heat, -1)).first.service)
    }

    @Test fun `only what can be turned offers to`() {
        assertNull(chip("""{"entity_id":"light.plug","state":"on","attributes":{"supported_color_modes":["onoff"]}}""").dial)
        assertNull(chip("""{"entity_id":"light.gone","state":"unavailable","attributes":{"supported_color_modes":["brightness"]}}""").dial)
        assertNull("heating that is off has nothing to aim for", chip("""{"entity_id":"climate.a","state":"off","attributes":{"current_temperature":19,"temperature":null}}""").dial)
        assertEquals(0.0, chip("""{"entity_id":"light.b","state":"off","attributes":{"supported_color_modes":["color_temp"]}}""").dial!!.now, 0.0)
    }

    @Test fun `heating says how warm it is, how warm it should be, and why`() {
        val zone = """{"entity_id":"climate.den","state":"auto","attributes":{"friendly_name":"Den","hvac_modes":["auto","heat","off"],"preset_modes":["none","boost"],"preset_mode":"%s",
            "current_temperature":18.9,"temperature":16,"min_temp":5,"max_temp":28,"target_temp_step":0.5,"hvac_action":"%s","reason":"16\u00b0 until tomorrow 07:00, then 19\u00b0"}}"""
        val c = chip(zone.format("none", "idle"))
        assertEquals(listOf("18.9\u00b0 now", "16\u00b0", "16\u00b0 until tomorrow 07:00, then 19\u00b0"), listOf(c.value, c.big, c.note))
        assertFalse(c.lit); assertNull("OK turns the dial, not the heating off", c.call)
        assertEquals("16.5\u00b0", House.turned(c, 1).big)
        assertEquals("one place to look in the menu", listOf("Follow its schedule" to true, "Keep one temperature" to false, "Off" to false, "Boost" to false), c.menu.map { it.label to it.lit })
        assertEquals(HouseCall("climate", "set_hvac_mode", with = mapOf("hvac_mode" to "auto")), c.menu[0].call)
        val boosted = chip(zone.format("boost", "heating"))
        assertEquals("18.9\u00b0 now \u00b7 Boost", boosted.value); assertTrue(boosted.lit)
        assertEquals(listOf("Follow its schedule" to false, "Keep one temperature" to false, "Off" to false, "Stop boost" to false, "Boost" to true), boosted.menu.map { it.label to it.lit })
        val chosen = House.chosen(boosted, boosted.menu[0])
        assertEquals("Follow its schedule" to listOf("Follow its schedule"), chosen.value to chosen.menu.filter { it.lit }.map { it.label })
        val off = chip("""{"entity_id":"climate.b","state":"off","attributes":{"hvac_modes":["off","heat"],"current_temperature":15,"temperature":20}}""")
        assertEquals(listOf("15\u00b0 now \u00b7 Off", ""), listOf(off.value, off.big)); assertNull(off.dial)
        assertEquals(listOf("On", "Off"), off.menu.map { it.label })
        val range = chip("""{"entity_id":"climate.c","state":"heat_cool","attributes":{"current_temperature":20,"temperature":null,"target_temp_low":18,"target_temp_high":23}}""")
        assertEquals("18\u201323\u00b0", range.big); assertNull(range.dial); assertTrue(range.menu.isEmpty())
        assertNull(chip("""{"entity_id":"climate.d","state":"unavailable","attributes":{"hvac_modes":["off","heat"],"temperature":20}}""").dial)
    }

    @Test fun `the peek says only what matters`() {
        val chips = listOf("""{"entity_id":"light.a","state":"on","attributes":{"friendly_name":"Den Lamp"}}""", """{"entity_id":"light.b","state":"off","attributes":{}}""",
            """{"entity_id":"climate.a","state":"heat","attributes":{"current_temperature":19.5,"temperature":21}}""", """{"entity_id":"cover.g","state":"closed","attributes":{"friendly_name":"Garage"}}""",
            """{"entity_id":"switch.x","state":"on","attributes":{}}""", """{"entity_id":"binary_sensor.q","state":"off","attributes":{}}""").map(::chip)
        assertEquals(listOf("Lamp on", "19.5\u00b0", "Garage closed"), House.brief(chips))
        assertEquals(listOf("Lights off"), House.brief(chips.subList(1, 2)))
        assertEquals(emptyList<String>(), House.brief(emptyList()))
    }

    @Test fun `states follow Home Assistant's short messages`() {
        val s = HouseStates()
        assertEquals(mapOf("light.a" to null, "light.b" to null), s.take(JSONObject("""{"a":{"light.a":{"s":"off","a":{"friendly_name":"A"},"c":"x","lc":10.5},"light.b":{"s":"on","a":{},"c":"x","lc":1}}}""")))
        assertEquals(mapOf("light.a" to "off"), s.take(JSONObject("""{"c":{"light.a":{"+":{"s":"on","lc":12.5,"c":"y","a":{"brightness":255}}}}}""")))
        assertEquals("on", s["light.a"]!!.getString("state")); assertEquals(12.5, s["light.a"]!!.getDouble("at"), 0.0)
        assertEquals("A", s["light.a"]!!.getJSONObject("attributes").getString("friendly_name"))
        s.take(JSONObject("""{"c":{"light.a":{"+":{"s":"off","lc":13,"c":{"id":"z","user_id":"u"}},"-":{"a":["brightness"]}}}}"""))
        assertFalse(s["light.a"]!!.getJSONObject("attributes").has("brightness"))
        s.take(JSONObject("""{"r":["light.b"]}"""))
        assertEquals("unavailable", s["light.b"]!!.getString("state"))
        assertEquals("a change to something unknown is nothing", emptyMap<String, String?>(), s.take(JSONObject("""{"c":{"light.z":{"+":{"s":"on"}}}}""")))
    }

    @Test fun `the list templates are read a line at a time`() {
        assertEquals(listOf("Nell's", "B"), House.lines("""["a", "Nell\u0027s"]
            |
            |["b", "B"]
            |""".trimMargin()).map { it.getString(1) })
        assertTrue(House.choicesTemplates().size == 2 && House.choicesTemplates().none { "camera" in it })
    }

    // The panel.

    private fun PanelNav.go(vararg d: Dir) = d.forEach { move(it) }

    @Test fun `the panel goes across, down to the cameras and back out of the top`() {
        val n = PanelNav().apply { size(6, 3) }
        n.go(Dir.RIGHT, Dir.RIGHT, Dir.RIGHT); assertEquals(3, n.control)
        assertFalse(n.move(Dir.RIGHT))
        n.go(Dir.DOWN); assertEquals("a short row takes its last", 5, n.control)
        n.go(Dir.DOWN); assertEquals(1, n.camera); assertEquals(-1, n.control)
        n.go(Dir.RIGHT); assertEquals(2, n.camera); assertFalse(n.move(Dir.RIGHT)); assertFalse(n.move(Dir.DOWN))
        n.go(Dir.UP, Dir.UP); assertEquals(1, n.control)
        assertFalse("up from the top row leaves", n.move(Dir.UP))
        n.go(Dir.DOWN, Dir.DOWN); n.size(2, 3); assertEquals("stays on its camera when controls go", 1, n.camera)
        n.size(2, 0); assertEquals(1, n.control)
    }

    @Test fun `mashing the panel never breaks it`() {
        val r = Random(3)
        val n = PanelNav()
        repeat(20_000) {
            if (r.nextInt(30) == 0) n.size(r.nextInt(9), r.nextInt(5))
            n.move(Dir.entries[r.nextInt(4)])
            assertTrue(n.at in 0..maxOf(0, n.count - 1))
            assertTrue(n.count == 0 || (n.control >= 0) != (n.camera >= 0))
        }
    }

    // The line itself.

    private fun server(talk: (DataInputStream, OutputStream) -> Unit): String {
        val s = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            s.use { s.accept().use { c ->
                val input = DataInputStream(c.getInputStream().buffered())
                val head = generateSequence { buildString { while (true) { val b = input.read(); if (b == 10 || b < 0) break; if (b != 13) append(b.toChar()) } }.ifEmpty { null } }.toList()
                val key = head.first { it.startsWith("Sec-WebSocket-Key") }.substringAfter(": ")
                val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                c.getOutputStream().write("HTTP/1.1 101 Switching\r\nsec-websocket-accept: $accept\r\n\r\n".toByteArray())
                runCatching { talk(input, c.getOutputStream()) }
            } }
        }
        return "http://127.0.0.1:${s.localPort}"
    }

    private fun DataInputStream.frame(): Pair<Int, ByteArray> {
        val kind = readUnsignedByte()
        val n = when (val size = readUnsignedByte() and 127) { 126 -> readUnsignedShort(); 127 -> readLong().toInt(); else -> size }
        val mask = ByteArray(4).also(::readFully)
        return kind to ByteArray(n).also(::readFully).also { b -> b.indices.forEach { b[it] = (b[it].toInt() xor mask[it and 3].toInt()).toByte() } }
    }

    @Test(timeout = 10_000) fun `every size arrives whole, pieces join up and pings are answered`() {
        val sizes = listOf(0, 125, 126, 65_535, 65_536, 200_000)
        val url = server { from, to ->
            // Echo what comes, then a message in pieces with a ping in the middle.
            repeat(sizes.size) {
                val (kind, body) = from.frame()
                check(kind == 0x81)
                to.write(0x81)
                when { body.size < 126 -> to.write(body.size); body.size < 65_536 -> { to.write(126); to.write(body.size shr 8); to.write(body.size and 255) }; else -> { to.write(127); for (s in 56 downTo 0 step 8) to.write((body.size.toLong() shr s).toInt() and 255) } }
                to.write(body); to.flush()
            }
            to.write(byteArrayOf(0x01, 3) + "caf".toByteArray() + byteArrayOf(0x89.toByte(), 2) + "hi".toByteArray() + byteArrayOf(0x80.toByte(), 2) + "\u00e9".toByteArray())
            to.flush()
            val (pong, said) = from.frame()
            val ok = pong == 0x8A && String(said) == "hi"
            to.write(byteArrayOf(0x81.toByte(), 2) + (if (ok) "ok" else "no").toByteArray() + byteArrayOf(0x88.toByte(), 0)); to.flush()
            from.read()
        }
        Wire.open(url, "/api/websocket").use { w ->
            for (n in sizes) { val s = "x".repeat(n); w.send(s); assertEquals(s, w.receive()) }
            assertEquals("caf\u00e9", w.receive()); assertEquals("ok", w.receive()); assertNull(w.receive())
        }
    }

    @Test(timeout = 10_000) fun `anything that isn't a WebSocket is turned down`() {
        for (answer in listOf("HTTP/1.1 200 OK\r\n\r\nhello", "HTTP/1.1 101 Sure\r\nSec-WebSocket-Accept: wrong\r\n\r\n", "nonsense\r\n\r\n")) {
            val s = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            thread(isDaemon = true) { runCatching { s.accept().use { it.getOutputStream().write(answer.toByteArray()); Thread.sleep(200) } } }
            assertThrows(IOException::class.java) { Wire.open("http://127.0.0.1:${s.localPort}", "/api/websocket") }
            s.close()
        }
    }
}

class WeatherTest {
    @Test fun `the real forecast, not one made up for show`() {
        assertEquals(listOf("weather.home" to "Home", "weather.festive" to "Festive Snow"), Weather.choices("[\"weather.home\", \"Home\"]\n[\"weather.festive\", \"Festive Snow\"]\n[\"weather.bad id\", \"x\"]\n"))
        assertEquals(emptyList<Pair<String, String>>(), Weather.choices("\n"))
        assertEquals(Weather("rain", "8\u00b0"), Weather.of(org.json.JSONObject("""{"state":"pouring","attributes":{"temperature":7.6}}""")))
        assertEquals(null, Weather.of(org.json.JSONObject("""{"state":"unavailable","attributes":{}}""")))
    }

    @Test fun `something named after its room says what it is`() {
        fun name(id: String, name: String) = House.chip(JSONObject("""{"entity_id":"$id","state":"off","attributes":{"friendly_name":"$name"}}"""), "Den").label
        assertEquals("Heating", name("climate.den", "Den"))
        assertEquals("Lights", name("light.den", "den"))
        assertEquals("Lamp", name("light.den_lamp", "Den Lamp"))
        assertEquals("a name from somewhere else is left alone", "Kitchen", name("climate.kitchen", "Kitchen"))
    }

    @Test fun `an old picture says how old`() {
        val zone = java.util.TimeZone.getTimeZone("Europe/London")
        fun at(s: String) = java.time.Instant.parse(s).toEpochMilli()
        val now = at("2026-12-23T00:10:00Z")
        assertEquals(listOf("00:05", "Tue 18:38", "Fri 09:00", "2 Dec"), listOf("2026-12-23T00:05:00Z", "2026-12-22T18:38:48Z", "2026-12-18T09:00:00Z", "2026-12-02T12:00:00Z").map { Say.since(at(it), now, zone) })
    }

    @Test fun `what the room says of itself, with a sign for each`() {
        fun chip(id: String, name: String, state: String, more: String = "") = House.chip(org.json.JSONObject("""{"entity_id":"$id","state":"$state","attributes":{"friendly_name":"Den $name"$more}}"""), "Den")
        fun said(vararg c: Chip) = House.telling(c.toList()).map { it.second }
        val lamp = chip("light.a", "Lamp", "on", ""","brightness":102,"supported_color_modes":["brightness"]""")
        val ceiling = chip("light.b", "Ceiling", "on")
        assertEquals(listOf("40%"), said(lamp, chip("light.b", "Ceiling", "off")))
        assertEquals(listOf("2 on"), said(lamp, ceiling))
        assertEquals(listOf("Off"), said(chip("light.b", "Ceiling", "off")))
        assertEquals("a door says which it is", listOf("20.8\u00b0", "Garage closed"), said(chip("climate.c", "Heating", "heat", ""","current_temperature":20.8,"temperature":21"""), chip("cover.d", "Garage", "closed")))
        assertEquals(emptyList<String>(), said(chip("switch.e", "Fan", "on")))
    }
}
