package dev.sysmoon.harbour.link

import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Group
import dev.sysmoon.harbour.core.GuideNav
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Station

/**
 * What's in the TV guide: the lists of channels, who is in the one that's showing, and what they have on. Main thread, and nothing here
 * waits for anything: what's known is shown, and the rest is asked for around it. It outlives the page, so the next time it opens it's all there.
 */
class Listings(private val telly: () -> Telly, private val clock: () -> Long = System::currentTimeMillis) {
    val nav = GuideNav(clock = clock)
    /** Something has come. */
    var changed: () -> Unit = {}
    /** Nothing has been heard yet, so an empty guide isn't one with nothing in it. */
    var waiting = true
        private set

    private val kept = HashMap<String, List<Station>>()
    /** The part of the day each channel's listings are known for. */
    private val known = HashMap<String, Long>()
    private var asks = 0
    /** A category of the provider's own, while it's the one being looked at. It isn't among the lists otherwise. */
    private var extra: Group? = null
    private var asked = 0L
    /** Opened before there were any channels, so there was nowhere to put the highlight, and what it was to be on. */
    private var early = false
    private var sought: String? = null
    /** The channel that's on, when it's in none of the lists that have been looked at. */
    private var met: Station? = null

    /** Everything again, with what's here staying up until it comes. */
    fun refresh() {
        asked = clock()
        known.clear()
        val on = met?.id
        work {
            val lists = it.lists()
            val again = on?.let(it::station)
            val until = it.until()
            val sources = lists.isNotEmpty() && it.raw;
            {
                waiting = false
                if (again != null && met?.id == on) met = again
                nav.until = until
                nav.setLists(lists + listOfNotNull(extra) + if (sources) listOf(SOURCES) else emptyList())
                kept.keys.retainAll(nav.lists.mapTo(HashSet()) { l -> l.id })
                load(afresh = nav.rows.isEmpty())
            }
        }
    }

    /** Somebody else is watching, and these were the last person's channels. */
    fun forget() {
        kept.clear()
        known.clear()
        told.clear()
        extra = null
        met = null
        sought = null
        early = false
        asks++
        asked = 0
        waiting = true
        nav.setLists(emptyList())
        nav.setRows(emptyList(), on = null, afresh = true)
    }

    /** Ready before anyone opens it, and not asked again for a while. */
    fun warm() { if (clock() - asked > STALE_MS) refresh() }

    /** On its way in: at what's on now, on [channel] if there is one, or at the top of [list]. */
    fun open(channel: String?, list: String? = null) {
        nav.toNow()
        early = nav.rows.isEmpty()
        sought = null
        if (list != null) {
            if (nav.choose(list)) load(afresh = true, on = null)
            nav.choose(false)
        } else if (channel == null || !nav.find(channel)) {
            if (channel != null) { if (kept.isEmpty()) sought = channel else seek(channel) }
            nav.choose(false)
        }
        refresh()
        want()
    }

    fun move(dir: Dir): Boolean {
        val was = nav.group?.id
        early = false
        sought = null
        if (!nav.move(dir)) return false
        if (nav.group?.id != was) load(afresh = true)
        want()
        return true
    }
    fun page(by: Int) = nav.page(by).also { want() }
    fun jump(by: Int) = nav.jump(by).also { want() }
    fun goTo(at: Long) { nav.goTo(at); want() }
    fun number(n: Int) = nav.number(n).also { want() }
    fun hop(by: Int): Station? = nav.hop(by).also { want() }
    fun now() { nav.toNow(); want() }

    /** The channel called [id], wherever it's known from. */
    fun station(id: String): Station? = nav.dial?.takeIf { it.id == id } ?: nav.rows.firstOrNull { it.id == id } ?: kept.values.firstNotNullOfOrNull { l -> l.firstOrNull { it.id == id } } ?: met?.takeIf { it.id == id }

    /** [channel] is on. Its number, whether it keeps recordings and what it's showing are asked for if the guide hasn't had cause to know them yet. */
    fun meet(channel: String) {
        val now = clock()
        val had = station(channel)
        if (had != null && nav.shows[had.key].orEmpty().any { now in it.start until it.stop }) return
        val part = Math.floorDiv(now, PART_MS)
        work {
            val s = had ?: it.station(channel)
            val shows = s?.let { s -> it.listings(listOf(s.key), (part - 1) * PART_MS, (part + 3) * PART_MS)[s.key] }.orEmpty();
            { if (s != null) { met = s; nav.setShows(mapOf(s.key to shows)); known[s.key] = part } }
        }
    }

    /** To [channel] in whichever list has it: it's in none of the shorter ones, or one that isn't showing. The list with everything has it if any does. */
    fun seek(channel: String) {
        val list = kept.entries.firstOrNull { (id, all) -> id != RECENT && all.any { it.id == channel } }?.key ?: ALL
        if (nav.choose(list)) load(afresh = true, on = channel)
    }

    /** The first channels are here. */
    private fun settle() {
        if (!early || nav.rows.isEmpty()) return
        val c = sought
        sought = null
        if (c != null && !nav.find(c)) { val list = nav.group?.id; seek(c); if (nav.group?.id != list && nav.dial?.id != c) return }
        early = false
        nav.choose(false)
    }

    /** Up to the lists from wherever it is, which can be hundreds of channels down one. False when there's only the one. */
    fun choose(): Boolean {
        if (nav.choosing || nav.lists.size < 2) return false
        early = false
        sought = null
        nav.choose(true)
        return true
    }

    fun tick(was: Long) { nav.tick(was); want() }

    /** One of the provider's own categories, after the others. */
    fun look(into: Group) {
        extra = into
        nav.setLists(nav.lists.filter { it.id != SOURCES.id && !it.id.startsWith(SOURCE) } + into + SOURCES, on = into.id)
        load(afresh = true)
        changed()
    }

    fun sources(found: (List<Group>) -> Unit) = work { val all = it.sources(); { found(all) } }

    private fun load(afresh: Boolean, on: String? = nav.dial?.id) {
        val list = nav.group?.id ?: return nav.setRows(emptyList())
        if (list == SOURCES.id) { nav.setRows(emptyList(), afresh = true); return changed() }
        val had = kept[list]
        if (afresh && had != null) { nav.setRows(had, on, afresh = true); want() }
        work(still = { nav.group?.id == list }) {
            val all = it.stations(list);
            {
                kept[list] = all
                if (nav.group?.id == list) { nav.setRows(all, if (afresh && had == null) on else nav.dial?.id, afresh = afresh && had == null); settle(); want() }
            }
        }
        changed()
    }

    /** What the channels showing have on, and those near them, for the hours that are showing and some either side. */
    private fun want() {
        val part = Math.floorDiv(nav.from, PART_MS)
        val rows = nav.rows
        fun near(by: Int) = rows.subList((nav.top - by).coerceIn(0, rows.size), (nav.top + GuideNav.PAGE + by).coerceIn(0, rows.size))
        if (near(NEAR).all { known[it.key] == part }) return
        val keys = near(FAR).mapTo(LinkedHashSet()) { it.key }.filter { known[it] != part }
        val mine = ++asks
        val since = asked
        work(still = { mine == asks }) {
            val got = it.listings(keys, (part - 1) * PART_MS, (part + 3) * PART_MS);
            {
                if (nav.shows.size > MOST) { nav.tidy(); known.keys.retainAll(nav.shows.keys) }
                nav.setShows(keys.associateWith { k -> got[k].orEmpty() })
                if (since == asked) keys.forEach { k -> known[k] = part }
            }
        }
    }

    /** What's said about programmes, by channel and when they start, where it doesn't come with the guide. */
    private val told = object : LinkedHashMap<String, String>(64, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>) = size > MOST }
    private var asking: Runnable? = null

    /** What there is to say about [p]. If that has to be asked for, it's nothing for now, and [changed] says when it has come. */
    fun about(s: Station, p: Show): String {
        if (p.about.isNotEmpty()) return p.about
        val key = "${s.id} ${p.start}"
        told[key]?.let { return it }
        // Not for every one that's only gone past.
        asking?.let(Hub.main::removeCallbacks)
        asking = Runnable {
            val from = telly()
            Hub.pages.execute {
                val said = runCatching { from.about(s.id, p.start) }.onFailure { Log.w("Harbour", "About a programme: ${it.message}") }.getOrDefault("")
                Hub.main.post { if (from === telly()) { told[key] = said; if (said.isNotEmpty()) changed() } }
            }
        }.also { Hub.main.postDelayed(it, PAUSE_MS) }
        return ""
    }

    /** A channel in the guide as a card, saying what it has on. */
    fun card(s: Station, i: Int = nav.rows.indexOf(s)): Card {
        val now = clock()
        val all = nav.row(s)
        val at = all.indexOfFirst { now in it.start until it.stop }
        val card = LiveCards.channel(maxOf(i, 0), s.id, s.name, s.logo, s.number)
        val on = all.getOrNull(at) ?: return card
        val next = all.getOrNull(at + 1)?.takeIf { it.start <= on.stop + 300_000 }
        return LiveCards.on(listOf(card), mapOf(card.id to LiveCards.Showing(on.title, on.start, on.stop, next?.title.orEmpty(), next?.stop ?: 0)), now, nav.words::clock).single()
    }

    /** [ask] on a worker, and then what it gives back here, unless somebody else is watching by then. Nothing is asked if by then it's not [still] wanted. */
    private fun work(still: () -> Boolean = { true }, ask: (Telly) -> () -> Unit) {
        val from = telly()
        Hub.listings.execute {
            if (!still()) return@execute
            val then = try { ask(from) } catch (e: Exception) { Log.w("Harbour", "The guide: ${e.message}"); return@execute }
            Hub.main.post { if (from === telly()) { then(); changed() } }
        }
    }

    companion object {
        private const val PAUSE_MS = 250L
        const val ALL = "all"
        const val RECENT = "recent"
        const val SOURCE = "source:"
        /** The way in to the provider's own categories, of which there can be hundreds. */
        val SOURCES = Group("sources", "Provider\u2019s own lists")
        private const val PART_MS = 3 * 3_600_000L
        private const val NEAR = 8
        private const val FAR = 30
        private const val MOST = 800
        private const val STALE_MS = 10 * 60_000L
    }
}
