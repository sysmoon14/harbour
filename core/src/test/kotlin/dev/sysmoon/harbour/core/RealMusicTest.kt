package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sqrt

/** Against Music Assistant itself, when MUSIC says where one is, and MUSIC_USER who may ask it things. It isn't on most machines. */
class RealMusicTest {
    @Test fun `it takes this TV for a speaker, and sends it sound in time`() {
        val at = System.getenv("MUSIC").orEmpty(); assumeTrue(at.isNotEmpty())
        val token = System.getenv("MUSIC_TOKEN").orEmpty()
        val me = Keys.make()
        val ready = CountDownLatch(1); val began = CountDownLatch(1); val ended = CountDownLatch(1); val turned = CountDownLatch(1)
        val pieces = CopyOnWriteArrayList<Pair<Long, Int>>(); var reel: Reel? = null; val said = CopyOnWriteArrayList<String>()
        lateinit var line: Sendspin
        val wire = Wire.open("http://$at:8927", "/sendspin", 30_000)
        line = Sendspin(wire, me, "Test TV", "0.0", Sendspin.State(true, 60), object : Sendspin.Ear {
            override fun ready() { said += "ready"; ready.countDown() }
            override fun start(rate: Int, channels: Int) { said += "start $rate $channels"; reel = Reel(rate, channels) }
            override fun sound(at: Long, body: ByteArray, from: Int) { pieces += at to body.size - from; reel!!.add(at, body, from); began.countDown() }
            override fun clear(since: Long?) { said += "clear $since"; reel!!.clear(since) }
            override fun end() { said += "end"; ended.countDown() }
            override fun asked(state: Sendspin.State) { said += "asked $state"; turned.countDown() }
        })
        val t = Thread({ runCatching { line.run() }.exceptionOrNull()?.let { said += "over $it" } }, "line").apply { start() }
        assertTrue("$said", ready.await(10, TimeUnit.SECONDS))
        println("ready: $said")
        Wire.open("http://$at:8095", "/ws").use { w ->
            fun ask(id: String, what: String, args: JSONObject): JSONObject { w.send(JSONObject().put("message_id", id).put("command", what).put("args", args).toString()); while (true) { val m = JSONObject(w.receive()!!); if (m.optString("message_id") == id) return m } }
            w.receive(); ask("a", "auth", JSONObject().put("token", token))
            Thread.sleep(500)
            val p = ask("p", "players/all", JSONObject()).getJSONArray("result"); println(p.toString(1))
            assertEquals(1, p.length()); val id = p.getJSONObject(0).getString("player_id")
            println(ask("v", "players/cmd/volume_set", JSONObject().put("player_id", id).put("volume_level", 40)))
            assertTrue("$said", turned.await(3, TimeUnit.SECONDS)); assertEquals(40, line.state.volume)
            val from = System.nanoTime()
            println(ask("m", "player_queues/play_media", JSONObject().put("queue_id", id).put("media", "library://track/7")).toString().take(300))
            assertTrue("$said", began.await(15, TimeUnit.SECONDS))
            println("first sound after ${(System.nanoTime() - from) / 1_000_000} ms")
            // Plays it to nobody: a loudspeaker that takes exactly as long as it should.
            val start = System.nanoTime() / 1000; var wrote = 0L; var heardFirst = 0L; val all = java.io.ByteArrayOutputStream(); val outs = ArrayList<Long>()
            while (System.nanoTime() / 1000 - start < 6_000_000) {
                val now = System.nanoTime() / 1000; val heard = start + 100_000 + wrote * 1_000_000 / reel!!.rate
                if (heard - now > 150_000) { Thread.sleep(5); continue }
                val b = reel!!.next(heard) { line.beat.here(it) }
                if (b == null) { wrote += reel!!.rate / 100; continue }
                if (b.any { it != 0.toByte() }) { if (heardFirst == 0L) heardFirst = heard; all.write(b); outs += reel!!.late }
                wrote += b.size / 4
            }
            println("heard ${(heardFirst - from / 1000) / 1000} ms after asking; jumps ${reel!!.jumps}, worst after the first ${outs.drop(2).maxOf { abs(it) }} us; pieces ${pieces.size} of ${pieces.map { it.second }.distinct()}; clock ${line.beat.count}")
            println("led by ${(pieces.last().first - line.beat.there(System.nanoTime() / 1000)) / 1000} ms")
            val b = all.toByteArray(); var crossed = 0; var before = 0; var sum = 0.0; val n = b.size / 4
            for (i in 0 until n) { val v = (b[i * 4].toInt() and 0xFF) or (b[i * 4 + 1].toInt() shl 8); sum += v.toDouble() * v; if (before < 0 && v >= 0) crossed++; before = v }
            println("${n / reel!!.rate.toDouble()} s of ${crossed * reel!!.rate / n} Hz at ${sqrt(sum / n)}")
            assertEquals(1, reel!!.jumps); assertTrue(abs(crossed * reel!!.rate.toDouble() / n - 220) < 3)
            println(ask("q", "player_queues/get", JSONObject().put("queue_id", id)).toString(1).take(6000))
            line.tell(line.state.copy(free = false)); assertTrue("$said", ended.await(5, TimeUnit.SECONDS)); Thread.sleep(500)
            println(ask("p2", "players/get", JSONObject().put("player_id", id)).getJSONObject("result").let { "${it.optString("playback_state")} available ${it.optBoolean("available")}" })
            println("$said")
        }
        line.close(); t.join(3000)
        println("$said")
    }
}
