package dev.sysmoon.harbour.tv.home

import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.data.MqttConfig
import dev.sysmoon.harbour.tv.play.StreamChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted

// Home Assistant's half of live TV, as whoever has the screens needs it.

val Tv.home: Flow<MqttConfig> get() = settings.mqtt
suspend fun Tv.home(): MqttConfig = settings.mqtt()
suspend fun Tv.setHome(to: MqttConfig) { settings.setMqtt(to) }
suspend fun Tv.known(): Known? = settings.homeAs()?.let { (id, name) -> Known(id, name) }
suspend fun Tv.keep(me: Known) { settings.setHomeAs(me.id, me.name) }

/** What the app adds to what the engine knows already. */
class Side(
    val version: String,
    val page: () -> String?,
    val quality: () -> Quality?,
    val sleeps: StateFlow<Long>,
    val update: Flow<Version>,
    val crash: () -> Crash?,
    val events: Flow<String>,
    val hands: Hands,
)

/** Does what Home Assistant asks. From any thread. */
interface Hands {
    /** Puts the channel called [id] on, wherever they are. */
    fun watch(id: String)
    /** Has the channel that's on play from another of its streams, now that it's been chosen. */
    fun retune(id: String)
    /** One of [KEYS]. */
    fun press(key: String)
    fun sleep(minutes: Int)
    /** [look]: only sees whether there's a new version. */
    fun update(look: Boolean)

    companion object { val KEYS = setOf("up", "down", "stop", "pause", "previous_channel", "live") }
}

/** This TV, for Home Assistant. */
fun Tv.bridge(self: Self, side: Side, network: Flow<Int>, scope: CoroutineScope): Bridge {
    val streams = playing.map { it.channel to it.stream?.id }.distinctUntilChanged { a, b -> a.first?.id == b.first?.id && a.second == b.second }.map { (c, _) -> c?.let { streams(it) }.orEmpty() }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    return Bridge(self, Facts(side.version, side.page, db.channels().observeFavourites().map { all -> all.map { it.name }.distinct() }, playing, streams, side.quality, side.sleeps, reminders.reminders, reminders.fired, nextMatch(),
        side.update, side.crash, side.events) { what, how -> asked(what, how, streams.value, side.hands) }, network)
}

private suspend fun Tv.asked(what: String, how: String, streams: List<ChannelEntity>, hands: Hands) {
    when (what) {
        // One of yours by its very name first, as a channel may be called 5.
        "channel" -> if (how != Payloads.NO_CHANNELS) (favourites().firstOrNull { it.name == how } ?: wanted(how))?.let { hands.watch(it.id) }
        "play" -> wanted(how)?.let { hands.watch(it.id) }
        "stream" -> playing.value.channel?.let { c ->
            val to = if (how == StreamChoice.AUTOMATIC) null else (streams.getOrNull(StreamChoice.labels(streams).indexOf(how)) ?: return).id
            settings.setPinnedStream(c.primaryId ?: c.id, to)
            if (to != null) settings.setStreamFailures(to, emptyList(), keepAfter = 0)
            hands.retune(c.id)
        }
        "key" -> press(how)?.let(hands::press)
        "sleep" -> how.toFloatOrNull()?.let { hands.sleep(it.toInt().coerceIn(0, 24 * 60)) }
        "update" -> hands.update(look = how == "check")
    }
}

/** The button meant, by any of the names it goes by. */
internal fun press(name: String): String? = when (name.lowercase().trim()) {
    "up", "channel_up", "next" -> "up"
    "down", "channel_down", "prev", "previous" -> "down"
    "stop" -> "stop"
    "pause", "play_pause", "toggle" -> "pause"
    "last", "previous_channel" -> "previous_channel"
    "live" -> "live"
    else -> null
}

/** The channel meant by "tvg:BBCOne.uk", "id:3fa2\u2026", "number:101", "101", or its name. */
suspend fun Tv.wanted(said: String): ChannelEntity? {
    val s = said.trim()
    return when {
        s.isEmpty() -> null
        s.startsWith("tvg:") -> db.channels().byTvgId(s.removePrefix("tvg:"))
        s.startsWith("id:") -> channel(s.removePrefix("id:"))
        s.startsWith("name:") -> called(s.removePrefix("name:"))
        s.startsWith("number:") -> s.removePrefix("number:").toIntOrNull()?.let { db.channels().byShownNumber(it).firstOrNull() }
        s.toIntOrNull() != null -> db.channels().byShownNumber(s.toInt()).firstOrNull()
        else -> called(s)
    }
}

/** Your clubs' next match, looked for again every quarter of an hour, with how many clubs you have. */
private fun Tv.nextMatch(): Flow<Pair<Fixture?, Int>> {
    val round = flow { while (true) { emit(Unit); delay(15 * 60_000L) } }
    return combine(settings.myTeams.distinctUntilChanged(), settings.competitions.distinctUntilChanged(), round) { teams, some, _ -> teams to some }.map { (teams, some) ->
        val now = System.currentTimeMillis()
        val all = if (teams.isEmpty()) emptyList() else Competition.enabled(some).flatMap { c -> runCatching { football.fixtures(c, FootballData.today(), 7) }.getOrDefault(emptyList()) }
        all.filter { (it.home.id in teams || it.away.id in teams) && it.isAhead(now) }.minByOrNull { it.kickoff } to teams.size
    }
}
