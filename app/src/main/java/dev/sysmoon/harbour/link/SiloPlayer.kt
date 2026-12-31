package dev.sysmoon.harbour.link

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Attempt
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Cast
import dev.sysmoon.harbour.core.Actor
import dev.sysmoon.harbour.core.Fame
import dev.sysmoon.harbour.core.Film
import dev.sysmoon.harbour.core.Following
import dev.sysmoon.harbour.core.HeadStart
import dev.sysmoon.harbour.core.Mix
import dev.sysmoon.harbour.core.Nearby
import dev.sysmoon.harbour.core.Cue
import dev.sysmoon.harbour.core.Rewind
import dev.sysmoon.harbour.core.SeasonNames
import dev.sysmoon.harbour.core.SiloCards
import dev.sysmoon.harbour.core.Story
import dev.sysmoon.harbour.core.Tag
import dev.sysmoon.harbour.play.Frames
import dev.sysmoon.harbour.play.PlayerActivity
import dev.sysmoon.harbour.play.Talents
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Playing a film in Harbour itself. This half stays with the home screen, which is signed in to Silo; the
 * player is on its own, so a film that goes wrong can't take the home screen with it, and asks through [Booth].
 */
@OptIn(UnstableApi::class)
class SiloPlayer(private val context: Context, private val silo: SiloLink) {
    /** How many seconds a film goes back after a pause, on this TV. */
    var rewind: Int
        get() = Hub.prefs.getInt("silo.rewind", Rewind.USUAL)
        set(v) { Hub.prefs.edit().putInt("silo.rewind", v).apply() }

    /** How much silence the sound system gets to wake up to before a film and after a pause, in milliseconds. Until they've said, only where the sound leaves by HDMI: a TV's own speakers are never asleep. */
    var lead: Int
        get() = Hub.prefs.getInt("silo.lead", -1).takeIf { it >= 0 } ?: if (context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HDMI }) HeadStart.USUAL else 0
        set(v) { Hub.prefs.edit().putInt("silo.lead", v).apply() }

    private val asked = ConcurrentHashMap<String, FutureTask<JSONObject>>()

    /** Finding out what the TV can do takes a moment, so it's done before anyone wants a film. */
    fun warm() { if (silo.ready) Hub.background("What this TV can play") { Talents.of(context) } }

    /** Where Immich's face matcher is, which can say who's on the screen. Empty for none. */
    var faces: String
        get() = Hub.prefs.getString("faces.url", "").orEmpty()
        set(v) { Hub.prefs.edit().putString("faces.url", v).apply() }

    /** Our key for TMDB, which knows what everyone has been in, here or not. Empty for none. */
    var tmdb: String
        get() = Hub.prefs.getString("tmdb.key", "").orEmpty()
        set(v) { Hub.prefs.edit().putString("tmdb.key", v).apply() }
    /** Never for a child: most of what grown-ups are known for isn't for them. */
    fun fame(who: Profile) = tmdb.isNotEmpty() && !who.child

    /** Whether what was just said comes up when a film is paused, on this TV. */
    var said: Boolean
        get() = Hub.prefs.getBoolean("silo.said", true)
        set(v) { Hub.prefs.edit().putBoolean("silo.said", v).apply() }

    /** Whether there's any of that to have here, for whoever it is. */
    val says get() = silo.profiles.any { silo.can(Story.SAID, it.id) }

    /** What Silo can tell [who] of a story while it's on. Questions are for grown-ups, as nobody knows what they'll ask or what will come back. */
    fun story(who: Profile): Set<String> = Story.ALL.filterTo(HashSet()) { silo.can(it, who.id) && (it != Story.ASK || !who.child) && (it != Story.SAID || said) }

    /** Main thread. Silo is asked at once, while the player is still getting itself on screen. [behind] is where there may be a picture for it to open with, and [file] is the copy to play if they've chosen one. A show that came without saying which episode is next has that looked up. */
    fun open(card: Card, who: Profile, fresh: Boolean, behind: List<File> = emptyList(), file: String = "", mix: Mix? = null, cue: Cue? = null): Intent = opens(card, who, fresh, behind, file, mix, cue).putExtra(PlayerActivity.PHONE, phone(who))

    /** What a phone calls this TV, or empty if this Silo doesn't let phones have anything to do with it. */
    private fun phone(who: Profile) = if (silo.can("remote", who.id)) ThisTv.name else ""

    private fun opens(card: Card, who: Profile, fresh: Boolean, behind: List<File>, file: String, mix: Mix?, cue: Cue?): Intent {
        if (cue != null) return PlayerActivity.of(context, begin(cue.content, who.id, cue.from, file = cue.file, cue = cue), cue.content, who, card.title, card.meta, card.logo, rewind, lead, behind, silo.base, faces, fame(who), story(who)).putExtra(PlayerActivity.CUE, cue.toJson().toString())
        if (mix != null) return PlayerActivity.of(context, begin(mix.id, who.id, 0.0, any = mix.kind, on = true), mix.id, who, card.title, "", card.logo, rewind, lead, behind, silo.base, faces, fame(who), story(who))
        val film = card.target.ifEmpty { checkNotNull(card.silo).id }
        val id = begin(film, who.id, if (fresh) 0.0 else null, file = file, show = card.target.isEmpty())
        return PlayerActivity.of(context, id, film, who, card.title, card.meta, card.logo, rewind, lead, behind, silo.base, faces, fame(who), story(who))
    }

    /** Main thread. What's on a card for the reader. */
    fun open(tag: Tag, who: Profile, behind: List<File>): Intent {
        val c = tag.card
        val id = begin(tag.plays, who.id, null, silo.proof(who.id), show = tag.show && tag.next, any = if (tag.show && !tag.next) tag.type else "")
        return PlayerActivity.of(context, id, tag.plays, who, c?.title.orEmpty(), if (tag.show) "" else c?.meta.orEmpty(), c?.logo.orEmpty(), rewind, lead, behind, silo.base, faces, fame(who), story(who)).putExtra(PlayerActivity.PHONE, phone(who))
    }

    /**
     * Main thread. From a phone nearby, for whoever's profile that's on. [file] is the copy it has open, which is played whatever
     * happens if [exact]. [words] is which of its subtitles, as the library counts them, or less than nothing for none.
     */
    fun open(card: Card, film: String, who: Profile, proof: String?, at: Double?, file: String, exact: Boolean, sound: Int?, words: Int?): Intent {
        val c = Cue("", UUID.randomUUID().toString(), film, file, at ?: 0.0, false, sound, words)
        val id = begin(film, who.id, at, proof, file, cue = c, exact = exact)
        return PlayerActivity.of(context, id, film, who, card.title, card.meta, card.logo, rewind, lead, emptyList(), silo.base, faces, fame(who), story(who)).putExtra(PlayerActivity.PHONE, phone(who)).putExtra(PlayerActivity.CUE, c.toJson().toString())
    }

    /** What is on, or on its way: the film itself, the show it's from, and what was asked for. */
    @Volatile private var playing = emptySet<String>()
    fun has(id: String) = id in playing

    /** On a worker. The film's own lettering and the face of whoever is watching, which the home screen has already. */
    fun look(person: String, logo: String): Pair<File?, File?> = Hub.art.lettering(logo) to silo.profiles.firstOrNull { it.id == person }?.let(Hub.art::faceFile)

    /** Asks for [film] on [person]'s behalf, and gives the name to collect the answer by. [at] null carries on from where they were, and [file] empty is whichever Silo would choose. With [show] it's the next episode of one, and with [any], a "series" or "season", whichever comes up. It goes [on] to the others after that, or it was only the one. */
    fun begin(film: String, person: String, at: Double?, proof: String? = null, file: String = "", show: Boolean = false, any: String = "", on: Boolean = false, cue: Cue? = null, exact: Boolean = cue != null): String {
        // From a phone, Silo has said what this go at it is called.
        val id = cue?.attempt ?: UUID.randomUUID().toString()
        playing = setOf(film)
        val task = FutureTask {
            val drawn = if (any.isEmpty()) null else draw(film, any, person, proof)
            // Only the one was wanted, and nothing waits for this.
            if (drawn != null && !on) Hub.background("Finished choosing") { silo.call("/shuffles/${Uri.encode(drawn.first)}", person, null, "DELETE", proof) }
            val which = drawn?.second?.id ?: if (show) episode(film, person, proof) else film
            if (which.isEmpty()) return@FutureTask JSONObject().put("failed", UNSAID)
            opening(id, which, person, at, proof, file, film, cue, exact).also {
                if (drawn != null && on) it.put("shuffle", drawn.first).put("drawn", drawn.second.id)
                // Out of a whole library it could be anything, so it says what it is.
                if (drawn != null && !Mix(any, film).show) it.put("logo", drawn.second.logo)
            }
        }
        asked.clear()
        asked[id] = task
        Thread(task, "silo film").start()
        return id
    }

    /** On a worker. Waits for what [begin] found out: the film, and how Silo says to play it. Null if this app has been restarted since. */
    fun answer(id: String): JSONObject? = asked[id]?.let { t ->
        runCatching { t.get(40, TimeUnit.SECONDS) }.getOrElse { e -> JSONObject().put("failed", (e.cause ?: e).let { if (it is HttpFailure) "Silo answered ${it.code}" else "Silo isn't answering" }) }
    }

    /** The one of a show to play next. Empty if Silo doesn't say, and then it's for them to choose: the wrong one is worse than none. */
    private fun episode(show: String, person: String, proof: String?): String =
        silo.call("/catalog/items/${Uri.encode(show)}", person, null, proof = proof).optString("play_content_id").takeIf { it != "null" }.orEmpty()

    /** Shuffles a show, and gives what Silo calls that and the one to play first. It doesn't pick the same one twice until they've all been on. */
    private fun draw(show: String, kind: String, person: String, proof: String?): Pair<String, Following.Episode> =
        silo.call("/shuffles?logo_width=${Art.LOGO_W}", person, Mix(kind, show).ask(), proof = proof).let { it.getString("id") to Following.picked(it.getJSONObject("current"), silo.base + "/api/v2") }

    // On a worker, both. Silo says far more about each than would fit through to the player, so only what it shows is sent on.

    fun faces(film: String, person: String, proof: String?): List<Actor> {
        val began = SystemClock.elapsedRealtime()
        return Cast.of(silo.call(Cast.ask(Uri.encode(film)), person, null, proof = proof), silo.base).also { Log.i("Harbour", "Who's in it, ${it.size} of them, after ${SystemClock.elapsedRealtime() - began} ms") }
    }

    fun others(face: String, person: String, proof: String?): List<Card> {
        val began = SystemClock.elapsedRealtime()
        return SiloCards.titles(silo.call(Cast.others(Uri.encode(face)) + "&backdrop_width=${Frames.WIDE}&logo_width=${Art.LOGO_W}", person, null, proof = proof).optJSONArray("items") ?: JSONArray(), silo.base)
            .also { Log.i("Harbour", "What else they're in, ${it.size} of them, after ${SystemClock.elapsedRealtime() - began} ms") }
    }

    /** What [face] is known for, whether it's here or not, and then the rest of what is. Not what's on, which is [film] or an episode of [show]. */
    fun known(face: String, name: String, film: String, show: String, person: String, proof: String?): Fame.Shown {
        val began = SystemClock.elapsedRealtime()
        val file = File(File(context.cacheDir, "known"), MessageDigest.getInstance("SHA-1").digest("${silo.base}|$face|$name".toByteArray()).joinToString("") { "%02x".format(it) })
        // TMDB has its own thread, as it may be slow, and what it says is worth keeping even if nobody waited for it.
        val fame = FutureTask { fame(face, person, proof, file) }
        Thread(fame, "known for").start()
        val here = Fame.library(silo.call(Cast.others(Uri.encode(face), Cast.ALL) + "&poster_width=${Frames.POSTER}&backdrop_width=${Frames.WIDE}&logo_width=${Art.LOGO_W}", person, null, proof = proof).optJSONArray("items") ?: JSONArray(), silo.base)
        val told = SystemClock.elapsedRealtime() - began
        val f = try { fame.get(maxOf(1L, PATIENCE - told), TimeUnit.MILLISECONDS) } catch (e: Exception) { Log.w("Harbour", "What they're known for: ${(e.cause ?: e).let { it.message ?: it.javaClass.simpleName }}"); Fame.NOTHING }
        Log.i("Harbour", "What they're known for, ${f.known.size} of them, after ${SystemClock.elapsedRealtime() - began} ms, and ${here.size} here after $told ms")
        return f.with(here, film, show, Hub.wishes.may(person), LocalDate.now())
    }

    /** TMDB is only told who. Silo knows them by TMDB's number, or by IMDb's. */
    private fun fame(face: String, person: String, proof: String?, file: File): Fame {
        // Nothing of TMDB's may be kept for more than six months, even if it never answers again.
        val age = System.currentTimeMillis() - file.lastModified()
        if (age > OLD) file.delete()
        val kept = { runCatching { Fame.saved(JSONObject(file.readText())) }.getOrNull() }
        if (age < FRESH) kept()?.let { return it }
        return try {
            fun ask(path: String) = tmdb.let { Net.json(Fame.address(path, it), Fame.headers(it)) }
            val who = silo.call("/catalog/people/${Uri.encode(face)}", person, null, proof = proof)
            val id = who.optString("tmdb_id").toIntOrNull() ?: who.optString("imdb_id").takeIf { it.startsWith("nm") }?.let { Fame.found(ask(Fame.find(Uri.encode(it)))) } ?: 0
            check(id > 0) { "Silo doesn't know who that is at TMDB" }
            Fame.of(ask(Fame.ask(id)), LocalDate.now()).also { f ->
                file.parentFile!!.mkdirs()
                file.parentFile!!.listFiles()?.let { all -> all.filter { System.currentTimeMillis() - it.lastModified() > OLD }.plus(all.sortedBy { it.lastModified() }.dropLast(MOST)).forEach { it.delete() } }
                File(file.path + ".part").let { it.writeText(f.toJson().toString()); it.renameTo(file) }
            }
        } catch (e: Exception) { kept() ?: throw e }
    }

    /** Asks for something that isn't here, for whoever is watching. Null if that went well, or why it didn't. */
    fun wish(body: JSONObject, person: String, proof: String?): String? {
        val who = silo.profiles.firstOrNull { it.id == person } ?: return "Nobody is watching"
        return Hub.wishes.ask(body, who, proof)
    }

    private fun opening(id: String, film: String, person: String, at: Double?, proof: String?, file: String, wanted: String, cue: Cue? = null, exact: Boolean = false): JSONObject {
        val began = SystemClock.elapsedRealtime()
        val about = silo.call("/watch/${Uri.encode(film)}", person, null, proof = proof)
        val known = SystemClock.elapsedRealtime()
        Film.choose(about, file)
        val f = Film.of(about) ?: return JSONObject().put("failed", "There's nothing there to play")
        // Unless something else has been asked for since.
        if (asked.containsKey(id)) playing = setOf(wanted, film, f.series)
        // The name of its series, if it has one, while Silo works out how to play it.
        val names = FutureTask { silo.names(f.series, f.title, person, proof) }
        if (f.series.isNotEmpty()) Thread(names, "series names").start()
        val skills = Talents.of(context)
        fun start(home: String) = silo.call("/playback/start", person, skills.join(Attempt(id, home, person) { UUID.randomUUID().toString() }.start(f.file, at ?: Film.again(about), cue?.sound, exact)), proof = proof)
        var home = Hub.prefs.getString("silo.home", null) ?: home(person, proof)
        val answer = try { start(home) } catch (e: HttpFailure) {
            // The server was set up afresh since it was last asked who it was.
            if (e.code != 409) throw e
            home = home(person, proof)
            start(home)
        }
        Log.i("Harbour", "Silo told us about the film in ${known - began} ms, and how to play it in ${SystemClock.elapsedRealtime() - known} ms")
        // Nobody waits for it: next time it will be known.
        val called = if (f.series.isEmpty()) emptyMap() else runCatching { names.get(150, TimeUnit.MILLISECONDS) }.getOrDefault(silo.names(f.series))
        if (called.isNotEmpty()) about.put("season_names", SeasonNames.json(called))
        return JSONObject().put("attempt", id).put("film", Film.slim(about)).put("answer", answer).put("base", silo.base + "/api/v2").put("home", home).put("person", person).put("proof", proof ?: silo.proof(person)).also { o ->
            // From a phone nearby, they're counted some other way.
            val at = cue?.takeIf { it.id.isEmpty() }?.words ?: return@also
            val v = about.optJSONArray("versions")
            o.put("words", if (at < 0) -1 else (0 until (v?.length() ?: 0)).map { v!!.getJSONObject(it) }.firstOrNull { it.optString("file_id") == f.file }?.let { Nearby.words(it, at) } ?: -2)
        }
    }

    internal fun home(person: String, proof: String?) = silo.call("/playback/capabilities", person, null, proof = proof).getString("installation_id").also { Hub.prefs.edit().putString("silo.home", it).apply() }

    /** On a worker. Asks Silo something for the player, which has no keys of its own. [able] adds what this TV can do. */
    fun ask(path: String, method: String, body: JSONObject?, person: String, proof: String?, able: Boolean, patience: Int = 0): JSONObject =
        silo.call(path, person, body?.let { if (able) Talents.of(context).join(it) else it }, method, proof, patience)

    /** The film is off the screen. [body] tells Silo where they got to, and the rows change to match. */
    fun over(session: String, body: JSONObject?, person: String, proof: String?, note: String) {
        Thread({
            if (session.isNotEmpty() && body != null) runCatching { silo.call("/playback/${Uri.encode(session)}", person, body, "DELETE", proof) }.onFailure { Log.w("Harbour", "Stopping the film: ${it.message}") }
            Hub.main.post { silo.freshen() }
        }, "silo stop").start()
        if (note.isNotEmpty()) Hub.main.post { silo.note(note) }
    }

    /** The player has gone from the screen, and not just on to another film. If that was for somewhere other than home, coming home later is coming home. */
    fun left() { playing = emptySet(); Hub.main.post { if (Hub.onHome == null) Hub.askWho = true } }

    private companion object {
        const val UNSAID = "Silo hasn't said which episode is next, so choose one"
        /** How long TMDB has to answer, with somebody waiting for it. */
        const val PATIENCE = 4_000L
        /** A box's own way out, and a TV's to a soundbar. */
        val HDMI = setOf(AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC)
        const val DAY = 24 * 60 * 60_000L
        const val FRESH = 30 * DAY
        const val OLD = 170 * DAY
        const val MOST = 300
    }
}
