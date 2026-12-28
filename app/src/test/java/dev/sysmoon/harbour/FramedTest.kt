package dev.sysmoon.harbour

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.widget.FrameLayout
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.bg.Framed
import dev.sysmoon.harbour.bg.Sheet
import dev.sysmoon.harbour.core.Drift
import dev.sysmoon.harbour.core.Frame
import dev.sysmoon.harbour.core.Scene
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Rest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration

/** Your upright photos: in a frame at one side, with the clock at the other, and crossing over. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-mdpi")
class FramedTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var behind: Backdrop
    private lateinit var rest: Rest
    private lateinit var root: FrameLayout

    /** Photos to look at, if there are any: HARBOUR_PHOTOS is a folder of them. */
    private val samples = System.getenv("HARBOUR_PHOTOS")?.let(::File)

    @Before fun open() {
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        Kit.load(a)
        behind = Backdrop(a); rest = Rest(a)
        root = FrameLayout(a).apply { addView(behind); addView(rest) }
        a.setContentView(root, FrameLayout.LayoutParams(1920, 1080)); looper.idle()
        behind.drifting(true)
        rest.time = "19:24"; rest.day = "Wednesday 30 September  \u00b7  -13\u00b0"
    }

    private fun wait(ms: Int) = looper.idleFor(Duration.ofMillis(ms.toLong()))
    private fun seen(all: Boolean = false) = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { (if (all) root else behind).draw(Canvas(it)) }
    private fun flat(colour: Int, w: Int = 690, h: Int = 920) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
    private fun soft(colour: Int) = flat(colour, 96, 54)
    private fun near(a: Int, b: Int) = listOf(Color.red(a) - Color.red(b), Color.green(a) - Color.green(b), Color.blue(a) - Color.blue(b)).all { it in -6..6 }
    private fun put(colour: Int, back: Int, left: Boolean, ms: Int = Backdrop.SLOW, drift: Drift? = null) {
        val f = Framed(flat(colour), 1f).on(left)
        behind.show(soft(back), null, ms = ms, drift = drift, framed = f) { rest.show(scene("Halifax, Canada"), f.frame, left, it) }
    }
    private fun scene(title: String) = Scene("immich:1", SceneKind.OWN, title, "", "2023-08-14")
    private fun save(b: Bitmap, name: String) { File("build/screens").mkdirs(); File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    @Test fun `one floats in from its edge as the last leaves by the other`() {
        put(Color.RED, Color.DKGRAY, left = false)
        var b = seen()
        assertEquals("the first is just there", Color.RED, b.getPixel(1479, 520)); assertEquals(Color.DKGRAY, b.getPixel(441, 520))
        assertFalse("round corners", near(Color.RED, b.getPixel(1136, 62))); assertEquals(Color.RED, b.getPixel(1136, 100))
        wait(5_000)
        put(Color.GREEN, Color.BLUE, left = true)
        assertTrue("both start where they were", seen().let { near(it.getPixel(1479, 520), Color.RED) && !near(it.getPixel(441, 520), Color.GREEN) })
        wait(700); b = seen()
        assertEquals("on its way out", Color.RED, b.getPixel(1880, 520)); assertFalse(near(b.getPixel(1150, 520), Color.RED))
        assertEquals("and the other in", Color.GREEN, b.getPixel(40, 520)); assertFalse(near(b.getPixel(770, 520), Color.GREEN))
        wait(Sheet.SLIDE - 700); b = seen(); wait(100)
        assertEquals(Color.GREEN, b.getPixel(441, 520)); assertEquals("nothing of the old one is left", Color.BLUE, b.getPixel(1910, 520)); assertEquals(Color.BLUE, b.getPixel(1479, 520))
        assertTrue("and nothing moves any more", seen().sameAs(b))
    }

    @Test fun `asked for before the last has arrived, the next waits its turn`() {
        put(Color.RED, Color.DKGRAY, left = false)
        put(Color.GREEN, Color.BLUE, left = true, ms = 450); wait(100)
        put(Color.YELLOW, Color.CYAN, left = false, ms = 450); put(Color.WHITE, Color.MAGENTA, left = false, ms = 450)
        seen(); wait(400); seen(); wait(20); seen(); wait(Sheet.QUICK); seen(); wait(20)
        val b = seen()
        assertEquals("the last one asked for", Color.WHITE, b.getPixel(1479, 520)); assertEquals(Color.MAGENTA, b.getPixel(441, 520))
    }

    @Test fun `it moves inside its frame, which stays where it is`() {
        val photo = Bitmap.createBitmap(690, 920, Bitmap.Config.ARGB_8888).also { b -> b.setPixels(IntArray(690 * 920) { Color.rgb(200, it % 690 / 3, 0) }, 0, 690, 0, 0, 690, 920) }
        val drift = Drift(android.os.SystemClock.uptimeMillis(), 20_000, .2f, .2f, .3f, inward = true)
        behind.show(soft(Color.BLUE), null, drift = drift, framed = Framed(photo, 1f).on(true))
        val early = seen(); wait(10_000); val late = seen()
        fun wide(b: Bitmap) = Color.green(b.getPixel(780, 520)) - Color.green(b.getPixel(100, 520))
        assertTrue(wide(late) < wide(early) - 10)
        for (b in listOf(early, late)) { assertEquals(200, Color.red(b.getPixel(97, 520))); assertTrue(Color.red(b.getPixel(94, 520)) < 20); assertEquals(200, Color.red(b.getPixel(784, 520))); assertTrue(Color.red(b.getPixel(787, 520)) < 20) }
        assertEquals("what is behind it doesn't", early.getPixel(1500, 300), late.getPixel(1500, 300))
    }

    @Test fun `once the next has faded in, it goes back to drawing half as often as the screen can`() {
        val screen = Canvas(Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888))
        // As the TV does it: 60 times a second, and only if something has asked.
        fun drawn(frames: Int) = (1..frames).count { wait(16); behind.isDirty.also { if (it) behind.draw(screen) } }
        for (colour in listOf(Color.BLUE, Color.DKGRAY, Color.RED)) {
            behind.show(soft(colour), null, drift = Drift(android.os.SystemClock.uptimeMillis(), 22_000, .05f, .2f, .3f, inward = true))
            drawn(120)
            val n = drawn(200)
            assertTrue("still moving, but drawn $n times in 200", n in 90..105)
        }
    }

    @Test fun `waking puts it away at once, even half way across`() {
        put(Color.RED, Color.DKGRAY, left = false); wait(3_000)
        put(Color.GREEN, Color.BLUE, left = true); wait(600); seen()
        behind.drifting(false); seen(); wait(200); seen()
        val b = seen()
        for (x in 0 until 1920 step 20) assertTrue("nothing left at $x", b.getPixel(x, 520).let { !near(it, Color.RED) && !near(it, Color.GREEN) })
    }

    private fun speed(scale: Float) = ReflectionHelpers.callStaticMethod<Unit>(android.animation.ValueAnimator::class.java, "setDurationScale", ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale))

    @Test fun `with animations turned off nothing crosses the screen`() {
        put(Color.RED, Color.DKGRAY, left = false); seen()
        val was = android.animation.ValueAnimator.areAnimatorsEnabled()
        speed(0f)
        try {
            assertTrue(was); assertFalse(android.animation.ValueAnimator.areAnimatorsEnabled())
            put(Color.GREEN, Color.BLUE, left = true); wait(300)
            val b = seen()
            assertFalse("fading where it is", near(b.getPixel(1810, 520), Color.BLUE)); assertFalse(near(b.getPixel(110, 520), Color.BLUE))
            wait(700); seen(); assertEquals(Color.GREEN, seen().getPixel(441, 520)); assertEquals(Color.BLUE, seen().getPixel(1479, 520))
        } finally { speed(1f) }
    }

    @Test fun `the clock is never over the photo, whatever its shape and the day`() {
        fun drawn() = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { rest.draw(Canvas(it)) }
        fun columns(ok: (Int, Int) -> Boolean) = (0 until 1920).filter { x -> (700 until 1080 step 2).any { y -> ok(x, y) } }
        val long = scene("Llanfairpwllgwyngyll, Isle of Anglesey, United Kingdom, and then quite a lot more after that")
        for ((w, h) in listOf(690f to 920f, 920f to 920f, 920f to 773f, 425f to 920f)) for (left in listOf(true, false)) repeat(5) {
            val f = Frame(w, h, left)
            // Five in all, for each of the places it moves between.
            rest.show(Scene("immich:2", SceneKind.OWN, "", ""), f, left); val bare = drawn()
            repeat(5) { rest.show(long, f, left) }; val full = drawn()
            val clock = columns { x, y -> Color.red(bare.getPixel(x, y)) > 150 }
            val words = columns { x, y -> bare.getPixel(x, y) != full.getPixel(x, y) }
            val at = "clock ${clock.first()} to ${clock.last()}, words ${words.first()} to ${words.last()}, photo from ${f.x}"
            assertTrue(at, if (left) clock.first() > f.x + w + 40 && clock.last() <= 1826 else clock.last() < f.x - 40 && clock.first() >= 90)
            assertTrue(at, words.first() > 40 && words.last() < 1880)
            assertTrue(at, if (left) words.last() + 30 < clock.first() else words.first() - 30 > clock.last())
        }
    }

    @Test fun `an aerial that has ended is no longer playing, so the next photo gets its own words`() {
        val after = ArrayList<Boolean>()
        behind.play(File("none.mp4")) { after += behind.playing }
        val player = Backdrop::class.java.getDeclaredField("player").apply { isAccessible = true }.get(behind)
        ReflectionHelpers.setField(player, "showing", true); assertTrue(behind.playing)
        ReflectionHelpers.callInstanceMethod<Unit>(player, "finish", ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, false)); looper.idle()
        assertEquals(false, after.first()); behind.stopAerial()
    }

    /** Pictures of every part of a change, for looking at. */
    @Test fun `a change, step by step`() {
        fun photo(name: String, w: Int, h: Int, a: Int, z: Int): File = samples?.resolve("$name.jpg")?.takeIf { it.exists() } ?: File(Hub.app.cacheDir, "$name.jpg").also { f ->
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(b).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), a, z, Shader.TileMode.CLAMP) })
            f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }
        val all = listOf(photo("boat", 810, 1080, Color.BLUE, Color.YELLOW) to "Halifax, Canada", photo("path", 810, 1080, Color.RED, Color.WHITE) to "Salt marsh",
            photo("fjord", 1920, 1080, Color.GREEN, Color.BLUE) to "Haukeli, Norway", photo("stones", 810, 1080, Color.CYAN, Color.RED) to "Scalea, Italy")
        var left = true
        for ((n, one) in all.withIndex()) {
            val own = Art.own(one.first, 1920, 1080)
            assertEquals(one.second != "Haukeli, Norway", own.framed != null)
            if (own.framed != null) left = !left
            behind.show(own.behind, null, framed = own.framed?.on(left)) { rest.show(scene(one.second), own.framed?.frame, left, it) }
            for (t in listOf(0, 350, 350, 350, 350, 600)) { wait(t); save(seen(true), "framed-$n-${"%04d".format(at + t)}"); at += t }
            at = 0; wait(500)
        }
    }
    private var at = 0
}
