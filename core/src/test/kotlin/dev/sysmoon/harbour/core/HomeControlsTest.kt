package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Heating with everything it can do, lights that can't dim, and cameras as you'd think of them. */
class HomeControlsTest {
    private fun chip(json: String, plain: Boolean = false) = House.chip(JSONObject(json), "Den", plain)
    private fun zone(preset: String, more: String = "") = """{"entity_id":"climate.den","state":"auto","attributes":{"friendly_name":"Den","hvac_modes":["auto","heat","off"],"preset_modes":["none","boost"],"preset_mode":"$preset",
        "current_temperature":18.9,"temperature":19,"boost_minutes":90,"zone_id":3$more}}"""

    @Test fun `heating boosts by the hour, and by what the house usually does`() {
        val c = chip(zone("none"))
        assertEquals(listOf("Boost 30 min", "Boost 1 hour", "Boost 1 h 30 min", "Boost 2 hours"), c.menu.filter { it.part == 2 }.map { it.label })
        assertEquals(HouseCall("hearth", "boost", with = mapOf("minutes" to 60)), c.menu.first { it.label == "Boost 1 hour" }.call)
        assertTrue("a boost is for this room", c.menu.none { it.call!!.house })
        assertEquals("Temperature", House.options(c)[0].label); assertEquals("19\u00b0", House.options(c)[0].big); assertNotNull(House.options(c)[0].dial)
        assertEquals(listOf(listOf("Temperature", "Follow its schedule", "Keep one temperature", "Off"), listOf("Boost 30 min", "Boost 1 hour", "Boost 1 h 30 min", "Boost 2 hours")),
            House.lines(House.options(c), 4).map { l -> l.map { it.label } })
        assertEquals("a part never shares a line with the next", listOf(3, 1, 3, 1), House.lines(House.options(c), 3).map { it.size })
    }

    @Test fun `while it is boosted, stopping comes first and it says until when`() {
        val at = java.time.OffsetDateTime.now().withHour(18).withMinute(5).withSecond(0).withNano(0)
        val c = chip(zone("boost", ""","boost_until":"$at""""))
        assertEquals("Boost until 18:05", c.value)
        assertEquals("Stop boost" to HouseCall("hearth", "cancel_boost"), c.menu.first { it.part == 2 }.let { it.label to it.call })
        assertEquals("18.9\u00b0 now \u00b7 Boost", chip(zone("boost", ""","boost_until":null""")).value)
        assertEquals("kept at one temperature when it has a schedule", "18.9\u00b0 now \u00b7 Held", chip(zone("none").replace("\"state\":\"auto\"", "\"state\":\"heat\"")).value)
    }

    @Test fun `hot water is for the whole house`() {
        fun tank(more: String) = chip("""{"entity_id":"water_heater.tank","state":"heating","attributes":{"friendly_name":"Hearth hot water","current_temperature":57.8,"set_by_hearth":true,"status":"On until 21:00",$more}}""")
        val on = tank(""""heating":true""")
        assertEquals(listOf("Hot water", "57.8\u00b0 now \u00b7 Heating", "On until 21:00"), listOf(on.label, on.value, on.note)); assertTrue(on.lit); assertNull(on.dial)
        assertEquals(listOf("Boost 30 min", "Boost 1 hour", "Boost 2 hours", "Turn it off"), on.menu.map { it.label }); assertTrue(on.menu.all { it.call!!.house && it.call!!.domain == "hearth" })
        assertEquals(listOf("Boost 30 min", "Boost 1 hour", "Boost 2 hours"), tank(""""heating":false""").menu.map { it.label })
        assertEquals("resume_hot_water", tank(""""heating":false,"off_by_hand_since":"2026-12-23T08:00:00+00:00"""").menu.last().call!!.service)
        val other = chip("""{"entity_id":"water_heater.b","state":"eco","attributes":{"operation_list":["eco","off"]}}""")
        assertEquals(listOf("Eco" to true, "Off" to false), other.menu.map { it.label to it.lit }); assertFalse(other.menu.any { it.call!!.house })
        assertNull(chip("""{"entity_id":"water_heater.b","state":"unavailable","attributes":{"operation_list":["eco"]}}""").menu.firstOrNull())
    }

    @Test fun `a plug that says it's a light only goes on and off`() {
        val tree = """{"entity_id":"light.tree","state":"on","attributes":{"friendly_name":"Tree","brightness":255,"supported_color_modes":["brightness"]}}"""
        val said = chip(tree); val known = chip(tree, plain = true)
        assertNotNull(said.dial); assertNull(known.dial); assertEquals("On", known.value); assertEquals("turn_off", known.call!!.service)
        assertEquals(known, said.plain())
        // It was asked for less than full and is at full: it can't have heard.
        assertTrue(House.deaf(70, said)); assertFalse("asked for nearly that", House.deaf(100, said)); assertFalse("turned off", House.deaf(0, said))
        assertFalse(House.deaf(70, House.turned(said, -3))); assertFalse(House.deaf(70, House.pressed(said))); assertFalse(House.deaf(70, known))
    }

    @Test fun `heating in no room goes in the one it's named after`() {
        val areas = listOf("hall" to "Hall", "cup" to "Hall Cupboard", "den" to "Den")
        val items = listOf("""["climate.a","Den",null]""", """["climate.b","Hall cupboard heating",null]""", """["climate.c","Hallway",null]""", """["light.d","Den lamp","hall",true]""", """["sensor.e","Hall humidity",""]""").map(::JSONArray)
        assertEquals(listOf("den", "cup", null, "hall", "hall"), House.placed(items, areas).map { if (it.isNull(2)) null else it.getString(2) })
        assertTrue("the rest is left alone", House.placed(items, areas)[3].getBoolean(3)); assertTrue("and so is what it was given", items[0].isNull(2))
        assertTrue("whether each light dims is asked for", House.choicesTemplates()[0].let { "states.water_heater" in it && it.split("supported_color_modes").size == 2 })
    }

    @Test fun `the highlight goes up and down lines of any length`() {
        val n = PanelNav().apply { size(listOf(4, 2), 3) }
        fun go(vararg d: Dir) = d.forEach { n.move(it) }
        go(Dir.RIGHT, Dir.RIGHT, Dir.RIGHT); assertFalse("not round the corner", n.move(Dir.RIGHT)); assertEquals(3, n.control)
        go(Dir.DOWN); assertEquals("a shorter line takes its last", 5, n.control); assertFalse(n.move(Dir.RIGHT))
        go(Dir.DOWN); assertEquals(1, n.camera); go(Dir.RIGHT); assertEquals(2, n.camera); go(Dir.UP); assertEquals(5, n.control); go(Dir.LEFT, Dir.UP); assertEquals(0, n.control)
        assertFalse("up and out", n.move(Dir.UP))
        go(Dir.DOWN, Dir.DOWN); n.size(listOf(1), 1); assertEquals("still on the cameras", 0, n.camera)
        n.size(emptyList<Int>(), 0); for (d in Dir.entries) assertFalse(n.move(d))
    }

    private val cameras = listOf("""["camera.front_main","Front Camera Main stream","out",2,"n1"]""", """["camera.front_sub","Front Camera Sub stream","out",2,"n1"]""", """["camera.front","Front","out",2,"r1"]""",
        """["camera.bell_fluent","Doorbell Snapshots fluent","out",0,"d1"]""", """["camera.alley","Alley","out",0,"a1"]""").map(::JSONArray)
    private val bell = Caller("binary_sensor.bell_visitor", "Doorbell", true, "camera.bell_fluent", "camera.front", true)

    @Test fun `one camera is one choice, and the doorbell comes first`() {
        val all = Callers.looks(cameras, listOf(bell), emptyList())
        assertEquals(listOf("Doorbell", "Alley", "Front"), all.filter { !it.spare }.map { it.name })
        assertEquals(listOf("camera.bell_fluent"), all.filter { it.bell }.map { it.entity })
        assertEquals("camera.front", all.first { it.name == "Front" }.entity)
        assertEquals("the others say which they are", listOf("Front Camera Main stream", "Front Camera Sub stream"), all.filter { it.spare }.map { it.name })
        // Whichever you have already stays the one on the list.
        val kept = Callers.looks(cameras, listOf(bell), listOf("camera.front_sub"))
        assertEquals("camera.front_sub", kept.first { it.name == "Front" }.entity); assertTrue(kept.first { it.entity == "camera.front" }.spare)
        assertEquals("nothing chosen is put away", 2, Callers.looks(cameras, listOf(bell), listOf("camera.front_sub", "camera.front")).count { !it.spare && it.entity.startsWith("camera.front") })
        assertEquals("Camera", Callers.plain("Camera"))
    }

    @Test fun `someone walking through a camera's view is one person, wherever they're seen`() {
        var now = 1_000_000_000L
        val door = Doorkeeper { now }
        fun who(id: String, camera: String) = Caller("binary_sensor.$id", id, false, camera, camera, true)
        fun seen(c: Caller) = door.news(c, JSONObject().put("state", "on").put("at", now / 1000.0), "off")
        assertTrue(seen(who("front", "camera.front"))); now += 4_000
        assertFalse("the step is on the same camera", seen(who("step", "camera.front")))
        assertTrue("round the back is news", seen(who("back", "camera.back")))
        assertTrue(seen(who("lawn", ""))); assertTrue("with no camera, each is its own", seen(who("drive", "")))
        assertTrue("the bell always rings", door.news(bell.copy(camera = "camera.front"), JSONObject().put("state", "on").put("at", now / 1000.0), "off"))
    }

    @Test fun `only a match says what it is above its name`() {
        assertEquals("", Card("a", CardKind.TITLE, "A Film", "Silo").tag); assertEquals("", Card("a", CardKind.CHANNEL, "Bravo", LiveCards.SOURCE).tag); assertEquals("", Card("a", CardKind.APP, "An app", "App").tag)
        assertEquals("Cup", Card("a", CardKind.CHANNEL, "Reds v Blues", "Cup").tag)
    }
}
