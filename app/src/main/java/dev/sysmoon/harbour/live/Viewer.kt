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
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Filling
import dev.sysmoon.harbour.core.FootballNav
import dev.sysmoon.harbour.core.GuideWords
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.link.Fixtures
import dev.sysmoon.harbour.link.Listings
import dev.sysmoon.harbour.link.LiveLink
import dev.sysmoon.harbour.tv.home.Payloads
import dev.sysmoon.harbour.play.Lines
import dev.sysmoon.harbour.play.Panel
import dev.sysmoon.harbour.tv.Feed
import dev.sysmoon.harbour.ui.Airing
import dev.sysmoon.harbour.ui.Banner
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Corner
import dev.sysmoon.harbour.ui.FootballPage
import dev.sysmoon.harbour.ui.GuidePage
import dev.sysmoon.harbour.ui.Nook
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.Others
import dev.sysmoon.harbour.ui.Spread
import dev.sysmoon.harbour.ui.Typed
import dev.sysmoon.harbour.ui.direction

/**
 * A channel somebody has put on, wherever it is: over the whole screen, in a corner of the menus, or in a corner of the TV guide or the football. It's
 * the same one all along, so going from one to another only moves the picture. Main thread, and nothing here waits for anything.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class Viewer(private val home: Home, private val director: Director, private val backdrop: Backdrop, private val views: Views) {
    /** The screen this is on. */
    interface Home {
        /** The menus get out of the way of it, with whatever is open over them. */
        fun away()
        /** They come back, on [card] if they have it, or just as they were. [quietly] when nobody will see that. */
        fun back(card: Card?, quietly: Boolean)
        /** What's behind the menus has a picture, or has lost it. */
        fun lively(on: Boolean)
        /** Something about the corner is different, or there is no longer a guide over them. */
        fun redraw()
        /** The menus are there, whatever is over them. */
        val under: Boolean
        fun awake(on: Boolean)
        val tempo: Tempo
        fun say(what: String)
        /** The channel the highlight is on, if it's on one. */
        fun highlighted(): Card?
        /** A list of things to choose from, over everything. [Viewer.chose] is told which. */
        fun choose(kind: String, title: String, hint: String, choices: List<Choice>, start: Int = 0)
        fun chosen()
    }

    class Views(val banner: Banner, val others: Others, val panel: Panel, val lines: Lines, val typed: Typed, val guide: GuidePage, val football: FootballPage, val corner: Corner)

    /** After [Kit.dress] has changed the skin. */
    fun dress() {
        for (layer in listOf(views.banner, views.panel, views.typed, views.guide, views.football, views.corner)) layer.dress()
        views.others.dress()
    }
    private val banner get() = views.banner
    private val others get() = views.others
    private val panel get() = views.panel
    private val typed get() = views.typed
    /** Whichever of these was open last. */
    private var page: Spread = views.guide
    private val ball get() = page === views.football
    private val live get() = director.live
    private val desk: Listings get() = Hub.live.guide
    private val fixtures: Fixtures get() = Hub.live.matches

    /** What's on, with its sound. */
    var on: Card? = null
        private set
    /** It's in a corner of the menus. */
    var small = false
        private set
    /** The guide is open, or the football, so that's what the buttons are for. */
    val guide get() = page.open
    /** It's the football. */
    val football get() = page.open && ball
    /** It has the whole screen. */
    val full get() = on != null && !small && !page.open
    /** What was on before this. */
    private var before: Card? = null
    /** The channels up and down go through. Null is those of the guide's list, wherever that is. */
    private var dial: List<Card>? = null
    /** Whose they are. */
    private var whose = Hub.silo.profile?.id
    private val child get() = Hub.silo.profile?.child == true

    /** If somebody else is watching now, where the last person had been is no use to them. A child doesn't get what they had on, either. */
    fun turned() {
        val now = Hub.silo.profile?.id
        if (now == whose) return
        whose = now
        before = null
        dial = null
        if (child) leave(quietly = true)
    }

    /** What's on may have stopped being one of a child's channels. */
    private fun rightful() {
        val c = on?.takeIf { child } ?: return
        Hub.live.channel(LiveCards.channel(c)) { if (it == null && child && on?.id == c.id) stop() }
    }

    /** It's from a match's list of channels, so Back is to that. */
    private var fromMatch = false

    init {
        director.onLive = { up ->
            val word = if (up) director.word() else ""
            if (up) { if (page.note == news) page.note = ""; news = ""; mark(); suit() }
            if (up && full && aim == null && (banner.up || word.isNotEmpty())) banner.show(airing(), word)
            if (page.open) page.picture = shown()
            lively()
        }
        director.said = ::told
        backdrop.said = { if (it.isEmpty() || on != null && !page.open) views.lines.found(it) }
        backdrop.learnt = { if (full) banner.change(airing()); if (panel.kind == "menu") panel.show("menu", "", menu(), menu().indexOfFirst { it.id == panel.picked?.id }.coerceAtLeast(0)) }
        for (p in arrayOf(views.guide, views.football)) p.covering = { over ->
            if (over || !page.open) { covering(over); backdrop.hidden(over) }
            if (over) quiet()
        }
        views.guide.belled = { s, show -> Hub.live.bell(s.id, show.start) }
        desk.changed = ::fresh
        fixtures.changed = { if (ball && page.open) page.lay() }
        Hub.live.signal = { if (on != null) backdrop.clip?.signal else null }
        Hub.live.asked = ::asked
        backdrop.how = Filling.entries.firstOrNull { it.name == Hub.prefs.getString(HOW, null) } ?: Filling.FIT
    }
    /** Nothing is in the corner of the football but what somebody put there. */
    private fun quiet() { if (ball && on == null) director.hush() }
    /** Whether what's playing is only behind a card, for its words to say that its sound comes on with OK. */
    private fun lively() = home.lively(director.onAir && on == null && !page.open)

    /** The guide has covered the screen, or no longer does. */
    var covering: (Boolean) -> Unit = {}

    // Putting something on.

    /** [line] is the channels it was among. Without one they're those of the guide's list. [match]: it's from the football, so that's what Back is to. */
    fun watch(card: Card, line: List<Card>? = null, match: Boolean = false) {
        val channel = Hub.cards(Hub.LIVE).firstOrNull { LiveCards.channel(it) == LiveCards.channel(card) && it.kind == CardKind.CHANNEL } ?: card
        fromMatch = match
        dial = line?.let { all -> (if (all.any { it.id == channel.id }) all else listOf(channel) + Hub.live.mine).distinctBy { it.id } }
        enter(channel) { director.watch(channel) }
        banner.show(airing(), stays = !director.onAir)
    }

    /** What a channel showed earlier, from the provider's recording. */
    fun replay(card: Card, show: Show, from: Long = 0) {
        dial = null
        fromMatch = false
        enter(card) { director.replay(card, show, from) }
        banner.show(airing(), stays = true)
    }

    private fun enter(channel: Card, start: () -> Unit) {
        val was = on
        anew()
        if (was != null && was.id != channel.id) before = was
        // Something else in a corner has nothing to do with this.
        if (!live.with(channel)) { if (!full) backdrop.blank(); backdrop.tuck(null, 0) } else backdrop.tuck(null)
        on = channel
        small = false
        Hub.watching = true
        fixtures.unseen = true
        start()
        keep(channel)
        tidy()
        views.lines.clear()
        views.corner.away()
        home.awake(true)
        // Before the guide clears, or they'd be seen behind it.
        home.away()
        shutPage()
        lasting()
        suit()
    }

    /** The guide's highlight goes to what's on, wherever they had been looking, as that's where up and down go on from. */
    private fun point() { if (dial == null) on?.let { desk.back(LiveCards.channel(it)) } }

    private fun shutPage() { page.close(); if (ball) { if (fromMatch) fixtures.hide() else fixtures.close() }; point() }
    /** Back is to the menus after all. */
    private fun noMatch() { if (!fromMatch) return; fromMatch = false; if (!football) fixtures.close() }

    /** Somebody has had enough of it. */
    fun stop() = leave(asked = true)

    /** The menus come back and it's over, or if nobody [asked] for that it may go on behind its card without its sound. */
    fun leave(quietly: Boolean = false, asked: Boolean = false) {
        val was = on ?: return
        val corner = small
        if (quietly) noMatch()
        val match = fromMatch
        fromMatch = false
        fixtures.unseen = false
        anew()
        on = null
        small = false
        Hub.watching = false
        lasting()
        bed(0)
        for (r in arrayOf(landing, seen, facts, suiting)) Hub.main.removeCallbacks(r)
        home.tempo.rest()
        passing = false
        settled()
        unaim()
        type("")
        typed.facts = emptyList()
        others.close()
        panel.close()
        views.lines.clear()
        views.corner.away()
        home.awake(false)
        banner.away(if (quietly) 0 else 100)
        if (corner || page.open || match || asked) director.quit(asked) else director.unwatch()
        if (page.open) { backdrop.tuck(page.nook.at, 0); return peek() }
        lively()
        if (corner) return home.redraw()
        if (!match) return home.back(was, quietly)
        // To the match it was put on for, on the channel it was on, for trying another.
        fixtures.nav.point(LiveCards.channel(was))
        page = views.football
        fixtures.show()
        page.show()
        peek()
    }

    /** It has gone off by itself, so the menus are what's next, wherever it was put on from. */
    private fun off() { noMatch(); stop() }

    /** All of it over, with nobody looking: something else is about to have the screen. */
    fun end() {
        if (page.open) { shutPage(); backdrop.tuck(null, 0) }
        if (on == null && !home.under) home.back(null, quietly = true)
        leave(quietly = true)
    }

    /** Home: it carries on in a corner of the menus. */
    fun shrink() {
        val was = on ?: return
        if (small && !page.open) return
        val under = home.under
        small = true
        noMatch()
        fixtures.unseen = false
        tidy()
        views.lines.clear()
        backdrop.tuck(Nook.HOME.at)
        shutPage()
        director.small = true
        mark()
        lively()
        if (under) home.redraw() else home.back(was, quietly = false)
    }

    /**
     * Back is the same as Home, but to where it was put on from: the menus, or a match with other channels to try. Pressed again
     * straight away, it stops it.
     */
    private fun back() {
        val was = on ?: return
        if (!fromMatch) {
            shrink()
            offered = true
            views.corner.tip = "[Back] Again to stop"
            Hub.main.postDelayed(offer, OFFER_MS)
            return
        }
        fromMatch = false
        small = true
        fixtures.unseen = false
        tidy()
        views.lines.clear()
        director.small = true
        fixtures.nav.point(LiveCards.channel(was))
        page = views.football
        fixtures.show()
        page.show()
        backdrop.tuck(page.nook.at)
        lively()
        peek()
    }

    /** Takes away whatever is in front of the channel. False when there was nothing but the channel. */
    private fun bared(): Boolean {
        if (!banner.up && digits.isEmpty() && typed.facts.isEmpty()) return false
        banner.away(100)
        type("")
        Hub.main.removeCallbacks(facts)
        typed.facts = emptyList()
        return true
    }

    /** It has only just gone to the corner, so another Back is about it rather than the menus. */
    var offered = false
        private set
    private val offer = Runnable { settled() }
    /** They've gone on to something else. */
    fun settled() { if (!offered) return; offered = false; Hub.main.removeCallbacks(offer); views.corner.tip = "" }

    /** Back over the whole screen. */
    fun grow() {
        if (on == null || !small) return
        settled()
        small = false
        fixtures.unseen = true
        director.small = false
        backdrop.tuck(null)
        views.corner.away()
        home.away()
        banner.show(airing())
        lasting()
        suit()
    }

    private fun tidy() { settled(); unaim(); type(""); banner.away(100); others.close(); panel.close(); typed.facts = emptyList(); Hub.main.removeCallbacks(facts) }

    /** What's said in the corner of the menus. */
    private fun mark(note: String = "") {
        if (!small || page.open) return
        val a = airing()
        views.corner.show(note.ifEmpty { listOf(a.name, a.title).filter { it.isNotEmpty() }.joinToString(" \u00b7 ") }, a.through)
    }

    /** Another minute has gone. */
    fun tick() {
        if (page.open) { if (ball) fixtures.nav.fresh() else desk.tick(System.currentTimeMillis() - 60_000); page.lay(); round() }
        mark()
        if (full) banner.change(airing(aim ?: on))
    }

    private fun keep(card: Card) {
        desk.meet(LiveCards.channel(card))
        Hub.prefs.edit().putString(kept, Card.json(listOf(card))).apply()
        Hub.main.removeCallbacks(seen)
        Hub.main.postDelayed(seen, SEEN_MS)
    }
    private val seen = Runnable { on?.let { c -> Hub.live.ask("Recently watched", { it.watched(LiveCards.channel(c)) }) } }

    // What there is to say about it.

    private fun station(card: Card): Station? = desk.station(LiveCards.channel(card))

    /** What a channel has on now, as far as that's known, and whatever is after it. */
    private fun listed(card: Card, at: Long = System.currentTimeMillis()): Pair<Show?, Show?> {
        val s = station(card)
        val row = s?.let(desk.nav::row).orEmpty()
        val i = row.indexOfFirst { at in it.start until it.stop }
        if (i >= 0) return row[i] to row.getOrNull(i + 1)
        val known = Hub.live.known(card)
        return known.firstOrNull { at in it.start until it.stop }?.let { Show(it.title, it.start, it.stop) } to known.firstOrNull { it.start > at }?.let { Show(it.title, it.start, it.stop) }
    }

    /** What was on when it was paused, which may be over by the time they're back. */
    private var left: Show? = null
    private fun held(card: Card): Show? = left?.takeIf { live.paused && live.tape == null && live.with(card) }

    /** What's on the screen, if it could be watched from the start: what's on now, or was when it was paused. */
    private fun again(card: Card, at: Long = live.moment.takeIf { live.with(card) } ?: System.currentTimeMillis()): Show? = (held(card)?.takeIf { at < it.stop && at >= it.start } ?: listed(card, at).first)?.takeIf { (station(card)?.archive ?: 0) > 0 }
    /** It can be gone back in, one way or the other. */
    private fun rewinds(card: Card) = live.since != null || again(card) != null

    private fun airing(card: Card? = on): Airing {
        val c = checkNotNull(card)
        val mine = live.with(c)
        val tape = live.tape.takeIf { mine }
        val at = if (mine) live.going ?: live.moment else System.currentTimeMillis()
        val (now, next) = if (tape != null) tape.show to null else listed(c, at).let { (now, next) -> (now ?: held(c)) to next }
        val badges = if (mine && director.onAir) backdrop.clip?.signal?.badges.orEmpty() else emptyList()
        val kept = if (mine && tape == null) live.since ?: 0 else 0
        val mark = if (mine && live.paused) "Paused" else if (mine && live.kept) ((System.currentTimeMillis() - at + 30_000) / 60_000).let { if (it < 1) "Just behind" else "$it min behind" } else if (tape == null) "" else System.currentTimeMillis().let { t -> if (t < tape.show.stop) "Recording" else desk.nav.words.whenIs(tape.show, t).replaceFirstChar(Char::uppercase) }
        return Airing(c, station(c)?.number ?: c.number, now?.title.orEmpty(), now?.start ?: 0, now?.stop ?: 0, next?.title.orEmpty(), next?.start ?: 0, badges, at, mark,
            if (c.id == aim?.id) "[OK] Watch   [Back] Stay on ${on?.let { it.big.ifEmpty { it.title } }}" else if (tape != null || mine && live.kept) "[Left][Right] Skip   [Down] Back to live   Hold [OK] More"
            else "[Up][Down] Channel   [Right] On now   Hold [OK] More", kept, kept > 0 && (station(c)?.archive ?: 0) > 0, System.currentTimeMillis())
    }

    /** What was last said about what's on, which goes for as long as it has no picture. */
    private var news = ""
    /** It was given up on while they were looking for another, so if they stay after all it has to be put on again. */
    private var over = false
    private val stay = Runnable { if (over) on?.let { anew(); director.watch(it); if (small) director.small = true } }
    private fun anew() { news = ""; over = false }

    /** Something has gone wrong with what's on, or is right again when there's nothing to say. */
    private fun told(what: String, done: Boolean) {
        if (on == null) return
        // Looking for another is the way out of whatever is wrong with this one, so nothing takes that off the screen.
        if (done && aim != null) { anew(); over = true; return }
        if (done) { leave(); return home.say(what) }
        news = what
        if (small) return mark(what)
        if (page.open) { page.note = what; return }
        if (aim == null) banner.show(airing(), what, stays = what.isNotEmpty())
    }

    // Changing channel.

    /** Going past channels, and yet to stop on one. Android 9 can't be asked whether [landing] is still to come. */
    private var passing = false
    private val landing = Runnable { passing = false; on?.let { director.watch(it); if (small) director.small = true } }

    /** The one so many on from [card], in whatever up and down go through. */
    private fun beyond(card: Card, by: Int): Card? {
        val line = dial ?: return desk.hop(by, LiveCards.channel(card))?.let { desk.card(it) }
        return if (line.size < 2) null else fresh(line[Math.floorMod(line.indexOfFirst { it.id == card.id } + by, line.size)])
    }

    /** The channel buttons. Each press shows its channel at once. Only the one they stop on is tuned, so going past five doesn't open five streams. */
    fun hop(by: Int) { unaim(); on?.let { beyond(it, by) }?.let { change(it, HOP_MS) } }

    /** What up and down have got to, with the one that's on still going. It's put on by OK. */
    private var aim: Card? = null
    private val lapse = Runnable { drop() }

    private fun look(by: Int) {
        val next = beyond(aim ?: on ?: return, by) ?: return
        // All the way round, which is the same as staying.
        if (next.id == on?.id) { unaim(); return plain() }
        Hub.main.removeCallbacks(lapse)
        aim = next
        banner.show(airing(next), stays = true)
        Hub.main.postDelayed(lapse, AIM_MS)
    }

    /** It isn't to be any of them, and next time starts from the one that's on again. */
    private fun unaim() {
        if (aim == null) return
        aim = null
        Hub.main.removeCallbacks(lapse)
        point()
        // Not until it's known that they aren't going somewhere else instead.
        if (over) Hub.main.post(stay)
    }
    private fun drop() {
        if (aim == null) return
        unaim()
        if (over || news.isNotEmpty()) plain() else banner.away()
    }
    /** The one that's on, and for as long as there's something the matter with it, what that is. */
    private fun plain() = banner.show(airing(), news, stays = over || news.isNotEmpty())

    private fun take(card: Card) { aim = null; Hub.main.removeCallbacks(lapse); change(card) }

    private fun change(next: Card, wait: Long = 0) {
        val was = on ?: return
        if (next.id == was.id) return
        // Of those gone past, none was on.
        if (!passing) before = was
        anew()
        on = next
        others.close()
        panel.close()
        views.lines.clear()
        if (small) mark() else banner.show(airing(), stays = true)
        Hub.main.removeCallbacks(landing)
        passing = wait > 0
        if (passing) Hub.main.postDelayed(landing, wait) else landing.run()
        keep(next)
        suit()
    }

    /** The same channel, saying what's on it now. */
    private fun fresh(card: Card) = Hub.cards(Hub.LIVE).firstOrNull { it.id == card.id && it.kind == CardKind.CHANNEL } ?: card

    /** The one that was on before this. */
    private fun swap() {
        val to = before ?: return banner.show(airing(), "No last channel yet")
        dial?.let { l -> if (l.none { it.id == to.id }) dial = null }
        if (dial == null) desk.back(LiveCards.channel(to))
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
            page.note = "No channel $n in this list"
            return
        }
        Hub.live.ask("Channel $n", { it.numbered(n) }) { s ->
            if (!full) return@ask
            if (s == null) return@ask banner.show(airing(), "No channel $n")
            dial = null
            desk.back(s.id)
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
        if (aim != null && dir != Dir.UP && dir != Dir.DOWN && (dir != null || e.keyCode in ABOUT)) {
            if (!first) return true
            drop()
            if (dir == Dir.LEFT || e.keyCode in BACK) return true
        }
        val taped = live.past
        // Stopped where it is, left is back from there, if there is any going back.
        val winds = taped || live.paused && aim == null && on?.let(::rewinds) == true
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> look(1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (taped && aim == null) { if (first) live.back() } else look(-1)
            KeyEvent.KEYCODE_CHANNEL_UP -> hop(1)
            KeyEvent.KEYCODE_CHANNEL_DOWN -> hop(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (winds) skip(STEP_MS) else if (first) row()
            KeyEvent.KEYCODE_DPAD_LEFT -> if (winds) skip(-STEP_MS) else if (first) swap()
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (first && !bared()) back()
            KeyEvent.KEYCODE_MEDIA_STOP -> if (first) stop()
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
            aim != null -> aim?.let(::take)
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
            val i = nav.rows.indexOfFirst { it.id == LiveCards.channel(now) }.coerceAtLeast(0)
            val start = (i - NEAR).coerceAtLeast(0)
            nav.rows.subList(start, minOf(nav.rows.size, i + NEAR * 2)).map { desk.card(it) } to i - start
        }
        // Starting from the next one along, as that's what they're after.
        if (all.size > 1) others.show(all, if (line != null) "Also on now" else "On ${desk.nav.group?.name ?: "other channels"} now", at + 1) else banner.show(airing())
    }

    // Stopping it, and going back.

    private fun pause() {
        if (!live.paused) { live.pause(); left = on?.let { listed(it, live.moment).first } }
        banner.show(airing(), if (on?.let(::rewinds) == true) "[OK] Resume   [Left][Right] Skip" else "[OK] Resume", stays = true)
    }
    private fun resume() { live.resume(on?.let(::again)); if (live.tape?.carried != true) banner.show(airing()) }
    private fun skip(by: Long) {
        val c = on ?: return
        if (live.skip(by) { again(c, it) }) banner.show(airing(), stays = live.going != null)
        else banner.show(airing(), if (by > 0) "You\u2019re watching live" else "This channel can\u2019t be rewound")
    }
    private fun restart() {
        val c = on ?: return
        // From where Silo has it, if that's from the start, as that's there at once.
        val now = live.tape?.show ?: held(c) ?: listed(c, live.moment).first
        if (live.tape == null && now != null && live.since?.let { it <= now.start || again(c) == null } == true && live.recall(now.start)) return banner.show(airing(), stays = true)
        val show = live.tape?.show ?: again(c) ?: return banner.show(airing(), "This channel can\u2019t be rewound")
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
            if (tape != null || rewinds(c)) Choice("start", "From the beginning") else null,
            if (live.past) Choice("now", "What\u2019s on now") else null,
            if (clip?.words.isNullOrEmpty()) null else Choice("words", "Subtitles", clip?.words?.firstOrNull { it.on }?.name ?: "Off"),
            if ((clip?.sounds?.size ?: 0) > 1) Choice("sound", "Sound", clip?.sounds?.firstOrNull { it.on }?.name.orEmpty()) else null,
            Choice("picture", "Picture", backdrop.how.label),
            if (child || !home.tempo.can) null else Choice("match", "Match the screen", if (matched(c)) "On" else "Off"),
            Choice("sleep", "Sleep timer", if (bedtime == 0L) "Off" else "${(bedtime - SystemClock.elapsedRealtime() + 59_999) / 60_000} min left"),
            if (child) null else Choice("streams", "Streams"),
            station(c)?.let { Choice("star", if (it.star) "Remove from your channels" else "Add to your channels") },
            if (child) null else Choice("facts", if (typed.facts.isEmpty()) "Picture details" else "Hide picture details"),
            Choice("stop", "Stop watching"))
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
                "match" -> { panel.close(); match() }
                "sleep" -> panel.show("sleep", "Sleep timer", listOf(Choice("0", "Off", on = bedtime == 0L)) + SLEEPS.map { Choice("$it", "In $it minutes", on = false) })
                "streams" -> streams()
                "star" -> on?.let { card -> panel.close(); station(card)?.let(::star) }
                "stop" -> { panel.close(); stop() }
                "facts" -> { panel.close(); if (typed.facts.isEmpty()) facts.run() else { Hub.main.removeCallbacks(facts); typed.facts = emptyList() } }
            }
            "words" -> { panel.close(); clip?.read(c.id.ifEmpty { null }) }
            "sound" -> { panel.close(); clip?.hear(c.id) }
            "picture" -> { panel.close(); backdrop.how = Filling.valueOf(c.id); Hub.prefs.edit().putString(HOW, c.id).apply() }
            "sleep" -> { panel.close(); bed(c.id.toInt()); banner.show(airing(), if (bedtime == 0L) "Sleep timer off" else "Off in ${c.id} minutes") }
            // There's nothing to choose until they're here.
            "streams" -> if (c.id != "wait") { panel.close(); on?.let { pick(it, c.id.ifEmpty { null }) } }
        }
    }

    private fun words() { val all = backdrop.clip?.words.orEmpty(); if (all.isEmpty()) banner.show(airing(), "No subtitles") else panel.show("words", "Subtitles", listOf(Choice("", "Off", on = all.none { it.on })) + all.map { Choice(it.id, it.name, on = it.on) }, all.indexOfFirst { it.on } + 1) }
    private fun sound() { val all = backdrop.clip?.sounds.orEmpty(); if (all.size < 2) banner.show(airing(), "Only one audio track") else panel.show("sound", "Sound", all.map { Choice(it.id, it.name, on = it.on) }, all.indexOfFirst { it.on }.coerceAtLeast(0)) }

    private fun streams() {
        val c = on ?: return
        panel.show("streams", "Streams", listOf(Choice("wait", "One moment")))
        Hub.live.ask("A channel's streams", { it.feeds(LiveCards.channel(c)) }) { all ->
            if (panel.kind != "streams" || on?.id != c.id) return@ask
            val playing = live.playing
            if (all.isNullOrEmpty()) { panel.close(); return@ask banner.show(airing(), if (all == null) "Its streams can\u2019t be had just now" else "It has no others") }
            panel.show("streams", "Streams", feeds(all, playing), all.indexOfFirst { it.id == playing }.coerceAtLeast(0) + if (all.any { it.picked }) 1 else 0)
        }
    }

    private fun feeds(all: List<Feed>, playing: String? = null) = (if (all.any { it.picked }) listOf(Choice("", "Let Harbour choose", "The best one that works")) else emptyList()) +
        all.map { f -> Choice(f.id, f.name, listOfNotNull(f.quality, if (f.picked) "your pick" else if (f.best) "the best" else null, if (f.archive) "has catch-up" else null).joinToString(" \u00b7 "), on = if (playing != null) f.id == playing else f.picked) }

    /** Has a channel start from [stream] from now on, and puts it on. Null is whichever is best. */
    private fun pick(card: Card, stream: String?) = Hub.live.ask("A channel's stream", { it.pick(LiveCards.channel(card), stream) }) { if (on?.id == card.id && !page.open) afresh(card) }

    /** The same channel from the start, wherever it is, as it's to have another stream. */
    private fun afresh(card: Card) {
        anew()
        Live.trust(card)
        live.stop()
        director.watch(card)
        if (small) { director.small = true; mark() } else banner.show(airing(), stays = true)
    }

    private fun star(s: Station) = Hub.live.altered("Your channels", { it.star(s.id, !s.star) }) {
        val said = if (s.star) "${s.name} removed from your channels" else "${s.name} added to your channels"
        if (full) banner.show(airing(), said) else home.say(said)
    }

    private val facts: Runnable = object : Runnable {
        override fun run() { typed.facts = backdrop.clip?.signal?.said().orEmpty().ifEmpty { listOf("Picture" to "None yet") }; Hub.main.postDelayed(this, 1_000) }
    }

    // Having the screen go as fast as what's on.

    /** The channels it's wanted for, as most would be the worse for it: the screen goes dark for a moment each time. */
    private val matches get() = Hub.prefs.getStringSet(MATCH, null).orEmpty()
    private fun matched(card: Card) = LiveCards.channel(card) in matches
    private val frames get() = backdrop.clip?.signal?.frames ?: 0f
    private var looks = 0

    /** Only once they've stayed on it for a few seconds, so that nobody going from one channel to another ever waits for it. */
    private fun suit() {
        Hub.main.removeCallbacks(suiting)
        looks = 0
        if (on?.let(::matched) == true || home.tempo.changed) Hub.main.postDelayed(suiting, STAY_MS)
    }

    private val suiting: Runnable = object : Runnable {
        override fun run() {
            val c = on?.takeIf { full } ?: return
            // They're in the middle of something, or there's no telling yet.
            val busy = live.paused || aim != null || panel.open || others.open || digits.isNotEmpty()
            if (busy || !director.onAir || frames <= 0f) { if (busy || looks++ < LOOKS) Hub.main.postDelayed(this, 1_000); return }
            if (matched(c)) { if (!home.tempo.never) home.tempo.match(frames, backdrop.clip) } else if (!home.tempo.fits(frames)) home.tempo.rest(backdrop.clip)
        }
    }

    /** They want it for what's on, or no longer do. That's worth doing at once. */
    private fun match() {
        val c = on ?: return
        val tempo = home.tempo
        val yes = !matched(c)
        Hub.prefs.edit().putStringSet(MATCH, LiveCards.channel(c).let { if (yes) matches + it else matches - it }).apply()
        val said = when {
            !yes -> if (tempo.changed) "The screen is going back to normal" else "The screen won\u2019t change for this channel"
            tempo.never -> "Your TV\u2019s display settings say never to match"
            frames <= 0f -> "The screen will match this channel in a moment"
            tempo.fits(frames) -> "The screen already matches this channel"
            tempo.match(frames, backdrop.clip) -> "Matching the screen to this channel"
            else -> "Your TV can\u2019t match this channel"
        }
        if (!yes) tempo.rest(backdrop.clip) else if (frames <= 0f) suit()
        banner.show(airing(), said)
    }

    // Going to sleep, and whether anybody is still there.

    private var bedtime = 0L
    private val warn = Runnable { unaim(); if (full) banner.show(airing(), "Off in 1 minute   Hold [OK] Change", stays = true) else home.say("Off in 1 minute") }
    private val night = Runnable { bedtime = 0; Hub.live.happened.tryEmit(Payloads.event("sleep")); off() }
    private fun bed(minutes: Int) {
        Hub.main.removeCallbacks(warn)
        Hub.main.removeCallbacks(night)
        bedtime = if (minutes <= 0) 0 else SystemClock.elapsedRealtime() + minutes * 60_000L
        Hub.live.bedtime.value = if (minutes <= 0) 0 else System.currentTimeMillis() + minutes * 60_000L
        if (minutes <= 0) return
        Hub.main.postDelayed(warn, (minutes - 1) * 60_000L)
        Hub.main.postDelayed(night, minutes * 60_000L)
    }

    // From somewhere other than the remote.

    /** Does what a button in Home Assistant says, or a remote on a phone. False when there's nothing on for it to be about. */
    private fun asked(what: String, how: String): Boolean {
        val c = on ?: return false
        if (what == LiveLink.MINE) { rightful(); return true }
        lasting()
        unaim()
        // What's changed is looked at, so it has the screen again.
        if (what !in QUIET && !full) { if (page.open) { val corner = small; shut(); if (corner) grow() } else grow() }
        when (what) {
            "up" -> hop(1)
            "down" -> hop(-1)
            "previous_channel" -> swap()
            "live" -> if (live.past || live.paused) live.back()
            "stop" -> off()
            "pause" -> if (live.paused) resume() else pause()
            "play" -> if (live.paused) resume()
            "hold" -> if (!live.paused) pause()
            "on" -> skip(STEP_MS)
            "back" -> skip(-STEP_MS)
            "stream" -> if (LiveCards.channel(c) == how) afresh(c)
            // How live TV leaves the house has changed, so what's on does too.
            LiveLink.AGAIN -> if (!live.past && !live.paused) afresh(c)
            "sleep" -> { bed(how.toIntOrNull() ?: 0); if (full) banner.show(airing(), if (bedtime == 0L) "Sleep timer off" else "Off in $how minutes") }
        }
        return true
    }

    /** Hours without a press, and it gives the TV account its stream back rather than play all night. */
    private val still = Runnable { if (on != null) { unaim(); if (full) banner.show(airing(), ASK, stays = true) else home.say(ASK); Hub.main.postDelayed(gone, ANSWER_MS) } }
    private val gone = Runnable { off() }
    fun lasting() {
        Hub.main.removeCallbacks(still)
        Hub.main.removeCallbacks(gone)
        val hours = Hub.live.patience
        if (on != null && hours > 0) Hub.main.postDelayed(still, hours * 3_600_000L)
    }

    // The guide.

    /** Opens it over whatever is there, on the channel that is on, or the one the highlight is on, or at the top of [list]. */
    fun open(list: String? = null) {
        if (page.open && !ball) return
        val from = on ?: home.highlighted()
        desk.open(from?.let(LiveCards::channel), list)
        spread(views.guide)
    }

    /** Opens the football over whatever is there, at the match called [id] if there is one. */
    fun football(id: String? = null) {
        if (page.open && ball) { if (id != null) { fixtures.open(id); page.lay() }; return }
        fixtures.open(id)
        spread(views.football)
    }

    private fun spread(next: Spread) {
        val over = page.takeIf { it.open }
        tidy()
        if (next === views.football) fromMatch = false else noMatch()
        page = next
        next.show(over)
        over?.close()
        if (next.covered) quiet()
        if (over === views.football) fixtures.close()
        views.corner.away()
        views.lines.clear()
        // What somebody put on goes to the corner. Anything else only does for the guide, which has a use for it.
        if (on != null || !ball) backdrop.tuck(page.nook.at)
        peek()
    }

    /** Back to what it was opened over. */
    fun shut() {
        if (!page.open) return
        type("")
        shutPage()
        if (on == null) { director.hush(); backdrop.blank(); backdrop.tuck(null, 0); return if (home.under) home.redraw() else home.back(null, quietly = false) }
        if (small) { backdrop.tuck(Nook.HOME.at); mark(); return if (home.under) home.redraw() else home.back(on, quietly = false) }
        backdrop.tuck(null)
        banner.show(airing())
        suit()
    }

    /** What's in the corner of the guide: the channel that is on, or the one the highlight is on, without its sound. */
    private fun peek() {
        if (ball) { shows = on; page.corner = on?.let { it.big.ifEmpty { it.title } }; return round() }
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
        if (page.open) { if (!ball) page.lay(); peek() }
        mark()
        if (full) banner.change(airing(aim ?: on))
        if (others.open && dial == null) { val i = desk.nav.rows.indexOfFirst { it.id == LiveCards.channel(on ?: return) }.coerceAtLeast(0); others.change(desk.nav.rows.subList((i - NEAR).coerceAtLeast(0), minOf(desk.nav.rows.size, i + NEAR * 2)).map { desk.card(it) }) }
    }

    /** True if the highlight moved. */
    fun move(dir: Dir): Boolean {
        page.note = ""
        if (ball) { if (!fixtures.nav.move(dir)) return false; fixtures.moved(); page.lay(); return true }
        if (!desk.move(dir)) return false
        moved()
        return true
    }

    /** OK, once it's let go of or has been held. */
    fun press(long: Boolean) {
        if (ball) return match(long)
        if (digits.isNotEmpty()) return number()
        val nav = desk.nav
        if (nav.choosing) {
            if (long) return
            if (nav.group == Listings.SOURCES) return sources()
            move(if (nav.side) Dir.RIGHT else Dir.DOWN)
            return
        }
        val s = nav.dial ?: return
        if (long) return about(s)
        val show = nav.show
        val card = desk.card(s)
        when (nav.words.does(show, s, System.currentTimeMillis(), if (show == null) GuideWords.Bell.NONE else Hub.live.bell(s.id, show.start))) {
            GuideWords.Does.WATCH -> { if (on?.id == card.id && !live.past) { if (small) { shutPage(); grow() } else shut() } else watch(card) }
            GuideWords.Does.REPLAY -> replay(card, show!!)
            GuideWords.Does.REMIND -> remind(card, show!!, on = true, every = false)
            GuideWords.Does.ALWAYS -> remind(card, show!!, on = true, every = true)
            GuideWords.Does.FORGET -> remind(card, show!!, on = false, every = true)
            GuideWords.Does.NOTHING -> Unit
        }
    }

    private fun remind(card: Card, show: Show, on: Boolean, every: Boolean) =
        Hub.live.remind(card, show.start, on, every) { ok -> views.guide.fresh(); if (!ok) home.say(AGAIN) }

    /** OK, in the football. */
    private fun match(long: Boolean) {
        val nav = fixtures.nav
        val m = nav.match
        val c = nav.club
        if (long) return nav.lead?.let { l -> fixtures.card(l.id)?.let(::about) } ?: Unit
        fun remind(on: Boolean, every: Boolean) = fixtures.remind(m!!, on, every) { ok -> if (!ok) home.say(AGAIN) }
        when (nav.does) {
            FootballNav.Does.LOOK -> nav.shown?.let(fixtures::look)
            FootballNav.Does.CLUB -> nav.pointed?.let(nav::open)
            FootballNav.Does.WATCH -> (nav.lead ?: nav.best)?.let { put(it.id) }
            FootballNav.Does.REMIND -> remind(on = true, every = false)
            FootballNav.Does.ALWAYS -> remind(on = true, every = true)
            FootballNav.Does.FORGET -> remind(on = false, every = false)
            FootballNav.Does.NEVER -> remind(on = false, every = true)
            FootballNav.Does.SUPPORT, FootballNav.Does.DROP -> c?.let { fixtures.support(it, nav.does == FootballNav.Does.SUPPORT) { ok -> if (!ok) home.say(AGAIN) } }
            FootballNav.Does.BACK -> fixtures.back()
            FootballNav.Does.NOTHING -> if (m == null && c == null) nav.move(Dir.DOWN)
        }
        page.lay()
    }

    /** One of the channels a match may be on. Up and down go through the others. */
    private fun put(id: String) {
        val m = fixtures.nav.match ?: return
        val card = fixtures.card(id) ?: return
        fixtures.chose(m)
        if (on?.id == card.id && !live.past) { fromMatch = true; if (small) { shutPage(); grow() } else shut() } else {
            watch(card, fixtures.cards(), match = true)
        }
    }

    /** Every other button, while the guide is open. */
    fun key(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN) return e.keyCode in ABOUT
        val first = e.repeatCount == 0
        page.note = ""
        if (ball) {
            when (e.keyCode) {
                in BACK -> if (first) { if (fixtures.back()) page.lay() else shut() }
                KeyEvent.KEYCODE_GUIDE -> if (first) open()
                KeyEvent.KEYCODE_MEDIA_STOP -> if (first && on != null) stop()
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> if (first) match(long = true)
                else -> return e.keyCode in ABOUT
            }
            return true
        }
        when (e.keyCode) {
            in BACK -> if (first) { if (digits.isNotEmpty()) type("") else if (!desk.nav.current) { desk.now(); moved() } else if (desk.choose()) moved() else shut() }
            KeyEvent.KEYCODE_GUIDE -> if (first) shut()
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { desk.page(-1); moved() }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { desk.page(1); moved() }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_NEXT -> { desk.jump(1); moved() }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { desk.jump(-1); moved() }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) { desk.now(); moved() }
            KeyEvent.KEYCODE_MEDIA_STOP -> if (first && on != null) stop()
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> if (first && !desk.nav.choosing) desk.nav.dial?.let(::about)
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> if (first && digits.length < 5) type(digits + (e.keyCode - KeyEvent.KEYCODE_0))
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> if (first && digits.length < 5) type(digits + (e.keyCode - KeyEvent.KEYCODE_NUMPAD_0))
            else -> return false
        }
        return true
    }

    // Lists over the guide: a channel's own, and the provider's.

    /** Everything there is to do with [card], which is a channel, from the menus. */
    fun about(card: Card) = about(station(card) ?: Station(LiveCards.channel(card), 0, card.big.ifEmpty { card.title }, card.logo, star = Hub.live.mine.any { it.id == card.id }))

    private var subject: Station? = null
    private var evenings = emptyList<Pair<String, Long>>()
    private var found = emptyList<Feed>()
    private var theirs = emptyList<dev.sysmoon.harbour.core.Group>()

    private fun about(s: Station) {
        subject = s
        evenings = if (page.open && !ball) desk.nav.evenings() else emptyList()
        found = emptyList()
        home.choose("station", s.name, if (s.number > 0) "Channel ${s.number}" else "", station())
        Hub.live.ask("A channel's streams", { it.feeds(s.id) }) { all -> if (subject?.id == s.id && !all.isNullOrEmpty()) { found = all; home.choose("station", s.name, if (s.number > 0) "Channel ${s.number}" else "", station(), -1) } }
    }

    private fun station(): List<Choice> = subject?.let { s -> listOfNotNull(
        Choice("watch", "Watch it now"),
        Choice("star", if (s.star) "Remove from your channels" else "Add to your channels"),
        if (evenings.isEmpty()) null else Choice("evening", "Go to an evening"),
        if (found.size > 1) Choice("streams", "Choose its stream", found.firstOrNull { it.picked }?.let { "Your pick" } ?: "The best of ${found.size}") else null,
        // That's from everybody, so it's not a child's to do.
        if (child) null else Choice("hide", "Hide this channel")) }.orEmpty()

    /** What its panel is on, when that's open. */
    val spoken: String get() = if (panel.open) panel.spoken else if (football) views.football.spoken else if (guide) views.guide.spoken else ""

    private fun sources() {
        home.choose("sources", Listings.SOURCES.name, "As your provider lists them", listOf(Choice("wait", "One moment")))
        desk.sources { all -> theirs = all.orEmpty(); home.choose("sources", Listings.SOURCES.name, "As your provider lists them", if (all.isNullOrEmpty()) listOf(Choice("wait", if (all == null) "They can\u2019t be had just now" else "Nothing here yet")) else all.map { Choice(it.id, it.name, "${it.count}") }, -1) }
    }

    /** What was picked from a list of [kind]. False when it isn't one of these. */
    fun chose(kind: String, id: String): Boolean {
        val s = subject
        when (kind) {
            "station" -> when (id) {
                "watch" -> { home.chosen(); s?.let { if (football) put(it.id) else watch(desk.card(it)) } }
                "star" -> { home.chosen(); s?.let(::star) }
                "evening" -> home.choose("evening", "Go to", "", evenings.mapIndexed { i, (name, _) -> Choice("$i", name) })
                "streams" -> home.choose("feed", "Choose its stream", "The others are tried if it won\u2019t play", feeds(found), found.indexOfFirst { it.picked }.let { if (it < 0) 0 else it + 1 })
                "hide" -> home.choose("hide", "Hide ${s?.name}?", "Bring it back from Live TV in settings.", listOf(Choice("keep", "Keep it"), Choice("hide", "Hide it")))
            }
            "evening" -> { home.chosen(); evenings.getOrNull(id.toIntOrNull() ?: -1)?.let { desk.goTo(it.second); moved() } }
            "feed" -> { home.chosen(); s?.let { st -> pick(desk.card(st), id.ifEmpty { null }) } }
            "hide" -> { home.chosen(); if (id == "hide" && s != null) { if (on?.let(LiveCards::channel) == s.id) leave(); Hub.live.altered("Hiding a channel", { it.hide(s.id, true) }) { home.say("${s.name} is hidden") } } }
            "sources" -> { if (id == "wait") return true; home.chosen(); theirs.firstOrNull { it.id == id }?.let { desk.look(it); moved() } }
            else -> return false
        }
        return true
    }

    fun forget() { Hub.live.asked = null; Hub.live.signal = { null }; for (r in arrayOf(landing, seen, facts, commit, still, gone, warn, night, stay, suiting)) Hub.main.removeCallbacks(r); desk.changed = {}; fixtures.changed = {}; fixtures.close() }

    /** A picture has come that may be one of the football's, or the guide's in a skin that has them there. */
    fun arrived() { if (page.open) page.invalidate() }

    companion object {
        const val LAST = "live.last"
        /** Long enough to read what's on it, and to think about it. */
        private const val AIM_MS = 10_000L
        private const val OFFER_MS = 5_000L
        /** Asked for from elsewhere, these needn't disturb whoever is in the menus. */
        private val QUIET = setOf("sleep", "stop", LiveLink.AGAIN)
        private const val HOW = "live.picture"
        private const val MATCH = "live.match"
        /** Longer than anybody stops on a channel they're only going past. */
        private const val STAY_MS = 4_000L
        /** How many more seconds a channel has to show how fast it goes. */
        private const val LOOKS = 30
        private const val AGAIN = "That didn\u2019t work. Try again."
        private const val ASK = "Still watching? Press any button."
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

        /** A child has their own. */
        private val kept get() = Hub.silo.profile?.takeIf { it.child }?.let { "$LAST.${it.id}" } ?: LAST
        fun last(): Card? = Hub.prefs.getString(kept, null)?.let { runCatching { Card.list(it).firstOrNull() }.getOrNull() } ?: Hub.live.mine.firstOrNull()
    }
}
