package dev.sysmoon.harbour

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.media.ImageReader
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Sign
import dev.sysmoon.harbour.core.Weather
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.ui.DetailsPage
import dev.sysmoon.harbour.ui.Drawn
import dev.sysmoon.harbour.ui.Headline
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import dev.sysmoon.harbour.ui.Pictures
import dev.sysmoon.harbour.ui.Rail
import dev.sysmoon.harbour.ui.Roam
import dev.sysmoon.harbour.ui.Scrim
import dev.sysmoon.harbour.ui.Shade
import dev.sysmoon.harbour.ui.Tabs
import dev.sysmoon.harbour.ui.TopBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import kotlin.math.abs

/** What a fade costs the graphics chip: nothing is painted that can't be seen, and nothing can be seen that isn't painted. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30, 34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class FadesTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val a: Activity = Robolectric.buildActivity(Activity::class.java).setup().get().also(Kit::load)
    private fun pass(ms: Long) = looper.idleFor(Duration.ofMillis(ms))

    /** Counts what is put on the whole screen in one plain colour. */
    private class Tally(b: Bitmap) : Canvas(b) {
        var plain = 0
        override fun drawColor(color: Int) { plain++; super.drawColor(color) }
    }
    private var plain = 0
    private fun look(v: View): Bitmap = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888).also { b -> Tally(b).let { it.scale(.1f, .1f); v.draw(it); plain = it.plain } }
    private fun picture(colour: Int, clear: Boolean = false) = Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888).apply { eraseColor(colour); setHasAlpha(clear) }
    private fun gaps(b: Bitmap) = (0 until 54).sumOf { y -> (0 until 96).count { Color.alpha(b.getPixel(it, y)) != 255 } }

    @Test fun `there is never a hole in the background, and no paint under a picture that hides it`() {
        val behind = Backdrop(a); a.setContentView(behind, FrameLayout.LayoutParams(960, 540)); looper.idle()
        fun through(what: String, ms: Long, floor: Int? = null) { for (i in 0..ms step 60) { assertEquals("$what, $i ms in", 0, gaps(look(behind))); if (floor != null) assertEquals("$what, $i ms in", floor, plain); pass(60) } }
        through("with nothing yet", 120, floor = 1)
        behind.show(picture(Color.RED), null); assertEquals(0, gaps(look(behind))); pass(20); look(behind); assertEquals(0, plain)
        behind.show(picture(Color.GREEN), null); through("from one picture to another", 960, floor = 0)
        behind.clear(); through("to nothing", 960, floor = 1)
        behind.show(picture(Color.BLUE), null); look(behind); pass(20); look(behind); assertEquals(0, plain)
        behind.show(picture(0x00000000, clear = true), null); through("to one with holes in it", 960); assertEquals("so there's something behind them", 1, plain)
    }

    @Test fun `a TV that calls for four frames where it can show three gets three`() {
        var at = 1_000L; var last = 0L; val drawn = ArrayList<Long>()
        repeat(12) { for (gap in listOf(15L, 15L, 15L, 5L)) { at += gap; if (dev.sysmoon.harbour.ui.Pace.due(at - last)) { last = at; drawn += at } } }
        assertEquals("sixty a second", 36, drawn.size); assertEquals(setOf(15L, 20L), drawn.zipWithNext { a, b -> b - a }.toSet())
        // One that keeps time has all of its own, whatever it goes at, and the same frame twice is still that frame.
        for (gap in listOf(16L, 17L, 20L, 33L, 41L, 0L)) assertTrue("$gap", dev.sysmoon.harbour.ui.Pace.due(gap))
    }

    @Test fun `the shading is kept as a picture while it stays the same`() {
        val scrim = Scrim(a); a.setContentView(scrim, FrameLayout.LayoutParams(960, 540)); looper.idle()
        look(scrim); looper.idle(); assertEquals(View.LAYER_TYPE_HARDWARE, scrim.layerType)
        scrim.to(Shade.DARK, 900); assertEquals("no change", View.LAYER_TYPE_HARDWARE, scrim.layerType)
        val dark = look(scrim)
        scrim.to(Shade.SOFT, 900); assertEquals("not while it changes", View.LAYER_TYPE_NONE, scrim.layerType)
        pass(300); val half = look(scrim); looper.idle(); assertEquals(View.LAYER_TYPE_NONE, scrim.layerType); assertFalse(half.sameAs(dark))
        pass(900); look(scrim); looper.idle(); assertEquals(View.LAYER_TYPE_HARDWARE, scrim.layerType)
        scrim.to(Shade.DARK, 300); pass(400); look(scrim); looper.idle(); assertEquals(View.LAYER_TYPE_HARDWARE, scrim.layerType); assertTrue("just as it was", look(scrim).sameAs(dark))
    }

    private class Shown(var words: Bitmap? = null, var face: Bitmap? = null) : Pictures {
        override fun card(card: Card): Drawn? = null
        override fun lettering(card: Card) = words
        override fun coming(card: Card) = false
        override fun face(profile: Profile) = face
    }

    /** Android draws again whatever is under a layer that changes, so those on the home screen keep to their own part of it, and are cut off at its edge. */
    @Test fun `a layer that keeps to its own part of the screen has room for everything it draws`() {
        val long = Card("a", CardKind.TITLE, "The Extraordinarily Long and Winding Journey of the Lighthouse Keeper's Youngest Daughter", "Silo", "2021 \u00b7 1 h 36 min \u00b7 PG", "OK plays it. Hold OK for more.", progress = .4f, quality = listOf("4K", "Dolby Vision", "Atmos"))
        val short = long.copy(id = "b", title = "Bluey", now = "Bluey gets by", mark = Sign.ASKED)
        val rows = listOf(long, short, long.copy(id = "c", kind = CardKind.CHANNEL, big = "BBC One"), long.copy(id = "d", kind = CardKind.WISH, mark = Sign.WANT), long.copy(id = "e", kind = CardKind.INPUT))
        fun part(what: String, layer: Layer, part: IntRange) {
            layer.dress()
            a.setContentView(layer, FrameLayout.LayoutParams(1920, 1080)); looper.idle()
            val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
            // The first look sets things moving, and the last is of where they end up. Nothing is cut off here, so it all shows.
            repeat(3) { b.eraseColor(0); layer.draw(Canvas(b).apply { translate(0f, layer.top.toFloat()) }); pass(500) }
            assertEquals("$what takes up no more of the screen than it needs", part, layer.top..layer.bottom)
            val line = IntArray(1920)
            val inked = (0 until 1080).filter { y -> b.getPixels(line, 0, 1920, 0, y, 1920, 1); line.any { it != 0 } }
            assertTrue("$what draws something", inked.isNotEmpty())
            assertTrue("$what draws from ${inked.first()} to ${inked.last()}, and has $part", inked.first() > layer.top && (inked.last() < layer.bottom - 1 || layer.bottom == 1080))
        }
        try {
            for (young in listOf(false, true)) {
                Kit.dress(young)
                val who = if (young) "a child's " else "the "
                for (at in 0..TopBar.ROOM) part("${who}top bar", TopBar(a, Shown()).apply { room = "Living room"; profile = Profile("p", "Ana Lee", false); day = "Wednesday 30 September"; time = "20:08"; weather = Weather("sun", "17\u00b0 Sunny"); news = true; focused = at }, 0..240)
                for (words in listOf(null, Bitmap.createBitmap(640, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) })) for (card in listOf(long, short, long.copy(id = "m", kind = CardKind.MATCH, source = "Premier League")))
                    part("${who}headline", Headline(a, Shown(words)).apply { show(card); silent = true }, 200..700)
                for (hot in listOf(true, false)) for (tab in 0..2) part("${who}tabs", Tabs(a, listOf("Carry on", "Live TV", "Library")).apply { show(tab, hot) }, 660..770)
                for (at in rows.indices) part("${who}row", Rail(a, Shown()).apply { show(rows, "Recently added", at, hot = true, jump = true) }, 690..1080)
            }
        } finally { Kit.dress(false) }
    }

    @Test fun `one title fades into the next, and one that only changes doesn't`() {
        val one = Card("a", CardKind.TITLE, "One", "Silo", "2021", "OK plays it"); val two = one.copy(id = "b", title = "Another")
        val words = Headline(a, Shown()).apply { layout(0, 200, 1920, 700); show(one) }
        fun now() = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { words.draw(Canvas(it).apply { translate(0f, 200f) }) }
        val first = now()
        pass(1000); assertTrue("the first is there at once", now().sameAs(first))
        words.show(two)
        assertTrue("nothing jumps", now().sameAs(first))
        pass(100); val half = now()
        pass(1000); val last = now()
        assertFalse(half.sameAs(first)); assertFalse(half.sameAs(last)); assertFalse(last.sameAs(first))
        fun ink(b: Bitmap) = (400 until 660 step 2).sumOf { y -> (96 until 900 step 2).sumOf { x -> Color.alpha(b.getPixel(x, y)).toLong() } }
        assertTrue("both are there on the way, and neither is all there", ink(half) in minOf(ink(first), ink(last)) / 3..ink(first) + ink(last))
        assertTrue("it ends as it would have been drawn", Headline(a, Shown()).apply { layout(0, 200, 1920, 700); show(two) }.let { h -> Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { h.draw(Canvas(it).apply { translate(0f, 200f) }) } }.sameAs(last))
        words.show(two.copy(meta = "2022")); val changed = now()
        assertFalse(changed.sameAs(last)); pass(100); assertTrue("it's the same one", now().sameAs(changed))
    }

    @Test fun `going down a grid lights up where it was and where it is, and none between`() {
        val spot = Roam(View(a), 130)
        fun lit() = (0 until 15).filter { spot.lift(it) > 0f }
        spot.snap(3, 0); spot.to(8, 1); assertTrue(8 in lit())
        repeat(20) { spot.step(); assertTrue("${lit()}", setOf(3, 8).containsAll(lit())); pass(10) }
        spot.step(); assertEquals(listOf(8), lit())
        spot.to(9, 1); spot.step(); pass(60); spot.step()
        assertEquals("along a row it slides", listOf(8, 9), lit())
        pass(200); spot.step(); assertEquals(listOf(9), lit()); assertEquals(1f, spot.lift(9))
        // Back up before it has settled.
        spot.to(14, 2); spot.step(); pass(30); spot.step(); spot.to(9, 1); spot.step(); assertEquals(listOf(9, 14), lit())
    }

    @Test fun `the top of the screen is drawn again for a face that has come, and not otherwise`() {
        val shown = Shown()
        val top = TopBar(a, shown).apply { profile = Profile("p", "Ana Lee", false, "upload:a", "http://x/a.png") }
        a.setContentView(top, FrameLayout.LayoutParams(1920, 1080)); looper.idle()
        fun again(): Boolean { look(top); shadowOf(top).clearWasInvalidated(); top.look(); return shadowOf(top).wasInvalidated() }
        assertTrue("it hasn't come yet, so it's worth another look", again())
        shown.face = picture(Color.RED)
        assertFalse("it has", again())
        top.profile = Profile("q", "Nell", false); assertFalse("someone who hasn't got one", again())
    }

    /** By way of the code a TV draws with. There is no graphics chip here to keep anything, so this is about how it looks, and not how quick it is. */
    @Test @Config(sdk = [34]) fun `the picture behind a film's page looks the same kept as it does drawn`() {
        val page = DetailsPage(a, Shown(), { null }, { false }); a.setContentView(page, FrameLayout.LayoutParams(1920, 1080)); looper.idle()
        val art = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED); Canvas(this).drawCircle(900f, 200f, 150f, Kit.fill(Color.WHITE)) }
        page.open(Card("a", CardKind.TITLE, "The Lantern", "Silo", "2021"), art)
        fun drawn() = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { page.draw(Canvas(it)) }
        repeat(4) { drawn(); pass(400) }
        val node = RenderNode("root").apply { setPosition(0, 0, 1920, 1080) }
        ImageReader.newInstance(1920, 1080, PixelFormat.RGBA_8888, 2).use { screen ->
            val chip = HardwareRenderer().apply { setSurface(screen.surface); setContentRoot(node) }
            fun shown(): Bitmap {
                try { page.draw(node.beginRecording()) } finally { node.endRecording() }
                assertEquals(HardwareRenderer.SYNC_OK, chip.createRenderRequest().setWaitForPresent(true).syncAndDraw())
                return screen.acquireNextImage().use { i -> Bitmap.createBitmap(i.planes[0].rowStride / 4, 1080, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(i.planes[0].buffer) } }
            }
            fun kept() = (DetailsPage::class.java.getDeclaredField("kept").apply { isAccessible = true }.get(page) as RenderNode).hasDisplayList()
            fun apart(x: Bitmap, y: Bitmap) = (0 until 1080 step 9).maxOf { v -> (0 until 1920 step 7).maxOf { u -> val p = x.getPixel(u, v); val q = y.getPixel(u, v); maxOf(abs(Color.red(p) - Color.red(q)), abs(Color.green(p) - Color.green(q)), abs(Color.blue(p) - Color.blue(q))) } }
            assertTrue(apart(drawn(), shown()) <= 2); assertTrue(kept())
            // Another picture of it has come, and nothing was drawn while it did. Then they've gone.
            page.picture(page.now!!, art.copy(Bitmap.Config.ARGB_8888, true).apply { eraseColor(Color.BLUE) })
            pass(2_000); assertTrue(apart(drawn(), shown()) <= 2); assertTrue("it's the new one", Color.blue(shown().getPixel(1800, 300)) > 200)
            page.close(); shown(); pass(400); shown(); assertFalse("nothing is kept for a page that's closed", kept())
            assertNull("nor is its picture", DetailsPage::class.java.getDeclaredField("holds").apply { isAccessible = true }.get(page))
            chip.destroy()
        }
    }
}
