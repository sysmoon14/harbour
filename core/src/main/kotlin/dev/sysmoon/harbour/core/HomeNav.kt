package dev.sysmoon.harbour.core

/** From the top of the screen to the bottom. The corner is where a channel carries on, if one is. The last two are only on a [Way.BOARD]: a few channels, and the way in to the room. */
enum class Zone { CORNER, TOP, TABS, RAIL, ROOM, NOW, DEN }

/** How the home screen is laid out, as far as the arrows are concerned. */
enum class Way {
    /** Everything is above or below everything else, in the order of [Zone]. */
    STACK,
    /** The buttons and the tabs are side by side along the top. */
    BAR,
    /** The buttons and the tabs are one list down the left. The room is one of them, as its controls open beside it. */
    SIDE,
    /** Tiles. The first card of the first row has the largest, with the rest of its row under it, a few channels beside it and the tabs along the foot. */
    BOARD,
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
            if (focus.zone == Zone.NOW || focus.zone == Zone.DEN) focus = enter(Zone.TABS)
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

    /** How many places there are among the channels on a [Way.BOARD]. */
    private var channels = 0
    /** Those and the room's own tile are only on the first tab. */
    private val now get() = if (way == Way.BOARD && tab == 0) channels else 0
    private val den get() = way == Way.BOARD && tab == 0 && room

    /** Whether the highlight is on the board's largest tile, which has the first card of the first row to itself. */
    val hero: Boolean get() = way == Way.BOARD && focus.zone == Zone.RAIL && shelf == 0 && focus.index == row?.start
    /** Which card that is. */
    val first: Int get() = rows[tab].firstOrNull()?.start ?: 0
    /** A tab whose only row is folded into lines of so many cards. Only on a [Way.SIDE], where there's room for it. */
    fun fold(tab: Int, columns: Int) { folds[tab] = columns }
    private val folds = IntArray(tabCount)
    private val fold get() = if (rows[tab].size == 1) folds[tab] else 0
    /** Where the highlight was in the rest of that row, on each tab. */
    private val strip = IntArray(tabCount) { -1 }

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
        if (!there && focus.zone == Zone.CORNER) focus = if (way == Way.STACK) Focus(Zone.TOP, 0) else enter(if (row != null) Zone.RAIL else Zone.TABS)
    }

    /** How many places there are among the channels on a [Way.BOARD]: one for each, and one for the guide. */
    fun setNow(count: Int) {
        channels = count
        if (focus.zone == Zone.NOW) settle()
    }

    /** Out of the room's controls, by the way they came. */
    fun leaveRoom() {
        focus = when {
            way == Way.SIDE -> Focus(Zone.TOP, topCount)
            den -> Focus(Zone.DEN, 0)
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
            Way.BOARD -> board(dir)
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
        strip.fill(-1)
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
            else -> if (dir == Dir.LEFT) step(-1) else if (dir == Dir.RIGHT) step(1) else climb(if (dir == Dir.UP) -1 else 1)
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
            Zone.RAIL -> if (fold > 0 && dir != Dir.RIGHT) folded(dir) else when (dir) {
                Dir.LEFT -> if (focus.index > 0) step(-1) else focus = Focus(Zone.TABS, tab)
                Dir.RIGHT -> step(1)
                Dir.UP -> if (shelf > 0) climb(-1) else if (corner) focus = Focus(Zone.CORNER, 0)
                Dir.DOWN -> if (shelf < rows[tab].lastIndex) climb(1)
            }
            else -> if (dir == Dir.UP || dir == Dir.LEFT) leaveRoom()
        }
    }

    private fun folded(dir: Dir) {
        val at = focus.index
        val last = (row?.count ?: return) - 1
        when (dir) {
            Dir.LEFT -> if (at % fold > 0) step(-1) else focus = Focus(Zone.TABS, tab)
            Dir.UP -> if (at >= fold) card(0, at - fold) else if (corner) focus = Focus(Zone.CORNER, 0)
            // A shorter line takes its last.
            else -> if (at / fold < last / fold) card(0, minOf(at + fold, last))
        }
    }

    /** The cards, or what's nearest if there aren't any. */
    private fun cards() { if (row != null) focus = Focus(Zone.RAIL, card) else if (way == Way.BAR && room) focus = Focus(Zone.ROOM, 0) }
    private fun card(shelf: Int, at: Int) {
        onRow[tab] = shelf
        row?.let { lastCard[tab][it.id] = at }
        focus = Focus(Zone.RAIL, at)
    }

    /** The rest of the first row, or the row after it if there isn't any. False if there's neither. */
    private fun below(): Boolean {
        val r = rows[tab].firstOrNull() ?: return false
        if (r.count > 1) card(0, listOf(lastCard[tab][r.id] ?: -1, strip[tab]).firstOrNull { it in 0 until r.count && it != r.start } ?: if (r.start + 1 < r.count) r.start + 1 else 0)
        else if (rows[tab].size > 1) { onRow[tab] = 1; focus = Focus(Zone.RAIL, card) }
        else return false
        return true
    }

    private fun board(dir: Dir) {
        val r = row
        when (focus.zone) {
            Zone.TOP -> when (dir) {
                Dir.LEFT, Dir.RIGHT -> { val i = (if (dir == Dir.LEFT) focus.index - 1 downTo 0 else focus.index + 1 until tops).firstOrNull { it !in without }; if (i != null) focus = Focus(Zone.TOP, i) }
                Dir.UP -> Unit
                Dir.DOWN -> focus = if (r != null) Focus(Zone.RAIL, card) else Focus(Zone.TABS, tab)
            }
            Zone.CORNER, Zone.NOW -> when (dir) {
                Dir.LEFT -> if (r != null) card(0, first)
                Dir.RIGHT -> Unit
                Dir.UP -> focus = if (focus.zone == Zone.NOW && focus.index > 0) Focus(Zone.NOW, focus.index - 1) else if (focus.zone == Zone.NOW && corner) Focus(Zone.CORNER, 0) else Focus(Zone.TOP, 0)
                Dir.DOWN -> {
                    val next = if (focus.zone == Zone.CORNER) 0 else focus.index + 1
                    if (next < now) focus = Focus(Zone.NOW, next) else if (den) focus = Focus(Zone.DEN, 0) else if (r == null || !below()) focus = Focus(Zone.TABS, tab)
                }
            }
            Zone.DEN -> when (dir) {
                Dir.LEFT -> if (r != null && !below()) card(0, first)
                Dir.RIGHT -> Unit
                Dir.UP -> if (now > 0) focus = Focus(Zone.NOW, now - 1) else if (corner) focus = Focus(Zone.CORNER, 0) else if (r != null) card(0, first) else focus = Focus(Zone.TOP, 0)
                Dir.DOWN -> focus = Focus(Zone.TABS, tab)
            }
            Zone.TABS -> when (dir) {
                Dir.LEFT -> step(-1)
                Dir.RIGHT -> step(1)
                Dir.UP -> if (r != null) { if (shelf > 0 || !below()) focus = Focus(Zone.RAIL, card) } else focus = if (den) Focus(Zone.DEN, 0) else Focus(Zone.TOP, 0)
                Dir.DOWN -> Unit
            }
            Zone.RAIL -> if (r != null) when {
                hero -> when (dir) {
                    Dir.LEFT -> Unit
                    Dir.RIGHT -> if (corner) focus = Focus(Zone.CORNER, 0) else if (now > 0) focus = Focus(Zone.NOW, 0) else below()
                    Dir.UP -> focus = Focus(Zone.TOP, 0)
                    Dir.DOWN -> if (!below()) focus = Focus(Zone.TABS, tab)
                }
                shelf == 0 -> when (dir) {
                    // The one that has the largest tile isn't here as well.
                    Dir.LEFT -> (focus.index - 1).let { if (it == r.start) it - 1 else it }.let { if (it >= 0) card(0, it) }
                    Dir.RIGHT -> (focus.index + 1).let { if (it == r.start) it + 1 else it }.let { if (it < r.count) card(0, it) else if (den) focus = Focus(Zone.DEN, 0) }
                    Dir.UP -> { strip[tab] = focus.index; card(0, r.start) }
                    Dir.DOWN -> if (rows[tab].size > 1) { strip[tab] = focus.index; card(0, r.start); onRow[tab] = 1; focus = Focus(Zone.RAIL, card) } else focus = Focus(Zone.TABS, tab)
                }
                else -> when (dir) {
                    Dir.LEFT -> step(-1)
                    Dir.RIGHT -> if (focus.index + 1 < r.count) step(1) else if (den) focus = Focus(Zone.DEN, 0)
                    Dir.UP -> if (shelf > 1) { onRow[tab]--; focus = Focus(Zone.RAIL, card) } else { onRow[tab] = 0; if (rows[tab][0].count > 1) below() else card(0, first) }
                    Dir.DOWN -> if (shelf < rows[tab].lastIndex) { onRow[tab]++; focus = Focus(Zone.RAIL, card) } else focus = Focus(Zone.TABS, tab)
                }
            }
            Zone.ROOM -> if (dir == Dir.UP) leaveRoom()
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
        Zone.ROOM, Zone.NOW, Zone.DEN -> Focus(zone, 0)
    }

    private fun size(zone: Zone) = when (zone) {
        Zone.CORNER -> if (corner) 1 else 0
        Zone.TOP -> tops
        Zone.TABS -> tabCount
        Zone.RAIL -> row?.count ?: 0
        Zone.ROOM -> if (room) 1 else 0
        Zone.NOW -> now
        Zone.DEN -> if (den) 1 else 0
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
