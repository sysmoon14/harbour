package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class BackgroundTest {
    private fun scene(n: Int, kind: SceneKind = SceneKind.PHOTO) = Scene("https://example.org/$n", kind, "Scene $n", "Someone")

    @Test fun `a press shuts the gate at once and it opens after the quiet time`() {
        val now = AtomicLong(10_000)
        val gate = QuietGate(2_500) { now.get() }
        assertFalse(gate.isQuiet())
        gate.hold("home")
        assertTrue(gate.isQuiet())
        gate.onInput()
        assertFalse(gate.isQuiet())
        now.addAndGet(2_499); assertFalse(gate.isQuiet())
        now.addAndGet(1); assertTrue(gate.isQuiet())
    }

    @Test fun `the nightly job finishing does not shut the gate on the home screen`() {
        val gate = QuietGate(0) { 1L }
        gate.hold("night"); gate.hold("home"); gate.release("night")
        assertTrue(gate.isQuiet())
        gate.release("home")
        assertFalse(gate.isQuiet())
    }

    @Test(timeout = 5_000) fun `a waiting download starts when quiet and stops when cancelled`() {
        val gate = QuietGate(60) { System.nanoTime() / 1_000_000 }
        gate.hold("home")
        gate.onInput()
        val t = System.nanoTime()
        assertTrue(gate.awaitQuiet())
        assertTrue((System.nanoTime() - t) / 1_000_000 >= 50)
        gate.release("home")
        val stop = AtomicBoolean()
        Thread { Thread.sleep(80); stop.set(true); gate.release("home") }.start()
        assertFalse(gate.awaitQuiet(stop::get))
    }

    @Test fun `every background shows once before any repeats, and never twice running`() {
        val rotation = Rotation(Random(3))
        val ready = (1..7).map(::scene)
        var last: Scene? = null
        repeat(40) {
            val round = List(7) { rotation.next(ready, SceneKind.PHOTO)!!.also { s -> assertNotEquals(last, s); last = s } }
            assertEquals(7, round.toSet().size)
        }
    }

    @Test fun `rotation survives being asked from several threads at once`() {
        val ready = List(12) { scene(it) } + List(5) { scene(100 + it, SceneKind.AERIAL) }
        val rotation = Rotation(Random(1))
        val trouble = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        List(4) { n -> Thread { try { repeat(20_000) { rotation.next(ready, if (n == 0) SceneKind.AERIAL else SceneKind.PHOTO)!! } } catch (e: Throwable) { trouble += e } }.apply { start() } }.forEach { it.join() }
        assertEquals(emptyList<Throwable>(), trouble)
    }

    @Test fun `rotation copes with backgrounds coming and going`() {
        val rotation = Rotation(Random(1))
        val clip = scene(9, SceneKind.AERIAL)
        assertNull(rotation.next(emptyList(), null))
        assertNull(rotation.next(listOf(scene(1)), SceneKind.AERIAL))
        repeat(3) { assertEquals(clip, rotation.next(listOf(scene(1), clip), SceneKind.AERIAL)) }
        repeat(20) { assertTrue(rotation.next(listOf(scene(2), scene(3)), SceneKind.PHOTO)!! in listOf(scene(2), scene(3))) }
    }

    @Test fun `the store drops its oldest first and never the one on screen`() {
        val kept = listOf(Kept("a", 100, 1), Kept("b", 100, 2), Kept("c", 100, 3))
        assertEquals(emptyList<Kept>(), Shelf.evict(kept, 300, null))
        assertEquals(listOf("a"), Shelf.evict(kept, 250, null).map { it.key })
        assertEquals(listOf("b"), Shelf.evict(kept, 250, "a").map { it.key })
        assertEquals(listOf("b", "c"), Shelf.evict(kept, 50, "a").map { it.key })
        assertEquals(Shelf.MAX_BYTES, Shelf.budget(60L shl 30, 0))
        assertEquals(100L shl 20, Shelf.budget(900L shl 20, 100L shl 20))
    }

    @Test fun `aerials are switched off only when they keep slowing the menus`() {
        val smooth = AerialGuard(16.7f)
        assertFalse((1..2_000).any { smooth.frame(if (it % 20 == 0) 40f else 9f, true, true) })
        val idle = AerialGuard(16.7f)
        assertFalse((1..2_000).any { idle.frame(60f, true, navigating = false) || idle.frame(60f, aerialPlaying = false, navigating = true) })
        val slow = AerialGuard(16.7f)
        val at = (1..2_000).first { slow.frame(if (it % 5 == 0) 40f else 9f, true, true) }
        assertEquals(2 * AerialGuard.WINDOW, at)
        assertTrue(slow.tooSlow)
    }

    @Test fun `percentiles`() {
        val t = Timings(100)
        assertEquals(0f, t.percentile(95))
        (1..250).forEach { t.add(it.toFloat()) }
        assertEquals(250, t.total)
        assertEquals(201f, t.percentile(50), 1f)
        assertEquals(245f, t.percentile(95), 1f)
    }

    @Test fun `commons pictures keep their credit and skip unsuitable ones`() {
        fun page(id: Int, w: Int, h: Int, mime: String = "image/jpeg") = """"$id":{"title":"File:Lake $id.jpg","imageinfo":[{"width":$w,"height":$h,"mime":"$mime","thumburl":"https://upload.wikimedia.org/$id.jpg",
            "extmetadata":{"Artist":{"value":"<a href=\"//x\">Ana &amp; Bo</a>"},"LicenseShortName":{"value":"CC BY-SA 4.0"}}}]}"""
        val found = Commons.parse("""{"query":{"pages":{${page(1, 6000, 4000)},${page(2, 4000, 6000)},${page(3, 9000, 2000)},${page(4, 1200, 800)},${page(5, 6000, 4000, "image/tiff")},${page(6, 8000, 4000)}}}}""")
        assertEquals(1, found.size)
        assertEquals("Lake 1", found[0].title)
        assertEquals("Ana & Bo, CC BY-SA 4.0, Wikimedia Commons", found[0].credit)
        assertEquals(found, Scene.list(Scene.json(found)))
        assertTrue(Commons.parse("{}").isEmpty())
    }

    @Test fun `aerial lists`() {
        val found = Aerials.parse("""{"assets":[{"title":"Reine","accessibilityLabel":"Norway","url-1080-H264":"https://x/r.mov"},{"title":"No file"}]}""", "Robin")
        assertEquals(listOf("Reine, Norway"), found.map { it.title })
        assertTrue(found[0].key.endsWith(".mp4"))
    }
}
