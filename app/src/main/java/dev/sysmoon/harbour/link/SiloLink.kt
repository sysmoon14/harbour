package dev.sysmoon.harbour.link

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.About
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Cast
import dev.sysmoon.harbour.core.CastFilm
import dev.sysmoon.harbour.core.CastRefused
import dev.sysmoon.harbour.core.CastSender
import dev.sysmoon.harbour.core.CastSocket
import dev.sysmoon.harbour.core.Choices
import dev.sysmoon.harbour.core.Episode
import dev.sysmoon.harbour.core.Letter
import dev.sysmoon.harbour.core.Library
import dev.sysmoon.harbour.core.Order
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Series
import dev.sysmoon.harbour.core.Sift
import dev.sysmoon.harbour.core.SiloCards
import dev.sysmoon.harbour.core.SiloHandoff
import dev.sysmoon.harbour.core.SiloLibrary
import dev.sysmoon.harbour.core.Source
import dev.sysmoon.harbour.core.Stock
import dev.sysmoon.harbour.core.Titles
import dev.sysmoon.harbour.core.Wing
import dev.sysmoon.harbour.play.Frames
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** [avatar] names the picture and stays the same; [picture] is where to fetch it, signed and short-lived. */
data class Profile(val id: String, val name: String, val pin: Boolean, val avatar: String = "", val picture: String = "", val child: Boolean = false, val main: Boolean = false) {
    /** Some people have an emoji instead of a picture. */
    val emoji: String get() = if (picture.isEmpty() && avatar.isNotEmpty() && avatar.length <= 12 && avatar.none { it.code < 128 }) avatar else ""
    val initials: String get() = name.split(' ').filter { it.firstOrNull()?.isLetter() == true }.map { it[0].uppercaseChar() }.let { listOfNotNull(it.firstOrNull(), it.drop(1).lastOrNull()) }.joinToString("")

    // The signature changes every time it is read, and isn't a change to the person.
    override fun equals(other: Any?) = other is Profile && other.id == id && other.name == name && other.pin == pin && other.avatar == avatar && other.child == child
    override fun hashCode() = id.hashCode()
}

/** Silo's server for the rows, and Silo on this TV for playing. */
class SiloLink(private val context: Context) {
    private val prefs get() = Hub.prefs
    val base get() = prefs.getString("silo.url", "").orEmpty()
    /** Films played in Harbour itself rather than in Silo. */
    val player = SiloPlayer(context, this)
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

    /** Whether what was fetched for [who] may go on screen now. They may have gone, or been given a PIN, since it was asked for. */
    private fun showing(who: Profile) = profile?.id == who.id && !locked

    /** Each person's rows, so changing who's watching never shows someone else's. */
    private class Rows(val carry: List<Row>, val library: List<Row>)
    private val kept = HashMap<String, Rows>()
    private var at = 0L
    private var peopleAt = 0L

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

    /** Checks a PIN with Silo, then chooses them if that is [still] wanted. [answer] gets what went wrong, or null. */
    fun unlock(who: Profile, pin: String, still: () -> Boolean, answer: (String?) -> Unit) = Hub.quick.execute {
        var proof: String? = null
        val wrong = try {
            val o = call("/profiles/${Uri.encode(who.id)}/verify-pin", null, JSONObject().put("pin", pin))
            if (o.optBoolean("valid")) { proof = o.optString("profile_token"); null } else "That isn't the PIN"
        } catch (e: HttpFailure) {
            if (e.code == 429) "Too many tries. Wait a few minutes." else "Silo couldn't check it"
        } catch (e: Exception) { "Silo isn't answering" }
        Hub.main.post {
            if (!still()) return@post
            proof?.let { unlocked[who.id] = it; choose(who.id) }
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
        val rows = who?.let { kept[it.id] }
        Hub.lay(Hub.CARRY_ON, rows?.carry.orEmpty(), save = null)
        Hub.lay(Hub.LIBRARY, rows?.library.orEmpty(), save = null)
        Hub.apps.present()
        Hub.live.tick()
        Hub.changed()
        if (who != null && rows == null) restore()
    }

    fun restore() {
        val who = profile?.takeIf(::open) ?: return
        for (tab in intArrayOf(Hub.CARRY_ON, Hub.LIBRARY)) Hub.restore(tab, file(who.id, tab)) { showing(who) && who.id !in kept }
    }

    private fun file(who: String, tab: Int) = "silo-${Integer.toHexString(who.hashCode())}-${who.filter(Char::isLetterOrDigit).take(24)}-$tab.json"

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
                if (!waiting) { waiting = true; Hub.main.postDelayed(again, 3_000L shl misses++.coerceAtMost(4)) }
            } else if (misses > 0) { misses = 0; Hub.art.retryFailed(); Hub.changed() }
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
                    if (locked || hidden || profile?.id != before?.id) { at = 0; present(); refresh() } else Hub.changed()
                }
            }
        }
        val who = profile?.takeIf(::open) ?: return
        ask("Silo rows") {
            // An older Silo doesn't take a limit.
            val sections = SiloCards.sections(try { ask("/home/sections?item_limit=$MOST&$SIZES", who.id) } catch (e: HttpFailure) { if (e.code in 400..499 && e.code != 401 && e.code != 403) ask("/home/sections?$SIZES", who.id) else throw e })
            fun full(s: SiloCards.Section) = if (!s.unsent) s else runCatching { SiloCards.section(ask("/home/sections/${Uri.encode(s.id)}/items?$SIZES", who.id)).let { s.copy(items = it.items, collections = it.collections) } }.getOrDefault(s)
            val (carry, rest) = sections.partition { it.carryOn }
            val rows = Rows(
                carry.flatMap { SiloCards.cards(full(it), base) }.distinctBy { it.id }.let { if (it.isEmpty()) emptyList() else listOf(Row("silo:carry", "", it)) },
                // A child's screen has no way into the library, so nothing on it says there's more.
                rest.take(ROWS).map(::full).mapNotNull { s -> SiloCards.shelf(s, base, MOST)?.let { r -> if (who.child || s.total <= s.items.length() || s.items.length() == 0) r else r.copy(cards = r.cards + Library.more(s.id, "%,d titles".format(Locale.UK, s.total))) } })
            Hub.main.post {
                kept[who.id] = rows
                if (!showing(who)) return@post
                Hub.lay(Hub.CARRY_ON, rows.carry, file(who.id, Hub.CARRY_ON))
                Hub.lay(Hub.LIBRARY, rows.library, file(who.id, Hub.LIBRARY))
                survey(who)
            }
        }
    }

    /** Main thread. Titles matching [text] that the person watching may see. Null means Silo didn't answer. */
    fun find(text: String, found: (List<Card>?) -> Unit) = titles("q=${Uri.encode(text)}&type=video&skip_total=true&limit=30", found)

    /** What is in a collection. */
    fun inside(card: Card, found: (List<Card>?) -> Unit) = titles(card.target + "&limit=100", found)

    private fun titles(query: String, found: (List<Card>?) -> Unit) {
        val who = profile?.takeIf { ready && open(it) } ?: return found(emptyList())
        Hub.quick.execute {
            val cards = runCatching { SiloCards.titles(ask("/catalog?$query&$SIZES", who.id).optJSONArray("items") ?: JSONArray(), base) }
                .onFailure { Log.w("Harbour", "Silo titles: ${it.message}") }.getOrNull()
            // Whoever is watching now may not be allowed what the last person was.
            Hub.main.post { if (showing(who)) found(cards) }
        }
    }

    /** Everything Silo has, for going through: see [Library]. */
    val stock = object : Stock {
        private val sizes = "poster_width=${Art.POSTER_W}&backdrop_width=${Art.W}&logo_width=${Art.LOGO_W}"
        override fun titles(ask: JSONObject, got: (Titles?) -> Unit) = tell("/catalog/query?$sizes", got, ask) { SiloLibrary.titles(it, base) }
        override fun letters(ask: JSONObject, got: (List<Letter>?) -> Unit) = tell("/catalog/letters", got, ask) { SiloLibrary.letters(it) }
        override fun choices(query: Map<String, String>, got: (Choices?) -> Unit) = profile.let { who ->
            tell("/catalog/filters?skip_technical=true&" + query.entries.joinToString("&") { "${it.key}=${Uri.encode(it.value)}" }, got) { o ->
                SiloLibrary.choices(o, runCatching { call("/catalog/query", who?.id, SiloLibrary.oldest(query)) }.getOrDefault(JSONObject()))
            }
        }
        override fun collections(got: (List<Row>?) -> Unit) = profile.let { who -> tell("/user/libraries", got) { gather(it, who?.id) } }
    }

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

    fun about(id: String, got: (About?) -> Unit) = tell("/catalog/items/${Uri.encode(id)}?photo_width=${Cast.WIDE}&still_width=${Frames.WIDE}&backdrop_width=${Art.WIDE}&logo_width=${Art.LOGO_W}", got) { About.of(it, base) }
    fun episode(id: String, got: (Episode?) -> Unit) = tell("/catalog/items/${Uri.encode(id)}?still_width=${Frames.WIDE}", got) { Episode.of(it, base) }
    fun series(show: String, got: (List<Series>?) -> Unit) = tell("/catalog/series/${Uri.encode(show)}/seasons", got) { Series.list(it) }
    fun episodes(show: String, series: Int, got: (List<Episode>?) -> Unit) = tell("/catalog/series/${Uri.encode(show)}/seasons/$series/episodes?still_width=${Frames.WIDE}", got) { Episode.list(it, base) }
    fun alike(id: String, got: (List<Card>?) -> Unit) = tell("/recommendations/similar/${Uri.encode(id)}?limit=20&backdrop_width=${Frames.WIDE}&poster_width=${Frames.WIDE}&logo_width=${Art.LOGO_W}", got) { o ->
        SiloCards.titles(o.optJSONArray("items") ?: JSONArray(), base).filter { it.silo?.id != id }.distinctBy { it.id }
    }

    /** On a worker. The card for one title, or null if it isn't there for [who] to see. */
    fun title(id: String, who: String): Card? = try {
        val o = call("/catalog/items/${Uri.encode(id)}?$SIZES", who, null)
        About.of(o, base).card().let { if (it.art.isEmpty()) it.copy(art = SiloCards.address(base, o.optString("poster_url"))) else it }
    } catch (e: HttpFailure) { if (e.code in setOf(400, 403, 404)) null else throw e }

    private fun <T> tell(path: String, got: (T?) -> Unit, body: JSONObject? = null, read: (JSONObject) -> T?) {
        val who = profile?.takeIf { ready && open(it) } ?: return got(null)
        Hub.pages.execute {
            val said = runCatching { read(call(path, who.id, body)) }.onFailure { Log.w("Harbour", "About a title: ${it.message}") }.getOrNull()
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

    /** Takes a title off Carry on, until it is played again. */
    fun drop(card: Card, done: (Boolean) -> Unit) {
        val f = checkNotNull(card.silo)
        val next = f.from == "next_up"
        change(card, "/home/dismissals/${if (next) "next_up" else "continue_watching"}/${Uri.encode(f.id)}", "PUT",
            if (next) JSONObject().put("series_id", f.series) else JSONObject().put("progress_updated_at", f.stamp), done)
        // Gone at once; it comes back with the next rows if Silo didn't agree.
        Hub.lay(Hub.CARRY_ON, Hub.shelves[Hub.CARRY_ON].map { r -> r.copy(cards = r.cards.filter { it.id != card.id }) }.filter { it.cards.isNotEmpty() }, save = null)
    }

    /** What has just been sent off to play goes to the front of Carry on, which is where Silo is about to put it. */
    fun started(card: Card) {
        val show = card.silo?.series.orEmpty()
        val rows = Hub.shelves[Hub.CARRY_ON].map { r -> r.cards.partition { it.id == card.id || show.isNotEmpty() && it.silo?.series == show }.let { (it, rest) -> r.copy(cards = it + rest) } }
        Hub.lay(Hub.CARRY_ON, rows, save = null)
    }

    private fun change(card: Card, path: String, method: String, body: JSONObject?, done: (Boolean) -> Unit) {
        val who = profile?.takeIf(::open) ?: return done(false)
        Hub.quick.execute {
            val ok = runCatching { call(path, who.id, body, method) }.onFailure { Log.w("Harbour", "${card.title}: ${it.message}") }.isSuccess
            Hub.main.post { done(ok); kept.remove(who.id); at = 0; refresh() }
        }
    }

    // Signing in. The person approves a code in the Silo app on their phone.

    data class Code(val shown: String, val link: String, val device: String, val interval: Int, val until: Long)

    fun begin(url: String): Code {
        val base = url.trimEnd('/')
        val identity = Net.json("$base/api/v2/system/identity").getString("server_id")
        prefs.edit().putString("silo.url", base).putString("silo.identity", identity).apply()
        val o = Net.json("$base/api/v2/auth/device/start", body = JSONObject().put("device_name", "Harbour on ${Build.MODEL}").put("device_platform", "android-tv"))
        return Code(o.getString("user_code"), o.optString("verification_uri_complete").ifEmpty { o.optString("verification_uri") }, o.getString("device_code"),
            o.optInt("interval", 3).coerceAtLeast(2), SystemClock.elapsedRealtime() + o.optLong("expires_in", 600) * 1000)
    }

    /** Waits for the approval. True once signed in. */
    fun finish(code: Code): Boolean {
        while (SystemClock.elapsedRealtime() < code.until) {
            Thread.sleep(code.interval * 1000L)
            val o = Net.json("$base/api/v2/auth/device/poll", body = JSONObject().put("device_code", code.device))
            when (o.getString("status")) {
                "pending" -> continue
                "approved" -> {
                    keep(o.getJSONObject("tokens"))
                    loadProfiles()
                    return true
                }
                else -> return false
            }
        }
        return false
    }

    fun loadProfiles() {
        readProfiles()
        at = 0
        Hub.main.post { Hub.apps.present(); Hub.changed(); refresh() }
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

    /** On a worker. */
    fun call(path: String, profileId: String?, body: JSONObject?, method: String? = null, proof: String? = null): JSONObject {
        fun once(token: String) = Net.json("$base/api/v2$path", buildMap {
            put("Authorization", "Bearer $token")
            if (profileId != null) { put("X-Profile-Id", profileId); (proof ?: unlocked[profileId])?.let { put("X-Profile-Token", it) } }
            put("X-Silo-Client-Family", "tv")
            put("X-Silo-Device-Id", deviceId())
        }, body, method)
        val token = prefs.getString("silo.access", "").orEmpty()
        return try { once(token) } catch (e: HttpFailure) { if (e.code == 401) once(renew(token)) else throw e }
    }

    /** Refresh tokens work once, so only one thread may use them at a time. */
    @Synchronized private fun renew(stale: String): String {
        val now = prefs.getString("silo.access", "").orEmpty()
        if (now != stale) return now
        try {
            keep(Net.json("$base/api/v2/auth/refresh", body = JSONObject().put("refresh_token", prefs.getString("silo.refresh", ""))))
        } catch (e: HttpFailure) {
            if (e.code == 401 || e.code == 403) prefs.edit().remove("silo.refresh").remove("silo.access").apply()
            throw e
        }
        return prefs.getString("silo.access", "").orEmpty()
    }

    // Playing.

    /** Counts the films chosen, so one that is slow to start knows when it's no longer wanted. */
    @Volatile private var attempt = 0
    /** Back on the home screen: whatever was still on its way to Silo isn't wanted. */
    fun cameHome() { attempt++ }

    /**
     * Opens Silo, then plays [card] on [who]'s profile from the exact position.
     * If that fails, Silo's ordinary link still plays it on the TV's own profile.
     */
    fun play(card: Card, who: Profile): Boolean {
        val mine = ++attempt
        val app = context.packageManager.run { getLeanbackLaunchIntentForPackage(PACKAGE) ?: getLaunchIntentForPackage(PACKAGE) }
        if (app == null) return false
        context.startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // Silo listens only once a profile is open, so a long wait usually means it is asking for one.
        val asking = Runnable {
            if (mine != attempt) return@Runnable
            val told = prefs.getInt("silo.told", 0)
            if (told < 3) {
                prefs.edit().putInt("silo.told", told + 1).apply()
                Toast.makeText(context, "Is Silo asking who's watching? Set Profile Selection to Automatic in Silo's settings and Harbour will choose for you.", Toast.LENGTH_LONG).show()
            }
        }
        if (open(who)) Hub.main.postDelayed(asking, 9_000)
        Thread({
            var handoff: SiloHandoff? = null
            try {
                if (!open(who)) throw CastRefused("${who.name} has a PIN")
                val port = receiver() ?: throw CastRefused("Silo didn't answer. If it asked who's watching, set Profile Selection to Automatic in its settings")
                Hub.main.removeCallbacks(asking)
                if (mine != attempt) return@Thread
                CastSocket.open(port.first, port.second).use { socket ->
                    SiloHandoff(socket.link, CastSender(deviceId(), "Harbour", base, prefs.getString("silo.identity", "").orEmpty())) { code ->
                        // The last moment to change your mind: once this is approved, Silo plays.
                        if (mine != attempt) throw CastRefused("It isn't wanted any more")
                        ask("/auth/device/approve-handoff", who.id, JSONObject().put("code", code))
                    }.also { handoff = it }.play(CastFilm(card.target, card.title, card.position, who.id, who.name))
                }
                note("Played on ${who.name}'s profile")
            } catch (e: Exception) {
                if (handoff?.launched == true) { note("Sent to ${who.name}'s profile, but Silo didn't confirm it"); return@Thread }
                Hub.main.removeCallbacks(asking)
                // Given up on, or something else chosen since: it mustn't jump out over that.
                if (mine != attempt) return@Thread
                Log.w("Harbour", "Hand-off failed, using Silo's link", e)
                note("Used Silo's plain link: ${e.message}")
                val link = Intent(Intent.ACTION_VIEW, Uri.parse("silo://play/" + Uri.encode(card.target))).setPackage(PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                Hub.main.post { if (mine == attempt) runCatching { context.startActivity(link) } }
            }
        }, "handoff").start()
        return true
    }

    /** Shown on the setup page, so a failed hand-off can be explained later. */
    fun note(text: String) = prefs.edit().putString("silo.last", text).apply()

    @Synchronized private fun deviceId() = prefs.getString("device", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device", it).apply() }

    /** Silo's remote control port on this TV. It only listens while Silo is on screen, so this waits for it. */
    private fun receiver(): Pair<String, Int>? {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val mine = NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.toSet()
        val found = CountDownLatch(1)
        var hit: Pair<String, Int>? = null
        val queue = ArrayDeque<NsdServiceInfo>()
        var busy = false
        val lock = Any()

        // Android resolves one service at a time.
        fun next() {
            val info = synchronized(lock) { if (busy) null else queue.removeFirstOrNull()?.also { busy = true } } ?: return
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onServiceResolved(r: NsdServiceInfo) {
                    val host: InetAddress? = r.host
                    if (host != null && (host.isLoopbackAddress || host in mine)) { hit = host.hostAddress.orEmpty() to r.port; found.countDown() }
                    done()
                }
                override fun onResolveFailed(s: NsdServiceInfo, code: Int) = done()
                private fun done() { synchronized(lock) { busy = false }; if (found.count > 0) next() }
            })
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) { synchronized(lock) { queue += info }; next() }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) = found.countDown()
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        }
        nsd.discoverServices("_silocast._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        found.await(15, TimeUnit.SECONDS)
        runCatching { nsd.stopServiceDiscovery(listener) }
        return hit
    }

    /** A title's own page in Silo. */
    fun page(card: Card): Intent = Intent(Intent.ACTION_VIEW, Uri.parse("silo://item/" + Uri.encode(checkNotNull(card.silo).id))).setPackage(PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    companion object {
        const val PACKAGE = "org.siloserver.silo"
        /** Rows on a tab, and cards on a row. */
        private const val ROWS = 20
        private const val MOST = 24
        private val SIZES = "backdrop_width=${Art.W}&poster_width=${Art.W}&logo_width=${Art.LOGO_W}"
    }
}
