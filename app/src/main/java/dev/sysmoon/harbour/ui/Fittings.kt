package dev.sysmoon.harbour.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Camera
import dev.sysmoon.harbour.core.Chip
import dev.sysmoon.harbour.core.Say
import dev.sysmoon.harbour.link.MusicLink
import dev.sysmoon.harbour.ui.Pen.BLACK
import dev.sysmoon.harbour.ui.Pen.WHITE
import dev.sysmoon.harbour.ui.Pen.bar
import dev.sysmoon.harbour.ui.Pen.edge
import dev.sysmoon.harbour.ui.Pen.fill
import dev.sysmoon.harbour.ui.Pen.icon
import dev.sysmoon.harbour.ui.Pen.part
import dev.sysmoon.harbour.ui.Pen.tell
import dev.sysmoon.harbour.ui.Pen.within
import dev.sysmoon.harbour.ui.Pen.write

/** The room as the [Dock] has it: [lines] of controls, or of what one of them can do while its [menu] is open. */
internal class Room(
    val title: String,
    /** What the buttons do, or what has just happened, which is [loud]. */
    val help: String, val loud: Boolean,
    val menu: Boolean, val lines: List<List<Chip>>,
    /** Which of the controls has the highlight, which of the music's buttons, and which camera. Less than nought is none. */
    val at: Int, val on: Int, val camera: Int,
    /** The light or heating that's being changed. */
    val turning: String?,
    val tune: MusicLink.Showing?, val cameras: List<Camera>,
    /** Why there's nothing here. */
    val note: String,
) {
    val all = lines.flatten()
    val bare get() = all.isEmpty() && cameras.isEmpty() && tune == null
}

/** How the room's controls look in a skin with a layout of its own. The [Dock] knows what they are and what pressing one does. */
internal abstract class Fitting(protected val view: View) {
    /** How many go side by side, and how many of what one of them can do. */
    abstract val columns: Int
    abstract val choices: Int
    /** Its controls are beside the way in to them, and not under it. */
    open val beside = false

    /** [p] is how much of it is there, from nought. */
    abstract fun draw(c: Canvas, f: Room, p: Float)

    protected val title = Kit.text(Kit.display, 54f, Kit.TEXT, -1f)
    protected val label = Kit.text(Kit.strong, 28f, Kit.TEXT)
    protected val value = Kit.text(Kit.body, 26f, Kit.TEXT)
    protected val help = Kit.text(Kit.body, 26f, Kit.TEXT)
    protected fun middle(p: Paint, x: Float, s: String) = x - p.measureText(s) / 2f
    protected val cover = Cover(view)
    protected fun says(m: MusicLink.Showing) = listOf(if (m.on) "Pause" else "Play", "Next", "Speakers")
    protected fun by(m: MusicLink.Showing) = listOf(if (m.on && !m.starting) m.song.by else m.line, m.where).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")

    /** What it says large, and how far up it is: a light that can't be dimmed is all or nothing. */
    protected fun much(chip: Chip) = chip.big.ifEmpty { chip.value.substringAfter(", ") }
    protected fun level(chip: Chip): Float = chip.dial?.takeIf { chip.lit || chip.big.isNotEmpty() }?.let { ((it.now - it.min) / (it.max - it.min)).toFloat().coerceIn(.02f, 1f) } ?: if (chip.lit) 1f else 0f

    private class Look(val of: Bitmap) { val pane = Pane(of); var taken = "" }
    private val looks = HashMap<String, Look>()
    private val box = RectF()
    private val under by Fitted { Board.fall(0f, 90f, 0f to 0, 1f to 0xB8000000.toInt()) }

    protected fun camera(c: Canvas, camera: Camera, l: Float, t: Float, r: Float, b: Float, round: Float, blank: Int, ink: Int) {
        val picture = Hub.house.pictures[camera.entity]
        if (picture == null) { fill(c, l, t, r, b, round, blank); icon(c, "cam", (l + r) / 2f - 24f, (t + b) / 2f - 40f, 48f, ink) }
        else {
            val look = looks[camera.entity]?.takeIf { it.of === picture } ?: Look(picture).also { looks[camera.entity] = it; if (!camera.live) it.taken = Say.since(Hub.house.pictures.at(camera.entity), System.currentTimeMillis(), java.util.TimeZone.getDefault()) }
            look.pane.draw(c, box.apply { set(l, t, r, b) }, round)
            within(c, l, t, r, b, round) { c.save(); c.translate(0f, b - 90f); c.drawRect(l, 0f, r, 90f, under); c.restore() }
        }
        val words = if (picture == null) ink else WHITE
        // It only looks when asked, so the picture says how old it is.
        val taken = if (camera.live || !camera.there) "" else if (picture == null) "[OK] Picture" else looks[camera.entity]?.taken.orEmpty()
        val w = if (taken.isEmpty()) 0f else Prompts.width(taken, value) + 20f
        write(c, Kit.cut(camera.name, label, r - l - 44f - w), l + 22f, b - 22f, label, words)
        if (w > 0f) tell(c, taken, r - 2f - w, b - 22f, value, part(words, .85f))
        if (!camera.there) write(c, "Not responding", l + 22f, t + 42f, value, words)
    }

    companion object {
        fun of(plan: Plan, view: View): Fitting? = when (plan) { Plan.HARBOUR -> null; Plan.FOCUS -> Sliders(view); Plan.GALLERY -> Drawer(view); Plan.TODAY -> Tiles(view) }
        /** It gives off heat, rather than light. */
        fun warm(chip: Chip) = chip.entity.startsWith("climate.") || chip.entity.startsWith("water_heater.")
        /** What says that it's doing so on a tile, whatever colour the tile is. */
        val glowing get() = if (Kit.skin.light) 0xFFB2420C.toInt() else 0xFFFF9E5C.toInt()
    }
}

/** Tall sliders, side by side in the middle of the dark. */
internal class Sliders(view: View) : Fitting(view) {
    override val columns = 8
    override val choices = 4
    private val large = Kit.text(Kit.display, 38f, Kit.TEXT, -.6f)
    private val at = HashMap<String, Glide>()
    private val lift = HashMap<String, Glide>()

    override fun draw(c: Canvas, f: Room, p: Float) {
        write(c, f.title, middle(title, MID, f.title), 118f, title, part(WHITE, p))
        if (f.bare) return write(c, f.note, middle(value, MID, f.note), 560f, value, part(SOFT, p))
        c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * p).toInt())
        c.translate(0f, 40f * (1f - p))
        var top = 236f
        f.tune?.takeIf { !f.menu }?.let { music(c, it, f.on, 166f); top = 312f }
        val foot = if (f.cameras.isEmpty() || f.menu) 806f else 610f
        if (f.menu) menu(c, f) else sliders(c, f, top, foot)
        if (f.cameras.isNotEmpty() && !f.menu) cameras(c, f, 716f)
        tell(c, f.help, MID - Prompts.width(f.help, help) / 2f, 1012f, help, if (f.loud) WHITE else SOFT)
        c.restore()
    }

    private fun sliders(c: Canvas, f: Room, top: Float, foot: Float) {
        val n = f.all.size
        val gap = if (n < 6) 44f else 28f
        val w = minOf(230f, (1792f - (n - 1) * gap) / n)
        var x = MID - (n * w + (n - 1) * gap) / 2f
        f.all.forEachIndexed { i, chip ->
            val main = i == f.at
            val up = lift.getOrPut(chip.entity) { Glide(view, if (main) 1f else 0f, 220) }.apply { to(if (main) 1f else 0f) }.step() * 26f
            val t = top - up
            val b = foot + up
            val high = at.getOrPut(chip.entity) { Glide(view, level(chip), 260) }.apply { to(level(chip)) }.step()
            fill(c, x, t, x + w, b, ROUND, if (main) 0x3DFFFFFF else 0x24FFFFFF)
            val line = b - (b - t) * high
            val colour = if (!chip.lit) 0x3DFFFFFF else if (warm(chip)) HEAT else if (chip.entity.startsWith("light.")) LIGHT else 0xFFE9E9EC.toInt()
            if (high > 0f) within(c, x, t, x + w, b, ROUND) { fill(c, x, line, x + w, b, 0f, colour) }
            // The words are dark once the level has gone up behind them.
            fun over(y: Float) = if (high > 0f && chip.lit && y > line + 10f) BLACK else WHITE
            val said = Kit.cut(much(chip), large, w - 24f)
            write(c, said, middle(large, x + w / 2f, said), t + 84f, large, over(t + 70f))
            icon(c, chip.icon, x + w / 2f - 26f, b - 96f, 52f, over(b - 70f), 1.7f)
            if (f.turning == chip.entity) edge(c, x - 7f, t - 7f, x + w + 7f, b + 7f, ROUND + 7f, WHITE, 4f)
            val name = Kit.cut(chip.label, if (main) label else value, w + gap - 12f)
            write(c, name, middle(if (main) label else value, x + w / 2f, name), b + 50f, if (main) label else value, if (main) WHITE else SOFT)
            x += w + gap
        }
    }

    private fun menu(c: Canvas, f: Room) {
        val w = 400f
        val h = 128f
        var y = 540f - (f.lines.size * (h + 24f) - 24f) / 2f
        var i = 0
        for (line in f.lines) {
            var x = MID - (line.size * (w + 24f) - 24f) / 2f
            for (chip in line) {
                val main = i++ == f.at
                fill(c, x, y, x + w, y + h, 40f, if (main) WHITE else if (chip.lit) 0x5CFFFFFF else 0x24FFFFFF)
                val ink = if (main) BLACK else WHITE
                icon(c, chip.icon, x + 34f, y + h / 2f - 20f, 40f, ink)
                val room = w - 130f - if (chip.big.isEmpty()) 0f else large.measureText(chip.big) + 20f
                write(c, Kit.cut(chip.label, label, room), x + 96f, y + h / 2f + if (chip.value.isEmpty()) 10f else -6f, label, ink)
                write(c, Kit.cut(chip.value, value, room), x + 96f, y + h / 2f + 32f, value, part(ink, .7f))
                if (chip.big.isNotEmpty()) write(c, chip.big, x + w - 34f - large.measureText(chip.big), y + h / 2f + 14f, large, ink)
                if (f.turning == chip.entity && chip.dial != null) bar(c, x + 40f, y + h - 18f, x + w - 40f, 6f, level(chip), part(ink, .25f), ink)
                x += w + 24f
            }
            y += h + 24f
        }
    }

    private fun music(c: Canvas, m: MusicLink.Showing, on: Int, y: Float) {
        val says = says(m)
        val wide = says.fold(0f) { w, s -> w + label.measureText(s) + 72f }
        val words = Kit.cut(listOf(m.song.title, by(m)).filter { it.isNotEmpty() }.joinToString("   "), value, 620f)
        val all = 72f + value.measureText(words) + 32f + wide + 12f
        var x = MID - all / 2f
        fill(c, x, y, x + all, y + 80f, 40f, 0x24FFFFFF)
        cover.draw(c, m.song.art, x + 10f, y + 10f, 60f, 30f / Kit.skin.round)
        x += 88f
        write(c, words, x, y + 49f, value, WHITE)
        x += value.measureText(words) + 24f
        says.forEachIndexed { i, s ->
            val w = label.measureText(s) + 60f
            if (i == on) fill(c, x, y + 10f, x + w, y + 70f, 30f, WHITE)
            write(c, s, x + 30f, y + 50f, label, if (i == on) BLACK else SOFT)
            x += w + 12f
        }
    }

    private fun cameras(c: Canvas, f: Room, y: Float) {
        val h = 216f
        val w = h * 16f / 9f
        val step = w + 24f
        val all = f.cameras.size * step - 24f
        val x0 = if (all <= 1792f) MID - all / 2f else 64f - (f.camera.coerceAtLeast(0) * step - 704f).coerceIn(0f, all - 1792f)
        f.cameras.forEachIndexed { i, cam ->
            val x = x0 + i * step
            if (x > 1920f || x + w < 0f) return@forEachIndexed
            camera(c, cam, x, y, x + w, y + h, 32f, 0x24FFFFFF, SOFT)
            if (i == f.camera) edge(c, x - 5f, y - 5f, x + w + 5f, y + h + 5f, 37f, WHITE, 5f)
        }
    }

    private companion object {
        const val MID = 960f
        const val ROUND = 56f
        const val SOFT = 0xC7FFFFFF.toInt()
        const val LIGHT = 0xFFFFDA85.toInt()
        const val HEAT = 0xFFFF9E5C.toInt()
    }
}

/** One above another, in a panel that comes out from the side. */
internal class Drawer(view: View) : Fitting(view) {
    override val columns = 1
    override val choices = 1
    override val beside = true
    private val gone = Glide(view, 0f, 260)

    override fun draw(c: Canvas, f: Room, p: Float) {
        c.saveLayerAlpha(0f, 0f, 1000f, 1080f, (255 * p).toInt())
        c.translate(-70f * (1f - p), 0f)
        fill(c, L, 24f, R, 1056f, 36f, 0xFF16201B.toInt())
        write(c, Kit.cut(f.title, title, R - L - 80f), L + 40f, 112f, title, INK)
        if (f.bare) { Kit.wrap(f.note, value, R - L - 80f, 4).forEachIndexed { i, s -> write(c, s, L + 40f, 190f + i * 38f, value, DIM) }; return c.restore() }
        val tall = heights(f)
        // As far down as it needs to go for the one with the highlight to be seen, with what's either side of it.
        val now = if (f.on >= 0 && !f.menu) 0 else if (f.camera >= 0) tall.lastIndex else f.at.coerceAtLeast(0) + if (f.tune != null && !f.menu) 1 else 0
        val end = tall.fold(0f) { h, it -> h + it + GAP } - GAP
        val room = FOOT - TOP
        val y0 = tall.take(now).fold(0f) { h, it -> h + it + GAP }
        gone.to((y0 + tall.getOrElse(now) { 0f } / 2f - room / 2f).coerceIn(0f, maxOf(0f, end - room)))
        c.save()
        c.clipRect(L, TOP - 8f, R, FOOT + 8f)
        var y = TOP - gone.step()
        if (f.tune != null && !f.menu) { music(c, f.tune, f.on, y); y += MUSIC + GAP }
        f.all.forEachIndexed { i, chip -> val h = high(chip); if (y < FOOT && y + h > TOP) control(c, chip, y, h, i == f.at, f.turning == chip.entity); y += h + GAP }
        if (f.cameras.isNotEmpty() && !f.menu) cameras(c, f, y)
        c.restore()
        val lines = f.help.split("   ").let { l -> if (Prompts.width(f.help, help) <= R - L - 80f) listOf(f.help) else l }
        lines.takeLast(2).asReversed().forEachIndexed { i, s -> tell(c, Prompts.cut(s, help, R - L - 80f), L + 40f, 1024f - i * 40f, help, if (f.loud) INK else DIM) }
        c.restore()
    }

    private fun high(chip: Chip) = if (chip.dial != null) 128f else 88f
    private fun heights(f: Room) = (if (f.tune != null && !f.menu) listOf(MUSIC) else emptyList()) + f.all.map(::high) + if (f.cameras.isNotEmpty() && !f.menu) listOf(CAM) else emptyList()

    private fun control(c: Canvas, chip: Chip, y: Float, h: Float, main: Boolean, turning: Boolean) {
        fill(c, L + 28f, y, R - 28f, y + h, 24f, if (main) INK else Kit.skin.tile)
        val ink = if (main) Kit.skin.page else INK
        val soft = if (main) 0xB80F1714.toInt() else DIM
        val mid = if (chip.dial != null) y + 50f else y + h / 2f
        icon(c, chip.icon, L + 54f, mid - 19f, 38f, if (main || !chip.lit) ink else LEAF)
        // How warm it is as well as how warm it's meant to be, where there's room.
        val said = Kit.cut(if (chip.big.isNotEmpty() && chip.value.isNotEmpty()) "${chip.value.substringBefore(" \u00b7 ")}   ${chip.big}" else much(chip), value, 260f)
        val w = value.measureText(said)
        write(c, said, R - 56f - w, mid + 9f, value, if (chip.lit && !main) INK else soft)
        write(c, Kit.cut(chip.label, label, R - L - 200f - w), L + 112f, mid + 10f, label, ink)
        if (chip.dial != null) bar(c, L + 56f, y + 90f, R - 56f, if (turning) 14f else 8f, level(chip), if (main) 0x2E0F1714 else TRACK, if (main) 0xFF24774C.toInt() else if (chip.lit) LEAF else DIM)
    }

    private fun music(c: Canvas, m: MusicLink.Showing, on: Int, y: Float) {
        cover.draw(c, m.song.art, L + 28f, y, 96f, 18f)
        write(c, Kit.cut(m.song.title, label, R - L - 190f), L + 146f, y + 42f, label, INK)
        write(c, Kit.cut(by(m), value, R - L - 190f), L + 146f, y + 78f, value, DIM)
        val says = says(m)
        val w = (R - L - 56f - 2 * 12f) / 3f
        says.forEachIndexed { i, s ->
            val x = L + 28f + i * (w + 12f)
            fill(c, x, y + 114f, x + w, y + 178f, 22f, if (i == on) INK else Kit.skin.tile)
            write(c, s, middle(label, x + w / 2f, s), y + 156f, label, if (i == on) Kit.skin.page else INK)
        }
    }

    private fun cameras(c: Canvas, f: Room, y: Float) {
        val w = if (f.cameras.size == 1) R - L - 56f else 380f
        val step = w + 16f
        val x0 = L + 28f - (f.camera.coerceAtLeast(0) * step - 40f).coerceIn(0f, maxOf(0f, f.cameras.size * step - 16f - (R - L - 56f)))
        f.cameras.forEachIndexed { i, cam ->
            val x = x0 + i * step
            camera(c, cam, x, y, x + w, y + CAM, 24f, Kit.skin.tile, DIM)
            if (i == f.camera) edge(c, x + 2.5f, y + 2.5f, x + w - 2.5f, y + CAM - 2.5f, 22f, INK, 5f)
        }
    }

    private companion object {
        const val L = 152f
        const val R = 704f
        const val TOP = 156f
        const val FOOT = 944f
        const val GAP = 14f
        const val MUSIC = 178f
        const val CAM = 224f
        const val INK = 0xFFEEF2EE.toInt()
        const val DIM = 0xFFA3B0A8.toInt()
        const val LEAF = 0xFFC5E8CF.toInt()
        const val TRACK = 0xFF33413A.toInt()
    }
}

/** A board of its own: each control on a tile, with what it's at written large. */
internal class Tiles(view: View) : Fitting(view) {
    override val columns = 3
    override val choices = 3
    private val huge = Kit.text(Kit.display, 100f, Kit.TEXT, -3f)
    private val big = Kit.text(Kit.display, 50f, Kit.TEXT, -1f)

    override fun draw(c: Canvas, f: Room, p: Float) {
        c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * p).toInt())
        val s = .97f + .03f * p
        c.scale(s, s, 960f, 540f)
        val ink = Kit.tone(Kit.TEXT)
        val dim = Kit.tone(Kit.MUTED)
        write(c, f.title, L, 92f, title, ink)
        if (f.bare) { write(c, f.note, L + title.measureText(f.title) + 30f, 90f, value, dim); return c.restore() }
        tell(c, Prompts.cut(f.help, help, R - L - title.measureText(f.title) - 60f), R - Prompts.width(Prompts.cut(f.help, help, R - L - title.measureText(f.title) - 60f), help), 90f, help, if (f.loud) ink else dim)
        var y = 128f
        if (f.tune != null && !f.menu) { music(c, f.tune, f.on, y, ink, dim); y += 124f + G }
        val eyes = f.cameras.isNotEmpty() && !f.menu
        val foot = 1048f - if (eyes) 230f + G else 0f
        val high = ((foot - y + G) / f.lines.size.coerceAtLeast(1) - G).coerceAtMost(if (f.menu) 260f else 448f)
        var i = 0
        for (line in f.lines) {
            // What's in a short line has more room.
            val w = if (f.menu) (R - L - 2 * G) / 3f else (R - L - (line.size - 1) * G) / line.size
            line.forEachIndexed { n, chip -> tile(c, f, chip, L + n * (w + G), y, w, high, i++ == f.at, ink, dim) }
            y += high + G
        }
        if (eyes) cameras(c, f, 1048f - 230f, ink, dim)
        c.restore()
    }

    private fun ring(c: Canvas, l: Float, t: Float, r: Float, b: Float, round: Float, ink: Int) {
        edge(c, l - 2.5f, t - 2.5f, r + 2.5f, b + 2.5f, round + 2.5f, Kit.skin.page, 5f)
        edge(c, l - 7.5f, t - 7.5f, r + 7.5f, b + 7.5f, round + 7.5f, ink, 5f)
    }

    private fun tile(c: Canvas, f: Room, chip: Chip, x: Float, y: Float, w: Float, h: Float, main: Boolean, ink: Int, dim: Int) {
        val hot = warm(chip) && chip.lit
        // Something open isn't on, and says so for itself.
        val yellow = chip.lit && !hot && !chip.entity.startsWith("cover.")
        fill(c, x, y, x + w, y + h, ROUND, if (yellow) LIT else Kit.skin.tile)
        val words = if (yellow) OVER else if (hot) glowing else ink
        val soft = if (yellow) part(OVER, .8f) else if (hot) words else dim
        val low = y + h - 40f - if (chip.dial != null && h >= 200f) 44f else 0f
        val said = much(chip)
        // How warm it is, beside how warm it's meant to be.
        val more = if (chip.big.isNotEmpty() && chip.value.isNotEmpty()) "${chip.label} \u00b7 ${chip.value.substringBefore(" \u00b7 ")}" else chip.label
        if (h < 200f) {
            icon(c, chip.icon, x + 34f, y + h / 2f - 24f, 48f, words, 1.7f)
            val v = Kit.cut(said, big, w * .5f)
            write(c, v, x + w - 34f - big.measureText(v), y + h / 2f + 17f, big, words)
            val room = w - 170f - big.measureText(v)
            write(c, Kit.cut(if (label.measureText(more) <= room) more else chip.label, label, room), x + 106f, y + h / 2f + 10f, label, words)
            if (chip.dial != null) bar(c, x + 106f, y + h - 26f, x + w - 34f, 8f, level(chip), part(words, .18f), words)
        } else {
            icon(c, chip.icon, x + 38f, y + 36f, 54f, words, 1.6f)
            val p = if (h >= 330f && huge.measureText(said) <= w - 80f) huge else big
            val v = Kit.cut(said, p, w - 80f)
            write(c, v, x + 38f, low, p, words)
            write(c, Kit.cut(more, value, w - 80f), x + 40f, low - p.textSize * .82f - 20f, value, soft)
            if (chip.dial != null) bar(c, x + 40f, y + h - 54f, x + w - 40f, 14f, level(chip), part(words, .18f), words)
        }
        if (main) ring(c, x, y, x + w, y + h, ROUND, if (f.turning == chip.entity) words else ink)
    }

    private fun music(c: Canvas, m: MusicLink.Showing, on: Int, y: Float, ink: Int, dim: Int) {
        fill(c, L, y, R, y + 124f, ROUND, Kit.skin.tile)
        cover.draw(c, m.song.art, L + 18f, y + 18f, 88f, 24f / Kit.skin.round)
        var r = R - 28f
        val says = says(m)
        for (i in says.indices.reversed()) {
            val w = label.measureText(says[i]) + 72f
            fill(c, r - w, y + 28f, r, y + 96f, 34f, if (i == on) ink else Kit.skin.well)
            write(c, says[i], r - w + 36f, y + 72f, label, if (i == on) Kit.skin.page else ink)
            r -= w + 16f
        }
        write(c, Kit.cut(m.song.title, label, r - L - 150f), L + 130f, y + 56f, label, ink)
        write(c, Kit.cut(by(m), value, r - L - 150f), L + 130f, y + 92f, value, dim)
    }

    private fun cameras(c: Canvas, f: Room, y: Float, ink: Int, dim: Int) {
        val n = f.cameras.size
        val w = if (n <= 4) (R - L - (n - 1) * G) / n else 409f
        val step = w + G
        val x0 = L - (f.camera.coerceAtLeast(0) * step - 2 * step).coerceIn(0f, maxOf(0f, n * step - G - (R - L)))
        f.cameras.forEachIndexed { i, cam ->
            val x = x0 + i * step
            if (x > 1920f || x + w < 0f) return@forEachIndexed
            camera(c, cam, x, y, x + w, y + 230f, ROUND, Kit.skin.tile, dim)
            if (i == f.camera) ring(c, x, y, x + w, y + 230f, ROUND, ink)
        }
    }

    private companion object {
        const val L = 64f
        const val R = 1856f
        const val G = 24f
        const val ROUND = 40f
        const val LIT = 0xFFFFD76A.toInt()
        const val OVER = 0xFF3B2A00.toInt()
    }
}
