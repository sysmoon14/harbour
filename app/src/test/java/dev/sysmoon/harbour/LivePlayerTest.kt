package dev.sysmoon.harbour

import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import dev.sysmoon.harbour.bg.LivePlayer
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** The real player, with a provider that doesn't send a picture. There's no video decoder here, so one that does is for a real TV. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 34])
class LivePlayerTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val asked = CopyOnWriteArrayList<Asked>()
    private var server: StandIn? = null
    private var player: dev.sysmoon.harbour.bg.Clip? = null

    /** It has to have finished before the clock starts again for the next test: a player still closing would then wait for hours, and hold up the next one. */
    @After fun stop() {
        val done = java.util.concurrent.CountDownLatch(1)
        player?.release { done.countDown() } ?: done.countDown()
        repeat(PATIENCE) { if (done.count > 0) { looper.idleFor(Duration.ofMillis(50)); done.await(20, java.util.concurrent.TimeUnit.MILLISECONDS) } }
        server?.close()
    }

    /** What came of playing something [answer]ed like that. */
    private fun play(answer: Answer): Snag {
        Later.start(looper)
        val s = StandIn { asked += it; answer }.also { server = it }
        val surface = Surface(SurfaceTexture(0))
        val holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, m, _ -> if (m.name == "getSurface") surface else null } as SurfaceHolder
        val ends = CopyOnWriteArrayList<Snag>()
        val p = LivePlayer(RuntimeEnvironment.getApplication(), holder, Stream("1", "${s.url}/live/1.ts", "Ferry/0.1 (Android TV)"), {}, { throw AssertionError("a picture?") }, { ends += it })
        player = p
        p.open()
        repeat(PATIENCE) {
            looper.idleFor(Duration.ofMillis(50))
            if (ends.isNotEmpty()) { assertFalse(p.showing); return ends[0] }
            Thread.sleep(20)
        }
        val busy = Thread.getAllStackTraces().filterKeys { "aerial" in it.name || "ExoPlayer" in it.name || "Loader" in it.name }.map { (t, at) -> "${t.name} ${t.state}\n" + at.take(14).joinToString("\n") { "    $it" } }
        throw AssertionError("It never said. Asked ${asked.size} times\n" + busy.joinToString("\n"))
    }

    @Test fun `turned down is believed the first time, and never asked twice`() {
        assertEquals(Snag.GONE, play(Answer(404)))
        assertEquals(1, asked.size)
        assertEquals("Ferry/0.1 (Android TV)", asked[0].headers["user-agent"])
    }

    @Test fun `a full account`() { assertEquals(Snag.FULL, play(Answer(458))); assertEquals(1, asked.size) }

    @Test fun `sent somewhere else for it, it goes`() {
        val away = StandIn { asked += it; Answer(410) }
        try {
            assertEquals(Snag.GONE, play(Answer(302, location = "${away.url}/there")))
            assertEquals(listOf("/live/1.ts", "/there"), asked.map { it.path })
        } finally { away.close() }
    }

    @Test fun `nothing ever comes`() = assertEquals(Snag.LATE, play(Answer(200, stream = { Thread.sleep(60_000) })))

    @Test fun `it isn't television at all`() = assertEquals(Snag.BROKEN, play(Answer(200, "<html>Your subscription has ended</html>".repeat(500))))

    @Test fun `radio has nothing to show`() {
        val radio = Base64.getMimeDecoder().decode(javaClass.getResource("/radio.ts.txt")!!.readText())
        assertEquals(Snag.NONE, play(Answer(200, stream = { out -> repeat(3) { out.write(radio) }; out.flush(); Thread.sleep(60_000) })))
    }
}
