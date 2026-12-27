package dev.sysmoon.harbour.tv.home

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.MqttConfig
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.Reminder
import dev.sysmoon.harbour.tv.play.NowPlaying
import dev.sysmoon.harbour.tv.play.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class BridgeTest {
    private val broker = Broker("sesame")
    // Each test has a place of its own, for when it's a real broker that keeps things.
    private val place = "t" + UUID.randomUUID().toString().take(6)
    private val cfg = MqttConfig(true, "127.0.0.1", System.getenv("MQTT_PORT")?.toInt() ?: broker.port, "tv", "sesame", "ha-$place", place)
    private val house = MqttLink(cfg, "house-$place")
    private val kept: MutableMap<String, String> = ConcurrentHashMap()
    private val heard = CopyOnWriteArrayList<Pair<String, String>>()
    private val scope = CoroutineScope(Dispatchers.Default)

    private class Me(@Volatile var me: Known? = null, override val name: String = "Snug TV", override val was: String? = null) : Self {
        @Volatile var free = true
        override suspend fun kept() = me
        override suspend fun keep(me: Known) { this.me = me }
        override suspend fun alone() = free
    }

    private fun until(what: String, ok: () -> Boolean) { repeat(800) { if (ok()) return; Thread.sleep(10) }; throw AssertionError("Never happened: $what. $heard") }
    private fun json(topic: String): JsonObject = Json.parseToJsonElement(checkNotNull(kept[topic]) { "$topic of ${kept.keys}" }).jsonObject
    private fun JsonObject.s(key: String) = get(key)?.jsonPrimitive?.content
    @Before fun listen() = runBlocking { house.connect(); val hear = { h: MqttLink.Heard -> heard += h.topic to h.text; kept[h.topic] = h.text }; house.subscribe("$place/#", hear); house.subscribe("ha-$place/#", hear) }
    @After fun stop() = runBlocking { house.close(); broker.close() }

    private val bbc = ChannelEntity(id = "b1", sourceId = 1, name = "BBC One", streamUrl = "http://x/1", position = 1, number = null, tvgId = "BBCOne.uk", logo = "http://x/bbc.png", groupTitle = "UK", favourite = true)
    private val spare = bbc.copy(id = "b2", name = "BBC One FHD", primaryId = "b1")

    /** All that Ferry made. Any of these called something else would be made again beside the old one. */
    private val everything = setOf("sensor/state", "sensor/channel_name", "sensor/programme", "sensor/next_programme", "sensor/progress", "sensor/resolution", "sensor/bitrate", "sensor/dropped_frames", "sensor/buffer",
        "button/channel_up", "button/channel_down", "button/stop", "button/pause", "button/previous_channel", "button/live", "image/channel_logo", "number/sleep_timer", "sensor/next_reminder", "sensor/next_match",
        "update/ferry", "sensor/last_crash", "event/events", "select/channel", "select/stream")

    @Test fun whatsOnIsSaidAndWhatsAskedForIsDone() = runBlocking {
        val now = System.currentTimeMillis()
        val playing = MutableStateFlow(NowPlaying())
        val streams = MutableStateFlow(emptyList<ChannelEntity>())
        val names = MutableStateFlow(emptyList<String>())
        val sleeps = MutableStateFlow(0L)
        val due = MutableSharedFlow<Reminder>(extraBufferCapacity = 5)
        val asked = CopyOnWriteArrayList<Pair<String, String>>()
        val bell = Reminder("b1", "bbc", now + 3_600_000, now + 7_200_000, "Match of the Day", "BBC One")
        val me = Me()
        val bridge = Bridge(me, Facts("0.16.0", { "http://10.0.0.5:8770" }, names, playing, streams, { Quality("1920\u00d71080", 50, 8000, "H.264", "AAC", 3, 12) }, sleeps, flowOf(listOf(bell)), due,
            update = flowOf(Version("0.16.0", "0.17.0", "http://x/r", "New")), crash = { Crash(now, "It broke", "0.15.1", "here") }) { what, how -> asked += what to how })
        // Kept by the broker from another day, so nobody is asking for it now.
        val settings = MutableStateFlow(cfg)
        val job = scope.launch { bridge.run(settings) }
        until("a link") { bridge.link.value?.up == true }
        val base = "$place/${me.me!!.id}"
        until("everything") { kept["$base/availability"] == "online" && everything.all { "ha-$place/${it.replace("/", "/ferry_${me.me!!.id}/")}/config" in kept } && listOf("state", "stats", "logo", "reminders", "next_match", "update", "crash").all { "$base/$it" in kept } }
        assertEquals("nothing but what Ferry had", everything.size, kept.keys.count { it.startsWith("ha-") })
        val state = json("ha-$place/sensor/ferry_${me.me!!.id}/state/config")
        assertEquals("sensor.snug_tv_state", state.s("default_entity_id")); assertEquals("ferry_${me.me!!.id}_state", state.s("unique_id"))
        assertEquals("Snug TV", state["device"]!!.jsonObject.s("name")); assertEquals("http://10.0.0.5:8770", state["device"]!!.jsonObject.s("configuration_url"))
        assertEquals("ferry_${me.me!!.id}_ferry_update", json("ha-$place/update/ferry_${me.me!!.id}/ferry/config").s("unique_id"))
        assertEquals("idle", json("$base/state").s("state")); assertEquals(Bridge.ICON, kept["$base/logo"])
        assertEquals("0.17.0", json("$base/update").s("latest_version")); assertTrue(json("$base/reminders").s("next")!!.startsWith("Match of the Day ("))
        assertEquals("It broke", json("$base/crash")["attributes"]!!.jsonObject.s("error"))
        fun choices(which: String) = json("ha-$place/select/ferry_${me.me!!.id}/$which/config")["options"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf(Payloads.NO_CHANNELS), choices("channel")); assertEquals(listOf(Payloads.NOTHING_ON), choices("stream"))

        names.value = listOf("BBC One", "ITV 1"); streams.value = listOf(bbc, spare); sleeps.value = now + 25 * 60_000 + 5_000
        playing.value = NowPlaying(bbc, ProgrammeEntity(channelKey = "bbc", start = now - 600_000, stop = now + 600_000, title = "News", description = null, sourceId = 1), null, PlaybackState.PLAYING, stream = spare, streamCount = 2)
        until("what's on") { json("$base/state").let { it.s("channel") == "BBC One" && it.s("sleep_minutes")!!.toInt() in 25..26 && it.s("stream_option") != "null" } }
        json("$base/state").let { assertEquals("playing", it.s("state")); assertEquals("BBC One", it.s("favourite")); assertEquals("News", it.s("programme")); assertTrue(it.s("progress")!!.toInt() in 49..50); assertEquals("harbour://tvg/BBCOne.uk", it["deep_link"]!!.jsonObject.s("url")) }
        until("the rest of it") { kept["$base/logo"] == "http://x/bbc.png" && json("$base/stats").s("resolution") == "1920\u00d71080" && choices("channel") == listOf("BBC One", "ITV 1") && choices("stream").size == 3 }
        assertTrue(json("$base/state").s("stream_option")!! in choices("stream")); assertEquals("Automatic", choices("stream").first())

        house.publish("$base/cmd/channel", "ITV 1", keep = false); house.publish("$base/cmd/key", "up", keep = false); house.publish("$base/cmd/sleep", "30", keep = false)
        until("all three, in order") { asked == listOf("channel" to "ITV 1", "key" to "up", "sleep" to "30") }
        due.emit(bell); until("a reminder") { heard.any { it.first == "$base/event" && "\"event_type\":\"reminder\"" in it.second && "Match of the Day" in it.second } }

        // Asked for once and kept is still only once.
        house.publish("$base/cmd/key", "stop"); until("stopped") { asked.size == 4 }
        settings.value = cfg.copy(enabled = false)
        until("off") { kept["$base/availability"] == "offline" }; assertNull(bridge.link.value)
        settings.value = cfg
        until("on again") { kept["$base/availability"] == "online" && bridge.link.value?.up == true }; Thread.sleep(300)
        assertEquals(4, asked.size)
        house.publish("$base/cmd/key", ""); job.cancelAndJoin()
        until("gone") { kept["$base/availability"] == "offline" }
    }

    /** What Ferry had said about a TV of its own. */
    private suspend fun ferry(id: String, name: String) = house.publish("ha-$place/sensor/ferry_$id/state/config", """{"unique_id":"ferry_${id}_state","name":"State","device":{"identifiers":["ferry_$id"],"name":"$name"}}""")

    @Test fun itIsTheOneThatFerryWas() = runBlocking {
        ferry("aaaa1111", "Living Room TV"); ferry("bbbb2222", "Kitchen Shield")
        val me = Me(was = "Living Room TV"); me.free = false
        // Ferry is there, and can't be asked to leave it.
        val old = MqttLink(cfg, "ferry-aaaa1111"); old.connect("$place/aaaa1111/availability"); old.publish("$place/aaaa1111/availability", "online")
        val bridge = Bridge(me, Facts("0.16.0")); val job = scope.launch { bridge.run(flowOf(cfg)) }
        until("why not") { bridge.link.value?.trouble == Bridge.BOTH }
        assertTrue("it was left alone", old.up); assertNull(me.me)
        old.close("$place/aaaa1111/availability")
        until("its place") { bridge.link.value?.up == true }
        assertEquals(Known("aaaa1111", "Living Room TV"), me.me)
        until("the same TV") { "Harbour" in kept["ha-$place/sensor/ferry_aaaa1111/state/config"].orEmpty() }
        assertFalse("the other isn't touched", "Harbour" in kept["ha-$place/sensor/ferry_bbbb2222/state/config"].orEmpty())
        job.cancelAndJoin()
    }

    @Test fun somebodyElsesIsNeverTaken() = runBlocking {
        ferry("aaaa1111", "TV"); ferry("bbbb2222", "TV"); ferry("cccc3333", "Kitchen")
        val me = Me(was = "TV"); val bridge = Bridge(me, Facts("0.16.0")); val job = scope.launch { bridge.run(flowOf(cfg)) }
        until("a link") { bridge.link.value?.up == true }
        assertEquals("Snug TV", me.me!!.name); assertFalse(me.me!!.id in listOf("aaaa1111", "bbbb2222", "cccc3333"))
        job.cancelAndJoin()
        assertNotEquals(null, me.me)
    }

    @Test fun itComesBackByItself() = runBlocking {
        val me = Me(Known("dddd4444", "Snug TV"))
        val net = MutableStateFlow(0); val bridge = Bridge(me, Facts("0.16.0"), net); val job = scope.launch { bridge.run(flowOf(cfg)) }
        until("a link") { bridge.link.value?.up == true }
        // Somebody else by the same name, and the broker only lets one be.
        val other = MqttLink(cfg, "ferry-dddd4444"); other.connect()
        until("lost") { bridge.link.value?.let { !it.up && it.trouble.isNotEmpty() } == true }
        until("back") { bridge.link.value?.up == true && kept["$place/dddd4444/availability"] == "online" }
        other.close(); job.cancelAndJoin()
        val wrong = Bridge(me, Facts("0.16.0")); val again = scope.launch { wrong.run(flowOf(cfg.copy(password = "no"))) }
        until("why not") { "password" in wrong.link.value?.trouble.orEmpty() }; again.cancelAndJoin()
        assertTrue(runCatching { Bridge.test(cfg) }.isSuccess); assertTrue("password" in runCatching { Bridge.test(cfg.copy(password = "no")) }.exceptionOrNull()!!.message!!)
    }

    @Test fun minutesLeftAreRoundedUp() { assertEquals(0, Bridge.minutes(0)); assertEquals(1, Bridge.minutes(1_001, 1_000)); assertEquals(30, Bridge.minutes(1_800_000, 0)); assertEquals("sky_sports_f1", Payloads.slug("Sky Sports: F1!")) }
}
