package dev.sysmoon.harbour.core

/** From the top of the screen to the bottom. The corner is where a channel carries on, if one is. */
enum class Zone { CORNER, TOP, TABS, RAIL, ROOM }

/** How the home screen is laid out, as far as the arrows are concerned. */
enum class Way {
    /** Everything is above or below everything else, in the order of [Zone]. */
    STACK,
    /** The buttons and the tabs are side by side along the top. */
    BAR,
    /** The buttons and the tabs are one list down the left. The room is one of them, as its controls open beside it. */
    SIDE,
}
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
    /** Changes with the skin. The highlight stays where it is, or goes to the cards if there's no such place in the new one. */
    var way = Way.STACK
        set(v) {
            if (field == v) return
            field = v
            settle()
        }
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

    /** Has a tab's rows folded into lines of so many cards, or not with none. Not on a [Way.STACK], which has no room for it. */
    fun fold(tab: Int, columns: Int) { folds[tab] = columns }
    private val folds = IntArray(tabCount)
    /** How many cards there are to a line on this tab, or none if each row is all one line. */
    val fold: Int get() = folds[tab]

    /** Which of the tab's shelves is showing. */
    val shelf: Int get() = onRow[tab]
    private val row: Line? get() = rows[tab].getOrNull(onRow[tab])
    /** The card the headline describes, even while the highlight is elsewhere. */
    val card: Int get() = row?.let { lastCard[tab][it.id] ?: it.start } ?: 0
    /** Which card the highlight would come to on each of the tab's shelves. */
    val places: List<Int> get() = rows[tab].map { lastCard[tab][it.id] ?: it.start }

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
        if (!there && focus.zone == Zone.CORNER) focus = if (way == Way.STACK) Focus(Zone.TOP, 0) else enter(if (row != null) Zone.RAIL else Zone.TABS)
    }

    /** Out of the room's controls, by the way they came. */
    fun leaveRoom() {
        focus = when {
            way == Way.SIDE -> Focus(Zone.TOP, topCount)
            row != null -> Focus(Zone.RAIL, card)
            else -> Focus(Zone.TABS, tab)
        }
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
        when (way) {
            Way.STACK -> when (dir) {
                Dir.LEFT -> step(-1)
                Dir.RIGHT -> step(1)
                Dir.UP -> climb(-1)
                Dir.DOWN -> climb(1)
            }
            Way.BAR -> bar(dir)
            Way.SIDE -> side(dir)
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
        focus = if (rows[0].isNotEmpty()) Focus(Zone.RAIL, card) else Focus(Zone.TABS, 0)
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
            else -> Unit
        }
    }

    private fun bar(dir: Dir) {
        when (focus.zone) {
            // Beside the end of the tabs, if a little lower.
            Zone.CORNER -> if (dir == Dir.LEFT) focus = Focus(Zone.TABS, tab) else if (dir == Dir.DOWN) cards()
            Zone.TOP -> when (dir) {
                Dir.LEFT -> step(-1)
                Dir.RIGHT -> if ((focus.index + 1 until tops).any { it !in without }) step(1) else focus = Focus(Zone.TABS, tab)
                Dir.UP -> if (corner) focus = Focus(Zone.CORNER, 0)
                Dir.DOWN -> cards()
            }
            Zone.TABS -> when (dir) {
                Dir.LEFT -> if ((0 until focus.index).any { !hidden[it] }) step(-1) else (tops - 1 downTo 0).firstOrNull { it !in without }?.let { focus = Focus(Zone.TOP, it) }
                Dir.RIGHT -> if ((focus.index + 1 until tabCount).any { !hidden[it] }) step(1) else if (corner) focus = Focus(Zone.CORNER, 0)
                // As it is in the first skin, and quicker than going past all the tabs.
                Dir.UP -> focus = Focus(Zone.TOP, 0)
                Dir.DOWN -> cards()
            }
            else -> if (dir == Dir.LEFT) step(-1) else if (dir == Dir.RIGHT) step(1) else if (!line(dir)) climb(if (dir == Dir.UP) -1 else 1)
        }
    }

    /** What's down the side, from the top: who's watching, the first of the other buttons, the tabs, the room, and the rest of the buttons. */
    val aside: List<Focus> get() = buildList {
        for (i in 0 until minOf(2, topCount)) if (i !in without) add(Focus(Zone.TOP, i))
        for (i in 0 until tabCount) if (!hidden[i]) add(Focus(Zone.TABS, i))
        if (room) add(Focus(Zone.TOP, topCount))
        for (i in 2 until topCount) if (i !in without) add(Focus(Zone.TOP, i))
    }

    private fun side(dir: Dir) {
        when (focus.zone) {
            Zone.TOP, Zone.TABS -> when (dir) {
                Dir.LEFT -> Unit
                Dir.RIGHT -> if (focus == Focus(Zone.TOP, topCount)) focus = Focus(Zone.ROOM, 0) else cards()
                else -> aside.let { all -> all.getOrNull(all.indexOf(focus) + if (dir == Dir.UP) -1 else 1) }?.let {
                    if (it.zone == Zone.TABS && it.index != tab) { tab = it.index; onRow[tab] = 0 }
                    focus = it
                }
            }
            Zone.CORNER -> if (dir == Dir.DOWN) cards() else if (dir == Dir.LEFT) focus = Focus(Zone.TABS, tab)
            Zone.RAIL -> when (dir) {
                // Where any line starts is beside the list.
                Dir.LEFT -> if (focus.index > 0 && (fold == 0 || focus.index % fold > 0)) step(-1) else focus = Focus(Zone.TABS, tab)
                Dir.RIGHT -> step(1)
                Dir.UP -> if (!line(dir)) { if (shelf > 0) climb(-1) else if (corner) focus = Focus(Zone.CORNER, 0) }
                Dir.DOWN -> if (!line(dir) && shelf < rows[tab].lastIndex) climb(1)
            }
            else -> if (dir == Dir.UP || dir == Dir.LEFT) leaveRoom()
        }
    }

    /** Up or down among the lines of a tab that's folded, from one row's to the next's as well. False with nowhere left to go that way. */
    private fun line(dir: Dir): Boolean {
        if (focus.zone != Zone.RAIL || fold == 0) return false
        val at = focus.index
        val across = at % fold
        val last = (row?.count ?: return false) - 1
        val all = rows[tab]
        if (dir == Dir.UP) when {
            at >= fold -> card(shelf, at - fold)
            shelf > 0 -> all[shelf - 1].count.let { card(shelf - 1, minOf((it - 1) / fold * fold + across, it - 1)) }
            else -> return false
        } else when {
            // A shorter line takes its last.
            at / fold < last / fold -> card(shelf, minOf(at + fold, last))
            shelf < all.lastIndex -> card(shelf + 1, minOf(across, all[shelf + 1].count - 1))
            else -> return false
        }
        return true
    }

    /** The cards, or what's nearest if there aren't any. */
    private fun cards() { if (row != null) focus = Focus(Zone.RAIL, card) else if (way == Way.BAR && room) focus = Focus(Zone.ROOM, 0) }
    private fun card(shelf: Int, at: Int) {
        onRow[tab] = shelf
        row?.let { lastCard[tab][it.id] = at }
        focus = Focus(Zone.RAIL, at)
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
