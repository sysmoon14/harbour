package dev.sysmoon.harbour.link

import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Leaver
import dev.sysmoon.harbour.core.Leaves
import dev.sysmoon.harbour.core.Leaving
import dev.sysmoon.harbour.core.Row
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

/**
 * What Scryer is about to delete, and keeping it: see [Leaving].
 *
 * The key goes to the address you typed and nowhere else: redirects are not followed. One tag is all that's ever changed.
 * None of this is for a child, or for someone who hasn't entered their PIN.
 *
 * Main thread, except where it says.
 */
class ScryerLink(private val silo: SiloLink) {
    private val prefs get() = Hub.prefs
    val url: String get() = prefs.getString("scryer.url", "").orEmpty()
    private val key: String get() = prefs.getString("scryer.key", "").orEmpty()
    val connected: Boolean get() = key.isNotEmpty()
    private val who get() = silo.profile?.takeIf { silo.ready && !silo.young }

    /** Why nothing is leaving, or what went wrong the last time it was asked. For the phone page. */
    @Volatile var note = ""
        private set
    /** Whether there has been an answer from it yet. */
    @Volatile var heard = false
        private set

    /** As Scryer has it, soonest first. */
    private var truth = emptyList<Leaver>()
    /** The same, with whatever has just been pressed. */
    private var all = emptyList<Leaver>()
    private var by = emptyMap<String, Leaver>()

    private val zone get() = ZoneId.systemDefault()
    private fun Leaver.now(): Leaves = leaves(LocalDate.now(), zone)

    /** Everything that's going, for whoever is watching. */
    fun going(): List<Leaver> = if (who == null) emptyList() else all
    fun of(card: Card): Leaver? = if (who == null) null else Leaving.of(card, by)
    fun of(id: String): Leaver? = all.firstOrNull { it.id == id }
    fun leaves(l: Leaver): Leaves = l.now()

    // Finding out.

    /** On a worker. Checks the address and key, and saves them if they're good for this. */
    fun connect(typed: String, given: String) {
        val base = Leaving.address(typed)
        // A saved key is only ever used with the address it was saved for.
        val use = given.ifEmpty { if (base == url) key else "" }
        require(use.isNotEmpty()) { "add an API key" }
        val o = try { ask(base, use, Leaving.ask(tags = true)) } catch (e: Exception) { throw IllegalStateException(why(e)) }
        check(Leaving.tagged(o)) { "Scryer has no tag called ${Leaving.KEEP}. Add one there, and have its rules leave titles with it alone" }
        val other = base != url
        prefs.edit().putString("scryer.url", base).putString("scryer.key", use).apply()
        Hub.main.post { if (other) empty(); refresh(now = true) }
    }

    fun forget() {
        prefs.edit().remove("scryer.url").remove("scryer.key").remove(TOLD).apply()
        empty()
        Hub.io.execute { synchronized(file) { if (!connected) file.delete() } }
    }

    private fun empty() {
        round++
        at = 0
        truth = emptyList(); people.clear(); wanted.clear(); told.clear(); changed.clear()
        note = ""; heard = false
        change()
    }

    private var at = 0L
    /** Goes up whenever something here changes what Scryer would say, so an answer from before then is known to be old. */
    private var round = 0
    private var asking = false
    /** Wanted at once while it was already being asked, which may have been too soon to know. */
    private var again = false

    /** Asks again, if it has been a while. [now] when it's wanted at once. */
    fun refresh(now: Boolean = false) {
        if (!connected) return
        val t = SystemClock.elapsedRealtime()
        if (asking && now) again = true
        if (asking || !now && at > 0 && t - at < EVERY) return fill()
        at = t
        asking = true
        val mine = round
        val (base, key) = url to key
        Hub.io.execute {
            val said = runCatching {
                val w = Leaving.waiting(ask(base, key, Leaving.ask()))
                w to w.all.chunked(Leaving.EACH).flatMap { Leaving.leavers(it, ask(base, key, Leaving.names(it), some = true)) }
            }
            said.exceptionOrNull()?.let { Log.w("Harbour", "Scryer: ${it.message}") }
            Hub.main.post {
                asking = false
                // The TV often wakes before its network. What was known before still stands.
                if (said.isFailure) at = SystemClock.elapsedRealtime() - EVERY + SOON
                if (!connected) return@post
                // Something has been changed from here since it was asked, so it may not know about that.
                if (mine != round) { again = false; if (said.isSuccess) at = 0; return@post refresh() }
                said.fold({ (w, list) -> note = w.idle; hear(list) }, { note = why(it) })
                if (again) { again = false; refresh(now = true) }
            }
        }
    }

    /** What was changed from here, and when. Scryer soon stops listing what's kept, but it stays on screen a while, so it can still be seen and undone. */
    private val changed = HashMap<String, Long>()
    private val unlisted = HashSet<String>()

    private fun hear(list: List<Leaver>) {
        heard = true
        val t = SystemClock.elapsedRealtime()
        changed.values.removeAll { t - it > STAYS }
        val here = list.mapTo(HashSet()) { it.id }
        val ours = truth.filter { it.id in changed && it.id !in here }
        unlisted.clear()
        ours.mapTo(unlisted) { it.id }
        // A lot of them go on the same day. Those stay in the order they were in, so none moves by itself.
        val place = truth.withIndex().associate { (i, l) -> l.id to i }
        truth = (list + ours).sortedWith(compareBy({ it.due }, { place[it.id] ?: Int.MAX_VALUE }))
        change()
        keep()
        fill()
    }

    private fun change() {
        all = truth.map { l -> wanted[l.id]?.let { l.copy(kept = it) } ?: l }
        val found = all.associateBy { it.id }
        count = all.size
        inSilo = who?.let { people[it.id] }?.takeIf { it.at > 0 }?.let { f -> all.count { it.id in f.cards } } ?: -1
        by = Leaving.by(all) + people.values.flatMap { p -> p.cards.entries.mapNotNull { (id, card) -> found[id]?.let { l -> card.silo?.id?.let { it to l } } } }
        Hub.dress()
    }

    /** On a worker. */
    private fun ask(base: String, key: String, body: JSONObject, some: Boolean = false): JSONObject =
        Leaving.answer(JSONObject(Net.text("$base/graphql", mapOf("Authorization" to "Bearer $key"), body, follow = false)), some)

    private fun why(e: Throwable): String = when {
        e is HttpFailure && e.code == 401 -> "Scryer doesn't know that key"
        e is HttpFailure && e.code in 300..399 -> "that address sends you somewhere else. Use the one it sends you to"
        e is HttpFailure -> "Scryer answered ${e.code}"
        e is Leaving.Refused && e.code in setOf("UNAUTHORIZED", "FORBIDDEN") -> "That key can't see Scryer's clean-up rules. It has to be from someone who can change its settings"
        e is Leaving.Refused -> "Scryer said: ${e.message}"
        e is JSONException -> "that isn't Scryer"
        else -> "Scryer isn't answering"
    }

    // Silo's cards for them, as each person has them.

    /** By Scryer's name for each. The ones that were looked for and aren't there are [missing]. */
    private class Found(val cards: Map<String, Card>, val missing: Set<String>, val at: Long)
    private val people = HashMap<String, Found>()
    private var filling = false

    /** How many are going, and how many of those Silo has, or -1 until that's known. From any thread. */
    @Volatile var count = 0
        private set
    @Volatile var inSilo = -1
        private set

    /** Looks for any whose cards aren't here yet, and now and then for all of them. */
    private fun fill() {
        val p = who ?: return
        if (filling || truth.isEmpty()) return
        val had = people[p.id]
        val t = SystemClock.elapsedRealtime()
        val old = had == null || had.at == 0L || t - had.at > CARDS
        val want = if (old) truth else truth.filter { it.id !in had!!.cards && it.id !in had.missing }
        if (want.isEmpty()) return
        filling = true
        Hub.io.execute {
            val said = runCatching { want.associate { l -> l.id to l.ids.firstNotNullOfOrNull { silo.title(it, p.id) } } }
            said.exceptionOrNull()?.let { Log.w("Harbour", "What's leaving: ${it.message}") }
            Hub.main.post {
                filling = false
                // Silo isn't answering. The next minute does as well as this one.
                val got = said.getOrNull() ?: return@post
                val now = people[p.id]
                val before = if (old || now == null) emptyMap() else now.cards
                people[p.id] = Found(before + got.mapNotNull { (id, card) -> card?.let { id to it } }, (if (old || now == null) emptySet() else now.missing) + got.filterValues { it == null }.keys, if (old) t else now?.at ?: t)
                change()
                keep()
            }
        }
    }

    /** The card for one of them, or a plain one if Silo hasn't got it. */
    fun card(l: Leaver): Card = who?.let { people[it.id]?.cards?.get(l.id) } ?: Card("leaving:${l.id}", CardKind.LINK, l.title, "Scryer", big = l.title)

    /** The person watching has put one on their watchlist, or marked it as watched. */
    fun marked(card: Card) {
        val p = who ?: return
        val had = people[p.id] ?: return
        if (had.cards.values.none { it.id == card.id && it.silo != card.silo }) return
        people[p.id] = Found(had.cards.mapValues { (_, c) -> if (c.id == card.id) c.copy(silo = card.silo) else c }, had.missing, had.at)
        change()
    }

    // Onto the screen.

    /** [cards], saying when each of them goes. */
    fun mark(cards: List<Card>): List<Card> = Leaving.mark(cards, if (who == null) emptyMap() else by, LocalDate.now(), zone)

    /** Its row is the one they're on. It stays where it is until they leave it, or keeping the last of them would take it off to the end with them. */
    var on = false
    private var near = false

    /** What they're part way through, and then the library's rows, with what's leaving marked, and a row of its own for it among those. */
    fun onto(carry: List<Row>, library: List<Row>): List<Row> {
        fun marked(rows: List<Row>) = rows.map { r -> mark(r.cards).let { if (it == r.cards) r else r.copy(cards = it) } }
        val p = who
        if (library.isEmpty() || p == null || all.isEmpty()) return marked(carry) + marked(library)
        val cards = people[p.id]?.cards.orEmpty()
        val now = all.map { it.now() }
        if (!on) near = Leaving.near(now)
        return marked(carry) + Leaving.among(marked(library), Leaving.row(now, mark(all.mapNotNull { cards[it.id] }), carry.flatMap { it.cards }), near)
    }

    /** Says so a few days before some go, once. Only when someone's at the home screen who could do something about it. */
    fun tell() {
        if (going().isEmpty() || !Hub.canSay) return
        val (notice, day) = Leaving.notice(all, LocalDate.now(), zone, prefs.getString(TOLD, "").orEmpty()) ?: return
        prefs.edit().putString(TOLD, day).apply()
        Hub.say(notice)
    }

    // Keeping one.

    /** What has been pressed and not yet agreed. */
    private val wanted = LinkedHashMap<String, Boolean>()
    private val told = HashMap<String, (Boolean) -> Unit>()
    private var sending = false

    /** Keeps a title, or lets it go. It's shown as done at once, and put back if Scryer doesn't agree: [done] hears which. */
    fun keep(id: String, on: Boolean, done: (Boolean) -> Unit) {
        if (!connected || who == null) return done(false)
        round++
        wanted.remove(id)
        wanted[id] = on
        told[id] = done
        change()
        send()
    }

    /** One lot at a time, so that a title that's pressed twice ends up as it was last pressed. */
    private fun send() {
        if (sending || wanted.isEmpty()) return
        sending = true
        val lot = wanted.toMap()
        val (base, key) = url to key
        Hub.wish.execute {
            val did = HashSet<String>()
            var dead = false
            for ((id, on) in lot) try {
                if (!dead && Leaving.kept(id, ask(base, key, Leaving.keep(id, on)), on)) did += id
            } catch (e: Exception) {
                Log.w("Harbour", "Keeping something: ${e.message}")
                // Nobody waits for each of the rest to find that out for itself.
                if (e is IOException && e !is HttpFailure) dead = true
            }
            Hub.main.post {
                sending = false
                // It has been taken off this TV since.
                if (!connected) return@post
                round++
                for (id in did) changed[id] = SystemClock.elapsedRealtime()
                truth = truth.map { if (it.id in did) it.copy(kept = lot.getValue(it.id)) else it }
                val over = lot.filter { (id, on) -> wanted[id] == on }
                over.keys.forEach(wanted::remove)
                val hear = over.keys.map { it to told.remove(it) }
                change()
                if (did.isNotEmpty()) keep()
                hear.forEach { (id, done) -> done?.invoke(id in did) }
                send()
            }
        }
    }

    /** Scryer has stopped listing it, so if it's let go again nobody knows yet when it leaves. */
    fun undated(id: String) = id in unlisted

    // For next time, to show straight away.

    private val file by lazy { File(Hub.app.filesDir, "leaving.json") }
    private var saves = 0
    private var saved = 0

    private fun keep() {
        val o = JSONObject().put("all", JSONArray(truth.map { it.toJson() })).put("who", JSONObject().apply { people.forEach { (id, f) -> put(id, JSONObject().apply { f.cards.forEach { (l, card) -> put(l, card.toJson()) } }) } })
        val mine = ++saves
        Hub.io.execute {
            // Several of these can be waiting, and they needn't finish in order. The last one asked for wins.
            synchronized(file) {
                if (mine < saved || !connected) return@synchronized
                saved = mine
                runCatching {
                    val new = File(file.path + ".new")
                    new.writeText(o.toString())
                    check(new.renameTo(file))
                }.onFailure { Log.w("Harbour", "What's leaving wasn't saved: ${it.message}") }
            }
        }
    }

    fun restore() {
        if (!connected) return
        Hub.io.execute {
            val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return@execute
            // Whatever was due while the TV was off has gone.
            val list = runCatching { o.getJSONArray("all").let { a -> List(a.length()) { Leaver.of(a.getJSONObject(it)) } } }.getOrDefault(emptyList()).filter { it.due > System.currentTimeMillis() - DAY }
            val cards = runCatching { o.getJSONObject("who").let { w -> w.keys().asSequence().associateWith { id -> w.getJSONObject(id).let { c -> c.keys().asSequence().associateWith { Card.of(c.getJSONObject(it)) } } } } }.getOrDefault(emptyMap())
            Hub.main.post {
                if (heard || round > 0 || !connected) return@post
                truth = list
                cards.forEach { (id, c) -> people.putIfAbsent(id, Found(c, emptySet(), 0)) }
                change()
            }
        }
    }

    private companion object {
        const val TOLD = "leaving.told"
        const val EVERY = 10 * 60_000L
        const val SOON = 50_000L
        const val CARDS = 30 * 60_000L
        const val STAYS = 60 * 60_000L
        const val DAY = 24 * 60 * 60_000L
    }
}
