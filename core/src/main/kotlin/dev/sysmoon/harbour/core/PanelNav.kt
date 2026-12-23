package dev.sysmoon.harbour.core

/** Where the highlight is in the raised panel: rows of controls, then a row of cameras. */
class PanelNav(private val columns: Int = COLUMNS) {
    private var rows = emptyList<Int>()
    private var cameras = 0
    private val controls get() = rows.sum()
    var at = 0
        private set

    val count get() = controls + cameras
    /** Which camera is highlighted, or -1. */
    val camera get() = if (at >= controls && cameras > 0) at - controls else -1
    val control get() = if (at < controls) at else -1

    /** So many controls, filling each row before the next. */
    fun size(controls: Int, cameras: Int) = size(List((controls + columns - 1) / columns) { minOf(columns, controls - it * columns) }, cameras)

    /** How many controls each row has. */
    fun size(rows: List<Int>, cameras: Int) {
        val was = camera
        this.rows = rows
        this.cameras = cameras
        at = if (was >= 0) controls + was.coerceAtMost(maxOf(0, cameras - 1)) else at
        at = at.coerceIn(0, maxOf(0, count - 1))
    }

    fun reset() { at = 0 }
    fun go(to: Int) { at = to.coerceIn(0, maxOf(0, count - 1)) }

    /** False when there is nowhere to go that way. Up from the top row means leaving. */
    fun move(dir: Dir): Boolean {
        val all = if (cameras > 0) rows + cameras else rows
        var row = 0
        var first = 0
        while (row < all.lastIndex && at >= first + all[row]) first += all[row++]
        val col = at - first
        val next = when (dir) {
            Dir.LEFT -> if (col > 0) at - 1 else null
            Dir.RIGHT -> if (col < (all.getOrNull(row) ?: 0) - 1) at + 1 else null
            // A shorter row takes its last.
            Dir.UP -> if (row > 0) first - all[row - 1] + col.coerceAtMost(all[row - 1] - 1) else null
            Dir.DOWN -> if (row < all.lastIndex) first + all[row] + col.coerceAtMost(all[row + 1] - 1) else null
        } ?: return false
        at = next
        return true
    }

    companion object { const val COLUMNS = 4 }
}
