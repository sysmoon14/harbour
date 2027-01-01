package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class KeptTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = folder.root.resolve("channels.json")
    private val last get() = folder.root.resolve("channels.json.last")
    private val damaged get() = folder.root.resolve("channels.json.damaged")

    @Test fun itRemembers() {
        val first = Kept(file).now
        assertEquals("from the start", first, Kept(file).now)
        Kept(file).change { it.copy(ask = true) }
        assertEquals(first.copy(ask = true), Kept(file).now)
        assertEquals("nothing left lying about", setOf("channels.json", "channels.json.last"), folder.root.list()!!.toSet())
    }

    @Test fun askingTheProviderFirstIsOffUntilSomebodyWantsIt() {
        Kept(file)
        file.writeText(file.readText().replace("\"ask_first\":false", "\"ask\":true"))
        assertTrue("as it was written down before", "\"ask\":true" in file.readText())
        assertEquals(false, Kept(file).now.ask)
        Kept(file).change { it.copy(ask = true) }
        assertEquals(true, Kept(file).now.ask)
    }

    /** Some file systems keep the new name and lose what was in it, or leave it full of nothing. */
    @Test fun aSaveThatNeverReachedTheDiskCostsOnlyThatSave() {
        for (rest in listOf("", "\u0000".repeat(300), """{"key":"abc","tok""")) {
            folder.root.listFiles()!!.forEach { it.delete() }
            val kept = Kept(file); val first = kept.now
            kept.change { it.copy(football = true) }; kept.change { it.copy(ask = true) }
            file.writeText(rest)
            val after = Kept(file)
            assertEquals("the one before", first.copy(football = true), after.now)
            assertEquals("and what was there is still to be had", rest, damaged.readText())
            // It goes on from there as if nothing had happened.
            after.change { it.copy(ask = true) }
            assertEquals(first.copy(football = true, ask = true), Kept(file).now)
        }
    }

    @Test fun thePowerCanGoBetweenTheTwo() {
        val kept = Kept(file); kept.change { it.copy(ask = true) }; val had = kept.now
        kept.change { it.copy(football = true) }
        file.delete()
        assertEquals(had, Kept(file).now)
    }

    @Test fun withNothingToGoBackToItStartsAgainRatherThanNotAtAll() {
        val kept = Kept(file); val first = kept.now; kept.change { it.copy(ask = true) }
        file.writeText(""); last.writeText("")
        val after = Kept(file)
        assertNotEquals(first.token, after.now.token)
        assertTrue(damaged.exists()); assertEquals("and that's kept now", after.now, Kept(file).now)
        assertTrue("it says so", "Starting again" in Logs.dump())
    }

    /** That's most likely who owns the folder, which can be put right. A new PIN and new addresses would only be more to put right. */
    @Test fun oneThatCannotBeOpenedIsLeftAlone() {
        file.mkdir()
        assertThrows(IOException::class.java) { Kept(file) }
        assertTrue(file.exists()); assertFalse(damaged.exists())
    }
}
