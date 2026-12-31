package dev.sysmoon.harbour

import java.io.Closeable
import java.io.OutputStream
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Starts each test later than the last press of the one before: the clock restarts, but the app remembers. */
object Later {
    private var runs = 0

    /** Test classes run side by side, so each process has its own doors. */
    init {
        val worker = System.getProperty("org.gradle.test.worker", "0").toInt() % 100
        dev.sysmoon.harbour.setup.SetupServer.PORT = 21_000 + worker * 2
        dev.sysmoon.harbour.setup.Courier.PORT = 21_001 + worker * 2
        // Nothing goes out to look for phones, but where that's what is being tested.
        dev.sysmoon.harbour.link.PhoneDoor.on = false
        dev.sysmoon.harbour.link.PhoneDoor.host = InetAddress.getLoopbackAddress()
        // Nothing here asks the real GitHub anything.
        dev.sysmoon.harbour.link.Updates.BASE = "http://127.0.0.1:9"
        // Or is a speaker for a Music Assistant that happens to be here, but where that's what is being tested.
        dev.sysmoon.harbour.music.Stereo.PORT = 9
    }
    fun start(looper: org.robolectric.shadows.ShadowLooper) = looper.idleFor(java.time.Duration.ofHours(3L * ++runs))
}

/** How many looks before something is said never to happen: at least half a minute, as GitHub's machines can be slow. */
const val PATIENCE = 1_500

class Asked(val method: String, val path: String, val query: String, val headers: Map<String, String>, val body: String, val bytes: ByteArray)

/**
 * What a stand-in answers: text, a file, somewhere else to go, or a stream that stays open. When that's over it hangs up, or the line [breaks]: half way through, if it's a file.
 * [again] is how many seconds it would like to be left alone for.
 */
class Answer(val code: Int, val text: String = "", val file: ByteArray? = null, val location: String? = null, val stream: ((OutputStream) -> Unit)? = null, val talk: ((Talk) -> Unit)? = null, val breaks: Boolean = false, val again: Int = 0)

/** A very small HTTP server for tests. */
class StandIn(port: Int = 0, host: String = "127.0.0.1", private val on: (Asked) -> Answer) : Closeable {
    private val socket = ServerSocket(port, 20, InetAddress.getByName(host))
    val url = "http://$host:${socket.localPort}"

    init {
        thread(isDaemon = true) {
            while (true) {
                val c = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        c.use {
                            val input = c.getInputStream().buffered()
                            fun line(): String { val b = StringBuilder(); while (true) { val n = input.read(); if (n < 0 || n == 10) return b.toString().trimEnd('\r'); b.append(n.toChar()) } }
                            val (method, path) = line().split(' ')
                            val headers = generateSequence { line().takeIf { it.isNotEmpty() } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                            val body = ByteArray(headers["content-length"]?.toInt() ?: 0)
                            var at = 0
                            while (at < body.size) at += input.read(body, at, body.size - at)
                            val a = on(Asked(method, path.substringBefore('?'), path.substringAfter('?', ""), headers, String(body), body))
                            val out = c.getOutputStream()
                            if (a.talk != null) {
                                val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((headers["sec-websocket-key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                                out.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray())
                                out.flush()
                                a.talk.invoke(Talk(java.io.DataInputStream(input), out))
                                return@runCatching
                            }
                            val bytes = a.file ?: a.text.toByteArray()
                            out.write("HTTP/1.1 ${a.code} X\r\nConnection: close\r\n${a.location?.let { "Location: $it\r\n" }.orEmpty()}${if (a.again > 0) "Retry-After: ${a.again}\r\n" else ""}${if (a.stream == null) "Content-Length: ${bytes.size}\r\n" else ""}\r\n".toByteArray())
                            out.write(bytes, 0, if (a.breaks) bytes.size / 2 else bytes.size)
                            out.flush()
                            a.stream?.invoke(out)
                            if (a.breaks) c.setSoLinger(true, 0)
                        }
                    }
                }
            }
        }
    }

    override fun close() = socket.close()
}

/** The server's end of a WebSocket. */
class Talk(private val from: java.io.DataInputStream, private val to: OutputStream) {
    fun hear(): JSONObject {
        from.readUnsignedByte()
        val size = from.readUnsignedByte()
        check(size and 0x80 != 0) { "a client always masks" }
        val n = if (size and 127 == 126) from.readUnsignedShort() else size and 127
        val mask = ByteArray(4).also(from::readFully)
        return JSONObject(String(ByteArray(n).also(from::readFully).also { b -> b.indices.forEach { b[it] = (b[it].toInt() xor mask[it and 3].toInt()).toByte() } }))
    }

    /** As if somebody had pulled the plug. */
    fun hangUp() = from.close()

    @Synchronized fun say(o: JSONObject) {
        val b = o.toString().toByteArray()
        to.write(0x81)
        if (b.size < 126) to.write(b.size) else if (b.size < 65_536) { to.write(126); to.write(b.size shr 8); to.write(b.size and 255) } else { to.write(127); for (at in 56 downTo 0 step 8) to.write((b.size.toLong() shr at).toInt() and 255) }
        to.write(b)
        to.flush()
    }
}

/**
 * Home Assistant, as far as Harbour can tell. The messages are the real ones'
 * shapes, and like the real one it only tells you about what you asked to hear.
 */
class PretendHouse(private val token: String = "ha-token") {
    private class Listener(val talk: Talk, val id: Int, val entities: Set<String>, val domains: Set<String> = emptySet()) {
        fun hears(entity: String) = entity in entities || entity.substringBefore('.') in domains
    }
    private val listeners = CopyOnWriteArrayList<Listener>()
    val states = LinkedHashMap<String, JSONObject>()
    val asked = CopyOnWriteArrayList<String>()
    @Volatile var broken = false
    /** It has only just been turned on: it takes calls, and has yet to get to its cards or to sending messages. */
    @Volatile var starting = false
    /** How many times it has been asked to send messages. */
    @Volatile var begged = 0
    /** How long the next line takes to be put through. Only that one. */
    @Volatile var slow = 0L
    /** Lights that are really plugs: they say they can dim, and only ever go on and off. */
    val plugs = CopyOnWriteArrayList<String>()
    /** What every camera sees. */
    var picture: ByteArray? = null
    /** How many are hearing about what they chose, and how many about every card. */
    val listening get() = listeners.count { it.domains.isEmpty() }
    val waiting get() = listeners.count { it.domains.isNotEmpty() }
    /** How many times someone has begun to hear about cards. The last of them can still be hanging up as the next one starts. */
    @Volatile var begun = 0
    /** Every time each card was read, and whether anyone may ask. */
    val history = java.util.concurrent.ConcurrentHashMap<String, CopyOnWriteArrayList<String>>()
    @Volatile var forgetful = false
    /** A card is held to a reader, now or [ago] milliseconds ago, whether or not anyone is listening. */
    fun scan(card: String, reader: String = "reader-1", ago: Long = 0) = read(card, reader, System.currentTimeMillis() - ago)
    /** It's read again, [after] that many milliseconds more, however long the machine running this has taken over it. */
    fun again(card: String, reader: String = "reader-1", after: Long = 1_000) = read(card, reader, reads.getValue("$reader $card") + after)
    /** When each reader last read each card. */
    val reads = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun read(card: String, reader: String, time: Long) {
        reads.merge("$reader $card", time, ::maxOf)
        val at = java.time.Instant.ofEpochMilli(time).atOffset(java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSxxx"))
        val id = "tag." + card.lowercase().replace('-', '_')
        history.getOrPut(id) { CopyOnWriteArrayList() } += at
        put(id, at, """{"tag_id":"$card","last_scanned_by_device_id":"$reader","friendly_name":"Tag $card"}""")
    }
    /** Registrations by webhook, and who is hearing messages on them. */
    val registered = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
    private val readers = CopyOnWriteArrayList<Listener>()
    fun reading() = readers.size
    /** What its notify action does. */
    fun notify(message: String, title: String? = null, data: String = "{}") = readers.forEach { l -> l.talk.say(JSONObject().put("id", l.id).put("type", "event").put("event", JSONObject().put("message", message).put("title", title).put("data", JSONObject(data)))) }

    fun put(id: String, state: String, attributes: String = "{}") = synchronized(states) {
        val now = System.currentTimeMillis() / 1000.0
        val before = states[id]
        val a = JSONObject(attributes)
        states[id] = JSONObject().put("s", state).put("a", a).put("c", "ctx").put("lc", now)
        val event = if (before == null) JSONObject().put("a", JSONObject().put(id, states[id])) else {
            val old = before.getJSONObject("a")
            val more = JSONObject().put("c", "ctx")
            if (before.getString("s") != state) more.put("s", state).put("lc", now) else more.put("lu", now)
            val added = JSONObject().also { d -> a.keys().forEach { k -> if (old.opt(k)?.toString() != a.get(k).toString()) d.put(k, a.get(k)) } }
            if (added.length() > 0) more.put("a", added)
            val diff = JSONObject().put("+", more)
            val lost = old.keys().asSequence().filterNot(a::has).toList()
            if (lost.isNotEmpty()) diff.put("-", JSONObject().put("a", JSONArray(lost)))
            JSONObject().put("c", JSONObject().put(id, diff))
        }
        listeners.filter { it.hears(id) }.forEach { l -> runCatching { l.talk.say(JSONObject().put("id", l.id).put("type", "event").put("event", event)) } }
    }

    fun answer(x: Asked): Answer {
        if (broken) return Answer(502, "")
        if (x.path == "/api/websocket") { val wait = synchronized(this) { slow.also { slow = 0 } }; Thread.sleep(wait); return Answer(101, talk = ::converse) }
        if (x.headers["authorization"] != "Bearer $token") return Answer(401, "")
        if (x.path == "/api/template") return Answer(200, when {
            "states.camera" in x.body -> """["camera.front", "Front", "den", 2, "d1"]${"\n"}["camera.bell", "Bell", "den", 0, "d2"]"""
            "visitor" in x.body -> """["binary_sensor.bell_visitor", "Bell Visitor", "den", "", "d2"]${"\n"}["binary_sensor.front_person", "Front Person", "den", "", "d1"]"""
            "spotifyplus" in x.body -> synchronized(states) { states.keys.filter { it.startsWith("media_player.spotify") }.joinToString("\n") }
            "states.weather" in x.body -> if ("weather.home" in states) """["weather.home", "Home"]${"\n"}["weather.festive", "Festive"]""" else ""
            "areas()" in x.body -> """["den", "Den"]${"\n"}["hall", "Hall"]${"\n"}"""
            "states.light" in x.body -> """["light.den_lamp", "Den Lamp", "den"]${"\n"}["cover.garage", "Garage", "den"]${"\n"}["light.hall", "Nell\u0027s Hall Light", "hall"]${"\n"}["switch.pump", "Pump", null]${"\n"}"""
            else -> """["sensor.t", "Outside", "hall"]${"\n"}"""
        })
        if (x.path.startsWith("/api/camera_proxy/")) { asked += "still ${x.path.substringAfterLast('/')} ${x.query}"; return Answer(if (picture == null) 500 else 200, file = picture) }
        if (x.path == "/api/mobile_app/registrations") { val hook = "hook-${registered.size + 1}"; registered[hook] = JSONObject(x.body); return Answer(201, """{"webhook_id":"$hook","cloudhook_url":null,"remote_ui_url":null,"secret":null}""") }
        if (x.path.startsWith("/api/history/period/")) {
            asked += "history ${x.query}"
            if (forgetful) return Answer(404, "")
            val id = x.query.substringAfter("filter_entity_id=").substringBefore('&')
            val from = x.path.substringAfterLast('/')
            return Answer(200, "[[" + history[id].orEmpty().filter { java.time.OffsetDateTime.parse(it).toInstant() >= java.time.Instant.parse(from) }.joinToString(",") { """{"state":"$it","last_changed":"$it"}""" } + "]]")
        }
        if (x.path == "/washing.jpg") return Answer(200, file = picture)
        val (domain, service) = x.path.removePrefix("/api/services/").split('/').takeIf { it.size == 2 } ?: return Answer(404, "")
        asked += "$domain.$service ${x.body}"
        val body = JSONObject(x.body)
        val id = body.optString("entity_id")
        val a = states[id]?.getJSONObject("a") ?: JSONObject()
        when (service) {
            "turn_on" -> put(id, "on", JSONObject(a.toString()).put("brightness", if (body.has("brightness_pct") && id !in plugs) body.getInt("brightness_pct") * 255 / 100 else 255).toString())
            "turn_off" -> put(id, "off", JSONObject(a.toString()).apply { remove("brightness") }.toString())
            "set_hvac_mode" -> put(id, body.getString("hvac_mode"), a.toString())
            "set_preset_mode" -> put(id, states[id]!!.getString("s"), JSONObject(a.toString()).put("preset_mode", body.getString("preset_mode")).toString())
            "set_temperature" -> put(id, "heat", JSONObject(a.toString()).put("temperature", body.getDouble("temperature")).toString())
        }
        return Answer(200, "[]")
    }

    private fun converse(t: Talk) {
        t.say(JSONObject().put("type", "auth_required").put("ha_version", "2026.12.2"))
        if (t.hear().optString("access_token") != token) return t.say(JSONObject().put("type", "auth_invalid").put("message", "Invalid access token"))
        t.say(JSONObject().put("type", "auth_ok").put("ha_version", "2026.12.2"))
        val mine = ArrayList<Listener>()
        var reader: Listener? = null
        try {
            while (true) {
                val m = t.hear()
                val id = m.getInt("id")
                when (m.getString("type")) {
                    "camera/stream" -> { asked += "stream ${m.getString("entity_id")}"; t.say(JSONObject().put("id", id).put("type", "result").put("success", false).put("error", JSONObject().put("code", "start_stream_failed").put("message", "no stream here"))) }
                    "mobile_app/push_notification_channel" -> if (starting) { begged++; t.say(JSONObject().put("id", id).put("type", "result").put("success", false).put("error", JSONObject().put("code", "unknown_command").put("message", "Unknown command."))) } else {
                        begged++
                        val known = registered.containsKey(m.getString("webhook_id"))
                        t.say(JSONObject().put("id", id).put("type", "result").put("success", known).also { if (!known) it.put("error", JSONObject().put("code", "not_found").put("message", "Webhook ID not found")) else it.put("result", JSONObject.NULL) })
                        if (known) reader = Listener(t, id, emptySet()).also { readers += it }
                    }
                    "subscribe_entities" -> synchronized(states) {
                        fun words(a: JSONArray?) = if (a == null) emptySet() else List(a.length()) { a.getString(it) }.toSet()
                        val one = Listener(t, id, words(m.optJSONArray("entity_ids")), words(m.optJSONObject("include")?.optJSONArray("domains")))
                        t.say(JSONObject().put("id", id).put("type", "result").put("success", true).put("result", JSONObject.NULL))
                        t.say(JSONObject().put("id", id).put("type", "event").put("event", JSONObject().put("a", JSONObject().also { all -> states.forEach { (e, s) -> if (one.hears(e)) all.put(e, s) } })))
                        mine += one
                        listeners += one
                        if (one.domains.isNotEmpty()) begun++
                    }
                }
            }
        } finally { listeners -= mine.toSet(); reader?.let { readers -= it } }
    }
}
