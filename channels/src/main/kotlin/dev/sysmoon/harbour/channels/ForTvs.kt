package dev.sysmoon.harbour.channels

import com.sun.net.httpserver.HttpExchange
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.categories
import dev.sysmoon.harbour.tv.everyStream
import dev.sysmoon.harbour.tv.data.BbcIplayer
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.StreamQuality
import dev.sysmoon.harbour.tv.data.archiveDays
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.data.streamKey
import dev.sysmoon.harbour.tv.feeds
import dev.sysmoon.harbour.tv.football
import dev.sysmoon.harbour.tv.inList
import dev.sysmoon.harbour.tv.listings
import dev.sysmoon.harbour.tv.mayHave
import dev.sysmoon.harbour.tv.net.Detour
import dev.sysmoon.harbour.tv.net.Far
import dev.sysmoon.harbour.tv.playlists
import dev.sysmoon.harbour.tv.pick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLDecoder

/**
 * For the TVs that have their channels from Silo, whatever Silo can't say about them, or do: what was on, and what's on where Silo doesn't know,
 * recordings, iPlayer, which stream a channel starts from, everything else the provider has, and what's showing the football. See [Far].
 */
class ForTvs(private val tv: Tv, private val silo: Silo, private val streams: Streams, private val vpn: Vpn, private val hints: Hints) {
    /** Only ever a sign of whether it's worth fetching the guide again. */
    @Volatile private var guide = System.currentTimeMillis()
    fun begin(scope: CoroutineScope) { scope.launch { tv.worked.collect { guide = maxOf(guide + 1, System.currentTimeMillis()) } } }

    /** Answers [what], from a TV that has been let in. [picture] is where it should go for one. False if there's no such thing. */
    suspend fun serve(x: HttpExchange, what: String, picture: (String) -> String, zipped: (suspend (java.io.Writer) -> Unit) -> Unit): Boolean {
        val q = x.requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        fun must(key: String) = q[key]?.takeIf { it.isNotEmpty() } ?: throw Said("Something was missing from that: $key")
        fun whole(key: String) = must(key).toLongOrNull() ?: throw Said("That couldn\u2019t be read: $key")
        fun <T> of(kind: KSerializer<T>): T = x.requestBody.readNBytes(MOST + 1).let { if (it.size > MOST) throw Said("That\u2019s too big") else try { Far.json.decodeFromString(kind, String(it)) } catch (e: IllegalArgumentException) { throw Said("That couldn\u2019t be read") } }
        fun <T> say(kind: KSerializer<T>, it: T) = zipped { out -> out.write(Far.json.encodeToString(kind, it)) }

        when (what) {
            "channels" -> { val at = guide; say(Far.Channels.serializer(), Far.Channels(at, tv.db.channels().iplayer().let { theirs -> silo.channels().map { t ->
                val (also, first) = tv.playlists.iplayer(t.channel, theirs)
                channel(t.channel, picture, t.name).let { it.copy(number = t.number, group = t.section, streams = it.streams + if (also) 1 else 0, bbc = first) }
            } })) }
            // One that isn't among those, just as the provider has it.
            "channel" -> say(Far.Channels.serializer(), Far.Channels(0, listOfNotNull(tv.channel(must("id"))?.let { exactly(it, picture) })))
            "play" -> say(Far.Play.serializer(), play(tv.choose(must("id"), q["tried"].orEmpty().split(',').filter { it.isNotEmpty() }.toSet(), q["most"]?.toIntOrNull(), polite = q["polite"] == "true").let { it.stream to it.full }))
            "replay" -> say(Far.Play.serializer(), play(tv.replay(must("id"), whole("start"), whole("stop"), whole("at")) to false))
            "streams" -> say(Far.Streams.serializer(), Far.Streams(tv.feeds(must("id")).map(Far.Stream::of)))
            "pick" -> of(Far.Pick.serializer()).let { tv.pick(it.id, it.stream); tv.channel(it.id)?.let { c -> streams.afresh(c.primaryId ?: c.id) }; say(Far.Streams.serializer(), Far.Streams(tv.feeds(it.id).map(Far.Stream::of))) }
            "well" -> { tv.channel(must("id"))?.let { c -> streams.well(c.primaryId ?: c.id) }; say(Far.Play.serializer(), Far.Play()) }
            "failed" -> of(Far.Pick.serializer()).let { p -> p.stream?.let { tv.failed(p.id, it) }; say(Far.Play.serializer(), Far.Play()) }
            "groups" -> say(Far.Groups.serializer(), Far.Groups(tv.categories().map { Far.Group(it.id, it.name, it.count) }))
            "group" -> say(Far.Channels.serializer(), Far.Channels(0, tv.inList(must("id")).map { exactly(it, picture) }))
            "search" -> say(Far.Channels.serializer(), Far.Channels(0, tv.everyStream(must("q").trim(), 100).map { exactly(it, picture) }))
            "listings" -> of(Far.Wanted.serializer()).let { w -> say(Far.Listings.serializer(), Far.Listings(tv.listings(w.keys, w.from, w.until).mapValues { (_, all) -> all.map { p -> Far.Show.of(p).let { s -> s.copy(picture = s.picture?.let(picture)) } } })) }
            // As they're found: a line each time there are more, with all of them so far.
            "match" -> of(Far.Match.serializer()).let { m -> zipped { out ->
                m.fixture()?.let { f -> tv.mayHave(f, m.together).collect { some ->
                    out.write(Far.json.encodeToString(Far.Leads.serializer(), Far.Leads(some.map { Far.Lead(channel(it.channel, picture), it.score, it.reason, it.group.name, it.name, it.quality, it.country) })) + "\n"); out.flush()
                } }
            } }
            "scores" -> say(Far.Games.serializer(), hints.games(competition(must("of")), java.time.LocalDate.ofEpochDay(whole("from")), whole("days").toInt().coerceIn(0, 31), whole("age").coerceAtLeast(30_000)))
            "teams" -> say(Far.Teams.serializer(), Far.Teams(tv.football.teams(competition(must("of"))).map(Far.Side::of)))
            "ideas" -> say(Far.Ideas.serializer(), hints.ideas(of(Far.Asked.serializer())))
            "showed" -> of(Far.Showed.serializer()).let { s ->
                if (Competition.entries.any { it.name == s.competition }) tv.settings.recordFootballPicks(s.competition, s.rows.take(10).mapNotNull { tv.channel(it)?.streamKey })
                say(Far.Play.serializer(), Far.Play())
            }
            else -> return false
        }
        return true
    }

    private fun competition(name: String) = Competition.entries.firstOrNull { it.name == name } ?: throw Said("There\u2019s no competition called that here")

    private fun channel(c: ChannelEntity, picture: (String) -> String, name: String = c.displayName) =
        Far.Channel(c.id, name, c.skyNumber ?: c.number, c.skySection ?: c.groupTitle, c.epgKey, c.logo?.takeIf { it.startsWith("http") }?.let(picture), StreamQuality.parse(c.name).height, c.streamCount, c.archiveDays, BbcIplayer.isBbc(c.streamUrl))
    /** That very stream, and none of the others it goes with. */
    private fun exactly(c: ChannelEntity, picture: (String) -> String) = channel(c, picture, c.name).copy(group = c.groupTitle, streams = 1, days = c.catchupDays)

    private suspend fun play(found: Pair<Tv.Playable?, Boolean>): Far.Play {
        val s = found.first ?: return Far.Play(full = found.second)
        val round = vpn.on && !s.straight && !Detour.near(s.url.toHttpUrlOrNull()?.host.orEmpty())
        // It would be no use to them, and they can say why.
        if (round && !withContext(Dispatchers.IO) { vpn.up() }) return Far.Play(shut = true)
        return Far.Play(s.id, s.url, round, straight = s.straight)
    }

    private companion object { const val MOST = 256 * 1024 }
}
