package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class WhatsOnTest {
    // ---- What favourites are showing

    @Test
    fun favouritesSayWhatIsOnAndWhatFollows() {
        fun channel(id: String, tvg: String?) = ChannelEntity(id, 1, id, tvg, null, null, "http://x/$id", 0, null, favourite = true)
        fun show(key: String, start: Long, stop: Long, title: String) = ProgrammeEntity(key, start * 60_000, stop * 60_000, title, null, 1)
        val now = 100 * 60_000L
        val on = nowOn(
            listOf(channel("one", "one.uk"), channel("no-guide", null), channel("off air", "off.uk"), channel("two", "two.uk"), channel("Film Channel", null)),
            listOf(
                show("one.uk", 60, 100, "Ended this second"), show("one.uk", 100, 130, "News"), show("one.uk", 130, 160, "Drama"),
                show("off.uk", 160, 200, "Later"),
                // Two guides that disagree: the later start is the more precise one.
                show("two.uk", 0, 300, "To be announced"), show("two.uk", 90, 120, "Quiz"), show("two.uk", 180, 200, "After a gap"),
                show("Film Channel", 50, 150, "A film"),
            ), now,
        )
        assertEquals(listOf("one", "two", "Film Channel"), on.map { it.id })
        assertEquals(OnNow("one", "News", 100 * 60_000L, 130 * 60_000L, "Drama", 160 * 60_000L), on[0])
        assertEquals("Quiz", on[1].title)
        assertNull("a gap isn't next", on[1].next)
        assertEquals("A film", on[2].title)
    }

    // ---- What's on later, for setting reminders

    @Test
    fun laterStartsWithWhatIsOnAndListsEachSlotOnce() {
        fun show(start: Long, stop: Long, title: String) = ProgrammeEntity("one.uk", start * 60_000, stop * 60_000, title, null, 1)
        val now = 100 * 60_000L
        val listings = listOf(
            show(60, 100, "Ended this second"), show(0, 300, "To be announced"), show(90, 120, "Quiz"),
            // A second guide with the same programme a minute out, and one that starts half-way through it.
            show(120, 150, "Drama"), show(121, 150, "Drama"), show(130, 150, "Drama, part two"),
            show(180, 200, "After a gap"), show(200, 230, "News"),
        )
        val all = later(listings, setOf(180 * 60_000L), now, 12)
        assertEquals(listOf("Quiz", "Drama", "After a gap", "News"), all.map { it.title })
        assertEquals(listOf(false, false, true, false), all.map { it.reminder })
        assertEquals(listOf("Quiz", "Drama"), later(listings, emptySet(), now, 2).map { it.title })
        // Nothing on just now, but something later.
        assertEquals(listOf("News"), later(listOf(show(200, 230, "News")), emptySet(), now, 12).map { it.title })
    }

    // ---- Answers kept until something changes (the shortlist for /popular/now)

    @Test
    fun anAnswerIsWorkedOutOnceUntilItIsForgotten() = runBlocking {
        val runs = AtomicInteger()
        val kept = Kept { delay(20); runs.incrementAndGet() }
        assertEquals(listOf(1, 1, 1), List(3) { async(Dispatchers.Default) { kept.get() } }.awaitAll())
        kept.forget()
        assertEquals(2, kept.get())
        assertEquals(2, kept.get())
    }

    @Test
    fun anAnswerOutOfDateBeforeItIsReadyIsNotKept() = runBlocking {
        val runs = AtomicInteger()
        val kept = Kept { runs.incrementAndGet().also { delay(200) } }
        val first = async(Dispatchers.Default) { kept.get() }
        delay(80)
        kept.forget() // the channels changed while they were being read
        assertEquals(1, first.await())
        assertEquals(2, kept.get())
    }

    @Test
    fun whatIsOnBringsItsPictureAndTheNextOnes() {
        fun show(start: Long, title: String, picture: String?) = ProgrammeEntity("one.uk", start * 60_000, (start + 30) * 60_000, title, null, 1, picture = picture)
        val on = nowOn(listOf(ChannelEntity("one", 1, "one", "one.uk", null, null, "http://x/one", 0, null, favourite = true)), listOf(show(90, "News", "http://p/news"), show(120, "Drama", "http://p/drama"), show(150, "Quiz", null)), 100 * 60_000L).single()
        assertEquals("http://p/news" to "http://p/drama", on.picture to on.nextPicture)
    }
}
