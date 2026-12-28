package dev.sysmoon.harbour.core

/** From the top of the screen to the bottom. The corner is where a channel carries on, if one is. */
enum class Zone { CORNER, TOP, TABS, RAIL, ROOM }
enum class Dir { LEFT, RIGHT, UP, DOWN }
data class Focus(val zone: Zone, val index: Int)

/**
 * Where the highlight is on the home screen, and where each press takes it.
 *
 * Plain arithmetic with no views, so a press never waits on a layout pass or a
 * focus search. A tab holds one or more shelves; each shelf remembers its card.
 *
 * The top row has [topCount] buttons, and one more after them for the room while there is one: see [setRoom].
 */
class HomeNav(private val tabCount: Int, private val topCount: Int) {
    var tab = 0
        private set
    var focus = Focus(Zone.RAIL, 0)
        private set

    /** [cards] and [shows] are only known of rows that came whole. */
    private class Line(val id: String, val count: Int, val cards: List<String> = emptyList(), val shows: List<String> = emptyList()) {
        /** Where the highlight starts. The TV guide is there to be stepped back to, not what a row is for, and so are the list of all that's leaving and the whole library. */
        val start = if (count > 1 && cards.firstOrNull() in DOORS) 1 else 0
    }
    private val rows = Array(tabCount) { emptyList<Line>() }
    private val onRow = IntArray(tabCount)
    /** By shelf, so rows that come back in another order still know their card. */
    private val lastCard = Array(tabCount) { HashMap<String, Int>() }
    private val hidden = BooleanArray(tabCount)
    private var room = false
    private var corner = false
    private var touched = false
    /** What they've just been watching. It was put first, but if they hardly began it's going back to where it was. Until the next press. */
    var held = ""

    /** Buttons along the top that this person doesn't have. */
    private var without = emptySet<Int>()
    /** How many buttons there are along the top. */
    private val tops get() = topCount + if (room) 1 else 0

    /** Which of the tab's shelves is showing. */
    val shelf: Int get() = onRow[tab]
    private val row: Line? get() = rows[tab].getOrNull(onRow[tab])
    /** The card the headline describes, even while the highlight is elsewhere. */
    val card: Int get() = row?.let { lastCard[tab][it.id] ?: it.start } ?: 0

    fun setCards(tab: Int, count: Int) = setShelves(tab, listOf("" to count))

    /** Each shelf's name for itself, and how many cards it has. Empty ones are left out. */
    fun setShelves(tab: Int, shelves: List<Pair<String, Int>>) = lay(tab, shelves.map { Line(it.first, it.second) }, false)

    /**
     * The same, knowing what is on them. The highlight goes wherever its card has gone: what has just been watched
     * comes back first in its row, or as that show's next episode. From the first place it doesn't move, because
     * whatever is newest is there, unless that card is [held]. [follow] is false when the highlight has already been moved along with its card.
     */
    fun setRows(tab: Int, shelves: List<Row>, follow: Boolean = true) =
        lay(tab, shelves.map { r -> Line(r.id, r.cards.size, r.cards.map { it.id }, r.cards.map { it.silo?.series.orEmpty() }) }, follow)

    private fun lay(tab: Int, next: List<Line>, follow: Boolean) {
        val was = rows[tab].getOrNull(onRow[tab])?.id
        val before = rows[tab]
        rows[tab] = next.filter { it.count > 0 }
        if (follow) for (r in rows[tab]) {
            val old = before.firstOrNull { it.id == r.id } ?: continue
            val at = lastCard[tab][r.id] ?: old.start
            val card = old.cards.getOrNull(at) ?: continue
            if (at == old.start && card != held) { if (r.start != at) lastCard[tab][r.id] = r.start; continue }
            val show = old.shows[at]
            val to = r.cards.indexOf(card).let { if (it < 0 && show.isNotEmpty()) r.shows.indexOf(show) else it }
            if (to >= 0) lastCard[tab][r.id] = to
        }
        // Stay on the shelf you were on if it is still there, wherever it has moved to.
        onRow[tab] = rows[tab].indexOfFirst { it.id == was }.let { if (it >= 0) it else onRow[tab].coerceIn(0, maxOf(0, rows[tab].size - 1)) }
        rows[tab].forEach { r -> lastCard[tab][r.id]?.let { lastCard[tab][r.id] = it.coerceAtMost(r.count - 1) } }
        // Nobody has pressed anything yet, so nothing has been left behind.
        if (!touched) onRow[tab] = 0
        settle()
    }

    /** Whether there is a panel of controls below the cards. It is one stop here; [PanelNav] knows its way around inside. */
    fun setRoom(there: Boolean) {
        room = there
        settle()
    }

    /** Straight to the panel, from wherever the highlight is. Up from there goes to the cards, on the row they were on. False if there isn't one. */
    fun toRoom(): Boolean {
        if (!room) return false
        touched = true
        held = ""
        focus = Focus(Zone.ROOM, 0)
        return true
    }

    /** Whether a channel is carrying on in the corner. */
    fun setCorner(there: Boolean) {
        corner = there
        if (!there && focus.zone == Zone.CORNER) focus = Focus(Zone.TOP, 0)
    }

    /** Tabs this person doesn't have. The first is always there. */
    fun hideTabs(gone: Set<Int>) {
        for (i in 1 until tabCount) hidden[i] = i in gone
        if (!hidden[tab]) return
        tab = 0
        if (focus.zone == Zone.TABS) focus = Focus(Zone.TABS, 0)
        settle()
    }

    /** The same for the buttons along the top. */
    fun hideTops(gone: Set<Int>) {
        without = gone - 0
        while (focus.zone == Zone.TOP && focus.index in without) focus = Focus(Zone.TOP, focus.index - 1)
    }

    /** Puts the highlight on [id], if it's in the row that is showing. From the corner it goes back to the cards whether or not it is. */
    fun point(id: String) {
        if (focus.zone == Zone.CORNER) focus = Focus(Zone.RAIL, card).takeIf { row != null } ?: Focus(Zone.TABS, tab)
        val r = row ?: return
        val at = r.cards.indexOf(id)
        if (at < 0) return
        lastCard[tab][r.id] = at
        if (focus.zone == Zone.RAIL) focus = Focus(Zone.RAIL, at)
    }

    /** True when the highlight moved. */
    fun move(dir: Dir): Boolean {
        touched = true
        held = ""
        val before = focus
        val beforeTab = tab
        val beforeRow = shelf
        when (dir) {
            Dir.LEFT -> step(-1)
            Dir.RIGHT -> step(1)
            Dir.UP -> climb(-1)
            Dir.DOWN -> climb(1)
        }
        return focus != before || tab != beforeTab || shelf != beforeRow
    }

    /** Back to the first card of the first tab. True when that changed anything. */
    fun reset(): Boolean {
        val before = focus
        val beforeTab = tab
        val moved = onRow.any { it != 0 }
        touched = false
        held = ""
        tab = 0
        lastCard.forEach { it.clear() }
        onRow.fill(0)
        focus = if (rows[0].isNotEmpty()) Focus(Zone.RAIL, 0) else Focus(Zone.TABS, 0)
        return focus != before || tab != beforeTab || moved
    }

    /** One step out: from a lower shelf to the top one, and from there all the way home. */
    fun back(): Boolean {
        if (focus.zone != Zone.RAIL || onRow[tab] == 0) return reset()
        onRow[tab] = 0
        focus = Focus(Zone.RAIL, card)
        return true
    }

    private fun step(by: Int) {
        // It's at the far end of the top row, if a little lower.
        if (focus.zone == Zone.CORNER) { if (by < 0) focus = Focus(Zone.TOP, tops - 1); return }
        var i = focus.index + by
        while (focus.zone == Zone.TOP && i in without) i += by
        if (focus.zone == Zone.TOP && i >= tops && corner) { focus = Focus(Zone.CORNER, 0); return }
        while (focus.zone == Zone.TABS && i in hidden.indices && hidden[i]) i += by
        if (i < 0 || i >= size(focus.zone)) return
        focus = Focus(focus.zone, i)
        when (focus.zone) {
            Zone.TABS -> { tab = i; onRow[i] = 0 }
            Zone.RAIL -> row?.let { lastCard[tab][it.id] = i }
            Zone.CORNER, Zone.TOP, Zone.ROOM -> Unit
        }
    }

    private fun climb(by: Int) {
        if (focus.zone == Zone.RAIL && onRow[tab] + by in rows[tab].indices) {
            onRow[tab] += by
            focus = Focus(Zone.RAIL, card)
            return
        }
        var z = focus.zone.ordinal + by
        while (z in Zone.entries.indices) {
            val zone = Zone.entries[z]
            if (size(zone) > 0) {
                focus = enter(zone)
                return
            }
            z += by
        }
    }

    private fun enter(zone: Zone) = when (zone) {
        Zone.CORNER, Zone.TOP -> Focus(zone, 0)
        Zone.TABS -> Focus(zone, tab)
        Zone.RAIL -> Focus(zone, card)
        Zone.ROOM -> Focus(zone, 0)
    }

    private fun size(zone: Zone) = when (zone) {
        Zone.CORNER -> if (corner) 1 else 0
        Zone.TOP -> tops
        Zone.TABS -> tabCount
        Zone.RAIL -> row?.count ?: 0
        Zone.ROOM -> if (room) 1 else 0
    }

    /** Rows can shrink under the highlight when fresh data lands. */
    private fun settle() {
        // Nobody has pressed anything yet, so wait on the first card as soon as there is one, or on what they've just been watching.
        if (!touched) {
            focus = if (rows[0].isNotEmpty()) Focus(Zone.RAIL, card) else Focus(Zone.TABS, 0)
            return
        }
        val n = size(focus.zone)
        focus = when {
            n == 0 -> Focus(Zone.TABS, tab)
            focus.zone == Zone.RAIL -> Focus(Zone.RAIL, card)
            else -> Focus(focus.zone, focus.index.coerceAtMost(n - 1))
        }
    }

    private companion object { val DOORS = setOf(LiveCards.GUIDE, Leaving.ALL, Library.DOOR, GameCards.ALL) }
}

/** First card in view, moved only as far as needed to keep the highlighted one on screen. */
fun railStart(current: Int, focused: Int, visible: Int): Int = when {
    focused < current -> focused
    focused > current + visible - 1 -> focused - visible + 1
    else -> current
}
