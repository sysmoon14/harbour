package dev.sysmoon.harbour.link

import android.app.ActivityManager
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.bg.Screensaver
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Dawn
import dev.sysmoon.harbour.core.House
import dev.sysmoon.harbour.core.HouseStates
import dev.sysmoon.harbour.core.Notice
import dev.sysmoon.harbour.core.Reader
import dev.sysmoon.harbour.core.SiloCards
import dev.sysmoon.harbour.core.Tag
import dev.sysmoon.harbour.game.Line
import dev.sysmoon.harbour.play.PlayerActivity
import org.json.JSONArray
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Cards for a reader by the TV. Home Assistant hears the reader and says so over the line that is already open, and what's
 * on the card plays here: nobody has to find the remote, or say who's watching.
 */
class TagLink {
    @Volatile var all: List<Tag> = runCatching { Tag.list(Hub.prefs.getString("cards", "").orEmpty()) }.getOrDefault(emptyList())
        private set
    /** There's a reader by this TV, for cards to play on it. */
    val on get() = Hub.prefs.getBoolean("cards.on", false)
    /** Home Assistant's name for this TV's own reader: the one its cards are put on with. Another room's is none of its business. */
    val reader get() = Hub.prefs.getString("cards.reader", "").orEmpty()
    /** While this is on in Home Assistant, somebody is busy with the TV and cards don't play over what they're doing. */
    val unless get() = Hub.prefs.getString("cards.unless", "").orEmpty()
    /** How long this TV's screen takes to light, in seconds. A card that turned it on waits for that. */
    val wait get() = Hub.prefs.getInt("cards.wait", Dawn.USUAL)
    @Volatile private var busy = false

    /** Whose profile cards play on. Nobody is there to enter a PIN, so never someone who has one. */
    val who: Profile? get() = Hub.silo.profiles.filter { !it.pin }.let { open ->
        open.firstOrNull { it.id == Hub.prefs.getString("cards.who", "") } ?: open.firstOrNull { it.child } ?: open.firstOrNull { it.id == Hub.silo.profile?.id } ?: open.firstOrNull()
    }

    /** Something can be put on a card here: there's a reader, and Home Assistant is there to hear it. Main thread. */
    val able get() = on && heard
    private var heard = false

    /** A card is being given something to play: the next one tapped is for that. Says whether it was wanted. Main thread. */
    @Volatile var waiting: ((id: String, reader: String) -> Boolean)? = null
    /** The card last put on, and when. They'll want to see it work. */
    @Volatile private var taught = "" to 0L

    // What Home Assistant says. On its own thread.

    private val rule = Reader()
    /** [late] is how long after that Home Assistant said so. It goes by its own clock for both, so this TV's doesn't matter. */
    private class Read(val entity: String, val id: String, val reader: String, val at: Long, val late: Long) {
        /** A card carried from one room to the next is another tap. */
        val where get() = "$reader $id"
    }

    private fun read(states: HouseStates, entity: String): Read? = states[entity]?.let { s ->
        val a = s.getJSONObject("attributes")
        val by = a.optString("last_scanned_by_device_id").takeIf { it != "null" }.orEmpty()
        Reader.time(s.optString("state"))?.let { Read(entity, a.optString("tag_id"), by, it, (s.optDouble("at", 0.0) * 1_000).toLong() - it) }?.takeIf { it.id.isNotEmpty() }
    }

    /** [name] is what Home Assistant calls whatever they're busy with. */
    fun busy(state: String?, name: String = "") { busy = state == "on"; with = name }
    @Volatile private var with = ""
    /** Cards that came to nothing because of that, and when. Trying one again needs only a moment off the reader. */
    private val held = ConcurrentHashMap<String, Long>()

    /** Cards that have just been read. */
    fun read(states: HouseStates, changed: Set<String>) {
        val at = SystemClock.elapsedRealtime()
        for (r in changed.mapNotNull { read(states, it) }) {
            val off = rule.off(r.where, r.at) ?: Long.MAX_VALUE
            // Home Assistant is only now getting round to its cards, as it does when it has just started. This is when it was last tapped.
            if (r.late > Reader.RECENT) continue
            val soon = waiting != null || r.id == taught.first && at - taught.second < 60_000
            val again = !soon && off <= Reader.AWAY && held[r.id]?.let { at - it < 60_000 } == true
            if (off > if (soon || again) Reader.LIFTED else Reader.AWAY) Hub.main.post { tapped(r.id, r.reader, at, again = again) }
        }
    }

    /** The line has just opened, and these are all the cards there are. One may have been tapped before anyone was here to hear it, most likely to turn the TV on. */
    fun opened(states: HouseStates, cards: Set<String>, history: (path: String) -> String) {
        val now = System.currentTimeMillis()
        val recent = cards.mapNotNull { read(states, it) }.filter { rule.missed(it.where, it.at, now) }
        Hub.main.post { heard = true }
        if (recent.isEmpty() || !on) return
        val at = SystemClock.elapsedRealtime()
        // On the side: the line has other things to say meanwhile.
        Thread({
            val put = recent.mapNotNull { r -> before(r, now, history)?.let { Reader.put(it + r.at, System.currentTimeMillis()) }?.let { r to it } }
            // The last one put down is the one they want.
            put.maxByOrNull { it.second }?.let { (r, _) -> Hub.main.post { tapped(r.id, r.reader, at, woke = true) } }
        }, "cards").start()
    }

    /** Every time a card was read in the last minute. None if Home Assistant keeps no history of it, and null if it can't be asked: then it could have been there all day. */
    private fun before(r: Read, now: Long, history: (String) -> String): List<Long>? {
        val path = "/api/history/period/${Instant.ofEpochMilli(now - Reader.LOOK)}?filter_entity_id=${r.entity}&end_time=${Instant.ofEpochMilli(now + Reader.LOOK)}&minimal_response&no_attributes"
        repeat(3) { n ->
            try { return Reader.history(history(path)) } catch (e: Exception) {
                if (e is HttpFailure && e.code in 400..499) return emptyList()
                Log.w("Harbour", "When a card was put down: ${e.message}")
                Thread.sleep(400L * (n + 1))
            }
        }
        return null
    }

    // What a tap does. On the main thread.

    /** A tap that came as the TV was going off, for when it's back on: Home Assistant is about to wake it. */
    private var pending: Pair<Tag, Long>? = null
    private var wokeAt = 0L

    /** The TV has come on. */
    fun woke() {
        wokeAt = SystemClock.elapsedRealtime()
        val (tag, at) = pending ?: return
        pending = null
        if (wokeAt - at < Reader.RECENT) play(tag, at, first = true)
    }

    /**
     * [heard] is when, by this TV's own clock, and [woke] if that was before the TV was up and listening. [again] is another go so
     * soon after one that came to nothing that it could be the card lying there, so there's no sense in telling them twice.
     */
    private fun tapped(id: String, by: String, heard: Long, woke: Boolean = false, again: Boolean = false) {
        if (waiting?.invoke(id, by) == true) return
        if (!on || reader.isNotEmpty() && by != reader) return
        val tag = all.firstOrNull { it.id == id }
        if (!Hub.app.getSystemService(PowerManager::class.java).isInteractive) { pending = tag?.let { it to heard }; return }
        // If a tap is what turned the TV on, nobody was busy with it. Nor are they if what's on it is Harbour, whatever has been left running.
        val first = woke && heard - wokeAt < Reader.RECENT
        if ((busy || Line.playing) && !first && !here()) {
            Log.i("Harbour", "A card didn't play: the TV is in use")
            if (again) return
            held[id] = heard
            return Hub.say(Notice("That card didn't play", "${if (Line.playing) "Somebody is in a game" else if (with.isEmpty()) "The TV is in use" else "Home Assistant says $with is on"}. Open Harbour, then tap it again.", "card", icon = "info"))
        }
        held.clear()
        if (tag == null) return if (reader.isEmpty()) Unit else Hub.say(Notice("Nothing on this card yet", "Open a film or show, then its three dots, then Put it on a card.", "card", icon = "info"))
        play(tag, heard, first)
    }

    /** [first] if this is what the TV was turned on for. */
    private fun play(tag: Tag, heard: Long, first: Boolean) {
        val who = who ?: return Hub.say(Notice("That card can't play yet", "Sign in to Silo first, in Harbour's settings.", "card", icon = "info"))
        if (!Hub.silo.ready) return
        if (playing(tag)) return Unit.also { Log.i("Harbour", "A card for what's already on") }
        // Coming back to the home screen from here is carrying on only if it was up already, and theirs.
        if (Hub.onHome != null && !Hub.askWho && !Hub.silo.locked && Hub.silo.profile?.id == who.id) Hub.errand = true else Hub.askWho = true
        val began = SystemClock.elapsedRealtime()
        // A screensaver would stay on top of it.
        @Suppress("DEPRECATION") runCatching { Hub.app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "harbour:card").acquire(1_000) }
        runCatching { Hub.app.startActivity(Hub.silo.player.open(tag, who, listOf(picture(tag))).putExtra(PlayerActivity.ALONE, first).apply { if (wokeAt > 0 && wait > 0) putExtra(PlayerActivity.LIT, wokeAt + wait * 1_000L) }) }
            .onFailure { Log.w("Harbour", "A card couldn't open its film", it) }
        Log.i("Harbour", "A card opened its film ${SystemClock.elapsedRealtime() - heard} ms after it was heard of, ${SystemClock.elapsedRealtime() - began} of them here")
    }

    /** What's on it is on already. The player says when it goes, unless it fell over, so whether it's there counts too. */
    private fun playing(tag: Tag): Boolean = Hub.silo.player.has(tag.plays) && watching()

    /** Something is playing in Harbour, or paused, and it's what's on the screen. */
    private fun watching(): Boolean = Hub.app.getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty()
        .any { it.processName.endsWith(":player") && it.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE }

    /** Harbour is what's on the screen: its home screen, its screensaver, or something playing in it. */
    private fun here(): Boolean = Hub.onHome != null || Screensaver.up || watching()

    // Changing them. On the main thread.

    /** Puts something on a card, in place of whatever was on it, and says what that was. */
    fun put(tag: Tag, by: String): Tag? {
        val had = all.firstOrNull { it.id == tag.id }
        // Whoever it is stands in front of this TV, so that reader is its own.
        if (by.isNotEmpty()) Hub.prefs.edit().putString("cards.reader", by).apply()
        taught = tag.id to SystemClock.elapsedRealtime()
        filled = 0
        keep(all.filter { it.id != tag.id } + tag.copy(card = tag.card?.copy(position = 0.0, progress = -1f)))
        return had
    }

    /** Everything at once, for set-up. Null leaves a thing as it is. */
    fun change(cards: List<Tag>? = null, on: Boolean? = null, who: String? = null, unless: String? = null, reader: String? = null, wait: Int? = null) {
        val e = Hub.prefs.edit()
        on?.let { e.putBoolean("cards.on", it) }
        who?.let { id -> if (Hub.silo.profiles.any { it.id == id && !it.pin }) e.putString("cards.who", id) }
        unless?.let { if (it.isEmpty() || House.ENTITY.matches(it)) e.putString("cards.unless", it) }
        reader?.let { e.putString("cards.reader", it) }
        wait?.takeIf { it in Dawn.ALL }?.let { e.putInt("cards.wait", it) }
        e.apply()
        busy = false
        filled = 0
        keep(cards ?: all)
        // There may be something else to ask it for.
        Hub.house.restart()
    }

    private fun keep(next: List<Tag>) {
        // What Silo said about a title is still so, whichever card it's on.
        val known = all.mapNotNull { it.card }.associateBy { it.id }
        all = next.map { t -> if (t.card != null) t else t.copy(card = known["silo:" + t.plays]) }
        save()
        fill()
        Hub.changed()
    }

    private fun save() = Hub.prefs.edit().putString("cards", Tag.json(all)).apply()

    // Having each one's name, lettering and picture here before it's tapped, so all three are up at once.

    private val dir get() = File(Hub.app.filesDir, "cards")
    private fun picture(tag: Tag) = File(dir, MessageDigest.getInstance("SHA-1").digest(tag.plays.toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg")
    private var filled = 0L

    /** Fetches what is missing. Cheap when nothing is, so it's asked each time home comes up. */
    fun fill() {
        val now = SystemClock.elapsedRealtime()
        val who = who
        if (!on || who == null || !Hub.silo.ready || filled > 0 && now - filled < 60_000) return
        filled = now
        Hub.slow.execute {
            val named = HashMap<String, Card>()
            for (tag in all) if (tag.plays !in named) runCatching {
                val file = picture(tag)
                val had = tag.card
                if (had != null && (file.exists() || had.art.isEmpty()) && (had.logo.isEmpty() || Hub.art.lettering(had.logo) != null)) return@runCatching
                val o = Hub.silo.call("/catalog/items/${Uri.encode(tag.plays)}?backdrop_width=1920&poster_width=${Art.W}&logo_width=${Art.LOGO_W}", who.id, null)
                val card = SiloCards.titles(JSONArray().put(o), Hub.silo.base).firstOrNull() ?: return@runCatching
                // Where they were in it is Silo's to say, each time.
                named[tag.plays] = card.copy(position = 0.0, progress = -1f)
                Hub.art.lettering(card.logo)
                dir.mkdirs()
                if (!file.exists() && card.art.isNotEmpty()) Net.download(card.art, file, 8L * 1024 * 1024) { true }
            }.onFailure { Log.w("Harbour", "What's on a card: ${it.message}") }
            val wanted = all.map { picture(it).name }.toSet()
            dir.listFiles()?.filter { it.name.removeSuffix(".part") !in wanted }?.forEach { it.delete() }
            if (named.isNotEmpty()) Hub.main.post { all = all.map { t -> named[t.plays]?.let { t.copy(card = it) } ?: t }; save(); Hub.changed() }
        }
    }
}
