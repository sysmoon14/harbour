package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.House
import dev.sysmoon.harbour.core.Zone
import dev.sysmoon.harbour.ui.Pen.BLACK
import dev.sysmoon.harbour.ui.Pen.WHITE
import dev.sysmoon.harbour.ui.Pen.bar
import dev.sysmoon.harbour.ui.Pen.blend
import dev.sysmoon.harbour.ui.Pen.disc
import dev.sysmoon.harbour.ui.Pen.edge
import dev.sysmoon.harbour.ui.Pen.fill
import dev.sysmoon.harbour.ui.Pen.icon
import dev.sysmoon.harbour.ui.Pen.part
import dev.sysmoon.harbour.ui.Pen.shape
import dev.sysmoon.harbour.ui.Pen.within
import dev.sysmoon.harbour.ui.Pen.write
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sign

/** One large picture, those either side of it, and the light it throws on the wall. Apps are only signs, so they're small, and all there at once. */
class FocusBoard(context: Context, pictures: Pictures) : Board(context, pictures) {
    override val stage = RectF(X, Y, X + W, Y + H)
    override val stageRound get() = ROUND

    private val tab = Kit.text(Kit.body, 28f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val chosen = Kit.text(Kit.strong, 28f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val clock = Kit.text(Kit.strong, 36f, Kit.TEXT, -.4f).apply { textAlign = Paint.Align.RIGHT }
    private val small = Kit.text(Kit.body, 26f, Kit.TEXT)
    private val bold = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val title = Kit.text(Kit.display, 64f, Kit.TEXT, -2f)
    private val left = Kit.text(Kit.strong, 32f, Kit.TEXT, -.4f)
    private val shade = fall(0f, H, 0f to 0, .46f to 0, .72f to 0x57000000, 1f to 0xD9000000.toInt())
    private val roof = fall(0f, 170f, 0f to 0x73000000, 1f to 0)

    /** Along the row, in cards. */
    private val along = Glide(this, 0f, MOVES)
    /** From one row, or one tab, to another: how far the new one has come. */
    private val change = Glide(this, 1f, MOVES)
    private val light = Glide(this, 1f, 800, fades = true)
    private val tabAt = Glide(this, 0f, 380)
    private val heat = Glide(this, 0f, 160)
    private val sheen = Glide(this, 0f, 160)
    /** How far down the apps have gone, and how far the one with the highlight has come forward. Whichever had it before is going back. */
    private var gone = 0f
    private val lines = Glide(this, 0f, 380)
    private val lift = Glide(this, 1f, 180)
    private var behind = ""

    /** The row that's on its way out, and which way that is. */
    private var old: Desk? = null
    private var oldAlong = 0f
    private var up = 0
    private var aside = 0

    private var shining: Shot? = null
    private var shone: Shot? = null

    override fun turn(d: Desk, was: Desk?, jump: Boolean) {
        val same = was != null && was.tab == d.tab && (grid(d) || was.row?.id == d.row?.id)
        if (was != null && was.card.id != d.card.id) { behind = was.card.id; lift.snap(0f); lift.to(1f) }
        if (jump) lift.snap(1f)
        if (jump || was == null) { along.snap(d.at.toFloat()); change.snap(1f); old = null; tabAt.snap(d.tab.toFloat()) }
        else if (same) along.to(d.at.toFloat(), ease = MOVE)
        else {
            old = was; oldAlong = along.value
            up = if (was.tab == d.tab) (d.shelf - was.shelf).sign.let { if (it == 0) 1 else it } else 0
            aside = if (was.tab == d.tab) 0 else (d.tab - was.tab).sign
            along.snap(d.at.toFloat())
            change.snap(0f); change.to(1f, if (up != 0) MOVES else 420, ease = MOVE)
        }
        tabAt.to(d.tab.toFloat(), ease = MOVE)
        heat.to(if (d.focus.zone == Zone.TABS) 1f else 0f)
        sheen.to(if (d.focus.zone == Zone.RAIL) 1f else 0f)
    }

    override fun ahead(d: Desk) {
        if (grid(d)) return d.rows.forEach { r -> r.cards.take(MOST).forEach { pictures.shot(it, Cut.SMALL) } }
        // If nothing else is being fetched, whatever is asked for first has somebody on it at once.
        d.cards.getOrNull(d.at)?.let { pictures.soon(it, Cut.WIDE) }
        for (by in intArrayOf(-1, 1)) d.beyond(by)?.let { pictures.soon(it, Cut.WIDE) }
        for (i in intArrayOf(-2, 2, -1, 1, 0)) d.cards.getOrNull(d.at + i)?.let { pictures.soon(it, Cut.WIDE) }
    }

    override fun dress() { super.dress(); shining = null; shone = null; old = null }

    override fun board(c: Canvas, d: Desk) {
        val gap = air.step()
        if (gap > 0f) c.save().also { c.clipOutPath(shape(X, Y, X + W, Y + H, ROUND)) }
        c.drawColor(Kit.skin.page)
        glow(c, d)
        if (gap > 0f) c.restore()

        val gone = bare.step()
        if (gone >= 1f) return write(c, time, 1856f, MID + 13f, clock, WHITE)
        val all = if (gone > 0f) c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * (1f - gone)).toInt()) else c.save()
        val t = change.step()
        if (t >= 1f) old = null
        old?.let { page(c, it, oldAlong, if (up != 0) 0f else -aside * 220f * t, -up * 940f * t, if (up != 0) (1f - t * 1.3f).coerceAtLeast(0f) else (1f - t * 2f).coerceAtLeast(0f), 0f) }
        page(c, d, along.step(), if (up != 0) 0f else aside * 220f * (1f - t), up * 940f * (1f - t), if (old == null) 1f else (t * 1.3f).coerceAtMost(1f), gap)
        top(c, d)
        foot(c, d)
        c.restoreToCount(all)
        if (gone > 0f) write(c, time, 1856f, MID + 13f, clock, WHITE)
    }

    /** The colours of the picture, on the wall behind it. They're a moment behind it too. */
    private fun glow(c: Canvas, d: Desk) {
        val next = pictures.shot(d.card, if (grid(d)) Cut.SMALL else Cut.WIDE)
        if (next !== shining) { if (shining == null) light.snap(0f) else { shone = shining; light.snap(0f) }; shining = next; light.to(1f) }
        val t = light.step()
        if (t >= 1f) shone = null
        box.set(-70f, -90f, 1990f, 1150f)
        shone?.shine(c, box, .62f * (1f - t))
        shining?.shine(c, box, .62f * t)
    }

    private fun page(c: Canvas, d: Desk, at: Float, dx: Float, dy: Float, seen: Float, gap: Float) { if (grid(d)) apps(c, d, dx, dy, seen) else cards(c, d, at, dx, dy, seen, gap) }

    private fun grid(d: Desk) = d.tab == Hub.APPS && d.rows.isNotEmpty()
    private fun apps(c: Canvas, d: Desk, dx: Float, dy: Float, seen: Float) {
        if (seen <= 0f) return
        val across = (1920f - APPS * WIDE - (APPS - 1) * GAP) / 2f
        val high = WIDE * 9f / 16f
        val all = Lines(d.rows, APPS, high, UNDER, NAMED)
        // A channel in the corner has the end of the first line.
        val from = if (d.corner) Nook.HOME.at.bottom + 40f else LINES
        if (d === desk) { gone = all.down(gone, d.shelf, d.at, FOOT - from); lines.to(gone, ease = MOVE) }
        val down = lines.step()
        val lit = sheen.step()
        // The one that's forward is over its neighbours.
        for (main in listOf(false, true)) for ((r, row) in d.rows.withIndex()) {
            val name = from + all.y(r, 0) - down - 28f
            if (!main && r > 0 && name > from) write(c, row.title, across + dx, name + dy, bold, part(0xBDFFFFFF.toInt(), seen * ((FOOT - name) / 60f).coerceIn(0f, 1f)))
            for ((i, card) in row.cards.withIndex()) {
                if ((r == d.shelf && i == d.at) != main) continue
                val y = all.y(r, i) - down
                // Those there's no room for are only just to be seen, so that it's plain there are more.
                val there = seen * if (y < 0f) 1f + y / 90f else 1f - (from + y + high - FOOT) / 150f
                if (there <= 0f) continue
                val up = if (main) lift.step() * lit else if (card.id == behind) (1f - lift.step()) * lit else 0f
                c.save()
                c.translate(across + dx + i % APPS * (WIDE + GAP) + WIDE / 2f, from + y + dy + high / 2f)
                c.scale(1f + .1f * up, 1f + .1f * up)
                c.translate(-WIDE / 2f, -high / 2f)
                app(c, card, high, there.coerceAtMost(1f), up)
                c.restore()
            }
        }
    }

    /** One of them, from its corner, and [up] is how far it has come forward. What it's called is only said then, as nearly all of them say so themselves. */
    private fun app(c: Canvas, card: Card, high: Float, seen: Float, up: Float) {
        val shot = pictures.shot(card, Cut.SMALL)
        val here = landed(card.id + card.scene, shot != null)
        box.set(0f, 0f, WIDE, high)
        if (here < 1f) {
            fill(c, 0f, 0f, WIDE, high, SMALL, part(if (card.kind == CardKind.APP) card.colour else Kit.skin.tile, seen))
            if (card.kind == CardKind.APP) wrap(card.big.ifEmpty { card.title }, bold, WIDE - 48f, 2).let { l -> l.forEachIndexed { i, s -> write(c, s, 24f, high - 26f - (l.lastIndex - i) * 34f, bold, part(WHITE, seen)) } }
            else icon(c, picture(card), WIDE / 2f - 32f, high / 2f - 32f, 64f, part(0xBDFFFFFF.toInt(), seen), 1.6f)
        }
        shot?.draw(c, box, SMALL, seen * here)
        if (up <= 0f) return
        edge(c, -7f, -7f, WIDE + 7f, high + 7f, SMALL + 7f, part(WHITE, seen * up), 4.5f)
        // One with no picture has it written on already.
        if (here < 1f && card.kind == CardKind.APP) return
        val s = Kit.cut(card.title, small, WIDE + GAP)
        write(c, s, (WIDE - small.measureText(s)) / 2f, high + 38f, small, part(WHITE, seen * up))
    }

    private fun cards(c: Canvas, d: Desk, at: Float, dx: Float, dy: Float, seen: Float, gap: Float) {
        if (seen <= 0f) return
        val all = d.cards.ifEmpty { listOf(d.card) }
        val near = (floor(at).toInt() - 2..ceil(at).toInt() + 2).filter { it in all.indices }.sortedByDescending { abs(it - at) }
        for (i in near) {
            val off = i - at
            val far = abs(off)
            val x = 960f + dx + off.sign * (if (far <= 1f) 1213f * far else 1213f + 1085f * (far - 1f))
            val s = 1f - .2f * far.coerceAtMost(1f)
            if (x - W * s / 2f > 1920f || x + W * s / 2f < 0f) continue
            c.save()
            c.translate(x, Y + H / 2f + dy)
            c.scale(s, s)
            c.translate(-W / 2f, -H / 2f)
            card(c, d, all[i], (1f - far).coerceAtLeast(0f), -off * 38f, seen * (1f - .38f * far.coerceAtMost(1f)), if (i == d.at) gap else 0f)
            c.restore()
        }
    }

    /** One of them, from its corner. [main] is how much of the middle of the screen it has, and [gap] how far its picture has given way to the channel itself. */
    private fun card(c: Canvas, d: Desk, card: Card, main: Float, slip: Float, seen: Float, gap: Float) {
        val shot = pictures.shot(card, Cut.WIDE)
        val here = landed(card.id + card.scene, shot != null)
        box.set(0f, 0f, W, H)
        if (here < 1f && gap < 1f) plain(c, card, seen * (1f - gap), named = main <= 0f)
        shot?.draw(c, box, ROUND, seen * here * (1f - gap), slip, near = 1.06f)
        sign(card)?.let { mark(c, it, seen) } ?: card.leaves?.let { badge(c, it.pill, seen) }
        val words = ((main - .45f) / .55f).coerceIn(0f, 1f) * seen
        if (words <= 0f) return
        within(c, 0f, 0f, W, H, ROUND) {
            shade.alpha = (255 * words).toInt(); c.drawRect(0f, 0f, W, H, shade)
            if (gap > 0f) { roof.alpha = (255 * words * gap).toInt(); c.drawRect(0f, 0f, W, 170f, roof) }
        }
        if (gap > 0f) {
            val white = part(0xDEFFFFFF.toInt(), words * gap)
            icon(c, "mute", 60f, 46f, 34f, white, 2f)
            write(c, "Muted preview", 106f, 72f, small, white)
        }
        words(c, d, card, words, shot?.named == true && here > 0f && gap < 1f)
        // Everything's in the middle, so what has the highlight only needs a little light round it.
        val lit = sheen.step() * main * seen
        if (lit > 0f) edge(c, -1.5f, -1.5f, W + 1.5f, H + 1.5f, ROUND + 1.5f, part(0x52FFFFFF, lit), 3f)
    }

    private fun plain(c: Canvas, card: Card, seen: Float, named: Boolean) {
        fill(c, 0f, 0f, W, H, ROUND, part(Kit.skin.tile, seen))
        val soft = part(0x66FFFFFF, seen)
        icon(c, picture(card), W / 2f - 75f, H / 2f - 110f, 150f, soft, 1.1f)
        if (named) wrap(card.title, title, W - 120f, 2).let { l -> l.forEachIndexed { i, s -> write(c, s, 60f, H - 70f - (l.lastIndex - i) * 72f, title, part(0xFFFFFFFF.toInt(), seen)) } }
    }

    private fun mark(c: Canvas, name: String, seen: Float) {
        disc(c, W - 82f, 82f, 32f, part(0x99000000.toInt(), seen))
        icon(c, name, W - 100f, 64f, 36f, part(0xFFFFFFFF.toInt(), seen), 2.4f)
    }
    private fun badge(c: Canvas, words: String, seen: Float) {
        val w = small.measureText(words) + 44f
        fill(c, W - 50f - w, 50f, W - 50f, 106f, 28f, part(0x99000000.toInt(), seen))
        write(c, words, W - 28f - w, 87f, small, part(0xFFFFFFFF.toInt(), seen))
    }

    private fun words(c: Canvas, d: Desk, from: Card, seen: Float, named: Boolean) {
        val card = aired(from)
        val white = part(0xFFFFFFFF.toInt(), seen)
        val soft = part(0xCCFFFFFF.toInt(), seen)
        var y = H - 54f
        if (card.progress >= 0f) {
            bar(c, 60f, y - 6f, W - 60f, 6f, card.progress, part(0x4DFFFFFF, seen), white)
            y -= 40f
        } else y -= 4f
        val (about, remains) = said(card)
        val end = if (remains.isEmpty()) W - 60f else W - 90f - left.measureText(remains)
        if (remains.isNotEmpty()) write(c, remains, W - 60f - left.measureText(remains), y, left, white)
        val good = card.quality
        // A sign says what it is by itself, and an app is nothing more than that.
        if (named && card.kind == CardKind.APP && !d.moving) return
        if (about.isNotEmpty() || good.isNotEmpty()) {
            val s = Kit.cut(about, small, end - 80f - badges(good))
            write(c, s, 60f, y, small, soft)
            badges(c, good, if (s.isEmpty()) 60f else 80f + small.measureText(s), y, white)
            y -= 50f
        }
        when (val logo = lettering(card)) {
            HOLD -> return
            is Bitmap -> {
                val s = minOf(560f / logo.width, 158f / logo.height, 1f)
                y -= 8f
                box.set(60f, y - logo.height * s, 60f + logo.width * s, y)
                art.alpha = (255 * seen).toInt()
                c.drawBitmap(logo, null, box, art)
                y = box.top - 26f
            }
            else -> {
                val l = wrap(card.title, title, if (y > H - 100f) end - 60f else if (card.kind == CardKind.MUSIC) COVER else W - 240f, 2)
                l.forEachIndexed { i, s -> write(c, s, 58f, y - (l.lastIndex - i) * 70f, title, white) }
                y -= l.size * 70f - 4f
            }
        }
        val tag = if (from.kind == CardKind.CHANNEL && card.title != from.title) card.source else card.tag
        if (tag.isEmpty()) return
        disc(c, 68f, y - 10f, 8f, part(if (from.kind == CardKind.CHANNEL) RED else WHITE, seen))
        write(c, tag, 90f, y, bold, white)
    }

    private fun top(c: Canvas, d: Desk) {
        val on = if (d.focus.zone == Zone.TOP) d.focus.index else -1
        var x = 64f
        round(c, x, on == TopBar.WHO)
        face(c, d, x + 32f, MID, if (d.who == null) 30f else 28f, if (on == TopBar.WHO) BLACK else WHITE)
        val named = arrayListOf(if (on == TopBar.WHO) (d.who?.name ?: "Set up") to x else null)
        for ((i, sign) in listOf(TopBar.FIND to "find", TopBar.SETTINGS to "gear", TopBar.REST to "moon", TopBar.ROOM to "lamp")) {
            if (i == TopBar.SETTINGS && d.kept || i == TopBar.ROOM && d.room == null) continue
            x += 76f
            round(c, x, on == i)
            icon(c, sign, x + 17f, MID - 15f, 30f, if (on == i) BLACK else WHITE)
            if (i == TopBar.SETTINGS && d.news) disc(c, x + 52f, MID - 22f, 7f, RED)
            if (on == i) named += when (i) { TopBar.FIND -> "Search"; TopBar.SETTINGS -> "Settings"; TopBar.REST -> "Screensaver"; else -> d.room.orEmpty().ifEmpty { "Home" } } to x
        }
        // What an icon is for, as it's stopped on.
        named.filterNotNull().firstOrNull()?.let { (s, l) -> tab.textSize = 24f; val half = tab.measureText(s) / 2f; write(c, s, maxOf(l + 32f, 64f + half), MID + 62f, tab, WHITE); tab.textSize = 28f }
        val end = tabs(c, d)
        write(c, time, 1856f, MID + 13f, clock, WHITE)
        var r = 1856f - clock.measureText(time) - 34f
        val music = tune(d)
        if (music != null && !d.corner) song(c, d, music, maxOf(r - 300f, end + 20f), r, MID, 32f, PLATE, WHITE, WHITE, BLACK)
        else d.weather?.let {
            small.textSize = 28f
            r -= small.measureText(it.words)
            write(c, it.words, r, MID + 10f, small, 0xBDFFFFFF.toInt())
            icon(c, it.icon, r - 42f, MID - 16f, 32f, 0xBDFFFFFF.toInt())
            small.textSize = 26f
        }
    }

    private fun round(c: Canvas, x: Float, on: Boolean) = disc(c, x + 32f, MID, 32f, if (on) WHITE else PLATE)

    private var widths = FloatArray(0)
    /** Where they end. */
    private fun tabs(c: Canvas, d: Desk): Float {
        val there = d.tabs.indices.filter { it !in d.gone }
        if (widths.size != d.tabs.size) widths = FloatArray(d.tabs.size) { chosen.measureText(d.tabs[it]) + 58f }
        val wide = there.fold(0f) { w, i -> w + widths[i] } + 16f
        // In the middle, unless the buttons are in the way.
        val l0 = maxOf(960f - wide / 2f, 64f + (if (d.room == null) 4 else 5) * 76f + 24f)
        fill(c, l0, MID - 36f, l0 + wide, MID + 36f, 36f, PLATE)
        // Where each starts, to slide between.
        val from = FloatArray(d.tabs.size)
        var x = l0 + 8f
        for (i in d.tabs.indices) { from[i] = x; if (i in there) x += widths[i] }
        val at = tabAt.step()
        val a = floor(at).toInt().coerceIn(d.tabs.indices)
        val b = ceil(at).toInt().coerceIn(d.tabs.indices)
        val f = at - a
        val l = from[a] + (from[b] - from[a]) * f
        val w = widths[a] + (widths[b] - widths[a]) * f
        val h = heat.step()
        val spot = blend(0x3DFFFFFF, WHITE, h)
        fill(c, l, MID - 28f, l + w, MID + 28f, 28f, spot)
        for (i in there) {
            val on = i == d.tab
            write(c, d.tabs[i], from[i] + widths[i] / 2f, MID + 10f, if (on) chosen else tab, if (on) blend(WHITE, BLACK, h) else 0xBDFFFFFF.toInt())
        }
        return l0 + wide
    }

    /** Which row this is and what's under it, and then the room, which is under everything. */
    private fun foot(c: Canvas, d: Desk) {
        val next = d.rows.getOrNull(d.shelf + 1)
        val note = note(d)
        var y = 936f
        // The apps say which row is which themselves.
        val apart = !grid(d)
        val here = if (!apart) "" else d.row?.title.orEmpty().ifEmpty { if (next != null) d.tabs[d.tab] else "" }
        if (apart && d.rows.size > 1) {
            val below = next?.title.orEmpty()
            val w = bold.measureText(here) + if (below.isEmpty()) 0f else 76f + small.measureText(below)
            var x = 960f - w / 2f
            write(c, here, x, y, bold, WHITE)
            x += bold.measureText(here) + 34f
            if (below.isNotEmpty()) {
                icon(c, "down", x, y - 21f, 24f, 0x99FFFFFF.toInt(), 2.4f)
                write(c, below, x + 34f, y, small, 0x99FFFFFF.toInt())
            }
            if (note.isNotEmpty()) { small.color = 0xBDFFFFFF.toInt(); Prompts.draw(c, Prompts.cut(note, small, 1560f - (960f + w / 2f)), 1608f - Prompts.width(Prompts.cut(note, small, 1560f - (960f + w / 2f)), small), y, small) }
        } else if (note.isNotEmpty() || here.isNotEmpty()) {
            tab.textSize = 26f; tab.color = 0xBDFFFFFF.toInt()
            Prompts.draw(c, Prompts.cut(listOf(here, note).filter { it.isNotEmpty() }.joinToString("   "), tab, 1200f), 960f, y, tab)
            tab.textSize = 28f
        }
        val room = d.room ?: return
        val name = room.ifEmpty { "Home" }
        val some = House.telling(d.chips).take(4)
        var w = 36f + bold.measureText(name) + 36f
        for (it in some) w += 44f + small.measureText(it.second) + 34f
        var x = 960f - w / 2f
        y = 990f
        fill(c, x, y - 34f, x + w, y + 34f, 34f, PLATE)
        x += 36f
        write(c, name, x, y + 10f, bold, WHITE)
        x += bold.measureText(name) + 36f
        for ((sign, words) in some) {
            icon(c, sign, x - 2f, y - 15f, 30f, 0xBDFFFFFF.toInt())
            write(c, words, x + 38f, y + 9f, small, 0xDEFFFFFF.toInt())
            x += 44f + small.measureText(words) + 34f
        }
    }

    companion object {
        const val W = 1296f
        const val H = 729f
        const val X = 312f
        const val Y = 152f
        const val ROUND = 48f
        private const val MID = 76f
        /** The apps: how many there are side by side and how many of a row's have their pictures ready, and how large they are. */
        const val APPS = 5
        private const val MOST = 32
        private const val WIDE = 312f
        private const val GAP = 36f
        /** Under each line there's room for what the app is called, and over another row for its own name. */
        private const val UNDER = 66f
        private const val NAMED = 40f
        private const val SMALL = 26f
        /** Where they start, and where they have to stop for what's at the foot of the screen. */
        private const val LINES = 172f
        private const val FOOT = 866f
        /** How far a name can go before it's over a record's cover. */
        private const val COVER = 610f
        private const val MOVES = 550
        private const val RED = 0xFFFF5A52.toInt()
        private const val PLATE = 0x24FFFFFF
    }
}
