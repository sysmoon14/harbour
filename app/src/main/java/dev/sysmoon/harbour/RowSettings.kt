package dev.sysmoon.harbour

import dev.sysmoon.harbour.core.Arrangement
import dev.sysmoon.harbour.core.Placed
import dev.sysmoon.harbour.core.SiloLayout
import dev.sysmoon.harbour.core.arrangement
import dev.sysmoon.harbour.core.moved
import dev.sysmoon.harbour.core.turned
import dev.sysmoon.harbour.link.SiloLink
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Chooser

/** Which rows each screen has, and in what order. Silo is told about its own, so they're the same on a phone. The rest are this TV's, for whoever is watching. */
class RowSettings(private val chooser: Chooser, private val say: (String) -> Unit) {
    private var tab = 0
    private var all = emptyList<Placed>()
    /** Silo's, as it last had them. */
    private var silo = emptyList<SiloLayout.Shelf>()
    private var whose: String? = null
    private var asked = 0
    /** Something has been changed that hasn't been put into force. */
    private var changed = false

    private fun tabs() = Hub.TABS.indices.filter { it !in Hub.gone && (it == Hub.LIBRARY && Hub.silo.ready || Hub.whole[it].size > 1) }
    val here get() = tabs().isNotEmpty()

    fun open(at: Int = tab) {
        val tabs = tabs()
        chooser.show(TOP, "Rows on the home screen", "For ${Hub.silo.profile?.name ?: "everybody"}", Chooser.Shape.LIST, tabs.map { Choice("$it", Hub.TABS[it]) }, tabs.indexOf(at).coerceAtLeast(0))
    }

    private fun rows(t: Int) {
        tab = t
        whose = Hub.silo.profile?.id
        changed = false
        silo = emptyList()
        if (t != Hub.LIBRARY) return show(Hub.whole[t].map(::placed))
        val mine = ++asked
        Hub.silo.layout { got ->
            if (mine != asked || !chooser.open || chooser.kind != TOP || whose != Hub.silo.profile?.id) return@layout
            if (got == null) return@layout say("Silo isn\u2019t answering")
            silo = got
            val here = Hub.whole[t]
            val carry = got.filter { it.type == SiloLink.CARRY }
            // They're Silo's in the order Silo has them, with whatever Harbour adds where it already is among them.
            val rest = got.filter { it.type != SiloLink.CARRY }.map { Placed("silo:" + it.id, it.title.ifEmpty { "More" }, on = !it.hidden) }
            val ours = here.filter { it.id != Hub.CARRY_ON && SiloLink.section(it.id) == null }
            var out = rest
            for (r in ours) {
                val before = here.subList(0, here.indexOf(r)).lastOrNull { b -> out.any { it.id == b.id } }
                out = out.toMutableList().also { l -> l.add(if (before == null) 0 else l.indexOfFirst { it.id == before.id } + 1, placed(r)) }
            }
            show(if (carry.isEmpty()) out else listOf(Placed(Hub.CARRY_ON, "Carry on", on = carry.any { !it.hidden })) + out)
        }
    }

    private fun placed(r: dev.sysmoon.harbour.core.Row) = Placed(r.id, r.title.ifEmpty { NAMES[tab] ?: r.cards.firstOrNull()?.title ?: "More" }, stays = tab == Hub.LIVE && r.id == "only" || tab == Hub.APPS && r.id == "only")

    private fun show(natural: List<Placed>) {
        val how = Hub.arrangement(tab)
        val by = natural.associateBy { it.id }
        all = how.sort(natural.map { it.id }, Hub.led(tab)).map(by::getValue).map { if (it.id in how.out) it.copy(on = false) else it }
        chooser.show(ROWS, Hub.TABS[tab], "[OK] Show or hide   [Left][Right] Move up or down   [Back] Done", Chooser.Shape.LIST, choices())
    }
    private fun choices() = all.map { Choice(it.id, it.name, if (it.on) "" else "Hidden", turns = true) }

    /** True if it was for here. [by] is where it's to go, or nothing to have it there or not. */
    fun chose(kind: String, choice: Choice, by: Int = 0): Boolean {
        when (kind) {
            TOP -> if (by == 0) rows(choice.id.toInt())
            ROWS -> {
                val next = if (by == 0) all.turned(choice.id) else all.moved(choice.id, by)
                if (next == all) { if (by == 0) say(if (all.any { it.id == choice.id && it.stays }) "That one has to stay" else "There has to be one row") }
                else { all = next; changed = true; chooser.fill(choices()) }
            }
            else -> return false
        }
        return true
    }

    /** Back. True if it was for here. */
    fun back(kind: String): Boolean { if (kind != ROWS) return false; done(); open(tab); return true }

    /** Puts it into force. It's all at once, so that Silo is only told the once. */
    fun done() {
        if (!changed) return
        changed = false
        // Somebody else's rows by now.
        if (whose != Hub.silo.profile?.id) return
        val how = all.arrangement()
        // Whether Silo's own are there is for Silo to say.
        Hub.arrange(tab, if (tab == Hub.LIBRARY) Arrangement(how.order, how.out.filterTo(HashSet()) { it != Hub.CARRY_ON && SiloLink.section(it) == null }) else how)
        if (tab != Hub.LIBRARY) return
        val by = silo.associateBy { it.id }
        val want = all.flatMap { p -> if (p.id == Hub.CARRY_ON) silo.filter { it.type == SiloLink.CARRY }.map { it.copy(hidden = !p.on) } else listOfNotNull(SiloLink.section(p.id)?.let(by::get)?.copy(hidden = !p.on)) }
        if (want == silo) return
        Hub.silo.put(silo, want) { ok -> if (!ok) say("Silo couldn\u2019t save that") }
    }

    companion object {
        const val TOP = "rows"
        const val ROWS = "rows.one"
        private val NAMES = mapOf(Hub.LIVE to "Your channels", Hub.APPS to "Your apps", Hub.MUSIC to "Played lately", Hub.GAMES to "Your PC")
    }
}
