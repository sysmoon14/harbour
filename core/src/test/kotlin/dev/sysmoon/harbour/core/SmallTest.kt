package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SmallTest {
    private val all = Toys.list("sea day\nfarm day\n\nmoon night\n")

    @Test fun `the list says when each is for`() {
        assertEquals(listOf(Toy("sea", true, false), Toy("farm", true, false), Toy("moon", false, true)), all)
        val always = Toys.list("star any\nmoon night")
        for (hour in listOf(3, 12, 20)) assertEquals("star", Toys.next(always, hour, "moon", keep = false)!!.name)
        assertEquals("up all day and all night", "star", Toys.next(always, 20, "star", keep = true)!!.name)
    }

    @Test fun `sleepy scenes only in the evening, and never the same twice running`() {
        for (hour in 0..23) repeat(20) { n ->
            val toy = Toys.next(all, hour, "sea", keep = false, random = Random(n))!!
            assertEquals("at $hour", if (hour >= 18 || hour < 6) "moon" else "farm", toy.name)
        }
        assertEquals("the only one for the night stays", "moon", Toys.next(all, 20, "moon", keep = false)!!.name)
    }

    @Test fun `opening puts the last one back, unless it's the wrong time of day`() {
        assertEquals("sea", Toys.next(all, 10, "sea", keep = true)!!.name)
        assertEquals("moon", Toys.next(all, 19, "sea", keep = true)!!.name)
        assertFalse(Toys.next(all, 7, "moon", keep = true)!!.night)
        assertNull(Toys.next(emptyList(), 7, null, keep = true))
        assertEquals("only day ones is better than nothing", "sea", Toys.next(all.take(1), 22, null, keep = false)!!.name)
    }

    private fun title(type: String, position: Double = 0.0, progress: Float = -1f, target: String = "x") =
        Card("silo:1", CardKind.TITLE, "Bluey", "Silo", "2021 \u00b7 PG \u00b7 Family", "[OK] Play   Hold [OK] More", position = position, progress = progress, target = target, silo = SiloFacts("1", type))

    @Test fun `short words for films and shows`() {
        assertEquals("Film", Small.about(title("movie"))); assertEquals("Have a look", Small.does(title("movie")))
        assertEquals("Lots of episodes", Small.about(title("series"))); assertEquals("See the episodes", Small.does(title("series", target = "")))
        assertEquals("The next episode", Small.about(title("episode")))
        val on = title("episode", position = 240.0, progress = 240f / 420f)
        assertEquals("3 minutes left", Small.about(on)); assertEquals("See the episodes", Small.does(on))
    }

    @Test fun `time left in whole words`() {
        assertEquals("1 minute left", Small.left(12.0)); assertEquals("1 minute left", Small.left(61.0)); assertEquals("14 minutes left", Small.left(840.0))
        assertEquals("1 hour left", Small.left(3600.0)); assertEquals("1 hour 1 minute left", Small.left(3660.0)); assertEquals("2 hours 5 minutes left", Small.left(7500.0))
    }

    @Test fun `short words for everything else`() {
        assertEquals("On now: Hey Duggee", Small.about(Card("f", CardKind.CHANNEL, "CBeebies", LiveCards.SOURCE, "Until 10:30", "[OK] Watch", now = "Hey Duggee")))
        assertEquals("", Small.about(Card("f", CardKind.CHANNEL, "CBeebies", LiveCards.SOURCE, hint = "[OK] Watch")))
        assertEquals("12 to choose from", Small.about(Card("c", CardKind.COLLECTION, "Pixar", "Silo", "12 titles", "[OK] Open")))
        assertEquals("", Small.about(Card("c", CardKind.COLLECTION, "Pixar", "Silo", "Collection", "[OK] Open")))
        assertEquals("Open", Small.does(Card("a", CardKind.APP, "Silo", "App", hint = "[OK] Open   Hold [OK] Options")))
        assertEquals("Watch", Small.does(LiveCards.links.first { it.id == LiveCards.LAST }))
        fun link(hint: String) = Small.does(Card("l", CardKind.LINK, "It", LiveCards.SOURCE, hint = hint))
        assertEquals("Open", link("[OK] Open")); assertEquals("Details", link("[OK] Details   [OK][OK] Play")); assertEquals("Set up", link("[OK] Set up"))
        assertEquals("Switch", link("[OK] Switch"))
        val moving = Card("a", CardKind.APP, "Silo", "App", hint = "[Left][Right] Move   [OK] Done")
        assertEquals("instructions are left alone", moving.hint, Small.does(moving)); assertFalse(Small.presses(moving))
    }
}
