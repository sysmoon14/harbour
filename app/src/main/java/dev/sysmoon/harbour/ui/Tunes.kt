package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Music
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Song
import dev.sysmoon.harbour.core.Tune
import dev.sysmoon.harbour.link.MusicLink

// Everything drawn about music, but for its cards: those are cards like any other.

/** A cover, square, with its corners taken off. The one before it stays until this one is here, unless that takes too long. */
class Cover(private val view: View) {
    private var art = NONE
    private var wanted = NONE
    private var since = 0L
    private var bitmap: Bitmap? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val plate = Kit.fill(0xFF1B2F4A.toInt())
    private val note = Kit.stroke(Kit.MUTED, 1.6f)
    private val fit = Matrix()

    fun draw(c: Canvas, address: String, x: Float, y: Float, size: Float, r: Float, seen: Float = 1f) {
        if (address != art) {
            if (address != wanted) { wanted = address; since = SystemClock.uptimeMillis() }
            val b = if (address.isEmpty()) null else Hub.art.cover(address) { view.invalidate() }
            val left = 2_500 - (SystemClock.uptimeMillis() - since)
            if (b != null || address.isEmpty() || left <= 0) {
                bitmap = b
                paint.shader = b?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
                // One that's only late is still looked for.
                if (b != null || address.isEmpty()) art = address
            } else view.postInvalidateDelayed(left)
        }
        val b = bitmap
        val a = (255 * seen).toInt()
        if (b == null) {
            plate.alpha = a; note.alpha = a
            c.drawRoundRect(x, y, x + size, y + size, r, r, plate)
            Icons.draw(c, "note", x + size * .32f, y + size * .32f, size * .36f, note)
            return
        }
        val s = maxOf(size / b.width, size / b.height)
        fit.setScale(s, s)
        fit.postTranslate(x + (size - b.width * s) / 2f, y + (size - b.height * s) / 2f)
        paint.shader.setLocalMatrix(fit)
        paint.alpha = a
        c.drawRoundRect(x, y, x + size, y + size, r, r, paint)
    }

    private companion object { const val NONE = "\u0000" }
}

private fun time(seconds: Double): String = seconds.toInt().let { if (it >= 3600) "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) else "%d:%02d".format(it / 60, it % 60) }

/** What's playing, in the corner of the menus. */
class MusicCard(context: Context) : Layer(context) {
    private var now: MusicLink.Showing? = null
    private var waiting: Tune? = null
    var up = false
        private set
    var lit = false
        set(v) { if (field != v) { field = v; heat.to(if (v) 1f else 0f); invalidate() } }
    private val heat = Glide(this, 0f, 110)
    private val cover = Cover(this)
    private val faces = Faces(18f)
    private val title = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val line = Kit.text(Kit.body, 24f, SOFT)
    private val place = Kit.text(Kit.strong, 22f, Kit.MUTED)
    private val speaker = Kit.stroke(Kit.MUTED, 2f)
    private val body = Kit.fill(0xEB08101D.toInt()).apply { setShadowLayer(30f, 0f, 12f, 0xB304080F.toInt()) }
    private val edge = Kit.stroke(0x47FFFFFF, 1.5f)
    private val track = Kit.fill(0x29FFFFFF)
    private val bar = Kit.fill(Kit.GOLD)
    private val gold = Kit.stroke(Kit.GOLD, 2.6f)
    private val soft = Kit.text(Kit.strong, 24f, Kit.gold)
    private val plate = Kit.fill(0xD908101D.toInt())
    private val ring = Kit.stroke(Kit.GOLD, 5f)
    private val box = RectF()
    private val clip = Path()

    init { visibility = View.INVISIBLE; alpha = 0f }

    override val reach get() = 130f..370f
    override fun dress() { for (p in arrayOf(bar, gold, soft, ring)) p.color = Kit.gold; invalidate() }

    fun show(s: MusicLink.Showing?, waiting: Tune?) {
        val there = s != null || waiting != null
        // Its words stay while it goes.
        if (there) { now = s; this.waiting = waiting; invalidate() }
        if (there == up) return
        up = there
        if (!there) lit = false
        animate().cancel()
        if (there) visibility = View.VISIBLE
        animate().alpha(if (there) 1f else 0f).setDuration(140).withEndAction { if (!up) visibility = View.INVISIBLE }
    }

    override fun paint(c: Canvas) {
        val h = heat.step()
        val wait = waiting
        val s = now
        val l = if (wait != null) R - 622f else L
        box.set(l, T, R, B)
        c.drawRoundRect(box, ROUND, ROUND, body)
        if (wait != null) {
            Icons.draw(c, "away", l + 28f, T + 46f, 60f, gold)
            c.drawText(MusicLink.NOBODY, l + 116f, T + 50f, title)
            c.drawText("${Kit.cut(wait.title, line, 480f - line.measureText(SOON))}$SOON", l + 116f, T + 86f, line)
            Prompts.draw(c, "[Back] Forget it", l + 116f, T + 126f, line)
        } else if (s != null) {
            cover.draw(c, s.song.art, l + 14f, T + 14f, 118f, 12f)
            val who = s.who
            val room = R - (if (who == null) 28f else 76f) - l - 152f
            c.drawText(Kit.cut(s.song.title, title, room), l + 152f, T + 44f, title)
            c.drawText(Kit.cut(s.line, line, room), l + 152f, T + 78f, line)
            Icons.draw(c, "speaker", l + 151f, T + 100f, 24f, speaker)
            c.drawText(Kit.cut(s.where, place, R - l - 262f), l + 184f, T + 120f, place)
            who?.let { faces.draw(c, it, Hub.art.face(it), R - 38f, T + 38f, 20f) }
            if (!s.on) Icons.draw(c, "play", R - 54f, B - 58f, 32f, gold)
            if (s.song.seconds > 0) {
                c.save()
                clip.rewind(); clip.addRoundRect(box, ROUND, ROUND, Path.Direction.CW)
                c.clipPath(clip)
                c.drawRect(l, B - 7f, R, B, track)
                c.drawRect(l, B - 7f, l + (R - l) * s.through(), B, bar)
                c.restore()
                if (up && s.on && !s.starting) postInvalidateDelayed(1_000)
            }
        }
        c.drawRoundRect(box, ROUND, ROUND, edge)
        if (h <= 0f) return
        ring.alpha = (255 * h).toInt()
        c.drawRoundRect(l - 4f, T - 4f, R + 4f, B + 4f, ROUND + 4f, ROUND + 4f, ring)
        if (wait != null) return
        val tip = if (s?.on == false) "[OK] Open   [Back] Stop" else "[OK] Now playing   [Back] Stop"
        plate.alpha = (0xD9 * h).toInt()
        soft.alpha = (255 * h).toInt()
        c.drawRoundRect(R - Prompts.width(tip, soft) - 32f, B + 12f, R, B + 56f, 22f, 22f, plate)
        Prompts.draw(c, tip, R - Prompts.width(tip, soft) - 16f, B + 43f, soft)
    }

    companion object {
        const val L = 1304f
        const val T = 150f
        const val R = 1824f
        const val B = 302f
        private const val ROUND = 20f
        internal const val SOFT = 0xFFD5DDE6.toInt()
        private const val SOON = " plays as soon as it does"
    }
}

/** The song with the screen to itself, and up from there the ones that are coming. */
class NowPage(context: Context) : Layer(context) {
    var now: MusicLink.Showing? = null
        private set
    var open = false
        private set
    /** What's next, rather than what's on. */
    var listing = false
        private set
    /** Whether anything of the home screen can still be seen past it. */
    var covering: (Boolean) -> Unit = {}
    /** The speakers are open over the end of it, and have buttons of their own to tell of. */
    var beside = false
        set(v) { field = v; invalidate() }
    var clock = ""
        set(v) { if (field != v) { field = v; invalidate() } }

    private var songs = emptyList<Song>()
    private var at = 0
    private var asked = false
    private val scroll = Glide(this, 0f, 150)
    private val turn = Glide(this, 0f, 180, fades = true)
    private val cover = Cover(this)

    private val hour = Kit.text(Kit.display, 52f, Kit.TEXT, -1f).apply { textAlign = Paint.Align.RIGHT; fontFeatureSettings = "tnum" }
    private val kicker = Kit.text(Kit.strong, 26f, Kit.GOLD)
    private val title = Kit.text(Kit.display, 72f, Kit.TEXT, -1f)
    private val by = Kit.text(Kit.body, 32f, MusicCard.SOFT)
    private val word = Kit.text(Kit.strong, 26f, Kit.TEXT).apply { fontFeatureSettings = "tnum" }
    private val hint = Kit.text(Kit.body, 26f, MusicCard.SOFT).apply { textAlign = Paint.Align.CENTER }
    private val head = Kit.text(Kit.display, 40f, Kit.TEXT)
    private val name = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val sub = Kit.text(Kit.body, 25f, 0xFFB9CBD8.toInt())
    private val end = Kit.text(Kit.strong, 25f, Kit.TEXT).apply { textAlign = Paint.Align.RIGHT; fontFeatureSettings = "tnum" }
    private val icon = Kit.stroke(Kit.TEXT, 2f)
    private val track = Kit.fill(0x42FFFFFF)
    private val bar = Kit.fill(Kit.GOLD)
    private val lit = Kit.fill(Kit.LIT)
    private val shade = Fall(480f, 1080f, false, listOf(0x0004080F, 0xC204080F, 0xF204080F), listOf(0f, .46f, .82f))

    init { visibility = View.INVISIBLE; alpha = 0f; Glass.watch(this) }

    override fun dress() { kicker.color = Kit.gold; bar.color = Kit.gold; invalidate() }

    fun show(s: MusicLink.Showing) {
        now = s
        listing = false
        turn.snap(0f)
        open = true
        songs = emptyList()
        look()
        animate().cancel()
        visibility = View.VISIBLE
        animate().alpha(1f).setDuration(160)
        covering(true)
        invalidate()
    }

    fun close() {
        if (!open) return
        open = false
        covering(false)
        animate().cancel()
        animate().alpha(0f).setDuration(140).withEndAction { if (!open) visibility = View.INVISIBLE }
    }

    /** The same music, whatever has become of it. */
    fun take(s: MusicLink.Showing) {
        if (!open) return
        val other = s.song.id != now?.song?.id || s.lead != now?.lead
        now = s
        if (other) {
            val i = songs.indexOfFirst { it.id == s.song.id }
            // The highlight stays with its song as those before it go.
            if (i > 0) { songs = songs.drop(i); at = (at - i).coerceAtLeast(0); scroll.snap(top(at)) }
            look()
        }
        invalidate()
    }

    /** What's coming is asked for as soon as this opens, so that it's there when they look. */
    private fun look() {
        val s = now ?: return
        if (s.outside || s.starting) return
        if (asked) return
        asked = true
        Hub.music.songs(s) { got ->
            asked = false
            if (got == null || !open) return@songs
            val on = songs.getOrNull(at)?.id
            // It may have gone on to another since this was asked.
            songs = got.dropWhile { g -> g.id != now?.song?.id }.ifEmpty { got }
            at = songs.indexOfFirst { it.id == on }.coerceAtLeast(0)
            scroll.snap(top(at))
            invalidate()
        }
    }

    /** False when there's nothing that way, or it isn't for this: down from the song is the speakers. */
    fun move(dir: Dir): Boolean {
        val s = now ?: return false
        if (!listing) return when (dir) {
            Dir.LEFT -> { Hub.music.previous(s); true }
            Dir.RIGHT -> { Hub.music.next(s); true }
            Dir.UP -> { if (s.outside) Hub.murmur("What's next is in the app that's playing") else list(true); true }
            Dir.DOWN -> false
        }
        when (dir) {
            Dir.LEFT -> list(false)
            Dir.UP -> if (at > 0) at-- else return true
            Dir.DOWN -> if (at < songs.lastIndex) at++ else return true
            Dir.RIGHT -> return true
        }
        scroll.to(top(at))
        invalidate()
        return true
    }

    fun press() {
        val s = now ?: return
        val song = songs.getOrNull(at)
        if (!listing || at == 0 || song == null) Hub.music.toggle(s) else Hub.music.jump(s, song)
    }

    /** True when there was something to go back from short of closing. */
    fun back(): Boolean { if (!listing) return false; list(false); return true }

    private fun list(on: Boolean) { listing = on; at = 0; scroll.snap(0f); if (on) look(); turn.to(if (on) 1f else 0f); invalidate() }

    private fun top(i: Int) = (i - 5).coerceIn(0, maxOf(0, songs.size - ROWS)) * STEP

    override fun paint(c: Canvas) {
        val s = now ?: return
        val t = turn.step()
        if (t < 1f) { shade.draw(c); if (t <= 0f) one(c, s) }
        if (t > 0f) {
            val all = if (t < 1f) c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * t).toInt()) else -1
            c.drawColor(if (Kit.young) Kit.NAVY else 0xFF122639.toInt())
            many(c, s)
            if (all >= 0) c.restoreToCount(all)
        }
        Kit.words(c, clock, 1824f, 94f, hour)
        if (open && s.on && !s.starting) postInvalidateDelayed(500)
    }

    private fun one(c: Canvas, s: MusicLink.Showing) {
        cover.draw(c, s.song.art, 96f, 640f, 276f, 20f)
        val said = if (s.rooms.size < 2) s.where else "${s.rooms.size} speakers"
        val wide = 84f + word.measureText(said)
        val room = 1824f - 416f - wide - 44f
        Glass.pane(c, 1824f - wide, 856f, 1824f, 916f, 30f, raised = false)
        Icons.draw(c, "speaker", 1824f - wide + 22f, 872f, 28f, icon)
        c.drawText(said, 1824f - 24f - word.measureText(said), 895f, word)
        val lines = Kit.wrap(s.song.title, title, room, 2)
        c.drawText(Kit.cut(if (s.starting) s.song.by else s.song.by.ifEmpty { s.song.from }, by, room), 416f, 904f, by)
        lines.asReversed().forEachIndexed { i, l -> c.drawText(l, 413f, 847f - i * 78f, title) }
        c.drawText(Kit.cut(s.whose, kicker, room), 416f, 847f - lines.size * 78f + 4f, kicker)
        through(c, s, 96f, 946f, 1728f)
        c.drawText(if (s.starting) "0:00" else time(s.place()), 96f, 1002f, word)
        if (s.song.seconds > 0) time(s.song.seconds.toDouble()).let { c.drawText(it, 1824f - word.measureText(it), 1002f, word) }
        val what = if (s.starting) s.line else if (!s.on) "${s.line}   [OK] Carry on" else Prompt.line("[OK] Pause", "[Left][Right] Change song", if (s.outside) "" else "[Up] What's next", "[Down] Speakers")
        if (!beside) Prompts.draw(c, what, 960f, 1001f, hint)
    }

    private fun through(c: Canvas, s: MusicLink.Showing, x: Float, y: Float, w: Float) {
        c.drawRoundRect(x, y, x + w, y + 8f, 4f, 4f, track)
        val f = w * s.through()
        if (f > 1f) c.drawRoundRect(x, y, x + maxOf(8f, f), y + 8f, 4f, 4f, bar)
    }

    private fun many(c: Canvas, s: MusicLink.Showing) {
        cover.draw(c, s.song.art, 96f, 132f, 560f, 28f)
        c.drawText(Kit.cut(s.whose, kicker, 740f), 96f, 754f, kicker)
        val big = title.textSize
        title.textSize = 68f
        if (title.measureText(s.song.title) > 760f) title.textSize = 52f
        c.drawText(Kit.cut(s.song.title, title, 760f), 94f, 826f, title)
        title.textSize = big
        c.drawText(Kit.cut(s.song.by, by, 740f), 96f, 875f, by)
        through(c, s, 96f, 924f, 700f)
        c.drawText(time(s.place()), 96f, 976f, word)
        val where = Kit.cut(s.where, word, 400f)
        val x = 446f - (word.measureText(where) + 40f) / 2f
        Icons.draw(c, "speaker", x, 953f, 28f, icon)
        c.drawText(where, x + 40f, 976f, word)
        if (s.song.seconds > 0) time(s.song.seconds.toDouble()).let { c.drawText(it, 796f - word.measureText(it), 976f, word) }
        c.drawText("What's next", 940f, 186f, head)
        c.save()
        c.clipRect(900f, FROM - 4f, 1860f, FROM + ROWS * STEP - 6f)
        val y0 = FROM - scroll.step()
        for ((i, song) in songs.withIndex()) {
            val y = y0 + i * STEP
            if (y > 1080f || y + 104f < FROM) continue
            val on = i == at
            if (on) c.drawRoundRect(912f, y, 1824f, y + 104f, 18f, 18f, lit)
            name.color = if (on) Kit.LIT_TEXT else Kit.TEXT
            sub.color = if (on) Kit.LIT_SUB else 0xFFB9CBD8.toInt()
            end.color = name.color
            val right = if (i == 0) if (s.on) "Playing" else "Paused" else if (song.seconds > 0) time(song.seconds.toDouble()) else ""
            val room = 912f - 84f - end.measureText(right)
            c.drawText(Kit.cut(song.title, name, room), 940f, y + 45f, name)
            c.drawText(Kit.cut(song.by, sub, room), 940f, y + 81f, sub)
            c.drawText(right, 1796f, y + 61f, end)
        }
        c.restore()
        if (songs.isEmpty()) { sub.color = Kit.MUTED; c.drawText(if (asked) "One moment" else "Nothing after this", 940f, FROM + 50f, sub) }
        Prompts.draw(c, Prompt.line(if (at > 0) "[OK] Play that song" else if (s.on) "[OK] Pause" else "[OK] Carry on", "[Left] Controls"), 940f, 990f, hint.apply { textAlign = Paint.Align.LEFT })
        hint.textAlign = Paint.Align.CENTER
    }

    private companion object {
        const val FROM = 214f
        const val STEP = 114f
        const val ROWS = 6
    }
}

/** Which speakers the music is on. Down the right of the screen, over whatever is there. */
class Speakers(context: Context) : Layer(context) {
    var open = false
        private set
    /** The speaker that leads the music this is about. */
    private var lead = ""
    private var rows = emptyList<Music.Choice>()
    private var id = ""
    var opened: () -> Unit = {}
    /** Runs when it has finished closing. */
    var closed: () -> Unit = {}
    private val slide = Glide(this, 0f, 190)
    private val scroll = Glide(this, 0f, 150)

    private val head = Kit.text(Kit.display, 46f, Kit.TEXT)
    private val part = Kit.text(Kit.strong, 23f, Kit.GOLD)
    private val name = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val sub = Kit.text(Kit.body, 22f, Kit.MUTED)
    private val hint = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val body = Kit.fill(0xFB08101D.toInt()).apply { setShadowLayer(60f, -20f, 0f, 0x9904080F.toInt()) }
    private val lit = Kit.fill(Kit.LIT)
    private val disc = Kit.fill(Kit.GOLD)
    private val rim = Kit.stroke(0xFF8D9BB0.toInt(), 3f)
    private val tick = Kit.stroke(Kit.INK, 3f)
    private val track = Kit.fill(0)
    private val bar = Kit.fill(Kit.GOLD)
    private val arrow = Kit.stroke(Kit.MUTED, 2.4f)

    init { visibility = View.INVISIBLE }

    override fun dress() { part.color = Kit.gold; invalidate() }

    fun show(lead: String) {
        this.lead = lead
        open = true
        opened()
        id = ""
        rows = Hub.music.choices(lead)
        id = (rows.firstOrNull { it.on } ?: rows.firstOrNull())?.speaker?.id.orEmpty()
        scroll.snap(0f)
        visibility = View.VISIBLE
        slide.to(1f, 190)
        invalidate()
    }

    fun close() {
        if (!open) return
        open = false
        slide.to(0f, 160)
        postDelayed({ if (!open) { visibility = View.INVISIBLE; closed() } }, 180)
    }

    fun again() { if (open) { rows = Hub.music.choices(lead); if (rows.none { it.speaker.id == id }) id = rows.firstOrNull()?.speaker?.id.orEmpty(); invalidate() } }

    fun move(dir: Dir) {
        val i = rows.indexOfFirst { it.speaker.id == id }
        val c = rows.getOrNull(i) ?: return
        when (dir) {
            Dir.UP -> rows.getOrNull(i - 1)?.let { id = it.speaker.id }
            Dir.DOWN -> rows.getOrNull(i + 1)?.let { id = it.speaker.id }
            Dir.LEFT -> if (c.on) Hub.music.louder(c, -STEP) else return
            Dir.RIGHT -> if (c.on) Hub.music.louder(c, STEP) else return
        }
        again()
        aim()
    }

    fun press() { rows.firstOrNull { it.speaker.id == id }?.let { lead = Hub.music.flip(lead, it); again() } }

    private fun aim() {
        val i = rows.indexOfFirst { it.speaker.id == id }
        val y = tops().getOrNull(i) ?: return
        val now = scroll.target
        scroll.to(if (i == 0) 0f else if (y - now < FROM) y - FROM - 48f else if (y + H - now > FOOT) y + H - FOOT else now)
    }

    /** Where each row starts, with what heads its part above it. */
    private fun tops(): List<Float> {
        var y = FROM
        var fit: Music.Fit? = null
        return rows.map { r -> if (r.fit != fit) { fit = r.fit; if (r.fit != Music.Fit.HERE) y += PART }; y.also { y += H + 6f } }
    }

    override fun paint(c: Canvas) {
        val p = slide.step()
        c.translate(820f * (1f - p), 0f)
        c.drawRect(1120f, 0f, 1920f, 1080f, body)
        c.drawText("Play it on", 1168f, 84f, head)
        c.save()
        c.clipRect(1120f, FROM - 10f, 1920f, FOOT + 10f)
        c.translate(0f, -scroll.step())
        var fit: Music.Fit? = null
        for ((i, y) in tops().withIndex()) {
            val r = rows[i]
            if (r.fit != fit) { fit = r.fit; HEADS[r.fit]?.let { c.drawText(it, 1172f, y - 16f, part) } }
            row(c, r, y)
        }
        c.restore()
        val on = rows.firstOrNull { it.speaker.id == id }
        val what = when { on == null -> "No speakers yet"; on.fit == Music.Fit.ALONE && !on.on -> "[OK] Move the music there"; on.on -> "[OK] Take it away   [Left][Right] Volume"; else -> "[OK] Add it" }
        Prompts.draw(c, what, 1172f, 1046f, hint)
    }

    private fun row(c: Canvas, r: Music.Choice, y: Float) {
        val s = r.speaker
        val on = s.id == id
        if (on) c.drawRoundRect(1152f, y, 1888f, y + H, 18f, 18f, lit)
        name.color = if (on) Kit.LIT_TEXT else Kit.TEXT
        sub.color = if (on) Kit.LIT_SUB else Kit.MUTED
        val alone = r.fit == Music.Fit.ALONE && !r.on
        if (alone) { arrow.color = if (on) Kit.LIT_TEXT else Kit.MUTED; Icons.draw(c, "right", 1184f, y + 31f, 30f, arrow) }
        else if (r.on) { c.drawCircle(1197f, y + 46f, 25f, disc); Icons.draw(c, "tick", 1183f, y + 32f, 28f, tick) }
        else { rim.color = if (on) Kit.LIT_SUB else 0xFF8D9BB0.toInt(); c.drawCircle(1197f, y + 46f, 23.5f, rim) }
        val room = if (r.on) 380f else 600f
        c.drawText(Kit.cut(s.name, name, room), 1244f, y + 40f, name)
        c.drawText(Kit.cut(if (alone) "Move the music there instead" else if (r.fit == Music.Fit.HERE) "This TV" else s.maker, sub, room), 1244f, y + 72f, sub)
        val v = s.volume
        if (!r.on || v == null) return
        track.color = if (on) 0x331B1606 else 0x38FFFFFF
        bar.color = if (on) 0xFF8A6A12.toInt() else Kit.gold
        c.drawRoundRect(1674f, y + 42f, 1864f, y + 52f, 5f, 5f, track)
        if (v > 0) c.drawRoundRect(1674f, y + 42f, 1674f + maxOf(10f, 1.9f * v), y + 52f, 5f, 5f, bar)
    }

    private companion object {
        const val STEP = 5
        const val FROM = 108f
        const val FOOT = 1000f
        const val H = 92f
        const val PART = 54f
        val HEADS = mapOf(Music.Fit.IN_TIME to "In time with this TV", Music.Fit.LOOSE to "May be a little out of time", Music.Fit.ALONE to "Can't join in")
    }
}

/** A question with a few answers, in the middle of the screen. */
class Question(context: Context) : Layer(context) {
    class Answer(val what: String, val then: String, val does: () -> Unit)
    var open = false
        private set
    private var title = ""
    private var why = ""
    private var answers = emptyList<Answer>()
    private var at = 0

    private val head = Kit.text(Kit.display, 46f, Kit.TEXT)
    private val line = Kit.text(Kit.body, 27f, MusicCard.SOFT)
    private val name = Kit.text(Kit.strong, 31f, Kit.TEXT)
    private val sub = Kit.text(Kit.body, 25f, Kit.MUTED)
    private val body = Kit.fill(0xFF0F1B2D.toInt()).apply { setShadowLayer(90f, 0f, 30f, 0xCC04080F.toInt()) }
    private val edge = Kit.stroke(0x33FFFFFF, 1.5f)
    private val lit = Kit.fill(Kit.LIT)

    init { visibility = View.INVISIBLE; alpha = 0f }

    fun ask(title: String, why: String, answers: List<Answer>) {
        this.title = title; this.why = why; this.answers = answers
        at = 0
        open = true
        animate().cancel()
        visibility = View.VISIBLE
        animate().alpha(1f).setDuration(120)
        invalidate()
    }

    fun close() { if (!open) return; open = false; animate().cancel(); animate().alpha(0f).setDuration(120).withEndAction { if (!open) visibility = View.INVISIBLE } }
    fun move(dir: Dir) { at = (at + when (dir) { Dir.UP -> -1; Dir.DOWN -> 1; else -> 0 }).coerceIn(0, answers.lastIndex); invalidate() }
    fun press() { val a = answers.getOrNull(at); close(); a?.does?.invoke() }

    override fun paint(c: Canvas) {
        c.drawColor(0x9904080F.toInt())
        val h = 218f + answers.size * 116f
        val t = 262f + (566f - h) / 2f
        c.drawRoundRect(500f, t, 1420f, t + h, 32f, 32f, body)
        c.drawRoundRect(501f, t + 1f, 1419f, t + h - 1f, 31f, 31f, edge)
        head.textSize = if (head.apply { textSize = 46f }.measureText(title) > 816f) 38f else 46f
        c.drawText(Kit.cut(title, head, 816f), 552f, t + 87f, head)
        c.drawText(Kit.cut(why, line, 816f), 552f, t + 138f, line)
        for ((i, a) in answers.withIndex()) {
            val y = t + 174f + i * 116f
            if (i == at) c.drawRoundRect(540f, y, 1380f, y + 108f, 20f, 20f, lit)
            name.color = if (i == at) Kit.LIT_TEXT else Kit.TEXT
            sub.color = if (i == at) Kit.LIT_SUB else Kit.MUTED
            c.drawText(Kit.cut(a.what, name, 776f), 572f, y + 46f, name)
            c.drawText(Kit.cut(a.then, sub, 776f), 572f, y + 84f, sub)
        }
    }
}

/** A few words at the foot of whatever is on, that nobody has to do anything about. */
class Murmur(context: Context, private val lone: Boolean = false) : Layer(context) {
    private var text = ""
    private val words = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val icon = Kit.stroke(Kit.GOLD, 3f)
    /** Runs once it has gone. */
    var gone: () -> Unit = {}
    private val hide = Runnable { animate().alpha(0f).setDuration(200).withEndAction { text = ""; visibility = View.INVISIBLE; gone() } }

    init { alpha = 0f; visibility = View.INVISIBLE; if (!lone) Glass.watch(this) }

    override val reach get() = if (lone) null else 900f..1040f

    fun say(what: String) {
        text = what
        removeCallbacks(hide)
        animate().cancel()
        visibility = View.VISIBLE
        animate().alpha(1f).setDuration(160)
        postDelayed(hide, (1_500L + 60L * what.length).coerceIn(3_500, 7_000))
        invalidate()
    }

    override fun paint(c: Canvas) {
        if (text.isEmpty()) return
        if (lone) c.translate(0f, height / k - 1080f)
        val quiet = " is paused here" in text
        val from = if (quiet) 176f else 130f
        val said = Kit.cut(text, words, 1500f)
        Glass.pane(c, 96f, 932f, from + words.measureText(said) + 34f, 1008f, 38f, lone)
        if (quiet) Icons.draw(c, "pause", 130f, 955f, 30f, icon)
        c.drawText(said, from, 980f, words)
    }

    companion object { const val H = 160f }
}
