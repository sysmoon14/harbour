package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallersTest {
    private val cameras = listOf("""["camera.bell_clear","Bell Snapshots clear","out",0,"d1"]""", """["camera.bell_fluent","Bell Snapshots fluent","out",0,"d1"]""", """["camera.front","Front","out",2,"d2"]""",
        """["camera.front_hall","Front Hall","in",2,"d3"]""", """["camera.back","Back","out",2,"d4"]""").map(::JSONArray)

    @Test fun `bells are on, people are off, and each finds its camera`() {
        val found = Callers.suggest(listOf("""["binary_sensor.front_person_occupancy","Front Person occupancy","out","occupancy","d2"]""", """["binary_sensor.front_door_person_occupancy","Front Door Person occupancy",null,"occupancy","z1"]""",
            """["binary_sensor.bell_visitor","Bell Visitor","out","","d1"]""", """["binary_sensor.bell_person","Bell Person","out","motion","d1"]""", """["binary_sensor.bell_battery_low","Bell Battery low","out","battery","d1"]""",
            """["binary_sensor.car_charging_pending","Charging pending","out","","c1"]""", """["event.gate","Gate","out","doorbell","g1"]""", """["event.dishwasher","Dishwasher","in","button","g2"]""").map(::JSONArray), cameras)
        assertEquals(listOf("Bell", "Gate", "Front", "Front Door", "Bell"), found.map { it.name })
        assertEquals(listOf(true, true, false, false, false), found.map { it.on }); assertEquals(found.map { it.ring }, found.map { it.on })
        assertEquals("the quick picture, then the wired camera", "camera.bell_fluent" to "camera.front", found[0].let { it.camera to it.full })
        assertEquals("nothing to show, but still something to open", "" to "camera.front", found[1].let { it.camera to it.full })
        assertEquals("a zone uses the camera it's named after", "camera.front" to "camera.front", found[3].let { it.camera to it.full })
        assertEquals(found, Caller.list(Caller.json(found)))
    }

    @Test fun `what's saved is only ever entities`() {
        assertNull(Caller.of(JSONObject("""{"sensor":"nonsense"}""")))
        val c = Caller.of(JSONObject("""{"sensor":"binary_sensor.a","camera":"camera.b?x=1","full":"light.z","on":true}"""))!!
        assertEquals("" to "", c.camera to c.full)
    }

    private var now = 1_000_000_000L
    private val door = Doorkeeper { now }
    private val bell = Caller("binary_sensor.bell", "Bell", true, "camera.a", "camera.a", true)
    private val person = Caller("binary_sensor.person", "Front", false, "camera.a", "camera.a", true)
    private fun state(s: String, ageMs: Long = 0) = JSONObject().put("state", s).put("at", (now - ageMs) / 1000.0)

    @Test fun `a bell is news as it's pressed, even if the clocks disagree`() {
        assertTrue(door.news(bell, state("on", ageMs = 600_000), "off"))
        assertFalse(door.news(bell, state("off"), "on"))
        now += 3_000; assertFalse("the same visitor, pressing again at once", door.news(bell, state("on"), "off"))
        now += 9_000; assertTrue(door.news(bell, state("on"), "off"))
        assertFalse(door.news(bell.copy(on = false, sensor = "binary_sensor.other"), state("on"), "off"))
    }

    @Test fun `after a gap, only a bell that has just gone`() {
        assertFalse(door.news(bell, state("on", ageMs = 60_000), null))
        assertTrue(door.news(bell, state("on", ageMs = 4_000), null))
        assertFalse(door.news(person, state("on", ageMs = 1_000), null)); assertFalse(door.news(person, state("on"), "unavailable"))
    }

    @Test fun `someone pottering about outside is news once`() {
        assertTrue(door.news(person, state("on"), "off"))
        repeat(10) { now += 60_000; assertFalse(door.news(person, state("on"), "off")) }
        now += 121_000; assertTrue(door.news(person, state("on"), "off"))
    }

    @Test fun `bells that are events carry their own time`() {
        val e = bell.copy(sensor = "event.bell")
        now = java.time.Instant.parse("2026-12-22T21:00:10Z").toEpochMilli()
        fun at(s: String) = JSONObject().put("state", s)
        assertFalse("restored after a restart", door.news(e, at("2026-12-22T18:38:48.857+00:00"), "unavailable"))
        assertTrue(door.news(e, at("2026-12-22T21:00:08.120+00:00"), "2026-12-22T18:38:48.857+00:00"))
        assertFalse(door.news(e, at("unknown"), "2026-12-22T18:38:48.857+00:00"))
    }

    @Test fun `cameras are named for people`() {
        fun name(friendly: String, features: Int = 2) = House.camera(JSONObject().put("entity_id", "camera.x").put("state", "idle").put("attributes", JSONObject().put("friendly_name", friendly).put("supported_features", features)), "Den")
        assertEquals(listOf("Front", "Bell", "Garage", "Back Garden"), listOf("Front Camera Main stream", "Bell Snapshots fluent", "Garage", "Back Garden Camera Sub stream").map { name(it).name })
        assertTrue(name("A").live); assertFalse(name("A", 0).live)
    }
}
