package dev.sysmoon.harbour.tv.home

import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.MqttConfig
import dev.sysmoon.harbour.tv.data.Reminder
import dev.sysmoon.harbour.tv.play.NowPlaying
import dev.sysmoon.harbour.tv.play.StreamChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** What Home Assistant is told, and who does what it asks. */
class Facts(
    val version: String,
    /** Where this TV's own page is, if it's open. */
    val page: () -> String? = { null },
    val favourites: Flow<List<String>> = flowOf(emptyList()),
    val playing: StateFlow<NowPlaying> = MutableStateFlow(NowPlaying()),
    /** Those of the channel that's on. */
    val streams: StateFlow<List<ChannelEntity>> = MutableStateFlow(emptyList()),
    val quality: () -> Quality? = { null },
    /** When it goes off by itself, or 0. */
    val sleeps: StateFlow<Long> = MutableStateFlow(0L),
    val reminders: Flow<List<Reminder>> = flowOf(emptyList()),
    val due: Flow<Reminder> = emptyFlow(),
    /** Your clubs' next match, and how many clubs you have. */
    val match: Flow<Pair<Fixture?, Int>> = flowOf(null to 0),
    val update: Flow<Version> = flowOf(Version(version)),
    val crash: () -> Crash? = { null },
    /** What has just happened, as it's to be said. */
    val events: Flow<String> = emptyFlow(),
    /** Something asked for, one at a time and in order. */
    val asked: suspend (what: String, how: String) -> Unit = { _, _ -> },
)

/** Whether it's connected to Home Assistant's broker, since when, and what's wrong if it isn't. */
data class Link(val up: Boolean, val since: Long, val trouble: String = "")

/** Who this TV is to Home Assistant, and what else may already be speaking for it. */
interface Self {
    /** Null the first time. */
    suspend fun kept(): Known?
    suspend fun keep(me: Known)
    /** What it's to be called if it's new there. */
    val name: String
    /** What Ferry called it, if this TV had that before. */
    val was: String? get() = null
    /** Asks Ferry to leave this to Harbour. False when it's here, and there's no telling whether it has. */
    suspend fun alone(): Boolean = true
}

/**
 * This TV in Home Assistant: what's on, and buttons to change it. It's made there by itself, through the broker both of them use, and
 * is the very same one that Ferry made if that was here before.
 */
class Bridge(private val self: Self, private val facts: Facts, private val network: Flow<Int> = flowOf(0)) {
    private val _link = MutableStateFlow<Link?>(null)
    /** Null while it's off. */
    val link: StateFlow<Link?> = _link

    /** For as long as it's let. */
    suspend fun run(where: Flow<MqttConfig>) = where.distinctUntilChanged().collectLatest { cfg ->
        _link.value = null
        if (cfg.enabled && cfg.host.isNotBlank()) stay(cfg)
    }

    private suspend fun stay(cfg: MqttConfig) = coroutineScope {
        val nets = MutableStateFlow(0)
        launch { network.collect { nets.value = it } }
        val retry = Retry()
        _link.value = Link(false, System.currentTimeMillis())
        while (true) {
            val seen = nets.value
            var link: MqttLink? = null
            val why = try {
                val me = who(cfg)
                link = MqttLink(cfg, "ferry-${me.id}")
                talk(link, cfg, me, nets) { retry.connected(); _link.value = Link(true, System.currentTimeMillis()) }
            } catch (e: Throwable) {
                currentCoroutineContext().ensureActive()
                // What ended it says more than whatever was being said at the time.
                MqttLink.reason(link?.lost?.takeIf { it.isCompleted }?.await()?.takeIf { it !is Closed } ?: e, cfg)
            }
            Logs.w("Home", "Home Assistant: $why")
            _link.value.let { was -> _link.value = Link(false, if (was?.up == false) was.since else System.currentTimeMillis(), why) }
            // Another go the moment there's a network again.
            withTimeoutOrNull(retry.next()) { nets.first { it != seen } }
        }
    }

    /** Finds out who this TV is, and makes sure that nothing else is saying it's the same one. */
    private suspend fun who(cfg: MqttConfig): Known {
        val alone = self.alone()
        self.kept()?.let { if (alone) return it }
        val (all, up) = around(cfg)
        val me = self.kept() ?: mine(all, self.was) ?: Known(UUID.randomUUID().toString().take(8), self.name)
        if (!alone && me.id in up) throw IOException(BOTH)
        self.keep(me)
        return me
    }

    /** The TVs that the broker has been told of, and which of those say they're on. */
    private suspend fun around(cfg: MqttConfig): Pair<List<Known>, Set<String>> {
        val link = MqttLink(cfg, "harbour-" + UUID.randomUUID().toString().take(8))
        val all = ConcurrentHashMap<String, Known>()
        val up = ConcurrentHashMap.newKeySet<String>()
        try {
            link.connect()
            val hear = { h: MqttLink.Heard ->
                if (h.topic.endsWith("/availability")) { if (h.text == MqttLink.ONLINE) up += h.topic.removeSuffix("/availability").substringAfterLast('/') } else Payloads.known(h.text)?.let { all[it.id] = it }
                Unit
            }
            link.subscribe("${cfg.discoveryPrefix}/sensor/+/state/config", hear)
            link.subscribe("${cfg.baseTopic}/+/availability", hear)
            // Everything it has been keeping comes at once.
            delay(LOOK_MS)
        } finally { withContext(NonCancellable) { link.close() } }
        return all.values.toList() to up
    }

    /** Until it's lost, with everything that's worth saying said as it changes. Never returns by itself. */
    private suspend fun talk(link: MqttLink, cfg: MqttConfig, me: Known, nets: StateFlow<Int>, up: () -> Unit): Nothing = coroutineScope {
        val base = "${cfg.baseTopic}/${me.id}"
        val said = Payloads(me, cfg.discoveryPrefix, base, facts.version, facts.page())
        val todo = Channel<Pair<String, String>>(50)
        suspend fun say(topic: String, text: String, keep: Boolean = true) = link.publish("$base/$topic", text, keep)
        suspend fun say(s: Payloads.Said) = link.publish(s.topic, s.text)
        fun always(ms: Long) = flow { while (true) { emit(Unit); delay(ms) } }
        try {
            link.connect("$base/availability")
            say("availability", MqttLink.ONLINE)
            up()
            // One the broker has been keeping was asked for some other day.
            link.subscribe("$base/cmd/#") { h -> if (!h.kept) todo.trySend(h.topic.removePrefix("$base/cmd/") to h.text) }
            launch { for ((what, how) in todo) try { facts.asked(what, how) } catch (e: Exception) { ensureActive(); Logs.w("Home", "Asked for $what", e) } }
            // Said again every minute: a broker can be late with an "offline" of an earlier connection, and that would otherwise stand.
            launch { while (true) { delay(MINUTE_MS); say("availability", MqttLink.ONLINE) } }
            // On a network again, this may be dead without anyone having noticed.
            launch { nets.drop(1).collect { withTimeoutOrNull(5_000) { say("availability", MqttLink.ONLINE); true } ?: link.lost.complete(IOException("No answer since the network came back")) } }
            said.entities().forEach { say(it) }
            launch { facts.favourites.distinctUntilChanged().collect { say(said.channels(it)) } }
            launch { facts.streams.map(StreamChoice::labels).distinctUntilChanged().collect { say(said.streams(it)) } }
            // Every minute too, for how far along it is, and how long until it goes off.
            launch { combine(facts.playing, facts.streams, facts.sleeps, always(MINUTE_MS)) { s, streams, off, _ -> Payloads.state(s, streams, minutes(off)) }.distinctUntilChanged().collect { say("state", it) } }
            launch {
                facts.playing.map { it.channel != null }.distinctUntilChanged().collectLatest { on ->
                    var last = ""
                    while (true) {
                        Payloads.stats(if (on) facts.quality() else null).let { if (it != last) { last = it; say("stats", it) } }
                        if (!on) break
                        // It takes a moment to settle, and after that there's not much news in it.
                        delay(if (last == Payloads.stats(null)) 5_000 else 30_000)
                    }
                }
            }
            launch { facts.playing.map { it.channel?.logo?.takeIf(String::isNotBlank) ?: ICON }.distinctUntilChanged().collect { say("logo", it) } }
            launch { facts.reminders.map { Payloads.reminders(it) }.distinctUntilChanged().collect { say("reminders", it) } }
            launch { facts.due.collect { say("event", Payloads.due(it), keep = false) } }
            launch { facts.match.map { (f, n) -> Payloads.match(f, n) }.distinctUntilChanged().collect { say("next_match", it) } }
            launch { facts.update.map(Payloads::update).distinctUntilChanged().collect { say("update", it) } }
            launch { say("crash", Payloads.crash(facts.crash())) }
            launch { facts.events.collect { say("event", it, keep = false) } }
            throw link.lost.await()
        } finally { withContext(NonCancellable) { link.close("$base/availability") } }
    }

    companion object {
        private const val MINUTE_MS = 60_000L
        private const val LOOK_MS = 1_500L
        const val BOTH = "Ferry is still speaking for this TV. Turn Home Assistant off in Ferry\u2019s settings."
        /** For when nothing's on, so that the last channel's isn't left there. */
        const val ICON = "https://raw.githubusercontent.com/sysmoon14/harbour/main/art/icon.png"

        internal fun minutes(until: Long, now: Long = System.currentTimeMillis()) = if (until <= now) 0 else ((until - now + MINUTE_MS - 1) / MINUTE_MS).toInt()

        /** Of [all], the one that Ferry called [name]. Null unless there's exactly one: somebody else's would be worse than a new one. */
        internal fun mine(all: List<Known>, name: String?) = all.filter { it.name.equals(name, ignoreCase = true) }.singleOrNull()

        /** Whether there's a way in with [cfg], or an exception that says why there isn't. */
        suspend fun test(cfg: MqttConfig) {
            // Under another name, or it would push out the one that's there.
            val link = MqttLink(cfg, "harbour-" + UUID.randomUUID().toString().take(8))
            try { link.connect() } catch (e: Throwable) { currentCoroutineContext().ensureActive(); throw IOException(MqttLink.reason(e, cfg), e) } finally { withContext(NonCancellable) { link.close() } }
        }
    }
}
