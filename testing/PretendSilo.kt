package dev.sysmoon.harbour

import java.io.Closeable
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Silo's live TV, as far as a TV asks anything of it, answering just as the real one does. [other] is for whatever isn't about live TV: a path to a code and what to say.
 */
class PretendSilo(private val other: (method: String, path: String, body: String) -> Pair<Int, String>? = { _, _, _ -> null }) : Closeable {
    class Channel(val id: String, val name: String, val number: String? = null, val group: String? = null, val logo: Boolean = true, val made: Boolean = false)
    /** What Silo makes of whatever a channel has on now, as it would say it: `"kind":"movie"`. Nothing leaves it out. */
    @Volatile var kinds: (channel: String) -> String? = { null }
    /** What's to go over the picture of each channel: how, as Silo says it, and where the logo is. */
    val logos = ConcurrentHashMap<String, Pair<String, String>>()
    /** What a channel made from the library is playing: the file, how far in, and for how much longer, in seconds. */
    @Volatile var plan: (channel: String) -> Triple<String, Int, Int>? = { null }
    @Volatile var channels = emptyList<Channel>()
    /** Who may have what. Anybody who isn't in here has all of it. */
    val only = ConcurrentHashMap<String, Set<String>>()
    /** What somebody has put together: a name for it, and its channels. [long] ones only say how many they have. */
    class Bunch(val id: String, val name: String, val channels: List<String>, val long: Boolean = false)
    @Volatile var bunches: (who: String) -> List<Bunch> = { emptyList() }
    val favourites = ConcurrentHashMap<String, MutableSet<String>>()
    /** What's on every channel, an hour each, or nothing. */
    @Volatile var title: String? = "On Silo"
    /** How far past the hour everything on it starts. */
    @Volatile var past = 0L
    /** Something else that's on a channel at one time or another. */
    @Volatile var on: (channel: String, start: Long) -> String? = { _, _ -> null }
    /** What's said about whatever is on a channel, when it's asked about by itself. */
    @Volatile var about: (channel: String) -> String? = { "Silo on $it" }
    /** Channels with nothing in the guide, and those that only have things too short to say what they are. */
    @Volatile var bare = emptySet<String>()
    @Volatile var clips = emptySet<String>()
    /** How far ahead its guide goes, in days, and how long its pictures are good for, in seconds. */
    @Volatile var days = 14
    @Volatile var lasts = 86_400
    /** Live TV is switched on. */
    @Volatile var live = true
    /** Says no to a channel: a code, what kind of no it is and, if there's one, what in particular. */
    val no = ConcurrentHashMap<String, Triple<Int, String, String?>>()
    /** How many times a new seat has to be asked after before it's ready. */
    @Volatile var slow = 0
    /** How many times it says that there's no picture yet, once somebody has their seat. */
    val early = AtomicInteger()
    /** Only ever hands out what it has made itself, as for a TV that can't play a channel as it comes. */
    @Volatile var plain = false
    /** Sends a channel's picture. */
    @Volatile var plays: (channel: String, out: OutputStream) -> Unit = { _, _ -> }
    @Volatile var home = "home-1"
    /** The most channels in one answer, whatever is asked for. */
    @Volatile var most = 500

    /** Everything that has been asked for, and by whom. */
    val asked = CopyOnWriteArrayList<String>()
    class Seat(val id: String, val who: String, val channel: String, val player: String, val direct: Boolean) { @Volatile var looks = 0; @Volatile var beats = 0; @Volatile var over = false }
    val seats = CopyOnWriteArrayList<Seat>()
    /** How many seconds it keeps for whoever has it in pieces, and since when it has. */
    @Volatile var keeps = 1800
    @Volatile var keptSince = 0L
    /** One of the pieces, by its number. Without this there are none, and [plays] is all there is. */
    @Volatile var piece: ((Int) -> ByteArray)? = null
    /** What it says when asked for one in pieces, if that's no. */
    @Volatile var noPieces: Triple<Int, String, String>? = null
    /** Those being watched now. */
    val taken get() = seats.filter { !it.over }
    private val count = AtomicInteger()

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url get() = "http://127.0.0.1:${socket.localPort}"
    private val lines = CopyOnWriteArrayList<Socket>()
    /** It's there, but it never answers. */
    @Volatile var asleep = false

    private val door = thread(isDaemon = true) { while (true) { val c = runCatching { socket.accept() }.getOrNull() ?: break; if (socket.isClosed) { c.close(); break }; lines += c; thread(isDaemon = true) { runCatching { c.use(::serve) }; lines -= c } } }

    private fun serve(c: Socket) {
        val from = c.getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) { val b = from.read(); if (b < 0) return; head.append(b.toChar()) }
        if (asleep) { Thread.sleep(60_000); return }
        val (method, path) = head.lines()[0].split(' ')
        val headers = head.lines().drop(1).filter { ':' in it }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val body = String(from.readNBytes(headers["content-length"]?.toInt() ?: 0))
        val who = headers["x-profile-id"].orEmpty()
        Regex("/api/v2/tv/live/s/([^/]+)/(stream\\.ts|master\\.m3u8|piece\\d+\\.ts)").matchEntire(path)?.let { m ->
            val s = taken.firstOrNull { it.id == m.groupValues[1] } ?: return c.getOutputStream().write("HTTP/1.1 410 Gone\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray())
            if (early.getAndUpdate { maxOf(0, it - 1) } > 0) return c.getOutputStream().write("HTTP/1.1 503 X\r\nRetry-After: 1\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray())
            piece?.takeIf { !s.direct }?.let { cut ->
                // A second to each, from when it began until now.
                val n = Regex("piece(\\d+)").find(m.groupValues[2])?.groupValues?.get(1)?.toInt()
                val bytes = if (n != null) cut(n) else ("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:0\n" + (0 until ((System.currentTimeMillis() - keptSince) / 1000).toInt()).joinToString("") { "#EXT-X-DISCONTINUITY\n#EXTINF:1.0,\npiece$it.ts\n" }).toByteArray()
                asked += "$method ${m.groupValues[2]}"
                return c.getOutputStream().write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: ${if (n != null) "video/mp2t" else "application/vnd.apple.mpegurl"}\r\nContent-Length: ${bytes.size}\r\n\r\n".toByteArray() + bytes)
            }
            c.getOutputStream().write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: ${if (s.direct) "video/mp2t" else "application/vnd.apple.mpegurl"}\r\n\r\n".toByteArray())
            return plays(s.channel, c.getOutputStream())
        }
        val (code, text) = if (path.startsWith("/api/v2/tv/") || path.startsWith("/api/v2/playback/capabilities")) { asked += "$method ${path.removePrefix("/api/v2")} as $who"; answer(method, path.removePrefix("/api/v2"), body, who) } else other(method, path, body) ?: (404 to "{}")
        val bytes = text.toByteArray()
        c.getOutputStream().write("HTTP/1.1 $code X\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\n\r\n".toByteArray() + bytes)
    }

    private fun refused(code: Int, kind: String, why: String? = null) = code to """{"type":"https://siloserver.org/docs/api/v2/problems/$kind","title":"No","status":$code${if (why != null) ""","errors":[{"location":"live","code":"$why","detail":"No"}]""" else ""}}"""
    private fun has(who: String) = channels.filter { c -> only[who]?.let { c.id in it } != false }

    private fun answer(method: String, path: String, body: String, who: String): Pair<Int, String> {
        val q = path.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val bits = path.substringBefore('?').trim('/').split('/')
        if (who.isEmpty()) return refused(400, "malformed_request")
        return when {
            bits[0] == "playback" -> 200 to """{"state":"available","allowed":true,"revision":"r","installation_id":"$home","features":[],"deliveries":[],"protocol_versions":[2]}"""
            bits[1] == "capabilities" -> 200 to """{"state":"${if (live) "available" else "disabled"}","allowed":${live && has(who).isNotEmpty()},"supported_modes":["scheduled","live"],"live_direct":true,"timeshift_window_seconds":1800}"""
            !live -> refused(403, "capability_disabled")
            bits[1] == "channels" && bits.size == 2 -> {
                val all = q["collection_id"]?.let { of -> val mine = has(who); bunches(who).first { it.id == of }.channels.mapNotNull { id -> mine.firstOrNull { it.id == id } } } ?: has(who)
                val at = q["cursor"]?.toIntOrNull() ?: 0
                val some = all.drop(at).take(minOf(most, q["limit"]?.toInt() ?: 50))
                val more = at + some.size < all.size
                200 to """{"items":[${some.joinToString(",") { c -> """{"id":"${c.id}","name":${said(c.name)},"mode":"${if (c.made) "scheduled" else "live"}","tags":[],"favorite":${c.id in favourites[who].orEmpty()},"listed":true${c.number?.let { """,
"number":"$it"""" }.orEmpty()}${c.group?.let { ""","group":${said(it)}""" }.orEmpty()}${if (c.logo) ""","logo_url":"/api/v2/tv/channel-logos/${c.id}/a1?exp=${System.currentTimeMillis() / 1000 + 86_400}&sig=${count.incrementAndGet()}"""" else ""}}""" }}],"page":{"has_more":$more${if (more) ""","next_cursor":"${at + some.size}"""" else ""}},"lineup_revision":"r","position":{"offset":$at,"total":${all.size}}}"""
            }
            bits[1] == "channels" && bits.size == 3 -> has(who).firstOrNull { it.id == bits[2] }?.let { c -> 200 to """{"id":"${c.id}","name":${said(c.name)},"mode":"${if (c.made) "scheduled" else "live"}"${logos[c.id]?.let { (how, where) -> ""","on_screen_logo":$how,"on_screen_logo_url":"$where"""" }.orEmpty()}}""" } ?: refused(404, "not_found")
            bits[1] == "collections" -> 200 to bunches(who).map { b -> b to b.channels.filter { id -> has(who).any { it.id == id } } }.filter { it.second.isNotEmpty() }.joinToString(",", """{"items":[""", """],"uncollected_count":0,"lineup_revision":"r"}""") { (b, all) ->
                """{"id":"${b.id}","name":${said(b.name)},"channel_ids":[${if (b.long) "" else all.joinToString(",") { "\"$it\"" }}],"channel_count":${all.size},"hidden":false}"""
            }
            bits[1] == "guide" -> {
                val from = Instant.parse(q.getValue("start")).toEpochMilli()
                // As the real one does when there's too much to say at once: not all of what was asked for.
                val until = minOf(Instant.parse(q.getValue("end")).toEpochMilli(), from + 3 * HOUR)
                200 to """{"items":[${has(who).filter { q["channel_id"] in listOf(null, it.id) }.joinToString(",") { c ->
                    val hours = generateSequence(hour(from)) { it + HOUR }.takeWhile { it < until }
                    """{"channel":{"id":"${c.id}","name":${said(c.name)},"mode":"live","tags":[],"favorite":false,"listed":true},"cells":[${hours.joinToString(",") { h -> if (c.id in clips) """{"start_at":"${Instant.ofEpochMilli(maxOf(h, from))}","end_at":"${Instant.ofEpochMilli(minOf(h + HOUR, until))}","status":"block","block":{"start_at":"${Instant.ofEpochMilli(h)}","end_at":"${Instant.ofEpochMilli(h + HOUR)}","program_count":20}}""" else title?.takeIf { c.id !in bare && h < System.currentTimeMillis() + days * 24 * HOUR }?.let { """{"start_at":"${Instant.ofEpochMilli(maxOf(h, from))}","end_at":"${Instant.ofEpochMilli(minOf(h + HOUR, until))}","status":"program","program":{"id":"${c.id}-$h","channel_id":"${c.id}","start_at":"${Instant.ofEpochMilli(h)}","end_at":"${Instant.ofEpochMilli(h + HOUR)}","title":${said(on(c.id, h) ?: it)},"categories":[],"is_live":false,"is_new":false,"image_url":"/api/v2/tv/program-images/${c.id}-$h/b2?exp=${System.currentTimeMillis() / 1000 + lasts}&sig=${count.incrementAndGet()}"}}""" } ?: """{"start_at":"${Instant.ofEpochMilli(h)}","end_at":"${Instant.ofEpochMilli(h + HOUR)}","status":"unavailable","reason":"no_program"}""" }}]}"""
                }}],"page":{"has_more":false},"start":"${Instant.ofEpochMilli(from)}","end":"${Instant.ofEpochMilli(until)}","server_time":"${Instant.now()}","timezone":"UTC","utc_offsets":[],"lineup_revision":"r","position":{"offset":0,"total":1}}"""
            }
            bits[1] == "programs" -> bits[2].split('-').let { (c, h) -> if (has(who).none { it.id == c }) refused(404, "not_found") else 200 to """{"id":"${bits[2]}","channel_id":"$c","start_at":"${Instant.ofEpochMilli(h.toLong())}","end_at":"${Instant.ofEpochMilli(h.toLong() + HOUR)}","title":${said(title.orEmpty())}${about(c)?.let { ""","description":${said(it)}""" }.orEmpty()}}""" }
            bits[1] == "favorites" -> if (has(who).none { it.id == bits[2] }) refused(404, "not_found") else { favourites.getOrPut(who) { ConcurrentHashMap.newKeySet() }.let { if (method == "PUT") it += bits[2] else it -= bits[2] }; 204 to "" }
            bits[1] == "on-now" -> {
                val h = hour(System.currentTimeMillis())
                val each = has(who).joinToString(",") { c -> """{"channel":{"id":"${c.id}"}""" + (on(c.id, h) ?: title)?.let { t -> ""","now":{"program":{"id":"${c.id}-$h","start_at":"${Instant.ofEpochMilli(h)}","end_at":"${Instant.ofEpochMilli(h + HOUR)}","title":${said(t)}${kinds(c.id)?.let { ",$it" }.orEmpty()}}}""" }.orEmpty() + "}" }
                200 to """{"items":[$each],"page":{"has_more":false}}"""
            }
            bits[1] == "channels" && bits.last() == "tune" -> {
                if (has(who).none { it.id == bits[2] && it.made }) return refused(404, "not_found")
                val now = Instant.now()
                200 to (plan(bits[2])?.let { (file, at, left) -> """{"status":"on_air","mode":"scheduled","server_time":"$now","file_id":"$file","media_item_id":"movie:$file","start_position_seconds":$at,"slot_end_at":"${now.plusSeconds(left.toLong())}"}""" } ?: """{"status":"unavailable","mode":"scheduled","server_time":"$now","reason":"no_program","retry_after_seconds":300}""")
            }
            bits[1] == "channels" && bits.last() == "session" -> {
                fun of(key: String) = Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"").find(body)?.groupValues?.get(1)
                no[bits[2]]?.let { (code, kind, why) -> return refused(code, kind, why) }
                if (has(who).none { it.id == bits[2] }) return refused(404, "not_found")
                if (of("installation_id") != home) return refused(409, "playback_installation_changed")
                if ("\"h264\"" in body.substringBefore("\"direct\"")) return refused(422, "validation_failed", "invalid_enum")
                if ("\"direct\"" !in body) noPieces?.let { (code, kind, why) -> return refused(code, kind, why) }
                // Whatever else that player had is over with.
                taken.filter { it.player == of("player_instance_id") }.forEach { it.over = true }
                val s = Seat("s${count.incrementAndGet()}", who, bits[2], of("player_instance_id")!!, direct = "\"direct\"" in body && !plain)
                seats += s
                201 to session(s)
            }
            bits[1] == "sessions" -> {
                val s = seats.firstOrNull { it.id == bits[2] && it.who == who } ?: return refused(404, "not_found")
                if (method == "DELETE") { s.over = true; return 204 to "" }
                if (bits.last() == "heartbeat") { if (s.over) return refused(410, "tv_session_ended"); s.beats++; return 200 to session(s) }
                s.looks++
                200 to session(s)
            }
            else -> refused(404, "not_found")
        }
    }

    private fun hour(t: Long) = Math.floorDiv(t - past, HOUR) * HOUR + past

    private fun session(s: Seat): String {
        val ready = s.looks >= slow
        val state = if (s.over) "ended" else if (ready) "ready" else "starting"
        return """{"id":"${s.id}","channel_id":"${s.channel}","mode":"live","state":"$state","expires_at":"${Instant.now().plusSeconds(45)}","heartbeat_interval_seconds":15,"master_url":"${if (ready && !s.direct) "/api/v2/tv/live/s/${s.id}/master.m3u8" else ""}"${if (ready) ""","delivery":"${if (s.direct) "direct" else "hls"}"""" else ""}${if (ready && s.direct) ""","stream_url":"/api/v2/tv/live/s/${s.id}/stream.ts"""" else ""}${if (s.over) ""","end_reason":"stopped"""" else ""},"timeshift_window_seconds":$keeps${if (!s.direct && keptSince > 0) ""","window_start":"${Instant.ofEpochMilli(keptSince)}"""" else ""},"inventory":{"captions":[]}}"""
    }
    private fun said(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** Whoever is at the door may still let one more in after it's shut, so it isn't gone until they are. */
    override fun close() { socket.close(); door.join(5_000); lines.forEach { runCatching { it.close() } } }

    private companion object { const val HOUR = 3_600_000L }
}
