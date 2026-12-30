package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Against Music Assistant itself, when MUSIC says where one is, MUSIC_TOKEN is a way in, and MUSIC_TUNE is a steady note of 220 Hz it has. It isn't on most machines. */
class RealMusicTest {
    private val at = System.getenv("MUSIC").orEmpty()

    @Test fun `it takes this TV for a speaker, and sends it sound in time`() {
        assumeTrue(at.isNotEmpty())
        val me = Keys.make()
        val ready = CountDownLatch(1); val began = CountDownLatch(1); val ended = CountDownLatch(1); val turned = CountDownLatch(1)
        var reel: Reel? = null; val said = CopyOnWriteArrayList<String>()
        val line = Sendspin(Wire.open("http://$at:8927", "/sendspin", 30_000), me, "Test TV", "0.0", Sendspin.State(true, 60), object : Sendspin.Ear {
            override fun ready() { said += "ready"; ready.countDown() }
            override fun start(rate: Int, channels: Int) { said += "start $rate $channels"; reel = Reel(rate, channels) }
            override fun sound(at: Long, body: ByteArray, from: Int) { reel!!.add(at, body, from); began.countDown() }
            override fun clear(since: Long?) { said += "clear"; reel!!.clear(since) }
            override fun end() { said += "end"; ended.countDown() }
            override fun asked(state: Sendspin.State) { said += "asked $state"; turned.countDown() }
        })
        val t = Thread({ runCatching { line.run() }.exceptionOrNull()?.let { said += "over $it" } }, "line").apply { start() }
        assertTrue("$said", ready.await(10, TimeUnit.SECONDS))
        Wire.open("http://$at:8095", "/ws").use { w ->
            var n = 0
            fun ask(what: String, vararg args: Pair<String, Any>): Any? {
                val id = "${++n}"; w.send(JSONObject().put("message_id", id).put("command", what).put("args", JSONObject(args.toMap())).toString())
                while (true) { val m = JSONObject(w.receive()!!); if (m.optString("message_id") != id) continue; assertTrue("$m", !m.has("error_code")); if (!m.optBoolean("partial")) return m.opt("result") }
            }
            w.receive(); ask("auth", "token" to System.getenv("MUSIC_TOKEN"))
            val music = Music({ System.nanoTime() / 1_000_000 })
            fun look() = music.begin(ask("players/all") as JSONArray, ask("player_queues/all") as JSONArray)
            for (i in 1..40) { look(); if (music.known(me.name) != null) break; Thread.sleep(50) }
            val tv = music.known(me.name)!!.id
            ask("players/cmd/volume_set", "player_id" to tv, "volume_level" to 40)
            assertTrue("$said", turned.await(3, TimeUnit.SECONDS)); assertEquals(40, line.state.volume)
            ask("player_queues/play_media", "queue_id" to tv, "media" to System.getenv("MUSIC_TUNE"))
            assertTrue("$said", began.await(15, TimeUnit.SECONDS))
            // Plays it to nobody: a loudspeaker that takes exactly as long as it should.
            val start = System.nanoTime() / 1000; var wrote = 0L; val all = java.io.ByteArrayOutputStream(); val outs = ArrayList<Long>(); val r = reel!!
            while (System.nanoTime() / 1000 - start < 6_000_000) {
                val heard = start + 100_000 + wrote * 1_000_000 / r.rate
                if (heard - System.nanoTime() / 1000 > 150_000) { Thread.sleep(5); continue }
                val b = r.next(heard) { line.pulse.here(it) }
                if (b != null && b.any { it != 0.toByte() }) { all.write(b); outs += r.late }
                wrote += if (b == null) r.rate / 100L else b.size / 4L
            }
            assertEquals("$said", 1, r.jumps)
            assertTrue("${outs.drop(2).maxOf { abs(it) }}", outs.drop(2).all { abs(it) < 1000 })
            val b = all.toByteArray(); var crossed = 0; var before = 0; val n2 = b.size / 4
            for (i in 0 until n2) { val v = (b[i * 4].toInt() and 0xFF) or (b[i * 4 + 1].toInt() shl 8); if (before < 0 && v >= 0) crossed++; before = v }
            assertEquals(220.0, crossed * r.rate.toDouble() / n2, 3.0)
            look()
            val p = music.on(tv)!!
            assertTrue(p.on); assertEquals(System.getenv("MUSIC_TUNE"), p.song.uri); assertTrue("${p.place(System.nanoTime() / 1_000_000)}", p.place(System.nanoTime() / 1_000_000) in 4.0..9.0)
            line.tell(line.state.copy(free = false)); assertTrue("$said", ended.await(5, TimeUnit.SECONDS))
            for (i in 1..60) { look(); if (music.on(tv)?.on != true) break; Thread.sleep(50) }
            assertTrue(music.on(tv)?.on != true)
        }
        line.close(); t.join(3000)
        assertTrue("$said", !t.isAlive)
    }
}
