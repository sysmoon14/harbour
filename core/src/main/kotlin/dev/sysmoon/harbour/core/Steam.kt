package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedDeque
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

/** The pictures Steam has of a game: the front of its box, one to go on a card, one to go behind everything, and its lettering. */
enum class Shot { COVER, WIDE, HERO, LOGO }

/**
 * A game in the PC's Steam library, whether or not it has been put on there. [id] is Steam's own for it, and [app] a shorter one that
 * Rubylight goes by. [steam] is false for one that was added from somewhere else. [played] and [released] are in seconds, [score] is
 * out of a hundred, and [couch] is whether people can play it together on one TV. [art] says which pictures there are, by the first
 * letter of each, and has a mark that changes when they do.
 */
data class SteamGame(val id: String, val app: Long, val name: String, val sort: String = "", val here: Boolean = false, val steam: Boolean = false, val played: Long = 0,
    val minutes: Int = 0, val released: Long = 0, val score: Int = 0, val couch: Boolean = false, val art: String = "") {
    /** Where a picture of it is: see [Steam.picture]. Empty if there isn't one. */
    fun picture(of: Shot) = if (of.name[0].lowercaseChar() in art.substringBefore('-', "")) "${Steam.PICTURE}$id/${of.name.lowercase()}/${art.substringAfter('-')}" else ""
}

/** A collection somebody has made in Steam, or their favourites, and the ids of what they put in it. */
data class GameSet(val name: String, val games: Set<String>)

/**
 * All of them. [hidden] are the ones somebody has told Steam to hide, which Rubylight lists all the same, [sets] the collections
 * they've made there, and [mark] changes when any of this does.
 */
class SteamLibrary(val games: List<SteamGame>, val hidden: Set<Long>, val mark: String = "", val sets: List<GameSet> = emptyList()) {
    /** As the PC says it, so that there's one way to read it. */
    fun save(): String = JSONObject().put("mark", mark).put("hidden", JSONArray(hidden)).put("games", JSONArray(games.map { g ->
        JSONObject().put("id", g.id).put("app", g.app).put("name", g.name).put("sort", g.sort).put("installed", g.here).put("steam", g.steam).put("played", g.played)
            .put("minutes", g.minutes).put("released", g.released).put("score", g.score).put("couch", g.couch).put("art", g.art)
    })).put("collections", JSONArray(sets.map { JSONObject().put("name", it.name).put("games", JSONArray(it.games)) })).toString()

    companion object {
        val NONE = SteamLibrary(emptyList(), emptySet())

        fun load(json: String) = read(json, JSONObject(json).optString("mark"))
        fun read(json: String, mark: String): SteamLibrary = JSONObject(json).run {
            SteamLibrary(getJSONArray("games").let { a -> List(a.length()) { a.getJSONObject(it) } }.map { g ->
                SteamGame(g.getString("id"), g.getLong("app"), g.getString("name"), g.optString("sort"), g.optBoolean("installed"), g.optBoolean("steam"), g.optLong("played"),
                    g.optDouble("minutes", 0.0).toInt(), g.optLong("released"), g.optInt("score"), g.optBoolean("couch"), g.optString("art"))
            }, (optJSONArray("hidden") ?: JSONArray()).let { a -> List(a.length()) { a.getLong(it) } }.toSet(), mark,
                // An older plugin doesn't say.
                (optJSONArray("collections") ?: JSONArray()).let { a -> List(a.length()) { a.getJSONObject(it) } }.map { c -> GameSet(c.getString("name"), c.getJSONArray("games").let { a -> List(a.length()) { a.getString(it) } }.toSet()) })
        }
    }
}

/** What's so just now: the [mark] of the library as it is, and which games can't be played because others in the family have every copy, with who has the last if that's known. */
class SteamNow(val mark: String, val taken: Map<String, String>)

/** What a game is about. [from] is who says so, when they'd want it said. */
data class GameAbout(val text: String = "", val by: String = "", val tags: List<String> = emptyList(), val from: String = "") {
    fun save(): String = JSONObject().put("text", text).put("by", by).put("tags", JSONArray(tags)).put("from", from).toString()

    companion object {
        fun load(json: String): GameAbout = JSONObject(json).run { GameAbout(optString("text"), optString("by"), optJSONArray("tags").let { a -> List(a?.length() ?: 0) { a!!.optString(it) } }.filter { it.isNotEmpty() }, optString("from")) }
    }
}

/** What can be asked of the plugin on a gaming PC. [Steam] is what does it, and in a test something can stand in for it. Not on the main thread. */
interface SteamHost {
    /** Whether somebody at the PC can let this TV in with one press. */
    fun asks(): Boolean
    fun library(): SteamLibrary
    fun now(): SteamNow
    /** The picture at an address from [SteamGame.picture]. */
    fun picture(address: String): ByteArray
    fun about(id: String): GameAbout
    /** Has the PC ask whoever is there whether to let this TV in, which is waiting with [pin]. Null once they've said yes, and otherwise why not. */
    fun ask(pin: String, name: String): Refusal?
}

/** Why a TV wasn't let in with one press: somebody said [NO], or there was nobody to ask, and the PIN can still be typed. */
enum class Refusal { NO, NOBODY }

/**
 * The plugin on a gaming PC that knows its Steam library. It's behind the same certificate as whatever streams the games, and lets
 * in whoever that does. Finding the way in takes longer than most of what's asked, so the line stays open for whatever is next.
 */
class Steam(private val me: Passport, private val pc: GamingPc, private val port: Int = PORT) : SteamHost {
    private class Line(val socket: Socket) { val from = socket.getInputStream().buffered(); val to = socket.getOutputStream() }
    private val theirs = if (pc.paired) runCatching { Passport.cert(Base64.getDecoder().decode(pc.cert)) }.getOrNull() else null
    private val spare = ConcurrentLinkedDeque<Line>()

    override fun asks() = JSONObject(String(get("").body)).let { it.optInt("harbour") > 0 && it.optBoolean("pairs") }
    override fun library() = get("library").let { SteamLibrary.read(String(it.body), it.tag) }
    override fun now() = JSONObject(String(get("now").body)).let { o -> SteamNow(o.getString("library"), o.getJSONObject("taken").let { t -> t.keys().asSequence().associateWith { t.optString(it) } }) }
    override fun picture(address: String) = get("art/" + address.removePrefix(PICTURE).substringBeforeLast('/')).body
    override fun about(id: String) = GameAbout.load(String(get("about/$id").body))

    override fun ask(pin: String, name: String): Refusal? {
        val said = JSONObject(String(call("POST", "pair", JSONObject().put("pin", pin).put("name", name).toString().toByteArray(), A_WHILE).body))
        return if (said.optBoolean("ok")) null else if (said.optString("why") == "no") Refusal.NO else Refusal.NOBODY
    }

    /** Hangs up. The next question finds the way again. */
    fun hangUp() { while (true) runCatching { (spare.poll() ?: return).socket.close() } }

    private fun get(what: String) = call("GET", what)

    private fun call(how: String, what: String, body: ByteArray = ByteArray(0), wait: Int = USUAL): Answer {
        // They hang up on a line that has been quiet for a while, and that isn't known until it's used.
        while (true) spare.poll()?.let { l -> runCatching { return over(l, how, what, body, wait) }.onFailure { if (it is PcSaysNo || it is NotPaired) throw it } } ?: break
        return over(open(wait), how, what, body, wait)
    }

    private fun open(wait: Int): Line {
        val plain = Socket(Proxy.NO_PROXY)
        try {
            plain.soTimeout = wait
            plain.connect(InetSocketAddress(pc.address, port), 3000)
            return Line((me.tls(theirs, anyone = !pc.paired).socketFactory.createSocket(plain, pc.address, port, true) as SSLSocket).apply { startHandshake() })
        } catch (e: Exception) {
            runCatching { plain.close() }
            throw if (e is SSLException && Sunshine.stranger(e)) NotPaired() else e
        }
    }

    private fun over(l: Line, how: String, what: String, body: ByteArray, wait: Int): Answer {
        var keep = false
        try {
            l.socket.soTimeout = wait
            // A web page can't send the last of these by itself, so nothing that's only being visited in the house can ask.
            l.to.write("$how /$what HTTP/1.1\r\nHost: pc\r\nContent-Length: ${body.size}\r\nX-Harbour: 1\r\n\r\n".toByteArray() + body)
            l.to.flush()
            val a = Answer.hear(l.from, MOST)
            keep = a.stays
            if (a.code == 401) throw NotPaired()
            if (a.code != 200) throw PcSaysNo(a.code, "")
            return a
        } catch (e: SSLException) {
            // One that wasn't wanted may only be told so once it has asked for something.
            throw if (Sunshine.stranger(e)) NotPaired() else e
        } finally {
            if (keep) spare.push(l) else runCatching { l.socket.close() }
        }
    }

    companion object {
        const val PORT = 47995
        /** How the address of one of its pictures starts. Nothing else can fetch them. */
        const val PICTURE = "steam:"
        private const val USUAL = 20_000
        /** A little longer than the PC goes on asking. */
        private const val A_WHILE = 130_000
        private const val MOST = 16 shl 20
    }
}
