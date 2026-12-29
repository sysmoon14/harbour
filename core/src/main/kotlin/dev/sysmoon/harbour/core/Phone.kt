package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Being controlled from Silo's phone app, by way of Silo's server: "Remote devices" in its playback API. This TV says what it's
 * playing, waits to be told anything, and answers each thing it's told exactly once.
 */
class Roster(o: JSONObject) {
    val self = o.optString("self_id")
    val revision = o.optLong("revision")
    /** By the server's clock. */
    val at = o.optLong("server_ms")
    val commands = o.all("commands").map(::Command)
    private val devices = o.all("devices")

    /** Where whatever this follows has got to, by the server's clock at [now], and whether it's paused. Null when this plays alone, or goes first. */
    fun leader(now: Long): Pair<Double, Boolean>? {
        val group = devices.firstOrNull { it.optString("id") == self }?.takeIf { !it.optBoolean("leader") }?.text("group_id").orEmpty()
        val lead = devices.firstOrNull { group.isNotEmpty() && it.optBoolean("leader") && it.text("group_id") == group } ?: return null
        val paused = lead.optBoolean("paused")
        return lead.optDouble("position", 0.0) + (if (paused) 0.0 else (now - at).coerceAtLeast(0) / 1000.0) to paused
    }
}

/** One thing this TV is asked to do. */
class Command(o: JSONObject) {
    val id: String = o.optString("id")
    /** "offer", "start", "restore", "play", "pause", "seek", "stop" or "yield". */
    val action: String = o.optString("action")
    /** What the person did that led to it. Someone who adds a screen wants it to join in. */
    private val asked = o.text("operation_action")
    val session: String = o.text("session_id")
    val position = if (o.isNull("position")) null else o.optDouble("position").takeIf { it >= 0 }
    val due = o.optLong("execute_at_ms", 0L)
    private val expires = o.optLong("expires_at_ms", 0L)
    val joins get() = asked == "add" || asked == "next"

    fun over(now: Long) = expires in 1..now

    /** What to play, if that's what it asks. Null if it makes no sense. */
    val cue: Cue? = cue(o)

    private fun cue(o: JSONObject): Cue? {
        val file = o.text("file_id")
        val content = o.text("content_id")
        val attempt = o.text("playback_attempt_id")
        if (action != "start" && action != "restore" || file.isEmpty() || content.isEmpty() || !UUID.matches(attempt) || position == null) return null
        /** Which track, or -2 for one that isn't this file's. */
        fun track(key: String, kind: String): Int? = o.text(key).let { t -> if (t.isEmpty()) null else t.substringAfterLast(':').toIntOrNull()?.takeIf { it >= 0 && t == "file:$file:$kind:$it" } ?: -2 }
        val sound = track("audio_track_id", "audio")
        val words = if (o.optBoolean("subtitles_off")) -1 else track("subtitle_track_id", "subtitle")
        return if (sound == -2 || words == -2) null else Cue(id, attempt, content, file, position, o.optBoolean("paused"), sound, words, joins)
    }

    private companion object { val UUID = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}") }
}

/** Something to play that was sent from a phone. [words] is which subtitles, -1 for none, or null where it wasn't said. */
data class Cue(val id: String, val attempt: String, val content: String, val file: String, val at: Double, val paused: Boolean, val sound: Int? = null, val words: Int? = null, val joins: Boolean = false) {
    /** Where to start. The others go on while this one gets ready. */
    val from get() = if (joins && !paused) at + READY else at

    fun toJson(): JSONObject = JSONObject().put("id", id).put("attempt", attempt).put("content", content).put("file", file).put("at", at).put("paused", paused).put("sound", sound).put("words", words).put("joins", joins)

    companion object {
        private const val READY = 2.5
        fun of(o: JSONObject) = Cue(o.getString("id"), o.getString("attempt"), o.getString("content"), o.getString("file"), o.getDouble("at"), o.getBoolean("paused"),
            if (o.has("sound")) o.getInt("sound") else null, if (o.has("words")) o.getInt("words") else null, o.optBoolean("joins"))
    }
}

/** What's on, and where it had got to at [at], by this TV's own clock. [sound] and [words] are Silo's ids for them, and no [words] is none. */
data class Playing(val session: String, val content: String, val position: Double, val paused: Boolean, val at: Long, val sound: String = "", val words: String = "") {
    fun position(now: Long) = if (paused) position else position + (now - at).coerceAtLeast(0) / 1000.0
}

/** Says things to Silo's server about this TV, in its words. Any thread. */
class Handset(private val name: String) {
    private var quickest = Long.MAX_VALUE
    private var ahead: Long? = null
    var revision = 0L
        private set
    /** Only what the first Silo to do this understood. A server turns down anything it hasn't heard of. */
    private var plain = false

    /** The server wouldn't have it, going by its [code]. True if it's worth saying again, more simply. */
    @Synchronized fun simpler(code: Int): Boolean = ((code == 400 || code == 422) && !plain).also { if (it) plain = true }

    /** The server's clock, when this TV's says [now]. */
    @Synchronized fun server(now: Long): Long? = ahead?.let { now + it }

    /** Where this TV is with what it's playing, if anything, waiting up to [wait] for something to change. */
    @Synchronized fun sync(playing: Playing?, now: Long, wait: Int): JSONObject = JSONObject().put("name", name.trim().take(120)).put("platform", "android_tv")
        .put("revision", revision).put("wait_ms", wait).also { if (!plain) it.put("features", JSONArray().put("direct_start")) }.also { if (playing != null) place(it, playing, now).put("content_id", playing.content).put("paused", playing.paused)
            .also { o -> if (playing.sound.isNotEmpty()) o.put("audio_track_id", playing.sound); if (playing.words.isNotEmpty()) o.put("subtitle_track_id", playing.words) else o.put("subtitles_off", true) } }

    /** "ready", "declined", "failed", "ended", "started" or "applied". */
    @Synchronized fun answer(to: String, result: String, playing: Playing? = null, now: Long = 0L): JSONObject = JSONObject().put("command_id", to).put("result", result).also { if (playing != null) place(it, playing, now) }

    private fun place(o: JSONObject, p: Playing, now: Long) = o.put("session_id", p.session).put("position", p.position(now).coerceAtLeast(0.0)).also { if (!plain) server(now)?.let { t -> o.put("sampled_at_ms", t) } }

    /** Null for one that's older than what's known already. An answer that didn't [wait] says what the server's time is, and the quicker it came the better. */
    @Synchronized fun heard(o: JSONObject, sent: Long, got: Long, wait: Int): Roster? {
        val r = Roster(o)
        if (r.self.isEmpty()) return null
        if (ahead == null || wait == 0 && got - sent <= quickest) { ahead = r.at - got + if (wait == 0) (got - sent) / 2 else 0; if (wait == 0) quickest = got - sent }
        if (r.revision < revision) return null
        revision = r.revision
        return r
    }

    /** As good as new: who's watching has changed, and so has everything the server says. */
    @Synchronized fun forget() { revision = 0; ahead = null; quickest = Long.MAX_VALUE }

    companion object {
        /** Whether something that joined in has come in far enough from [leader] to be moved. */
        fun adrift(here: Double, leader: Double) = abs(here - leader) > 1.2
    }
}

private fun JSONObject.text(key: String) = optString(key).takeIf { it != "null" }.orEmpty()
private fun JSONObject.all(key: String): List<JSONObject> = optJSONArray(key).let { a -> List(a?.length() ?: 0) { a!!.optJSONObject(it) }.filterNotNull() }
