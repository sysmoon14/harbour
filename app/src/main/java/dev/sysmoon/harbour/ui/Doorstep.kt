package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextUtils
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Board
import dev.sysmoon.harbour.core.Notice
import dev.sysmoon.harbour.core.Post
import dev.sysmoon.harbour.link.Stills

/**
 * What the house has to say, at the top of the screen over whatever is on: someone at
 * the door, or a message from an automation. It never takes a press, and it goes by
 * itself. Still pictures only: a second video would fight the film for the TV's
 * decoder.
 *
 * It's in the middle, level with the buttons and the time, as that's the one place where nothing else of Harbour's ever is: a
 * film has its subtitles, its clock and what's next round the other edges. It slides down from the top, and once there has been
 * time to read it, shrinks to a word or two.
 */
class Doorstep(context: Context, private val lone: Boolean = false, private val gone: () -> Unit) : View(context) {
    private val board = Board(SystemClock::elapsedRealtime)
    var notice: Notice? = null
        private set
    /** What to go on drawing while it goes. */
    private var last: Notice? = null
    private var picture: Bitmap? = null
    private var visit = 0
    private val stills = Stills(640, 360) { _, b -> put(b) }
    private val turn = Runnable { turn() }
    private val shrink = Runnable { small = true; settle.to(1f) }
    /** It has been read, and is out of the way until its time is up. */
    var small = false
        private set
    /** From all of it, to a word or two. */
    private val settle = Glide(this, 0f, 340)

    private val dark = Kit.fill(0xFF101C2B.toInt())
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blank = Kit.stroke(Kit.MUTED, 1.6f)
    private val title = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val large = Kit.text(Kit.display, 38f, Kit.TEXT, -.3f)
    private val soft = Kit.text(Kit.body, 25f, 0xFFD5DDE6.toInt())
    private val brief = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val does = Kit.text(Kit.strong, 25f, Kit.GOLD)
    private val key = Kit.text(Kit.strong, 22f, Kit.GOLD)
    private val cap = Kit.stroke(Kit.GOLD, 2f)
    private val rule = Kit.fill(0x2EFFFFFF)
    private val track = Kit.stroke(0x33FFFFFF, 5f)
    private val ring = Kit.stroke(Kit.GOLD, 5f)
    private val plate = Kit.fill(0)
    private val mark = Kit.stroke(Kit.GOLD, 1.9f)
    private val fit = Matrix()
    /** Where it is before it shrinks, in its own view. */
    internal val full = RectF()
    private val box = RectF()
    private var head: StaticLayout? = null
    private var body: StaticLayout? = null
    /** What holding Home does, after "Hold Home". */
    private var hint = ""
    /** Beside the words, or under them if it won't fit. */
    private var beside = false
    private var room = W
    private var since = 0L
    /** The first one over another app comes before there's a size to go by. */
    private val scale get() = if (width > 0) width / W else resources.displayMetrics.widthPixels / 1920f

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; Glass.watch(this) }

    fun post(p: Post) {
        when (p) { is Post.Say -> board.post(p.notice); is Post.Clear -> board.clear(p.tag) }
        turn()
    }

    private fun turn() {
        removeCallbacks(turn)
        val next = board.turn()
        if (next == null) { if (notice != null) leave() } else if (next != notice) enter(next)
        board.wait()?.let { postDelayed(turn, it + 20) }
    }

    private fun enter(next: Notice) {
        // The same thing said again changes in place; anything else arrives.
        val same = notice != null && next.tag.isNotEmpty() && notice?.tag == next.tag
        if (!same || notice?.camera != next.camera || notice?.image != next.image) { picture = null; load(next) }
        notice = next
        last = next
        since = SystemClock.elapsedRealtime()
        // Whatever has changed about it is there to be read.
        small = false
        if (same) settle.to(0f) else settle.snap(0f)
        removeCallbacks(shrink)
        next.read?.let { postDelayed(shrink, it) }
        lay(next)
        visibility = VISIBLE
        animate().cancel()
        if (alpha == 0f || !same) { alpha = 0f; translationY = -full.bottom * scale }
        animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(DecelerateInterpolator(2f))
        invalidate()
    }

    /** How wide it can be. At home it's between the buttons and the time. Over anything else there's nothing to miss. */
    private fun room() = if (Hub.onHome == null) W else (2 * (960f - TopBar.ends) - 40f).coerceIn(460f, W)

    /** Measures it, once for each thing it says and whenever there's more room or less. */
    private fun lay(n: Notice) {
        room = room()
        hint = if (!lone || n.full.isEmpty() && n.opens.isEmpty()) "" else if (n.does.isNotEmpty()) "to ${n.does}" else if (n.full.isNotEmpty()) "to look" else if (n.bell) "to watch" else "to open it"
        val tip = if (hint.isEmpty()) 0f else hinted()
        if (n.pictured) {
            head = text(n.title, large, (PW - 2 * IN - lead(n)).toInt(), 2)
            body = if (n.message.isEmpty()) null else text(n.message, soft, (PW - 2 * IN).toInt(), 2)
            full.set(W / 2f - PW / 2f, TOP, W / 2f + PW / 2f, TOP + PH)
            // Dark behind the words and just above them, and clear over the rest of the picture.
            val from = full.bottom - FOOT - words()
            shade.shader = LinearGradient(0f, from - 84f, 0f, from + 14f, 0x00080F19, 0xF0080F19.toInt(), Shader.TileMode.CLAMP)
            return
        }
        val most = minOf(room - SIDE, if (hint.isEmpty()) 600f else 460f)
        val said = minOf(most, maxOf(title.measureText(n.title), soft.measureText(n.message)) + 1f).toInt()
        head = text(n.title, title, said, 2)
        body = if (n.message.isEmpty()) null else text(n.message, soft, said, 3)
        // As wide as its longest line, now that it's known where the lines end.
        val wide = listOfNotNull(head, body).maxOf { l -> (0 until l.lineCount).maxOf(l::getLineWidth) }
        beside = tip > 0f && SIDE + wide + GAP + tip <= room
        val w = SIDE + if (beside) wide + GAP + tip else maxOf(wide, tip)
        full.set((W - w) / 2f, TOP, (W + w) / 2f, TOP + maxOf(LOW, words() + 32f))
    }

    /** How tall what it says is, one thing under another. */
    private fun words() = (head?.height ?: 0) + (body?.let { it.height + 4f } ?: 0f) + if (hint.isEmpty() || beside && last?.pictured == false) 0f else 48f
    /** Room before a title over a picture for the colour an automation gave it. */
    private fun lead(n: Notice) = if (n.colour == Notice.GOLD) 0f else 30f
    private fun hinted() = does.measureText("Hold") + 10f + key.measureText("Home") + 24f + 10f + does.measureText(hint)

    private fun text(s: String, p: android.text.TextPaint, wide: Int, lines: Int) = StaticLayout.Builder.obtain(s, 0, s.length, p, wide).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build()

    private fun load(n: Notice) {
        val mine = ++visit
        // A bell camera has just been pressed awake, so asking again costs its battery next to nothing.
        if (n.camera.isNotEmpty()) return stills.start(listOf(n.camera), 1_200)
        stills.stop()
        if (n.image.isNotEmpty()) Hub.background("Notification picture") {
            val b = Hub.house.picture(n.image, 640, 360)
            Hub.main.post { if (visit == mine && b != null) put(b) }
        }
    }

    private fun put(b: Bitmap) {
        picture = b
        image.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            val s = maxOf(PW / b.width, PH / b.height)
            fit.setScale(s, s)
            fit.postTranslate((W - b.width * s) / 2f, TOP + (PH - b.height * s) / 2f)
            setLocalMatrix(fit)
        }
        invalidate()
    }

    private fun leave() {
        stills.stop()
        visit++
        notice = null
        removeCallbacks(shrink)
        animate().alpha(0f).translationY(-(if (small) 112f else full.bottom) * scale).setDuration(200).setInterpolator(AccelerateInterpolator(1.5f)).withEndAction { if (notice == null) { visibility = INVISIBLE; picture = null; last = null; gone() } }
    }

    fun away() {
        board.clear("")
        removeCallbacks(turn)
        if (notice != null) leave()
    }

    override fun onDetachedFromWindow() { stills.stop(); removeCallbacks(turn); removeCallbacks(shrink); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val n = last ?: return
        // Another button has appeared, or they've gone home while it's there.
        if (room() != room) lay(n)
        c.scale(scale, scale)
        val s = settle.step()
        val word = if (s > 0f) Kit.cut(n.small(System.currentTimeMillis()), brief, 300f) else ""
        val less = 80f + brief.measureText(word)
        // It shrinks towards the middle of the line that the buttons are on.
        box.set(mix(full.left, (W - less) / 2f, s), mix(full.top, 48f, s), mix(full.right, (W + less) / 2f, s), mix(full.bottom, 112f, s))
        val round = mix(if (n.pictured) 44f else ROUND, 32f, s)
        // The glass is drawn where it is on the screen, so what shows through is what's behind.
        c.save()
        c.translate(-LEFT, 0f)
        Glass.pane(c, LEFT + box.left, box.top, LEFT + box.right, box.bottom, round, lone, raised = false)
        c.restore()
        // One goes before the other comes.
        val big = 1f - s * 2.2f
        if (big > 0f) faded(c, big) { if (n.pictured) pictured(c, n, round) else plain(c, n) }
        val tiny = (s - .55f) / .45f
        if (tiny > 0f) faded(c, tiny) {
            badge(c, n, box.left + 32f, 80f, 21f, 22f)
            c.drawText(word, box.left + 66f, 89f, brief)
        }
        // It moves about a pixel a time, so ten a second is as smooth as sixty, and leaves the film alone.
        if (n.bell && notice != null && left(n) > 0f && visibility == VISIBLE) postInvalidateDelayed(100)
    }

    private inline fun faded(c: Canvas, a: Float, draw: () -> Unit) {
        val all = if (a < 1f) c.saveLayerAlpha(box, (255 * a).toInt()) else c.save()
        draw()
        c.restoreToCount(all)
    }

    /** The picture is all of it, with the words over its foot. */
    private fun pictured(c: Canvas, n: Notice, round: Float) {
        // The edge of the glass stays outside it.
        val edge = if (Kit.young && !lone) 4f else 1.5f
        val r = round - edge
        box.inset(edge, edge)
        if (picture != null) c.drawRoundRect(box, r, r, image) else {
            c.drawRoundRect(box, r, r, dark)
            Icons.draw(c, if (n.camera.isEmpty()) "picture" else "cam", W / 2f - 28f, full.top + 60f, 56f, blank)
        }
        c.drawRoundRect(box, r, r, shade)
        box.inset(-edge, -edge)
        val x = full.left + IN
        var y = full.bottom - FOOT - words()
        if (lead(n) > 0f) { plate.color = n.colour; c.drawCircle(x + 8f, y + 24f, 8f, plate) }
        y = put(c, head, x + lead(n), y)
        y = put(c, body, x, y + 4f)
        if (hint.isNotEmpty()) hint(c, x, y + 37f)
    }

    private fun plain(c: Canvas, n: Notice) {
        val middle = full.top + minOf(full.height(), LOW) / 2f
        badge(c, n, full.left + 47f, middle, 32.5f, 34f)
        val x = full.left + 102f
        var y = full.top + (full.height() - words()) / 2f
        y = put(c, head, x, y)
        y = put(c, body, x, y + 4f)
        if (hint.isEmpty()) return
        if (!beside) return hint(c, x, y + 37f)
        val at = full.right - END - hinted()
        c.drawRect(at - GAP / 2f - .75f, full.centerY() - 24f, at - GAP / 2f + .75f, full.centerY() + 24f, rule)
        hint(c, at, full.centerY() + 9f)
    }

    /** Says what's in [l] at [y], and where that ends. */
    private fun put(c: Canvas, l: StaticLayout?, x: Float, y: Float): Float {
        if (l == null) return y - 4f
        c.save()
        c.translate(x, y)
        l.draw(c)
        c.restore()
        return y + l.height
    }

    /** What the remote does about it, with the button drawn as one. */
    private fun hint(c: Canvas, x: Float, y: Float) {
        c.drawText("Hold", x, y, does)
        val l = x + does.measureText("Hold") + 10f
        val r = l + key.measureText("Home") + 24f
        c.drawRoundRect(l, y - 27f, r, y + 9f, 9f, 9f, cap)
        c.drawText("Home", l + 12f, y - 1f, key)
        c.drawText(hint, r + 10f, y, does)
    }

    /** What it's about. A reminder has a ring round it that runs down as it stays, so it can be left to go by itself. */
    private fun badge(c: Canvas, n: Notice, x: Float, y: Float, r: Float, icon: Float) {
        if (n.bell) {
            track.strokeWidth = r / 6.5f
            ring.strokeWidth = track.strokeWidth
            c.drawCircle(x, y, r, track)
            c.drawArc(x - r, y - r, x + r, y + r, -90f, 360f * left(n), false, ring)
        } else {
            plate.color = n.colour and 0xFFFFFF or 0x29000000
            c.drawCircle(x, y, r + 2.5f, plate)
        }
        mark.color = if (n.bell) Kit.GOLD else n.colour
        Icons.draw(c, n.mark, x - icon / 2f, y - icon / 2f, icon, mark)
    }

    private fun left(n: Notice) = 1f - ((SystemClock.elapsedRealtime() - since) / n.stays.toFloat()).coerceIn(0f, 1f)
    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    companion object {
        /** On the 1920 by 1080 grid: the most it can take up, from the top of the screen down. */
        const val W = 900f
        const val H = 360f
        const val LEFT = (1920f - W) / 2f
        private const val TOP = 32f
        /** A capsule with a line for each thing it says. */
        private const val LOW = 96f
        private const val ROUND = LOW / 2f
        /** What a capsule has either side of its words, and how much of that is after them. */
        private const val END = 40f
        private const val SIDE = 102f + END
        private const val GAP = 56f
        /** The size of one that is a picture, and how far in from its edges the words are. */
        private const val PW = 560f
        private const val PH = PW * 9f / 16f
        private const val IN = 32f
        private const val FOOT = 24f
    }
}
