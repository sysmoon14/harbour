package dev.sysmoon.harbour.link

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.About
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Cast
import dev.sysmoon.harbour.core.Choices
import dev.sysmoon.harbour.core.Episode
import dev.sysmoon.harbour.core.Letter
import dev.sysmoon.harbour.core.Library
import dev.sysmoon.harbour.core.Lists
import dev.sysmoon.harbour.core.Order
import dev.sysmoon.harbour.core.Ratings
import dev.sysmoon.harbour.core.Recaps
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.SeasonNames
import dev.sysmoon.harbour.core.Series
import dev.sysmoon.harbour.core.Sift
import dev.sysmoon.harbour.core.SiloCards
import dev.sysmoon.harbour.core.SiloLayout
import dev.sysmoon.harbour.core.SiloLibrary
import dev.sysmoon.harbour.core.Source
import dev.sysmoon.harbour.core.Stock
import dev.sysmoon.harbour.core.Story
import dev.sysmoon.harbour.core.Tastes
import dev.sysmoon.harbour.core.Titles
import dev.sysmoon.harbour.core.Wing
import dev.sysmoon.harbour.play.Frames
import org.json.JSONArray
import org.json.JSONObject
import dev.sysmoon.harbour.ui.Plan
import dev.sysmoon.harbour.ui.Skin
import java.io.File
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** [avatar] names the picture and stays the same; [picture] is where to fetch it, signed and short-lived. */
data class Profile(val id: String, val name: String, val pin: Boolean, val avatar: String = "", val picture: String = "", val child: Boolean = false, val main: Boolean = false) {
    /** Some people have an emoji instead of a picture. */
    val emoji: String get() = if (picture.isEmpty() && avatar.isNotEmpty() && avatar.length <= 12 && avatar.none { it.code < 128 }) avatar else ""
    val initials: String get() = name.split(' ').filter { it.firstOrNull()?.isLetter() == true }.map { it[0].uppercaseChar() }.let { listOfNotNull(it.firstOrNull(), it.drop(1).lastOrNull()) }.joinToString("")

    // The signature changes every time it is read, and isn't a change to the person.
    override fun equals(other: Any?) = other is Profile && other.id == id && other.name == name && other.pin == pin && other.avatar == avatar && other.child == child
    override fun hashCode() = id.hashCode()
}

/** Silo's server: who there is, what they can watch, and everything there is to know about it. */
class SiloLink(context: Context) {
    private val prefs get() = Hub.prefs
    val base get() = prefs.getString("silo.url", "").orEmpty()
    val player = SiloPlayer(context, this)
    val phones = PhoneLink(this)
    val door = PhoneDoor(this)
    val ready get() = !prefs.getString("silo.refresh", null).isNullOrEmpty()

    @Volatile var profiles: List<Profile> = runCatching { read(Hub.prefs.getString("silo.profiles", "[]").orEmpty()) }.getOrDefault(emptyList())
        private set
    @Volatile var profile: Profile? = pick()
        private set

    private fun read(json: String) = JSONArray(json).let { a ->
        List(a.length()) { a.getJSONObject(it) }.map {
            Profile(it.getString("id"), it.getString("name"), it.optBoolean("has_pin"), it.optString("avatar"), SiloCards.address(base, it.optString("avatar_url")), it.optBoolean("is_child"), it.optBoolean("is_primary"))
        }
    }
    private fun pick() = profiles.firstOrNull { it.id == prefs.getString("silo.profile", "") } ?: profiles.firstOrNull()

    // Who is watching. Silo decides what each person may see: every row and search is asked for as them.

    /** Proof that a PIN was entered, by profile. Never saved, so a restart asks again. */
    private val unlocked = ConcurrentHashMap<String, String>()
    private fun open(who: Profile) = !who.pin || unlocked.containsKey(who.id)
    /** For a film to keep hold of, so it still plays if this app is restarted behind it. */
    fun proof(id: String): String? = unlocked[id]
    /** True while the person showing has a PIN that hasn't been entered. */
    val locked get() = profile?.let { !open(it) } == true

    /** A child is watching, or someone who hasn't proved they aren't one. */
    val young get() = profile?.child == true || locked

    /** The grown-up whose channels this TV has while they come from Silo: whoever is here, or the last one who was, for as long as Silo would take it from them. Null when nobody can say they're them. */
    val grown: String? get() {
        val all = profiles.filter { !it.child }
        val last = prefs.getString("silo.grown", null)
        val now = profile?.takeIf { !it.child && open(it) } ?: all.firstOrNull { it.id == last } ?: all.filter(::open).let { some -> some.firstOrNull { it.main } ?: some.firstOrNull() }
        if (now == null || !open(now)) return null
        if (now.id != last) prefs.edit().putString("silo.grown", now.id).apply()
        return now.id
    }
    /** Whoever is watching, as Silo knows them. */
    val watching: String? get() = profile?.takeIf(::open)?.id ?: grown
    /** The children Silo can be asked about. One with a PIN has to have entered it. */
    val children: List<String> get() = profiles.filter { it.child && open(it) }.map { it.id }

    /** Whether what was fetched for [who] may go on screen now. They may have gone, or been given a PIN, since it was asked for. */
    private fun showing(who: Profile) = profile?.id == who.id && !locked

    /** Each person's rows, so changing who's watching never shows someone else's. */
    private data class Rows(val carry: List<Row>, val library: List<Row>)
    private val kept = HashMap<String, Rows>()
    private var at = 0L
    private var peopleAt = 0L

    // What this Silo knows how to do that an older one doesn't, and lets each person do. Anything it can't isn't shown.

    /** One of [ABLE], "remote", "people", "shuffle " and one of the things it can, or what it can tell of a [Story]. */
    fun can(what: String, who: String? = profile?.id) = what in able(who)
    private fun able(who: String?): Set<String> = prefs.getStringSet("silo.can.$who", null).orEmpty()

    /** On a worker. Asked again now and then, as Silo may have been updated. */
    private fun learn(who: Profile) {
        val now = System.currentTimeMillis()
        // A new version of Harbour may have more to ask about.
        if (now - prefs.getLong("silo.can.${who.id}.at", 0L) in 0..12 * 60 * 60_000L && prefs.getInt("silo.can.${who.id}.of", 0) == ASKS) return stories(who)
        fun told(path: String): JSONObject? = try { call(path, who.id, null).takeIf { it.optString("state") == "available" } } catch (e: HttpFailure) { if (e.code in 400..499 && e.code != 401) null else throw e }
        fun said(path: String): JSONObject? = told(path)?.takeIf { it.optBoolean("allowed") }
        fun words(o: JSONObject?, key: String) = o?.optJSONArray(key).let { a -> List(a?.length() ?: 0) { a!!.optString(it) } }
        val found = ABLE.filterTo(HashSet()) { said("/capabilities/$it") != null }
        found += words(said("/shuffles/capabilities"), "scope_kinds").map { "shuffle $it" }
        if ("remote_devices_v1" in words(said("/playback/capabilities"), "features")) found += "remote"
        // An older one would name people from films that whoever is watching isn't allowed.
        if (told("/catalog/search/capabilities")?.optBoolean("people_media_scope") == true) found += "people"
        told(Story.CAN)?.let { found += Story.can(it) }
        prefs.edit().putStringSet("silo.can.${who.id}", found).putLong("silo.can.${who.id}.at", now).putInt("silo.can.${who.id}.of", ASKS).apply()
        storied[who.id] = SystemClock.elapsedRealtime()
        Hub.main.post { Hub.changed() }
    }

    /** On a worker. Whoever looks after the Silo has to turn this one on, and then they come and see. So it's asked about every few minutes while there's somebody here. */
    private fun stories(who: Profile) {
        val now = SystemClock.elapsedRealtime()
        if (storied[who.id]?.let { now - it < 5 * 60_000 } == true) return
        val can = try { Story.can(call(Story.CAN, who.id, null)) } catch (e: HttpFailure) { if (e.code in 400..499 && e.code != 401) emptySet() else throw e }
        storied[who.id] = now
        val had = able(who.id)
        val new = had - Story.ALL + can
        if (new == had) return
        prefs.edit().putStringSet("silo.can.${who.id}", new).apply()
        Hub.main.post { Hub.changed() }
    }
    private val storied = ConcurrentHashMap<String, Long>()

    // How each person likes things, from what they've told any of Silo's apps.

    private val tastes = ConcurrentHashMap<String, Tastes>()
    private val tasted = ConcurrentHashMap<String, Long>()
    /** What they'd said when they were last asked about, which is kept for next time. */
    fun tastes(who: String? = profile?.id): Tastes = if (who == null) Tastes() else tastes.getOrPut(who) { runCatching { Tastes.of(JSONObject(prefs.getString("silo.likes.$who", null).orEmpty())) }.getOrDefault(Tastes()) }

    /** On a worker. Asked again when home comes up, as they may have changed their mind on their phone. True if what's on the rows ought to look different now. */
    private fun taste(who: Profile): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (tasted[who.id]?.let { now - it < 60_000 } == true) return false
        val had = tastes(who.id)
        // One too old to be asked at all has nothing to say.
        val said = try { liked { call(it, who.id, null) } } catch (e: HttpFailure) { if (e.code in NEWS) JSONObject() else throw e }
        tasted[who.id] = now
        val new = Tastes.of(said)
        if (new == had && prefs.contains("silo.likes.${who.id}")) return false
        prefs.edit().putString("silo.likes.${who.id}", said.toString()).apply()
        tastes[who.id] = new
        return new.veils != had.veils
    }

    /** What the series of each show are called, where they have names. */
    @Volatile private var names = SeasonNames()
    private val namesFile get() = File(Hub.app.filesDir, "silo-seasons.json")
    fun names(show: String) = names.of(show)
    fun named(card: Card) = names.put(card)
    fun recall() = Hub.io.execute { runCatching { names = SeasonNames(JSONObject(namesFile.readText())) } }

    /** On a worker. True if that's news. */
    private fun named(show: String, all: List<Series>): Boolean = names.learn(show, all, System.currentTimeMillis()).also { val said = names.toJson().toString(); Hub.io.execute { runCatching { namesFile.writeText(said) } } }

    /** On a worker. The names of a show's series, asked for if they aren't known. [title] is the show's, which isn't a name for any of them. */
    fun names(show: String, title: String, who: String, proof: String? = null): Map<Int, String> {
        if (names.wants(show, System.currentTimeMillis())) named(show, Series.list(call("/catalog/series/${Uri.encode(show)}/seasons", who, null, proof = proof), title))
        return names.of(show)
    }

    /** On a worker. Learns the names in shows that somebody is part way through, once for each show, and puts them on their cards. */
    private fun name(who: Profile, carry: List<Row>) {
        val new = carry.flatMap { it.cards }.filter { it.silo?.type == "episode" }.associate { it.silo!!.series to it.title }.filterKeys { names.wants(it, System.currentTimeMillis()) }
        val any = new.count { (show, title) -> runCatching { names(show, title, who.id).isNotEmpty() }.getOrDefault(false) } > 0
        if (any) Hub.main.post {
            val had = kept[who.id] ?: return@post
            val now = Rows(called(had.carry), called(had.library)).also { kept[who.id] = it }
            if (!showing(who)) return@post
            Hub.lay(now.carry, now.library, files(who.id))
        }
    }
    private fun called(rows: List<Row>) = rows.map { r -> r.copy(cards = r.cards.map(names::put)) }

    /** Main thread. [id]'s rows if they have any yet, and otherwise none at all. */
    fun choose(id: String) {
        prefs.edit().putString("silo.profile", id).apply()
        profile = pick()
        at = 0
        present()
        refresh()
        Hub.wishes.refresh()
        Hub.wishes.watch(soon = true)
        Hub.leaving.refresh()
    }

    /** Silo couldn't check the last PIN there was, rather than turning it down. */
    private var unchecked = false
    /** Silo hasn't been there for a while, or couldn't check a PIN. So nobody can say who they are, and that can't be what keeps them from putting it right. Main thread. */
    val silent get() = unchecked || misses >= GONE

    /** Checks a PIN with Silo, then chooses them if that is [still] wanted, or with [only] just says whether it's theirs. [answer] gets what went wrong, or null. */
    fun unlock(who: Profile, pin: String, still: () -> Boolean, only: Boolean = false, answer: (String?) -> Unit) = Hub.tells.execute {
        var asked = true
        var proof: String? = null
        val wrong = try {
            val o = call("/profiles/${Uri.encode(who.id)}/verify-pin", null, JSONObject().put("pin", pin))
            if (o.optBoolean("valid")) { proof = o.optString("profile_token"); null } else "That isn't the PIN"
        } catch (e: HttpFailure) {
            if (e.code == 429) "Too many tries. Wait a few minutes." else { asked = false; "Silo couldn't check it" }
        } catch (e: Exception) { asked = false; "Silo isn't answering" }
        Hub.main.post {
            if (unchecked == asked) { unchecked = !asked; Hub.changed() }
            if (!still()) return@post
            if (!only) proof?.let { unlocked[who.id] = it; choose(who.id) }
            answer(wrong)
        }
    }

    /** Whoever comes next has to enter their PIN again. */
    fun lock() {
        unlocked.clear()
        if (locked) present()
    }

    /** Puts the current person's rows on screen, from memory or from last time. */
    private fun present() {
        val who = profile?.takeIf(::open)
        Hub.rearrange()
        val rows = who?.let { kept[it.id] }
        Hub.lay(rows?.carry.orEmpty(), rows?.library.orEmpty())
        Hub.apps.present()
        Hub.live.tick()
        Hub.live.turned(this)
        Hub.changed()
        if (who != null && rows == null) restore()
    }

    fun restore() {
        val who = profile?.takeIf(::open) ?: return
        Hub.near.execute {
            val (carry, library) = files(who.id).let { Hub.kept(it.first) to Hub.kept(it.second) }
            if (carry.isNotEmpty() || library.isNotEmpty()) Hub.main.post { if (showing(who) && who.id !in kept) Hub.lay(carry, library) }
        }
    }

    /** What they're part way through, and everything else. They're numbered for the tabs those used to be, and every TV has some already. */
    private fun files(who: String) = "silo-${Integer.toHexString(who.hashCode())}-${who.filter(Char::isLetterOrDigit).take(24)}".let { "$it-0.json" to "$it-2.json" }

    private var misses = 0
    private var waiting = false
    private val again = Runnable { waiting = false; if (Hub.onHome != null) refresh() }

    /** [work] on a worker. If Silo can't be reached, the TV often woke before its network: soon again, then less and less often. */
    private fun ask(what: String, work: () -> Unit) = Hub.io.execute {
        val failed = runCatching(work).onFailure { Log.w("Harbour", "$what: ${it.message}") }.isFailure
        Hub.main.post {
            if (failed) {
                at = 0
                peopleAt = 0
                if (!waiting) { waiting = true; Hub.main.postDelayed(again, 3_000L shl misses++.coerceAtMost(4)); if (misses == GONE) Hub.changed() }
            } else if (misses > 0 || unchecked) { misses = 0; unchecked = false; Hub.art.retryFailed(); Hub.changed() }
        }
    }

    /** Main thread. Something has been watched, so the rows have changed. */
    fun freshen() { at = 0; refresh() }

    fun refresh() {
        val now = SystemClock.elapsedRealtime()
        if (!ready || (at > 0 && now - at < 20_000)) return
        at = now
        if (peopleAt == 0L || now - peopleAt > 30 * 60_000) {
            peopleAt = now
            val before = profile
            val hidden = locked
            ask("Silo profiles") {
                readProfiles()
                Hub.main.post {
                    // Someone removed in Silo, or just given a PIN there: what's on screen isn't for showing any more. Or their PIN has gone, and now it is.
                    if (locked || hidden || profile?.id != before?.id) { at = 0; present(); refresh() } else { Hub.live.turned(this); Hub.changed() }
                }
            }
        }
        val who = profile?.takeIf(::open) ?: return
        ask("Silo rows") {
            // Nothing is shown to somebody who'd rather not see it, even the first time.
            if (!prefs.contains("silo.likes.${who.id}")) runCatching { taste(who) }
            val veils = tastes(who.id).veils
            // An older Silo doesn't take a limit.
            val sections = SiloCards.sections(try { ask("/home/sections?item_limit=$MOST&$SIZES", who.id) } catch (e: HttpFailure) { if (e.code in 400..499 && e.code != 401 && e.code != 403) ask("/home/sections?$SIZES", who.id) else throw e })
            fun full(s: SiloCards.Section) = if (!s.unsent) s else runCatching { SiloCards.section(ask("/home/sections/${Uri.encode(s.id)}/items?$SIZES", who.id)).let { s.copy(items = it.items, collections = it.collections) } }.getOrDefault(s)
            val (carry, rest) = sections.partition { it.carryOn }
            val rows = Rows(
                carry.flatMap { SiloCards.cards(full(it), base, veils) }.distinctBy { it.id }.let { if (it.isEmpty()) emptyList() else listOf(Row(Hub.CARRY_ON, "", it)) },
                // A child's screen has no way into the library, so nothing on it says there's more.
                rest.take(ROWS).map(::full).mapNotNull { s -> SiloCards.shelf(s, base, MOST, veils)?.let { r -> if (who.child || s.total <= s.items.length() || s.items.length() == 0) r else r.copy(cards = r.cards + Library.more(s.id, "%,d titles".format(Locale.UK, s.total))) } })
                .let { Rows(called(it.carry), called(it.library)) }
            Hub.background("What Silo can do") { learn(who); name(who, rows.carry) }
            Hub.background("How they like things") { if (taste(who)) Hub.main.post { kept.remove(who.id); if (showing(who)) freshen() } }
            Hub.main.post {
                val had = kept.put(who.id, rows)
                if (!showing(who)) {
                    // It's somebody else's turn by now. These are for the next time it's theirs, which may be after a restart.
                    if (had != rows) files(who.id).let { (carry, library) -> Hub.keep(carry, rows.carry); Hub.keep(library, rows.library) }
                    return@post
                }
                Hub.lay(rows.carry, rows.library, files(who.id))
                survey(who)
            }
        }
    }

    /** Some titles, and where the next lot starts, or empty after the last. */
    class Batch(val cards: List<Card>, val next: String)

    /** Main thread. Titles matching [text] that the person watching may see, from wherever the last lot said the [next] starts, if they're [still] wanted by the time there's a chance to ask. Null means Silo didn't answer. */
    fun find(text: String, still: () -> Boolean = { true }, next: String = "", found: (Batch?) -> Unit) = titles("q=${Uri.encode(text)}&type=video&skip_total=true&limit=30", next, still, found)

    /** People called that, or something like it, who are in anything the person watching may see. */
    fun people(text: String, found: (List<Card>?) -> Unit) = tell("/catalog/people?q=${Uri.encode(text)}&media_scope=video&limit=${Cast.FEW}", found) { Cast.found(it, base) }

    // The order its own rows are in, which is the same for them wherever they watch.

    /** Main thread. Every row Silo has for the person watching, with those they've left out. Null means Silo didn't answer. */
    fun layout(got: (List<SiloLayout.Shelf>?) -> Unit) = tell("/profile/sections/settings?scope=home", got) { SiloLayout.read(it) }

    /** Main thread. Has [want] be how they are from now on, having been as they [are]. It's shown here at once, and [done] says whether Silo has it. */
    fun put(are: List<SiloLayout.Shelf>, want: List<SiloLayout.Shelf>, done: (Boolean) -> Unit) {
        val who = profile?.takeIf(::open) ?: return done(false)
        kept[who.id]?.let { had ->
            val at = want.withIndex().associate { (i, s) -> "silo:" + s.id to i }
            val out = want.filter { it.hidden }.mapTo(HashSet()) { "silo:" + it.id }
            val now = Rows(if (want.filter { it.type == CARRY }.let { c -> c.isNotEmpty() && c.all { it.hidden } }) emptyList() else had.carry,
                had.library.filter { it.id !in out }.sortedBy { at[it.id] ?: Int.MAX_VALUE })
            kept[who.id] = now
            Hub.lay(now.carry, now.library, files(who.id))
        }
        // One after another, or an earlier one could be the last that Silo hears.
        val mine = ++puts
        Hub.tuner.execute {
            val ok = runCatching {
                val saved = call("/profile/sections?scope=home", who.id, null)
                call("/profile/sections?scope=home", who.id, SiloLayout.changes(are, want, saved) { java.util.UUID.randomUUID().toString() }, "PUT")
            }.onFailure { Log.w("Harbour", "Silo's rows: ${it.message}") }.isSuccess
            Hub.main.post { if (mine == puts) { at = 0; refresh() }; done(ok) }
        }
    }
    private var puts = 0

    /** What is in a collection, a hundred at a time. */
    fun inside(card: Card, next: String = "", found: (Batch?) -> Unit) = titles(card.target + "&limit=100", next, { true }, found)

    private fun titles(query: String, next: String, still: () -> Boolean, found: (Batch?) -> Unit) {
        val who = profile?.takeIf { ready && open(it) } ?: return found(Batch(emptyList(), ""))
        Hub.quick.execute {
            if (!still()) return@execute
            val from = if (next.isEmpty()) "" else "&cursor=" + Uri.encode(next)
            val batch = runCatching { ask("/catalog?$query&$SIZES$from", who.id).let { o -> Batch(SiloCards.titles(o.optJSONArray("items") ?: JSONArray(), base, tastes(who.id).veils), Ratings.next(o)) } }
                .onFailure { Log.w("Harbour", "Silo titles: ${it.message}") }.getOrNull()
            // Whoever is watching now may not be allowed what the last person was.
            Hub.main.post { if (showing(who)) found(batch) }
        }
    }

    /** Everything Silo has, for going through: see [Library]. */
    val stock = object : Stock {
        private val sizes = "poster_width=${Art.POSTER_W}&backdrop_width=${Art.W}&logo_width=${Art.LOGO_W}"
        override fun titles(ask: JSONObject, got: (Titles?) -> Unit) = if (ask.optString("source") == Lists.RATED.source) work(got) { rated(ask, it, sizes) } else tell("/catalog/query?$sizes", got, ask) { SiloLibrary.titles(it, base, tastes().veils) }
        override fun letters(ask: JSONObject, got: (List<Letter>?) -> Unit) = tell("/catalog/letters", got, ask) { SiloLibrary.letters(it) }
        override fun choices(query: Map<String, String>, got: (Choices?) -> Unit) = profile.let { who ->
            tell("/catalog/filters?skip_technical=true&" + query.entries.joinToString("&") { "${it.key}=${Uri.encode(it.value)}" }, got) { o ->
                SiloLibrary.choices(o, runCatching { call("/catalog/query", who?.id, SiloLibrary.oldest(query)) }.getOrDefault(JSONObject()))
            }
        }
        override fun collections(got: (List<Row>?) -> Unit) = profile.let { who -> tell("/user/libraries", got) { gather(it, who?.id) } }

        override val mixes: Set<String> get() = able(profile?.id).filter { it.startsWith(MIX) }.mapTo(HashSet()) { it.removePrefix(MIX) }
        override fun lists(got: (List<Row>?) -> Unit) = work(got) { who ->
            val all = Lists.entries.filter { it != Lists.RATED || "ratings" in able(who.id) }.map { l -> l to runCatching {
                val ask = Source.list(l).ask(Sift(Order.OWN), 0, Lists.FEW, total = true)
                if (l == Lists.RATED) rated(ask, who, sizes) else SiloLibrary.titles(call("/catalog/query?$sizes", who.id, ask), base, tastes(who.id).veils)
            }.onFailure { Log.w("Harbour", "${l.title}: ${it.message}") }.getOrNull() }
            if (all.all { it.second == null }) null
            else all.mapNotNull { (l, t) -> t?.cards?.filterNotNull()?.takeIf { it.isNotEmpty() }?.let { Lists.row(l, it.map(names::put), t.total) } }
        }
    }

    /** What each person has rated, by id, and when that was found out. Silo gives no more than that about them, so the rest is asked for as it's wanted. */
    private class Rated(val who: String, val all: List<Pair<String, Int>>, val at: Long)
    @Volatile private var rated: Rated? = null

    /** On a worker. */
    private fun rated(ask: JSONObject, who: Profile, sizes: String): Titles {
        val now = SystemClock.elapsedRealtime()
        val from = ask.optInt("seek")
        val all = rated?.takeIf { it.who == who.id && now - it.at < 5 * 60_000 && (from > 0 || now - it.at < 3_000) }?.all ?: run {
            val found = ArrayList<Pair<String, Int>>()
            var next = ""
            do { val o = call("/ratings?limit=100" + if (next.isEmpty()) "" else "&cursor=${Uri.encode(next)}", who.id, null); found += Ratings.read(o); next = Ratings.next(o) } while (next.isNotEmpty() && found.size < 2_000)
            found.also { rated = Rated(who.id, it, now) }
        }
        val some = (if (ask.has("sort")) all.sortedByDescending { it.second } else all).drop(from).take(ask.getInt("limit"))
        val cards = if (some.isEmpty()) emptyList() else SiloLibrary.batch(call("/catalog/items/batch?$sizes", who.id, JSONObject().put("ids", JSONArray(some.map { it.first }))), some.map { it.first }, base, tastes(who.id).veils)
        return Titles(cards.mapIndexed { i, c -> c?.let { Ratings.say(it, some[i].second) } }, all.size)
    }

    /** The libraries there are to shuffle under one heading. */
    fun libraries(wing: Wing, got: (List<Pair<String, String>>?) -> Unit) = tell("/user/libraries", got) { SiloLibrary.libraries(it, wing) }

    /** On a worker. One library that won't say what it has doesn't spoil the others. */
    private fun gather(libraries: JSONObject, who: String?): List<Row> = SiloLibrary.collections(runCatching { call("/collections", who, null) }.getOrDefault(JSONObject()),
        SiloLibrary.libraries(libraries).mapNotNull { (id, name) -> runCatching { name to call("/library/${Uri.encode(id)}/collections", who, null) }.getOrNull() }, base)

    /** What there is altogether, for the way in: how it's put, and all the collections. By person, and found out again now and then. */
    private class All(val about: String, val shelves: List<Card>, val at: Long)
    private val all = HashMap<String, All>()

    /** Main thread. The library's rows, with the ways into all of it. */
    fun onto(rows: List<Row>): List<Row> {
        val who = profile?.takeIf { !young && ready } ?: return rows
        return all[who.id].let { Library.onto(rows, it?.about.orEmpty(), it?.shelves.orEmpty()) }
    }

    private fun survey(who: Profile) {
        val now = SystemClock.elapsedRealtime()
        if (who.child || all[who.id]?.let { now - it.at < 30 * 60_000 } == true) return
        fun many(wing: Wing) = runCatching { call("/catalog/query", who.id, Source.of(wing).ask(Sift(Order.ADDED), 0, 1, total = true)).optInt("total") }.getOrDefault(0)
        Hub.background("Silo library") {
            val shelves = gather(call("/user/libraries", who.id, null), who.id).flatMap { it.cards }
            val found = All(Library.about(many(Wing.FILMS), many(Wing.SHOWS), shelves.size), shelves, now)
            Hub.main.post { all[who.id] = found; if (showing(who)) Hub.dress() }
        }
    }

    // Everything about one title, for a page of its own. Each part comes when it does, and null means Silo didn't answer.

    fun about(id: String, got: (About?) -> Unit) = tell("/catalog/items/${Uri.encode(id)}?photo_width=${Cast.WIDE}&still_width=${Frames.WIDE}&backdrop_width=${Art.WIDE}&logo_width=${Art.LOGO_W}", got) { About.of(it, base, tastes().ages) }
    fun episode(id: String, got: (Episode?) -> Unit) = tell("/catalog/items/${Uri.encode(id)}?still_width=${Frames.WIDE}", got) { Episode.of(it, base) }
    fun series(show: String, title: String, got: (List<Series>?) -> Unit) = tell("/catalog/series/${Uri.encode(show)}/seasons", got) { o -> Series.list(o, title).also { named(show, it) } }
    /** The episodes of one [series] that are still to come, after the last there is here. */
    fun coming(series: Series, after: Int, got: (List<Episode>?) -> Unit) {
        if (series.id.isNotEmpty() && can("unavailable-episodes")) tell("/catalog/items/${Uri.encode(series.id)}/unavailable-episodes?still_width=${Frames.WIDE}", got) { Episode.coming(it, base, LocalDate.now(), after) }
    }
    /** The films that go with this one, in order, and what they're called together. Null if there are none. */
    fun box(id: String, got: (Row?) -> Unit) = tell("/catalog/items/${Uri.encode(id)}/box-set?backdrop_width=${Frames.WIDE}&poster_width=${Frames.WIDE}&logo_width=${Art.LOGO_W}", got) { o ->
        o.optJSONObject("box_set")?.let { b -> Row(b.optString("id"), b.optString("title"), SiloCards.titles(b.optJSONArray("items") ?: JSONArray(), base)) }?.takeIf { r -> r.cards.any { it.silo?.id != id } }
    }
    /** [large]: their pictures are for most of the screen, and not for a row. */
    fun episodes(show: String, series: Int, large: Boolean = false, got: (List<Episode>?) -> Unit) = tell("/catalog/series/${Uri.encode(show)}/seasons/$series/episodes?still_width=${if (large) Art.WIDE else Frames.WIDE}", got) { Episode.list(it, base) }
    /** How the recaps stand of what comes before [id], which has to be the very thing Play would begin. Asking doesn't have anything written. */
    fun recaps(id: String, got: (Recaps?) -> Unit) = tell(Story.recaps(id), got) { Recaps.of(it) }
    /** For catching up whoever is watching now: see [CatchUp]. */
    fun story(who: Profile): (String, JSONObject?) -> JSONObject = { path, body -> call(path, who.id, body) }
    fun alike(id: String, got: (List<Card>?) -> Unit) = tell("/recommendations/similar/${Uri.encode(id)}?limit=20&backdrop_width=${Frames.WIDE}&poster_width=${Frames.WIDE}&logo_width=${Art.LOGO_W}", got) { o ->
        SiloCards.titles(o.optJSONArray("items") ?: JSONArray(), base).filter { it.silo?.id != id }.distinctBy { it.id }
    }

    /** On a worker. The card for one title, or null if it isn't there for [who] to see. */
    fun title(id: String, who: String): Card? = try {
        val o = call("/catalog/items/${Uri.encode(id)}?$SIZES", who, null)
        About.of(o, base).card().let { if (it.art.isEmpty()) it.copy(art = SiloCards.address(base, o.optString("poster_url"))) else it }
    } catch (e: HttpFailure) { if (e.code in setOf(400, 403, 404)) null else throw e }

    private fun <T> tell(path: String, got: (T?) -> Unit, body: JSONObject? = null, read: (JSONObject) -> T?) = work(got) { read(call(path, it.id, body)) }

    /** [find] on a worker, for whoever is watching, and what it finds back on the main thread if they still are. */
    private fun <T> work(got: (T?) -> Unit, find: (Profile) -> T?) {
        val who = profile?.takeIf { ready && open(it) } ?: return got(null)
        Hub.pages.execute {
            val said = runCatching { find(who) }.onFailure { Log.w("Harbour", "About a title: ${it.message}") }.getOrNull()
            Hub.main.post { if (showing(who)) got(said) }
        }
    }

    /**
     * On a worker. The other pictures there are for a title. Silo only tells an administrator, and only as the account's
     * main profile, so it is asked for as them. Nothing is changed. Null if they have a PIN that hasn't been entered.
     */
    fun others(id: String): JSONArray? {
        val main = profiles.firstOrNull { it.main && open(it) } ?: return null
        return ask("/admin/items/${Uri.encode(id)}/images?limit=200", main.id).optJSONArray("items") ?: JSONArray()
    }

    // Changing things about a title. Each says whether Silo agreed, and freshens the rows.

    fun want(card: Card, on: Boolean, done: (Boolean) -> Unit) = change(card, "/watchlist/${Uri.encode(checkNotNull(card.silo).id)}", if (on) "PUT" else "DELETE", null, done)
    fun seen(card: Card, on: Boolean, done: (Boolean) -> Unit) = change(card, "/watched/${Uri.encode(checkNotNull(card.silo).id)}", if (on) "POST" else "DELETE", null, done)

    fun love(card: Card, on: Boolean, done: (Boolean) -> Unit) = change(card, "/favorites/${Uri.encode(checkNotNull(card.silo).id)}", if (on) "PUT" else "DELETE", null, done)
    /** Silo leaves it out of what it suggests, and finds less like it. */
    fun spurn(card: Card, on: Boolean, done: (Boolean) -> Unit) = change(card, "/not-interested/${Uri.encode(checkNotNull(card.silo).id)}", if (on) "PUT" else "DELETE", null, done)
    /** [stars] is in halves, up to 10, and 0 takes it off. */
    fun rate(card: Card, stars: Int, done: (Boolean) -> Unit) { rated = null; change(card, "/ratings/${Uri.encode(checkNotNull(card.silo).id)}", if (stars > 0) "PUT" else "DELETE", if (stars > 0) JSONObject().put("rating", stars) else null) { rated = null; done(it) } }

    /** Takes it out of what they've watched, with everything Silo knew from that: whether it had been seen, and how far they'd got. For a show that's every episode. There's no getting it back. */
    fun forget(card: Card, done: (Boolean) -> Unit) = change(card, "/history/remove", "POST", JSONObject().put("targets", JSONArray().put(JSONObject().put("content_id", checkNotNull(card.silo).id).put("scope", "item"))), done)

    /** Takes a title off Carry on, until it is played again. */
    fun drop(card: Card, done: (Boolean) -> Unit) {
        val f = checkNotNull(card.silo)
        val next = f.from == "next_up"
        change(card, "/home/dismissals/${if (next) "next_up" else "continue_watching"}/${Uri.encode(f.id)}", "PUT",
            if (next) JSONObject().put("series_id", f.series) else JSONObject().put("progress_updated_at", f.stamp), done)
        // Gone at once; it comes back with the next rows if Silo didn't agree.
        Hub.carry(Hub.carry.map { r -> r.copy(cards = r.cards.filter { it.id != card.id }) }.filter { it.cards.isNotEmpty() })
    }

    /** What has just been sent off to play goes to the front of Carry on, which is where Silo is about to put it. */
    fun started(card: Card) {
        val show = card.silo?.series.orEmpty()
        val rows = Hub.carry.map { r -> r.cards.partition { it.id == card.id || show.isNotEmpty() && it.silo?.series == show }.let { (it, rest) -> r.copy(cards = it + rest) } }
        Hub.carry(rows)
    }

    private fun change(card: Card, path: String, method: String, body: JSONObject?, done: (Boolean) -> Unit) {
        val who = profile?.takeIf(::open) ?: return done(false)
        Hub.tells.execute {
            val ok = runCatching { call(path, who.id, body, method) }.onFailure { Log.w("Harbour", "${card.title}: ${it.message}") }.isSuccess
            Hub.main.post { done(ok); kept.remove(who.id); at = 0; refresh() }
        }
    }

    // Signing in. The person approves a code in the Silo app on their phone.

    /** [at] is the Silo it's for. Nothing else is asked of that one until somebody has signed in there: they may only be trying it. */
    data class Code(val shown: String, val link: String, val device: String, val interval: Int, val until: Long, val at: String)

    fun begin(url: String): Code {
        val at = url.trimEnd('/')
        // Only a Silo has one of these, so anything else at that address is found out before there's a code to approve.
        Net.json("$at/api/v2/system/identity").getString("server_id")
        val o = Net.json("$at/api/v2/auth/device/start", body = JSONObject().put("device_name", "Harbour on ${Build.MODEL}").put("device_platform", "android-tv"))
        // While this TV isn't signed in anywhere it has nothing to send to the wrong place, and then nobody has to type it twice.
        if (!ready) prefs.edit().putString("silo.url", at).apply()
        return Code(o.getString("user_code"), o.optString("verification_uri_complete").ifEmpty { o.optString("verification_uri") }, o.getString("device_code"),
            o.optInt("interval", 3).coerceAtLeast(PAUSE), SystemClock.elapsedRealtime() + o.optLong("expires_in", 600) * 1000, at)
    }

    /** Waits for the approval, for as long as the code lasts and it's [still] wanted, whether or not Silo always answers. Null once signed in, and otherwise why not. */
    fun finish(code: Code, still: () -> Boolean = { true }): String? {
        var refused = 0
        var silent = false
        while (still() && SystemClock.elapsedRealtime() < code.until) {
            Thread.sleep(code.interval * 1000L)
            val o = try { Net.json("${code.at}/api/v2/auth/device/poll", body = JSONObject().put("device_code", code.device)) } catch (e: Exception) {
                Log.w("Harbour", "Signing in to Silo: ${e.message}")
                silent = true
                // While Silo restarts, whatever stands in front of it may say there's no such thing. So it isn't believed at once.
                if (e is HttpFailure && e.code in 400..499 && e.code != 429 && ++refused == REFUSALS) return "Silo turned the code down"
                continue
            }
            refused = 0
            silent = false
            when (o.optString("status")) {
                "pending", "" -> continue
                "approved" -> { settle(code.at, o.getJSONObject("tokens")); return null }
                else -> return "it wasn't approved"
            }
        }
        return if (silent) "Silo stopped answering" else "nobody approved the code in time"
    }

    /** Signed in at [at], which is where everything is asked from now on. */
    private fun settle(at: String, tokens: JSONObject) {
        // Another Silo has never heard of the PINs that this one checked, and may not be able to do the same.
        if (at != base) unlocked.clear()
        tastes.clear(); tasted.clear()
        prefs.edit().putString("silo.url", at).also { e -> prefs.all.keys.filter { it.startsWith("silo.can.") || it.startsWith("silo.likes.") }.forEach(e::remove) }
            .putString("silo.access", tokens.getString("access_token")).putString("silo.refresh", tokens.getString("refresh_token")).commit()
        // It's signed in whatever comes of this, and home goes on asking until it knows who there is.
        runCatching { loadProfiles() }.onFailure { Log.w("Harbour", "Silo profiles: ${it.message}"); Hub.main.post { this.at = 0; peopleAt = 0; refresh() } }
    }

    fun loadProfiles() {
        readProfiles()
        at = 0
        player.warm()
        Hub.main.post { Hub.apps.present(); Hub.live.turned(this); Hub.changed(); refresh() }
    }

    private fun readProfiles() {
        val items = ask("/profiles", null).getJSONArray("items").toString()
        profiles = read(items)
        prefs.edit().putString("silo.profiles", items).apply()
        profile = pick()
    }

    /** Lets another TV of yours sign in to the same account. It gets a sign-in of its own: each one's tokens work only once. */
    fun approve(code: String) {
        val state = ask("/auth/device/approve", null, JSONObject().put("code", code)).optString("status")
        check(state == "approved") { "Silo answered $state" }
    }

    private fun keep(tokens: JSONObject) {
        prefs.edit().putString("silo.access", tokens.getString("access_token")).putString("silo.refresh", tokens.getString("refresh_token")).commit()
    }

    private fun ask(path: String, profileId: String?, body: JSONObject? = null) = call(path, profileId, body)

    /**
     * Somebody whose phone has sent something here, signed in for that and for as long as the phone is about. Whatever has their
     * [proof] is asked for as them, and it's no good with this TV's own sign-in.
     */
    class Guest(val who: Profile, val user: String, val proof: String, @Volatile internal var access: String, @Volatile internal var refresh: String) {
        @Volatile var alive = true
            internal set
        @Volatile var used = SystemClock.elapsedRealtime()
    }
    private val staying = ConcurrentHashMap<String, Guest>()
    val guests: List<Guest> get() = staying.values.toList()
    fun welcome(g: Guest) { staying[g.proof] = g }
    /** On a worker. Signs them out, here and at Silo. */
    fun leave(g: Guest) {
        g.alive = false
        staying -= g.proof
        runCatching { Net.json("$base/api/v2/auth/logout", mapOf("Authorization" to "Bearer ${g.access}"), JSONObject()) }.onFailure { Log.w("Harbour", "Signing a phone's profile out: ${it.message}") }
    }
    private fun renew(g: Guest, stale: String): String = synchronized(g) {
        if (g.access != stale) return g.access
        try {
            val t = Net.json("$base/api/v2/auth/refresh", body = JSONObject().put("refresh_token", g.refresh), once = true)
            g.refresh = t.getString("refresh_token")
            g.access = t.getString("access_token")
        } catch (e: HttpFailure) { if (e.code == 401 || e.code == 403) g.alive = false; throw e }
        g.access
    }

    /** It's one of Silo's own addresses. */
    fun own(url: String) = base.isNotEmpty() && url.startsWith("$base/")

    /** On a worker. [patience] is for what takes Silo longer than anything should, in milliseconds. That's only ever sent once, unless Silo wouldn't hear it. */
    fun call(path: String, profileId: String?, body: JSONObject?, method: String? = null, proof: String? = null, patience: Int = 0): JSONObject =
        said(path, profileId, body, method, proof, patience).let { if (it.isBlank()) JSONObject() else JSONObject(it) }

    /** The same, with its answer just as it is. If that's no, the [HttpFailure] has [why]. */
    fun said(path: String, profileId: String?, body: JSONObject?, method: String? = null, proof: String? = null, patience: Int = 0, why: Boolean = false): String {
        fun once(token: String) = Net.text("$base/api/v2$path", buildMap {
            put("Authorization", "Bearer $token")
            if (profileId != null) { put("X-Profile-Id", profileId); (proof ?: unlocked[profileId])?.let { put("X-Profile-Token", it) } }
            put("X-Silo-Client-Family", "tv")
            put("X-Silo-Device-Id", deviceId())
        }, body, method = method, readTimeout = if (patience > 0) patience else 12_000, why = why, once = patience > 0)
        proof?.let(staying::get)?.let { g -> val t = g.access; return try { once(t) } catch (e: HttpFailure) { if (e.code == 401) once(renew(g, t)) else throw e } }
        val token = prefs.getString("silo.access", "").orEmpty()
        return try { once(token) } catch (e: HttpFailure) { if (e.code == 401) once(renew(token)) else throw e }
    }

    /** Refresh tokens work once, so only one thread may use them at a time, and it's never sent twice without our knowing. */
    @Synchronized private fun renew(stale: String): String {
        val now = prefs.getString("silo.access", "").orEmpty()
        if (now != stale) return now
        try {
            keep(Net.json("$base/api/v2/auth/refresh", body = JSONObject().put("refresh_token", prefs.getString("silo.refresh", "")), once = true))
            turned = 0
        } catch (e: HttpFailure) {
            if (e.code == 401 || e.code == 403) refused()
            throw e
        }
        return prefs.getString("silo.access", "").orEmpty()
    }

    /** Times Silo has turned the sign-in away, and when it last did. Something in between may have said no, or Silo may be starting, and it would be a shame to have to sign in again for that. */
    private var turned = 0
    private var last = 0L
    private fun refused() {
        val now = SystemClock.elapsedRealtime()
        // Everything that's asked for at once is turned away at once, and that's only the one time.
        if (turned > 0 && now - last < APART) return
        last = now
        if (++turned < TURNS) return
        turned = 0
        prefs.edit().remove("silo.refresh").remove("silo.access").apply()
        Hub.main.post { Hub.live.changed() }
    }

    /** Shown on the setup page: how the last film went, or why it didn't play. */
    fun note(text: String) = prefs.edit().putString("silo.last", text).apply()

    @Synchronized internal fun deviceId() = prefs.getString("device", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device", it).apply() }

    companion object {
        /** Silo's names for what it may be able to do, each with an answer of its own about that. */
        private val ABLE = listOf("unavailable-episodes", "ratings", "not-interested")
        /** Goes up with each more there is to ask about, so that a new version asks at once and not half a day later. */
        private const val ASKS = 2
        private const val MIX = "shuffle "
        /** Times in a row that Silo hasn't answered. Once or twice is only the TV waking up before its network. */
        private const val GONE = 3
        /** Seconds between asking whether a code has been approved, at the least. */
        internal var PAUSE = 2
        /** Times that Silo can turn the sign-in away before it's believed, and how long there has to be between them to count, in milliseconds. */
        private const val TURNS = 3
        internal var APART = 20_000L
        /** Times in a row that Silo can say it doesn't know a code, before it's believed. */
        private const val REFUSALS = 10
        /** Rows on a tab, and cards on a row. */
        /** What Silo calls the row of what they're part way through. */
        const val CARRY = "continue_watching"
        /** Silo's own name for one of the home screen's rows, if it's one that has a place of its own there. */
        fun section(row: String) = row.takeIf { it.startsWith("silo:") && it != Hub.CARRY_ON && it != "silo:collections" && !it.startsWith("silo:group:") }?.removePrefix("silo:")
        private const val ROWS = 20
        private const val MOST = 24
        /** Another skin's pictures are most of the screen. */
        private val SIZES get() = "backdrop_width=${if (Skin.chosen.plan == Plan.HARBOUR) Art.W else Art.WIDE}&poster_width=${Art.W}&logo_width=${Art.LOGO_W}"
    }
}

/** An older Silo, asked about something that's news to it. */
private val NEWS = setOf(400, 404, 422)

/** How somebody likes things, by way of [ask]: everything there is to know, or as much of it as this Silo has heard of. */
fun liked(ask: (String) -> JSONObject): JSONObject {
    for (all in Tastes.ASKS.dropLast(1)) try { return ask(all) } catch (e: HttpFailure) { if (e.code !in NEWS) throw e }
    return ask(Tastes.ASKS.last())
}
