package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GamesTest {
    private val pc = GamingPc("id", "Apollo", "192.168.1.20")
    private val games = listOf(PcGame(1, "Desktop"), PcGame(2, "Hades"), PcGame(3, "It Takes Two"))

    @Test fun `what suits the TV is what it has, if it can keep up`() {
        assertEquals(2160, GameLook().lines(2160) { true })
        assertEquals(1080, GameLook().lines(2160) { it < 2160 })
        assertEquals(1080, GameLook().lines(1080) { true })
        assertEquals(720, GameLook().lines(720) { true })
        assertEquals("chosen is chosen", 1440, GameLook(tall = 1440).lines(2160) { false })
    }

    @Test fun `more is sent for a bigger or smoother picture, or whatever has been chosen`() {
        assertEquals(listOf(10_000, 20_000, 30_000, 45_000), listOf(720, 1080, 1440, 2160).map(GameLook()::rate))
        assertEquals(30_000, GameLook(fps = 120).rate(1080))
        assertEquals(80_000, GameLook(mbps = 80, fps = 120).rate(720))
    }

    @Test fun `what was chosen is kept, and anything odd isn't`() {
        val l = GameLook(1440, 120, 40, true, 6, true)
        assertEquals(l, GameLook.load(l.save()))
        assertEquals(GameLook(), GameLook.load(""))
        assertEquals(GameLook(), GameLook.load("""{"tall":999,"fps":7,"mbps":-3,"speakers":1}"""))
    }

    @Test fun `the screen only changes when it has to`() {
        val hd60 = ScreenMode(1, 1920, 1080, 59.94f); val hd50 = ScreenMode(2, 1920, 1080, 50f); val hd120 = ScreenMode(3, 1920, 1080, 119.88f)
        val uhd60 = ScreenMode(4, 3840, 2160, 60f); val uhd50 = ScreenMode(5, 3840, 2160, 50f); val uhd24 = ScreenMode(6, 3840, 2160, 23.976f); val dci = ScreenMode(7, 5120, 2880, 60f)
        val all = listOf(hd60, hd50, hd120, uhd60, uhd50, uhd24, dci)
        assertEquals(hd60, ScreenMode.best(hd60, all, 1080, 60))
        assertEquals("a 4K menu is fine for a smaller picture", uhd60, ScreenMode.best(uhd60, all, 1080, 60))
        assertEquals("live TV left it at 50", hd60.hz, ScreenMode.best(hd50, all, 1080, 60).let { assertEquals(1080, it.height); it.hz.coerceAtMost(59.94f) })
        assertEquals("nor does it stay at a film's rate", uhd60, ScreenMode.best(uhd24, all, 2160, 60))
        assertEquals("a 4K picture wants 4K", uhd60, ScreenMode.best(hd60, all, 2160, 60))
        assertEquals("twice as smooth, but not in 4K", hd120, ScreenMode.best(uhd60, all, 1080, 120))
        assertEquals("nothing better to go to", hd60, ScreenMode.best(hd60, listOf(hd60, hd50), 1080, 120))
    }

    @Test fun `what's running comes first, then what was played last`() {
        val row = GameCards.row(pc, games, mapOf(3 to 100L, 2 to 50L), 0, true)
        assertEquals(listOf("It Takes Two", "Hades", "Desktop", "Apollo"), row.map { it.title })
        assertEquals("Awake", row.last().meta)
        val on = GameCards.row(pc, games, mapOf(3 to 100L), 2, true)
        assertEquals(listOf("Hades", "It Takes Two", "Desktop"), on.map { it.title }.dropLast(1))
        assertEquals("Playing now", on[0].now)
        assertEquals("OK goes back to it. Hold OK to close it.", on[0].hint)
        assertEquals("OK wakes Apollo and plays it", GameCards.row(pc, games, emptyMap(), 0, false)[0].hint)
        assertEquals("OK pairs them again", GameCards.row(pc, games, emptyMap(), 0, true, known = false).last().hint)
        assertEquals(2, GameCards.id(on[0]))
        assertNull(GameCards.id(on.last()))
        assertEquals(on, Card.list(Card.json(on)))
        assertEquals(games, GameCards.load(GameCards.save(games)))
        assertEquals(emptyList<PcGame>(), GameCards.load("what"))
    }

    @Test fun `what Rubylight says about its games`() {
        val said = """{"revision":"9f2c41d0","games":[
            {"install_id":"c6f1a9a4","app_id":1093052211,"title":"Dota 2","game_id":"steam:570","store":{"source":"steam","id":"570","name":"Steam"},"installed":true,"running":false,
             "artwork":{"cover":"/appasset?appid=1093052211&AssetType=2&AssetIdx=0","version":"a41c09e2"},"last_played":1788025796,"playtime_minutes":5412,"update":{"state":"waiting"}},
            {"install_id":"77","app_id":3000000000,"title":"Gone","game_id":"steam:12","installed":false,"artwork":{"version":""}},
            {"install_id":"8d4b3f55","app_id":881448767,"title":"Desktop","game_id":null,"store":null,"installed":null,"running":true}]}"""
        val all = PcGames.read(said)
        assertEquals(PcGame(1093052211, "Dota 2", false, "c6f1a9a4", "steam:570", "a41c09e2", 1788025796, 5412), all[0])
        assertEquals("taken off, and with no box", PcGame(-1294967296, "Gone", false, "77", "steam:12", null, here = false), all[1])
        assertEquals("put there by hand", PcGame(881448767, "Desktop", false, "8d4b3f55", "", null), all[2])
        assertEquals("the same after they've been put away", all, GameCards.load(GameCards.save(all)))
        assertEquals("as are ones from Sunshine", games, GameCards.load(GameCards.save(games)))
    }
}
