package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    private fun row(played: Map<String, Long>, now: GameState) = GameCards(pc, now).rows(Game.all(games, SteamLibrary.NONE, played)).single().cards

    @Test fun `what's running comes first, then what was played last`() {
        val row = row(mapOf("3" to 100_000L, "2" to 50_000L), GameState(awake = true))
        assertEquals(listOf("It Takes Two", "Hades", "Desktop", "Apollo"), row.map { it.title })
        assertEquals("Awake", row.last().meta)
        val on = row(mapOf("3" to 100_000L), GameState(running = 2, awake = true))
        assertEquals(listOf("Hades", "It Takes Two", "Desktop"), on.map { it.title }.dropLast(1))
        assertEquals("Playing now", on[0].now); assertTrue(GameCards.on(on[0]))
        assertEquals("[OK] Resume   Hold [OK] Close", on[0].hint)
        assertEquals("[OK] Wake and play", row(emptyMap(), GameState(awake = false))[0].hint)
        assertEquals("[OK] Pair again", row(emptyMap(), GameState(awake = true, known = false)).last().hint)
        assertEquals(2, GameCards.id(on[0]))
        assertNull(GameCards.id(on.last()))
        assertEquals(on, Card.list(Card.json(on)))
        assertEquals(games, GameCards.load(GameCards.save(games)))
        assertEquals(emptyList<PcGame>(), GameCards.load("what"))
    }

    private val kart = SteamGame("15013955706812366848", 3495708971, "Mario Kart World", here = true, art = "chl-1a2b")
    private val dota = SteamGame("570", 570, "Dota 2", here = true, steam = true, played = 1_788_025_000, minutes = 5412, released = 1_373_328_000, score = 81, art = "cw-9")
    private val gone = SteamGame("1942280", 1942280, "Brotato", steam = true, released = 1_687_478_400, score = 96, couch = true, art = "c-7")
    private val hills = SteamGame("2929250", 2929250, "The Hills", sort = "Hills", here = true, steam = true, couch = true)
    private val streamed = listOf(PcGame(1, "Desktop", uuid = "a"), PcGame(-5, "Mario Kart World", uuid = "b", from = "steam:3495708971"), PcGame(7, "Dota 2", uuid = "c", from = "steam:570", played = 1_788_025_796),
        PcGame(8, "the hills", uuid = "d"), PcGame(9, "Not For You", uuid = "e", from = "steam:400"))
    private val library = SteamLibrary(listOf(dota, kart, gone, hills), setOf(400L))
    private val all = Game.all(streamed, library)

    @Test fun `what's streamed and what's in Steam are one list, without what's hidden`() {
        assertEquals(listOf("Brotato", "Desktop", "Dota 2", "The Hills", "Mario Kart World"), all.map { it.name })
        assertEquals(listOf(false, true, true, true, true), all.map { it.ready })
        assertEquals("only one Steam hasn't heard of", listOf("Desktop"), all.filter { it.loose }.map { it.name })
        assertEquals("whichever is later", 1_788_025_796, all[2].played)
        assertEquals("d", all[3].on!!.uuid)
        assertEquals("another box doesn't make it another game", all.map { it.key }, Game.all(streamed.map { it.copy(id = it.id + 100) }, library).map { it.key })
        // The names are all there is to go by when it's Sunshine.
        assertEquals(listOf(null, 1, 3, 2, 4), Game.all(listOf(PcGame(1, "Desktop"), PcGame(2, "The hills"), PcGame(3, "Dota 2"), PcGame(4, "Mario Kart World")), library).map { it.on?.id })
        assertEquals(listOf("The", "Hades"), listOf(Game(null, dota.copy(name = "The")), Game(PcGame(2, "Hades"), null)).map { it.name })
    }

    @Test fun `a card has the best pictures there are, and says what OK does`() {
        val cards = GameCards(pc, GameState(running = 7, awake = true)) { "/box/${it.id}" }
        val (brotato, desktop, d, h, k) = all.map(cards::card)
        assertEquals(listOf("steam:15013955706812366848/hero/1a2b", "steam:15013955706812366848/logo/1a2b", "steam:15013955706812366848/cover/1a2b"), listOf(k.art, k.logo, k.tall))
        assertEquals("steam:570/wide/9" to "", d.art to d.logo)
        // Steam has one made for the shape of a card, so the biggest is only ever behind it.
        val whole = cards.card(Game(null, dota.copy(art = "chlw-9")))
        assertEquals(listOf("steam:570/wide/9", "steam:570/hero/9", "steam:570/logo/9", "steam:570/cover/9"), listOf(whole.art, whole.behind, whole.logo, whole.tall))
        assertEquals(k.art, k.behind); assertEquals("", d.behind); assertEquals("", desktop.behind)
        assertEquals("it's still behind it before the PC has said anything", whole.behind, Card.list(Card.json(listOf(whole))).single().behind)
        assertEquals("steam:1942280/cover/7", brotato.art); assertEquals("", brotato.target); assertNull(GameCards.id(brotato))
        assertEquals("/box/1" to "/box/1", desktop.art to desktop.tall); assertEquals("/box/8", h.tall)
        assertEquals("Not installed", brotato.meta); assertEquals("[OK] Details", brotato.hint)
        assertEquals("Still running on Apollo", d.meta); assertEquals(-5, GameCards.id(k)); assertEquals("On Apollo", k.meta)
        assertEquals("Can't be streamed yet", cards.card(Game(null, hills)).meta)
    }

    @Test fun `one that others in the family have every copy of can't be played`() {
        val cards = GameCards(pc, GameState(awake = true, taken = mapOf("570" to "", "2929250" to "Alex")))
        val d = cards.card(all[2])
        assertEquals("In use", d.now); assertFalse(GameCards.on(d))
        assertTrue(d.meta, d.meta.startsWith("Somebody else in the family is playing \u00b7 90 hours"))
        assertEquals("[OK] Details", d.hint)
        assertTrue(cards.taken(all[3]))
        assertEquals("Alex is playing", cards.card(all[3]).meta)
        assertFalse("it's this TV that's playing it", GameCards(pc, GameState(running = 7, taken = mapOf("570" to ""))).taken(all[2]))
    }

    @Test fun `a whole library is behind a door, with what can be played in rows`() {
        val more = all + (1..40).map { Game(PcGame(100 + it, "Zelda $it", uuid = "z$it", from = "steam:${9000 + it}"), SteamGame("${9000 + it}", 9000L + it, "Zelda $it", here = true)) }
        val rows = GameCards(pc, GameState(awake = true)).rows(more)
        assertEquals(listOf("Recently played", "Ready to play", "Also on Apollo"), rows.map { it.title })
        assertEquals(listOf("All 45 games", "Dota 2", "Apollo"), rows[0].cards.map { it.title })
        assertEquals("44 installed on Apollo", rows[0].cards[0].meta)
        assertEquals("The Hills", rows[1].cards[0].title); assertEquals(25, rows[1].cards.size); assertEquals("43 games on Apollo", rows[1].cards.last().meta)
        assertEquals(listOf("Desktop"), rows[2].cards.map { it.title })
        val both = GameCards(pc, GameState()).rows(more + Game(PcGame(3, "It Takes Two", from = "steam:3"), SteamGame("3", 3, "It Takes Two", couch = true)))
        assertEquals(listOf("The Hills", "It Takes Two"), both.first { it.title == "Play together" }.cards.map { it.title })
        // The highlight starts past the door.
        val nav = HomeNav(1, 0).apply { setRows(0, rows) }
        assertEquals(1, nav.card)
    }

    @Test fun `a collection made in Steam has a row, and a page if it's a big one`() {
        val more = all + (1..40).map { Game(null, SteamGame("${9000 + it}", 9000L + it, "Zelda %02d".format(it), released = 1_500_000_000)) }
        val sets = listOf(GameSet("To finish", setOf("1942280", "570", "15013955706812366848")), GameSet("Zelda", (9001..9040).map { "$it" }.toSet() + "570"), GameSet("Gone", setOf("1")))
        val cards = GameCards(pc, GameState(awake = true))
        val rows = cards.rows(more, sets)
        assertEquals(listOf("Recently played", "Ready to play", "To finish", "Zelda", "Also on Apollo"), rows.map { it.title })
        assertEquals("what can be played is first", listOf("Dota 2", "Mario Kart World", "Brotato"), rows[2].cards.map { it.title })
        assertEquals(25, rows[3].cards.size)
        val door = rows[3].cards.last()
        assertEquals("41 games, 1 installed on Apollo", door.meta); assertTrue(door.id.startsWith(GameCards.IN))
        val a = Aisle(Source.games(ready = false, inside = door.target), GameStock({ more }, { sets }, cards::card), year = { 2026 }) {}
        a.start()
        assertEquals("Zelda", a.source.title); assertEquals("41 games", a.count); assertEquals("Dota 2", a.card(0)!!.title)
        // The two of them are different askings, though nothing else about them is.
        val s = GameStock({ more }, { sets }, cards::card)
        fun first(q: Source): String { var t = ""; s.titles(q.ask(Sift(Order.TITLE), 0, 1, false)) { t = it!!.cards[0]!!.title }; return t }
        assertEquals("Brotato", first(Source.games(false))); assertEquals("Dota 2", first(Source.games(false, "Zelda")))
    }

    @Test fun `when it was played, in words`() {
        val day = java.time.LocalDate.of(2026, 12, 28); val utc = java.time.ZoneId.of("UTC")
        fun said(minutes: Int, last: String) = Game(null, dota.copy(minutes = minutes), if (last.isEmpty()) 0 else java.time.Instant.parse("${last}T20:00:00Z").epochSecond).history(day, utc)
        assertEquals("90 hours \u00b7 Played today", said(5412, "2026-12-28"))
        assertEquals("25 minutes \u00b7 Played yesterday", said(25, "2026-12-27"))
        assertEquals("1 hour \u00b7 Played 3 days ago", said(61, "2026-12-25"))
        assertEquals("Played 3 weeks ago", said(0, "2026-12-05"))
        assertEquals("Played in March", said(0, "2026-03-05")); assertEquals("Played in 2023", said(0, "2023-03-05"))
        assertEquals("", said(0, "")); assertEquals("1 minute", said(1, ""))
    }

    @Test fun `going through them all`() {
        val many = all + Game(null, SteamGame("9", 9, "428 Shibuya Scramble", steam = true, released = 1_536_000_000))
        val cards = GameCards(pc, GameState(awake = true))
        val a = Aisle(Source.games(ready = false), GameStock({ many }, card = cards::card), year = { 2026 }) {}
        a.middle = { s -> if (s.part == Aisle.Part.CHIP) a.chips.indexOf(Sieve.entries[s.at]).toFloat() else s.at.toFloat() }
        a.start()
        assertEquals(listOf("428 Shibuya Scramble", "Brotato", "Desktop", "Dota 2", "The Hills", "Mario Kart World"), (0 until a.total).map { a.card(it)!!.title })
        assertEquals("6 games", a.count)
        assertEquals(listOf(Sieve.READY, Sieve.COUCH, Sieve.YEAR, Sieve.SORT), a.chips)
        assertEquals(listOf("#", "B", "D", "H", "M"), GameStock({ many }, card = cards::card).let { s -> var l = emptyList<Letter>(); s.letters(org.json.JSONObject()) { l = it!! }; l.map { it.name } })
        // Up to the buttons, and only what's there to play.
        a.move(Dir.UP); assertEquals(Aisle.Spot(Aisle.Part.CHIP, Sieve.READY.ordinal), a.spot)
        a.act(); assertEquals("4 of 6 games", a.count); assertEquals("Desktop", a.card(0)!!.title)
        a.move(Dir.RIGHT); a.act(); assertEquals("1 of 6 games", a.count); assertEquals("The Hills", a.card(0)!!.title)
        a.act(); a.move(Dir.LEFT); a.act()
        a.move(Dir.RIGHT); a.move(Dir.RIGHT); a.act()
        assertEquals(listOf("2020s", "2010s"), a.options)
        a.act(); assertEquals("Brotato", a.card(0)!!.title); assertEquals(1, a.total)
        // Sorted, those nobody knows it of come last.
        val s = GameStock({ many }, card = cards::card)
        fun by(o: Order): List<String> { var t = emptyList<String>(); s.titles(Source.games(false).ask(Sift(o), 0, 10, true)) { t = it!!.cards.map { c -> c!!.title } }; return t }
        assertEquals(listOf("Brotato", "Dota 2", "428 Shibuya Scramble"), by(Order.LIKED).take(3))
        assertEquals(listOf("Brotato", "428 Shibuya Scramble", "Dota 2"), by(Order.LATEST).take(3))
        assertEquals("Dota 2", by(Order.LAST)[0]); assertEquals("Dota 2", by(Order.MOST)[0])
        assertEquals(4, Aisle(Source.games(ready = true), GameStock({ many }, card = cards::card)) {}.apply { start() }.total)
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
