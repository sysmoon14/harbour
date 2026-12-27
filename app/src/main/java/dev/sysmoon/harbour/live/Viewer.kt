package dev.sysmoon.harbour.live

import android.os.SystemClock
import android.view.KeyEvent
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.bg.Director
import dev.sysmoon.harbour.bg.Live
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.FerryCards
import dev.sysmoon.harbour.core.Filling
import dev.sysmoon.harbour.core.GuideWords
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.link.Listings
import dev.sysmoon.harbour.play.Lines
import dev.sysmoon.harbour.play.Panel
import dev.sysmoon.harbour.tv.Feed
import dev.sysmoon.harbour.ui.Airing
import dev.sysmoon.harbour.ui.Banner
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Corner
import dev.sysmoon.harbour.ui.GuidePage
import dev.sysmoon.harbour.ui.Nook
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.Others
import dev.sysmoon.harbour.ui.Typed
import dev.sysmoon.harbour.ui.direction

/**
 * A channel somebody has put on, wherever it is: over the whole screen, in a corner of the menus, or in a corner of the TV guide. It's
 * the same one all along, so going from one to another only moves the picture. Main thread, and nothing here waits for anything.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class Viewer(private val home: Home, private val director: Director, private val backdrop: Backdrop, private val views: Views) {
    /** The screen this is on. */
    interface Home {
        /** The menus get out of the way of it, with whatever is open over them. */
        fun away()
        /** They come back, on [card] if they have it. [quietly] when nobody will see that. */
        fun back(card: Card, quietly: Boolean)
        /** What's behind the menus has a picture, or has lost it. */
        fun lively(on: Boolean)
        /** Something about the corner is different, or there is no longer a guide over them. */
        fun redraw()
        /** The menus are there, whatever is over them. */
        val under: Boolean
        fun awake(on: Boolean)
        fun say(what: String)
        /** The channel the highlight is on, if it's on one. */
        fun highlighted(): Card?
        /** A list of things to choose from, over everything. [Viewer.chose] is told which. */
        fun choose(kind: String, title: String, hint: String, choices: List<Choice>, start: Int = 0)
        fun chosen()
    }

    class Views(val banner: Banner, val others: Others, val panel: Panel, val lines: Lines, val typed: Typed, val guide: GuidePage, val corner: Corner)

    private val banner get() = views.banner
    private val others get() = views.others
    private val panel get() = views.panel
    private val typed get() = views.typed
    private val page get() = views.guide
    private val live get() = director.live
    private val desk: Listings get() = Hub.ferry.guide

    /** What's on, with its sound. */
    var on: Card? = null
        private set
    /** It's in a corner of the menus. */
    var small = false
        private set
    /** The guide is open. */
    val guide get() = page.open
    /** It has the whole screen. */
    val full get() = on != null && !small && !page.open
    /** What was on before this. */
    private var before: Card? = null
    /** The channels up and down go through. Null is those of the guide's list, wherever that is. */
    private var dial: List<Card>? = null

    init {
        director.onLive = { up -> if (up && full) banner.show(airing()); if (page.open) page.picture = shown(); lively() }
        director.said = ::told
        backdrop.said = { if (it.isEmpty() || on != null && !page.open) views.lines.found(it) }
        backdrop.learnt = { if (full) banner.change(airing()); if (panel.kind == "menu") panel.show("menu", "", menu(), menu().indexOfFirst { it.id == panel.picked?.id }.coerceAtLeast(0)) }
        page.covering = { over -> covering(over); backdrop.hidden(over) }
        page.belled = { s, show -> Hub.ferry.bell(s.id, show.start) }
        desk.changed = ::fresh
        backdrop.how = Filling.entries.firstOrNull { it.name == Hub.prefs.getString(HOW, null) } ?: Filling.FIT
    }
    /** Whether what's playing is only behind a card, for its words to say that its sound comes on with OK. */
    private fun lively() = home.lively(director.onAir && on == null && !page.open)

    /** The guide has covered the screen, or no longer does. */
    var covering: (Boolean) -> Unit = {}

    // Putting something on.

    /** [line] is the channels it was among. Without one they're those of the guide's list. */
    fun watch(card: Card, line: List<Card>? = null) {
        val channel = Hub.cards(Hub.LIVE).firstOrNull { FerryCards.channel(it) == FerryCards.channel(card) && it.kind == CardKind.CHANNEL } ?: card
        dial = line?.let { all -> (if (all.any { it.id == channel.id }) all else listOf(channel) + Hub.cards(Hub.LIVE).filter { it.kind == CardKind.CHANNEL && it.id != channel.id }).distinctBy { it.id } }
        enter(channel) { director.watch(channel) }
        banner.show(airing(), stays = !director.onAir)
    }

    /** What a channel showed earlier, from the provider's recording. */
    private fun replay(card: Card, show: Show, from: Long = 0) {
        dial = null
        enter(card) { director.replay(card, show, from) }
        banner.show(airing(), stays = true)
    }

    private fun enter(channel: Card, start: () -> Unit) {
        val was = on
        if (was != null && was.id != channel.id) before = was
        // Something else in a corner has nothing to do with this.
        if (!live.with(channel)) { if (!full) backdrop.blank(); backdrop.tuck(null, 0) } else backdrop.tuck(null)
        on = channel
        small = false
        Hub.watching = true
        start()
        keep(channel)
        tidy()
        views.lines.clear()
        views.corner.away()
        home.awake(true)
        // Before the guide clears, or they'd be seen behind it.
        home.away()
        page.close()
        lasting()
    }

    /** The menus come back over it, and it goes on behind its card without its sound. From a corner it stops. */
    fun leave(quietly: Boolean = false) {
        val was = on ?: return
        val corner = small
        on = null
        small = false
        Hub.watching = false
        lasting()
        bed(0)
        for (r in arrayOf(landing, seen, facts)) Hub.main.removeCallbacks(r)
        type("")
        typed.facts = emptyList()
        others.close()
        panel.close()
        views.lines.clear()
        views.corner.away()
        home.awake(false)
        banner.away(if (quietly) 0 else 100)
        if (corner || page.open) director.quit() else director.unwatch()
        if (page.open) { backdrop.tuck(Nook.GUIDE.at, 0); return peek() }
        lively()
        if (corner) home.redraw() else home.back(was, quietly)
    }

    /** All of it over, with nobody looking: something else is about to have the screen. */
    fun end() {
        if (page.open) { page.close(); backdrop.tuck(null, 0) }
        leave(quietly = true)
    }

    /** Home: it carries on in a corner of the menus. */
    fun shrink() {
        val was = on ?: return
        if (small && !page.open) return
        val under = home.under
        small = true
        tidy()
        views.lines.clear()
        backdrop.tuck(Nook.HOME.at)
        page.close()
        director.small = true
        mark()
        lively()
        if (under) home.redraw() else home.back(was, quietly = false)
    }

    /** Back over the whole screen. */
    fun grow() {
        if (on == null || !small) return
        small = false
        director.small = false
        backdrop.tuck(null)
        views.corner.away()
        home.away()
        banner.show(airing())
        lasting()
    }

    private fun tidy() { type(""); banner.away(100); others.close(); panel.close(); typed.facts = emptyList(); Hub.main.removeCallbacks(facts) }

    /** What's said in the corner of the menus. */
    private fun mark(note: String = "") {
        if (!small || page.open) return
        val a = airing()
        views.corner.show(note.ifEmpty { listOf(a.name, a.title).filter { it.isNotEmpty() }.joinToString(" \u00b7 ") }, a.through)
    }

    /** Another minute has gone. */
    fun tick() {
        if (page.open) { desk.tick(System.currentTimeMillis() - 60_000); page.lay(); round() }
        mark()
        if (full) banner.change(airing())
    }

    private fun keep(card: Card) {
        Hub.prefs.edit().putString(LAST, Card.json(listOf(card))).apply()
        Hub.main.removeCallbacks(seen)
        Hub.main.postDelayed(seen, SEEN_MS)
    }
    private val seen = Runnable { on?.let { c -> Hub.ferry.ask("Recently watched", { it.watched(FerryCards.channel(c)) }) } }

    // What there is to say about it.

    private fun station(card: Card): Station? = desk.station(FerryCards.channel(card))

    /** What a channel has on now, as far as that's known, and whatever is after it. */
    private fun listed(card: Card, at: Long = System.currentTimeMillis()): Pair<Show?, Show?> {
        val s = station(card)
        val row = s?.let(desk.nav::row).orEmpty()
        val i = row.indexOfFirst { at in it.start until it.stop }
        if (i >= 0) return row[i] to row.getOrNull(i + 1)
        val known = Hub.ferry.known(card)
        return known.firstOrNull { at in it.start until it.stop }?.let { Show(it.title, it.start, it.stop) } to known.firstOrNull { it.start > at }?.let { Show(it.title, it.start, it.stop) }
    }

    /** What's on now, if it could be watched from the start. */
    private fun again(card: Card): Show? = listed(card).first?.takeIf { (station(card)?.archive ?: 0) > 0 }

    private fun airing(card: Card? = on): Airing {
        val c = checkNotNull(card)
        val mine = live.with(c)
        val tape = live.tape.takeIf { mine }
        val at = if (mine) live.going?.let { (tape?.show ?: listed(c).first)?.start?.plus(it) } ?: live.moment else System.currentTimeMillis()
        val (now, next) = if (tape != null) tape.show to null else listed(c, at)
        val badges = if (mine && director.onAir) backdrop.clip?.signal?.badges.orEmpty() else emptyList()
        val mark = if (mine && live.paused) "Paused" else if (tape != null) desk.nav.words.whenIs(tape.show, System.currentTimeMillis()).replaceFirstChar(Char::uppercase) else ""
        return Airing(c, station(c)?.number ?: 0, now?.title.orEmpty(), now?.start ?: 0, now?.stop ?: 0, next?.title.orEmpty(), next?.start ?: 0, badges, at, mark,
            if (tape != null) "Left and right skip \u00b7 Down is what\u2019s on now \u00b7 Hold OK for sound and subtitles" else "Up and down change channel \u00b7 Right for what else is on \u00b7 Hold OK for sound and subtitles")
    }

    /** Something has gone wrong with what's on, or is right again when there's nothing to say. */
    private fun told(what: String, over: Boolean) {
        if (on == null) return
        if (over) { leave(); return home.say(what) }
        if (small) mark(what) else if (page.open) page.note = what else banner.show(airing(), what, stays = what.isNotEmpty())
    }

    // Changing channel.

    private val landing = Runnable { on?.let(director::watch) }

    /** Each press shows its channel at once. Only the one they stop on is tuned, so going past five doesn't open five streams. */
    fun hop(by: Int) {
        val was = on ?: return
        val line = dial
        val next = if (line != null) { if (line.size < 2) return; fresh(line[Math.floorMod(line.indexOfFirst { it.id == was.id } + by, line.size)]) } else desk.hop(by)?.let { desk.card(it) } ?: return
        change(next, HOP_MS)
    }

    private fun change(next: Card, wait: Long = 0) {
        val was = on ?: return
        if (next.id == was.id) return
        // Of those gone past, none was on.
        if (!Hub.main.hasCallbacks(landing)) before = was
        on = next
        others.close()
        panel.close()
        views.lines.clear()
        if (small) mark() else banner.show(airing(), stays = true)
        Hub.main.removeCallbacks(landing)
        if (wait > 0) Hub.main.postDelayed(landing, wait) else landing.run()
        keep(next)
    }

    /** The same channel, saying what's on it now. */
    private fun fresh(card: Card) = Hub.cards(Hub.LIVE).firstOrNull { it.id == card.id && it.kind == CardKind.CHANNEL } ?: card

    /** The one that was on before this. */
    private fun swap() {
        val to = before ?: return banner.show(airing(), "There\u2019s no channel to go back to yet")
        dial?.let { l -> if (l.none { it.id == to.id }) dial = null }
        if (dial == null) desk.nav.find(FerryCards.channel(to))
        change(to)
    }

    private val commit = Runnable { number() }
    private var digits = ""
        set(v) { field = v; typed.digits = v }
    private fun type(so: String) {
        digits = so
        Hub.main.removeCallbacks(commit)
        if (so.isNotEmpty()) Hub.main.postDelayed(commit, if (so.length >= 3) 700 else 1_400)
    }

    private fun number() {
        val n = digits.toIntOrNull() ?: return type("")
        type("")
        if (page.open) {
            if (desk.number(n)) { page.note = ""; return moved() }
            page.note = "There\u2019s no channel $n in this list"
            return
        }
        Hub.ferry.ask("Channel $n", { it.numbered(n) }) { s ->
            if (!full) return@ask
            if (s == null) return@ask banner.show(airing(), "There\u2019s no channel $n")
            dial = null
            if (!desk.nav.find(s.id)) desk.seek(s.id)
            change(desk.card(s))
        }
    }

    // Presses while it has the whole screen.

    private var from = 0L
    private var opened = false

    /** False for one that's not about the channel, like the volume. */
    fun press(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val first = down && e.repeatCount == 0
        if (first) { lasting(); director.nudge() }
        if (e.keyCode in OK) {
            if (first) { from = e.eventTime; opened = false; ok() }
            else if (down && !opened && !panel.open && !others.open && (e.isLongPress || e.eventTime - from >= HOLD_MS)) { opened = true; more() }
            return true
        }
        if (!down) return e.keyCode in ABOUT || direction(e.keyCode) != null
        val dir = direction(e.keyCode)
        if (panel.open) {
            if (dir == Dir.UP || dir == Dir.DOWN) panel.move(dir)
            else if (first && (e.keyCode in BACK || dir == Dir.LEFT)) { if (panel.kind == "menu") panel.close() else more(at = panel.kind) }
            else if (e.keyCode == KeyEvent.KEYCODE_MENU && first) panel.close()
            else if (dir == null && e.keyCode !in ABOUT) return false
            return true
        }
        if (others.open) when {
            dir == Dir.LEFT || dir == Dir.RIGHT -> { others.move(if (dir == Dir.RIGHT) 1 else -1); return true }
            dir != null || e.keyCode in BACK -> { if (first) others.close(); return true }
        }
        val taped = live.tape != null
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> hop(1)
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> if (taped && dir == Dir.DOWN) { if (first) live.back() } else hop(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (taped) skip(STEP_MS) else if (first) row()
            KeyEvent.KEYCODE_DPAD_LEFT -> if (taped) skip(-STEP_MS) else if (first) swap()
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_MEDIA_STOP -> if (first) leave()
            KeyEvent.KEYCODE_INFO -> if (first) { if (banner.up) banner.away() else banner.show(airing()) }
            KeyEvent.KEYCODE_LAST_CHANNEL -> if (first) swap()
            KeyEvent.KEYCODE_MENU -> if (first) more()
            KeyEvent.KEYCODE_CAPTIONS -> if (first) words()
            KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> if (first) sound()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (first) { if (live.paused) resume() else pause() }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (first) pause()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) resume()
            KeyEvent.KEYCODE_MEDIA_REWIND -> skip(-STEP_MS)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> skip(STEP_MS)
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (first) restart()
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> if (first && digits.length < 5) type(digits + (e.keyCode - KeyEvent.KEYCODE_0))
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> if (first && digits.length < 5) type(digits + (e.keyCode - KeyEvent.KEYCODE_NUMPAD_0))
            else -> return false
        }
        return true
    }

    private fun ok() {
        when {
            digits.isNotEmpty() -> number()
            panel.open -> panel.picked?.let(::picked)
            others.open -> { val to = others.picked; others.close(); if (to != null) { if (to.id == on?.id) banner.show(airing()) else change(to) } }
            live.paused -> resume()
            banner.up -> banner.away()
            else -> banner.show(airing())
        }
    }

    /** What's on the others, along the bottom. */
    private fun row() {
        val now = on ?: return
        banner.away(100)
        val line = dial
        val (all, at) = if (line != null) line.map(::fresh) to line.indexOfFirst { it.id == now.id } else {
            val nav = desk.nav
            val i = nav.rows.indexOfFirst { it.id == FerryCards.channel(now) }.coerceAtLeast(0)
            val start = (i - NEAR).coerceAtLeast(0)
            nav.rows.subList(start, minOf(nav.rows.size, i + NEAR * 2)).map { desk.card(it) } to i - start
        }
        // Starting from the next one along, as that's what they're after.
        if (all.size > 1) others.show(all, if (line != null) "On these channels now" else "On ${desk.nav.group?.name ?: "other channels"} now", at + 1) else banner.show(airing())
    }

    // Stopping it, and going back.

    private fun pause() { live.pause(); banner.show(airing(), "OK carries on", stays = true) }
    private fun resume() { live.resume(on?.let(::again)); if (live.tape?.carried != true) banner.show(airing()) }
    private fun skip(by: Long) {
        val c = on ?: return
        if (live.skip(by, again(c))) banner.show(airing(), stays = live.going != null)
        else banner.show(airing(), if (by > 0) "This is live, so there\u2019s nothing further on" else "This channel can\u2019t be wound back")
    }
    private fun restart() {
        val c = on ?: return
        val show = live.tape?.show ?: again(c) ?: return banner.show(airing(), "This channel can\u2019t be wound back")
        live.replay(c, show)
        banner.show(airing(), stays = true)
    }

    // Everything else about it, in a list down the side.

    private fun more(at: String = "") { banner.away(100); menu().let { all -> panel.show("menu", "", all, all.indexOfFirst { it.id == at }.coerceAtLeast(0)) } }

    private fun menu(): List<Choice> {
        val c = on ?: return emptyList()
        val clip = backdrop.clip
        val tape = live.tape
        return listOfNotNull(
            if (tape != null || again(c) != null) Choice("start", "From the beginning") else null,
            if (tape != null) Choice("now", "What\u2019s on now") else null,
            if (clip?.words.isNullOrEmpty()) null else Choice("words", "Subtitles", clip?.words?.firstOrNull { it.on }?.name ?: "Off"),
            if ((clip?.sounds?.size ?: 0) > 1) Choice("sound", "Sound", clip?.sounds?.firstOrNull { it.on }?.name.orEmpty()) else null,
            Choice("picture", "Picture", backdrop.how.label),
            Choice("sleep", "Sleep timer", if (bedtime == 0L) "Off" else "${(bedtime - SystemClock.elapsedRealtime() + 59_999) / 60_000} min left"),
            Choice("streams", "Streams"),
            station(c)?.let { Choice("star", if (it.star) "Take off your channels" else "Add to your channels") },
            Choice("facts", if (typed.facts.isEmpty()) "Picture details" else "Hide picture details"))
    }

    private fun picked(c: Choice) {
        val clip = backdrop.clip
        when (panel.kind) {
            "menu" -> when (c.id) {
                "start" -> { panel.close(); restart() }
                "now" -> { panel.close(); live.back() }
                "words" -> words()
                "sound" -> sound()
                "picture" -> panel.show("picture", "Picture", Filling.entries.map { Choice(it.name, it.label, it.about, on = it == backdrop.how) }, backdrop.how.ordinal)
                "sleep" -> panel.show("sleep", "Sleep timer", listOf(Choice("0", "Off", on = bedtime == 0L)) + SLEEPS.map { Choice("$it", "In $it minutes", on = false) })
                "streams" -> streams()
                "star" -> on?.let { card -> panel.close(); station(card)?.let(::star) }
                "facts" -> { panel.close(); if (typed.facts.isEmpty()) facts.run() else { Hub.main.removeCallbacks(facts); typed.facts = emptyList() } }
            }
            "words" -> { panel.close(); clip?.read(c.id.ifEmpty { null }) }
            "sound" -> { panel.close(); clip?.hear(c.id) }
            "picture" -> { panel.close(); backdrop.how = Filling.valueOf(c.id); Hub.prefs.edit().putString(HOW, c.id).apply() }
            "sleep" -> { panel.close(); bed(c.id.toInt()); banner.show(airing(), if (bedtime == 0L) "The sleep timer is off" else "It goes off in ${c.id} minutes") }
            "streams" -> { panel.close(); on?.let { pick(it, c.id.ifEmpty { null }) } }
        }
    }

    private fun words() { val all = backdrop.clip?.words.orEmpty(); if (all.isEmpty()) banner.show(airing(), "This channel has no subtitles") else panel.show("words", "Subtitles", listOf(Choice("", "Off", on = all.none { it.on })) + all.map { Choice(it.id, it.name, on = it.on) }, all.indexOfFirst { it.on } + 1) }
    private fun sound() { val all = backdrop.clip?.sounds.orEmpty(); if (all.size < 2) banner.show(airing(), "This channel only has one sound") else panel.show("sound", "Sound", all.map { Choice(it.id, it.name, on = it.on) }, all.indexOfFirst { it.on }.coerceAtLeast(0)) }

    private fun streams() {
        val c = on ?: return
        panel.show("streams", "Streams", listOf(Choice("wait", "One moment")))
        Hub.ferry.ask("A channel's streams", { it.feeds(FerryCards.channel(c)) }) { all ->
            if (panel.kind != "streams" || on?.id != c.id) return@ask
            val playing = live.playing
            panel.show("streams", "Streams", feeds(all.orEmpty(), playing), all.orEmpty().indexOfFirst { it.id == playing }.coerceAtLeast(0) + if (all.orEmpty().any { it.picked }) 1 else 0)
        }
    }

    private fun feeds(all: List<Feed>, playing: String? = null) = (if (all.any { it.picked }) listOf(Choice("", "Let Harbour choose", "The best one that works")) else emptyList()) +
        all.map { f -> Choice(f.id, f.name, listOfNotNull(f.quality, if (f.picked) "your pick" else if (f.best) "the best" else null, if (f.archive) "keeps what it has shown" else null).joinToString(" \u00b7 "), on = if (playing != null) f.id == playing else f.picked) }

    /** Has a channel start from [stream] from now on, and puts it on. Null is whichever is best. */
    private fun pick(card: Card, stream: String?) = Hub.ferry.ask("A channel's stream", { it.pick(FerryCards.channel(card), stream) }) { if (on?.id == card.id && !page.open) { live.stop(); director.watch(card); banner.show(airing(), stays = true) } }

    private fun star(s: Station) = Hub.ferry.altered("Your channels", { it.star(s.id, !s.star) }) {
        val said = if (s.star) "${s.name} is off your channels" else "${s.name} is one of your channels"
        if (full) banner.show(airing(), said) else home.say(said)
    }

    private val facts: Runnable = object : Runnable {
        override fun run() { typed.facts = backdrop.clip?.signal?.said().orEmpty().ifEmpty { listOf("Picture" to "None yet") }; Hub.main.postDelayed(this, 1_000) }
    }

    // Going to sleep, and whether anybody is still there.

    private var bedtime = 0L
    private val warn = Runnable { if (full) banner.show(airing(), "Going off in a minute. Hold OK to change that.", stays = true) else home.say("This channel goes off in a minute") }
    private val night = Runnable { bedtime = 0; leave() }
    private fun bed(minutes: Int) {
        Hub.main.removeCallbacks(warn)
        Hub.main.removeCallbacks(night)
        bedtime = if (minutes <= 0) 0 else SystemClock.elapsedRealtime() + minutes * 60_000L
        if (minutes <= 0) return
        Hub.main.postDelayed(warn, (minutes - 1) * 60_000L)
        Hub.main.postDelayed(night, minutes * 60_000L)
    }

    /** Hours without a press, and it gives the TV account its stream back rather than play all night. */
    private val still = Runnable { if (on != null) { if (full) banner.show(airing(), ASK, stays = true) else home.say(ASK); Hub.main.postDelayed(gone, ANSWER_MS) } }
    private val gone = Runnable { leave() }
    fun lasting() {
        Hub.main.removeCallbacks(still)
        Hub.main.removeCallbacks(gone)
        val hours = Hub.ferry.patience
        if (on != null && hours > 0) Hub.main.postDelayed(still, hours * 3_600_000L)
    }

    // The guide.

    /** Opens it over whatever is there, on the channel that is on, or the one the highlight is on. */
    fun open() {
        if (page.open) return
        val from = on ?: home.highlighted()
        tidy()
        desk.open(from?.let(FerryCards::channel))
        page.show()
        views.corner.away()
        views.lines.clear()
        backdrop.tuck(Nook.GUIDE.at)
        peek()
    }

    /** Back to what it was opened over. */
    fun shut() {
        if (!page.open) return
        type("")
        page.close()
        if (on == null) { director.hush(); backdrop.blank(); backdrop.tuck(null, 0); return home.redraw() }
        if (small) { backdrop.tuck(Nook.HOME.at); mark(); return home.redraw() }
        backdrop.tuck(null)
        banner.show(airing())
    }

    /** What's in the corner of the guide: the channel that is on, or the one the highlight is on, without its sound. */
    private fun peek() {
        val card = on ?: if (Live.on && !desk.nav.choosing) desk.nav.dial?.let { desk.card(it) } else null
        // While they're among the lists, whatever was there stays.
        if (card == null && desk.nav.choosing && page.corner != null) return round()
        shows = card
        page.corner = card?.let { it.big.ifEmpty { it.title } }
        if (on == null && card != null) director.about(card, emptyList())
        round()
    }
    private var shows: Card? = null
    private fun shown() = director.onAir && live.on?.id == shows?.id
    private fun round() { page.picture = shown(); page.through = shows?.let { airing(it).through } ?: -1f }

    /** The highlight has moved. */
    private fun moved() { page.lay(); peek() }

    /** Something has come from the listings. */
    private fun fresh() {
        if (page.open) { page.lay(); peek() }
        mark()
        if (full) banner.change(airing())
        if (others.open && dial == null) { val i = desk.nav.rows.indexOfFirst { it.id == FerryCards.channel(on ?: return) }.coerceAtLeast(0); others.change(desk.nav.rows.subList((i - NEAR).coerceAtLeast(0), minOf(desk.nav.rows.size, i + NEAR * 2)).map { desk.card(it) }) }
    }

    /** True if the highlight moved. */
    fun move(dir: Dir): Boolean {
        page.note = ""
        if (!desk.move(dir)) return false
        moved()
        return true
    }

    /** OK, once it's let go of or has been held. */
    fun press(long: Boolean) {
        if (digits.isNotEmpty()) return number()
        val nav = desk.nav
        if (nav.choosing) {
            if (long) return
            if (nav.group == Listings.SOURCES) return sources()
            move(Dir.DOWN)
            return
        }
        val s = nav.dial ?: return
        if (long) return about(s)
        val show = nav.show
        val card = desk.card(s)
        when (nav.words.does(show, s, System.currentTimeMillis(), if (show == null) GuideWords.Bell.NONE else Hub.ferry.bell(s.id, show.start))) {
            GuideWords.Does.WATCH -> { if (on?.id == card.id && live.tape == null) { if (small) { page.close(); grow() } else shut() } else watch(card) }
            GuideWords.Does.REPLAY -> replay(card, show!!)
            GuideWords.Does.REMIND -> remind(card, show!!, on = true, every = false)
            GuideWords.Does.ALWAYS -> remind(card, show!!, on = true, every = true)
            GuideWords.Does.FORGET -> remind(card, show!!, on = false, every = true)
            GuideWords.Does.NOTHING -> Unit
        }
    }

    private fun remind(card: Card, show: Show, on: Boolean, every: Boolean) =
        Hub.ferry.remind(card, show.start, on, every) { ok -> page.fresh(); if (!ok) home.say("That didn\u2019t work. Try it again in a moment.") }

    /** Every other button, while the guide is open. */
    fun key(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN) return e.keyCode in ABOUT
        val first = e.repeatCount == 0
        page.note = ""
        when (e.keyCode) {
            in BACK -> if (first) { if (digits.isNotEmpty()) type("") else if (!desk.nav.current) { desk.now(); moved() } else shut() }
            KeyEvent.KEYCODE_GUIDE -> if (first) shut()
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { desk.page(-1); moved() }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { desk.page(1); moved() }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_NEXT -> { desk.jump(1); moved() }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { desk.jump(-1); moved() }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) { desk.now(); moved() }
            KeyEvent.KEYCODE_MEDIA_STOP -> if (first && on != null) leave()
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> if (first && !desk.nav.choosing) desk.nav.dial?.let(::about)
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> if (first && digits.length < 5) type(digits + (e.keyCode - KeyEvent.KEYCODE_0))
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> if (first && digits.length < 5) type(digits + (e.keyCode - KeyEvent.KEYCODE_NUMPAD_0))
            else -> return false
        }
        return true
    }

    // Lists over the guide: a channel's own, and the provider's.

    /** Everything there is to do with [card], which is a channel, from the menus. */
    fun about(card: Card) = about(station(card) ?: Station(FerryCards.channel(card), 0, card.big.ifEmpty { card.title }, card.logo, star = Hub.cards(Hub.LIVE).any { it.id == card.id }))

    private var subject: Station? = null
    private var evenings = emptyList<Pair<String, Long>>()
    private var found = emptyList<Feed>()
    private var theirs = emptyList<dev.sysmoon.harbour.core.Group>()

    private fun about(s: Station) {
        subject = s
        evenings = if (page.open) desk.nav.evenings() else emptyList()
        found = emptyList()
        home.choose("station", s.name, if (s.number > 0) "Channel ${s.number}" else "", station())
        Hub.ferry.ask("A channel's streams", { it.feeds(s.id) }) { all -> if (subject?.id == s.id && !all.isNullOrEmpty()) { found = all; home.choose("station", s.name, if (s.number > 0) "Channel ${s.number}" else "", station(), -1) } }
    }

    private fun station(): List<Choice> = subject?.let { s -> listOfNotNull(
        Choice("watch", "Watch it now"),
        Choice("star", if (s.star) "Take off your channels" else "Add to your channels"),
        if (evenings.isEmpty()) null else Choice("evening", "Go to an evening"),
        if (found.size > 1) Choice("streams", "Choose its stream", found.firstOrNull { it.picked }?.let { "Your pick" } ?: "The best of ${found.size}") else null,
        Choice("hide", "Hide this channel")) }.orEmpty()

    private fun sources() {
        home.choose("sources", Listings.SOURCES.name, "Exactly as they come from your provider", listOf(Choice("wait", "One moment")))
        desk.sources { all -> theirs = all; home.choose("sources", Listings.SOURCES.name, "Exactly as they come from your provider", if (all.isEmpty()) listOf(Choice("wait", "There\u2019s nothing here yet")) else all.map { Choice(it.id, it.name, "${it.count}") }, -1) }
    }

    /** What was picked from a list of [kind]. False when it isn't one of these. */
    fun chose(kind: String, id: String): Boolean {
        val s = subject
        when (kind) {
            "station" -> when (id) {
                "watch" -> { home.chosen(); s?.let { watch(desk.card(it)) } }
                "star" -> { home.chosen(); s?.let(::star) }
                "evening" -> home.choose("evening", "Go to", "", evenings.mapIndexed { i, (name, _) -> Choice("$i", name) })
                "streams" -> home.choose("feed", "Choose its stream", "It starts from the one you choose, and tries the others if that won\u2019t play", feeds(found), found.indexOfFirst { it.picked }.let { if (it < 0) 0 else it + 1 })
                "hide" -> home.choose("hide", "Hide ${s?.name}?", "It leaves every list. You can bring it back from Live TV in settings.", listOf(Choice("keep", "Keep it"), Choice("hide", "Hide it")))
            }
            "evening" -> { home.chosen(); evenings.getOrNull(id.toIntOrNull() ?: -1)?.let { desk.goTo(it.second); moved() } }
            "feed" -> { home.chosen(); s?.let { st -> pick(desk.card(st), id.ifEmpty { null }) } }
            "hide" -> { home.chosen(); if (id == "hide" && s != null) { if (on?.let(FerryCards::channel) == s.id) leave(); Hub.ferry.altered("Hiding a channel", { it.hide(s.id, true) }) { home.say("${s.name} is hidden") } } }
            "sources" -> { if (id == "wait") return true; home.chosen(); theirs.firstOrNull { it.id == id }?.let { desk.look(it); moved() } }
            else -> return false
        }
        return true
    }

    fun forget() { for (r in arrayOf(landing, seen, facts, commit, still, gone, warn, night)) Hub.main.removeCallbacks(r); desk.changed = {} }

    companion object {
        const val LAST = "live.last"
        private const val HOW = "live.picture"
        private const val ASK = "Still watching? Press any button to carry on."
        /** To answer whether anybody is still watching. */
        const val ANSWER_MS = 120_000L
        /** Up and down tune once the presses stop for this long. */
        const val HOP_MS = 250L
        private const val HOLD_MS = 500L
        private const val SEEN_MS = 20_000L
        private const val STEP_MS = 30_000L
        private const val NEAR = 20
        private val SLEEPS = listOf(15, 30, 45, 60, 90, 120)
        private val BACK = setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE)
        /** The buttons that are about the channel, or the guide, rather than the TV. */
        private val ABOUT = OK + BACK + (KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) + (KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9) + setOf(KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_LAST_CHANNEL, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, KeyEvent.KEYCODE_GUIDE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_NEXT)

        fun last(): Card? = Hub.prefs.getString(LAST, null)?.let { runCatching { Card.list(it).firstOrNull() }.getOrNull() } ?: Hub.cards(Hub.LIVE).firstOrNull { it.kind == CardKind.CHANNEL }
    }
}
