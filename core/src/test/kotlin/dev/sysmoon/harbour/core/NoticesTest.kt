package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticesTest {
    private fun say(json: String) = (Post.of(JSONObject(json)) as Post.Say).notice

    @Test fun `a message from an automation reads as it was written`() {
        val n = say("""{"title":"Washing machine","message":"The cycle has finished","data":{"tag":"wash","timeout":30,"color":"#6fd08c","image":"/local/wash.jpg"}}""")
        assertEquals(listOf("Washing machine", "The cycle has finished", "wash", "/local/wash.jpg", ""), listOf(n.title, n.message, n.tag, n.image, n.camera))
        assertEquals(30_000L, n.stays); assertEquals(0xFF6FD08C.toInt(), n.colour)
        val bare = say("""{"message":"Tea's ready"}""")
        assertEquals("Tea's ready" to "", bare.title to bare.message); assertEquals(Notice.STAYS_MS, bare.stays)
        assertEquals("never up for ever", 120_000L, say("""{"message":"x","data":{"timeout":"99999"}}""").stays)
    }

    @Test fun `cameras are known however they are written`() {
        for (d in listOf("""{"camera":"camera.front"}""", """{"entity_id":"camera.front"}""", """{"image":"/api/camera_proxy/camera.front?x=1"}"""))
            say("""{"message":"x","data":$d}""").let { assertEquals("camera.front" to "", it.camera to it.image) }
        assertEquals("", say("""{"message":"x","data":{"image":"file:///data/secret"}}""").image)
        assertEquals("", say("""{"message":"x","data":{"camera":"light.lamp"}}""").camera)
    }

    @Test fun `what is meant for a phone is left alone`() {
        assertEquals("a", (Post.of(JSONObject("""{"message":"clear_notification","data":{"tag":"a"}}""")) as Post.Clear).tag)
        for (m in listOf("command_screen_on", "request_location_update", "TTS", "")) assertNull(m, Post.of(JSONObject().put("message", m)))
    }

    @Test fun `once it has been read it can be small, unless it's a camera or nearly over`() {
        val short = Notice("Laundry", "The washing machine has finished")
        assertEquals(6_000L, short.read); assertEquals("Laundry", short.small(0))
        assertEquals("a long one takes longer", 2_500L + 55 * 160, Notice("x".repeat(10), "y".repeat(150), stays = 30_000).read)
        assertNull("not worth it for the last second or two", Notice("x".repeat(10), "y".repeat(150)).read)
        assertNull("they're still at the door", Notice("Someone's at the door", "", camera = "camera.bell", stays = Notice.RING_MS).read)
        assertEquals("a picture is worth a longer look", 10_000L, Notice("Faraway Hill is ready", "", image = "/x.jpg", stays = Notice.BELL_MS).read)
        val bell = LiveCards.Bell("one", "Sport One", "City v Rovers", 1_000_000, 8_000_000).notice(882_000) { "" }
        assertEquals("In 2 minutes on Sport One", bell.message)
        assertEquals(listOf("2 min", "1 min", "Now", "Now"), listOf(882_000L, 940_000L, 1_000_000L, 1_400_000L).map(bell::small))
        assertEquals(listOf("bell", "house", "info"), listOf(bell, short, short.copy(icon = "info")).map { it.mark })
    }

    private var t = 0L
    private fun n(title: String, rank: Int = 0, tag: String = "", stays: Long = 12_000) = Notice(title, "", tag, rank = rank, stays = stays)

    @Test fun `each gets long enough to read, and the door goes in front`() {
        val b = Board { t }
        b.post(n("one")); assertEquals("one", b.turn()!!.title); assertEquals(12_000L, b.wait())
        t = 1_000; b.post(n("two")); assertEquals("one", b.turn()!!.title); assertEquals(4_000L, b.wait())
        t = 2_000; b.post(n("door", Notice.RING, stays = 20_000)); assertEquals("door", b.turn()!!.title)
        t = 21_000; assertEquals("door", b.turn()!!.title)
        t = 22_000; assertEquals("two", b.turn()!!.title)
        t = 34_000; assertNull(b.turn()); assertNull(b.wait())
    }

    @Test fun `the same tag takes its place, and can be cleared`() {
        val b = Board { t }
        b.post(n("10%", tag = "p")); b.turn()
        t = 11_000; b.post(n("20%", tag = "p")); assertEquals("20%", b.turn()!!.title)
        t = 20_000; assertEquals("it stays its full time again", "20%", b.turn()!!.title)
        b.post(n("later", tag = "q")); b.post(n("later still", tag = "q"))
        b.clear("p"); assertEquals("later still", b.turn()!!.title)
        b.clear(""); assertNull(b.turn())
    }

    @Test fun `a flood never buries the door`() {
        val b = Board { t }
        repeat(50) { b.post(n("n$it")) }
        b.turn()
        b.post(n("door", Notice.RING))
        assertEquals("door", b.turn()!!.title)
        var seen = 0
        while (true) { t += 60_000; b.turn() ?: break; seen++ }
        assertTrue("$seen", seen in 1..8)
    }
}
