package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Tune
import dev.sysmoon.harbour.link.MusicLink

/**
 * An album, a playlist or an artist: what it is and what can be done with it on the left, and down the right what's in it. It's up at
 * once with what its card said, and the rest arrives in place. Going from one to another leaves the first behind it, to come back to.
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
        var albums = emptyList<Tune>()
        /** Still to be answered. */
        var asking = 0
        var wrong = ""
        /** There are no more songs to ask for. */
        var whole = false
        /** Which button the highlight is on, and which row, or -1 while it's on the buttons. */
        var button = 0
        var at = -1
        val rows get() = songs + albums
    }
    private class Button(val does: String, val label: String, val icon: String)

    var open = false
        private set
    private val pile = ArrayList<Leaf>()
    val tune: Tune? get() = pile.lastOrNull()?.tune
    /** What the highlight is on, if it's something in the list. */
    val picked: Tune? get() = pile.lastOrNull()?.let { it.rows.getOrNull(it.at) }
    val listing get() = (pile.lastOrNull()?.at ?: -1) >= 0

    private val shade = Glide(this, 0f, 150)
    private val scroll = Glide(this, 0f, 150)
    private val cover = Cover(this)
    private val covers = HashMap<String, Cover>()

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

    override fun dress() { kicker.color = Kit.gold; part.color = Kit.gold; warn.color = Kit.gold; invalidate() }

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
        covers.clear()
        scroll.snap(aim(pile.last(), 0f))
        invalidate()
        on.turned()
    }

    /** It's to be played from [user]'s account from now on. */
    fun from(user: String) { pile.lastOrNull()?.let { it.tune = it.tune.by(user) }; invalidate() }

    /** Something is playing, or isn't any more. */
    fun again() { if (open) invalidate() }

    private fun ask(l: Leaf) {
        val t = l.tune
        l.asking = if (t.kind == "artist") 2 else 1
        Hub.music.inside(t) { got, wrong ->
            l.asking--
            l.songs = got.orEmpty()
            l.whole = t.kind != "playlist" || l.songs.size < MusicLink.LOT
            if (got == null) l.wrong = wrong.orEmpty()
            landed(l)
        }
        if (t.kind == "artist") Hub.music.albums(t) { got -> l.asking--; l.albums = got.orEmpty(); landed(l) }
        // What was played lately comes with only a name.
        if (t.kind == "album" && (t.by.isEmpty() || t.year == 0) || t.art.isEmpty()) Hub.music.about(t) { more -> l.tune = l.tune.copy(by = t.by.ifEmpty { more.by }, art = t.art.ifEmpty { more.art }, year = more.year, artist = t.artist ?: more.artist, from = if (t.from in Tune.UNSAID) more.from else t.from); landed(l); if (open && l === pile.lastOrNull()) on.turned() }
    }

    private fun landed(l: Leaf) { if (open && l === pile.lastOrNull()) invalidate() }

    /** A long playlist comes a piece at a time, well before they get to the end of what there is. */
    private fun further(l: Leaf) {
        if (l.whole || l.asking > 0 || l.at < l.songs.size - 30) return
        l.asking++
        Hub.music.inside(l.tune, l.songs.size) { got, _ ->
            l.asking--
            if (got != null) { l.songs = l.songs + got; l.whole = got.size < MusicLink.LOT }
            landed(l)
        }
    }

    // Moving about.

    private fun buttons(l: Leaf): List<List<Button>> {
        val pick = Hub.music.pick(l.tune)
        val who = l.tune.artist?.takeIf { l.tune.kind == "album" }
        return listOf(listOf(Button("play", "Play", "play"), Button("mix", "Shuffle", "shuffle")),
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
    private fun seen(l: Leaf): Int = tops(l).indexOfFirst { it >= scroll.target - 1f }.coerceAtLeast(0)

    fun press() {
        val l = pile.lastOrNull() ?: return
        val t = picked
        if (t == null) {
            val b = buttons(l).flatten().let { it.getOrNull(l.button) ?: it[0] }
            when (b.does) {
                "play" -> play()
                "mix" -> on.play(MusicLink.Wish(l.tune, shuffle = true))
                "whose" -> on.choose(l.tune)
                "who" -> l.tune.artist?.let { show(it.copy(whose = l.tune.whose, from = it.from.ifEmpty { l.tune.from })) }
            }
            return
        }
        if (t.opens) return show(t.copy(whose = l.tune.whose))
        if (playing(l, t)) return on.sing()
        // An artist's best aren't a list of anybody's, so they're sent as they are.
        if (l.tune.kind == "artist") on.play(MusicLink.Wish(t.copy(whose = l.tune.whose), songs = l.songs.drop(l.at)))
        else on.play(MusicLink.Wish(l.tune, from = t))
    }

    /** All of it, from the top. */
    fun play() { pile.lastOrNull()?.let { on.play(MusicLink.Wish(it.tune)) } }

    fun hold() { val l = pile.lastOrNull() ?: return; on.more((picked ?: l.tune).copy(whose = l.tune.whose)) }

    /** [t] is the song that's on, and it's on from here. */
    private fun playing(l: Leaf, t: Tune): Boolean = now?.let { s ->
        // The same song has another address from somebody else's account.
        (s.song.uri == t.uri || l.tune.seer.isNotEmpty() && s.song.title == t.title && s.song.by == t.by) && (l.tune.kind == "artist" || Hub.music.isOn(l.tune) != null)
    } == true
    private val now get() = Hub.music.here()

    // Drawing.

    /** A song on an album needs no more than its name and its place. */
    private fun tall(l: Leaf, i: Int) = if (l.tune.kind == "album" || l.tune.kind == "artist" && i < l.songs.size) 76f else 98f
    private fun headed(l: Leaf, i: Int) = l.tune.kind == "artist" && (i == 0 || i == l.songs.size)
    private fun tops(l: Leaf): List<Float> { var y = 0f; return l.rows.indices.map { i -> if (headed(l, i)) y += if (i == 0) 44f else 74f; y.also { y += tall(l, i) + 6f } } }

    /** Where the list has to be for the highlight to be in sight, moving no further than it must. */
    private fun aim(l: Leaf, now: Float): Float {
        val y = tops(l).getOrNull(l.at) ?: return if (l.at < 0) now else 0f
        val room = FOOT - FROM
        val head = if (headed(l, l.at)) 74f else 0f
        // One more can be seen past it, whichever way they're going.
        return if (l.at == 0) 0f else if (y - head - 104f < now) maxOf(0f, y - head - 104f) else if (y + tall(l, l.at) + (if (l.at < l.rows.lastIndex) 104f else 0f) > now + room) y + tall(l, l.at) + (if (l.at < l.rows.lastIndex) 104f else 0f) - room else now
    }

    override fun paint(c: Canvas) {
        val a = shade.step()
        if (a <= 0f) { if (!open) { visibility = INVISIBLE; pile.clear(); covers.clear() }; return }
        if (a >= 1f && open && !covered) { covered = true; post { if (covered) covering(true) } }
        val l = pile.lastOrNull() ?: return
        val all = if (a < 1f) c.saveLayerAlpha(whole, (255 * a).toInt()) else c.save()
        Glass.screen(c)
        about(c, l)
        list(c, l)
        c.restoreToCount(all)
    }

    private fun about(c: Canvas, l: Leaf) {
        val t = l.tune
        cover.draw(c, Hub.music.picture(t.art), 96f, 96f, SIZE, if (t.kind == "artist") SIZE / 2f else 24f)
        c.drawText(listOf(t.what, if (t.kind == "album" && t.year > 0) "${t.year}" else "").filter { it.isNotEmpty() }.joinToString(" \u00b7 "), 96f, 572f, kicker)
        title.textSize = 64f
        if (title.measureText(t.title) > WIDE) title.textSize = 52f
        val lines = Kit.wrap(t.title, title, WIDE, 2)
        lines.forEachIndexed { i, s -> c.drawText(s, 94f, 638f + i * 58f, title) }
        val long = l.songs.sumOf { it.seconds }
        val much = if (t.kind == "artist" || l.songs.isEmpty() || !l.whole) "" else listOf(if (l.songs.size == 1) "1 song" else "${l.songs.size} songs", length(long)).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
        c.drawText(Kit.cut(listOf(t.by, much).filter { it.isNotEmpty() }.joinToString(" \u00b7 "), by, WIDE), 96f, 638f + (lines.size - 1) * 58f + 52f, by)

        val on = if (l.at >= 0) -1 else l.button.coerceIn(0, buttons(l).flatten().lastIndex)
        var i = 0
        for ((r, row) in buttons(l).withIndex()) {
            var x = 96f
            for (b in row) {
                val y = BUTTONS + r * 84f
                val label = Kit.cut(b.label, word, if (row.size > 1 && r > 0) 262f else 560f)
                val w = 104f + word.measureText(label)
                // What leads somewhere has its arrow after it.
                val after = b.icon == "down" || b.icon == "right"
                val hot = i++ == on
                c.drawRoundRect(x, y, x + w, y + 68f, 34f, 34f, if (hot) lit else plate)
                if (!hot) c.drawRoundRect(x + 1f, y + 1f, x + w - 1f, y + 67f, 33f, 33f, brim)
                word.color = if (hot) Kit.LIT_TEXT else Kit.TEXT
                icon.color = word.color
                Icons.draw(c, b.icon, if (after) x + w - 54f else x + 28f, y + 20f, 28f, icon)
                c.drawText(label, x + if (after) 32f else 72f, y + 44f, word)
                x += w + 14f
            }
        }
        // Said before anything is pressed, as it may be somebody's phone.
        Hub.music.pick(t)?.takeIf { it.busy != null }?.let { c.drawText(Kit.cut("${it.name} is playing ${it.busy!!.where}", warn, WIDE), 96f, BUTTONS + 200f, warn) }
        val what = when {
            l.at < 0 -> if (l.rows.isEmpty()) "[Back] Close" else "[Right] ${if (t.kind == "artist") "Songs and albums" else "Songs"}"
            picked?.opens == true -> Prompt.line("[OK] Open", "Hold [OK] More")
            else -> Prompt.line(if (picked?.let { playing(l, it) } == true) "[OK] Now playing" else "[OK] Play from here", "Hold [OK] More")
        }
        Prompts.draw(c, what, 96f, 1040f, hint)
    }

    private fun list(c: Canvas, l: Leaf) {
        if (l.rows.isEmpty()) {
            sub.color = Kit.MUTED
            val what = if (l.asking > 0) "One moment" else l.wrong.ifEmpty { "Nothing in it" }
            c.drawText(Kit.cut(what, sub, 880f), LEFT + 28f, FROM + 50f, sub)
            return
        }
        // A long one runs off the screen, so it can be seen that there's more.
        val y0 = FROM - scroll.step()
        val artist = l.tune.kind == "artist"
        for ((i, y1) in tops(l).withIndex()) {
            val y = y0 + y1
            val h = tall(l, i)
            if (y > 1160f) break
            if (y + h < 0f) continue
            if (headed(l, i)) c.drawText(if (i < l.songs.size) "Top songs" else "Albums", LEFT + 28f, y - 18f, part)
            row(c, l, i, y, h, artist)
        }
    }

    private fun row(c: Canvas, l: Leaf, i: Int, y: Float, h: Float, artist: Boolean) {
        val t = l.rows[i]
        val hot = i == l.at
        if (hot) c.drawRoundRect(LEFT, y, RIGHT, y + h, 18f, 18f, lit)
        name.color = if (hot) Kit.LIT_TEXT else Kit.TEXT
        sub.color = if (hot) Kit.LIT_SUB else SUB
        val song = !t.opens
        val mine = song && playing(l, t)
        val s = now
        end.color = if (mine && !hot) Kit.gold else name.color
        val right = if (mine) if (s?.starting == true) "Starting\u2026" else if (s?.on == true) "Playing" else "Paused" else if (t.seconds > 0) time(t.seconds.toDouble()) else ""
        c.drawText(right, RIGHT - 28f, y + h / 2f + 9f, end)
        val room = RIGHT - 60f - end.measureText(right)
        if (h < 90f) {
            number.color = sub.color
            c.drawText("${i + 1}", LEFT + 48f, y + 47f, number)
            // On a record of one person's, only somebody else is worth naming.
            val with = t.by.takeIf { it.isNotEmpty() && it != l.tune.by && it != l.tune.title }
            val says = Kit.cut(t.title, name, room - LEFT - 92f)
            c.drawText(says, LEFT + 92f, y + 48f, name)
            val x = LEFT + 92f + name.measureText(says) + 18f
            if (with != null && room - x > 90f) c.drawText(Kit.cut(with, sub, room - x), x, y + 47f, sub)
            return
        }
        covers.getOrPut(t.uri) { Cover(this, small = true) }.draw(c, Hub.music.picture(t.art.ifEmpty { l.tune.art }), LEFT + 28f, y + 11f, 76f, 10f)
        c.drawText(Kit.cut(t.title, name, room - LEFT - 126f), LEFT + 126f, y + 43f, name)
        c.drawText(Kit.cut(if (artist) listOf(t.what, if (t.year > 0) "${t.year}" else "").filter { it.isNotEmpty() }.joinToString(" \u00b7 ") else t.by, sub, room - LEFT - 126f), LEFT + 126f, y + 77f, sub)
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
        const val SUB = 0xFFB9CBD8.toInt()
    }
}
