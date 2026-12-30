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

    @Test fun `nothing comes round again before nearly all the rest, even after a restart`() {
        val file = java.io.File.createTempFile("seen", null).apply { delete() }
        val ready = (1..100).map(::scene)
        var rotation = Rotation(Random(3), file)
        val order = ArrayList<Scene>()
        repeat(1_000) {
            // Every few minutes the screensaver goes away, and now and then the TV is turned off.
            if (it % 37 == 36) rotation = Rotation(Random(it.toLong()), file)
            order += rotation.next(ready, SceneKind.PHOTO)!!
        }
        assertEquals("each of them once first", 100, order.take(100).toSet().size)
        for (n in order.indices) { val again = order.subList(n + 1, order.size).indexOf(order[n]); assertTrue("back after $again", again == -1 || again >= 90) }
        assertNotEquals("in another order", order.subList(0, 100), order.subList(100, 200))
        assertTrue("a new one is next", rotation.next(ready + scene(500), SceneKind.PHOTO) == scene(500))
        val seen = rotation.seen(); assertEquals(101, seen.size); assertEquals(100, seen[scene(500).key])
        assertEquals(seen, Rotation(Random(1), file).seen())
        rotation.forget(SceneKind.OWN); assertEquals(101, rotation.seen().size)
        rotation.forget(SceneKind.PHOTO); assertEquals(emptyMap<String, Int>(), Rotation(Random(1), file).seen())
        // Written to at every photo for months, it must not grow for ever.
        file.writeText((1..40_000).joinToString("") { "${it % 12_000}.img\n" }); assertEquals(10_000, Rotation(Random(1), file).seen().size); assertEquals(10_000, file.readLines().size)
        val few = Rotation(Random(5)); var last: Scene? = null
        repeat(40) { few.next(ready.take(3), null)!!.let { s -> assertNotEquals(last, s); last = s } }
        file.delete()
    }

    @Test fun `too many photos, or too little space, and the unwanted go first`() {
        val kept = listOf(Kept("a", 100, 1), Kept("b", 100, 2), Kept("c", 100, 3))
        assertEquals(emptyList<Kept>(), Shelf.trim(kept, 3, 300, emptySet()))
        assertEquals(listOf("c"), Shelf.trim(kept, 2, 300, setOf("a", "b")).map { it.key })
        assertEquals(listOf("c", "a"), Shelf.trim(kept, 3, 100, setOf("a", "b")).map { it.key })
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

    @Test fun `flipping back finds what was there, and past the end finds something new`() {
        var n = 0
        val trail = Trail<Int>(4)
        fun go(by: Int, gone: Int = -1) = trail.step(by, { it != gone }) { ++n }
        assertEquals(1, go(1)); assertEquals(2, go(1)); assertEquals(1, go(-1)); assertEquals(1, go(0)); assertEquals(2, go(1)); assertEquals(3, go(1))
        assertEquals("one that has gone since is passed over", 1, go(-1, gone = 2))
        assertEquals("before the first is something new", 4, go(-1)); assertEquals(1, go(1))
        trail.put(9); assertEquals(3, go(-1))
        repeat(9) { go(1) }; val far = n; repeat(3) { go(-1) }; assertEquals("only so many are remembered", far, n); go(-1); assertEquals(far + 1, n)
        assertEquals("nothing at all to show", null, Trail<Int>().step(1, { true }) { null })
    }

    @Test fun `a photo moves a little and never leaves an edge bare`() {
        val r = Random(3); var d = Drift.of(1_000, 20_000, .05f, r)
        assertEquals(1f, d.size(1_000), 0f); assertEquals(1.025f, d.size(11_000), .001f); assertEquals(1.05f, d.size(21_000), .001f)
        assertTrue(d.moving(20_999)); assertFalse(d.moving(21_000)); assertEquals("and then it waits", 1.05f, d.size(90_000), .001f)
        assertEquals("on from where it stood", d.size(11_000), d.held(5_000).size(16_000), .0001f)
        repeat(50) {
            val was = d; d = was.next(0, 20_000, .05f, r)
            assertNotEquals("the other way", was.size(0) < was.size(99_999), d.size(0) < d.size(99_999)); assertNotEquals(was.x, d.x)
            for (t in 0L..20_000L step 500) assertTrue(d.size(t) in 1f..1.0501f)
            assertTrue(d.x in 0f..1f && d.y in .25f..<.5f)
        }
    }

    @Test fun `one that may be up for any length of time goes in and out again, and never jumps`() {
        val d = Drift.sway(1_000, 40_000, .08f, Random(3))
        assertEquals(1f, d.size(1_000), 0f); assertEquals("not begun", 1f, d.size(0), 0f); assertEquals(1.04f, d.size(21_000), .0001f); assertEquals(1.08f, d.size(41_000), .0001f); assertEquals(1f, d.size(81_000), .0001f)
        assertTrue(d.moving(10_000_000)); assertEquals("on from where it stood", d.size(31_000), d.held(7_000).size(38_000), .0001f)
        for (t in 0L..400_000L step 100) { assertTrue(d.size(t) in 1f..1.0801f); assertTrue(kotlin.math.abs(d.size(t + 100) - d.size(t)) < .0004f) }
        repeat(20) { assertNotEquals("towards somewhere else", d.x, Drift.sway(0, 40_000, .08f, Random(it.toLong()), not = d.x).x) }
    }

    @Test fun `pictures of somebody take turns, and two songs in a row by them don't look alike`() {
        val g = Gallery(listOf("a", "b", "c"))
        assertEquals("a", g.at("one")); assertEquals("a", g.at("one")); assertTrue(g.turn()); assertEquals("b", g.at("one"))
        assertEquals("c", g.next()); assertEquals("as was said", "c", g.at("two")); assertEquals("c", g.at("two")); g.turn(); assertEquals("a", g.at("two"))
        // One that can't be had.
        val lost = { it: String -> it == "b" }
        assertEquals("c", g.next(lost)); g.turn(lost); assertEquals("c", g.at("two", lost)); g.turn(lost); assertEquals("a", g.at("two", lost)); g.turn(); assertEquals("b", g.at("two")); assertEquals("it went while it was up", "c", g.at("two", lost))
        assertNull(g.at("two") { true }); assertFalse(g.turn { true }); assertEquals("and they're back", "a", g.at("two"))
        val one = Gallery(listOf("a")); assertEquals("a", one.at("one")); assertFalse(one.turn()); assertEquals("a", one.next()); assertEquals("a", one.at("two"))
        assertEquals(g.of("x"), g.of("x")); assertEquals(3, (0..40).map { g.of("$it") }.toSet().size); assertNull(g.of("x") { true })
    }
}
