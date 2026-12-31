package dev.sysmoon.harbour

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.bg.Director
import dev.sysmoon.harbour.bg.Live
import dev.sysmoon.harbour.bg.Scenery
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.SiloFacts
import dev.sysmoon.harbour.ui.Curtain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** The picture behind the menus is the highlighted film's, or nobody's, and there's one to open that film with. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class BehindTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var a: Activity
    private lateinit var view: Backdrop
    private lateinit var director: Director
    private val scenery get() = Director::class.java.getDeclaredField("scenery").apply { isAccessible = true }.get(director) as Scenery
    private val up get() = Director::class.java.getDeclaredField("up").apply { isAccessible = true }.get(director) as String?

    private fun film(id: String) = Card("silo:$id", CardKind.TITLE, id, "Silo", art = "http://127.0.0.1:9/$id.jpg?w=400", target = id, silo = SiloFacts(id, "movie"))

    @Before fun start() {
        dev.sysmoon.harbour.ui.Glass.behind(null)
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").commit()
        Live.on = false
        File(Hub.app.cacheDir, "behind").deleteRecursively()
        File(Hub.app.cacheDir, "art").deleteRecursively()
        a = Robolectric.buildActivity(Activity::class.java).setup().get()
        dev.sysmoon.harbour.ui.Kit.load(a)
        view = Backdrop(a)
        a.setContentView(view)
        looper.idle()
        director = Director(view, Hub.backdrops, Hub.gate) { _, _, _, _ -> }
        director.follow = true
        // Nothing is fetched while the gate is shut, as it would be for as long as somebody goes on pressing things.
        Hub.gate.release("home")
        director.start()
        settled()
    }

    @After fun stop() { director.stop(); looper.idle(); Hub.prefs.edit().clear().commit() }

    private fun paint(to: File, colour: Int, w: Int = 1920, h: Int = 1080): File {
        to.parentFile!!.mkdirs()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
        to.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return to
    }
    private fun have(card: Card, colour: Int) = paint(scenery.kept(scenery.key(card)!!), colour)
    private fun pass(ms: Long) = repeat((ms / 100).toInt()) { looper.idleFor(Duration.ofMillis(100)); frame() }
    /** Fades only get anywhere as they're drawn. */
    private fun frame() = view.draw(Canvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)))
    /** Whatever has been asked of the workers is done, and taken in. */
    private fun settled() = repeat(3) { Hub.scene.submit {}.get(); Hub.io.submit {}.get(); looper.idle() }
    private fun until(what: String, ok: () -> Boolean) {
        repeat(300) { pass(100); settled(); if (ok()) return; Thread.sleep(5) }
        throw AssertionError("Never happened: $what")
    }
    private fun on(card: Card) = director.about(card, emptyList())

    @Test fun `the last film's picture doesn't stay behind one that has none yet`() {
        val (one, two) = film("one") to film("two")
        have(one, 0xFF803020.toInt())
        on(one); until("the first one's") { up == scenery.key(one) }
        on(two); pass(2_000); settled()
        assertEquals("it has a moment to be found", scenery.key(one), up)
        until("it goes") { up == null }
        pass(2_000); assertNull("and nothing of it is left", view.picture)
        // Found after all.
        have(two, 0xFF204080.toInt()); scenery.landed(scenery.key(two)!!)
        until("its own") { up == scenery.key(two) }
        pass(10_000); assertEquals("which stays", scenery.key(two), up)
    }

    @Test fun `one that's found once the menus have dimmed goes up all the same`() {
        val (one, two) = film("one") to film("two")
        have(one, 0xFF803020.toInt())
        on(one); until("the first one's") { up == scenery.key(one) }
        on(two); pass(1_000); director.aside(true)
        have(two, 0xFF204080.toInt()); scenery.landed(scenery.key(two)!!)
        until("its own") { up == scenery.key(two) }
    }

    @Test fun `a picture waiting for a fade isn't put up over a newer one`() {
        val all = List(4) { Bitmap.createBitmap(16, 9, Bitmap.Config.RGB_565) }
        view.show(all[0], null, ms = 400); pass(500)
        view.show(all[1], null, ms = 400); frame()
        view.show(all[2], null, ms = 400)
        assertSame("the one on its way counts", all[2], view.picture)
        // The fade ends, and before the one that waited has gone up there's another.
        android.os.SystemClock.setCurrentTimeMillis(android.os.SystemClock.uptimeMillis() + 500); frame()
        view.show(all[3], null, ms = 400)
        pass(2_000)
        assertSame(all[3], view.picture)
    }

    @Test fun `nothing chosen for a film yet, so it opens with what its page or its card had`() {
        val (one, two) = film("one") to film("two")
        have(one, 0xFF803020.toInt())
        on(one); until("the first one's") { up == scenery.key(one) }
        val (none, ready) = director.behind(two)
        assertNull("not somebody else's film", ready)
        assertTrue(none.none(File::exists))
        val card = paint(Hub.art.kept(two.art)[1], 0xFF20A040.toInt(), 400, 225)
        assertEquals(card, director.behind(two).first.first(File::exists))
        val page = paint(Hub.art.kept("http://127.0.0.1:9/back.jpg?w=1280")[0], 0xFF2040A0.toInt(), 1280, 720)
        assertEquals("the sharper first", page, director.behind(two, "http://127.0.0.1:9/back.jpg?w=1280").first.first(File::exists))
        assertNotNull("and its own when it's up", director.behind(one).second)
    }

    @Test fun `a poster isn't stretched over the loading screen`() {
        val dir = File(Hub.app.cacheDir, "curtain")
        val tall = paint(File(dir, "tall.jpg"), 0xFFFF0000.toInt(), 400, 600)
        val wide = paint(File(dir, "wide.jpg"), 0xFF00FF00.toInt(), 400, 225)
        val curtain = Curtain(a)
        curtain.show(listOf(tall, wide), solid = true)
        repeat(200) { looper.idle(); if (!curtain.settled) Thread.sleep(10) }
        val b = Curtain::class.java.getDeclaredField("picture").apply { isAccessible = true }.get(curtain) as Bitmap
        val c = b.copy(Bitmap.Config.ARGB_8888, false).getPixel(5, 5)
        assertTrue("green", (c shr 8 and 255) > 200 && (c shr 16 and 255) < 60)
    }
}
