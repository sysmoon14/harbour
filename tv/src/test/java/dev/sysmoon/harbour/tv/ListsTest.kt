package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.GroupSummary
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListsTest {
    private val sky = listOf(GroupSummary("Entertainment", 40), GroupSummary("Kids", 12))
    private val groups = listOf("UK", "Films", "Empty")
    private val counts = mapOf("UK" to 90, "Films" to 30)
    private fun ids(l: List<Listed>) = l.map { it.id }

    @Test fun `yours first, then everything, then the provider's groups`() {
        val l = Lists.all(5, 2, 120, emptyList(), emptySet(), groups, counts)
        assertEquals(listOf("mine", "recent", "all", "group:UK", "group:Films"), ids(l))
        assertEquals(listOf(5, 2, 120, 90, 30), l.map { it.count })
    }

    @Test fun `a Sky layout takes the place of the groups, but for any that were asked for`() {
        val l = Lists.all(0, 0, 120, sky, setOf("Films"), groups, counts)
        assertEquals(listOf("all", "sky:Entertainment", "sky:Kids", "group:Films"), ids(l))
        assertEquals("only what the layout has", 52, l[0].count)
    }

    @Test fun `what somebody has put together goes first, unless it's only a group again`() {
        val mine = listOf(Listed(Lists.collection("a"), "Film Night", 3), Listed(Lists.collection("b"), "kids", 12), Listed(Lists.collection("c"), "Entertainment", 4))
        assertEquals(listOf("all", "collection:a", "collection:c", "sky:Entertainment", "sky:Kids"), ids(Lists.all(0, 0, 120, sky, emptySet(), groups, counts, mine)))
        assertEquals("a", Lists.collected("collection:a")); assertNull(Lists.collected("sky:Kids"))
    }

    @Test fun `with no channels there's nothing to choose from`() = assertEquals(emptyList<Listed>(), Lists.all(0, 0, 0, emptyList(), emptySet(), emptyList(), emptyMap()))

    @Test fun `a list's name says what it is, whatever is in it`() {
        assertEquals("Kids", Lists.section(Lists.sky("Kids")))
        assertEquals("sky:odd: name", Lists.named(Lists.group("sky:odd: name")))
        assertEquals(7L to "UK: Sport", Lists.category(Lists.source(7, "UK: Sport")))
        assertEquals("one with no category", 7L to null, Lists.category(Lists.source(7, null)))
        assertNull(Lists.category("source:x:y"))
        assertNull(Lists.section("all")); assertNull(Lists.named("all")); assertNull(Lists.category("all"))
    }

    @Test fun `overlapping guides make one row`() {
        fun show(start: Long, stop: Long, title: String) = ProgrammeEntity("k", start, stop, title, null, 1)
        val l = tidy(listOf(show(120, 150, "Drama"), show(0, 300, "To be announced"), show(90, 120, "Quiz"), show(121, 150, "Drama"), show(200, 230, "News")))
        assertEquals(listOf("To be announced" to 90L, "Quiz" to 120L, "Drama" to 150L, "News" to 230L), l.map { it.title to it.stop })
        assertEquals("starting when the guide says, as that's what a reminder goes by", listOf(0L, 90L, 120L, 200L), l.map { it.start })
    }
}
