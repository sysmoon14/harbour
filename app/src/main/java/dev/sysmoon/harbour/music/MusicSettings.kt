package dev.sysmoon.harbour.music

import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.link.MusicLink
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Chooser

/** Music in the TV's own settings. Signing in needs a keyboard, so that's done from a phone. Main thread. */
class MusicSettings(private val chooser: Chooser, private val phone: () -> Unit) {
    /** In a few words, for the line that opens it. */
    val line get() = if (!Hub.music.set) "Not set up" else if (!Hub.music.here) "Not for ${Hub.silo.profile?.name ?: "this profile"}" else if (Hub.music.trouble.isNotEmpty()) "Needs attention" else "On"

    fun open(at: String = "") {
        if (!Hub.music.set) return phone()
        chooser.show(TOP, "Music", said(), Chooser.Shape.LIST, rows(), rows().indexOfFirst { it.id == at }.coerceAtLeast(0))
    }

    private fun said() = Hub.music.trouble.ifEmpty { if (Hub.music.up) "This TV is ${Hub.music.called()} to the rest of the house" else MusicLink.NOBODY }

    private fun rows(): List<Choice> {
        val gone = Hub.music.speakers.count { it.id in Hub.music.hidden }
        return listOfNotNull(
            Choice("late", "Play ahead by", if (Hub.music.delay == 0) "Nothing" else "${Hub.music.delay} ms", turns = true),
            if (Hub.music.speakers.isEmpty()) null else Choice(SHOWN, "Speakers to offer", if (gone == 0) "All of them" else "${Hub.music.speakers.size - gone} of ${Hub.music.speakers.size}"),
            Choice("phone", "Set up from your phone", "Who has music here"))
    }

    private fun speakers() = Hub.music.speakers.sortedBy { it.name.lowercase() }.map { Choice(it.id, it.name, if (it.id in Hub.music.hidden) "Hidden" else "Offered", turns = true) }

    /** False if it wasn't one of these. [by] is which way they went through what it can be. */
    fun chose(kind: String, c: Choice, by: Int = 1): Boolean {
        when (kind) {
            TOP -> when (c.id) {
                // For a sound system that takes its time: what this TV plays is sent that much sooner, so that it's heard with the rest.
                "late" -> { Hub.music.delay = (Hub.music.delay + by * STEP).let { if (it > MOST) 0 else if (it < 0) MOST else it }; chooser.update(rows()) }
                SHOWN -> chooser.show(SHOWN, "Speakers to offer", "[OK] Change   [Back] Done", Chooser.Shape.LIST, speakers())
                "phone" -> { chooser.close(); phone() }
            }
            SHOWN -> { Hub.music.hide(c.id, c.id !in Hub.music.hidden); chooser.update(speakers()) }
            else -> return false
        }
        return true
    }

    /** True when there was a list to go back to. */
    fun back(kind: String): Boolean { if (kind != SHOWN) return false; open(at = SHOWN); return true }

    companion object {
        const val TOP = "music"
        private const val SHOWN = "music speakers"
        private const val STEP = 20
        private const val MOST = 600
    }
}
