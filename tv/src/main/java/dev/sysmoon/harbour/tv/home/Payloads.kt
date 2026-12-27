package dev.sysmoon.harbour.tv.home

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.Reminder
import dev.sysmoon.harbour.tv.play.NowPlaying
import dev.sysmoon.harbour.tv.play.StreamChoice
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Who this TV is to Home Assistant. The [id] never changes, or everything there about it would be made again beside the old. */
data class Known(val id: String, val name: String)

/** What's reaching the TV. Null, or left out, for anything that can't be said. */
data class Quality(val resolution: String?, val frames: Int?, val kbps: Int?, val picture: String?, val sound: String?, val dropped: Int?, val ahead: Int?)

/** This version of the app, and a newer one if there is. */
data class Version(val here: String, val newer: String? = null, val page: String? = null, val notes: String? = null, val busy: Boolean = false)

/** The last time the app stopped by itself. */
data class Crash(val at: Long, val error: String, val version: String, val where: String)

/**
 * What is said to Home Assistant, word for word as Ferry said it, so that whatever was made there for this TV goes on working: the
 * topics are ferry/<id>/…, and what's asked for comes on ferry/<id>/cmd/….
 */
internal class Payloads(private val me: Known, private val prefix: String, private val base: String, version: String, page: String?) {
    /** A topic, and what's kept there. */
    class Said(val topic: String, val text: String)

    private val device = buildJsonObject {
        putJsonArray("identifiers") { add(JsonPrimitive("ferry_${me.id}")) }
        put("name", me.name)
        put("manufacturer", "Harbour")
        put("model", "Android TV")
        put("sw_version", version)
        if (page != null) put("configuration_url", page)
    }

    private fun entity(domain: String, key: String, label: String, vararg more: Pair<String, Any?>, place: String = key) = Said("$prefix/$domain/ferry_${me.id}/$place/config", json(mapOf(
        "name" to label, "unique_id" to "ferry_${me.id}_$key",
        // Only for when Home Assistant first makes it. One that's there keeps the name it has.
        "default_entity_id" to "$domain.${slug(me.name)}_${slug(label)}",
        "availability_topic" to "$base/availability", "device" to device) + more.filter { it.second != null }))

    /** Everything that's always there. */
    fun entities(): List<Said> = listOf(
        entity("sensor", "state", "State", "state_topic" to "$base/state", "value_template" to "{{ value_json.state }}", "icon" to TV, "json_attributes_topic" to "$base/state"),
        entity("sensor", "channel_name", "Channel", "state_topic" to "$base/state", "value_template" to "{{ value_json.channel or 'None' }}", "icon" to TV),
        entity("sensor", "programme", "Programme", "state_topic" to "$base/state", "value_template" to "{{ value_json.programme or 'None' }}", "icon" to TV),
        entity("sensor", "next_programme", "Next programme", "state_topic" to "$base/state", "value_template" to "{{ value_json.next or 'None' }}", "icon" to TV),
        // 'None' is how to say there's no number. The word unknown is turned down for one.
        entity("sensor", "progress", "Programme progress", "state_topic" to "$base/state", "value_template" to number("progress"), "unit_of_measurement" to "%", "icon" to "mdi:progress-clock"),
        measure("resolution", "Resolution", "resolution", null, "$base/stats"), measure("bitrate", "Bitrate", "bitrate_kbps", "kbit/s"),
        measure("dropped_frames", "Dropped frames", "dropped_frames", "frames"), measure("buffer", "Buffer", "buffer_seconds", "s"),
        button("channel_up", "Channel up", "up"), button("channel_down", "Channel down", "down"), button("stop", "Stop", "stop"),
        button("pause", "Pause / play", "pause"), button("previous_channel", "Previous channel", "previous_channel"), button("live", "Back to live", "live"),
        entity("image", "channel_logo", "Channel logo", "url_topic" to "$base/logo"),
        entity("number", "sleep_timer", "Sleep timer", "command_topic" to "$base/cmd/sleep", "state_topic" to "$base/state", "value_template" to "{{ value_json.sleep_minutes or 0 }}",
            "min" to 0, "max" to 180, "step" to 15, "unit_of_measurement" to "min", "mode" to "slider", "icon" to "mdi:sleep"),
        entity("sensor", "next_reminder", "Next reminder", "state_topic" to "$base/reminders", "value_template" to "{{ value_json.next or 'None' }}", "json_attributes_topic" to "$base/reminders", "icon" to "mdi:bell-ring-outline"),
        moment("next_match", "Next match", "kickoff", "mdi:soccer"),
        entity("update", "ferry_update", "Harbour", "state_topic" to "$base/update", "command_topic" to "$base/cmd/update", "payload_install" to "install", "entity_category" to "config", "icon" to "mdi:update", place = "ferry"),
        moment("last_crash", "Last crash", "at", "mdi:alert-octagon-outline", "diagnostic", "$base/crash"),
        entity("event", "events", "Events", "state_topic" to "$base/event", "event_types" to JsonArray(EVENTS.map(::JsonPrimitive)), "icon" to "mdi:bell"),
    )

    private fun number(field: String) = "{{ value_json.$field if value_json.$field is not none else 'None' }}"
    private fun measure(key: String, label: String, field: String, unit: String?, more: String? = null) = entity("sensor", key, label, "state_topic" to "$base/stats", "value_template" to number(field),
        "json_attributes_topic" to more, "unit_of_measurement" to unit, "entity_category" to "diagnostic", "icon" to "mdi:chart-line")
    private fun moment(key: String, label: String, field: String, icon: String, category: String? = null, topic: String = "$base/$key") = entity("sensor", key, label, "state_topic" to topic,
        "value_template" to "{{ value_json.$field if value_json.$field else None }}", "device_class" to "timestamp", "json_attributes_topic" to topic,
        "json_attributes_template" to "{{ value_json.attributes | tojson }}", "entity_category" to category, "icon" to icon)
    private fun button(key: String, label: String, press: String) = entity("button", key, label, "command_topic" to "$base/cmd/key", "payload_press" to press)

    /** Your channels, to choose from. */
    fun channels(names: List<String>) = entity("select", "channel", "Favourite channel", "command_topic" to "$base/cmd/channel", "state_topic" to "$base/state",
        "value_template" to "{{ value_json.favourite or 'None' }}", "options" to JsonArray(names.ifEmpty { listOf(NO_CHANNELS) }.map(::JsonPrimitive)), "icon" to "mdi:remote-tv")

    /** The streams of the channel that's on, to choose from. */
    fun streams(labels: List<String>) = entity("select", "stream", "Stream", "command_topic" to "$base/cmd/stream", "state_topic" to "$base/state", "value_template" to "{{ value_json.stream_option or 'None' }}",
        "options" to JsonArray((if (labels.isEmpty()) listOf(NOTHING_ON) else listOf(StreamChoice.AUTOMATIC) + labels).map(::JsonPrimitive)), "icon" to "mdi:swap-horizontal")

    companion object {
        const val NO_CHANNELS = "(add your channels in Harbour)"
        const val NOTHING_ON = "(nothing playing)"
        private const val TV = "mdi:television-classic"
        private val EVENTS = listOf("reminder", "sleep", "failover", "backstop")

        fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "harbour" }
        private fun moment(t: Long) = Instant.ofEpochMilli(t).toString()
        private fun json(map: Map<String, Any?>) = JsonObject(map.mapValues { (_, v) -> when (v) { null -> JsonNull; is JsonElement -> v; is Number -> JsonPrimitive(v); is Boolean -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) } }).toString()

        fun state(s: NowPlaying, streams: List<ChannelEntity>, sleep: Int) = buildJsonObject {
            put("state", s.state.name.lowercase())
            put("channel", s.channel?.name)
            put("favourite", s.channel?.takeIf { it.favourite }?.name)
            put("channel_id", s.channel?.id)
            put("tvg_id", s.channel?.tvgId)
            put("logo", s.channel?.logo)
            put("group", s.channel?.groupTitle)
            put("programme", s.now?.title)
            put("description", s.now?.description)
            put("programme_start", s.now?.start?.let(::moment))
            put("programme_end", s.now?.stop?.let(::moment))
            put("next", s.next?.title)
            put("next_start", s.next?.start?.let(::moment))
            put("progress", s.progress?.let { (it * 100).toInt() })
            put("error", s.error)
            put("catchup", s.catchup)
            put("sleep_minutes", sleep)
            put("stream", s.stream?.name?.takeIf { s.streamCount > 1 })
            put("stream_option", s.stream?.let { on -> StreamChoice.labels(streams).getOrNull(streams.indexOfFirst { it.id == on.id }) })
            put("streams", s.streamCount)
            put("hdr", s.hdr)
            putJsonObject("deep_link") { s.channel?.let { c -> put("url", c.tvgId?.let { "harbour://tvg/$it" } ?: "harbour://channel/${c.id}") } }
        }.toString()

        fun stats(q: Quality?) = buildJsonObject {
            put("resolution", q?.resolution); put("frame_rate", q?.frames); put("bitrate_kbps", q?.kbps); put("video_codec", q?.picture); put("audio_codec", q?.sound)
            put("dropped_frames", q?.dropped); put("buffer_seconds", q?.ahead)
        }.toString()

        fun reminders(all: List<Reminder>, zone: ZoneId = ZoneId.systemDefault()) = buildJsonObject {
            val list = all.sortedBy { it.start }
            val next = list.firstOrNull()
            val time = DateTimeFormatter.ofPattern("EEE HH:mm").withZone(zone)
            put("next", next?.let { "${it.title} (${time.format(Instant.ofEpochMilli(it.start))}, ${it.channelName})" })
            put("next_start", next?.start?.let(::moment))
            put("count", list.size)
            putJsonArray("reminders") { list.forEach { r -> add(buildJsonObject { put("title", r.title); put("channel", r.channelName); put("channel_id", r.channelId); put("start", moment(r.start)) }) } }
        }.toString()

        fun match(f: Fixture?, teams: Int) = buildJsonObject {
            put("kickoff", f?.kickoff?.let(::moment))
            putJsonObject("attributes") {
                if (f == null) { put("my_teams", teams); return@putJsonObject }
                put("title", f.title); put("competition", f.competition.label); put("home", f.home.name); put("away", f.away.name); put("home_logo", f.home.logo); put("away_logo", f.away.logo)
                put("state", f.state.name.lowercase()); put("score", if (f.homeScore != null) "${f.homeScore}\u2013${f.awayScore}" else null)
                put("deep_link", "harbour://football/${f.id}"); put("event_id", f.id)
            }
        }.toString()

        fun update(v: Version) = buildJsonObject {
            put("installed_version", v.here); put("latest_version", v.newer ?: v.here); put("title", "Harbour")
            if (v.newer != null) { put("release_url", v.page); put("release_summary", v.notes?.take(250)) }
            put("in_progress", v.busy)
        }.toString()

        fun crash(c: Crash?) = buildJsonObject {
            put("at", c?.at?.let(::moment))
            putJsonObject("attributes") { if (c != null) { put("error", c.error); put("version", c.version); put("where", c.where) } }
        }.toString()

        /** Something that happens once. */
        fun event(type: String, vararg more: Pair<String, String>) = buildJsonObject { put("event_type", type); more.forEach { (k, v) -> put(k, v) } }.toString()
        fun due(r: Reminder) = event("reminder", "title" to r.title, "channel" to r.channelName, "channel_id" to r.channelId, "start" to moment(r.start))

        /** Which TV something kept by the broker is about, going by what's said of its state. Null when it isn't one. */
        fun known(text: String): Known? = runCatching {
            val o = Json.parseToJsonElement(text).jsonObject
            val id = o["unique_id"]!!.jsonPrimitive.contentOrNull!!.takeIf { it.startsWith("ferry_") && it.endsWith("_state") }!!.removePrefix("ferry_").removeSuffix("_state")
            Known(id, o["device"]!!.jsonObject["name"]!!.jsonPrimitive.contentOrNull!!).takeIf { it.id.isNotEmpty() }
        }.getOrNull()
    }
}
