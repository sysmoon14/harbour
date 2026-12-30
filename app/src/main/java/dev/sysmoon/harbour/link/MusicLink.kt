package dev.sysmoon.harbour.link

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Keys
import dev.sysmoon.harbour.core.Music
import dev.sysmoon.harbour.core.NowOn
import dev.sysmoon.harbour.core.Request
import dev.sysmoon.harbour.core.Rooms
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Sendspin
import dev.sysmoon.harbour.core.Song
import dev.sysmoon.harbour.core.Speaker
import dev.sysmoon.harbour.core.Tune
import dev.sysmoon.harbour.core.Wire
import dev.sysmoon.harbour.music.Deck
import dev.sysmoon.harbour.music.Stereo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Music Assistant: everybody's music, every speaker in the house, and this TV as one of them.
 *
 * It goes by what Music Assistant says, but never waits for it. What was just pressed is shown as done, and put right if it
 * turns out otherwise. Everything here is on the main thread, but for the line itself.
 */
class MusicLink(private val context: Context) {
    // Whose music.

    /** Somebody's way in. Each has their own, as each has their own Spotify. */
    private data class Voice(val token: String, val user: String, val name: String)
    private var voices = emptyMap<String, Voice>()
    var url = ""
        private set

    /** Whoever is watching, or "" on a TV without Silo, where it's everybody's. */
    val person: String get() = Hub.silo.profile?.id.orEmpty()
    val set: Boolean get() = url.isNotEmpty() && voices.isNotEmpty()
    /** They have music of their own here. */
    val here: Boolean get() = url.isNotEmpty() && voices.containsKey(person)
    fun known(id: String) = voices[id]?.name

    private fun settled() {
        url = Hub.prefs.getString("music.url", "").orEmpty()
        voices = runCatching { JSONObject(Hub.prefs.getString("music.voices", "{}")!!).let { o -> o.keys().asSequence().associateWith { id -> o.getJSONObject(id).let { Voice(it.getString("token"), it.getString("user"), it.getString("name")) } } } }.getOrDefault(emptyMap())
        hidden = Hub.prefs.getStringSet("music.hidden", emptySet())!!.toSet()
    }

    private fun voices(next: Map<String, Voice>) {
        Hub.prefs.edit().putString("music.voices", JSONObject().apply { next.forEach { (id, v) -> put(id, JSONObject().put("token", v.token).put("user", v.user).put("name", v.name)) } }.toString()).apply()
        voices = next
    }

    /** On a worker. Where Music Assistant seems to be, if nobody has said: most have it on the same machine as Home Assistant. Empty if it isn't. */
    fun nearby(): String {
        if (url.isNotEmpty()) return url
        val at = Hub.prefs.getString("ha.url", "").orEmpty().ifEmpty { return "" }
        val host = runCatching { java.net.URI(at).host }.getOrNull() ?: return ""
        return "http://$host:$PORT".takeIf { runCatching { "schema_version" in Net.text("$it/info", readTimeout = 3_000) }.getOrDefault(false) }.orEmpty()
    }

    /** An address as somebody might type it. */
    private fun tidy(typed: String): String {
        val t = typed.trim().substringBefore("/#").trimEnd('/')
        return if ("://" in t) t else if (':' in t) "http://$t" else "http://$t:$PORT"
    }

    /** On a worker. Signs [person] in at [url] with a name and password, or with a [token] somebody made there. Nothing is kept but what lets this TV in again. */
    fun join(url: String, person: String, name: String, password: String, token: String) {
        val at = tidy(url)
        try { if ("schema_version" !in Net.text("$at/info", readTimeout = 5_000)) throw IOException() } catch (e: Exception) { throw IOException("Music Assistant isn't answering at $at") }
        val got = if (token.isNotBlank()) token.trim() else {
            val said = try { Net.json("$at/auth/login", body = JSONObject().put("credentials", JSONObject().put("username", name.trim()).put("password", password)).put("device_name", "Harbour on ${called()}")) }
                catch (e: HttpFailure) { throw IOException(if (e.code == 401) "Music Assistant doesn't know that name and password" else e.message) }
            said.getString("token")
        }
        val me = try { Net.json("$at/auth/me", mapOf("Authorization" to "Bearer $got")) } catch (e: HttpFailure) { throw IOException(if (e.code == 401) "Music Assistant didn't take that" else e.message) }
        val v = Voice(got, me.getString("user_id"), me.optString("display_name").ifEmpty { me.optString("username") }.let { if (it == "null") me.optString("username") else it })
        Hub.main.post {
            // Another server has other people.
            val all = if (at == this.url) voices else emptyMap()
            Hub.prefs.edit().putString("music.url", at).apply()
            voices(all + (person to v))
            restart()
        }
    }

    fun leave(person: String) { voices(voices - person); Hub.drop(file(person)); shelves.remove(person); restart() }

    /** What the other rooms call this TV. */
    fun called(): String = Hub.house.room.ifEmpty { null }?.let { if (it.endsWith("TV")) it else "$it TV" } ?: Build.MODEL

    // The line.

    private val music = Music(SystemClock::uptimeMillis)
    @Volatile private var run = 0
    @Volatile private var wire: Wire? = null
    private var running = false
    private var awake = false
    /** Connected, and everything it knows is so. */
    var up = false
        private set
    private var voice = ""
    /** What Music Assistant won't have, in words, or empty. */
    var note = ""
        private set
    private var questions = 0
    /** [does] is something that would be done twice if it were asked twice. */
    private class Asking(val text: String, val does: Boolean, val then: (Any?, String?) -> Unit) { var parts = JSONArray(); var sent = false }
    private val asking = LinkedHashMap<String, Asking>()

    /** The TV is on, or this has just started. */
    fun wake() { if (!awake) { awake = true; restart() } else if (set && !running) restart() }

    /** The TV has gone off, and the music here with it. Rooms that were playing along go on. */
    fun sleep() {
        if (!awake) return
        awake = false
        if (here()?.on == true) aside(quietly = true)
        lately.clear()
        asked = null
        Hub.main.postDelayed({ if (!awake) { end(); stereo.off() } }, 1_200)
    }

    fun restart() {
        end()
        settled()
        if (!set) { stereo.off(); music.begin(JSONArray(), JSONArray()); asked = null; aside = null; said(); fill(); return }
        if (!awake) return
        begin()
        stereo.on(url, { keys }, called(), Sendspin.State(true, Hub.prefs.getInt("music.volume", 60), false, Hub.prefs.getInt("music.delay", 0)))
        fill()
    }

    /** Whoever is watching has changed. Their rows are here already. Called often, and cheap when nothing has. */
    fun turned() {
        if (person == shown) return
        fill()
        if (running && token() != voice) begin()
    }

    /** Whoever hasn't any music of their own can still turn down somebody else's. */
    private fun token() = (voices[person] ?: voices.values.firstOrNull())?.token.orEmpty()

    private fun end() {
        running = false
        up = false
        val w = synchronized(this) { run++; wire.also { wire = null } }
        if (w != null) Hub.tunes.execute { runCatching { w.close() } }
    }

    private fun begin() {
        end()
        running = true
        note = ""
        val mine = synchronized(this) { ++run }
        voice = token()
        val token = voice
        val at = url
        Thread({
            badge = keys.name
            var pause = 500L
            while (run == mine) {
                val since = System.nanoTime()
                val why = try { follow(mine, at, token); null } catch (e: Exception) { e }
                if (run != mine) return@Thread
                Hub.main.post { if (run == mine) { up = false; if (why is Refused) { running = false; note = "Sign in to Music Assistant again" }; said() } }
                if (why is Refused) return@Thread
                Log.i("Harbour", "Music Assistant: ${why?.message}")
                if (System.nanoTime() - since > 30_000_000_000) pause = 500L
                runCatching { Thread.sleep(pause) }
                pause = (pause * 2).coerceAtMost(20_000)
            }
        }, "music").apply { isDaemon = true; start() }
    }

    private class Refused : IOException("Music Assistant refused the token")

    private fun follow(mine: Int, at: String, token: String) = Wire.open(at, "/ws", 60_000).use { w ->
        synchronized(this) { if (run != mine) return@use; wire = w }
        // Nothing is asked until it has said who it is, and let us in.
        w.receive() ?: throw IOException("Closed")
        w.send(JSONObject().put("message_id", "auth").put("command", "auth").put("args", JSONObject().put("token", token)).toString())
        while (true) { val m = JSONObject(w.receive() ?: throw IOException("Closed")); if (m.optString("message_id") != "auth") continue; if (m.has("error_code") || m.optJSONObject("result")?.optBoolean("authenticated") == false) throw Refused(); break }
        w.send(JSONObject().put("message_id", "players").put("command", "players/all").put("args", JSONObject()).toString())
        w.send(JSONObject().put("message_id", "queues").put("command", "player_queues/all").put("args", JSONObject()).toString())
        val start = HashMap<String, JSONArray>()
        // Whatever happens while it's answering is said again once it has.
        val since = ArrayList<JSONObject>()
        while (run == mine) {
            val m = JSONObject(w.receive() ?: throw IOException("Closed"))
            val id = m.optString("message_id")
            if (id == "players" || id == "queues") {
                if (m.has("error_code")) throw IOException(m.optString("details"))
                val all = start.getOrPut(id, ::JSONArray)
                m.optJSONArray("result")?.let { a -> for (i in 0 until a.length()) all.put(a.get(i)) }
                if (m.optBoolean("partial")) continue
                start["$id."] = all
                val (players, queues) = (start["players."] ?: continue) to (start["queues."] ?: continue)
                val news = since.toList(); since.clear()
                Hub.main.post { if (run == mine) { music.begin(players, queues); news.forEach(::event); opened() } }
            } else if (m.has("event")) { if ("queues." !in start || "players." !in start) since += m else Hub.main.post { if (run == mine) event(m) } }
            else if (id.isNotEmpty()) Hub.main.post { if (run == mine) answer(id, m) }
        }
    }

    private fun answer(id: String, m: JSONObject) {
        val a = asking[id] ?: return
        if (m.has("error_code")) { asking.remove(id); return a.then(null, m.optString("details").ifEmpty { "Music Assistant said no" }) }
        val r = m.opt("result")
        if (m.optBoolean("partial")) { (r as? JSONArray)?.let { for (i in 0 until it.length()) a.parts.put(it.get(i)) }; return }
        asking.remove(id)
        a.then(if (a.parts.length() > 0 && r is JSONArray) a.parts.apply { for (i in 0 until r.length()) put(r.get(i)) } else r.takeIf { it != JSONObject.NULL }, null)
    }

    /** Asks for something. If the line is only just coming up it's asked as soon as it is. [then] hears what came of it, or why nothing did. */
    private fun ask(what: String, vararg args: Pair<String, Any?>, then: (Any?, String?) -> Unit = { _, wrong -> if (wrong != null) say(wrong) }) {
        val id = "h${++questions}"
        val o = JSONObject().put("message_id", id).put("command", what).put("args", JSONObject().apply { args.forEach { (k, v) -> if (v != null) put(k, v) } })
        val a = Asking(o.toString(), "/cmd/" in what || what.startsWith("player_queues/play"), then)
        asking[id] = a
        if (up) send(a)
        Hub.main.postDelayed({ asking.remove(id)?.then?.invoke(null, NOBODY) }, 15_000)
    }

    private fun send(a: Asking) { val w = wire ?: return; a.sent = true; Hub.tunes.execute { runCatching { w.send(a.text) } } }

    private fun opened() {
        up = true
        note = ""
        // The line may have gone after something was asked and before it was answered. It was most likely heard.
        asking.values.removeAll { it.sent && it.does }
        asking.values.forEach { it.parts = JSONArray(); send(it) }
        asked?.takeIf { !it.sent }?.let(::start)
        said()
        fetch()
        keepIn()
    }

    /** Somebody who seldom watches would otherwise have to sign in again: Music Assistant forgets whoever it hasn't heard from for a month. */
    private fun keepIn() {
        val now = System.currentTimeMillis()
        if (now - Hub.prefs.getLong("music.kept", 0) < 3 * 86_400_000L) return
        Hub.prefs.edit().putLong("music.kept", now).apply()
        val at = url
        for (v in voices.values) if (v.token != voice) Hub.tunes.execute { runCatching { Net.check("$at/auth/me", mapOf("Authorization" to "Bearer ${v.token}")) } }
    }

    private fun event(m: JSONObject) {
        val what = m.optString("event"); val id = m.optString("object_id")
        val was = here()
        if (!music.take(what, id, m.opt("data").takeIf { it != JSONObject.NULL })) return
        // The time goes by without being told. All that matters of it is when it jumps.
        if (what == "queue_time_updated" && here()?.same(was) == true) return
        said()
    }

    // This TV as a speaker.

    private val keys by lazy {
        val k = Hub.prefs.getString("music.key", null)?.let { runCatching { Keys(Keys.bytes(it)) }.getOrNull() }
        k ?: Keys.make().also { Hub.prefs.edit().putString("music.key", Keys.text(it.secret)).apply() }
    }
    /** The name this TV gives when it rings, which is half of its key. A slow TV takes a moment over that, so nobody looking at the screen waits for it, and there is none until there's someone to ring. */
    @Volatile private var badge = ""
    private val own get() = if (badge.isEmpty()) null else music.known(badge)?.id
    /** What Music Assistant calls this TV, once it knows it. */
    val me: String? get() = own ?: Hub.prefs.getString("music.me", null)?.takeIf { music[it] != null }

    val stereo = Stereo(context, object : Stereo.Home {
        override fun sounding(on: Boolean) { said() }
        override fun lost() = aside()
        override fun turned(volume: Int, muted: Boolean, delay: Int) { Hub.prefs.edit().putInt("music.volume", volume).putInt("music.delay", delay).apply(); said() }
    })
    private val deck = Deck(context, this)

    // What's on.

    private val watchers = LinkedHashSet<() -> Unit>()
    fun listen(on: () -> Unit) { watchers += on }
    fun forget(on: () -> Unit) { watchers -= on }

    /** Something was pressed here, and Music Assistant hasn't got to it yet. */
    class Asked(val tune: Tune, val who: String, val at: Long, val room: String?, val shuffle: Boolean) { var sent = false; var was = "" }
    var asked: Asked? = null
        private set

    /** This TV stopped playing because something else had the sound, and [why] if that's known. [with] are the rooms that went on. */
    class Aside(val why: String, val with: List<String>, val was: Showing) {
        /** It has been quiet since, so if it's playing, somebody started it. */
        var quiet = false
        /** When they asked for it back. */
        var back = 0L
    }
    var aside: Aside? = null
        private set

    /** What has been pressed for, until it's so. */
    private class Guess(val lead: String, val song: Song?, val on: Boolean?, val from: String, val until: Long)
    private var guess: Guess? = null
    /** When each was last heard, so that what was paused last week isn't still offered. */
    private val lately = HashMap<String, Long>()

    /** Everything a screen says about the music. */
    data class Showing(val lead: String, val song: Song, val on: Boolean, val starting: Boolean, val rooms: List<String>, val where: String, val who: Profile?, val outside: Boolean, val at: Int, val place: Double, val seen: Long,
        /** Why it's quiet, if something else is why. */
        val why: String? = null, val steps: Boolean = true) {
        fun place(now: Long = SystemClock.uptimeMillis()): Double = (place + if (on && !starting) (now - seen) / 1000.0 else 0.0).coerceAtLeast(0.0).let { if (song.seconds > 0) it.coerceAtMost(song.seconds.toDouble()) else it }
        fun through(now: Long = SystemClock.uptimeMillis()): Float = if (song.seconds > 0) (place(now) / song.seconds).toFloat() else 0f
        /** Under its name: who it's by, or what it's up to. */
        val line get() = if (starting) "Starting\u2026" else if (on) song.by else if (why.isNullOrEmpty()) "Paused" else "Paused for $why"
        /** "Ben's music", and the list it's from. */
        val whose get() = listOf(who?.name?.let { "${owned(it)} music" }.orEmpty(), song.list).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
        fun same(o: Showing?) = o != null && copy(place = 0.0, seen = 0) == o.copy(place = 0.0, seen = 0) && kotlin.math.abs(place(seen) - o.place(seen)) < 1.5
    }

    private fun showing(p: NowOn): Showing {
        val now = SystemClock.uptimeMillis()
        val g = guess?.takeIf { it.lead == p.lead && it.until > now && !(it.song != null && p.song.id != it.from) && !(it.on != null && it.on == p.on) }
        if (g == null && guess?.lead == p.lead) guess = null
        val song = g?.song ?: p.song
        val on = g?.on ?: p.on
        return Showing(p.lead, song.copy(art = picture(song.art)), on, false, p.rooms, p.where, owner(p.song.who), p.outside, p.at, if (g?.song != null) 0.0 else p.place(now), now, steps = p.steps)
    }

    /** Whose it is, going by who asked for it. */
    private fun owner(user: String): Profile? = if (user.isEmpty()) null else voices.entries.firstOrNull { it.value.user == user }?.key?.let { id -> Hub.silo.profiles.firstOrNull { it.id == id } }

    /** What there is to say about the music on this TV, or null when there's none. It counts for a while after it was paused, and until the TV is turned off. */
    fun here(): Showing? {
        val a = asked
        val now = SystemClock.uptimeMillis()
        if (a != null && a.room == null) {
            val p = me?.let(music::on)
            if (p != null && a.sent && begun(a, p)) { if (stereo.sounding || me !in p.rooms || p.place(now) > 1.5) asked = null else return showing(p).copy(starting = true) }
            else return Showing(me.orEmpty(), Song("", a.tune.uri, a.tune.title, a.tune.by, picture(a.tune.art)), true, true, listOfNotNull(me), if (me == null) called() else p?.where ?: music[me!!]!!.name, Hub.silo.profiles.firstOrNull { it.id == a.who }, false, 0, 0.0, now)
        }
        val p = me?.let(music::on)?.takeIf { recent(it, now) }
        aside?.let { s ->
            if (p?.on != true) s.quiet = true
            if (p?.on == true && (s.quiet || s.back > 0) || s.back > 0 && now - s.back > 8_000) aside = null
            else return if (s.back > 0) s.was.copy(on = true, starting = true) else (p?.takeIf { !it.on && s.with.isEmpty() }?.let(::showing) ?: s.was).copy(on = false, starting = false, why = s.why)
        }
        return p?.let(::showing)
    }

    /** Stopped from here, and until when it may still say it's playing. After that it's over until somebody starts it again. */
    private val over = HashMap<String, Long>()
    private fun recent(p: NowOn, now: Long): Boolean {
        over[p.lead]?.let { if (p.on && now > it) over.remove(p.lead) else return false }
        return p.on || lately[p.lead]?.let { now - it < LATELY_MS } == true
    }
    /** It has got as far as what they asked for. */
    private fun begun(a: Asked, p: NowOn) = p.on && (p.song.listUri == a.tune.uri || p.song.uri == a.tune.uri || p.song.id != a.was)

    /** Asked for with nobody there to ask. It plays as soon as there is. */
    val waiting: Tune? get() = asked?.takeIf { !it.sent && !up && SystemClock.uptimeMillis() - it.at > 1_200 }?.tune

    /** What's on in the whole house: here first, then wherever else there's music. The other rooms aren't a child's to turn down. */
    fun house(): Showing? = here() ?: if (Hub.silo.young) null else music.anywhere().firstOrNull { recent(it, SystemClock.uptimeMillis()) }?.let(::showing)
    fun on(lead: String): Showing? = music.on(lead)?.let(::showing)

    private var told: Showing? = null
    private var toldHeld = false
    private fun said() {
        val now = SystemClock.uptimeMillis()
        for (p in music.anywhere()) if (p.on) lately[p.lead] = now
        own?.let { if (it != Hub.prefs.getString("music.me", null)) Hub.prefs.edit().putString("music.me", it).apply() }
        val s = here()
        deck.show(s, stereo.sounding)
        val held = waiting != null
        val other = s?.copy(place = 0.0, seen = 0) != told?.copy(place = 0.0, seen = 0) || held != toldHeld
        told = s
        toldHeld = held
        if (other) fill()
        watchers.toList().forEach { it() }
    }

    // What can be done with it. All of it shows at once.

    /** Why nothing should start here just now, or null. */
    class Clash(val tune: Tune, val shuffle: Boolean, val where: String, val inside: String, val many: Boolean, val lead: String,
        /** This TV could play along with it. */
        val both: Boolean)

    /** This person's Spotify, playing something in another room: one account plays one thing at a time. */
    fun clash(tune: Tune, shuffle: Boolean): Clash? {
        val user = voices[person]?.user ?: return null
        if (tune.from !in Music.SINGLE) return null
        val p = music.anywhere().firstOrNull { it.on && it.song.who == user && it.song.from in Music.SINGLE && me !in it.rooms } ?: return null
        val s = music[p.lead] ?: return null
        val one = p.rooms.size == 1
        return Clash(tune, shuffle, if (one) Rooms.at(s.name) else "on ${p.where}", if (one) Rooms.it(s.name) else p.where, !one, p.lead, me.orEmpty().let { it in s.near || p.lead in music[it]?.near.orEmpty() })
    }

    /** Puts [tune] on: here, or [room] if they said another. [stop] is a room that has to stop first. */
    fun play(tune: Tune, shuffle: Boolean = false, room: String? = null, stop: String? = null) {
        remember(tune)
        aside = null
        guess = null
        over.clear()
        stop?.let { over[it] = SystemClock.uptimeMillis() + 4_000; ask("players/cmd/stop", "player_id" to it) }
        val a = Asked(tune, person, SystemClock.uptimeMillis(), room, shuffle)
        asked = a
        // What was on is over as soon as they press.
        stereo.hush()
        if (up) start(a) else Hub.main.postDelayed({ if (asked === a) said() }, 1_300)
        said()
    }

    /** Here, and where they were already playing something. The room joins first, or it would be two lots of music for one account. */
    fun both(c: Clash) {
        val here = me ?: return play(c.tune, c.shuffle, stop = c.lead)
        remember(c.tune)
        aside = null
        guess = null
        over.clear()
        val a = Asked(c.tune, person, SystemClock.uptimeMillis(), null, c.shuffle)
        asked = a
        fun joined(left: Int) { if (asked === a) if (left == 0 || music[here]?.leader == c.lead) start(a) else Hub.main.postDelayed({ joined(left - 1) }, 100) }
        ask("players/cmd/set_members", "target_player" to c.lead, "player_ids_to_add" to JSONArray(listOf(here))) { _, wrong ->
            if (asked === a) if (wrong == null) joined(30) else { asked = null; say(wrong); said() }
        }
        said()
    }

    private fun start(a: Asked) {
        val to = a.room ?: me
        if (to == null) {
            // The server is there, and doesn't know this TV yet: it's still ringing.
            Hub.main.postDelayed({ if (asked === a && !a.sent) if (SystemClock.uptimeMillis() - a.at > 20_000) { asked = null; say("Music Assistant doesn't know this TV yet"); said() } else if (up) start(a) }, 200)
            return
        }
        a.sent = true
        val lead = music[to]?.leader?.ifEmpty { null } ?: to
        a.was = music.on(lead)?.song?.id.orEmpty()
        ask("player_queues/play_media", "queue_id" to lead, "media" to a.tune.uri, "option" to "replace", "shuffle" to if (a.shuffle) true else null) { _, wrong ->
            if (wrong == null) { if (a.room != null && asked === a) { asked = null; music[a.room]?.let { say("${a.tune.title} is playing ${Rooms.at(it.name)}") } }; return@ask }
            if (asked === a) asked = null
            say(if (wrong == NOBODY) wrong else "${a.tune.title} won't play. $wrong"); said()
        }
        Hub.main.postDelayed({ if (asked === a) { asked = null; if (me?.let(music::on)?.on != true) say("${a.tune.title} didn't start"); said() } }, 20_000)
    }

    /** They've thought better of it. */
    fun nevermind() { asked = null; said() }

    /** After the song that's on, or after everything. */
    fun add(tune: Tune, next: Boolean) {
        val s = here()
        if (s == null || s.outside) return play(tune)
        ask("player_queues/play_media", "queue_id" to s.lead, "media" to tune.uri, "option" to if (next) "next" else "add") { _, wrong -> say(wrong ?: if (next) "${tune.title} is next" else "${tune.title} is on the end") }
    }

    /** The button for it. [s] is the music they were looking at. */
    fun toggle(s: Showing? = here()) {
        if (s == null) return
        if (asked != null && s.starting) return stop(s)
        if (s.on) pause(s) else carryOn(s)
    }

    fun pause(s: Showing) {
        guess = Guess(s.lead, null, false, s.song.id, SystemClock.uptimeMillis() + 4_000)
        if (me in s.rooms) stereo.hush()
        ask("players/cmd/pause", "player_id" to s.lead) { _, wrong -> if (wrong != null) { guess = null; stereo.unhush(); say(wrong); said() } }
        said()
    }

    /** From where it was. If the other rooms went on without this TV, it joins them again. */
    fun carryOn(s: Showing) {
        val a = aside
        val here = me
        val failed = { _: Any?, wrong: String? -> if (wrong != null) { guess = null; aside = null; say(wrong); said() } }
        if (a != null && a.with.isNotEmpty() && here != null) {
            val p = a.with.firstNotNullOfOrNull(music::on)
            if (p != null) {
                if (p.on) ask("players/cmd/set_members", "target_player" to p.lead, "player_ids_to_add" to JSONArray(listOf(here)), then = failed)
                else ask("player_queues/transfer", "source_queue_id" to p.lead, "target_queue_id" to here, "auto_play" to true, then = failed)
                a.back = SystemClock.uptimeMillis()
                lately[here] = a.back
                return said()
            }
        }
        aside = null
        over.remove(s.lead)
        lately[s.lead] = SystemClock.uptimeMillis()
        guess = Guess(s.lead, null, true, s.song.id, SystemClock.uptimeMillis() + 4_000)
        ask("players/cmd/play", "player_id" to s.lead, then = failed)
        said()
    }

    /** A remote's own buttons for it. False when there's no music here for them to do anything to. */
    fun key(code: Int): Boolean {
        val s = here() ?: return false
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> toggle(s)
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (!s.on) carryOn(s)
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (s.on) toggle(s)
            KeyEvent.KEYCODE_MEDIA_NEXT -> next(s)
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> previous(s)
            KeyEvent.KEYCODE_MEDIA_STOP -> stop(s)
            else -> return false
        }
        return true
    }

    fun next(s: Showing? = here()) { step(s ?: return, 1) }
    fun previous(s: Showing? = here()) { step(s ?: return, -1) }

    /** The name first, and the sound as soon as it can. */
    private fun step(s: Showing, by: Int) {
        if (s.outside && !s.steps) return say("Change songs in the app that's playing them")
        val now = SystemClock.uptimeMillis()
        val to = if (by > 0) lined[s.lead]?.let { l -> l.getOrNull(l.indexOfFirst { it.id == s.song.id } + 1).takeIf { l.any { it.id == s.song.id } } } ?: music.next(s.lead)?.takeIf { it.id != s.song.id } else null
        val from = music.on(s.lead)?.song?.id.orEmpty()
        if (to != null) guess = Guess(s.lead, to, null, from, now + 4_000)
        if (me in s.rooms) stereo.hush()
        ask(if (by > 0) "players/cmd/next" else "players/cmd/previous", "player_id" to s.lead) { _, wrong -> if (wrong != null) { guess = null; stereo.unhush(); say(wrong); said() } }
        said()
    }

    /** That's enough. If other rooms are playing along, only this one stops. */
    fun stop(s: Showing? = here()) {
        asked = null
        val here = me
        val others = s?.rooms.orEmpty() - here.orEmpty()
        if (aside != null && s?.on != true) { aside = null; s?.let { over[it.lead] = 0 }; return said() }
        if (s != null && here != null) {
            stereo.hush()
            if (others.isNotEmpty() && here in s.rooms) { ask("players/cmd/ungroup", "player_id" to here); say("Stopped here. ${going(others)}") }
            else ask("players/cmd/stop", "player_id" to s.lead)
            // Whatever this TV had on before it joined them isn't what was stopped.
            over[if (others.isNotEmpty() && here in s.rooms) here else s.lead] = SystemClock.uptimeMillis() + 4_000
        }
        said()
    }

    private var making = ""
    /** What is about to have the sound, for when it does. */
    fun make(way: String) { making = way }

    /** Something is about to have the TV that Android won't tell of, such as another input. */
    fun giveWay(to: String) { making = to; if (here()?.on == true) aside() }

    /** Something else has the sound: this TV stops, and any other rooms carry on. It never starts again by itself. */
    private fun aside(quietly: Boolean = false) {
        asked = null
        val s = here()?.takeIf { it.on && !it.starting } ?: me?.let(music::on)?.takeIf { it.on }?.let(::showing) ?: return said()
        val here = me ?: return
        val others = s.rooms - here
        stereo.hush()
        if (others.isEmpty()) { guess = Guess(s.lead, null, false, s.song.id, SystemClock.uptimeMillis() + 4_000); ask("players/cmd/pause", "player_id" to s.lead) } else ask("players/cmd/ungroup", "player_id" to here)
        aside = if (quietly) null else Aside(making, others, s.copy(rooms = listOf(here), where = music[here]?.name ?: called()))
        if (!quietly) Hub.murmur("${if (s.who == null || s.who.id == person) "Your" else owned(s.who.name)} music is paused here" + if (others.isEmpty()) "" else ". ${going(others)}")
        said()
    }

    private fun going(others: List<String>): String = others.mapNotNull { music[it]?.name }.let { n -> if (n.size == 1) "${Rooms.it(n[0]).replaceFirstChar { it.uppercase() }} carries on" else "${n.size} others carry on" }

    // Speakers.

    var hidden = emptySet<String>()
        private set
    fun hide(id: String, on: Boolean) { hidden = if (on) hidden + id else hidden - id; Hub.prefs.edit().putStringSet("music.hidden", hidden).apply(); said() }
    val speakers: List<Speaker> get() = music.all.filter { it.shown && it.id != me }

    /** Ticks and levels as they've been pressed for, until they're so. */
    private val ticks = HashMap<String, Pair<Boolean, Long>>()
    private val levels = HashMap<String, Pair<Int, Long>>()

    fun choices(lead: String): List<Music.Choice> {
        val now = SystemClock.uptimeMillis()
        ticks.values.removeAll { it.second < now }; levels.values.removeAll { it.second < now }
        return music.choices(lead, me.orEmpty(), hidden).map { c ->
            val s = c.speaker
            if (ticks[s.id]?.first == c.on) ticks.remove(s.id)
            if (levels[s.id]?.first == s.volume) levels.remove(s.id)
            c.copy(speaker = levels[s.id]?.let { s.copy(volume = it.first) } ?: s, on = ticks[s.id]?.first ?: c.on)
        }
    }

    /** Adds a speaker, or takes it away. One that can't join in has the music to itself. The new lead, if that changes it. */
    fun flip(lead: String, c: Music.Choice): String {
        val id = c.speaker.id
        val now = SystemClock.uptimeMillis()
        val failed = { _: Any?, wrong: String? -> if (wrong != null) { ticks.clear(); say(wrong); said() } }
        val all = choices(lead)
        if (c.on) {
            val rest = all.filter { it.on && it.speaker.id != id }
            if (rest.isEmpty()) { say("Music has to play somewhere"); return lead }
            if (id == me) { stereo.hush(); over[id] = now + 4_000 }
            ticks[id] = false to now + 5_000
            // The one that leads can go too, and the music stays with the rest.
            if (id == lead) { ask("players/cmd/ungroup", "player_id" to id, then = failed); said(); return rest[0].speaker.id }
            ask("players/cmd/set_members", "target_player" to lead, "player_ids_to_remove" to JSONArray(listOf(id)), then = failed)
            said()
            return lead
        }
        val l = music[lead]
        if (l != null && (id in l.near || lead in c.speaker.near) && c.fit != Music.Fit.ALONE) {
            ticks[id] = true to now + 5_000
            ask("players/cmd/set_members", "target_player" to lead, "player_ids_to_add" to JSONArray(listOf(id)), then = failed)
            said()
            return lead
        }
        if (music.on(lead)?.outside == true) { say("Choose ${c.speaker.name} in the app that's playing"); return lead }
        if (me in music.on(lead)?.rooms.orEmpty()) stereo.hush()
        ask("player_queues/transfer", "source_queue_id" to lead, "target_queue_id" to id, "auto_play" to true, then = failed)
        for (o in all) ticks[o.speaker.id] = (o.speaker.id == id) to now + 5_000
        lately[id] = now
        said()
        return id
    }

    private var turning: Runnable? = null
    fun louder(c: Music.Choice, by: Int) {
        val to = ((c.speaker.volume ?: return say("${c.speaker.name} has its own volume")) + by).coerceIn(0, 100)
        levels[c.speaker.id] = to to SystemClock.uptimeMillis() + 3_000
        if (c.speaker.id == me) { stereo.turn(to); Hub.prefs.edit().putInt("music.volume", to).apply() }
        // Held down, it's only told every so often.
        turning?.let(Hub.main::removeCallbacks)
        turning = Runnable { ask("players/cmd/volume_set", "player_id" to c.speaker.id, "volume_level" to (levels[c.speaker.id]?.first ?: to)) }.also { Hub.main.postDelayed(it, 90) }
        said()
    }

    var delay: Int
        get() = Hub.prefs.getInt("music.delay", 0)
        set(ms) { Hub.prefs.edit().putInt("music.delay", ms).apply(); stereo.delay(ms) }

    // The songs that are coming.

    private val lined = HashMap<String, List<Song>>()
    /** From the one that's on. [got] hears null when nobody answers. */
    fun songs(s: Showing, got: (List<Song>?) -> Unit) {
        ask("player_queues/items", "queue_id" to s.lead, "limit" to 60, "offset" to maxOf(0, s.at)) { r, _ -> got((r as? JSONArray)?.let(Music::songs)?.also { lined.clear(); lined[s.lead] = it }) }
    }
    fun jump(s: Showing, to: Song) {
        guess = Guess(s.lead, to, null, music.on(s.lead)?.song?.id.orEmpty(), SystemClock.uptimeMillis() + 4_000)
        if (me in s.rooms) stereo.hush()
        ask("player_queues/play_index", "queue_id" to s.lead, "index" to to.id) { _, wrong -> if (wrong != null) { guess = null; stereo.unhush(); say(wrong); said() } }
        said()
    }

    // Each person's own music, kept here so that it's there at once.

    private class Shelf(val last: List<Tune>, val lists: List<Tune>, val albums: List<Tune>) {
        fun json() = JSONObject().put("last", arr(last)).put("lists", arr(lists)).put("albums", arr(albums)).toString()
        private fun arr(l: List<Tune>) = JSONArray().apply { l.forEach { put(it.toJson()) } }
        companion object {
            fun of(text: String) = JSONObject(text).let { o -> Shelf(Tune.kept(o.getString("last")), Tune.kept(o.getString("lists")), Tune.kept(o.getString("albums"))) }
        }
    }
    private val shelves = HashMap<String, Shelf>()
    private var shown: String? = null
    private var fetched = 0L
    private val tunes = HashMap<String, Tune>()
    private fun file(person: String) = "music.${person.replace(Regex("[^A-Za-z0-9]"), "_")}.json"

    init { settled() }

    /** Everybody's, from last time. */
    fun restore() {
        for (id in voices.keys) Hub.near.execute {
            val was = runCatching { Shelf.of(File(Hub.app.filesDir, file(id)).readText()) }.getOrNull() ?: return@execute
            Hub.main.post { if (id !in shelves) { shelves[id] = was; if (id == person) fill() } }
        }
    }

    /** Called as the home screen appears. */
    fun refresh() {
        wake()
        later?.let { l -> shelves[l.first] = l.second; later = null; fill() }
        if (up && SystemClock.uptimeMillis() - fetched > 600_000) fetch()
    }

    private fun fetch() {
        val who = person
        val v = voices[who]?.takeIf { it.token == voice } ?: return
        fetched = SystemClock.uptimeMillis()
        val was = shelves[who]
        var last = was?.last; var lists = was?.lists; var albums = was?.albums
        var left = 3
        fun done() {
            if (--left > 0) return
            val s = Shelf(last.orEmpty(), lists.orEmpty(), albums.orEmpty())
            shelves[who] = s
            val text = s.json()
            Hub.io.execute { runCatching { File(Hub.app.filesDir, file(who)).writeText(text) } }
            fill()
        }
        ask("music/recently_played_items", "limit" to MOST, "media_types" to JSONArray(listOf("playlist", "album", "artist", "radio")), "userid" to v.user, "user_initiated_only" to true, "fully_played_only" to false) { r, _ -> (r as? JSONArray)?.let { last = Tune.list(it) }; done() }
        for (kind in listOf("playlists", "albums")) ask("music/$kind/library_items", "limit" to MOST, "sort_field" to "last_played", "sort_direction" to "desc") { r, _ -> (r as? JSONArray)?.let { if (kind == "albums") albums = Tune.list(it) else lists = Tune.list(it) }; done() }
    }

    /** What was just played goes first, next time the screen appears: nothing moves while somebody is looking at it. */
    private var later: Pair<String, Shelf>? = null
    private fun remember(tune: Tune) {
        if (tune.kind == "track") return
        val was = shelves[person] ?: Shelf(emptyList(), emptyList(), emptyList())
        val next = Shelf((listOf(tune) + was.last.filter { it.uri != tune.uri }).take(MOST), was.lists, was.albums)
        later = person to next
        val (at, text) = file(person) to next.json()
        Hub.io.execute { runCatching { File(Hub.app.filesDir, at).writeText(text) } }
    }

    /** Lays out whoever's music it is. */
    private fun fill() {
        val who = person
        shown = who
        val s = shelves[who]?.takeIf { here }
        val rows = if (s == null) emptyList() else listOfNotNull(
            Row("last", "", s.last.map(::card)).takeIf { s.last.isNotEmpty() },
            Row("lists", if (s.last.isEmpty()) "" else "Playlists", s.lists.map(::card)).takeIf { s.lists.isNotEmpty() },
            Row("albums", "Albums", s.albums.map(::card)).takeIf { s.albums.isNotEmpty() })
        Hub.lay(Hub.MUSIC, rows, save = null)
    }

    private fun source(t: Tune): String { val of = if (t.from.startsWith("spotify")) "Spotify" else "music"; return Hub.silo.profile?.name?.let { "${owned(it)} $of" } ?: of.replaceFirstChar { it.uppercase() } }

    fun card(t: Tune): Card {
        tunes[t.uri] = t
        val s = told
        val mine = s != null && (s.song.listUri == t.uri || asked?.tune?.uri == t.uri)
        return Card("tune:${t.uri}", CardKind.MUSIC, t.title, source(t), t.line, if (!mine) "[OK] Play" else if (waiting != null) "Waiting to play" else if (s!!.on) "Playing now   [OK] Open" else "Paused   [OK] Carry on", picture(t.art), t.title, target = t.uri)
    }
    fun tune(card: Card): Tune? = tunes[card.target]
    /** [card] is what's on here, or paused. */
    fun isOn(card: Card): Showing? = here()?.takeIf { it.song.listUri == card.target || asked?.tune?.uri == card.target }

    fun picture(art: String): String = if (art.startsWith(Tune.PROXY)) "$url$art?size=512&fmt=jpg" else art

    // Looking for something.

    /** What's theirs already, at once. */
    fun mine(words: String): List<Tune> = shelves[person]?.takeIf { here }?.let { Tune.among(words, (it.last + it.lists + it.albums).distinctBy { t -> t.uri }) }.orEmpty().take(FOUND)
    /** And then everything else. Null when nobody answered. */
    fun find(words: String, got: (List<Tune>?) -> Unit) {
        if (!here || !up) return got(null)
        ask("music/search", "search_query" to words, "limit" to 6, "media_types" to JSONArray(Tune.KINDS)) { r, _ -> got((r as? JSONObject)?.let { Tune.found(words, it).take(FOUND) }) }
    }

    /** "Play Slow Weather in the kitchen": what they want and where, or null if it wasn't an order. */
    fun order(said: String): Request? = if (here) Request.of(said, music.all) else null
    /** What was asked for, once it has been found, and which other room it's for. */
    fun fetch(r: Request, got: (Tune, String?) -> Unit) = find(r.words) { found ->
        val t = found?.firstOrNull() ?: mine(r.words).firstOrNull() ?: return@find say(if (found == null) NOBODY else "Nothing called \u201c${r.words}\u201d")
        got(t, r.where?.takeIf { it != me })
    }
    /** Something of theirs they could say, and somewhere to say it for. */
    val saying: String? get() = shelves[person]?.takeIf { here }?.let { it.albums.firstOrNull() ?: it.lists.firstOrNull() }?.let { t -> "play ${t.title}" + speakers.firstNotNullOfOrNull { Rooms.of(it.name) }?.let { " in $it" }.orEmpty() }

    private fun say(what: String) = Hub.murmur(what)

    companion object {
        /** Where Music Assistant is, on the machine it's on. */
        @JvmField var PORT = 8095
        const val NOBODY = "Music Assistant isn't answering"
        /** How long something paused is still there to go on with. */
        private const val LATELY_MS = 3 * 3_600_000L
        private const val MOST = 40
        private const val FOUND = 10
        fun owned(name: String) = if (name.endsWith("s")) "$name'" else "$name's"
    }
}
