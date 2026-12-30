package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Wanted

/**
 * Something that isn't in the library: what it is, and whether to ask for it. It is up at once with what the
 * search already said, and the rest arrives in place.
 */
class WishPage(context: Context) : Layer(context) {
    enum class Does { NOTHING, ASK, ALL, UNDO, LEAVE }
    private class Button(val does: Does, val label: String, val icon: String = "")

    var open = false
        private set
    var wish: Wanted? = null
        private set
    /** The series ticked, and so what "Ask" asks for. */
    val wanted: List<Int> get() = chips.filter { it in ticked }
    val everything: List<Int> get() = wish?.left.orEmpty().map { it.number }

    private val ticked = LinkedHashSet<Int>()
    private var chips = emptyList<Int>()
    private var buttons = emptyList<Button>()
    /** A show's series aren't known until Silo has been asked for more. */
    private var told = false
    private var busy = ""
    private var wrong = ""
    private var at = 0
    /** Which chip the highlight is on, or -1 while it is on the buttons. */
    private var chip = -1

    private var small: Bitmap? = null
    private var sharp: Bitmap? = null
    private val shade = Glide(this, 0f, 150)
    private val clear = Glide(this, 0f, 220)

    private val label = Kit.text(Kit.strong, 27f, Kit.GOLD)
    private val title = Kit.text(Kit.display, 92f, Kit.TEXT, -2.5f)
    private val meta = Kit.text(Kit.body, 30f, Kit.TEXT)
    private val words = Kit.text(Kit.body, 29f, 0xFFD5DDE6.toInt())
    private val button = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val chipped = Kit.text(Kit.strong, 27f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val plate = Kit.fill(0x2EFFFFFF)
    private val brim = Kit.stroke(0x24FFFFFF, 1.5f)
    private val gold = Kit.fill(Kit.GOLD)
    private val line = Kit.stroke(Kit.TEXT, 3f)
    private val ground = Kit.fill(0xFF070D17.toInt())
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val across by Fitted { Paint().apply { shader = LinearGradient(0f, 0f, 1920f, 0f, intArrayOf(Kit.tone(0xF004080F.toInt()), Kit.tone(0xCC04080F.toInt()), Kit.tone(0x2604080F), Kit.tone(0x2604080F)), floatArrayOf(0f, .4f, .78f, 1f), Shader.TileMode.CLAMP) } }
    private val up by Fitted { Paint().apply { shader = LinearGradient(0f, 1080f, 0f, 540f, Kit.tone(0xD904080F.toInt()), Kit.tone(0x0004080F), Shader.TileMode.CLAMP) } }
    private val whole = RectF(0f, 0f, 1920f, 1080f)
    /** A poster is shown whole, at the side, when it is all there is. */
    private val beside = RectF(1250f, 120f, 1810f, 960f)
    private val corners by Fitted { Path().apply { addSlab(beside, 28f) } }

    private var name = emptyList<String>()
    private var about = emptyList<String>()
    private var facts = ""

    /** Runs when it has covered the screen, and again as it starts to clear. */
    var covering: (Boolean) -> Unit = {}
    private var covered = false

    init { visibility = INVISIBLE }

    fun show(w: Wanted, picture: Bitmap?) {
        wish = w
        small = picture
        sharp = null
        clear.snap(0f)
        ticked.clear()
        told = !w.series || w.parts.isNotEmpty()
        busy = ""
        wrong = ""
        open = true
        visibility = VISIBLE
        shade.to(1f)
        lay(fresh = true)
    }

    /** What Silo said when asked for more. Null when it didn't answer, and then a show can only be asked for whole. */
    fun fill(more: Wanted?) {
        val had = wish ?: return
        val first = !told
        told = true
        if (more != null) wish = if (more.request.isEmpty() && had.request.isNotEmpty()) more.copy(state = had.state, request = had.request, mine = had.mine, load = had.load, can = had.can) else more
        lay(fresh = first)
    }

    /** The full picture has come. */
    fun picture(id: String, b: Bitmap) {
        if (!open || wish?.id != id) return
        sharp = b
        clear.to(1f)
    }

    fun close() {
        open = false
        if (covered) { covered = false; covering(false) }
        shade.to(0f)
        invalidate()
    }

    /** Says that it is being done, and takes no more presses until it has been. */
    fun wait(what: String) { busy = what; wrong = ""; invalidate() }
    fun complain(what: String) { busy = ""; wrong = what; invalidate() }

    private fun lay(fresh: Boolean) {
        val w = wish ?: return
        val left = w.left.map { it.number }
        chips = if (told && w.can && left.size > 1) left else emptyList()
        if (fresh) { chips.firstOrNull()?.let { ticked += it } }
        ticked.retainAll(chips.toSet())
        buttons = choose(w, left)
        if (fresh) { at = 0; chip = -1 }
        at = at.coerceIn(0, maxOf(0, buttons.lastIndex))
        if (chip > chips.lastIndex) chip = chips.lastIndex
        title.textSize = 92f
        if (title.measureText(w.title) > WIDE) title.textSize = 72f
        name = Kit.wrap(w.title, title, WIDE, 2)
        facts = listOfNotNull(w.year.takeIf { it > 0 }?.toString(), if (!w.series) null else if (w.parts.isEmpty()) "Series" else if (w.parts.size == 1) "1 series" else "${w.parts.size} series", w.facts.takeIf { it.isNotEmpty() }).joinToString(" \u00b7 ")
        about = Kit.wrap(w.overview, words, 860f, if (w.series) 3 else 4)
        invalidate()
    }

    private fun choose(w: Wanted, left: List<Int>): List<Button> = when {
        // Until its series are known there is nothing to press: a button that changed under a thumb could ask for the wrong thing.
        !told -> emptyList()
        w.can && w.series && left.isNotEmpty() -> {
            val some = wanted
            val all = if (left.size < w.parts.count { it.aired }) "the other ${left.size}" else "all ${left.size}"
            when {
                left.size == 1 -> listOf(Button(Does.ALL, "Request series ${left[0]}", "plus"), Button(Does.LEAVE, "Not now"))
                some.size == left.size || some.isEmpty() -> listOf(Button(Does.ALL, "Request $all", "plus"), Button(Does.LEAVE, "Not now"))
                else -> listOf(Button(Does.ASK, "Request " + when (some.size) { 1 -> "series ${some[0]}"; 2 -> "series ${some[0]} and ${some[1]}"; else -> "${some.size} series" }, "plus"), Button(Does.ALL, "Request $all"))
            }
        }
        w.can -> listOf(Button(Does.ALL, if (w.series) "Request all of it" else "Request it", "plus"), Button(Does.LEAVE, "Not now"))
        w.withdrawable -> listOf(Button(Does.LEAVE, "Close"), Button(Does.UNDO, "Cancel the request"))
        else -> listOf(Button(Does.LEAVE, "Close"))
    }

    fun move(dir: Dir): Boolean {
        val was = at to chip
        if (chip < 0) when (dir) {
            Dir.LEFT -> if (at > 0) at--
            Dir.RIGHT -> if (at < buttons.lastIndex) at++
            // Straight up to whichever series is above, on the last line of them.
            Dir.UP -> if (chips.isNotEmpty()) chip = (chips.lastIndex / ACROSS * ACROSS + at).coerceAtMost(chips.lastIndex)
            Dir.DOWN -> Unit
        } else when (dir) {
            Dir.LEFT -> if (chip % ACROSS > 0) chip--
            Dir.RIGHT -> if (chip % ACROSS < ACROSS - 1 && chip < chips.lastIndex) chip++
            Dir.UP -> if (chip >= ACROSS) chip -= ACROSS
            Dir.DOWN -> if (chip / ACROSS < chips.lastIndex / ACROSS) chip = minOf(chip + ACROSS, chips.lastIndex) else { chip = -1; at = 0 }
        }
        if (was == at to chip) return false
        invalidate()
        return true
    }

    fun press(): Does {
        if (busy.isNotEmpty()) return Does.NOTHING
        val n = chips.getOrNull(chip) ?: return buttons.getOrNull(at)?.does ?: Does.NOTHING
        if (!ticked.remove(n)) ticked += n
        lay(fresh = false)
        return Does.NOTHING
    }

    override fun paint(c: Canvas) {
        val a = shade.step()
        if (a <= 0f) { if (!open) { visibility = INVISIBLE; small = null; sharp = null }; return }
        if (a >= 1f && open && !covered) { covered = true; post { if (covered) covering(true) } }
        val w = wish ?: return
        val all = if (a < 1f) c.saveLayerAlpha(whole, (255 * a).toInt()) else c.save()
        c.drawRect(whole, ground)
        behind(c, w)
        c.drawRect(whole, across)
        c.drawRect(0f, 540f, 1920f, 1080f, up)

        val lines = minOf(3, (chips.size + ACROSS - 1) / ACROSS)
        // Everything hangs from the top line, which only moves up when there is a lot below it.
        val tall = (name.size - 1) * title.textSize * 1.02f + (if (about.isEmpty()) 0f else 30f + about.size * 43f) + (if (lines > 0) 45f + lines * 88f - 16f else 0f) + 44f + 80f
        var y = 400f - maxOf(0f, 566f + tall - 990f)
        c.drawText(if (w.state.isEmpty()) "Not in your library" else listOf("Requested", w.going(System.currentTimeMillis())).filter { it.isNotEmpty() }.joinToString(" \u00b7 "), 96f, y, label)
        y += 108f
        name.forEachIndexed { i, s -> c.drawText(s, 92f, y + i * title.textSize * 1.02f, title) }
        y += (name.size - 1) * title.textSize * 1.02f + 58f
        c.drawText(Kit.cut(facts, meta, WIDE), 96f, y, meta)
        y += 30f
        about.forEachIndexed { i, s -> c.drawText(s, 96f, y + 32f + i * 43f, words) }
        y += about.size * 43f
        if (lines > 0) {
            y += 45f
            // More than three lines of them, and they move up to follow the highlight.
            val top = if (chip < 0) (chips.lastIndex / ACROSS - lines + 1) else (chip / ACROSS - 1).coerceIn(0, chips.lastIndex / ACROSS - lines + 1)
            for (i in chips.indices) {
                val row = i / ACROSS - top
                if (row in 0 until lines) chip(c, "Series ${chips[i]}", 96f + i % ACROSS * 266f, y + row * 88f, chips[i] in ticked, i == chip)
            }
            y += lines * 88f - 16f
        }
        y += 44f
        val refused = w.refusal
        val said = wrong.ifEmpty { if (!told) "Finding its series" else if (busy.isEmpty()) refused else "" }
        var x = 96f
        buttons.forEachIndexed { i, b ->
            val hot = i == at && chip < 0
            x += button(c, if (hot && busy.isNotEmpty()) busy else b.label, if (hot && busy.isNotEmpty()) "" else b.icon, x, y, hot) + 20f
        }
        if (said.isNotEmpty()) c.drawText(said, if (buttons.isEmpty()) x else x + 16f, y + 50f, meta)
        c.restoreToCount(all)
    }

    private fun behind(c: Canvas, w: Wanted) {
        val k = clear.step()
        val poster = w.backdrop.isEmpty()
        val b = sharp
        if (k < 1f || b == null || poster) small?.let { cover(c, it, whole, if (poster) 90 else 255) }
        if (b == null || k <= 0f) return
        if (!poster) return cover(c, b, whole, (255 * k).toInt())
        c.save()
        c.clipPath(corners)
        cover(c, b, beside, (255 * k).toInt())
        c.restore()
    }

    private val from = android.graphics.Rect()

    /** Fills [to], losing what hangs over. */
    private fun cover(c: Canvas, b: Bitmap, to: RectF, alpha: Int) {
        val s = maxOf(to.width() / b.width, to.height() / b.height)
        val w = (to.width() / s).toInt()
        val h = (to.height() / s).toInt()
        from.set((b.width - w) / 2, (b.height - h) / 2, (b.width + w) / 2, (b.height + h) / 2)
        smooth.alpha = alpha
        c.drawBitmap(b, from, to, smooth)
    }

    private fun chip(c: Canvas, s: String, x: Float, y: Float, on: Boolean, hot: Boolean) {
        c.slab(x, y, x + 250f, y + 72f, 36f, 36f, if (hot) gold else plate)
        if (!hot) c.slab(x + 1f, y + 1f, x + 249f, y + 71f, 35f, 35f, brim)
        chipped.tone = if (hot) Kit.INK else Kit.TEXT
        c.drawText(s, x + if (on) 145f else 125f, y + 45f, chipped)
        if (!on) return
        line.tone = if (hot) Kit.INK else Kit.GOLD
        Icons.draw(c, "tick", x + 125f - chipped.measureText(s) / 2f - 20f, y + 22f, 28f, line)
    }

    private fun button(c: Canvas, s: String, icon: String, x: Float, y: Float, hot: Boolean): Float {
        val w = 80f + button.measureText(s) + if (icon.isEmpty()) 0f else 42f
        c.slab(x, y, x + w, y + 80f, 40f, 40f, if (hot) gold else plate)
        if (!hot) c.slab(x + 1f, y + 1f, x + w - 1f, y + 79f, 39f, 39f, brim)
        button.tone = if (hot) Kit.INK else Kit.TEXT
        line.color = button.color
        if (icon.isNotEmpty()) Icons.draw(c, icon, x + 36f, y + 25f, 30f, line)
        c.drawText(s, x + if (icon.isEmpty()) 40f else 80f, y + 51f, button)
        return w
    }

    private companion object {
        const val WIDE = 1100f
        /** Series on a line. */
        const val ACROSS = 4
    }
}
