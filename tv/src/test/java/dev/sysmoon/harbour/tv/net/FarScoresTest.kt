package dev.sysmoon.harbour.tv.net

import dev.sysmoon.harbour.PretendDoor
import dev.sysmoon.harbour.tv.data.Competition
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The scores, by way of Harbour channels, and as they were when it isn't there. */
class FarScoresTest {
    @get:Rule val folder = TemporaryFolder()
    private val today = LocalDate.now()
    private fun noon(day: Long) = today.plusDays(day).atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun side(name: String) = """{"id":"$name","name":"$name","short":"$name","abbr":"$name"}"""
    private fun game(id: String, day: Long, more: String = "") = """{"id":"$id","kickoff":${noon(day)},"home":${side("Leeds")},"away":${side("Everton")},"state":"UPCOMING"$more}"""
    @Volatile private var says: Pair<Int, String> = 200 to """{"games":[]}"""
    private val door = PretendDoor { path, _ -> if (path.startsWith("/tv/")) says else null }
    @After fun close() = door.close()
    private fun scores() = FarScores(FarTv(OkHttpClient()) { FarTv.Link("http://127.0.0.1:${door.port}", "sesame", false) }, folder.root)
    private val league = Competition.PREMIER_LEAGUE

    @Test fun `what was said is kept for when nobody answers`() = runBlocking {
        val it = scores()
        assertNull(it.saved(league, today, 3))
        says = 503 to "{}"
        it.refresh(league, today, 3, 0).let { a -> assertFalse(a.known); assertNotNull(a.error) }
        says = 200 to """{"games":[${game("m1", 0, ""","homeScore":"1","awayScore":"0","note":"Final"""")},${game("m2", 2)}]}"""
        it.refresh(league, today, 3, 0).let { a -> assertTrue(a.known); assertNull(a.error); assertEquals(listOf("m1", "m2"), a.fixtures.map { f -> f.id }); assertEquals("Final", a.fixtures[0].note) }
        // Another start, with nobody there.
        says = 503 to "{}"
        val again = scores()
        again.refresh(league, today, 3, 0).let { a -> assertTrue(a.known); assertNotNull(a.error); assertEquals(listOf("m1", "m2"), a.fixtures.map { f -> f.id }) }
        assertEquals("only the days that were asked for", listOf("m2"), again.saved(league, today.plusDays(1), 2)!!.map { f -> f.id })
        // It has been called off since, and is on another day.
        says = 200 to """{"games":[${game("m2", 3)}]}"""
        again.refresh(league, today, 3, 0); assertEquals(listOf("m2"), again.saved(league, today, 3)!!.map { f -> f.id }); assertEquals(noon(3), again.saved(league, today, 3)!!.single().kickoff)
    }
}
