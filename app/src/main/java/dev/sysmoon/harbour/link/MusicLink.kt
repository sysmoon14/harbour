package dev.sysmoon.harbour.link

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Gallery
import dev.sysmoon.harbour.core.Keys
import dev.sysmoon.harbour.core.Lineup
import dev.sysmoon.harbour.core.Music
import dev.sysmoon.harbour.core.NowOn
import dev.sysmoon.harbour.core.Queue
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
import org.json.JSONTokener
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
    /** By profile. A profile that two people share has both of theirs, the one who signed in first being the one the line is kept open for. */
    private var voices = emptyMap<String, List<Voice>>()
    private val everyone get() = voices.values.flatten()
    private val ours get() = voices[person].orEmpty()
    /** More than one person's music is on this profile, so whose it is has to be said. */
    val several: Boolean get() = ours.size > 1
    var url = ""
        private set

    /** Whoever is watching, or "" on a TV without Silo, where it's everybody's. */
    val person: String get() = Hub.silo.profile?.id.orEmpty()
    val set: Boolean get() = url.isNotEmpty() && voices.isNotEmpty()
    /** They have music of their own here. */
    val here: Boolean get() = url.isNotEmpty() && voices.containsKey(person)
    /** Who is signed in for a profile, as Music Assistant knows them, and by what name. */
    fun known(id: String): List<Pair<String, String>> = voices[id].orEmpty().map { it.user to it.name }

    /** What to call them where there are others: a first name, unless that's what they're all called. */
    private fun short(v: Voice): String = v.name.substringBefore(' ').let { f -> if (ours.any { it.user != v.user && it.name.substringBefore(' ').equals(f, ignoreCase = true) }) v.name else f }.replaceFirstChar { it.uppercase() }

    private fun settled() {
        url = Hub.prefs.getString("music.url", "").orEmpty()
        // There was only ever one to a profile, once.
        voices = runCatching { JSONObject(Hub.prefs.getString("music.voices", "{}")!!).let { o -> o.keys().asSequence().associateWith { id -> (o.optJSONArray(id) ?: JSONArray().put(o.getJSONObject(id))).let { a -> List(a.length()) { a.getJSONObject(it) } }.map { Voice(it.getString("token"), it.getString("user"), it.getString("name")) } } } }.getOrDefault(emptyMap()).filterValues { it.isNotEmpty() }
        hidden = Hub.prefs.getStringSet("music.hidden", emptySet())!!.toSet()
    }

    private fun voices(next: Map<String, List<Voice>>) {
        val all = next.filterValues { it.isNotEmpty() }
        Hub.prefs.edit().putString("music.voices", JSONObject().apply { all.forEach { (id, l) -> put(id, JSONArray(l.map { v -> JSONObject().put("token", v.token).put("user", v.user).put("name", v.name) })) } }.toString()).apply()
        voices = all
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

    /** On a worker. Signs somebody in for [person] at [url] with a name and password, or with a [token] they made there. Nothing is kept but what lets this TV in again. Whoever is there already stays, unless this is them. */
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
            val there = all[person].orEmpty()
            voices(all + (person to if (there.any { it.user == v.user }) there.map { if (it.user == v.user) v else it } else there + v))
            out -= v.user
            trim()
            restart()
        }
    }

    /** Signs [user] out for [person], or everybody they have. What was kept of their music goes too, unless they're there for somebody else. */
    fun leave(person: String, user: String? = null) {
        val (go, stay) = voices[person].orEmpty().partition { user == null || it.user == user }
        voices(voices + (person to stay))
        for (v in go) if (everyone.none { it.user == v.user }) { Hub.drop(file(v.user)); shelves.remove(v.user) }
        Hub.drop(file(person))
        trim()
        restart()
    }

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
    fun wake() { if (!awake) { awake = true; restart() } else if (set && !running && !refused) restart() }
    /** It won't have the token. Asking again each time the TV comes on would only get this TV locked out. */
    private var refused = false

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
        Hub.house.listenIn()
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
    private fun token() = (ours.firstOrNull() ?: everyone.firstOrNull())?.token.orEmpty()

    private fun end() {
        running = false
        up = false
        val w = synchronized(this) { run++; wire.also { wire = null } }
        if (w != null) Hub.tunes.execute { runCatching { w.close() } }
    }

    private fun begin() {
        end()
        running = true
        refused = false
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
                Hub.main.post { if (run == mine) { up = false; if (why is Refused) { running = false; refused = true; note = again(everyone.firstOrNull { it.token == token }) }; said() } }
                if (why is Refused) return@Thread
                Log.i("Harbour", "Music Assistant: ${why?.message}")
                if (System.nanoTime() - since > 30_000_000_000) pause = 500L
                runCatching { Thread.sleep(pause) }
                pause = (pause * 2).coerceAtMost(20_000)
            }
        }, "music").apply { isDaemon = true; start() }
    }

    private class Refused : IOException("Music Assistant refused the token")
    private fun again(v: Voice?) = if (v == null || !several) "Sign in to Music Assistant again" else "Sign ${short(v)} in to Music Assistant again"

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
                Hub.main.post { if (run == mine) { music.begin(players, queues); news.forEach(::event); landed(); opened() } }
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

    /** Asks for something. If the line is only just coming up it's asked as soon as it is. [then] hears what came of it, or why nothing did, after [patience] if nobody has said. */
    private fun ask(what: String, vararg args: Pair<String, Any?>, patience: Int = 0, then: (Any?, String?) -> Unit = { _, wrong -> if (wrong != null) say(wrong) }) {
        val id = "h${++questions}"
        val o = JSONObject().put("message_id", id).put("command", what).put("args", JSONObject().apply { args.forEach { (k, v) -> if (v != null) put(k, v) } })
        val a = Asking(o.toString(), "/cmd/" in what || what.startsWith("player_queues/") && what != "player_queues/all" && what != "player_queues/items", then)
        asking[id] = a
        if (up) send(a)
        Hub.main.postDelayed({ asking.remove(id)?.then?.invoke(null, NOBODY) }, if (patience > 0) patience.toLong() else 15_000L)
    }

    /**
     * The same, but asked by [user], as only they can ask for what's theirs. The line is somebody's already, so anybody else asks by themselves.
     * If it has to wait its turn, and by then it's no longer wanted, it isn't asked and [then] hears nothing.
     */
    private fun askAs(user: String, what: String, vararg args: Pair<String, Any?>, patience: Int = 0, still: () -> Boolean = { true }, then: (Any?, String?) -> Unit = { _, wrong -> if (wrong != null) say(wrong) }) {
        val v = everyone.firstOrNull { it.user == user }?.takeIf { it.token != voice } ?: return ask(what, *args, patience = patience, then = then)
        val o = JSONObject().put("message_id", "h").put("command", what).put("args", JSONObject().apply { args.forEach { (k, x) -> if (x != null) put(k, x) } })
        val at = url
        Hub.records.execute {
            if (!still()) return@execute
            var said: Any? = null
            var wrong: String? = null
            try { said = JSONTokener(Net.text("$at/api", mapOf("Authorization" to "Bearer ${v.token}"), o, readTimeout = if (patience > 0) patience else 12_000, why = true)).nextValue().takeIf { it != JSONObject.NULL } }
            catch (e: HttpFailure) { wrong = if (e.code == 401) OUT else runCatching { JSONObject(e.said).getString("details") }.getOrDefault("").ifEmpty { "Music Assistant said no" } }
            catch (e: Exception) { wrong = NOBODY }
            Hub.main.post { if (wrong == OUT) { out += user; then(null, again(v)) } else { if (wrong == null) out -= user; then(said, wrong) } }
        }
    }
    /** What has been asked for and hasn't come yet, with everyone who's waiting for it. */
    private val due = HashMap<String, ArrayList<(Any?, String?) -> Unit>>()
    /** The same again, unless it has been asked for already and is on its way. Then it's heard of when that comes: asking twice would only take longer. */
    private fun askOnce(user: String, what: String, vararg args: Pair<String, Any?>, patience: Int = 0, then: (Any?, String?) -> Unit) {
        val which = "$user $what ${args.toList()}"
        due[which]?.let { it += then; return }
        due[which] = arrayListOf(then)
        askAs(user, what, *args, patience = patience) { r, wrong -> due.remove(which)?.forEach { it(r, wrong) } }
    }
    /** Whose way in has stopped working. The line says so for whoever it's kept open for. */
    private val out = HashSet<String>()
    /** Everything that's wrong with how it's set up, in words, or empty. */
    val trouble: String get() = note.ifEmpty { ours.firstOrNull { it.user in out }?.let(::again) ?: if (several && ours.any { it.user in muddled }) "Set an owner for each Spotify account in Music Assistant. Until then, ${ours.joinToString(" and ", transform = ::short)} see each other's music" else "" }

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
        for (v in everyone.distinct()) if (v.token != voice) Hub.tunes.execute { runCatching { Net.check("$at/auth/me", mapOf("Authorization" to "Bearer ${v.token}")) } }
    }

    private fun event(m: JSONObject) {
        val what = m.optString("event"); val id = m.optString("object_id")
        val was = here()
        val news = music.take(what, id, m.opt("data").takeIf { it != JSONObject.NULL })
        if (what == "queue_items_updated") changed(id)
        if (!news) return
        landed()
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

    /** Something to put on: all of [tune], or from one of its songs on, or a few songs that aren't a list of anybody's, the first being [tune]. A radio's [songs] are the ones they've seen, as it would have others if it were asked again. */
    data class Wish(val tune: Tune, val shuffle: Boolean = false, val from: Tune? = null, val songs: List<Tune> = emptyList()) {
        /** What it's called by whoever pressed it. */
        val title get() = (from ?: tune).title
        /** The same, from somebody else's account. */
        fun by(user: String) = copy(tune = tune.by(user))
    }

    /** Something was pressed here, and Music Assistant hasn't got to it yet. */
    class Asked(val wish: Wish, val who: String, val at: Long, val room: String?) { val tune get() = wish.tune; var sent = false; var was = "" }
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
    private class Guess(val lead: String, val on: Boolean, val until: Long)
    private var guess: Guess? = null
    /** When each was last heard, so that what was paused last week isn't still offered. */
    private val lately = HashMap<String, Long>()

    /** Everything a screen says about the music. */
    data class Showing(val lead: String, val song: Song, val on: Boolean, val starting: Boolean, val rooms: List<String>, val where: String, val who: Profile?, val outside: Boolean, val at: Int, val place: Double, val seen: Long,
        /** Why it's quiet, if something else is why. */
        val why: String? = null, val steps: Boolean = true,
        /** Whose music it is, by name: the profile's, or the person's when a profile is more than one. */
        val named: String = who?.name.orEmpty(),
        val shuffled: Boolean = false, val again: String = Lineup.OFF,
        /** It's what they've skipped to, and it hasn't begun yet. */
        val held: Boolean = false) {
        fun place(now: Long = SystemClock.uptimeMillis()): Double = (place + if (on && !starting && !held) (now - seen) / 1000.0 else 0.0).coerceAtLeast(0.0).let { if (song.seconds > 0) it.coerceAtMost(song.seconds.toDouble()) else it }
        fun through(now: Long = SystemClock.uptimeMillis()): Float = if (song.seconds > 0) (place(now) / song.seconds).toFloat() else 0f
        /** Under its name: who it's by, or what it's up to. */
        val line get() = if (starting) "Starting\u2026" else if (on) song.by else if (why.isNullOrEmpty()) "Paused" else "Paused for $why"
        /** "Ben's music", and the list it's from. */
        val whose get() = listOf(if (named.isEmpty()) "" else "${owned(named)} music", song.list).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
        fun same(o: Showing?) = o != null && copy(place = 0.0, seen = 0) == o.copy(place = 0.0, seen = 0) && kotlin.math.abs(place(seen) - o.place(seen)) < 1.5
    }

    private fun showing(p: NowOn): Showing {
        val now = SystemClock.uptimeMillis()
        val g = guess?.takeIf { it.lead == p.lead && it.until > now && it.on != p.on }
        if (g == null && guess?.lead == p.lead) guess = null
        val k = skip?.takeIf { it.lead == p.lead }
        val song = (if (k != null) k.song ?: Song("", "", "One moment") else p.song).let { o -> lent?.takeIf { it.lead == p.lead && o.listUri.isEmpty() && o.title in it.songs }?.let { o.copy(list = it.tune.title, listUri = it.tune.uri) } ?: o }
        return Showing(p.lead, song.copy(art = picture(song.art)), if (k != null) true else g?.on ?: p.on, false, p.rooms, p.where, owner(p.song.who), p.outside, k?.at ?: p.at, if (k != null) 0.0 else p.place(now), now, steps = p.steps, named = named(p.song.who),
            shuffled = p.shuffled, again = p.again, held = k != null)
    }

    /** Whose it is, going by who asked for it. Somebody can be on more than one profile, and it's this one if they're on it. */
    private fun owner(user: String): Profile? = if (user.isEmpty()) null else (if (ours.any { it.user == user }) person else voices.entries.firstOrNull { (_, l) -> l.any { it.user == user } }?.key)?.let { id -> Hub.silo.profiles.firstOrNull { it.id == id } }
    private fun named(user: String): String = ours.takeIf { it.size > 1 }?.firstOrNull { it.user == user }?.let(::short) ?: owner(user)?.name.orEmpty()

    /** What there is to say about the music on this TV, or null when there's none. It counts for a while after it was paused, and until the TV is turned off. */
    fun here(): Showing? {
        val a = asked
        val now = SystemClock.uptimeMillis()
        if (a != null && a.room == null) {
            val p = me?.let(music::on)
            if (p != null && a.sent && begun(a, p)) { if (stereo.sounding || me !in p.rooms || p.place(now) > 1.5) asked = null else return showing(p).copy(starting = true) }
            else return (a.wish.from ?: a.tune).let { t -> Showing(me.orEmpty(), Song("", t.uri, t.title, t.by, picture(t.art.ifEmpty { a.tune.art }), who = a.tune.whose, listUri = if (t === a.tune) "" else a.tune.uri), true, true, listOfNotNull(me), if (me == null) called() else p?.where ?: music[me!!]!!.name, Hub.silo.profiles.firstOrNull { it.id == a.who }, false, 0, 0.0, now).let { if (several) it.copy(named = named(a.tune.whose)) else it } }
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
    /** It has got as far as what they asked for. That it's the same list says nothing, as they may have chosen another song from the one that was on. */
    private fun begun(a: Asked, p: NowOn) = p.on && p.song.id != a.was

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
        s?.takeIf { !it.starting }?.let { ready(it.lead) }
        deck.show(s, stereo.sounding)
        val held = waiting != null
        val other = s?.copy(place = 0.0, seen = 0) != told?.copy(place = 0.0, seen = 0) || held != toldHeld
        told = s
        toldHeld = held
        if (other) fill()
        watchers.toList().forEach { it() }
    }

    // What can be done with it. All of it shows at once.

    /** What somebody's Spotify is doing somewhere else: in another room, or on something Music Assistant has nothing to do with, such as their phone. */
    class Busy(val where: String, val inside: String, val many: Boolean,
        /** The speaker to stop, or empty for a phone: that one stops by itself when something is played here. */
        val lead: String,
        /** This TV could play along with it. */
        val both: Boolean)
    /** One of the accounts something can be played from. [doing] is what it's up to, or nothing when there's no knowing. */
    class Pick(val user: String, val name: String, val busy: Busy?, val doing: String)
    /** Why nothing should start here just now. [other] is an account that isn't busy, if there is one to play it from instead. */
    class Clash(val wish: Wish, val whose: String, val busy: Busy, val other: Pick?)

    /** Whose account [t] plays from: whoever's it is, or else whoever played something last. */
    private fun player(t: Tune): Voice? = ours.let { l -> l.firstOrNull { it.user == t.whose } ?: l.firstOrNull { it.user == lastly() } ?: l.firstOrNull() }
    private fun lastly() = Hub.prefs.getString("music.last.$person", null)

    /** It plays from an account that can only do one thing at a time. What was played last comes without saying where it's from, and then it's from whatever they have. */
    private fun single(t: Tune) = t.from in Music.SINGLE || t.from in Tune.UNSAID && t.kind != "radio" && player(t)?.let { shelves[it.user]?.has } == true

    /** The accounts [t] could be played from, when there's a choice: a profile with two people on it has two. What isn't on Spotify is the same whoever plays it. */
    fun picks(t: Tune): List<Pick> = if (!single(t)) emptyList() else ours.filter { shelves[it.user]?.has != false }.let { l -> if (l.size < 2) emptyList() else l.map { v -> busy(v).let { Pick(v.user, "${owned(short(v))} Spotify", it, doing(v, it)) } } }
    /** The one it would be played from as things are. */
    fun pick(t: Tune): Pick? = picks(t).let { l -> l.firstOrNull { it.user == player(t)?.user } ?: l.firstOrNull() }

    /** Only Home Assistant would know what their phone is up to, if it has their account. */
    private fun account(v: Voice) = Hub.house.accounts.firstOrNull { it.of(listOf(v.name) + shelves[v.user]?.names.orEmpty()) }

    private fun doing(v: Voice, b: Busy?) = when {
        b != null -> "Playing ${b.where}"
        music.anywhere().any { it.on && it.song.who == v.user && it.song.from in Music.SINGLE && me in it.rooms && recent(it, SystemClock.uptimeMillis()) } -> "Playing here"
        account(v) != null -> "Not in use"
        else -> ""
    }

    /** One account plays one thing at a time. */
    private fun busy(v: Voice): Busy? {
        val p = music.anywhere().firstOrNull { it.on && it.song.who == v.user && it.song.from in Music.SINGLE && me !in it.rooms }
        if (p != null) return music[p.lead]?.let { s ->
            val one = p.rooms.size == 1
            Busy(if (one) Rooms.at(s.name) else "on ${p.where}", if (one) Rooms.it(s.name) else p.where, !one, p.lead, me.orEmpty().let { it in s.near || p.lead in music[it]?.near.orEmpty() })
        }
        val a = account(v) ?: return null
        val on = a.elsewhere ?: return null
        val s = music.all.firstOrNull { a.sent && it.name == on } ?: return Busy("on $on", on, false, "", false)
        val lead = s.leader.ifEmpty { s.id }
        return if (me in music.on(lead)?.rooms.orEmpty() || s.id == me) null else Busy(Rooms.at(s.name), Rooms.it(s.name), false, lead, false)
    }

    /** This person's Spotify, playing something somewhere else. */
    fun clash(w: Wish): Clash? {
        if (!single(w.tune)) return null
        val v = player(w.tune) ?: return null
        val b = busy(v) ?: return null
        return Clash(w, if (several) "${owned(short(v))} Spotify" else "Your Spotify", b, picks(w.tune).firstOrNull { it.user != v.user && it.busy == null })
    }

    /** Puts [w] on: here, or [room] if they said another. [stop] is a room that has to stop first. */
    fun play(w: Wish, room: String? = null, stop: String? = null) {
        val a = begin(w, room)
        stop?.takeIf { it.isNotEmpty() }?.let { over[it] = SystemClock.uptimeMillis() + 4_000; ask("players/cmd/stop", "player_id" to it) }
        // What was on here is over as soon as they press. What's for another room has nothing to do with this one.
        if (room == null || room == me || me in music.on(music[room]?.leader?.ifEmpty { null } ?: room)?.rooms.orEmpty()) stereo.hush()
        if (up) start(a) else Hub.main.postDelayed({ if (asked === a) said() }, 1_300)
        said()
    }
    /** Whatever it was made quiet for isn't to be, so if there's still music here it's heard again. */
    private fun resume() { if (me?.let(music::on)?.on == true) stereo.unhush() }
    fun play(tune: Tune, shuffle: Boolean = false, room: String? = null) = play(Wish(tune, shuffle), room)

    /** Something is wanted, and nothing that was before it matters now. */
    private fun begin(w: Wish, room: String?): Asked {
        val v = player(w.tune)
        val own = if (v == null) w else w.by(v.user)
        if (several && v != null) Hub.prefs.edit().putString("music.last.$person", v.user).apply()
        // A list of somebody's is still theirs, whoever's account it plays from.
        remember(if (own.tune.kind == "playlist") own.tune.by(own.tune.reader) else own.tune)
        aside = null
        guess = null
        forget()
        over.clear()
        return Asked(own, person, SystemClock.uptimeMillis(), room).also { asked = it }
    }

    /** Here, and where they were already playing something. The room joins first, or it would be two lots of music for one account. */
    fun both(c: Clash) {
        val here = me ?: return play(c.wish, stop = c.busy.lead)
        val a = begin(c.wish, null)
        fun joined(left: Int) { if (asked === a) if (left == 0 || music[here]?.leader == c.busy.lead) start(a) else Hub.main.postDelayed({ joined(left - 1) }, 100) }
        ask("players/cmd/set_members", "target_player" to c.busy.lead, "player_ids_to_add" to JSONArray(listOf(here))) { _, wrong ->
            if (asked === a) if (wrong == null) joined(30) else { asked = null; resume(); say(wrong); said() }
        }
        said()
    }

    private fun start(a: Asked) {
        val to = a.room ?: me
        if (to == null) {
            // The server is there, and doesn't know this TV yet: it's still ringing.
            Hub.main.postDelayed({ if (asked === a && !a.sent) if (SystemClock.uptimeMillis() - a.at > 20_000) { asked = null; resume(); say("Music Assistant doesn't know this TV yet"); said() } else if (up) start(a) }, 200)
            return
        }
        a.sent = true
        val w = a.wish
        val lead = music[to]?.leader?.ifEmpty { null } ?: to
        a.was = music.on(lead)?.song?.id.orEmpty()
        // Whoever asks is whose account it plays from. A song goes by its number, which is the same for everybody.
        send(a, lead) { wrong ->
            if (wrong == null) { if (a.room != null && asked === a) { asked = null; music[a.room]?.let { say("${w.title} is playing ${Rooms.at(it.name)}") } }; return@send }
            if (asked === a) { asked = null; resume() }
            say(if (wrong == NOBODY) wrong else "${w.title} won't play. $wrong"); said()
        }
        Hub.main.postDelayed({ if (asked === a) { asked = null; if (me?.let(music::on)?.on != true) say("${w.title} didn't start") else resume(); said() } }, if (w.tune.endless) LONG_MS.toLong() else 20_000L)
    }

    /** Songs that were sent one by one don't say what list they're from. */
    private class Lent(val lead: String, val tune: Tune, val songs: Set<String>)
    private var lent: Lent? = null

    private fun send(a: Asked, lead: String, then: (String?) -> Unit) {
        val w = a.wish
        val t = w.tune
        val option = "option" to "replace"
        // Said either way. Left unsaid, a playlist would still be shuffled because the last one was.
        val mixed = "shuffle" to w.shuffle
        // Songs sent along with their radio would be mixed in with others of it, so when they've seen which there are it's those and no more.
        val seen = t.endless && w.songs.isNotEmpty()
        // Anybody can have the radio of anything but somebody's own playlist.
        val theirs = t.kind == "playlist" && t.reader != t.whose && (!t.endless || "://playlist/" in t.seed)
        if (!seen && !theirs) return askAs(t.whose, "player_queues/play_media", "queue_id" to lead, "media" to if (w.songs.isEmpty()) t.uri else JSONArray(w.songs.map { it.uri }), option, mixed, "start_item" to w.from?.id, patience = if (t.endless) LONG_MS else 0) { _, wrong -> then(wrong) }
        fun each(some: List<Tune>) {
            lent = Lent(lead, t, some.mapTo(HashSet()) { it.title })
            askAs(t.whose, "player_queues/play_media", "queue_id" to lead, "media" to JSONArray(some.take(FEW).map { it.uri }), option, "shuffle" to false) { _, no ->
                then(no)
                if (no == null && some.size > FEW) askAs(t.whose, "player_queues/play_media", "queue_id" to lead, "media" to JSONArray(some.drop(FEW).map { it.uri }), "option" to "add") { _, _ -> }
            }
        }
        if (seen) return each(w.songs.take(MANY))
        // What's in somebody's own playlist is only for them to see. So they look, and the other account is given the songs, a few first as each is looked up before any is played.
        askAs(t.reader, "music/playlists/playlist_tracks", "item_id" to t.id, "provider_instance_id_or_domain" to t.at, "limit" to if (w.shuffle) 1_000 else MANY, "offset" to 0, patience = if (t.endless) LONG_MS else 0) { r, wrong ->
            if (asked !== a && a.room == null) return@askAs
            val all = (r as? JSONArray)?.let { Tune.list(it, t.whose) } ?: return@askAs then(wrong ?: "It's empty")
            val from = w.from?.let { f -> all.indexOfFirst { it.uri == f.uri }.coerceAtLeast(0) } ?: 0
            val some = (if (w.shuffle) all.shuffled() else all.drop(from)).take(MANY)
            if (some.isEmpty()) return@askAs then("It's empty")
            each(some)
        }
    }

    /** They've thought better of it. */
    fun nevermind() { asked = null; resume(); said() }

    /** After the song that's on, or after everything. */
    fun add(tune: Tune, next: Boolean) {
        val s = here()
        if (s == null || s.outside) return play(tune)
        askAs(player(tune)?.user.orEmpty(), "player_queues/play_media", "queue_id" to s.lead, "media" to tune.uri, "option" to if (next) "next" else "add") { _, wrong -> say(wrong ?: if (next) "${tune.title} is next" else "${tune.title} is on the end") }
    }

    /** The button for it. [s] is the music they were looking at. */
    fun toggle(s: Showing? = here()) {
        if (s == null) return
        if (asked != null && s.starting) return stop(s)
        if (s.on) pause(s) else carryOn(s)
    }

    fun pause(s: Showing) {
        forget()
        guess = Guess(s.lead, false, SystemClock.uptimeMillis() + 4_000)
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
        guess = Guess(s.lead, true, SystemClock.uptimeMillis() + 4_000)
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
            in ON -> next(s)
            in BACK -> previous(s)
            KeyEvent.KEYCODE_MEDIA_STOP -> stop(s)
            else -> return false
        }
        return true
    }

    fun next(s: Showing? = here()) { step(s ?: return, 1) }
    fun previous(s: Showing? = here()) { step(s ?: return, -1) }

    /** Songs they've gone past, and the one they've got to: that's what shows, and nothing is heard until it's what plays. */
    private class Skip(val lead: String, val at: Int, var song: Song?,
        /** What was on when it was last heard of, and whether that's the very one. */
        var on: String, val same: Boolean) { var sent = false }
    private var skip: Skip? = null
    private val land = Runnable { skip?.let(::land) }
    private fun forget() { skip = null; Hub.main.removeCallbacks(land) }

    /**
     * The name first, and the sound once they've stopped pressing. Music Assistant starts every song it's asked for before it looks at
     * the next, so a few quick presses would each be heard, one after another. It's only asked for the last of them.
     */
    private fun step(s: Showing, by: Int) {
        if (s.outside && !s.steps) return say("Change songs in the app that's playing them")
        val p = music.on(s.lead)
        // What they've just chosen hasn't got as far as having songs. These would be the last thing's.
        if (s.starting && asked?.let { p == null || !it.sent || !begun(it, p) } == true) return
        val old = { ask(if (by > 0) "players/cmd/next" else "players/cmd/previous", "player_id" to s.lead) { _, wrong -> if (wrong != null) { stereo.unhush(); say(wrong); said() } } }
        // Their phone has the songs, so it's gone through one at a time.
        if (s.outside || p == null || p.at < 0) { if (me in s.rooms) stereo.hush(); return old() }
        val was = skip?.takeIf { it.lead == s.lead }
        val at = was?.at ?: p.at
        // Well into a song, going back is to its start.
        val to = if (by > 0) at + 1 else if (was == null && s.place() > 5) at else maxOf(0, at - 1)
        if (to >= p.count) return if (p.again == Lineup.ALL) aim(s, p, 0) else if (p.endless) old() else say("That's the last song")
        aim(s, p, to)
    }

    private fun aim(s: Showing, p: NowOn, to: Int, song: Song? = named(p, to), wait: Long = PRESSING_MS) {
        if (aside?.with?.isEmpty() == true) aside = null
        guess = null
        over.remove(s.lead)
        lately[s.lead] = SystemClock.uptimeMillis()
        val k = Skip(s.lead, to, song, p.song.id, to == p.at)
        skip = k
        if (me in s.rooms) stereo.hush(firm = true)
        Hub.main.removeCallbacks(land)
        if (wait > 0) Hub.main.postDelayed(land, wait) else land(k)
        if (song == null) read(s.lead, to) { l -> skip?.takeIf { it.lead == s.lead && it.song == null }?.let { now -> now.song = l?.at(now.at); said() } }
        said()
    }
    /** What's [to] places along, if that's known. */
    private fun named(p: NowOn, to: Int): Song? = if (to == p.at) p.song else line?.takeIf { it.lead == p.lead && it.at(p.at)?.id == p.song.id }?.at(to) ?: if (to == p.at + 1) music.next(p.lead) else null

    private fun land(k: Skip) {
        k.sent = true
        ask("player_queues/play_index", "queue_id" to k.lead, "index" to (k.song?.id?.ifEmpty { null } ?: k.at)) { _, wrong -> if (wrong != null && skip === k) { forget(); stereo.unhush(); say(wrong); said() } }
        Hub.main.postDelayed({ if (skip === k) { forget(); stereo.unhush(); said() } }, 15_000)
    }

    /** Something was said of the music. It may be that it has got to where they are. */
    private fun landed() {
        val k = skip?.takeIf { it.sent } ?: return
        val p = music.on(k.lead) ?: return
        val there = k.song?.id?.takeIf { it.isNotEmpty() }?.let { it == p.song.id } ?: (p.at == k.at)
        // One of those they went past got as far as starting. That's not to be heard.
        if (p.song.id != k.on) { k.on = p.song.id; if (!there) stereo.passed() }
        if (!there) return
        // Going back to the start of the one that's on, it was there all along.
        if (!p.on || k.same && p.place(SystemClock.uptimeMillis()) > 4) return
        forget()
        stereo.release()
    }

    /** That's enough. If other rooms are playing along, only this one stops. */
    fun stop(s: Showing? = here()) {
        asked = null
        forget()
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
        forget()
        val s = here()?.takeIf { it.on && !it.starting } ?: me?.let(music::on)?.takeIf { it.on }?.let(::showing) ?: return said()
        val here = me ?: return
        val others = s.rooms - here
        stereo.hush()
        if (others.isEmpty()) { guess = Guess(s.lead, false, SystemClock.uptimeMillis() + 4_000); ask("players/cmd/pause", "player_id" to s.lead) } else ask("players/cmd/ungroup", "player_id" to here)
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
        val failed = { _: Any?, wrong: String? -> if (wrong != null) { ticks.clear(); over -= id; resume(); say(wrong); said() } }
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

    /** What's lined up where the music is that somebody is looking at. */
    private var line: Queue? = null
    private var reading = ""
    /** It has been changed, here or somewhere else, since it was read. */
    private var stale = false
    /** How many times it has been changed from here. */
    private var edits = 0

    private fun read(lead: String, at: Int, many: Int = LOT, got: (Queue?) -> Unit = {}) {
        val from = maxOf(0, at - BEFORE)
        val was = edits
        ask("player_queues/items", "queue_id" to lead, "limit" to many + at - from, "offset" to from) { r, _ ->
            // It has been changed since, so this is how it used to be.
            if (was != edits) return@ask read(lead, at, many, got)
            val l = (r as? JSONArray)?.let { Queue(lead, from, Music.songs(it)) }
            if (l != null) { line = l; stale = false }
            got(l)
        }
    }

    /** Reads what's lined up at [lead], if it isn't here already. It's wanted before anybody asks: the next button has to have names to go through. */
    fun ready(lead: String) {
        val p = music.on(lead)?.takeIf { !it.outside && it.count > 0 && it.at >= 0 } ?: return
        if (line?.let { it.lead == lead && it.has(p.song.id) } == true && !stale) return
        val what = "$lead ${p.song.id} ${p.count} $stale"
        if (reading == what) return
        reading = what
        read(lead, p.at, maxOf(LOT, line?.takeIf { it.lead == lead }?.let { it.from + it.songs.size - p.at } ?: 0)) { l -> reading = if (l == null) "" else reading; if (l != null) said() }
    }
    private val fresh = Runnable { reading = ""; line?.let { ready(it.lead) } }
    private fun changed(lead: String) { if (line?.lead != lead) return; stale = true; Hub.main.removeCallbacks(fresh); Hub.main.postDelayed(fresh, 250) }

    /** The song that's on and those after it, as far as they've been read. Empty when they haven't. */
    fun coming(s: Showing): List<Song> = line?.takeIf { it.lead == s.lead }?.after(s.song.id).orEmpty()
    /** How many come after it altogether. */
    fun left(s: Showing): Int = music.on(s.lead)?.let { (it.count - 1 - s.at).coerceAtLeast(0) } ?: 0
    /** Somebody is near the end of what has been read, and there's more. */
    fun more(s: Showing) {
        val l = line?.takeIf { it.lead == s.lead } ?: return
        val end = l.from + l.songs.size
        if (end >= (music.on(s.lead)?.count ?: 0) || reading == "more $end") return
        reading = "more $end"
        ask("player_queues/items", "queue_id" to s.lead, "limit" to LOT, "offset" to end) { r, _ -> (r as? JSONArray)?.let { a -> line?.takeIf { it === l }?.let { line = it.copy(songs = it.songs + Music.songs(a)); said() } } }
    }
    /** Straight to a song further on. */
    fun jump(s: Showing, to: Song) {
        val p = music.on(s.lead) ?: return
        aim(s, p, line?.takeIf { it.lead == s.lead }?.let { l -> l.songs.indexOfFirst { it.id == to.id }.takeIf { it >= 0 }?.plus(l.from) } ?: return, to, wait = 0)
    }

    /** Changes what's coming, here at once and there as soon as it can be. What's on, and what's about to be, stay where they are. */
    private fun edit(s: Showing, next: Queue?, what: String, vararg args: Pair<String, Any?>) {
        if (next != null) line = next
        edits++
        ask(what, "queue_id" to s.lead, *args) { _, wrong -> if (wrong != null) { say(if ("lined up next" in wrong) "That one is about to play" else wrong); changed(s.lead) } }
        said()
    }
    private fun line(s: Showing) = line?.takeIf { it.lead == s.lead }
    fun remove(s: Showing, song: Song) = edit(s, line(s)?.without(song.id), "player_queues/delete_item", "item_id_or_index" to song.id)
    /** [by] places on, or back. */
    fun move(s: Showing, song: Song, by: Int) { if (by != 0) edit(s, line(s)?.moved(song.id, by, s.song.id), "player_queues/move_item", "queue_item_id" to song.id, "pos_shift" to by) }
    fun soon(s: Showing, song: Song) = edit(s, line(s)?.moved(song.id, -100_000, s.song.id), "player_queues/move_item", "queue_item_id" to song.id, "pos_shift" to 0)
    fun last(s: Showing, song: Song) = edit(s, line(s)?.let { l -> if (l.from + l.songs.size >= (music.on(s.lead)?.count ?: 0)) l.moved(song.id, 100_000, s.song.id) else l.without(song.id) }, "player_queues/move_item_end", "queue_item_id" to song.id)
    fun shuffle(s: Showing) { val on = !s.shuffled; music.set(s.lead, shuffled = on); edit(s, null, "player_queues/shuffle", "shuffle_enabled" to on) }
    /** Not at all, then all of it, then only this one. */
    fun again(s: Showing) { val to = when (s.again) { Lineup.OFF -> Lineup.ALL; Lineup.ALL -> Lineup.ONE; else -> Lineup.OFF }; music.set(s.lead, again = to); edit(s, null, "player_queues/repeat", "repeat_mode" to to) }

    /** Nothing after this one. There's no one word for that: everything after it is taken out, the last first. */
    fun clear(s: Showing) {
        val lead = s.lead
        line = line(s)?.only(s.song.id)
        edits++
        said()
        ask("player_queues/items", "queue_id" to lead, "limit" to 5_000, "offset" to s.at) { r, wrong ->
            val all = (r as? JSONArray)?.let(Music::songs) ?: return@ask say(wrong ?: NOBODY)
            val go = all.drop(all.indexOfFirst { it.id == s.song.id } + 1).asReversed()
            // The very next one may be on its way out of the speakers already, and then it stays.
            go.forEach { ask("player_queues/delete_item", "queue_id" to lead, "item_id_or_index" to it.id) { _, _ -> } }
            edits++
            changed(lead)
        }
    }

    // What to put behind it.

    /**
     * A picture for the whole screen that has to do with [song]: whoever it's by, if Music Assistant has one of them, or else its own cover.
     * Null until that's known, and then [then] is told. Empty if there's nothing at all. It's the same one until it's [turn]ed, and any
     * that are [lost], because they couldn't be fetched, are passed over.
     */
    fun behind(song: Song, lost: (String) -> Boolean = { false }, then: () -> Unit): String? = behind(song.tune?.artist, song.who, song.art, lost, then) { at(song.id, it) }
    /** What will be behind [song] when it's on, if it's the next to be. */
    fun soon(song: Song, lost: (String) -> Boolean = { false }, then: () -> Unit): String? = behind(song.tune?.artist, song.who, song.art, lost, then) { next(it) }
    /** The same for what's being looked at. It stays as it is, as there's something to read over it. */
    fun behind(t: Tune, lost: (String) -> Boolean = { false }, then: () -> Unit): String? = behind(if (t.kind == "artist") t else t.artist, t.reader, t.art, lost, then) { of(t.uri, it) }
    /** Another of whoever [song] is by. False when there's no other. */
    fun turn(song: Song, lost: (String) -> Boolean = { false }): Boolean = song.tune?.artist?.let { scenes[it.uri]?.all }?.turn { lost(whole(it)) } == true

    private fun behind(who: Tune?, whose: String, art: String, lost: (String) -> Boolean, then: () -> Unit, pick: Gallery.((String) -> Boolean) -> String?): String? {
        val cover = (if (art.startsWith("http")) art.replace("?size=512&fmt=jpg", "?size=0&fmt=jpg") else whole(art)).let { if (lost(it)) "" else it }
        who ?: return cover
        val known = scenes[who.uri]
        // It looks for pictures of somebody the first time they're asked about, so there may be one by the next time.
        if (known == null || known.none && SystemClock.uptimeMillis() - known.at > AGAIN_MS) {
            val asked = Known(null, SystemClock.uptimeMillis(), told = false)
            scenes[who.uri] = asked
            askAs(whose, "music/artists/get", "item_id" to who.id, "provider_instance_id_or_domain" to who.at) { r, wrong ->
                if (scenes[who.uri] === asked) { if (wrong == NOBODY) scenes.remove(who.uri) else scenes[who.uri] = Known((r as? JSONObject)?.let(Tune::behind).orEmpty().let { l -> if (l.isEmpty()) null else Gallery(l.shuffled().take(PICTURES)) }, SystemClock.uptimeMillis(), told = true) }
                if (wrong != NOBODY) then()
            }
            return null
        }
        if (!known.told) return null
        return known.all?.pick { lost(whole(it)) }?.let(::whole) ?: cover
    }
    /** What there is of somebody, once that has been [told]. */
    private class Known(val all: Gallery?, val at: Long, val told: Boolean) { val none get() = told && all == null }
    private val scenes = object : LinkedHashMap<String, Known>(16, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Known>) = size > 200 }
    /** As big as it comes. */
    private fun whole(art: String) = if (art.startsWith(Tune.PROXY)) "$url$art?size=0&fmt=jpg" else art

    // Each person's own music, kept here so that it's there at once.

    private class Shelf(val last: List<Tune> = emptyList(), val lists: List<Tune> = emptyList(), val albums: List<Tune> = emptyList(),
        /** They have a Spotify of their own, once that's known, and what it's called. */
        val has: Boolean? = null, val names: List<String> = emptyList()) {
        fun json() = JSONObject().put("last", arr(last)).put("lists", arr(lists)).put("albums", arr(albums)).put("has", has).put("names", JSONArray(names)).toString()
        private fun arr(l: List<Tune>) = JSONArray().apply { l.forEach { put(it.toJson()) } }
        companion object {
            fun of(text: String, whose: String) = JSONObject(text).let { o -> Shelf(Tune.kept(o.getString("last"), whose), Tune.kept(o.getString("lists"), whose), Tune.kept(o.getString("albums"), whose), if (o.has("has")) o.getBoolean("has") else null, o.optJSONArray("names")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()) }
        }
    }
    /** By person, as Music Assistant knows them. */
    private val shelves = HashMap<String, Shelf>()
    private var shown: String? = null
    private var fetched = 0L
    private val tunes = HashMap<String, Tune>()
    private fun file(whose: String) = "music.${whose.replace(Regex("[^A-Za-z0-9]"), "_")}.json"

    init { settled() }

    /** Everybody's, from last time. */
    fun restore() {
        for ((id, l) in voices) for (v in l) Hub.near.execute {
            // They used to be kept by profile.
            val was = listOf(v.user, id).firstNotNullOfOrNull { runCatching { Shelf.of(File(Hub.app.filesDir, file(it)).readText(), v.user) }.getOrNull() } ?: return@execute
            Hub.main.post { if (v.user !in shelves) { shelves[v.user] = was; if (id == person) fill() } }
        }
    }

    /** Called as the home screen appears. */
    fun refresh() {
        wake()
        later?.let { (user, shelf) -> shelves[user] = shelf; later = null; front = user; fill() }
        if (up && SystemClock.uptimeMillis() - fetched > 600_000) fetch()
    }

    private fun fetch() {
        val l = ours
        if (l.isEmpty() || l[0].token != voice) return
        fetched = SystemClock.uptimeMillis()
        l.forEach(::fetch)
    }

    /** A music source, and whose it is if it's anybody's. */
    private class Source(val id: String, val domain: String, val name: String) { var owner = "" }

    private fun fetch(v: Voice) {
        // First which are theirs to see, and whose they are. Two people who share theirs would each have both, twice over.
        var sees: List<Source>? = null; val owners = HashMap<String, String>()
        var left = 2
        fun known() {
            if (--left > 0) return
            val all = sees.orEmpty().onEach { it.owner = owners[it.id].orEmpty() }
            val others = ours.map { it.user } - v.user
            val own = all.filter { it.owner !in others }
            val spotify = own.filter { it.domain in Music.SINGLE }
            if (spotify.size > 1 && spotify.any { it.owner.isEmpty() }) muddled += v.user else muddled -= v.user
            music(v, own.map { it.id }.takeIf { own.size < all.size }, sees?.let { spotify.isNotEmpty() }, spotify.takeIf { it.size == 1 }?.map { it.name.substringAfter('[').substringBefore(']') }.orEmpty())
        }
        askAs(v.user, "providers", "provider_type" to "music") { r, _ -> sees = (r as? JSONArray)?.let { a -> List(a.length()) { a.getJSONObject(it) }.map { Source(it.optString("instance_id"), it.optString("domain"), it.optString("name")) } }; known() }
        askAs(v.user, "config/providers", "provider_type" to "music") { r, _ -> (r as? JSONArray)?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { o -> o.optJSONObject("access")?.takeIf { !it.isNull("owner") }?.let { owners[o.optString("instance_id")] = it.optString("owner") } } }; known() }
    }
    /** Whoever sees more accounts than their own, as nobody has said whose they are. */
    private val muddled = HashSet<String>()

    /** [v]'s own, from [only] those sources if there are some that aren't. */
    private fun music(v: Voice, only: List<String>?, has: Boolean?, names: List<String>) {
        val was = shelves[v.user]
        var last = was?.last; var lists = was?.lists; var albums = was?.albums
        var left = 3
        fun done() {
            if (--left > 0 || everyone.none { it.user == v.user }) return
            val s = Shelf(Tune.fuller(last.orEmpty(), lists.orEmpty() + albums.orEmpty()), lists.orEmpty(), albums.orEmpty(), has ?: was?.has, if (has == null) was?.names.orEmpty() else names)
            shelves[v.user] = s
            keep(v.user, s)
            fill()
        }
        askAs(v.user, "music/recently_played_items", "limit" to MOST, "media_types" to JSONArray(listOf("playlist", "album", "artist", "radio")), "userid" to v.user, "user_initiated_only" to true, "fully_played_only" to false) { r, _ -> (r as? JSONArray)?.let { last = Tune.list(it, v.user) }; done() }
        for (kind in listOf("playlists", "albums")) askAs(v.user, "music/$kind/library_items", "limit" to MOST, "sort_field" to "last_played", "sort_direction" to "desc", "provider" to only?.let(::JSONArray)) { r, _ -> (r as? JSONArray)?.let { if (kind == "albums") albums = Tune.list(it, v.user) else lists = Tune.list(it, v.user) }; done() }
    }

    private fun keep(user: String, s: Shelf) { val (at, text) = file(user) to s.json(); Hub.io.execute { runCatching { File(Hub.app.filesDir, at).writeText(text) } } }

    /** What was just played goes first, next time the screen appears: nothing moves while somebody is looking at it. */
    private var later: Pair<String, Shelf>? = null
    /** Whose is first among everybody's. */
    private var front = ""
    private fun remember(tune: Tune) {
        if (tune.kind == "track") return
        val was = later?.takeIf { it.first == tune.whose }?.second ?: shelves[tune.whose] ?: Shelf()
        later?.takeIf { it.first != tune.whose }?.let { (user, shelf) -> shelves[user] = shelf }
        val next = Shelf((listOf(tune) + was.last.filter { it.uri != tune.uri }).take(MOST), was.lists, was.albums, was.has, was.names)
        later = tune.whose to next
        keep(tune.whose, next)
    }

    /** Lays out whoever's music it is. When it's more than one person's, what was played last is everybody's together, and after that each has their own. */
    private fun fill() {
        val who = person
        if (who != shown) front = lastly().orEmpty()
        shown = who
        val all = if (here) ours.mapNotNull { v -> shelves[v.user]?.let { v to it } } else emptyList()
        // Something they've both played is there the once, and from its page it can be from either.
        val last = Tune.turnAbout(all.sortedBy { (v, _) -> v.user != front }.map { it.second.last }).distinctBy { it.uri }
        val rows = listOf(Row("last", "", last.map(::card))) + if (!several) all.flatMap { (_, s) -> listOf(
            Row("lists", if (last.isEmpty()) "" else "Playlists", s.lists.map(::card)),
            Row("albums", "Albums", s.albums.map(::card))) }
        else listOf("playlists" to Shelf::lists, "albums" to Shelf::albums).flatMap { (what, of) -> all.map { (v, s) -> Row("$what:${v.user}", "${owned(short(v))} $what", of(s).map(::card)) } }
        Hub.lay(Hub.MUSIC, rows.filter { it.cards.isNotEmpty() }, save = null)
    }

    private fun source(t: Tune): String { val of = if (single(t)) "Spotify" else "music"; return (if (several) player(t)?.let(::short) else Hub.silo.profile?.name)?.let { "${owned(it)} $of" } ?: of.replaceFirstChar { it.uppercase() } }

    fun card(t: Tune): Card {
        // Two people can have the same record, and it's a card for each.
        val id = if (several) "tune:${t.whose}:${t.uri}" else "tune:${t.uri}"
        tunes[id] = t
        val s = told
        val mine = s != null && isIt(t, s)
        return Card(id, CardKind.MUSIC, t.title, source(t), t.line, if (!mine) if (t.opens) "[OK] Open" else "[OK] Play" else if (waiting != null) "Waiting to play" else if (s!!.on) "Playing now   [OK] Open" else "Paused   [OK] Carry on", picture(t.art), t.title, target = t.uri)
    }
    fun tune(card: Card): Tune? = tunes[card.id]
    /** [s] is all of [t] or from it, and played by the same person. */
    private fun isIt(t: Tune, s: Showing) = (s.song.listUri == t.uri || asked?.tune?.uri == t.uri) && (!several || t.whose.isEmpty() || s.song.who.isEmpty() || s.song.who == t.whose)
    /** [card] is what's on here, or paused. */
    fun isOn(card: Card): Showing? = tune(card)?.let(::isOn)
    fun isOn(t: Tune): Showing? = here()?.takeIf { isIt(t, it) }

    // What's inside something.

    /** What's in a record, as far as it has been asked for: up to [far] along it, which can be more than there are [songs], as some can't be played. [whole]: there's no more. */
    data class Inside(val songs: List<Tune> = emptyList(), val far: Int = 0, val whole: Boolean = false, val albums: List<Tune> = emptyList(),
        /** The record itself, if there was more to say of it than its card did. */
        val more: Tune? = null)
    private class Looked(val inside: Inside, val at: Long)
    /** Those looked inside lately, so that going back to one is at once. */
    private val looked = LinkedHashMap<String, Looked>(16, .75f, true)
    private fun spot(t: Tune) = "${t.reader} ${t.whose} ${t.uri}"

    /** What was in [t] when it was last looked at, if that was lately, and whether that's too long ago to go by without asking. */
    fun known(t: Tune): Pair<Inside, Boolean>? = looked[spot(t)]?.let { it.inside to (SystemClock.uptimeMillis() - it.at > ANEW_MS) }
        // A radio has other songs every time it's asked, and they'd all change while they were being read.
        ?.takeIf { (_, old) -> !t.endless || !old }

    /** Someone who goes a long way down a list has it kept only as it was near the top: all of it would be a lot to ask for again. */
    fun keep(t: Tune, i: Inside) {
        if (i.far > KEPT) return
        looked[spot(t)] = Looked(i, SystemClock.uptimeMillis())
        while (looked.size > 1 && (looked.size > 40 || looked.values.sumOf { it.inside.songs.size } > 6 * KEPT)) looked.remove(looked.keys.first())
    }
    fun trim() = looked.clear()

    /** [many] of the songs of [t], from [from], or an artist's best. Null when nobody answers, with why. */
    fun inside(t: Tune, from: Int = 0, many: Int = LOT, got: (Inside?, String?) -> Unit) = origin(t) { at, id ->
        val back = { r: Any?, wrong: String? -> got((r as? JSONArray)?.let { Inside(Tune.list(it, t.whose), from + it.length(), t.kind != "playlist" || t.endless || it.length() < many) }, wrong) }
        when (t.kind) {
            "album" -> if (from > 0) got(Inside(whole = true), null) else askAs(t.reader, "music/albums/album_tracks", "item_id" to id, "provider_instance_id_or_domain" to at, then = back)
            // Music Assistant has to have all of it before it says anything of it. For a long one that isn't theirs, Spotify can make that most of a minute, the first time.
            "playlist" -> askOnce(t.reader, "music/playlists/playlist_tracks", "item_id" to id, "provider_instance_id_or_domain" to at, "limit" to many, "offset" to from, patience = LONG_MS, then = back)
            else -> if (from > 0) got(Inside(whole = true), null) else askAs(t.reader, "music/artists/top_tracks", "item_id" to id, "provider_instance_id_or_domain" to at, "limit" to ALL, then = back)
        }
    }

    /** An artist's records, newest first. */
    fun albums(t: Tune, got: (List<Tune>?) -> Unit) = origin(t) { at, id ->
        askAs(t.reader, "music/artists/artist_albums", "item_id" to id, "provider_instance_id_or_domain" to at, "sort_field" to "year", "sort_direction" to "desc") { r, _ -> got((r as? JSONArray)?.let { Tune.list(it, t.whose) }) }
    }

    /** All there is to say of [t], when all there was before was its name. */
    fun about(t: Tune, got: (Tune) -> Unit) { askOnce(t.reader, "music/item_by_uri", "uri" to t.uri) { r, _ -> (r as? JSONObject)?.let { Tune.of(it, t.whose) }?.let(got) } }

    /** The library has only those records of an artist's that are in it, so they're looked up where they came from. Anything else is asked for as it is. */
    private fun origin(t: Tune, then: (String, String) -> Unit) {
        if (t.kind != "artist" || t.at != "library") return then(t.at, t.id)
        origins[t.uri]?.let { (at, id) -> return then(at, id) }
        askOnce(t.reader, "music/item_by_uri", "uri" to t.uri) { r, _ -> val o = (r as? JSONObject)?.let(Tune::origin)?.also { origins[t.uri] = it } ?: (t.at to t.id); then(o.first, o.second) }
    }
    private val origins = HashMap<String, Pair<String, String>>()

    /** Where to fetch a picture from. A [small] one is for a list, and a fifth of the size to fetch. */
    fun picture(art: String, small: Boolean = false): String = if (art.startsWith(Tune.PROXY)) "$url$art?size=${if (small) 160 else 512}&fmt=jpg" else art

    // Looking for something.

    /** What's theirs already, at once. */
    fun mine(words: String): List<Tune> = Tune.among(words, stock().distinctBy { it.uri })
    private fun stock() = if (!here) emptyList() else ours.sortedBy { it.user != lastly() }.mapNotNull { shelves[it.user] }.let { l -> l.flatMap { it.last } + l.flatMap { it.lists } + l.flatMap { it.albums } }
    /**
     * Everything that answers to [words] in all of their libraries, and not only on the shelves. Music Assistant has those itself, so it's a moment.
     * With two people here [got] hears of each one's as it comes, with any there were before it.
     */
    fun theirs(words: String, still: () -> Boolean, got: (List<Tune>) -> Unit) {
        if (!here || !up) return
        val who = ours.sortedBy { it.user != lastly() }
        val found = arrayOfNulls<List<Tune>>(who.size)
        who.forEachIndexed { i, v -> askAs(v.user, "music/search", "search_query" to words, "limit" to ALL, "media_types" to JSONArray(Tune.KINDS), "providers" to JSONArray(listOf("library")), still = still) { r, _ ->
            found[i] = (r as? JSONObject)?.let { Tune.found(words, it, v.user) } ?: return@askAs
            got(found.toList().filterNotNull().flatten().distinctBy { it.uri })
        } }
    }
    /**
     * And then everything there is of some [kinds], up to so [many] of each. Playlists can take Spotify seconds, and Music Assistant answers for all it's asked at once, so
     * they're asked for apart from the rest. Null when nobody answered, with why.
     */
    fun find(words: String, kinds: List<String>, still: () -> Boolean = { true }, many: Int = FOUND, got: (List<Tune>?, String?) -> Unit) {
        if (!here || !up) return got(null, NOBODY)
        // Everything there is, is there for everybody, so it's whoever played something last who looks.
        val user = (ours.firstOrNull { it.user == lastly() } ?: ours[0]).user
        askAs(user, "music/search", "search_query" to words, "limit" to many, "media_types" to JSONArray(kinds), still = still) { r, wrong -> got((r as? JSONObject)?.let { Tune.found(words, it, user) }, wrong) }
    }

    /** "Play Slow Weather in the kitchen": what they want and where, or null if it wasn't an order. */
    fun order(said: String): Request? = if (here) Request.of(said, music.all) else null
    /** What was asked for, once it has been found, and which other room it's for. */
    fun fetch(r: Request, got: (Tune, String?) -> Unit) {
        fun play(found: List<Tune>?, wrong: String?) {
            val t = found?.firstOrNull() ?: mine(r.words).firstOrNull() ?: return say(if (found == null) wrong ?: NOBODY else "Nothing called \u201c${r.words}\u201d")
            got(t, r.where?.takeIf { it != me })
        }
        // Something that's called exactly that is what they meant. Only without one is it worth waiting to hear about playlists.
        find(r.words, Tune.SONGS) { songs, wrong ->
            if (songs == null || songs.firstOrNull()?.let { Tune.plain(it.title) == Tune.plain(r.words) } == true) play(songs, wrong)
            else find(r.words, Tune.LISTS) { lists, _ -> play(Tune.best(r.words, songs + lists.orEmpty()), null) }
        }
    }
    /** Something of theirs they could say, and somewhere to say it for. */
    val saying: String? get() = ours.firstOrNull()?.let { shelves[it.user] }?.takeIf { here }?.let { it.albums.firstOrNull() ?: it.lists.firstOrNull() }?.let { t -> "play ${t.title}" + speakers.firstNotNullOfOrNull { Rooms.of(it.name) }?.let { " in $it" }.orEmpty() }

    private fun say(what: String) = Hub.murmur(what)

    companion object {
        /** Where Music Assistant is, on the machine it's on. */
        @JvmField var PORT = 8095
        const val NOBODY = "Music Assistant isn't answering"
        /** Most remotes that go with a TV have only the arrows for winding on and back. For music they mean the next song and the last one. */
        val ON = setOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD)
        val BACK = setOf(KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD)
        private const val OUT = "out"
        /** How many songs of a playlist are asked for at a time. */
        const val LOT = 100
        /** How long somebody who has opened a playlist is kept waiting for it before they're told nobody is answering. */
        private const val LONG_MS = 60_000
        /** How far down a list is kept, for going back to it. */
        private const val KEPT = 500
        /** After this long what's in something is asked for again when it's opened, in case it has changed. What it was is there meanwhile. */
        private const val ANEW_MS = 60_000L
        /** How many of what has been played are kept to go back to. */
        private const val BEFORE = 20
        /** Presses closer together than this are one going past a few songs. */
        private const val PRESSING_MS = 400L
        /** How many songs of a list are sent when they have to be sent one by one, and how many of those go first. */
        private const val MANY = 100
        private const val FEW = 5
        private const val AGAIN_MS = 5 * 60_000L
        /** Some have dozens, and each is a picture the size of the screen to fetch and keep. */
        private const val PICTURES = 8
        /** How long something paused is still there to go on with. */
        private const val LATELY_MS = 3 * 3_600_000L
        private const val MOST = 40
        /** As many of each kind as a search asks for to begin with, which is more than the screen has room for. */
        const val FOUND = 10
        /** And for somebody who goes along them, or of what's theirs already. It's as many as Spotify gives at a time. */
        const val ALL = 50
        fun owned(name: String) = if (name.endsWith("s")) "$name'" else "$name's"
    }
}
