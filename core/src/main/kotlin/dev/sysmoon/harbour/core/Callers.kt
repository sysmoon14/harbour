package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.abs

/** A camera to look through. [live] ones have video; the others, mostly battery ones, give a picture when asked. */
data class Camera(val entity: String, val name: String, val live: Boolean, val there: Boolean)

/** Something worth a picture in the corner of the screen: a doorbell pressed, or a person seen. */
data class Caller(
    val sensor: String,
    val name: String,
    /** A press of the bell, rather than someone walking past. */
    val ring: Boolean,
    /** Where the picture comes from, or empty. */
    val camera: String,
    /** What opens full screen. */
    val full: String,
    val on: Boolean,
) {
    val title get() = if (ring) "Someone's at the door" else "Someone's outside"

    fun json(): JSONObject = JSONObject().put("sensor", sensor).put("name", name).put("ring", ring).put("camera", camera).put("full", full).put("on", on)

    companion object {
        fun of(o: JSONObject): Caller? {
            fun camera(key: String) = o.optString(key).takeIf { it.startsWith("camera.") && House.ENTITY.matches(it) }.orEmpty()
            val sensor = o.optString("sensor").takeIf(House.ENTITY::matches) ?: return null
            return Caller(sensor, o.optString("name").take(60), o.optBoolean("ring"), camera("camera"), camera("full").ifEmpty { camera("camera") }, o.optBoolean("on"))
        }

        fun list(json: String): List<Caller> = if (json.isEmpty()) emptyList() else JSONArray(json).let { a -> (0 until a.length()).mapNotNull { of(a.getJSONObject(it)) } }
        fun json(all: List<Caller>): String = JSONArray(all.map { it.json() }).toString()
    }
}

/** Finds the cameras and doorbells in a house, and says when one of them matters. */
object Callers {
    /** Two lists of entity, name, room, kind and device: the cameras, then whatever might notice a person. */
    val templates = listOf(
        "{% for s in states.camera | rejectattr('entity_id', 'is_hidden_entity') | list %}{{ [s.entity_id, s.name, area_id(s.entity_id), s.attributes.supported_features | default(0) | int(0), device_id(s.entity_id)] | tojson }}\n{% endfor %}",
        "{% for s in (states.binary_sensor | rejectattr('entity_id', 'is_hidden_entity') | selectattr('entity_id', 'search', 'person|visitor|doorbell|ding') | list) + (states.event | selectattr('attributes.device_class', 'defined') | selectattr('attributes.device_class', 'eq', 'doorbell') | list) %}{{ [s.entity_id, s.name, area_id(s.entity_id), s.attributes.device_class | default(''), device_id(s.entity_id)] | tojson }}\n{% endfor %}",
    )

    fun live(features: Int) = features and 2 != 0

    /** A bell, a person, or neither. */
    private fun rings(row: JSONArray): Boolean? {
        val id = row.getString(0)
        return when {
            id.startsWith("event.") -> if (row.optString(3) == "doorbell") true else null
            Regex("(^|[._])(visitor|ding|doorbell)$|doorbell_(ring|ringing|press|pressed|button|chime)$").containsMatchIn(id) -> true
            Regex("(^|[._])person(_occupancy|_detected|_detection)?$").containsMatchIn(id) -> false
            else -> null
        }
    }

    /** What the phone page offers: bells on, people off, each with the likeliest camera. */
    fun suggest(sensors: List<JSONArray>, cameras: List<JSONArray>): List<Caller> = sensors.mapNotNull { s ->
        val ring = rings(s) ?: return@mapNotNull null
        val id = s.getString(0)
        val device = s.optString(4)
        val same = cameras.filter { device.isNotEmpty() && it.optString(4) == device }
        // The smaller of two pictures is the one that comes quickly.
        val near = same.firstOrNull { Regex("fluent|sub").containsMatchIn(it.getString(0)) } ?: same.firstOrNull()
            // A zone in view of a camera is usually named after it.
            ?: cameras.filter { id.substringAfter('.').startsWith(it.getString(0).substringAfter('.') + "_") }.maxByOrNull { it.getString(0).length }
        val full = near?.takeIf { live(it.optInt(3)) }
            ?: if (!ring) near else cameras.filter { live(it.optInt(3)) && it.optString(2) == s.optString(2) && Regex("front|door|porch").containsMatchIn(it.getString(0)) }.minByOrNull { it.getString(0).length } ?: near
        val name = s.getString(1).replace(Regex("(?i)\\s+(person|visitor)(\\s+(occupancy|detected|detection))?$"), "")
        Caller(id, name, ring, near?.getString(0).orEmpty(), full?.getString(0).orEmpty(), on = ring)
    }.sortedBy { !it.ring }

    /** A camera to choose. [spare] ones are other pictures from a camera already on the list. */
    data class Look(val entity: String, val name: String, val live: Boolean, val bell: Boolean, val spare: Boolean)

    /**
     * The cameras as you'd think of them. Home Assistant often has two or three for one camera, a big picture and a
     * small one, or its own and a recorder's: the one you've [chosen], or the plainest, stands for them all. Doorbells come first.
     */
    fun looks(cameras: List<JSONArray>, callers: List<Caller>, chosen: Collection<String>): List<Look> {
        val bells = callers.filter { it.ring }.map { it.camera }.toSet()
        val doors = cameras.filter { it.getString(0) in bells }.map { it.optString(4) }.filter { it.isNotEmpty() }.toSet()
        fun bell(c: JSONArray) = c.getString(0) in bells || c.optString(4) in doors
        return cameras.groupBy { plain(it.getString(1)).lowercase() }.values.flatMap { same ->
            val first = same.minWith(compareBy({ it.getString(0) !in chosen }, { !live(it.optInt(3)) }, { it.getString(0).length }, { it.getString(0) }))
            (listOf(first) + same.filter { it !== first }.sortedBy { it.getString(0) }).map { Look(it.getString(0), if (it === first) plain(it.getString(1)) else it.getString(1), live(it.optInt(3)), bell(it), it !== first && it.getString(0) !in chosen) }
        }.sortedWith(compareBy({ it.spare }, { !it.bell }, { it.name.lowercase() }))
    }

    /** A camera's name without the words that say which of its pictures this is. */
    fun plain(name: String): String = name.replace(Regex("(?i)\\s+(camera\\s+)?((main|sub) stream|snapshots( (fluent|clear))?|fluent|clear)$"), "").replace(Regex("(?i)(?<=\\S)\\s+camera$"), "")
}

/**
 * Decides whether a change is news. A bell is news within a few seconds of
 * being pressed; a person is news once, not each time they step out of view.
 */
class Doorkeeper(private val now: () -> Long) {
    private val last = HashMap<String, Long>()

    /** [before] is the state it had, or null when this is the first we've heard of it. */
    fun news(c: Caller, state: JSONObject, before: String?): Boolean {
        if (!c.on) return false
        val s = state.optString("state")
        if (s == before) return false
        val at = if (c.sensor.startsWith("event.")) runCatching { OffsetDateTime.parse(s).toInstant() }.recoverCatching { Instant.parse(s) }.getOrNull()?.toEpochMilli() ?: return false
        else { if (s != "on") return false; (state.optDouble("at", 0.0) * 1000).toLong() }
        // A change we saw happen is news whatever the clocks say. Catching up after a gap, only a bell that has
        // just gone is: someone who was already there isn't.
        val saw = before != null && before !in GONE
        if (!saw && (!c.ring || abs(now() - at) > FRESH_MS)) return false
        val quiet = if (c.ring) 8_000 else 120_000
        // One person walks through several areas of the same camera's view. That is still one person.
        val who = if (c.ring || c.camera.isEmpty()) c.sensor else c.camera
        val was = last[who]
        if (!c.ring || was == null || now() - was >= quiet) last[who] = now()
        return was == null || now() - was >= quiet
    }

    private companion object {
        const val FRESH_MS = 25_000
        val GONE = setOf("unavailable", "unknown")
    }
}
