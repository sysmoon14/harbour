package dev.sysmoon.harbour

import android.content.Context
import android.graphics.Bitmap
import dev.sysmoon.harbour.core.About
import dev.sysmoon.harbour.core.Actor
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Cast
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Extra
import dev.sysmoon.harbour.core.Episode
import dev.sysmoon.harbour.core.GameCards
import dev.sysmoon.harbour.core.Here
import dev.sysmoon.harbour.core.Mix
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Series
import dev.sysmoon.harbour.core.SiloFacts
import dev.sysmoon.harbour.core.Stop
import dev.sysmoon.harbour.core.Story
import dev.sysmoon.harbour.core.Wanted
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.link.CatchUp
import dev.sysmoon.harbour.play.Bill
import dev.sysmoon.harbour.play.Frames
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.DetailsPage
import dev.sysmoon.harbour.ui.DetailsPage.Button
import dev.sysmoon.harbour.ui.DetailsPage.Pick
import dev.sysmoon.harbour.ui.DetailsPage.Sheet
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Plan
import dev.sysmoon.harbour.ui.RecapPage
import java.io.File

/** Looks after a title's own page: finds out what goes on it, and does what's pressed there. */
class Details(private val context: Context, private val home: Home) {
    interface Home {
        /** Plays it now. [file] is the copy they chose, if they did. */
        fun play(card: Card, fresh: Boolean = false, file: String = "")
        /** Where there may be a picture of it to go behind everything, and that picture if it's up already. */
        fun behind(card: Card): Pair<File?, Bitmap?>
        /** Something that isn't here, which could be asked for. */
        fun wish(w: Wanted)
        /** Any episode of it, and then the others. */
        fun shuffle(card: Card, mix: Mix)
        /** OK was held on something like it. */
        fun held(card: Card)
        /** Whatever is wanted too seldom for a button, after [first]. [card] is what would play, and [whole] the film or the show itself. */
        fun more(card: Card?, whole: Card, first: List<Choice>)
        /** Whether there's any of that just now. */
        fun seldom(card: Card?, whole: Card): Boolean
        /** Plays something that's on YouTube, here. [names] are what it's called there, and then any others to try if it won't play. */
        fun tube(card: Card, names: List<String>)
        fun choose(kind: String, title: String, hint: String, choices: List<Choice>, start: Int)
        /** Keeps it, or lets it go again, if it's about to be deleted. */
        fun keep(card: Card)
        /** Takes it out of what they've watched, once they've said they're sure. */
        fun forget(card: Card)
        fun say(what: String)
        /** For a game: closes it on the PC, or opens how they all look. */
        fun game(what: String, card: Card)
        /** The same title, with something changed about it. */
        fun changed(card: Card)
    }

    private val frames = Frames(File(context.cacheDir, "page")) { redraw() }
    val page = DetailsPage(context, Hub.art, frames::at, frames::missing)
    /** What somebody in it is known for, along the bottom. */
    val bill = Bill(context, frames::at, frames::missing)
    /** What has happened so far, over all of that. */
    val recap = RecapPage(context, Hub.art, frames::at, frames::missing)
    val open get() = page.open
    private val silo get() = Hub.silo
    /** Nothing on a child's pages is from YouTube. */
    private val young get() = silo.profile?.child == true

    private fun redraw() { page.invalidate(); bill.invalidate(); recap.invalidate() }

    fun open(card: Card) {
        shut()
        Hub.main.removeCallbacks(forget)
        val (file, up) = home.behind(card)
        // From a row on another title's page, the picture there is here already.
        val s = page.open(card, up ?: if (open && card.art.isNotEmpty()) frames.at(card.art) else null)
        s.play = card.takeIf { it.target.isNotEmpty() }
        s.sharp = up != null
        buttons(s)
        recall(s, s.play?.target.orEmpty())
        load(s)
        if (s.game) Hub.games.refresh(now = true) else silo.alike(id(s)) { all -> if (page.has(s) && !all.isNullOrEmpty()) { s.alike = all; page.lay(s) } }
        if (card.silo?.type == "movie") silo.box(id(s)) { box -> if (page.has(s) && box != null) { s.box = box.cards.filter { it.silo?.id != id(s) }; s.boxed = box.title; page.lay(s) } }
        if (up == null) picture(s, file)
    }

    /** What's behind it. One that's kept here is best, as that's what was behind its card. */
    private fun picture(s: Sheet, file: File?) = Hub.pictures.execute {
        val screen = context.resources.displayMetrics
        val b = file?.takeIf(File::exists)?.let { runCatching { Art.decode(it, screen.widthPixels, screen.heightPixels) }.getOrNull() }
        Hub.main.post { if (b != null) { s.sharp = true; hang(s, b) } else { s.searched = true; sharpen(s) } }
    }
    private fun hang(s: Sheet, b: Bitmap) { page.picture(s, b); if (recap.open && s === page.now) recap.behind = b }

    /** With none of ours, there's the one Silo has for it, once it has said where. */
    private fun sharpen(s: Sheet) {
        if (s.sharp || !s.searched || !s.told) return
        // What's on a game's card has its name on.
        val url = address(s)
        if (url.isEmpty()) return
        s.sharp = true
        Hub.art.wide(url, Art.WIDE, Art.WIDE * 9 / 16) { hang(s, it) }
    }

    private fun address(s: Sheet) = if (s.game) s.card.behind else s.about?.backdrop?.ifEmpty { null } ?: s.card.art
    /** Where Silo has the picture behind this page, if [card] is played from it. */
    fun art(card: Card): String = page.now?.takeIf { page.open && !it.game && card.silo?.run { series.ifEmpty { id } } == id(it) }?.let(::address).orEmpty()

    private fun id(s: Sheet) = s.card.silo?.let { it.series.ifEmpty { it.id } }.orEmpty()

    /** One series or one episode was pressed, and not because it's what comes next, so that's what plays until it has been watched. */
    private fun exact(s: Sheet) = s.card.silo?.let { it.from.isEmpty() && (it.type == "season" || it.type == "episode" && it.episode >= 0) } == true

    /** The film or the show itself, rather than whichever episode was pressed. */
    private fun whole(s: Sheet): Card = s.about?.card(s.card) ?: if (s.show) s.card.copy(position = 0.0, progress = -1f, silo = SiloFacts(id(s), "series", id(s))) else s.card

    // Finding out about it.

    /** [again] when something may have changed since: it has been watched, or marked. */
    private fun load(s: Sheet, again: Boolean = false) {
        if (s.game) return game(s)
        val f = s.card.silo ?: return
        val load = ++s.loads
        s.tastes = silo.tastes()
        val marks = s.marks
        if (again) s.recalls = ""
        if (s.show) {
            silo.series(id(s), s.about?.title ?: s.card.title) { all ->
                if (!page.has(s)) return@series
                s.counted = true
                // Something was marked while this was on its way, and it'll be asked for again after that.
                if (all != null && (s.marks == marks || s.seasons.isEmpty())) {
                    s.seasons = all
                    s.season = s.season?.let { had -> all.firstOrNull { it.number == had.number } ?: had }
                    // What plays may have been here first, without its series' name.
                    s.next?.takeIf { it.id == s.play?.target }?.let { s.play = card(s, it) }
                    page.lay(s)
                    await(s)
                }
                // Nobody has said which to start with, so it's the first.
                if (s.told && s.season == null) begin(s)
            }
            // A card from Carry on knows where it is, so its row needn't wait for anything else.
            if (!again && f.season >= 0) list(s, f.season, s.card.target)
        }
        silo.about(id(s)) { said ->
            if (!page.has(s) || s.loads != load) return@about
            s.told = true
            if (!s.recalled) Hub.main.postDelayed({ if (!s.recalled) { s.recalled = true; if (page.has(s)) buttons(s) } }, SOON)
            val had = s.about
            // It was marked while this was on its way, and they know best.
            val a = (if (said == null || had == null || s.marks == marks) said else said.copy(listed = had.listed, seen = had.seen, loved = had.loved, rated = had.rated))
                ?.let { if (young) it.copy(extras = it.extras.filter { x -> x.tube.isEmpty() }) else it }
            if (a == null) { if (!again) home.say(QUIET) } else s.about = a
            if (a != null && s.file !in a.copies.map { it.file }) { s.file = a.file; s.took = false }
            if (a != null && !s.show) { s.play = a.card(s.card); recall(s, id(s)) }
            page.lay(s)
            sharpen(s)
            buttons(s)
            if (s.show) {
                // Silo's idea of what's next is newer than the card's, once anything has been watched.
                val had = s.play?.target.orEmpty()
                // If they chose a series, what's next in the show may be in another. Its own episodes are on their way, and say what plays.
                val next = if (!again && f.type == "episode" && f.episode >= 0) "" else if (exact(s)) had else a?.plays.orEmpty().ifEmpty { had }
                if (next.isNotEmpty()) next(s, next, again) else if (s.season == null) begin(s) else if (again) list(s, s.season!!.number, s.play?.target.orEmpty())
            }
        }
    }

    /** A game's is mostly here already, and how it is with the PC changes by the minute. */
    private fun game(s: Sheet) {
        s.play = Hub.games.card(s.card)
        val g = Hub.games.game(s.card) ?: return
        Hub.games.about(g) { a -> if (page.has(s)) { s.about = a; s.told = true; page.lay(s); sharpen(s); buttons(s) } }
    }

    /** What can be done with a game. One that somebody else is playing can be tried all the same: they may have just finished. */
    private fun plays(s: Sheet): List<Button> {
        val c = s.play ?: s.card
        val on = GameCards.on(c)
        val taken = Hub.games.taken(c)
        val ready = GameCards.id(c) != null
        s.going = if (taken) Hub.games.whose(c) else if (ready || on) "" else c.meta.substringBefore(" \u00b7 ")
        return listOfNotNull(
            if (taken) Button("ask", "Check again", "again") else null,
            if (ready) Button("play", if (on) "Resume" else if (taken) "Play anyway" else "Play", DetailsPage.PLAY) else if (Hub.games.shop != null) Button("shop", "Open Steam on ${Hub.games.pc?.name}", "pad") else null,
            if (on) Button("close", "Close it", "cross") else null,
            if (ready) Button("looks", "Picture and sound", "gear") else null)
    }

    private fun begin(s: Sheet) {
        if (s.seasons.isNotEmpty()) return list(s, s.seasons.first().number, "")
        if (!s.counted && s.about != null) return
        // Nothing to choose from, so all it can do is say so.
        s.note = if (s.about == null) QUIET else BARE
        s.episodes = emptyList()
        page.lay(s)
        buttons(s)
    }

    /** [id] is the episode to play next. Which it is has to be known, as the button says so. */
    private fun next(s: Sheet, id: String, again: Boolean) { val load = s.loads; recall(s, id); silo.episode(id) { e ->
        if (!page.has(s) || s.loads != load) return@episode
        val was = s.play?.silo
        // The one they chose has been watched since, so now it's whatever follows it.
        if (e != null && again && exact(s) && e.seen && was?.id == e.id && !was.seen) {
            val after = s.episodes?.takeIf { s.season?.number == e.series }?.firstOrNull { it.number > e.last }?.id ?: s.about?.plays.orEmpty()
            if (after.isNotEmpty() && after != e.id) return@episode next(s, after, again)
        }
        if (e != null) follow(s, e)
        buttons(s)
        val on = s.season
        if (e != null && (on == null || on.number != e.series && !page.among(s))) list(s, e.series, id)
        else if (on == null) begin(s)
        else if (again) list(s, on.number, id)
    } }

    /** One of its series, with its name if it has one, whether or not Silo has said what there are. */
    private fun part(s: Sheet, n: Int): Series = s.seasons.firstOrNull { it.number == n } ?: Series(n, n == 0, called = silo.names(id(s))[n].orEmpty())
    private fun card(s: Sheet, e: Episode) = e.card(whole(s), part(s, e.series).called)
    /** [e] is what plays. */
    private fun follow(s: Sheet, e: Episode) { s.play = card(s, e); s.next = e; recall(s, e.id) }

    /** Finds out what's still to come of the series that's showing, once it's known which that is and what there is of it already. */
    private fun await(s: Sheet) {
        val r = s.season?.takeIf { it.id.isNotEmpty() } ?: return
        val here = s.episodes ?: return
        val mark = "${r.id} ${s.lists}"
        if (s.awaited == mark) return
        s.awaited = mark
        silo.coming(r, here.maxOfOrNull { it.last } ?: 0) { all -> if (page.has(s) && s.awaited == mark && all != null && all != s.coming) { s.coming = all; if (all.isNotEmpty() && s.note == BARE) s.note = ""; page.lay(s) } }
    }

    /** One series' episodes, with the highlight on [at] unless they're looking through them already. */
    private fun list(s: Sheet, n: Int, at: String) {
        val same = s.season?.number == n
        s.season = part(s, n)
        if (!same) { s.coming = emptyList(); s.awaited = "" }
        if (!same || s.episodes.isNullOrEmpty()) { s.episodes = null; s.note = "" }
        page.lay(s)
        val list = ++s.lists
        val marks = s.marks
        silo.episodes(id(s), n) { all ->
            if (!page.has(s) || s.season?.number != n || s.lists != list && !s.episodes.isNullOrEmpty()) return@episodes
            // What's there already is better than nothing.
            if ((all == null || s.marks != marks) && same && !s.episodes.isNullOrEmpty()) return@episodes
            val first = s.episodes == null
            s.episodes = all.orEmpty()
            s.note = if (all == null) QUIET else if (all.isEmpty() && s.coming.isEmpty()) BARE else ""
            page.lay(s)
            await(s)
            if (first || !page.among(s)) page.episode(s, all.orEmpty().let { l -> l.indexOfFirst { it.id == at }.takeIf { it >= 0 } ?: l.indexOfFirst { !it.seen }.coerceAtLeast(0) })
            // Until now there was only the card to go by, or nothing at all.
            all?.firstOrNull { it.id == s.play?.target }?.let { follow(s, it) } ?: if (s.play == null) all?.firstOrNull()?.let { follow(s, it) } else Unit
            buttons(s)
        }
    }

    /** Something has been watched, or marked, so what's here may have changed. If nothing has been said about it yet, this is still the first time of asking. */
    fun again() { page.now?.takeIf { open }?.let { load(it, again = it.told) } }

    /** It has been kept, or let go. */
    fun marked() { page.now?.takeIf { open }?.let(::buttons) }

    private fun buttons(s: Sheet) {
        if (s.game) return page.buttons(s, plays(s))
        val p = s.play
        val going = Hub.leaving.of(whole(s))
        s.going = going?.takeIf { !it.kept }?.let { Hub.leaving.leaves(it).note }.orEmpty()
        val a = s.about
        val started = p != null && p.position > 0
        // The rest wait until it's known whether this will be among them, so that it doesn't arrive under anybody's thumb.
        val sure = s.recalled || !silo.can(Story.RECAPS)
        // Which series it's in goes without saying while that's the one along the bottom.
        val which = p?.silo?.takeIf { it.type == "episode" && it.episode >= 0 }?.let { f ->
            // A long name would push the rest off the end.
            (if (f.season < 0 || s.season == null || s.season?.number == f.season) "" else " ${part(s, f.season).let { r -> r.called.takeIf { it.length in 1..24 } ?: r.copy(called = "").name.lowercase() }},") + " episode ${f.episode}" }.orEmpty()
        page.buttons(s, listOfNotNull(
            if (p != null || !s.told || s.show && s.episodes == null) Button("play", (if (started) "Resume" else "Play") + which, DetailsPage.PLAY) else null,
            if (started) Button("start", "From the start", "again") else null,
            // It's only said in full when it's been long enough for them to have forgotten.
            s.recaps?.takeIf { sure && p != null && it.worth && silo.can(Story.RECAPS) }?.let { Button("recap", "Catch me up", "recap", quiet = !it.away) }) + if (!sure) emptyList() else listOfNotNull(
            if (s.show && (p != null || !s.told)) Button("mix", "Shuffle", "shuffle") else null,
            if (s.told && going != null) Button("keep", if (going.kept) "Kept" else "Keep it", if (going.kept) "tick" else "clock") else null,
            if (a?.extras?.any { it.trailer } == true) Button("trailer", "Trailer", "film") else null,
            if (a != null) Button("want", "Watchlist", if (a.listed) "tick" else "plus") else null,
            if (a != null && !a.show && !young) Button("seen", if (a.seen) "Watched" else "Mark as watched", "tick") else null,
            if (a?.loved != null) Button("love", "Favourite", "heart", quiet = true, on = a.loved == true) else null,
            if (a != null && !young && silo.can("ratings")) Button(DetailsPage.RATE, if (a.rated > 0) About.stars(a.rated) else "Rate it", "star", quiet = true, on = a.rated > 0) else null,
            // All but the first wait until it's known what there will be, so that nothing arrives under anybody's thumb.
            if (s.told && (home.seldom(p, whole(s)) || marks(s).isNotEmpty() || past(s).isNotEmpty())) Button("more", "", "more") else null))
        // What's being gone over is what comes before something else by now.
        if (recap.open && s === page.now) { if (p?.target == catching?.id) recount() else done() }
    }

    // Catching up on what has happened so far.

    /** Finds out whether there's anything to go over before [id], which is what Play begins. That doesn't have any of it written. */
    private fun recall(s: Sheet, id: String) {
        if (id.isEmpty() || id == s.recalls || !silo.can(Story.RECAPS)) return
        s.recalls = id
        silo.recaps(id) { r ->
            if (!page.has(s) || s.recalls != id) return@recaps
            s.recalled = true
            // What there was before is better than nothing.
            if (r != null) s.recaps = r
            buttons(s)
        }
    }

    private var catching: CatchUp? = null
    /** The episodes of each series that it goes over, once they're here. */
    private val runs = HashMap<Int, List<Episode>?>()

    /** Somebody wants it, so whatever hasn't been written before is asked for. */
    private fun remember(s: Sheet) {
        val who = silo.profile ?: return
        val id = s.play?.target?.ifEmpty { null } ?: return
        catching?.end()
        runs.clear()
        val up = CatchUp(id, Hub.pages, silo.story(who)) { recount() }
        catching = up
        recap.open(story(s, up), s.picture)
        up.begin()
    }

    private fun recount() { val up = catching ?: return; val s = page.now ?: return; if (recap.open) recap.tell(story(s, up)) }
    private fun done(now: Boolean = false) { catching?.end(); catching = null; if (now) recap.shut() else recap.close() }

    private fun story(s: Sheet, up: CatchUp): RecapPage.Told {
        val w = whole(s)
        val p = s.play ?: w
        val at = up.all.recaps?.at?.takeIf { it > 0 } ?: p.position
        val called = silo.names(id(s)) + s.seasons.filter { it.called.isNotEmpty() }.associate { it.number to it.called }
        val e = s.next?.takeIf { it.id == p.target }
        val here = if (!s.show) Here(w.title, at = at) else if (e != null) Here.of(e, at, called) else Here("", p.silo?.season ?: -1, p.silo?.episode ?: -1, at, called)
        val stops = up.all.stops(here, up.covered.orEmpty()) { n -> episodes(s, n) ?: s.episodes?.takeIf { s.season?.number == n }.orEmpty() }
        val (place, into) = up.all.about(here, s.about?.let { a -> listOf(if (a.year > 0) "${a.year}" else "", a.kinds.take(2).joinToString(", ")).filter { it.isNotEmpty() }.joinToString(" \u00b7 ") }.orEmpty())
        return RecapPage.Told(w.copy(logo = s.wears.logo), place, into, s.buttons.firstOrNull { it.id == "play" }?.label ?: "Play", stops, stops.map { still(s, it) }, up.note, up.why)
    }

    /** The picture of one stop: nothing if it hasn't one of its own, or null while that isn't known. */
    private fun still(s: Sheet, stop: Stop): String? = if (!s.show || stop.series < 0) "" else episodes(s, stop.series)?.let { all -> all.firstOrNull { if (stop.now) it.number == stop.number else it.id == stop.id }?.picture(s.tastes).orEmpty() }

    /** What there is of series [n], which is asked for the first time. The skin that shows them one at a time has them as large as they come. */
    private fun episodes(s: Sheet, n: Int): List<Episode>? {
        if (n < 0 || n in runs) return runs[n]
        val large = Kit.skin.plan == Plan.FOCUS
        val here = s.episodes?.takeIf { !large && s.season?.number == n }
        runs[n] = here
        val up = catching
        if (here == null) silo.episodes(id(s), n, large) { all -> if (up != null && up === catching) { runs[n] = all.orEmpty(); recount() } }
        return here
    }

    /** Carries on with it, whether or not it has all been written. */
    private fun resume() {
        val up = catching
        page.now?.let { act(it, "play") }
        // It's over by the time they're back, as they'll have seen more of it. Not until it can't be seen going.
        Hub.main.postDelayed({ if (up === catching) done(now = true) }, 600)
    }

    // Doing what's pressed.

    fun move(dir: Dir): Boolean {
        if (recap.open) return recap.move(dir)
        if (page.now?.stars != null) { if (dir == Dir.LEFT || dir == Dir.RIGHT) page.star(dir == Dir.RIGHT); return true }
        if (!bill.open) return page.move(dir)
        when (dir) {
            Dir.LEFT, Dir.RIGHT -> bill.move(dir == Dir.RIGHT)
            Dir.UP -> if (!bill.back()) shut()
            Dir.DOWN -> return false
        }
        return true
    }

    /** False when there was nothing to go back from. */
    fun back(): Boolean {
        if (recap.open) { done(); return true }
        if (bill.open) { if (!bill.back()) shut(); return true }
        page.now?.takeIf { it.stars != null }?.let { it.stars = null; page.invalidate(); return true }
        val was = page.now
        if (!page.back()) return false
        val s = page.now
        if (s != null && s !== was) {
            if (page.bare(s)) { s.sharp = false; s.searched = false; home.behind(s.card).let { (file, up) -> if (up != null) hang(s, up) else picture(s, file) } }
            again()
        }
        return true
    }

    private fun shut() { bill.close(); page.aside = false; if (recap.open) done() }

    fun close() {
        if (!open) return
        shut()
        page.close()
        // Not until it has gone from the screen.
        Hub.main.postDelayed(forget, 600)
    }
    private val forget = Runnable { if (!open) { frames.end(); frames.tidy(); bill.empty() } }
    /** Nobody can see it, and something else needs the room. */
    fun trim() { page.trim(); if (!bill.open) bill.empty(); frames.trim() }
    fun end() { Hub.main.removeCallbacks(forget); catching?.end(); frames.close() }

    fun press() {
        val s = page.now ?: return
        if (recap.open) return resume()
        if (bill.open) return beyond()
        if (s.stars != null) return rate(s)
        when (val p = page.pick) {
            null -> Unit
            is Pick.Do -> act(s, p.id)
            is Pick.Watch -> if (p.episode.here) home.play(card(s, p.episode)) else home.say(p.episode.came)
            is Pick.Person -> known(s, p.who)
            is Pick.Look -> look(s, p.extra)
            is Pick.Title -> open(p.card)
            is Pick.Take -> { s.file = p.file; s.took = true; page.invalidate() }
            Pick.Seasons -> home.choose(SEASONS, whole(s).title, Prompt.line("[OK] Choose", "Hold [OK] More"), s.seasons.map { Choice("${it.number}", it.name, if (young) "" else it.far) }, s.seasons.indexOfFirst { it.number == s.season?.number }.coerceAtLeast(0))
        }
    }

    // Holding OK on part of a show, for whatever can be done with that part.

    fun hold() {
        val s = page.now ?: return
        if (recap.open || bill.open || s.game) return
        when (val p = page.pick) {
            is Pick.Watch -> if (p.episode.here) one(s, p.episode)
            Pick.Seasons -> run(s, s.season)
            is Pick.Title -> home.held(p.card)
            else -> Unit
        }
    }

    /** From the list of them. */
    fun hold(series: String) { page.now?.let { s -> run(s, s.seasons.firstOrNull { "${it.number}" == series }) } }

    private fun one(s: Sheet, e: Episode) {
        val run = s.seasons.firstOrNull { it.number == e.series }?.takeIf { it.id.isNotEmpty() }
        val all = listOfNotNull(
            Choice("play ${e.id}", if (e.at > 0) "Resume" else "Play"),
            if (e.at > 0) Choice("start ${e.id}", "From the start") else null,
            if (young) null else mark(e.id, "", !e.seen),
            if (young || run == null) null else mark(run.id, run.inside, !run.done),
            if (run == null) null else Choice("season ${run.id}", "Shuffle ${run.inside}"))
        // OK plays it without any of this.
        home.choose(PART, e.name, "${whole(s).title}, ${part(s, e.series).inside}", all, if (young) 0 else all.indexOfFirst { it.id.endsWith("seen ${e.id}") })
    }

    private fun run(s: Sheet, r: Series?) {
        if (r == null || r.id.isEmpty()) return
        home.choose(PART, r.name, listOf(whole(s).title, if (young) "" else r.far.replaceFirstChar(Char::lowercase)).filter { it.isNotEmpty() }.joinToString(", "), listOfNotNull(
            Choice("season ${r.id}", "Shuffle ${r.inside}"),
            if (young || r.done) null else mark(r.id, "", true),
            if (young || r.seen == 0) null else mark(r.id, "", false)), 0)
    }

    /** What can be marked from the top: the episode that's next, the series that's showing, and all of it. */
    private fun marks(s: Sheet): List<Choice> {
        val a = s.about?.takeIf { s.show && !young && (s.play != null || s.seasons.isNotEmpty()) } ?: return emptyList()
        val next = s.play?.silo?.takeIf { it.type == "episode" && it.episode >= 0 }
        val run = s.season?.takeIf { it.id.isNotEmpty() && s.seasons.size > 1 }
        val seen = s.seasons.sumOf { it.seen }
        val done = if (s.seasons.any { it.count > 0 }) s.seasons.all { it.done } else a.seen
        return listOfNotNull(
            next?.let { mark(it.id, (if (it.season < 0 || run == null || it.season == run.number) "" else "${part(s, it.season).inside}, ") + "episode ${it.episode}", !it.seen) },
            run?.let { mark(it.id, it.inside, !it.done) },
            if (done) null else mark(id(s), "the whole show", true),
            if (done || seen > 0) mark(id(s), "the whole show", false) else null)
    }

    /** Marking it as not watched leaves it among what they've watched, and this doesn't. */
    private fun past(s: Sheet): List<Choice> = if (young || s.game || s.about?.seen != true && s.seasons.none { it.seen > 0 }) emptyList() else listOf(Choice("forget ${id(s)}", HomeActivity.FORGET))

    private fun mark(id: String, what: String, on: Boolean) = Choice((if (on) "seen " else "unseen ") + id, listOf("Mark", what, if (on) "as watched" else "as not watched").filter { it.isNotEmpty() }.joinToString(" "))

    /** One of those was chosen: what to do, and to which. */
    fun does(what: String) {
        val s = page.now ?: return
        val id = what.substringAfter(' ')
        fun it() = s.episodes?.firstOrNull { it.id == id }?.let { card(s, it) }
        when (what.substringBefore(' ')) {
            "play" -> it()?.let { home.play(it) }
            "start" -> it()?.let { home.play(it.copy(position = 0.0), fresh = true) }
            "seen" -> if (id == id(s)) sure(s, true) else tick(s, id, true)
            "unseen" -> if (id == id(s)) sure(s, false) else tick(s, id, false)
            // They were asked, and they are.
            "all" -> tick(s, id, true)
            "none" -> tick(s, id, false)
            "season" -> home.shuffle(whole(s), Mix("season", id))
            "forget" -> home.forget(whole(s))
        }
    }

    private fun sure(s: Sheet, on: Boolean) = home.choose(PART, whole(s).title, LOST, sure((if (on) "all " else "none ") + id(s), on), 0)

    /** Marks one episode, a series, or the whole show. It's shown at once, and put back if Silo didn't agree. */
    private fun tick(s: Sheet, id: String, on: Boolean) {
        val was = Triple(s.about, s.seasons, s.episodes)
        val all = id == id(s)
        val run = s.seasons.firstOrNull { it.id == id }
        val one = s.episodes?.firstOrNull { it.id == id }
        fun put(about: About?, seasons: List<Series>, episodes: List<Episode>?) {
            s.about = about
            s.seasons = seasons
            s.season = s.season?.let { had -> seasons.firstOrNull { it.number == had.number } ?: had }
            s.episodes = episodes
            page.lay(s)
            buttons(s)
        }
        val marks = ++s.marks
        put(if (all) s.about?.copy(seen = on) else s.about,
            s.seasons.map { if (all || it.id == id) it.copy(seen = if (on) it.count else 0) else if (one != null && one.seen != on && it.number == one.series) it.copy(seen = (it.seen + if (on) 1 else -1).coerceIn(0, it.count)) else it },
            s.episodes?.map { if (all || it.id == id || run != null && it.series == run.number) it.copy(seen = on, at = 0.0) else it })
        silo.seen(whole(s).copy(silo = SiloFacts(id, "")), on) { ok ->
            if (!ok && s.marks == marks && page.has(s)) put(was.first, was.second, was.third)
            home.say(if (!ok) QUIET else if (on) "Marked as watched" else "Marked as not watched")
            if (ok && all) home.changed(whole(s))
            again()
        }
    }

    /** The remote's own button for it: whatever the highlight is on if that plays, and otherwise the title itself. */
    fun play() {
        val s = page.now ?: return
        if (recap.open) return resume()
        if (bill.open) { bill.film?.takeIf(::plays)?.let { home.play(it) }; return }
        when (val p = page.pick) {
            is Pick.Watch, is Pick.Look -> press()
            is Pick.Title -> if (plays(p.card)) home.play(p.card)
            else -> act(s, "play")
        }
    }

    /** It's here to be played. A show may not say which episode is next, and the player finds that out. */
    private fun plays(card: Card) = card.target.isNotEmpty() || card.silo != null

    /**
     * Which episode is next isn't known yet, though Silo can say. So there's no need to wait on this page for the rest of it: the player can be
     * opened with the show itself, and does its waiting there. Not for a series or an episode they chose, as what comes next needn't be that.
     */
    private fun soon(s: Sheet) = s.show && !exact(s) && (!s.told || !s.about?.plays.isNullOrEmpty())

    private fun act(s: Sheet, what: String) {
        val p = s.play
        val file = if (s.took) s.file else ""
        if (s.game) return when (what) {
            // From the remote's own button it could be one that isn't there to be played.
            "play" -> if (p != null && GameCards.id(p) != null) home.play(p) else Unit
            "shop" -> Hub.games.shop?.let { home.play(it) } ?: Unit
            "ask" -> { home.say("Asking Steam"); Hub.games.refresh(now = true) }
            else -> home.game(what, p ?: s.card)
        }
        when (what) {
            "play" -> if (p != null) home.play(p, file = file) else if (soon(s)) home.play(whole(s).copy(target = "")) else home.say(NOT_YET)
            "start" -> if (p != null) home.play(p.copy(position = 0.0), fresh = true, file = file)
            "recap" -> remember(s)
            "keep" -> home.keep(whole(s))
            "trailer" -> s.about?.extras?.filter { it.trailer }?.takeIf { it.isNotEmpty() }?.let { look(s, it.first(), it.drop(1)) }
            "want" -> mark(s, silo::want, { it.listed }, { a, on -> a.copy(listed = on) }, "Added to your watchlist", "Removed from your watchlist")
            "seen" -> mark(s, silo::seen, { it.seen }, { a, on -> a.copy(seen = on) }, "Marked as watched", "Marked as not watched")
            "love" -> mark(s, silo::love, { it.loved == true }, { a, on -> a.copy(loved = on) }, "Added to your favourites", "Removed from your favourites")
            // Something to start from, for the first time.
            "rate" -> { s.stars = s.about?.rated?.takeIf { it > 0 } ?: 6; page.invalidate() }
            "mix" -> home.shuffle(whole(s), Mix("series", id(s)))
            "more" -> home.more(p, whole(s), marks(s) + past(s))
        }
    }

    /** They've settled on so many stars. */
    private fun rate(s: Sheet) {
        val to = s.stars ?: return
        val was = s.about?.rated ?: 0
        fun put(n: Int) { s.marks++; s.about = s.about?.copy(rated = n); page.lay(s); buttons(s) }
        s.stars = null
        if (to == was) return page.invalidate()
        put(to)
        silo.rate(whole(s), to) { ok ->
            if (!ok) put(was)
            home.say(if (!ok) QUIET else if (to > 0) "You gave it ${About.stars(to)}" else "Your rating is gone")
            if (ok) home.changed(whole(s))
        }
    }

    /** Shown as done at once, and put back if Silo didn't agree. */
    private fun mark(s: Sheet, tell: (Card, Boolean, (Boolean) -> Unit) -> Unit, now: (About) -> Boolean, change: (About, Boolean) -> About, yes: String, no: String) {
        val a = s.about ?: return
        val on = !now(a)
        fun put(to: Boolean) { s.marks++; s.about = s.about?.let { change(it, to) }; page.lay(s); buttons(s) }
        put(on)
        tell(whole(s), on) { ok ->
            if (!ok) put(!on)
            home.say(if (!ok) QUIET else if (on) yes else no)
            if (ok) home.changed(whole(s))
        }
    }

    /** Another of its series was picked. */
    fun turn(to: String) { page.now?.let { s -> to.toIntOrNull()?.let { n -> if (n != s.season?.number) list(s, n, s.play?.target.orEmpty()) } } }

    /** YouTube doesn't let everything play outside it, so there can be [others] that would do as well. */
    private fun look(s: Sheet, x: Extra, others: List<Extra> = emptyList()) {
        val card = x.card(s.about ?: return)
        if (x.tube.isEmpty()) home.play(card) else home.tube(card, (listOf(x) + others).map { it.tube }.filter { it.isNotEmpty() })
    }

    // Who's in it, and what else they've been in.

    private fun known(s: Sheet, who: Actor) {
        val me = silo.profile ?: return
        val famed = silo.player.fame(me)
        val proof = silo.proof(me.id)
        val id = id(s)
        page.aside = true
        bill.only(who, famed)
        if (famed) frames.near(Wanted.PICTURES)
        Hub.pages.execute {
            if (famed) {
                val shown = runCatching { silo.player.known(who.id, who.name, id, if (s.show) id else "", me.id, proof) }.getOrNull()
                Hub.main.post { bill.answer(who, shown, if (shown == null) QUIET else NOTHING) }
            } else {
                val all = runCatching { silo.player.others(who.id, me.id, proof) }.getOrNull()
                Hub.main.post { bill.answer(who, Cast.others(all.orEmpty(), id, if (s.show) id else ""), if (all == null) QUIET else NOTHING) }
            }
        }
    }

    /** OK on something else they've been in. */
    private fun beyond() {
        val r = bill.role
        if (r == null || r.card != null) bill.film?.let(::open)
        else if (r.all.isNotEmpty()) bill.enter(r)
        else home.wish(r.wish().copy(can = bill.asks))
    }

    companion object {
        /** What the list of a show's series is called, for whoever hears what was picked from it. */
        const val SEASONS = "seasons"
        /** And what can be done with one of them, or with an episode. */
        const val PART = "part"
        /** Said before all of a show is marked. Nothing else knows which episodes they'd seen. */
        const val LOST = "This can\u2019t be undone, and you\u2019ll lose your place"
        /** And what they can say to it. [id] is the answer that does it. */
        fun sure(id: String, on: Boolean) = listOf(Choice("leave", "Leave it as it is"), Choice(id, "Mark every episode as ${if (on) "watched" else "not watched"}"))
        /** How long the rest of what there is to do waits to hear whether there's anything to go over. */
        private const val SOON = 1_500L
        private const val QUIET = "Silo isn't answering"
        private const val NOT_YET = "Silo is still finding the episode. Try again in a moment."
        private const val BARE = "Nothing to watch here"
        private const val NOTHING = "Nothing else with them in your library"
    }
}
