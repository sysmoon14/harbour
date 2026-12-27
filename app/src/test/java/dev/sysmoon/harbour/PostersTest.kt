package dev.sysmoon.harbour

import android.graphics.Bitmap
import android.os.Looper
import dev.sysmoon.harbour.core.Part
import dev.sysmoon.harbour.play.Frames
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore

/** How the player's faces and posters get here, from somewhere that only answers when it's told to. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30])
class PostersTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val png = ByteArrayOutputStream().also { Bitmap.createBitmap(34, 51, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    private val asked = CopyOnWriteArrayList<String>()
    private val leave = Semaphore(0)
    private val film = Semaphore(0)
    private val web = StandIn { x ->
        asked += (if (x.method == "GET") "" else x.method + " ") + x.path
        if (x.path.startsWith("/film")) film.acquire() else if (x.method == "GET") leave.acquire()
        if (x.path == "/gone") Answer(404) else Answer(200, file = png)
    }
    private val dir = File(RuntimeEnvironment.getApplication().cacheDir, "posters-${System.nanoTime()}")
    private val frames = Frames(dir) {}
    private var over = false

    @After fun stop() { film.release(99); leave.release(99); if (!over) frames.close(); web.close(); dir.deleteRecursively() }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(20)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("Never happened: $what. $asked")
    }
    /** As a row is drawn: from the right, and then the highlighted one. */
    private fun draw(vararg names: String) = names.map { frames.at("${web.url}/$it") }

    @Test fun `posters come a few at a time, the highlighted one first and then from the left`() {
        draw("e", "d", "c", "b", "a"); draw("e", "d", "c", "b", "a")
        until("as many as there are hands") { asked.size == Frames.HANDS }
        assertEquals(setOf("/a", "/b", "/c"), asked.toSet())
        leave.release(1); until("the next") { asked.size == 4 }; assertEquals("/d", asked[3])
        leave.release(9); until("all of them, once each") { draw("e", "d", "c", "b", "a").all { it != null } }; assertEquals(5, asked.size)
    }

    @Test fun `whoever is being looked at now comes before what's left of the last one`() {
        draw("e", "d", "c", "b", "a"); until("the first few") { asked.size == 3 }
        draw("z", "y"); looper.idle()
        leave.release(1); until("one") { asked.size == 4 }; leave.release(1); until("another") { asked.size == 5 }
        assertEquals(listOf("/y", "/z"), asked.drop(3))
        leave.release(9); until("the others after all") { asked.size == 7 }
    }

    @Test fun `a slow picture of the film doesn't hold them up`() {
        assertNull(frames.of(Part("One", 0.0, 60.0, "${web.url}/film/1.jpg"))); until("the film's") { "/film/1.jpg" in asked }
        leave.release(1); draw("a"); until("a poster") { draw("a")[0] != null }
        film.release(1); until("the film's, in its own time") { frames.of(Part("One", 0.0, 60.0, "${web.url}/film/1.jpg")) != null }
    }

    @Test fun `a face that's wanted twice at once is fetched once`() {
        var file: File? = null
        draw("a"); until("the first") { asked.size == 1 }
        frames.file("${web.url}/a") { file = it }; Thread.sleep(150); leave.release(9)
        until("both") { draw("a")[0] != null && file != null }
        assertEquals(1, asked.size); assertEquals(png.size.toLong(), file!!.length())
    }

    @Test fun `there's a way to the posters before they're wanted, but not found over and over`() {
        repeat(3) { frames.near("${web.url}/t/p") }; until("a knock") { asked.isNotEmpty() }
        looper.idleFor(Duration.ofSeconds(61)); frames.near("${web.url}/t/p"); until("another, once that may have closed") { asked.size == 2 }
        assertTrue(asked.all { it == "HEAD /t/p" })
    }

    @Test fun `one that isn't there is only asked for once, and nothing is asked for once it's all over`() {
        leave.release(9); draw("gone"); until("no") { frames.missing("${web.url}/gone") }; draw("gone"); looper.idle(); assertEquals(1, asked.size)
        draw("a"); frames.close(); over = true; looper.idle(); assertNull(draw("b")[0]); frames.near("${web.url}/t/p"); looper.idle(); Thread.sleep(100)
        assertEquals(listOf("/gone"), asked.toList())
    }
}
