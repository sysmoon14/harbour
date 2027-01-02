package dev.sysmoon.harbour

import dev.sysmoon.harbour.bg.Store
import dev.sysmoon.harbour.core.QuietGate
import dev.sysmoon.harbour.core.Scene
import dev.sysmoon.harbour.core.SceneKind
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The TV's own shelf of backgrounds, and what a download cut short leaves behind. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class StoreTest {
    @Test fun `an aerial cut short is finished first, and leftovers of others go`() {
        val asked = ArrayList<String>()
        val web = StandIn { a -> asked += a.path; Answer(200, file = ByteArray(5_000) { 7 }) }
        val gate = QuietGate(0, System::nanoTime).apply { hold("test") }
        val dir = File(Hub.app.noBackupFilesDir, "backdrops").apply { deleteRecursively(); mkdirs() }
        val store = Store(Hub.app, gate)
        val clips = List(4) { Scene("${web.url}/$it.mov", SceneKind.AERIAL, "Clip $it", "") }
        File(dir, clips[2].key + ".part").writeBytes(ByteArray(900))
        File(dir, "0123456789abcdef0123.mp4.part").writeBytes(ByteArray(900))
        File(dir, "0123456789abcdef0123.img.part").writeBytes(ByteArray(900))

        store.take(clips, 1, emptySet()) { false }
        assertEquals(listOf("/2.mov"), asked)
        assertEquals(listOf("Clip 2"), store.ready.map { it.title })
        assertEquals("a photo's are for the next run of photos", setOf(clips[2].key, "0123456789abcdef0123.img.part", "index.json"), dir.list()!!.toSet())
        assertEquals(5_000L, store.file(clips[2]).length())
        web.close()
        dir.deleteRecursively()
    }

    @Test fun `with little room to spare it stops at what fits, and doesn't go round and round`() {
        val asked = ArrayList<String>()
        val web = StandIn { a -> asked += a.path; Answer(200, file = ByteArray(5_000) { 7 }) }
        val dir = File(Hub.app.noBackupFilesDir, "backdrops").apply { deleteRecursively(); mkdirs() }
        // Room for two of them, when a tenth of what's free is what it may have.
        val store = Store(Hub.app, QuietGate(0, System::nanoTime).apply { hold("test") }).apply { free = { 120_000L - dir.listFiles().orEmpty().sumOf { it.length() } } }
        store.take(List(8) { Scene("${web.url}/$it.mov", SceneKind.AERIAL, "Clip $it", "") }, 5, emptySet()) { false }
        assertEquals("the third was one too many", listOf("/0.mov", "/1.mov", "/2.mov"), asked)
        assertEquals(2, store.ready.size)
        web.close()
        dir.deleteRecursively()
    }
}
