package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Grid
import dev.sysmoon.harbour.link.Profile
import kotlin.math.abs

/** One thing to choose. */
class Choice(
    val id: String,
    val label: String,
    val note: String = "",
    /** Ticked or not, or null where there is nothing to tick. */
    val on: Boolean? = null,
    val who: Profile? = null,
    val picture: () -> Bitmap? = { null },
    /** Said before the label, in a column of its own: a time. */
    val lead: String = "",
    /** In the corner of its picture, while it isn't ticked: how long there is left to choose it. */
    val pill: String = "",
    /** After its name, when the highlight is on it. */
    val says: String = "",
    /** The picture says what it is. If not, its name goes on it. */
    val named: () -> Boolean = { true },
    /** The note is one of a few things this can be. OK goes on to the next, and left and right go through them. */
    val turns: Boolean = false,
)

/** Faces to pick from, a PIN to enter, apps to tick, or a short list, on glass over the home screen. */
class Chooser(context: Context) : Layer(context) {
    enum class Shape(val columns: Int) { FACES(5), TILES(5), LIST(1), PIN(3) }

    var open = false
        private set
    var kind = ""
        private set
    val picked: Choice? get() = choices.getOrNull(grid.at)
    val count get() = choices.size

    private var title = ""
    private var hint = ""
    private var shape = Shape.LIST
    /** How many lines a list has room for, if more are on their way: it doesn't move when they come. */
    private var room = 0
    private var choices = emptyList<Choice>()
    private var grid = Grid(0, 1)
    private val shade = Glide(this, 0f, 140)
    /** Down a list the highlight slides. */
    private val spot = Glide(this, 0f, 130)
    private val over = Roam(this, 130)
    private val scroll = Glide(this, 0f, 160)

    private val head = Kit.text(Kit.display, 64f, Kit.TEXT, -1.5f)
    private val quiet = Kit.text(Kit.body, 28f, Kit.MUTED)
    private val label = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val faces = Faces(64f)
    private val plate = Kit.fill(0x1FFFFFFF)
    private val brim = Kit.stroke(0x24FFFFFF, 1.5f)
    private val digit = Kit.text(Kit.display, 44f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val wrong = Kit.text(Kit.strong, 28f, Kit.LIVE).apply { textAlign = Paint.Align.CENTER }
    private val gold = Kit.fill(Kit.GOLD)
    private val ring = Kit.ring(6f)
    private val icon = Kit.stroke(Kit.TEXT, 1.7f)
    private val outline = Kit.stroke(Kit.TEXT, 3f)
    private val bell = Kit.stroke(Kit.GOLD, 2.4f)
    private val arrow = Kit.stroke(Kit.TEXT, 2.4f)
    private val tick = Kit.stroke(Kit.INK, 4.5f)
    private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private val corners = Path()
    private val name = Kit.text(Kit.strong, 23f, Kit.TEXT)
    private val foot by Fitted { Paint().apply { shader = fade(Rail.H * .4f, Rail.H, 0xEB) } }
    private val pill = Pill()

    /** How much of the PIN is in, and what was wrong with the last one. */
    var digits = 0
        set(v) { field = v; invalidate() }
    var complaint = ""
        set(v) { field = v; invalidate() }
    var person: Choice? = null
        private set

    /** Runs as it opens and closes, with whether the name of what the highlight is on will be top right. That's where a message goes. */
    var naming: (Boolean) -> Unit = {}

    /** Runs when it has covered the screen, and again as it starts to clear. */
    var covering: (Boolean) -> Unit = {}
    var covered = false
        private set

    init { visibility = View.INVISIBLE; Glass.watch(this) }

    override fun dress() {
        gold.tone = Kit.gold
        ring.tone = Kit.gold
        tick.tone = Kit.ink
        invalidate()
    }

    /** Already there when the screen appears, rather than fading over what was on it. */
    fun showAtOnce(kind: String, title: String, shape: Shape, choices: List<Choice>, start: Int) {
        show(kind, title, "", shape, choices, start)
        shade.snap(1f)
    }

    fun askPin(who: Choice) {
        show("pin", "${who.label}'s PIN", "", Shape.PIN, PAD.map { Choice(it, it) }, 4)
        person = who
        digits = 0
        complaint = ""
    }

    /** Four numbers that aren't anybody's PIN. */
    fun askCode(kind: String, title: String) {
        show(kind, title, "", Shape.PIN, PAD.map { Choice(it, it) }, 4)
        person = null
        digits = 0
        complaint = ""
    }

    fun show(kind: String, title: String, hint: String, shape: Shape, choices: List<Choice>, start: Int = 0, room: Int = 0) {
        this.room = room
        this.kind = kind
        this.title = title
        this.hint = hint
        this.shape = shape
        this.choices = choices
        grid = Grid(choices.size, shape.columns, start)
        aim(jump = true)
        open = true
        naming(shape == Shape.TILES)
        visibility = View.VISIBLE
        shade.to(1f)
    }

    /** The same choices with their ticks changed: the highlight stays where it is. */
    fun update(next: List<Choice>, hint: String = this.hint) { choices = next; this.hint = hint; invalidate() }

    /** More choices have come. They go after what was there, or where they belong, and the highlight stays on what it was on. */
    fun fill(next: List<Choice>, hint: String = this.hint) {
        this.hint = hint
        val on = picked?.id
        choices = next
        grid = Grid(next.size, shape.columns, next.indexOfFirst { it.id == on }.coerceAtLeast(0))
        aim(jump = true)
        invalidate()
    }

    fun move(dir: Dir) {
        if (!grid.move(dir)) return
        // The gap in the number pad isn't somewhere to stop.
        if (picked?.id?.isEmpty() == true) grid.move(Dir.RIGHT)
        aim(jump = false)
        invalidate()
    }

    private fun aim(jump: Boolean) {
        val i = grid.at
        if (jump) { spot.snap(i.toFloat()); over.snap(i, i / shape.columns); scroll.snap(wanted()) }
        else { spot.to(i.toFloat()); over.to(i, i / shape.columns); scroll.to(wanted()) }
    }

    fun close() {
        open = false
        naming(false)
        if (covered) { covered = false; covering(false) }
        shade.to(0f)
        invalidate()
    }

    /** How far down it has gone, for tiles and lists taller than the screen. */
    private fun wanted() = when (shape) {
        Shape.TILES -> (grid.row - 1).coerceIn(0, maxOf(0, (choices.size - 1) / shape.columns - 2)) * ROW
        Shape.LIST -> (grid.at - FIT / 2).coerceIn(0, maxOf(0, choices.size - FIT)) * LINE
        else -> 0f
    }

    override fun paint(c: Canvas) {
        val a = shade.step()
        if (a <= 0f) { if (!open) visibility = View.INVISIBLE; return }
        if (a >= 1f && open && !covered) { covered = true; post { if (covered) covering(true) } }
        val all = if (a < 1f) c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        Glass.screen(c)
        scene(c)
        when (shape) {
            Shape.FACES -> faces(c)
            Shape.TILES -> tiles(c)
            Shape.LIST -> list(c)
            Shape.PIN -> pin(c)
        }
        c.restoreToCount(all)
    }

    /** What the skin has behind the menus is there too: beside a list, where it can be seen as they're gone through, and faintly behind the rest. */
    private fun scene(c: Canvas) {
        val b = Grounds.of(Kit.skin, width, height, look) ?: return
        c.drawBitmap(b, null, whole, soft)
        if (shape != Shape.LIST) return c.drawColor(Kit.tone(0xCC04080F.toInt()))
        // Clear of the rows, which are longer when each has a time.
        c.save()
        if (timed) c.translate(300f, 0f)
        c.drawRect(-300f, 0f, 1920f, 1080f, aside)
        c.restore()
    }
    private val look: () -> Unit = { invalidate() }
    private val whole = RectF(0f, 0f, 1920f, 1080f)
    private val soft = Paint(Paint.FILTER_BITMAP_FLAG)
    private val aside by Fitted { Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(890f, 0f, 1500f, 0f, Kit.tone(0xFF04080F.toInt()), Kit.tone(0x4D04080F), Shader.TileMode.CLAMP) } }

    private fun faces(c: Canvas) {
        head.textAlign = Paint.Align.CENTER
        c.drawText(title, 960f, 300f, head)
        over.step()
        val rows = (choices.size + shape.columns - 1) / shape.columns
        label.textAlign = Paint.Align.CENTER
        quiet.textAlign = Paint.Align.CENTER
        choices.forEachIndexed { i, it ->
            val row = i / shape.columns
            val across = minOf(shape.columns, choices.size - row * shape.columns)
            val x = 960f + (i % shape.columns - (across - 1) / 2f) * 290f
            val y = (if (rows > 1) 460f else 560f) + row * 330f
            val lift = over.lift(i)
            val r = 100f + 10f * lift
            it.who?.let { who -> faces.draw(c, who, it.picture(), x, y, r) }
            if (lift > 0f) { ring.alpha = (255 * lift).toInt(); c.drawCircle(x, y, r + 9f, ring) }
            label.tone = if (i == grid.at) Kit.TEXT else Kit.MUTED
            c.drawText(Kit.cut(it.label, label, 260f), x, y + 162f, label)
            if (it.note.isNotEmpty()) c.drawText(it.note, x, y + 200f, quiet)
        }
    }

    private fun pin(c: Canvas) {
        head.textAlign = Paint.Align.CENTER
        person?.who?.let { faces.draw(c, it, person?.picture?.invoke(), 960f, 200f, 78f) }
        c.drawText(title, 960f, 368f, head)
        for (i in 0 until PIN) c.drawCircle(960f + (i - (PIN - 1) / 2f) * 52f, 434f, 13f, if (i < digits) gold else plate)
        if (complaint.isNotEmpty()) c.drawText(complaint, 960f, 508f, wrong)
        choices.forEachIndexed { i, it ->
            val x = 960f + (i % 3 - 1) * 148f
            val y = 590f + i / 3 * 112f
            if (it.id.isEmpty()) return@forEachIndexed
            val on = i == grid.at
            c.slab(x - 64f, y - 48f, x + 64f, y + 48f, 28f, 28f, if (on) gold else plate)
            if (!on) c.slab(x - 63f, y - 47f, x + 63f, y + 47f, 27f, 27f, brim)
            digit.tone = if (on) Kit.ink else Kit.TEXT
            if (it.id == "back") { Icons.draw(c, "back", x - 21f, y - 21f, 42f, icon.apply { color = digit.color }) } else c.drawText(it.id, x, y + 16f, digit)
        }
    }

    private fun tiles(c: Canvas) {
        over.step()
        val down = scroll.step()
        val under = c.save()
        c.clipRect(0f, 226f, 1920f, 1080f)
        choices.forEachIndexed { i, it ->
            val x = 96f + i % shape.columns * Rail.STEP
            val y = 270f + i / shape.columns * ROW - down
            if (y > 1080f || y + Rail.H < 200f) return@forEachIndexed
            val on = it.on != false
            box.set(x, y, x + Rail.W, y + Rail.H)
            c.slab(box, Rail.R, Rail.R, plate)
            val b = it.picture()
            // One with something to say about itself has to be made out even without its tick.
            art.alpha = if (on) 255 else if (it.says.isEmpty()) 80 else 140
            if (b != null) {
                val clip = c.save()
                corners.rewind()
                corners.addSlab(box, Rail.R)
                c.clipPath(corners)
                c.drawBitmap(b, null, box, art)
                if (!it.named()) {
                    c.translate(x, y)
                    c.drawRect(0f, 0f, Rail.W, Rail.H, foot)
                    c.drawText(Kit.cut(it.label, name, Rail.W - 36f), 20f, Rail.H - 22f, name)
                }
                c.restoreToCount(clip)
            } else if (it.on == null || it.says.isNotEmpty()) {
                // Nothing to see yet, or ever: what it's called will do.
                label.textAlign = Paint.Align.CENTER
                label.tone = Kit.TEXT
                c.drawText(Kit.cut(it.label, label, Rail.W - 40f), box.centerX(), box.centerY() + 10f, label)
            }
            if (it.on != null) {
                val tx = x + Rail.W - 34f
                val ty = y + 34f
                c.drawCircle(tx, ty, 19f, if (on) gold else plate)
                if (on) { c.drawLine(tx - 8f, ty, tx - 2f, ty + 7f, tick); c.drawLine(tx - 2f, ty + 7f, tx + 9f, ty - 7f, tick) } else c.drawCircle(tx, ty, 18f, outline)
                if (!on && it.pill.isNotEmpty()) pill.draw(c, it.pill, 0f, y + 12f, from = x + 12f)
            }
            val lift = over.lift(i)
            if (lift > 0f) {
                ring.alpha = (255 * lift).toInt()
                box.inset(-5f, -5f)
                c.slab(box, Rail.R + 5f, Rail.R + 5f, ring)
            }
        }
        c.restoreToCount(under)
        head.textAlign = Paint.Align.LEFT
        quiet.textAlign = Paint.Align.LEFT
        label.textAlign = Paint.Align.RIGHT
        label.tone = Kit.TEXT
        c.drawText(title, 92f, 130f, head)
        Prompts.draw(c, hint, 96f, 184f, quiet)
        picked?.let { c.drawText(if (it.says.isEmpty()) it.label else Kit.cut(it.label, label, 860f - label.measureText(it.says)) + " " + it.says, 1824f, 184f, label) }
    }

    private val timed get() = choices.any { it.lead.isNotEmpty() }

    private fun list(c: Canvas) {
        val timed = timed
        head.textAlign = Paint.Align.LEFT
        label.textAlign = Paint.Align.LEFT
        quiet.textAlign = Paint.Align.LEFT
        val top = 540f - minOf(FIT, maxOf(room, choices.size)) * LINE / 2f
        val down = scroll.step()
        val right = if (timed) 1196f else 896f
        val x = if (timed) 256f else 128f
        // The others may have wider letters.
        val note = if (Kit.skin === Skin.HARBOUR) NOTE else maxOf(NOTE, quiet.measureText("3 of 10 watched"))
        c.drawText(Kit.cut(title, head, 1600f), 92f, top - if (hint.isEmpty()) 50f else 92f, head)
        if (hint.isNotEmpty()) Prompts.draw(c, Prompts.cut(hint, quiet, 1600f), 96f, top - 40f, quiet)
        val at = spot.step()
        val rows = c.save()
        // One more than fits is there below, to say that it goes on, and nothing runs off the bottom of the screen.
        val foot = top + (FIT + 1) * LINE
        if (choices.size > FIT) c.clipRect(0f, top - 6f, 1920f, foot)
        c.translate(0f, -down)
        val seen = (down / LINE).toInt()..minOf(choices.lastIndex, ((down + foot - top - 1f) / LINE).toInt())
        for (i in seen) c.slab(96f, top + i * 92f, right, top + i * 92f + 78f, 24f, 24f, plate)
        if (choices.isNotEmpty()) c.slab(96f, top + at * 92f, right, top + at * 92f + 78f, 24f, 24f, gold)
        for (i in seen) {
            val it = choices[i]
            val on = abs(i - at) < .5f
            label.tone = if (on) Kit.ink else Kit.TEXT
            quiet.tone = if (on) Kit.ink else Kit.MUTED
            if (timed) {
                quiet.textAlign = Paint.Align.LEFT
                c.drawText(it.lead, 128f, top + i * 92f + 50f, quiet)
                if (it.on == true) { bell.tone = if (on) Kit.ink else Kit.gold; Icons.draw(c, "bell", right - 66f, top + i * 92f + 20f, 38f, bell) }
            }
            // A name can be any length, so the note after it has its room first: all of it after a programme, and elsewhere enough to go by.
            val both = if (it.turns) 630f else 700f
            val end = if (it.note.isEmpty()) if (timed) 90f else 32f else if (timed) 56f + quiet.measureText(it.note) else right - x - both + minOf(quiet.measureText(it.note), note)
            val name = Kit.cut(it.label, label, right - x - end)
            c.drawText(name, x, top + i * 92f + 50f, label)
            if (it.note.isEmpty()) continue
            quiet.textAlign = Paint.Align.RIGHT
            val said = if (timed) it.note else Kit.cut(it.note, quiet, both - label.measureText(name))
            val edge = right - if (it.turns) 66f else 32f
            c.drawText(said, edge, top + i * 92f + 50f, quiet)
            if (it.turns) {
                arrow.color = quiet.color
                Icons.draw(c, "left", edge - quiet.measureText(said) - 40f, top + i * 92f + 25f, 30f, arrow)
                Icons.draw(c, "right", edge + 10f, top + i * 92f + 25f, 30f, arrow)
            }
        }
        c.restoreToCount(rows)
        quiet.tone = Kit.MUTED
    }

    companion object {
        private const val ROW = Rail.H + 24f
        private const val LINE = 92f
        /** Lines of a list there's room for under its name. */
        private const val FIT = 8
        /** What a note can count on having, however long the name before it. */
        private const val NOTE = 200f
        const val PIN = 4
        private val PAD = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "back")
    }
}
