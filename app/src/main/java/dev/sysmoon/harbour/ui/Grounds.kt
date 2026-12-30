package dev.sysmoon.harbour.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import dev.sysmoon.harbour.Hub
import java.util.Collections
import java.util.Random
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * What a [Skin] has behind the menus when there's no picture. Each is drawn on the 1920 by 1080 grid, with what there is to see in it up and
 * to the right, clear of the words. It's done once, away from the main thread, and kept as a picture: after that it costs no more than a photo.
 */
internal object Grounds {
    private var of: Skin? = null
    private var made: Bitmap? = null
    private val waiting = ArrayList<() -> Unit>()

    /** Main thread. Null when the skin has none, or it isn't ready: then [ready] is told once it is. It's the size of whoever asked first, so it's to be stretched over whoever else does. */
    fun of(skin: Skin, w: Int, h: Int, ready: () -> Unit): Bitmap? {
        val draw = skin.ground
        if (draw == null || w <= 0 || h <= 0) { of = null; made = null; waiting.clear(); return null }
        if (of === skin) { if (made == null && ready !in waiting) waiting += ready; return made }
        of = skin
        waiting.clear()
        waiting += ready
        made = null
        Hub.io.execute {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            draw(Canvas(b).apply { scale(w / 1920f, w / 1920f) })
            Hub.main.post { if (of === skin) { made = b; waiting.toList().also { waiting.clear() }.forEach { it() } } }
        }
        return null
    }

    private fun paint(colour: Long, width: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colour.toInt()
        if (width > 0f) { style = Paint.Style.STROKE; strokeWidth = width; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    }
    private fun shaded(how: Shader) = Paint(Paint.DITHER_FLAG).apply { shader = how }
    private fun colours(vararg of: Long) = IntArray(of.size) { of[it].toInt() }

    /** Before the film: velvet folds with a light on them, and a pelmet with a fringe. */
    fun curtain(c: Canvas) {
        val fold = 128f
        c.drawPaint(shaded(LinearGradient(0f, 0f, fold, 0f, colours(0xFF33060F, 0xFF7E1A2B, 0xFFA32A3B, 0xFF6A1322, 0xFF33060F), floatArrayOf(0f, .28f, .45f, .72f, 1f), Shader.TileMode.REPEAT)))
        // No two folds hang the same.
        val r = Random(7)
        for (i in 0..15) c.drawRect(i * fold, 0f, (i + 1) * fold, 1080f, paint((40 + r.nextInt(60)).toLong() shl 24 or 0x1A0308))
        c.drawPaint(shaded(RadialGradient(1360f, 470f, 900f, colours(0x3DFFC27A, 0x00FFC27A, 0xB3120308), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)))
        val swag = 320f
        val shadow = paint(0x59000000)
        val cloth = shaded(LinearGradient(0f, 0f, 0f, 236f, 0xFF4A0B18.toInt(), 0xFF8C2033.toInt(), Shader.TileMode.CLAMP)).apply { isAntiAlias = true }
        val brass = paint(0xFFD9A24A, 5f)
        val thread = paint(0xCCB9822F, 3f)
        for ((down, with) in listOf(16f to shadow, 0f to cloth)) for (i in 0..5) c.drawPath(Path().apply {
            val x = i * swag
            moveTo(x, -10f); lineTo(x, 120f + down); quadTo(x + swag / 2, 300f + down, x + swag, 120f + down); lineTo(x + swag, -10f); close()
        }, with)
        for (i in 0..5) {
            val x = i * swag
            c.drawPath(Path().apply { moveTo(x, 120f); quadTo(x + swag / 2, 300f, x + swag, 120f) }, brass)
            for (n in 1..39) {
                val t = n / 40f
                val y = 120f * (1 - t) * (1 - t) + 600f * t * (1 - t) + 120f * t * t
                c.drawLine(x + swag * t, y + 5f, x + swag * t, y + 21f, thread)
            }
        }
        for (i in 0..6) c.drawCircle(i * swag, 124f, 13f, paint(0xFFD9A24A))
    }

    /** A harbour that isn't anywhere: land, the depths round it, and what a chart says about them. */
    fun chart(c: Canvas) {
        c.drawColor(0xFFFAF7EC.toInt())
        val land = Path().apply {
            moveTo(2050f, -120f); lineTo(1560f, -120f)
            cubicTo(1590f, 20f, 1500f, 90f, 1540f, 190f); cubicTo(1566f, 256f, 1660f, 250f, 1690f, 320f)
            cubicTo(1712f, 372f, 1660f, 402f, 1600f, 420f); cubicTo(1548f, 436f, 1540f, 486f, 1592f, 512f)
            cubicTo(1668f, 548f, 1750f, 520f, 1790f, 590f); cubicTo(1830f, 660f, 1770f, 740f, 1826f, 820f)
            cubicTo(1870f, 884f, 1980f, 900f, 2050f, 980f); close()
        }
        val rock = Path().apply { moveTo(1196f, 596f); cubicTo(1220f, 560f, 1290f, 566f, 1304f, 600f); cubicTo(1316f, 634f, 1262f, 660f, 1226f, 648f); cubicTo(1200f, 640f, 1182f, 618f, 1196f, 596f); close() }
        // The shallower the bluer, each with a line round it. By the land it's drawn, as nothing keeps the same distance from a coast; the rock has rings.
        val deep = listOf(
            Triple(0xFFEDF3EC, 270f, floatArrayOf(1240f, 1205f, 1190f, 1215f, 1262f, 1300f, 1330f, 1390f, 1450f, 1500f, 1590f, 1700f)),
            Triple(0xFFDBECEC, 170f, floatArrayOf(1345f, 1322f, 1312f, 1345f, 1402f, 1396f, 1405f, 1480f, 1560f, 1590f, 1660f, 1780f)),
            Triple(0xFFBFDFE7, 80f, floatArrayOf(1450f, 1436f, 1420f, 1478f, 1524f, 1478f, 1500f, 1620f, 1690f, 1690f, 1750f, 1880f)))
        for ((tint, ring, xs) in deep) {
            val sea = coast(xs)
            c.drawPath(sea, paint(0xFF6FA3B4, 3f)); c.drawPath(rock, paint(0xFF6FA3B4, ring + 3f))
            c.drawPath(sea, paint(tint)); c.drawPath(rock, paint(tint, ring))
        }
        for (p in listOf(land, rock)) { c.drawPath(p, paint(0xFFF0DA9C)); c.drawPath(p, paint(0xFF163744, 3f)) }
        val grid = paint(0x33163744, 1.5f)
        for (x in 240..1920 step 420) c.drawLine(x.toFloat(), 0f, x.toFloat(), 1080f, grid)
        for (y in 170..1080 step 330) c.drawLine(0f, y.toFloat(), 1920f, y.toFloat(), grid)
        // How deep it is, less so by the land, and not where there'll be words.
        val depth = paint(0xB3163744).apply { typeface = Kit.body; textSize = 24f; textAlign = Paint.Align.CENTER }
        val r = Random(21)
        for (y in 0..11) for (x in 0..20) {
            val px = 60f + x * 92f + r.nextInt(44)
            val py = 60f + y * 92f + r.nextInt(44)
            val off = minOf(1560f - px + abs(py - 420f) * .12f, hypot(px - 1250f, py - 608f) * 1.1f - 60f)
            if (off > 46f && hypot(px - 1210f, py - 300f) > 190f && !(px < 1180f && py > 470f)) c.drawText("${(2 + off / 26f + r.nextInt(4)).toInt()}", px, py, depth)
        }
        // Two piers, and the lights at the end of them.
        val pier = paint(0xFF163744, 9f)
        c.drawLine(1612f, 416f, 1510f, 372f, pier); c.drawLine(1570f, 496f, 1478f, 470f, pier)
        for ((x, y) in listOf(1510f to 372f, 1478f to 470f, 1250f to 606f)) {
            c.save(); c.translate(x, y); c.rotate(-35f)
            c.drawPath(Path().apply { moveTo(0f, 0f); cubicTo(-20f, -34f, -17f, -66f, 0f, -72f); cubicTo(17f, -66f, 20f, -34f, 0f, 0f); close() }, paint(0xD9B01068))
            c.restore()
            c.drawCircle(x, y, 6f, paint(0xFF163744))
        }
        rose(c, 1210f, 300f, 150f)
        c.drawText("HARBOUR", 1722f, 176f, paint(0xFF163744).apply { typeface = Kit.display; textSize = 34f; letterSpacing = .16f; textAlign = Paint.Align.CENTER })
        c.drawText("Depths in fathoms", 1718f, 210f, paint(0xFF163744).apply { typeface = Kit.body; textSize = 22f; textAlign = Paint.Align.CENTER })
    }

    /** Everything to the right of a smooth line down the screen, which is this far across at every hundred. */
    private fun coast(xs: FloatArray) = Path().apply {
        fun x(i: Int) = xs[i.coerceIn(xs.indices)]
        moveTo(xs[0], -10f)
        for (i in 0 until xs.size - 1) {
            val y = i * 100f - 10f
            cubicTo(x(i) + (x(i + 1) - x(i - 1)) / 6, y + 33f, x(i + 1) - (x(i + 2) - x(i)) / 6, y + 67f, x(i + 1), y + 100f)
        }
        lineTo(2050f, 1090f); lineTo(2050f, -10f); close()
    }

    /** In magenta, as they are. */
    private fun rose(c: Canvas, x: Float, y: Float, r: Float) {
        val line = paint(0xCCB01068, 2.5f)
        val solid = paint(0xCCB01068)
        for (at in listOf(r, r - 20f, r * .6f)) c.drawCircle(x, y, at, line)
        for (d in 0 until 360 step 5) {
            val a = d * PI / 180
            val from = r - if (d % 30 == 0) 20f else 11f
            c.drawLine(x + from * sin(a).toFloat(), y - from * cos(a).toFloat(), x + r * sin(a).toFloat(), y - r * cos(a).toFloat(), line)
        }
        for (i in 0..7) {
            c.save(); c.rotate(i * 45f, x, y)
            val long = if (i % 2 == 0) r * .84f else r * .5f
            c.drawPath(Path().apply { moveTo(x, y - long); lineTo(x + 13f, y - 13f); lineTo(x, y); close() }, solid)
            c.drawPath(Path().apply { moveTo(x, y - long); lineTo(x - 13f, y - 13f); lineTo(x, y); close() }, line)
            c.restore()
        }
        c.drawText("N", x, y - r - 12f, paint(0xCCB01068).apply { typeface = Kit.display; textSize = 34f; textAlign = Paint.Align.CENTER })
    }

    /** What's about, as a ship sees it in the dark. */
    fun radar(c: Canvas) {
        c.drawColor(0xFF000000.toInt())
        val x = 1300f
        val y = 440f
        val far = 510f
        c.save(); c.rotate(-38f, x, y)
        c.drawCircle(x, y, far, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = SweepGradient(x, y, colours(0x00FF4A30, 0x00FF4A30, 0x66FF4A30), floatArrayOf(0f, .8f, 1f)) })
        c.drawLine(x, y, x + far, y, paint(0xCCFF4A30, 3f))
        c.restore()
        val ring = paint(0x66C2321E, 2f)
        for (i in 1..4) c.drawCircle(x, y, far * i / 4, ring)
        c.drawLine(x - far, y, x + far, y, ring); c.drawLine(x, y - far, x, y + far, ring)
        val mark = paint(0xA6C2321E, 2.5f)
        val said = paint(0xCCD8503C).apply { typeface = Kit.body; textSize = 22f; textAlign = Paint.Align.CENTER }
        for (d in 0 until 360 step 10) {
            val a = d * PI / 180
            val s = sin(a).toFloat()
            val k = -cos(a).toFloat()
            c.drawLine(x + far * s, y + far * k, x + (far + if (d % 30 == 0) 18f else 9f) * s, y + (far + if (d % 30 == 0) 18f else 9f) * k, mark)
            if (d % 30 == 0) c.drawText("%03d".format(d), x + (far + 46f) * s, y + (far + 46f) * k + 8f, said)
        }
        // A coast to one side, and a few others out there.
        c.save(); c.clipPath(Path().apply { addCircle(x, y, far, Path.Direction.CW) })
        c.drawPath(Path().apply { moveTo(1670f, 40f); cubicTo(1570f, 160f, 1690f, 250f, 1610f, 330f); cubicTo(1550f, 390f, 1650f, 440f, 1640f, 520f); cubicTo(1626f, 620f, 1750f, 640f, 1730f, 800f); lineTo(1930f, 800f); lineTo(1930f, 40f); close() }, paint(0x40FF4A30))
        c.restore()
        for ((bx, by) in listOf(1160f to 300f, 1398f to 246f, 1130f to 590f, 1456f to 640f)) { c.drawCircle(bx, by, 15f, paint(0x40FF6A4A)); c.drawCircle(bx, by, 7f, paint(0xFFFF6A4A)) }
    }

    /** The view from the pier, in blocks: two across and three down for each letter there could have been, as it was done. */
    fun mosaic(c: Canvas) {
        c.drawColor(0xFF000000.toInt())
        val p = Paint()
        val w = 1920f / ACROSS
        val h = 1080f / DOWN
        for (y in 0 until DOWN) for (x in 0 until ACROSS) {
            val it = block(x, y) ?: continue
            p.color = it.toInt()
            c.drawRect(x * w, y * h, (x + 1) * w, (y + 1) * h, p)
        }
    }

    private const val ACROSS = 80
    private const val DOWN = 75
    private const val SEA = 50

    private fun block(x: Int, y: Int): Long? {
        // The lighthouse, on its hill.
        if (y in 17..19 && x in 66..70) return YELLOW
        if (y == 16 && x in 65..71 || y == 15 && x in 67..69 || y == 20 && x in 64..72) return RED
        if (y in 21..45 && abs(x - 68) <= 2 + (y - 21) / 12) return if ((y - 21) / 5 % 2 == 0) WHITE else RED
        if (hypot((x - 70) / 15f, (y - 53) / 11f) < 1f && y < SEA + 2) return if ((x * 7 + y * 3) % 11 == 0) YELLOW else GREEN
        // Its light.
        if (x < 65 && x > 44 && abs(y - 18) * 5 <= 65 - x && (x + y) % 2 == 0) return YELLOW
        // A boat.
        if (y in 47..50 && x in 45 + (y - 47)..59 - (y - 47)) return RED
        if (x == 52 && y in 31..46) return WHITE
        if (y in 32..45 && x in 53..53 + (y - 32) / 2) return WHITE
        if (y in 34..45 && x in 51 - (y - 34) / 2..51) return CYAN
        if (y >= SEA) return if ((x + y * 3 + (y - SEA) / 3 * 5) % 13 < 2) CYAN else BLUE
        // The moon, and some stars.
        if (hypot(x - 36f, (y - 13) * .6f) < 4.4f && hypot(x - 38f, (y - 12) * .6f) > 3.6f) return YELLOW
        return if (y < 40 && Random((y * ACROSS + x) * 7919L).nextInt(95) == 0) WHITE else null
    }
    private const val RED = 0xFFFF0000
    private const val GREEN = 0xFF00FF00
    private const val YELLOW = 0xFFFFFF00
    private const val BLUE = 0xFF0000FF
    private const val CYAN = 0xFF00FFFF
    private const val WHITE = 0xFFFFFFFF

    /** Made already, for as long as the pictures they're of are about. */
    private val pieces = Collections.synchronizedMap(WeakHashMap<Bitmap, Bitmap>())

    /** Worker thread: a picture that's about to go up, so that there's nothing to do when it does. */
    fun ahead(picture: Bitmap) { if (Kit.skin.blocks) blocks(picture) }

    /**
     * [picture] in blocks of the same eight colours. It's made as light, as dark and as bright as it will go first: there's no such thing as
     * a brownish grey here, and most photographs are mainly that.
     */
    fun blocks(picture: Bitmap): Bitmap = pieces.getOrPut(picture) {
        var from = picture
        // By halves: straight there would only look at one dot in twelve.
        while (from.width >= FINE_W * 4) from = Bitmap.createScaledBitmap(from, from.width / 2, from.height / 2, true)
        from = Bitmap.createScaledBitmap(from, FINE_W, FINE_H, true)
        if (from.config == Bitmap.Config.HARDWARE) from = from.copy(Bitmap.Config.ARGB_8888, false)
        val pixels = IntArray(FINE_W * FINE_H)
        from.getPixels(pixels, 0, FINE_W, 0, 0, FINE_W, FINE_H)
        fun light(p: Int) = Color.red(p) * .3f + Color.green(p) * .59f + Color.blue(p) * .11f
        val lights = FloatArray(pixels.size) { light(pixels[it]) }.apply { sort() }
        val low = lights[pixels.size / 25]
        val much = 255f / maxOf(60f, lights[pixels.size - 1 - pixels.size / 25] - low)
        for (i in pixels.indices) {
            val p = pixels[i]
            val grey = (light(p) - low) * much
            // Between two colours, more or fewer blocks of each.
            val edge = 128f + (BAYER[i / FINE_W % 4 * 4 + i % FINE_W % 4] - 7.5f) * 9f
            fun one(v: Int) = if (grey + ((v - low) * much - grey) * 1.7f > edge) 255 else 0
            pixels[i] = Color.rgb(one(Color.red(p)), one(Color.green(p)), one(Color.blue(p)))
        }
        Bitmap.createBitmap(pixels, FINE_W, FINE_H, Bitmap.Config.ARGB_8888)
    }
    private const val FINE_W = 160
    private const val FINE_H = 90
    private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
}
