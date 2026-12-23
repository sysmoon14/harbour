package dev.sysmoon.harbour.core

/** Where the highlight is in the raised panel: rows of controls, then a row of cameras. */
class PanelNav(private val columns: Int = COLUMNS) {
    private var controls = 0
    private var cameras = 0
    var at = 0
        private set

    val count get() = controls + cameras
    /** Which camera is highlighted, or -1. */
    val camera get() = if (at >= controls && cameras > 0) at - controls else -1
    val control get() = if (at < controls) at else -1

    fun size(controls: Int, cameras: Int) {
        val was = camera
        this.controls = controls
        this.cameras = cameras
        at = if (was >= 0) controls + was.coerceAtMost(maxOf(0, cameras - 1)) else at
        at = at.coerceIn(0, maxOf(0, count - 1))
    }

    fun reset() { at = 0 }
    fun go(to: Int) { at = to.coerceIn(0, maxOf(0, count - 1)) }

    /** False when there is nowhere to go that way. Up from the top row means leaving. */
    fun move(dir: Dir): Boolean {
        val rows = (controls + columns - 1) / columns
        val row = if (camera >= 0) rows else at / columns
        val col = if (camera >= 0) camera else at % columns
        fun enter(r: Int): Int? = when {
            r in 0 until rows -> (r * columns + col).coerceAtMost(controls - 1)
            r == rows && cameras > 0 -> controls + col.coerceAtMost(cameras - 1)
            else -> null
        }
        val last = if (camera >= 0) cameras - 1 else minOf(columns - 1, controls - 1 - row * columns)
        val next = when (dir) {
            Dir.LEFT -> if (col > 0) at - 1 else null
            Dir.RIGHT -> if (col < last) at + 1 else null
            Dir.UP -> enter(row - 1)
            Dir.DOWN -> enter(row + 1)
        } ?: return false
        at = next
        return true
    }

    companion object { const val COLUMNS = 4 }
}
