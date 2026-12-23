package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which version is newer, and the sockets on the back. */
class TvTest {
    private fun release(tag: String, early: Boolean = false, file: String = "harbour.apk", more: String = "") =
        """{"tag_name":"$tag","name":"Harbour $tag","draft":false,"prerelease":$early,"assets":[{"name":"notes.txt","browser_download_url":"http://x/n"},{"name":"$file","browser_download_url":"http://x/$tag","size":7$more}]}"""

    @Test fun `the newest finished version, by number`() {
        val list = "[${release("v0.9.0")},${release("v0.10.0")},${release("v0.11.0", early = true)}]"
        assertEquals("0.10.0", Releases.newest(list, early = false)!!.version)
        assertEquals("a TV that tries things out gets it first", "0.11.0", Releases.newest(list, early = true)!!.version)
        assertEquals("http://x/v0.10.0", Releases.newest(list, early = false)!!.apk)
    }

    @Test fun `a finished version beats an older one being tried out`() =
        assertEquals("0.7.0", Releases.newest("[${release("v0.6.0", early = true)},${release("v0.7.0")}]", early = true)!!.version)

    @Test fun `what isn't a build of Harbour is passed over`() {
        assertNull(Releases.newest("[]", true))
        assertNull(Releases.newest("[${release("nightly")},${release("v1.0", file = "other.apk")},{\"tag_name\":\"v2.0\"}]", true))
        assertNull("a draft isn't out", Releases.newest("[${release("v3.0").replace("\"draft\":false", "\"draft\":true")}]", true))
    }

    @Test fun `a build says what to make ready, and Android is told in its own way`() {
        fun apk(vararg names: String) = java.io.File.createTempFile("build", ".apk").also { f ->
            f.deleteOnExit()
            java.util.zip.ZipOutputStream(f.outputStream()).use { z -> names.forEach { z.putNextEntry(java.util.zip.ZipEntry(it)); z.write(it.toByteArray()); z.closeEntry() } }
        }
        assertNull("it doesn't say", Releases.wants(apk("classes.dex")))
        java.util.zip.ZipInputStream(Releases.wants(apk("classes.dex", "assets/dexopt/baseline.prof", "assets/dexopt/baseline.profm"))!!.inputStream()).use { z ->
            assertEquals("primary.prof", z.nextEntry.name)
            assertEquals("assets/dexopt/baseline.prof", z.readBytes().decodeToString())
            assertNull(z.nextEntry)
        }
        assertEquals("the same name, or Android wouldn't know what it was for", Releases.FILE.substringBefore('.'), Releases.WANTS.substringBefore('.'))
    }

    @Test fun `the fingerprint, when there is one`() {
        assertEquals("abc", Releases.newest("[${release("v1", more = ",\"digest\":\"sha256:abc\"")}]", false)!!.sha256)
        assertEquals("", Releases.newest("[${release("v1", more = ",\"digest\":null")}]", false)!!.sha256)
    }

    @Test fun `newer means newer`() {
        assertTrue(Releases.newer("0.6.1", "0.6.0")); assertTrue(Releases.newer("0.10", "0.9.9")); assertTrue(Releases.newer("1", "0.9"))
        assertFalse(Releases.newer("0.6.0", "0.6")); assertFalse(Releases.newer("0.6.0", "0.6.0")); assertFalse(Releases.newer("0.5.9", "0.6.0"))
        assertFalse("a build of the same version isn't an update", Releases.newer("0.6.0", "0.6.0+dev.3"))
    }

    @Test fun sockets() {
        val c = Sockets.cards(listOf(Socket("hw/4", "HDMI 4", "Game Console", true), Socket("hw/1", "HDMI 1", "", false), Socket("hw/2", "HDMI 2", "hdmi 2", true)))
        assertEquals("in the TV's order", listOf("HDMI 1", "hdmi 2", "Game Console"), c.map { it.title })
        assertEquals(listOf("Nothing on at the moment", "Switched on", "HDMI 4 \u00b7 Switched on"), c.map { it.meta })
        assertEquals("which one it is, on the card", listOf("", "On", "HDMI 4 \u00b7 On"), c.map { it.now })
        assertEquals("hw/4", c[2].target)
        assertEquals("kept for next time", c, Card.list(Card.json(c)))
        fun name(s: String) = Sockets.cards(listOf(Socket("x", "HDMI 3", s, false))).single().title
        assertEquals("the name without the TV's icon for it", listOf("Sky", "Home Theatre System", "HDMI 3", "Bang & Olufsen", "B&O"), listOf("Sky&UHD_DVD_PLAYER", "Home Theatre System&HOME_THEATRE", "&HDMI", "Bang & Olufsen", "B&O&TV").map(::name))
        assertEquals("found by either name", listOf("Game Console"), Finding.here("game", c).map { it.title })
    }
}
