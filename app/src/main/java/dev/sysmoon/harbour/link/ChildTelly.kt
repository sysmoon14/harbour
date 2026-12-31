package dev.sysmoon.harbour.link

import dev.sysmoon.harbour.core.Group
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.tv.Feed
import dev.sysmoon.harbour.tv.Theirs
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.theirs

/**
 * Live TV for the child whose profile is [who]. They have favourites and a history of their own, and a channel that isn't theirs is in
 * none of the lists, doesn't come up in a search, has no number, and won't play if something asks for it by name.
 */
class ChildTelly(private val own: OwnTv, private val who: String) : Telly by own {
    private fun <T> ask(what: suspend Theirs.() -> T): T = own.ask { theirs(who).what() }
    private fun theirs(id: String) = ask { channel(id) } != null

    override fun of(child: String) = own.of(child)
    override val raw get() = false

    override fun favourites() = ask { favourites() }.mapIndexed(own::card)
    override fun showing() = with(own) { own.ask { nowOn(theirs(who).favourites()) }.byCard() }
    /** What everybody's watching at ten at night isn't for them. */
    override fun popular() = LiveCards.Popular(emptyList(), emptyMap())
    override fun shelves() = own.shelves(ask { shelves(OwnTv.ROWS, OwnTv.EACH, LiveCards::forChildren) })

    override fun stream(id: String, tried: List<String>, chosen: Boolean, most: Int?): Pair<Stream?, Snag?> = if (theirs(id)) own.stream(id, tried, chosen, most) else null to Snag.NONE
    override fun replay(id: String, show: Show, from: Long) = if (theirs(id)) own.replay(id, show, from) else null

    override fun find(text: String) = ask { find(text) }.map(own::found)
    override fun shown(text: String) = ask { shown(text) }.map(own::found)
    override fun named(text: String) = ask { named(text) }.mapIndexed(own::card)
    override fun later(id: String) = if (theirs(id)) own.later(id) else emptyList()
    override fun about(id: String, start: Long) = if (theirs(id)) own.about(id, start) else ""
    override fun channel(id: String) = if (theirs(id)) own.channel(id) else null
    override fun wanted(said: List<String>) = said.firstNotNullOfOrNull { s -> own.wanted(listOf(s))?.takeIf { theirs(LiveCards.channel(it)) } }

    override fun lists() = ask { lists() }.map { Group(it.id, it.name, it.count) }
    override fun sources() = emptyList<Group>()
    override fun stations(list: String) = ask { inList(list) to stars() }.let { (all, stars) -> all.map { station(it, stars) } }
    override fun numbered(number: Int) = ask { numbered(number) to stars() }.let { (c, stars) -> c?.let { station(it, stars) } }
    override fun station(id: String) = ask { channel(id) to stars() }.let { (c, stars) -> c?.let { station(it, stars) } }
    private fun station(c: ChannelEntity, stars: Set<String>): Station = own.station(c).copy(star = c.id in stars)

    override fun star(id: String, on: Boolean) = ask { star(id, on) }
    override fun watched(id: String) = ask { watched(id) }
    // These are the same for everybody, so they're not a child's to change.
    override fun hide(id: String, on: Boolean) = Unit
    override fun feeds(id: String) = emptyList<Feed>()
    override fun pick(id: String, stream: String?) = Unit
}
