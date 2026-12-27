package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Icon packs, the code on the set-up screen, and what happens when nobody is pressing anything. */
class PicksTest {
    private val pack = Pack(listOf("ComponentInfo{com.films/com.films.Main}" to "films", "ComponentInfo{com.films/com.films.Kids}" to "films_kids", "ComponentInfo{com.music/.Tv}" to "music_box",
        "ComponentInfo{com.films/com.films.Main}" to "later", ":BROWSER" to "browser", "" to "big_film_player", "" to "", "nonsense" to "tv_guide"))

    @Test fun `a pack knows an app by its screen, then by its name`() {
        assertEquals("films", pack.of("com.films", "com.films.Main")); assertEquals("films_kids", pack.of("com.films", ".Kids"))
        assertEquals("one it hasn't heard of", "films", pack.of("com.films", "com.films.Other")); assertEquals("music_box", pack.of("com.music", "com.music.Tv"))
        assertNull(pack.of("com.other", "com.other.Main"))
        assertEquals(listOf("films", "films_kids", "music_box", "later", "browser", "big_film_player", "tv_guide"), pack.pictures)
    }

    @Test fun `pictures are found by any of their words, the closest first`() {
        val all = listOf("bbc_iplayer_alt", "iplayer", "bbc_iplayer", "bbc_sounds", "player", "disney_plus", "plus_one")
        assertEquals(listOf("bbc_iplayer", "bbc_iplayer_alt"), Pack.find(all, "BBC iPlayer")); assertEquals("bbc_iplayer", Pack.find(all, "iplayer bbc").first())
        assertEquals(emptyList<String>(), Pack.find(all, " - "))
        assertEquals("a name with words the picture hasn't", "disney_plus", Pack.like(all, "Disney+ for Android TV").first())
        assertEquals("one for watching YouTube", listOf("youtube", "youtube_kids"), Pack.like(listOf("youtube_kids", "tube_map", "youtube"), "TizenTube").take(2))
        assertTrue("dull words find nothing", Pack.like(all, "The Player App").isEmpty())
    }

    @Test fun `what an app wears is one line`() {
        val f = Face.pack("a.pack", "films", 12)
        assertEquals("a.pack" to "films", Face.packed(f)!!.let { it.pack to it.picture }); assertNull(Face.filed(f)); assertNull(Face.packed(Face.OWN))
        assertNotEquals("a new version of the pack may have a new picture", f, Face.pack("a.pack", "films", 13))
        assertEquals("app.films-1", Face.filed(Face.file("app.films-1"))); assertNull(Face.packed(Face.file("x")))
        val app = Card("app:x", CardKind.APP, "X", "App", target = "x/.Main")
        assertNotEquals("so a change of picture is a new card to draw", app.picture, app.copy(art = f).picture)
        assertTrue(Face.apart(0xFF000000.toInt(), 0xFF303030.toInt())); assertFalse(Face.apart(0xFF000000.toInt(), 0x00080808))
    }

    /** As another maker of these codes draws it, and as a phone reads it. */
    @Test fun `the code on the TV is the one phones read`() {
        val rows = "1fd01997f 105c07941 175912e5d 17460bc5d 175d6e55d 104d81641 1fd55557f 883100 13f22d497 110e3379e f6c7525d f925e3e5 1571f0661 17b895fac e4b5a1a8 988a15d5 8d0d6270 12897a1d7 12f4b7b4f 59fc32fd 14c4bb628 192697330 17cb6cb0f 1311af09d 1d62a67f2 1e25114 1fd7a2b56 1054b7115 1756a03f3 175226a0b 1741a3337 10485005f 1fdaff720".split(' ')
        val q = Qr.of("http://192.168.1.20:8770/#0123456789abcdef0123456789abcdef")
        assertEquals(33, q.size)
        assertEquals(rows, List(q.size) { y -> (0 until q.size).fold(0L) { n, x -> n * 2 + if (q[x, y]) 1 else 0 }.toString(16) })
        assertEquals(21, Qr.of("hi").size)
        assertThrows(IllegalArgumentException::class.java) { Qr.of("x".repeat(400)) }
    }

    @Test fun `each press goes to the next choice, and round again`() {
        var n = Idling.ASIDE_USUAL
        assertEquals(listOf(20, 30, 60, 0, 5, 10), List(6) { Idling.after(Idling.ASIDE, n).also { n = it } })
        n = Idling.ASIDE_USUAL
        assertEquals("and back the other way", listOf(5, 0, 60, 30, 20, 10), List(6) { Idling.after(Idling.ASIDE, n, -1).also { n = it } })
        assertEquals("one that isn't a choice any more", 1, Idling.after(Idling.AWAY, 4))
        assertEquals("nor going back", Idling.AWAY.last(), Idling.after(Idling.AWAY, 4, -1))
        assertEquals(listOf("10 seconds", "1 minute", "Never"), listOf(10, 60, 0).map(Idling::seconds)); assertEquals(listOf("1 minute", "3 minutes", "Never"), listOf(1, 3, 0).map(Idling::minutes))
    }
}
