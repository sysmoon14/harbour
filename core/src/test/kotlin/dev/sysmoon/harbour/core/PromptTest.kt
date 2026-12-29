package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PromptTest {
    private fun keys(s: String) = Prompt.parts(s).filter { it.key }.map { it.text }

    @Test fun `without the buttons, only what else there is to say`() {
        assertEquals(listOf("", "Next at 20:00: News", "Leaves in 3 days", ""), listOf("[OK] Details   Hold [OK] More", "Next at 20:00: News", "Leaves in 3 days   Hold [OK] Keep", "").map(Prompt::bare))
    }

    @Test fun `buttons are picked out from the words`() {
        assertEquals(listOf(Prompt.Part("OK", true), Prompt.Part(" Play   Hold ", false), Prompt.Part("OK", true), Prompt.Part(" More", false)), Prompt.parts("[OK] Play   Hold [OK] More"))
        assertEquals(listOf("Left", "Right", "Back"), keys("[Left][Right] Move   [Back] Done"))
        assertTrue(Prompt.has("[Mic] Try again")); assertFalse(Prompt.has("OK tells you more"))
        // A title can have brackets in it, and it's only ever a title.
        assertFalse(Prompt.has("Next at 21:00: Film [S] (1998)")); assertEquals(emptyList<String>(), keys("[OK then]"))
        assertEquals(emptyList<Prompt.Part>(), Prompt.parts(""))
    }

    @Test fun `as words, where nothing can be drawn`() {
        assertEquals("OK: Play. Hold OK: More", Prompt.plain("[OK] Play   Hold [OK] More"))
        assertEquals("Left and Right: Move", Prompt.plain("[Left][Right] Move"))
        assertEquals("I didn't catch that. Microphone: Try again", Prompt.plain(Heard.NOTHING))
        assertEquals("Nothing to press", Prompt.plain("Nothing to press"))
    }

    @Test fun `what there's no room for goes a whole prompt at a time`() {
        val s = "[OK] Watch   [Right] What's on now   Hold [OK] More"
        val wide = { t: String -> t.length.toFloat() }
        assertEquals(s, Prompt.fit(s, 100f, wide))
        assertEquals("[OK] Watch   [Right] What's on now", Prompt.fit(s, 40f, wide))
        assertEquals("[OK] Watch", Prompt.fit(s, 20f, wide)); assertEquals("the first is always there", "[OK] Watch", Prompt.fit(s, 2f, wide))
        assertEquals("[OK] Watch   [Back] Lists", Prompt.line("[OK] Watch", "", "[Back] Lists"))
    }

    /** Anything that asks for a button names it the one way, or it would be the one place it isn't drawn. */
    @Test fun `no wording anywhere has a button that's only written`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() || File(it, "settings.gradle").exists() }
        val loose = Regex("(?<![\\[\\w])(OK|Guide button|Left and right|Up and down|left and right|up and down)(?![]\\w])|\\b([Pp]ress|[Hh]old) (Back|Home|OK|Guide|Up|Down|Left|Right)\\b")
        val said = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
        val found = listOf("core/src/main", "app/src/main").flatMap { File(root, it).walkTopDown().filter { f -> f.extension == "kt" } }.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> !l.trim().startsWith("*") && !l.trim().startsWith("//") && "Log." !in l }
                .flatMap { (n, l) -> said.findAll(l.substringBefore("//")).map { it.groupValues[1] }.filter { ' ' in it && loose.containsMatchIn(Regex("\\[\\w+]").replace(it, "")) }.map { "${f.name}:${n + 1}: $it" } }
        }
        assertEquals("", found.joinToString("\n"))
    }
}
