package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Lineup
import dev.sysmoon.harbour.tv.net.Far
import dev.sysmoon.harbour.tv.net.SiloTv

/**
 * What to put on, best first: what you follow that's being played, what you'd usually be watching, what's worth a look, and then whatever the big channels have.
 * Each says why it's there. None of it is a guess about anybody else.
 */
internal object Suggest {
    /** [on] is for when the guide here hasn't got it. */
    class Pick(val channel: ChannelEntity, val why: String, val match: String? = null, val on: OnNow? = null)

    const val MOST = 16
    private const val SPORT = 3
    private const val USUAL = 3
    private const val WORTH = 6
    /** As many of one sort of thing as there's any point in offering together. */
    private const val ALIKE = 3
    private const val LEFT_MS = 10 * 60_000L

    /** Nobody wants to be told about these. */
    val OFF_AIR = Regex("""(?i)^\s*(close(down)?|off[ -]?air|teleshopping|to be announced|tba|no (programme|program|information).*|this is bbc.*|programmes? (start|resume).*|void)\s*\.?$""")
    private val LATER = Regex("""\+\s*\d""")

    /** [rows] are the channels here, and [on] what Silo says is on them. */
    fun pick(rows: List<ChannelEntity>, on: List<SiloTv.Airs>, said: Far.Ideas, now: Long): List<Pick> {
        val bad = said.failing.toHashSet()
        val fine = rows.filter { !it.hidden && Lineup.far(it) !in bad && !LATER.containsMatchIn(it.name) }
        val byFar = fine.mapNotNull { c -> Lineup.far(c)?.let { it to c } }.toMap()
        val bySilo = fine.mapNotNull { c -> Lineup.silo(c)?.let { it to c } }.toMap()
        val airs = on.filter { it.start <= now && it.stop > now && !OFF_AIR.containsMatchIn(it.title) }.associateBy { it.channel }
        fun SiloTv.Airs.shown(c: ChannelEntity) = OnNow(c.id, title, start, stop, picture = picture)
        fun airing(c: ChannelEntity) = airs[Lineup.silo(c)]
        /** There's enough of it left to be worth putting on. */
        fun SiloTv.Airs.open() = stop - now >= LEFT_MS && (kind != "movie" || now - start <= (stop - start) / 4)

        val out = LinkedHashMap<String, Pick>()
        val titles = HashSet<String>()
        fun plain(t: String) = t.lowercase().filter(Char::isLetterOrDigit)
        fun add(c: ChannelEntity, why: String, match: String? = null): Boolean {
            val a = airing(c)
            if (c.id in out || a != null && match == null && !titles.add(plain(a.title))) return false
            if (match != null && a != null) titles += plain(a.title)
            out[c.id] = Pick(c, why, match, a?.shown(c))
            return true
        }

        said.sport.mapNotNull { s -> byFar[s.row]?.let { s to it } }.take(SPORT).forEach { (s, c) -> add(c, if (s.sure) s.competition else "May be showing ${s.competition}", s.title) }

        // The very programme they come back for, wherever it's on, and then the channel they tend to have on.
        val again = said.titles.mapTo(HashSet(), ::plain)
        var left = USUAL
        for ((id, a) in airs) if (left > 0 && plain(a.title) in again && a.open()) bySilo[id]?.let { if (add(it, "You often watch this")) left-- }
        for (id in said.usual) if (left > 0) bySilo[id]?.let { c -> if (airing(c)?.open() == true && add(c, "Your usual about now")) left-- }

        val big = said.big.withIndex().associate { (i, row) -> row to i }
        fun worth(a: SiloTv.Airs, c: ChannelEntity): Pair<Int, String>? {
            val (points, why) = when {
                a.premiere -> 6 to "Premiere"
                a.kind == "movie" && (a.stars ?: 0.0) >= 7 -> 5 to "Rated ${"%.1f".format(java.util.Locale.UK, a.stars)}"
                a.kind == "sports" && a.live -> 4 to "Live sport"
                a.new && a.kind != "news" && a.kind != "shopping" -> 4 to "New"
                else -> return null
            }
            return points + (if (Lineup.far(c) in big) 2 else 0) + (if (c.favourite) 2 else 0) to why
        }
        val alike = HashMap<String, Int>()
        left = WORTH
        airs.values.mapNotNull { a -> bySilo[a.channel]?.takeIf { a.open() }?.let { c -> worth(a, c)?.let { Triple(c, a, it) } } }
            .sortedWith(compareBy({ -it.third.first }, { it.first.skyNumber ?: Int.MAX_VALUE }, { it.first.position }))
            .forEach { (c, a, w) -> if (left > 0 && (alike[a.kind.orEmpty()] ?: 0) < ALIKE && add(c, w.second)) { left--; alike.merge(a.kind.orEmpty(), 1, Int::plus) } }

        // Something that's all but over is still what's on BBC One.
        for (row in said.big) if (out.size < MOST) byFar[row]?.let { c -> if (airing(c) != null || airs.isEmpty()) add(c, "Widely watched") }
        return out.values.take(MOST)
    }
}
