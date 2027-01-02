package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Tune
import dev.sysmoon.harbour.link.MusicLink
import kotlin.math.abs

/**
 * An album, a playlist or an artist: what it is and what can be done with it on the left, and down the right what's in it. It's up at
 * once with what its card said, and the rest arrives in place. Going from one to another leaves the first behind it, to come back to.
 *
 * What's on the left and each of the rows are kept as they were drawn, so going down a list only moves them: see [Kept].
 */
class RecordPage(context: Context, private val on: Home) : Layer(context) {
    /** What only the home screen can do. */
    interface Home {
        fun play(w: MusicLink.Wish)
        /** Whose account it's to be from. */
        fun choose(t: Tune)
        /** Everything else that can be done with a song or a record. */
        fun more(t: Tune)
        /** It's playing already. */
        fun sing()
        /** It's about something else now, or more is known of it. */
        fun turned()
    }

    private class Leaf(var tune: Tune) {
        var songs = emptyList<Tune>()
            private set
        var albums = emptyList<Tune>()
            private set
        /** The songs and then the albums, and how far down the list each of those begins. */
        var rows = emptyList<Tune>()
            private set
        var tops = FloatArray(0)
            private set
        /** How many seconds of songs there are. */
        var long = 0
            private set
        /** When what's in it was asked for. */
        var since = 0L
        /** What more there was to say of it than its card did. */
        var more: Tune? = null
        /** Still to be answered. */
        var asking = 0
        /** Something wasn't answered, and why if it was the songs. */
        var missed = false
        var wrong = ""
        /** There are no more songs to ask for, or if there are they're from this far along. */
        var whole = false
        var far = 0
        /** Which button the highlight is on, and which row, or -1 while it's on the buttons. */
        var button = 0
        var at = -1

        fun fill(songs: List<Tune> = this.songs, albums: List<Tune> = this.albums) {
            this.songs = songs
            this.albums = albums
            rows = songs + albums
            long = songs.sumOf { it.seconds }
            var y = 0f
            tops = FloatArray(rows.size) { i -> if (headed(i)) y += if (i == 0) 44f else 74f; y.also { y += tall(i) + 6f } }
        }

        /** A song on an album needs no more than its name and its place. */
        fun tall(i: Int) = if (tune.kind == "album" || tune.kind == "artist" && i < songs.size) 76f else 98f
        fun headed(i: Int) = tune.kind == "artist" && (i == 0 || i == songs.size)
        /** The first row with any of it below [y]. */
        fun first(y: Float): Int { var a = 0; var b = tops.size; while (a < b) { val m = (a + b) / 2; if (tops[m] + tall(m) <= y) a = m + 1 else b = m }; return a }

        fun inside() = MusicLink.Inside(songs, far, whole, albums, more)
    }
    private data class Button(val does: String, val label: String, val icon: String)

    var open = false
        private set
    private val pile = ArrayList<Leaf>()
    val tune: Tune? get() = pile.lastOrNull()?.tune
    /** What the highlight is on, if it's something in the list. */
    override val spoken get() = picked?.let { aloud(it.title, it.by) }.orEmpty()
    val picked: Tune? get() = pile.lastOrNull()?.let { it.rows.getOrNull(it.at) }
    val listing get() = (pile.lastOrNull()?.at ?: -1) >= 0

    private val shade = Glide(this, 0f, 150)
    private val scroll = Glide(this, 0f, 150)
    private val cover = Cover(this)
    /** The rows that are on the screen, or nearly, by how far down they are. */
    private val strips = HashMap<Int, Strip>()
    private inner class Strip(val uri: String) {
        private val cover = Cover(this@RecordPage, small = true)
        private var art = ""
        private var address = ""
        val kept = if (Build.VERSION.SDK_INT >= 29) Kept("row") else null
        /** Its cover, asked for if it isn't here. */
        fun look(art: String): Bitmap? { if (art != this.art) { this.art = art; address = Hub.music.picture(art, small = true) }; return cover.look(address) }
        fun cover(c: Canvas, x: Float, y: Float) = cover.draw(c, address, x, y, 76f, 10f)
    }
    private val side = if (Build.VERSION.SDK_INT >= 29) Kept("side", picture = true) else null
    /** How many times the lettering and the colours have changed. */
    private var worn = 0

    private val kicker = Kit.text(Kit.strong, 26f, Kit.GOLD)
    private val title = Kit.text(Kit.display, 64f, Kit.TEXT, -1f)
    private val by = Kit.text(Kit.body, 29f, MusicCard.SOFT)
    private val word = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val warn = Kit.text(Kit.strong, 25f, Kit.GOLD)
    private val part = Kit.text(Kit.strong, 25f, Kit.GOLD)
    private val name = Kit.text(Kit.strong, 29f, Kit.TEXT)
    private val sub = Kit.text(Kit.body, 24f, SUB)
    private val number = Kit.text(Kit.body, 26f, SUB).apply { textAlign = Paint.Align.CENTER; fontFeatureSettings = "tnum" }
    private val end = Kit.text(Kit.strong, 25f, Kit.TEXT).apply { textAlign = Paint.Align.RIGHT; fontFeatureSettings = "tnum" }
    private val hint = Kit.text(Kit.body, 26f, MusicCard.SOFT)
    private val plate = Kit.fill(0x24FFFFFF)
    private val brim = Kit.stroke(0x24FFFFFF, 1.5f)
    private val lit = Kit.fill(Kit.LIT)
    private val icon = Kit.stroke(Kit.TEXT, 2.4f)
    private val whole = RectF(0f, 0f, 1920f, 1080f)

    /** Runs when it has covered the screen, and again as it starts to clear. */
    var covering: (Boolean) -> Unit = {}
    private var covered = false

    init { visibility = INVISIBLE; Glass.watch(this) }

    override fun dress() { kicker.tone = Kit.gold; part.tone = Kit.gold; warn.tone = Kit.gold; worn++; invalidate() }

    fun show(t: Tune) {
        // Round in a circle, from a record to who made it and back, needn't pile up for ever.
        val same = pile.indexOfFirst { it.tune.uri == t.uri }.takeIf { open && it >= 0 }
        if (same != null) while (pile.size > same + 1) pile.removeAt(pile.lastIndex)
        else { if (!open) pile.clear(); pile += Leaf(t).also(::ask) }
        open = true
        turned()
        visibility = VISIBLE
        shade.to(1f)
    }

    fun close() {
        if (!open) return
        open = false
        if (covered) { covered = false; covering(false) }
        shade.to(0f)
        invalidate()
    }

    /** False when there's nothing under it, and it should close. */
    fun back(): Boolean {
        if (pile.size < 2) return false
        pile.removeAt(pile.lastIndex)
        turned()
        return true
    }

    /** It's another one now, and everything is where it was left. */
    private fun turned() {
        strips.clear()
        scroll.snap(aim(pile.last(), 0f))
        invalidate()
        on.turned()
    }

    /** It's to be played from [user]'s account from now on. */
    fun from(user: String) { pile.lastOrNull()?.let { it.tune = it.tune.by(user) }; invalidate() }

    /** Something is playing, or isn't any more. */
    fun again() { if (open) invalidate() }

    /** What was in it the last time is there at once. If that was a while ago it's asked for again all the same, and whatever has changed since does so in place. */
    private fun ask(l: Leaf) {
        val t = l.tune
        val (had, old) = Hub.music.known(t) ?: (null to true)
        if (had != null) { l.far = had.far; l.whole = had.whole; l.fill(had.songs, had.albums); had.more?.let { said(l, t, it) } }
        if (!old) return
        l.asking = if (t.kind == "artist") 2 else 1
        l.since = SystemClock.uptimeMillis()
        Hub.main.postDelayed({ if (open && l === pile.lastOrNull()) invalidate() }, MOMENT_MS)
        Hub.music.inside(t, many = maxOf(MusicLink.LOT, l.far)) { got, wrong ->
            l.asking--
            if (got != null) { l.far = got.far; l.whole = got.whole; changed(l, songs = got.songs) } else { l.missed = true; l.wrong = wrong.orEmpty() }
            landed(l)
        }
        if (t.kind == "artist") Hub.music.albums(t) { got -> l.asking--; if (got != null) changed(l, albums = got) else l.missed = true; landed(l) }
        // What was played lately comes with only a name.
        if (l.more == null && (t.kind == "album" && (t.by.isEmpty() || t.year == 0) || t.art.isEmpty())) Hub.music.about(t) { more -> said(l, t, more); landed(l); if (open && l === pile.lastOrNull()) on.turned() }
    }

    /** [t] is what its card said of it, which goes before anything there is [more]. */
    private fun said(l: Leaf, t: Tune, more: Tune) {
        l.more = more
        l.tune = l.tune.copy(by = t.by.ifEmpty { more.by }, art = t.art.ifEmpty { more.art }, year = more.year, artist = t.artist ?: more.artist, from = if (t.from in Tune.UNSAID) more.from else t.from)
    }

    /** There's something else in it. The highlight stays on what it was on, and that stays where it was on the screen. */
    private fun changed(l: Leaf, songs: List<Tune> = l.songs, albums: List<Tune> = l.albums) {
        val on = l.rows.getOrNull(l.at)
        val was = l.tops.getOrElse(l.at) { 0f }
        l.fill(songs, albums)
        if (on == null || l.rows.getOrNull(l.at)?.uri == on.uri) return
        l.at = l.rows.indices.filter { l.rows[it].uri == on.uri }.minByOrNull { abs(it - l.at) } ?: l.at.coerceAtMost(l.rows.lastIndex)
        if (l === pile.lastOrNull()) scroll.snap(aim(l, (scroll.target + l.tops.getOrElse(l.at) { 0f } - was).coerceAtLeast(0f)))
    }

    private fun landed(l: Leaf) {
        if (l.asking == 0 && !l.missed && l.rows.isNotEmpty()) Hub.music.keep(l.tune, l.inside())
        if (open && l === pile.lastOrNull()) { further(l); invalidate() }
    }

    /** A long playlist comes a piece at a time, well before they get to the end of what there is. */
    private fun further(l: Leaf) {
        if (l.whole || l.asking > 0 || l.far == 0 || l.at < l.songs.size - 30) return
        l.asking++
        Hub.music.inside(l.tune, l.far) { got, _ ->
            l.asking--
            // Not asked for again until they move, or it would be asked for and asked for while nobody answers.
            if (got != null) { l.far = got.far; l.whole = got.whole; l.fill(songs = l.songs + got.songs); landed(l) }
        }
    }

    // Moving about.

    private fun buttons(l: Leaf): List<List<Button>> {
        val pick = Hub.music.pick(l.tune)
        val who = l.tune.artist?.takeIf { l.tune.kind == "album" }
        return listOf(listOf(Button("play", "Play", "play"), if (l.tune.endless) Button("endless", "Endless", "repeat") else Button("mix", "Shuffle", "shuffle")),
            listOfNotNull(pick?.let { Button("whose", it.name, "down") }, who?.let { Button("who", it.title, "right") })).filter { it.isNotEmpty() }
    }

    fun move(dir: Dir): Boolean {
        val l = pile.lastOrNull() ?: return false
        val was = l.button to l.at
        if (l.at < 0) {
            val all = buttons(l)
            val flat = all.flatten()
            val i = l.button.coerceIn(0, flat.lastIndex)
            val row = if (i < all[0].size) 0 else 1
            val along = i - if (row == 0) 0 else all[0].size
            when (dir) {
                Dir.LEFT -> if (along > 0) l.button = i - 1
                Dir.RIGHT -> if (along < all[row].lastIndex) l.button = i + 1 else if (l.rows.isNotEmpty()) l.at = seen(l)
                Dir.UP -> if (row == 1) l.button = along.coerceAtMost(all[0].lastIndex)
                Dir.DOWN -> if (row == 0 && all.size > 1) l.button = all[0].size + along.coerceAtMost(all[1].lastIndex)
            }
        } else when (dir) {
            Dir.LEFT -> l.at = -1
            Dir.UP -> if (l.at > 0) l.at--
            Dir.DOWN -> if (l.at < l.rows.lastIndex) l.at++
            Dir.RIGHT -> Unit
        }
        if (was == l.button to l.at) return false
        if (l.at >= 0) { scroll.to(aim(l, scroll.target)); further(l) }
        invalidate()
        return true
    }

    /** The first row that's all on the screen: going across lands beside where they're looking. */
    private fun seen(l: Leaf): Int = l.tops.indexOfFirst { it >= scroll.target - 1f }.coerceAtLeast(0)

    fun press() {
        val l = pile.lastOrNull() ?: return
        val t = picked
        if (t == null) {
            val b = buttons(l).flatten().let { it.getOrNull(l.button) ?: it[0] }
            when (b.does) {
                "play" -> play()
                "mix" -> on.play(MusicLink.Wish(l.tune, shuffle = true))
                "endless" -> on.play(MusicLink.Wish(l.tune))
                "whose" -> on.choose(l.tune)
                "who" -> l.tune.artist?.let { show(it.copy(whose = l.tune.whose, from = it.from.ifEmpty { l.tune.from })) }
            }
            return
        }
        if (t.opens) return show(t.copy(whose = l.tune.whose))
        if (playing(l, t)) return on.sing()
        // An artist's best aren't a list of anybody's, so they're sent as they are.
        if (l.tune.kind == "artist") on.play(MusicLink.Wish(t.copy(whose = l.tune.whose), songs = l.songs.drop(l.at)))
        else on.play(MusicLink.Wish(l.tune, from = t, songs = if (l.tune.endless) l.songs.drop(l.at) else emptyList()))
    }

    /** All of it, from the top. Of a radio, that's the songs that are there to be seen. */
    fun play() { pile.lastOrNull()?.let { on.play(MusicLink.Wish(it.tune, songs = if (it.tune.endless) it.songs else emptyList())) } }

    fun hold() { val l = pile.lastOrNull() ?: return; on.more((picked ?: l.tune).copy(whose = l.tune.whose)) }

    /** [t] is the song that's on, and it's on from here. */
    private fun playing(l: Leaf, t: Tune): Boolean = playing(l)?.let { playing(l, t, it) } == true
    /** What's on, if that's from here. */
    private fun playing(l: Leaf) = Hub.music.here()?.takeIf { l.tune.kind == "artist" || Hub.music.isOn(l.tune) != null }
    // The same song has another address from somebody else's account.
    private fun playing(l: Leaf, t: Tune, s: MusicLink.Showing) = !t.opens && (s.song.uri == t.uri || l.tune.seer.isNotEmpty() && s.song.title == t.title && s.song.by == t.by)

    // Drawing.

    /** Where the list has to be for the highlight to be in sight, moving no further than it must. */
    private fun aim(l: Leaf, now: Float): Float {
        val y = l.tops.getOrNull(l.at) ?: return if (l.at < 0) now else 0f
        val room = FOOT - FROM
        val head = if (l.headed(l.at)) 74f else 0f
        // One more can be seen past it, whichever way they're going.
        val past = y + l.tall(l.at) + if (l.at < l.rows.lastIndex) 104f else 0f
        return if (l.at == 0) 0f else if (y - head - 104f < now) maxOf(0f, y - head - 104f) else if (past > now + room) past - room else now
    }

    override fun paint(c: Canvas) {
        val a = shade.step()
        if (a <= 0f) { if (!open) { visibility = INVISIBLE; pile.clear(); strips.clear(); if (Build.VERSION.SDK_INT >= 29) side?.drop() }; return }
        if (a >= 1f && open && !covered) { covered = true; post { if (covered) covering(true) } }
        val l = pile.lastOrNull() ?: return
        val on = playing(l)
        // Without a graphics chip to keep anything it's all drawn as it comes, and to fade it it has to be a picture first.
        val keeps = Build.VERSION.SDK_INT >= 29 && side != null && c.isHardwareAccelerated
        val all = if (a < 1f && !keeps) c.saveLayerAlpha(whole, (255 * a).toInt()) else c.save()
        val s = left(l, on)
        if (Build.VERSION.SDK_INT >= 29 && side != null && keeps) Kept.over(c, k) { side.draw(c, k, 0f, 0f, 1920f, 1080f, a, s) { about(it, s) }; list(c, l, on, a, true) }
        else { about(c, s); list(c, l, on, a, false) }
        c.restoreToCount(all)
    }

    /** Everything there is to see but for the list, as [Kept] has to be told. */
    private data class Side(val t: Tune, val much: String, val rows: List<List<Button>>, val on: Int, val busy: String, val what: String, val none: String, val art: String, val cover: Bitmap?, val worn: Int, val glass: Int)
    private fun left(l: Leaf, on: MusicLink.Showing?): Side {
        val t = l.tune
        val all = buttons(l)
        val songs = if (t.kind == "artist" || l.songs.isEmpty() || !l.whole) "" else listOf(if (l.songs.size == 1) "1 song" else "${l.songs.size} songs", length(l.long)).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
        val at = l.rows.getOrNull(l.at)
        val what = when {
            at == null -> if (l.rows.isEmpty()) "[Back] Close" else "[Right] ${if (t.kind == "artist") "Songs and albums" else "Songs"}"
            at.opens -> Prompt.line("[OK] Open", "Hold [OK] More")
            else -> Prompt.line(if (on != null && playing(l, at, on)) "[OK] Now playing" else "[OK] Play from here", "Hold [OK] More")
        }
        val art = Hub.music.picture(t.art)
        return Side(t, songs, all, if (l.at >= 0) -1 else l.button.coerceIn(0, all.sumOf { it.size } - 1),
            // Said before anything is pressed, as it may be somebody's phone.
            Hub.music.pick(t)?.let { p -> p.busy?.let { "${p.name} is playing ${it.where}" } }.orEmpty(), what,
            if (l.rows.isNotEmpty()) "" else if (l.asking > 0) waiting(l) else l.wrong.ifEmpty { if (t.endless) "No similar songs were found" else "Nothing in it" }, art, cover.look(art), worn, Glass.turn)
    }

    /** Most are here in a moment. For one that isn't, it's said that it's still on its way. */
    private fun waiting(l: Leaf) = if (SystemClock.uptimeMillis() - l.since < MOMENT_MS) "One moment" else if (l.tune.endless) "Still loading. Finding similar songs can take a while" else if (l.tune.kind == "playlist") "Still loading. A long playlist can take a minute the first time" else "Still loading"

    private fun about(c: Canvas, s: Side) {
        Glass.screen(c)
        val t = s.t
        cover.draw(c, s.art, 96f, 96f, SIZE, if (t.kind == "artist") SIZE / 2f else 24f)
        c.drawText(listOf(t.what, if (t.kind == "album" && t.year > 0) "${t.year}" else "").filter { it.isNotEmpty() }.joinToString(" \u00b7 "), 96f, 572f, kicker)
        title.textSize = 64f
        if (title.measureText(t.title) > WIDE) title.textSize = 52f
        val lines = Kit.wrap(t.title, title, WIDE, 2)
        lines.forEachIndexed { i, line -> c.drawText(line, 94f, 638f + i * 58f, title) }
        c.drawText(Kit.cut(listOf(t.by, s.much).filter { it.isNotEmpty() }.joinToString(" \u00b7 "), by, WIDE), 96f, 638f + (lines.size - 1) * 58f + 52f, by)

        var i = 0
        for ((r, row) in s.rows.withIndex()) {
            var x = 96f
            for (b in row) {
                val y = BUTTONS + r * 84f
                val label = Kit.cut(b.label, word, if (row.size > 1 && r > 0) 262f else 560f)
                val w = 104f + word.measureText(label)
                // What leads somewhere has its arrow after it.
                val after = b.icon == "down" || b.icon == "right"
                val hot = i++ == s.on
                c.slab(x, y, x + w, y + 68f, 34f, 34f, if (hot) lit else plate)
                if (!hot) c.slab(x + 1f, y + 1f, x + w - 1f, y + 67f, 33f, 33f, brim)
                word.tone = if (hot) Kit.LIT_TEXT else Kit.TEXT
                icon.color = word.color
                Icons.draw(c, b.icon, if (after) x + w - 54f else x + 28f, y + 20f, 28f, icon)
                c.drawText(label, x + if (after) 32f else 72f, y + 44f, word)
                x += w + 14f
            }
        }
        if (s.busy.isNotEmpty()) c.drawText(Kit.cut(s.busy, warn, WIDE), 96f, BUTTONS + 200f, warn)
        Prompts.draw(c, s.what, 96f, 1040f, hint)
        if (s.none.isNotEmpty()) { sub.tone = Kit.MUTED; c.drawText(Kit.cut(s.none, sub, 880f), LEFT + 28f, FROM + 50f, sub) }
    }

    private fun list(c: Canvas, l: Leaf, on: MusicLink.Showing?, seen: Float, keeps: Boolean) {
        // A long one runs off the screen, so it can be seen that there's more.
        val y0 = FROM - scroll.step()
        val from = l.first(-y0)
        var to = from
        while (to < l.rows.size && y0 + l.tops[to] <= 1160f) to++
        strips.keys.removeAll { it < from - AHEAD || it >= to + AHEAD }
        // The last to be asked for is the first to be fetched, so those that aren't on the screen yet are asked for before those that are.
        for (i in minOf(to + AHEAD, l.rows.size) - 1 downTo from) strip(l, i).let { s -> if (l.tall(i) >= 90f) s.look(l.rows[i].art.ifEmpty { l.tune.art }) }
        for (i in from until to) {
            val t = l.rows[i]
            val h = l.tall(i)
            val r = Row(t, l.tune.kind, if (h < 90f) i + 1 else 0, if (!l.headed(i)) "" else if (i < l.songs.size) "Top songs" else "Albums", i == l.at,
                if (on == null || !playing(l, t, on)) "" else if (on.starting) "Starting\u2026" else if (on.on) "Playing" else "Paused",
                // On a record of one person's, only somebody else is worth naming.
                if (h < 90f) t.by.takeIf { it != l.tune.by && it != l.tune.title }.orEmpty() else if (l.tune.kind == "artist") listOf(t.what, if (t.year > 0) "${t.year}" else "").filter { it.isNotEmpty() }.joinToString(" \u00b7 ") else t.by,
                if (h < 90f) null else strip(l, i).look(t.art.ifEmpty { l.tune.art }), worn)
            val s = strip(l, i)
            val y = y0 + l.tops[i] - HEAD
            if (Build.VERSION.SDK_INT >= 29 && s.kept != null && keeps) s.kept.draw(c, k, LEFT, y, RIGHT - LEFT, HEAD + h, seen, r) { row(it, r, s, h) }
            else { c.save(); c.translate(LEFT, y); row(c, r, s, h); c.restore() }
        }
    }
    private fun strip(l: Leaf, i: Int): Strip = l.rows[i].uri.let { uri -> strips[i]?.takeIf { it.uri == uri } ?: Strip(uri).also { strips[i] = it } }

    /** Everything there is to see in a row. [place]: it's numbered. */
    private data class Row(val t: Tune, val of: String, val place: Int, val head: String, val hot: Boolean, val state: String, val under: String, val cover: Bitmap?, val worn: Int)

    /** From nought, below [HEAD] for a heading. */
    private fun row(c: Canvas, r: Row, s: Strip, h: Float) {
        val t = r.t
        val y = HEAD
        val wide = RIGHT - LEFT
        if (r.head.isNotEmpty()) c.drawText(r.head, 28f, y - 18f, part)
        if (r.hot) c.slab(0f, y, wide, y + h, 18f, 18f, lit)
        name.tone = if (r.hot) Kit.LIT_TEXT else Kit.TEXT
        sub.tone = if (r.hot) Kit.LIT_SUB else SUB
        if (r.state.isNotEmpty() && !r.hot) end.tone = Kit.gold else end.color = name.color
        val right = r.state.ifEmpty { if (t.seconds > 0) time(t.seconds.toDouble()) else "" }
        c.drawText(right, wide - 28f, y + h / 2f + 9f, end)
        val room = wide - 60f - end.measureText(right)
        if (r.place > 0) {
            number.color = sub.color
            c.drawText("${r.place}", 48f, y + 47f, number)
            val says = Kit.cut(t.title, name, room - 92f)
            c.drawText(says, 92f, y + 48f, name)
            val x = 92f + name.measureText(says) + 18f
            if (r.under.isNotEmpty() && room - x > 90f) c.drawText(Kit.cut(r.under, sub, room - x), x, y + 47f, sub)
            return
        }
        s.cover(c, 28f, y + 11f)
        c.drawText(Kit.cut(t.title, name, room - 126f), 126f, y + 43f, name)
        c.drawText(Kit.cut(r.under, sub, room - 126f), 126f, y + 77f, sub)
    }

    private fun length(s: Int): String { val m = (s + 30) / 60; return if (s == 0) "" else if (m < 60) "$m min" else "${m / 60} hr" + if (m % 60 > 0) " ${m % 60} min" else "" }

    private companion object {
        const val SIZE = 420f
        const val WIDE = 740f
        const val BUTTONS = 790f
        const val LEFT = 900f
        const val RIGHT = 1836f
        const val FROM = 96f
        const val FOOT = 984f
        /** Room over a row for a heading. */
        const val HEAD = 44f
        /** How many rows past those on the screen are got ready. */
        const val AHEAD = 8
        /** After this it's more than a moment. */
        const val MOMENT_MS = 3_000L
        const val SUB = 0xFFB9CBD8.toInt()
    }
}
