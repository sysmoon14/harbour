package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Camera
import dev.sysmoon.harbour.core.Chip
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.House
import dev.sysmoon.harbour.core.PanelNav
import dev.sysmoon.harbour.core.Rooms
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Say
import dev.sysmoon.harbour.core.railStart
import dev.sysmoon.harbour.link.MusicLink
import dev.sysmoon.harbour.link.Stills

/**
 * This room's controls. Closed, they are a line of glass at the foot of the
 * home screen that says what matters. Down opens it into a card.
 *
 * Over other apps ([lone]) there is no line, only the card. It looks after its
 * own highlight, so whoever shows it only passes presses on.
 */
class Dock(context: Context, private val lone: Boolean = false, private val speakers: (String) -> Unit = {}, private val look: (Camera) -> Unit) : Layer(context) {
    private val nav = PanelNav()
    private var all = emptyList<Chip>()
    private var name = ""
    private var said = emptyList<String>()
    private var note = ""
    /** What the next row down is called, or empty. */
    var next = ""
        set(v) { if (field != v) { field = v; invalidate() } }

    /** The light or heating that left and right are changing. */
    private var turning: String? = null
    /** The heating whose menu is open. What it can do is shown as tiles in place of the controls. */
    private var choosing: String? = null
    private var message = ""
    private val quiet = Runnable { message = ""; invalidate() }

    var up = false
        private set
    /** Runs when the card has finished closing. */
    var closed: () -> Unit = {}
    private val gone = Runnable { closed() }

    private class Tile(val chip: Chip, val x: Float, val y: Float, val wide: Float, val label: String, val value: String)
    private var tiles = emptyList<Tile>()
    private var rows = 0
    private var lines = emptyList<List<Chip>>()

    /** One camera's place in the row. The shader is made once per picture, not once per frame. */
    private class View(val name: String, val live: Boolean) { var from: Bitmap? = null; var taken = ""; val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    private var cameras = emptyList<Camera>()
    private var views = emptyList<View>()
    private var first = 0

    private val open = Glide(this, 0f, OPEN_MS)
    private val lid = Glide(this, 0f, 180)
    private val scroll = Glide(this, 0f, 150)
    /** Another skin has a look of its own for all this. Over other apps it's the same card in any of them. */
    private var fitting: Fitting? = null
    /** How many controls there are side by side, and how many of what one of them can do. */
    private val columns get() = fitting?.columns ?: PanelNav.COLUMNS
    private val choices get() = fitting?.choices ?: PanelNav.COLUMNS

    private val stills = Stills(480, 270) { _, _ -> invalidate() }
    private val warm = Runnable { cameras.getOrNull(nav.camera)?.takeIf { up && it.live && it.there }?.let { Hub.house.warm(it.entity) } }

    private val title = Kit.text(Kit.display, 38f, Kit.TEXT, -.5f)
    private val small = Kit.text(Kit.display, 30f, Kit.TEXT)
    private val words = Kit.text(Kit.body, 26f, Kit.TEXT)
    private val below = Kit.text(Kit.strong, 26f, Kit.MUTED).apply { textAlign = Paint.Align.RIGHT }
    private val hint = Kit.text(Kit.body, 26f, Kit.MUTED).apply { textAlign = Paint.Align.RIGHT }
    private val label = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val value = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val large = Kit.text(Kit.display, 46f, Kit.TEXT, -1f).apply { textAlign = Paint.Align.RIGHT }
    private val plate = Kit.fill(TILE)
    private val brim = Kit.stroke(0x24FFFFFF, 1.5f)
    private val ring = Kit.ring(5f)
    private val line = Kit.stroke(Kit.TEXT, 1.7f)
    private val arrow = Kit.stroke(Kit.TEXT, 2f)
    private val track = Kit.fill(0x33FFFFFF)
    private val level = Kit.fill(Kit.GOLD)
    private val shade by Fitted { Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = fade(VIEW * .5f, VIEW, 0xD9) } }
    private val fit = Matrix()

    init { Glass.watch(this) }

    override fun dress() {
        fitting = if (lone) null else Fitting.of(Kit.skin.plan, this)
        ring.tone = Kit.gold
        level.tone = Kit.gold
        arrow.strokeWidth = if (Kit.young) 3.4f else 2f
        below.tone = if (Kit.young) Kit.TEXT else Kit.MUTED
        cameras = emptyList()
        rehearsed = false
        // Names are cut to fit as they arrive, so take everything again.
        name = STRANGE
        invalidate()
    }

    /** Music, wherever in the house it is. It has a line of its own above the rest, with three buttons. */
    private var tune: MusicLink.Showing? = null
    private val cover = Cover(this)
    private val song = Kit.text(Kit.strong, 32f, Kit.TEXT)
    private val by = Kit.text(Kit.body, 25f, 0xFFD5DDE6.toInt())
    private val button = Kit.fill(0xFF22344E.toInt())
    private val buttons get() = if (tune != null && choosing == null) 3 else 0
    /** Which of those the highlight is on, or -1. */
    private val on get() = nav.control.takeIf { it in 0 until buttons } ?: -1
    private val from get() = HEAD + if (buttons > 0) TUNE else 0f

    private val there get() = all.isNotEmpty() || cameras.isNotEmpty() || tune != null
    private val showCameras get() = cameras.isNotEmpty() && choosing == null
    /** How much of the 1080 grid the card needs, from its top edge to the foot of the screen. */
    val tall: Float get() = card() + FOOT
    private fun card(): Float = if (!there) 200f else from + rows * (H + GAP) - (if (showCameras) 0f else GAP) + (if (showCameras) VIEW else 0f) + PAD

    fun raise(on: Boolean) {
        if (on == up) return
        up = on
        rehearsed = true
        // On its way out it stays as it was, menu and all: a card that rearranges itself while it closes looks broken.
        if (on) {
            turning = null
            choosing = null
            message = ""
            nav.reset()
            lay()
            lid.snap(card())
        }
        // A battery camera isn't woken for a glance: it keeps its last picture until someone opens it.
        // Said afresh each time: "18:38" is only right on the day.
        if (on) views.forEach { it.from = null }
        if (on) { watch(); for (c in cameras) if (!c.live) Hub.house.pictures.recall(c.entity) { invalidate() } } else stills.stop()
        removeCallbacks(warm)
        removeCallbacks(gone)
        leaving = !on
        if (on) open.to(1f, OPEN_MS) else open.to(0f, CLOSE_MS, gentle = !lone)
        if (!on) postDelayed(gone, CLOSE_MS + 30L)
        invalidate()
    }

    /** Nobody can see it: the TV is asleep, or another app is in front. */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) rehearsed = false
        if (up) if (visibility == VISIBLE) watch() else stills.stop()
    }

    private fun watch() = stills.start(cameras.filter { it.live && it.there }.map { it.entity }, 1_500)

    /** True when it needs a different amount of room than before. */
    fun show(room: String, chips: List<Chip>, looks: List<Camera>, nothing: String, music: MusicLink.Showing? = null): Boolean {
        if (room == name && chips == all && looks == cameras && nothing == note && (music == tune || music?.same(tune) == true)) return false
        val before = tall
        val had = buttons
        val at = nav.at
        tune = music
        name = room
        note = nothing
        all = chips
        if (looks != cameras) {
            cameras = looks
            views = looks.map { View(Kit.cut(it.name, label, W - 60f), it.live) }
            if (up) watch()
        }
        said = if (!there) listOf(nothing) else heard(music) + House.brief(chips) + if (looks.size == 1) listOf("1 camera") else if (looks.size > 1) listOf("${looks.size} cameras") else emptyList()
        if (up && all.none { it.entity == choosing && it.menu.isNotEmpty() }) choosing = null
        lay()
        // The highlight stays on what it was on as the line above comes and goes.
        if (up && had != buttons) { nav.go(if (at >= had) at - had + buttons else 0); aim() }
        if (chip()?.entity != turning) turning = null
        invalidate()
        return tall != before
    }

    /** Music in another room is news. Here it can be heard, and there's a card for it. */
    private fun heard(m: MusicLink.Showing?) = if (m == null) emptyList() else if (m.on && Hub.music.me !in m.rooms) listOf("Music ${m.rooms.singleOrNull()?.let { Rooms.at(m.where) } ?: "on ${m.where}"}") else if (all.isEmpty() && cameras.isEmpty()) listOf("Music") else emptyList()

    /** The tiles to draw: the room's controls, or one control's menu. */
    private fun lay() {
        val from = chosen
        val lines = if (from == null) all.chunked(columns) else House.lines(House.options(from), choices)
        nav.size((if (buttons > 0) listOf(buttons) else emptyList()) + lines.map { it.size }, if (from == null) cameras.size else 0)
        rows = lines.size
        this.lines = lines
        tiles = lines.flatMapIndexed { row, line ->
            line.mapIndexed { i, c ->
                // Heating has more to say, so at the end of a short row it takes the space left over.
                val wide = if (from == null && row == lines.lastIndex && i == line.lastIndex && i < PanelNav.COLUMNS - 1 && c.big.isNotEmpty()) 2 * W + GAP else W
                val room = wide - 86f - (if (c.big.isEmpty()) 22f else large.measureText(c.big) + 44f)
                Tile(c, PAD + i * (W + GAP), this.from + row * (H + GAP), wide, Kit.cut(c.label, label, room), Kit.cut(c.value, value, room))
            }
        }
        aim()
        lid.to(card())
    }

    private fun chip() = if (on >= 0) null else tiles.getOrNull(nav.control - buttons)?.chip
    /** The control whose menu is open. */
    private val chosen get() = choosing?.let { c -> all.firstOrNull { it.entity == c } }

    private fun aim() {
        if (nav.camera >= 0) first = railStart(first, nav.camera, PanelNav.COLUMNS)
        first = first.coerceIn(0, maxOf(0, cameras.size - PanelNav.COLUMNS))
        scroll.to(first * (W + GAP))
        // Stopping on a camera gets its video going, so opening it is quicker.
        removeCallbacks(warm)
        if (up && nav.camera >= 0) postDelayed(warm, 500)
    }

    override fun onDetachedFromWindow() { stills.stop(); removeCallbacks(warm); super.onDetachedFromWindow() }

    /** Which way is out. */
    private val way get() = if (fitting?.beside == true && nav.camera <= 0) Dir.LEFT else Dir.UP
    /** False when the press was for leaving: up, from the top row, or left where they're all one above another. */
    fun move(dir: Dir): Boolean {
        if (turning != null) {
            (chosen ?: chip())?.let { c -> Hub.house.turn(c, if (dir == Dir.RIGHT || dir == Dir.UP) 1 else -1, { turning = null; say("${c.label} only goes on and off") }, ::noAnswer) }
            return true
        }
        val moved = nav.move(dir)
        if (moved) { message = ""; aim(); invalidate() }
        else if (dir == way && choosing != null) return back()
        return moved || dir != way
    }

    fun press(long: Boolean) {
        cameras.getOrNull(nav.camera)?.let { if (!long) look(it); return }
        tune?.takeIf { on >= 0 }?.let { m -> if (!long) when (on) { 0 -> Hub.music.toggle(m); 1 -> Hub.music.next(m); else -> speakers(m.lead) }; return }
        val chip = chip() ?: return
        val call = chip.call
        val from = choosing
        when {
            turning != null -> if (!long) turning = null
            from != null -> if (chip.dial != null) turning = from else if (!long) {
                chosen?.let { Hub.house.pick(it, chip, ::noAnswer) }
                leaveMenu(from)
            }
            // Everything heating can do is one press away. Holding goes straight to its temperature, as it does to a light's brightness.
            chip.menu.isNotEmpty() && (!long || chip.dial == null) -> { choosing = chip.entity; message = ""; nav.reset(); lay() }
            chip.dial != null && (long || call == null) -> turning = chip.entity
            call == null -> say("${chip.label}: ${chip.value}")
            call.hold && !long -> say("Hold [OK] ${if (call.service == "open_cover") "Open" else "Close"}")
            else -> Hub.house.press(chip, ::noAnswer)
        }
        invalidate()
    }

    /** Back on the control whose menu it was. */
    private fun leaveMenu(entity: String) {
        choosing = null
        lay()
        nav.go(buttons + all.indexOfFirst { it.entity == entity })
        aim()
    }

    /** True when there was something to back out of short of closing. */
    fun back(): Boolean {
        val from = choosing
        // Done with the temperature is not done with the rest of the menu.
        if (turning != null) { turning = null; invalidate(); return true }
        if (from == null) return false
        leaveMenu(from)
        invalidate()
        return true
    }

    private fun noAnswer() = say("Home Assistant didn't answer")

    private fun say(what: String) {
        message = what
        removeCallbacks(quiet)
        postDelayed(quiet, 3_400)
        invalidate()
    }

    /** What the highlight is on, how that is, and what can be done about it. */
    override val spoken: String get() {
        if (!up) return ""
        val (what, how) = cameras.getOrNull(nav.camera)?.let { it.name to if (it.there) "Camera" else "Camera, not answering" }
            ?: tune?.takeIf { on >= 0 }?.let { m -> (when (on) { 0 -> if (m.on) "Pause" else "Play"; 1 -> "Next song"; else -> "Speakers" }) to aloud(m.song.title, m.song.by) }
            ?: chip()?.let { aloud(chosen?.label, it.label) to aloud(it.value, it.big) }
            ?: return note
        return aloud(what, message.ifEmpty { how }, if (message.isEmpty()) Prompt.plain(help()) else null)
    }

    private fun help(): String {
        if (message.isNotEmpty()) return message
        if (turning != null) return "[Left][Right] Change   [OK] Done"
        chosen?.let { return it.note.ifEmpty { if (chip()?.dial != null) "[OK] Temperature" else "[OK] Choose   [Back] Cancel" } }
        if (nav.camera >= 0) return "[OK] Full screen"
        val chip = chip() ?: return ""
        val call = chip.call
        return when {
            call?.hold == true -> "Hold [OK] ${if (call.service == "open_cover") "Open" else "Close"}"
            chip.dial != null && call != null -> "[OK] Turn ${if (chip.lit) "off" else "on"}   Hold [OK] Dim"
            chip.menu.isNotEmpty() -> Prompt.line(chip.note, if (chip.menu.any { "Boost" in it.label }) "[OK] Boost" else "[OK] More", if (chip.dial == null) "" else "Hold [OK] Temperature")
            chip.dial != null -> "[OK] Temperature"
            call?.domain == "scene" || call?.domain == "script" -> "[OK] Run"
            call != null -> "[OK] Turn ${if (chip.lit) "off" else "on"}"
            else -> ""
        }
    }

    /**
     * Draws the open card once, too faintly to be seen. The first time costs several frames, which nobody notices while the
     * screen is still, and everybody does when they've just pressed down. False when there's no need.
     */
    fun rehearse(): Boolean {
        if (rehearsed || up || lone || !there || fitting != null) return false
        rehearsed = true
        rehearsing = true
        invalidate()
        return true
    }
    /** Until it looks different, or the TV has thrown away what it kept ready because something else was in front. */
    private var rehearsed = false
    private var rehearsing = false

    override fun paint(c: Canvas) {
        // Over other apps the window is only as tall as it needs to be, and stands on the foot of the screen.
        c.translate(0f, height / k - 1080f)
        val p = open.step()
        val high = lid.step()
        fitting?.let { look ->
            if (p <= 0f) return
            val m = tune.takeIf { buttons > 0 || choosing == null }
            return look.draw(c, Room(chosen?.label ?: name.ifEmpty { "Home" }, help(), message.isNotEmpty() || turning != null, choosing != null, lines, if (on >= 0) -1 else nav.control - buttons, on, nav.camera, turning, m, cameras, note), p)
        }
        if (p <= 0f) {
            if (lone) return
            glass(c)
            pill(c, 1f)
            if (!rehearsing) return
            rehearsing = false
            val all = c.saveLayerAlpha(0f, 0f, 1920f, 1080f, 1)
            val from = 1080f - FOOT - card()
            Glass.pane(c, LEFT, from, RIGHT, 1080f - FOOT, ROUND)
            c.translate(LEFT, from)
            contents(c, .5f)
            return c.restoreToCount(all)
        }
        val top = 1080f - FOOT - high
        // The line grows into the card. Over other apps the card rises from below instead.
        val l: Float; val t: Float; val r: Float; val b: Float
        if (lone) { val away = (1f - p) * (high + FOOT + 10f); l = LEFT; r = RIGHT; t = top + away; b = 1080f - FOOT + away }
        else { l = mix(PILL_L, LEFT, p); r = mix(PILL_L + pillWide(), RIGHT, p); t = mix(PILL_T, top, p); b = mix(PILL_T + PILL_H, 1080f - FOOT, p) }
        Glass.pane(c, l, t, r, b, if (lone) ROUND else mix(PILL_H / 2f, ROUND, p), lone, raised = !lone)
        // What is inside is in its place from the start, and uncovered as the glass opens. Closing, it has gone before the glass gets small.
        val seen = if (lone) 1f else ((p - THIN) / (1f - THIN)).coerceIn(0f, 1f)
        if (seen > 0f) {
            val clip = c.save()
            if (p < 1f || lid.value != lid.target) c.clipRect(l + 3f, t + 3f, r - 3f, b - 3f)
            c.translate(LEFT, if (lone) t else mix(t, top, .35f + .65f * p))
            contents(c, seen)
            c.restoreToCount(clip)
        }
        // The line's words arrive as the glass gets down to its size, not after.
        if (!lone && p < THIN) pill(c, 1f - p / THIN)
    }

    private var leaving = false
    /** The card's contents, drawn once. Fading or moving them then costs next to nothing, however many words and pictures there are. */
    private val kept = if (Build.VERSION.SDK_INT >= 29) RenderNode("card").apply { setHasOverlappingRendering(false) } else null

    private fun contents(c: Canvas, seen: Float) {
        val wide = RIGHT - LEFT
        if (Build.VERSION.SDK_INT < 29 || kept == null || !c.isHardwareAccelerated) {
            if (seen >= 1f) return inside(c)
            c.saveLayerAlpha(0f, 0f, wide, 1080f, (255 * seen).toInt())
            inside(c)
            return c.restore()
        }
        // On its way out nothing in it can change, so it isn't drawn again.
        if (!leaving || !kept.hasDisplayList()) {
            // At the TV's own scale, or its letters would be drawn small and stretched.
            kept.setPosition(0, 0, (wide * k).toInt() + 1, (1080f * k).toInt())
            val on = kept.beginRecording()
            try { on.scale(k, k); inside(on) } finally { kept.endRecording() }
        }
        kept.alpha = seen
        c.save()
        c.scale(1f / k, 1f / k)
        c.drawRenderNode(kept)
        c.restore()
    }

    private fun mix(a: Float, b: Float, p: Float) = a + (b - a) * p

    private fun pillWide(): Float {
        var w = 32f + if (name.isEmpty()) 0f else small.measureText(name) + 28f
        for (s in said) w += words.measureText(s) + 28f
        return (w + if (there) 40f else 4f).coerceAtMost(RIGHT - PILL_L)
    }

    private fun glass(c: Canvas) = Glass.pane(c, PILL_L, PILL_T, PILL_L + pillWide(), PILL_T + PILL_H, PILL_H / 2f)

    private fun pill(c: Canvas, seen: Float) {
        val a = (255 * seen).toInt()
        for (p in arrayOf(small, words, below, arrow)) p.alpha = a
        var x = PILL_L + 32f
        if (name.isNotEmpty()) { c.drawText(name, x, PILL_T + 44f, small); x += small.measureText(name) + 28f }
        for (s in said) { c.drawText(s, x, PILL_T + 43f, words); x += words.measureText(s) + 28f }
        if (there) Icons.draw(c, "up", x - 2f, PILL_T + 19f, 30f, arrow)
        if (next.isNotEmpty()) {
            Kit.words(c, Kit.cut(next, below, 760f), 1782f, PILL_T + 43f, below)
            arrow.color = below.color
            Icons.draw(c, "down", 1794f, PILL_T + 20f, 30f, arrow)
            arrow.tone = Kit.TEXT
        }
        for (p in arrayOf(small, words, below, arrow)) p.alpha = 255
    }

    /** The card's contents, from its top left corner. */
    private fun inside(c: Canvas) {
        val heading = chosen?.label ?: name.ifEmpty { "Home" }
        c.drawText(heading, PAD, 60f, title)
        if (!there) { value.tone = Kit.MUTED; c.drawText(note, PAD, 130f, value); return }
        hint.tone = if (message.isNotEmpty() || turning != null) Kit.gold else Kit.MUTED
        Prompts.draw(c, Prompts.cut(help(), hint, RIGHT - LEFT - 2 * PAD - title.measureText(heading) - 40f), RIGHT - LEFT - PAD, 58f, hint)
        if (buttons > 0) tune?.let { music(c, it) }
        tiles.forEachIndexed { i, tile -> tile(c, i, tile) }
        if (showCameras) cameras(c)
    }

    private fun music(c: Canvas, m: MusicLink.Showing) {
        cover.draw(c, m.song.art, PAD, HEAD, 118f, 14f)
        var right = RIGHT - LEFT - PAD
        val says = arrayOf(if (m.on) "Pause" else "Play", "Next", "Speakers")
        for (i in says.indices.reversed()) {
            val w = label.measureText(says[i]) + 60f
            val l = right - w
            c.slab(l, HEAD + 17f, right, HEAD + 101f, 20f, 20f, button)
            label.tone = Kit.TEXT
            c.drawText(says[i], l + 30f, HEAD + 68f, label)
            if (i == on) c.slab(l - 3f, HEAD + 14f, right + 3f, HEAD + 104f, 23f, 23f, ring)
            right = l - 24f
        }
        val room = right - PAD - 142f
        c.drawText(Kit.cut(m.song.title, song, room), PAD + 142f, HEAD + 52f, song)
        c.drawText(Kit.cut(listOf(if (m.on && !m.starting) m.song.by else m.line, m.where).filter { it.isNotEmpty() }.joinToString(" \u00b7 "), by, room), PAD + 142f, HEAD + 90f, by)
    }

    private fun tile(c: Canvas, i: Int, tile: Tile) {
        val chip = tile.chip
        val x = tile.x
        val y = tile.y
        val w = tile.wide
        plate.tone = if (chip.lit) Kit.LIT else TILE
        c.slab(x, y, x + w, y + H, 24f, 24f, plate)
        if (!chip.lit) c.slab(x + 1f, y + 1f, x + w - 1f, y + H - 1f, 23f, 23f, brim)
        line.tone = if (chip.lit) Kit.LIT_TEXT else Kit.TEXT
        Icons.draw(c, chip.icon, x + 26f, y + H / 2f - 19f, 38f, line)
        label.color = line.color
        value.tone = if (chip.lit) Kit.LIT_SUB else Kit.MUTED
        val dial = chip.dial?.takeIf { turning == chip.entity }
        val rise = if (dial == null) 0f else 8f
        if (tile.value.isEmpty()) c.drawText(tile.label, x + 86f, y + H / 2f + 9f, label) else {
            c.drawText(tile.label, x + 86f, y + 49f - rise, label)
            c.drawText(tile.value, x + 86f, y + 84f - rise, value)
        }
        if (chip.big.isNotEmpty()) {
            large.tone = if (chip.lit) Kit.LIT_TEXT else if (dial != null) Kit.gold else Kit.TEXT
            c.drawText(chip.big, x + w - 28f, y + H / 2f + 16f - rise, large)
        }
        if (dial != null) {
            val at = ((dial.now - dial.min) / (dial.max - dial.min)).toFloat().coerceIn(0f, 1f)
            track.tone = if (chip.lit) 0x331B1606 else 0x33FFFFFF
            level.tone = if (chip.lit) Kit.LIT_TEXT else Kit.gold
            c.slab(x + 86f, y + H - 20f, x + w - 28f, y + H - 13f, 3.5f, 3.5f, track)
            c.slab(x + 86f, y + H - 20f, x + 86f + (w - 114f) * at, y + H - 13f, 3.5f, 3.5f, level)
        }
        if (i == nav.control - buttons) c.slab(x - 3f, y - 3f, x + w + 3f, y + H + 3f, 27f, 27f, ring)
    }

    private fun cameras(c: Canvas) {
        val x0 = PAD - scroll.step()
        val y = from + rows * (H + GAP)
        val clip = c.save()
        // More than four slide under the edge of the glass.
        if (cameras.size > PanelNav.COLUMNS) c.clipRect(12f, y - 10f, RIGHT - LEFT - 12f, y + VIEW + 10f)
        cameras.forEachIndexed { i, camera ->
            val x = x0 + i * (W + GAP)
            if (x > 1920f || x + W < 0f) return@forEachIndexed
            val view = views[i]
            c.save()
            c.translate(x, y)
            val picture = Hub.house.pictures[camera.entity]
            if (picture == null) {
                plate.tone = TILE
                c.slab(0f, 0f, W, VIEW, 24f, 24f, plate)
                line.tone = Kit.MUTED
                Icons.draw(c, "cam", W / 2f - 24f, VIEW / 2f - 40f, 48f, line)
            } else {
                if (picture !== view.from) {
                    view.from = picture
                    view.taken = if (view.live) "" else Hub.house.pictures.at(camera.entity).let { Say.since(it, System.currentTimeMillis(), java.util.TimeZone.getDefault()) }
                    view.paint.shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                        val s = maxOf(W / picture.width, VIEW / picture.height)
                        fit.setScale(s, s)
                        fit.postTranslate((W - picture.width * s) / 2f, (VIEW - picture.height * s) / 2f)
                        setLocalMatrix(fit)
                    }
                }
                c.slab(0f, 0f, W, VIEW, 24f, 24f, view.paint)
                c.slab(0f, 0f, W, VIEW, 24f, 24f, shade)
            }
            label.tone = Kit.TEXT
            c.drawText(view.name, 24f, VIEW - 24f, label)
            if (camera.there && !view.live) {
                // It only looks when asked, so the picture says how old it is.
                below.textSize = 24f
                below.tone = 0xFFD5DDE6.toInt()
                Prompts.draw(c, if (picture == null) "[OK] Picture" else view.taken, W - 24f, VIEW - 24f, below)
                below.textSize = 26f
                below.tone = Kit.MUTED
            }
            if (!camera.there) { value.tone = Kit.MUTED; c.drawText("Not responding", 24f, 46f, value) }
            if (i == nav.camera) c.slab(-3f, -3f, W + 3f, VIEW + 3f, 27f, 27f, ring)
            c.restore()
        }
        c.restoreToCount(clip)
    }

    private companion object {
        const val OPEN_MS = 210
        const val CLOSE_MS = 280
        /** How far closed the card is when its contents have gone and the line's words begin to show. */
        const val THIN = .42f
        const val STRANGE = "\u0000"
        const val PILL_L = 96f
        const val PILL_T = 990f
        const val PILL_H = 68f
        const val LEFT = 64f
        const val RIGHT = 1856f
        const val FOOT = 44f
        const val ROUND = 48f
        const val PAD = 44f
        const val HEAD = 96f
        /** The music's own line. */
        const val TUNE = 150f
        const val GAP = 20f
        const val W = 411f
        const val H = 112f
        const val VIEW = 216f
        const val TILE = 0x1FFFFFFF
    }
}
