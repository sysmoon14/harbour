package dev.sysmoon.harbour.channels

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

/** A pretend TV provider, with the kind of login and the kind of list real ones have. */
class Provider(port: Int = 0) {
    /** [days]: how long there are recordings of it for. */
    class Stream(val id: Int, val name: String, val guide: String?, val category: Int, val days: Int = 0)
    var streams = listOf(
        Stream(11, "UK: BBC ONE HD", "bbcone.uk", 1), Stream(12, "UK: BBC ONE FHD", "bbcone.uk", 1), Stream(13, "UK: BBC TWO FHD", "bbctwo.uk", 1),
        Stream(21, "UK: Sky Sports Main Event FHD", "skysportsmainevent.uk", 2), Stream(22, "UK: Sky Sports Main Event UHD", "skysportsmainevent.uk", 2),
        Stream(31, "UK: Fish & Chips \"TV\"", "fish.uk", 3), Stream(41, "FR: Chaîne Une", "une.fr", 4),
    )
    /** A programme of its own on a channel that then has no others, [from] the start of this hour. */
    class Show(val guide: String, val from: Int, val hours: Int, val title: String, val about: String)
    var shows = emptyList<Show>()
    /** Where its programmes' pictures are, if they have any. */
    var pictures: String? = null
    /** A match in the Premier League, as many hours from the start of this one. */
    class Match(val home: String, val away: String, val from: Int)
    var matches = emptyList<Match>()
    /** Where to go for the scores. */
    val scores get() = "$url/scores"
    val inUse = AtomicInteger(0)
    /** Everywhere anybody has come from, and what for. */
    val visitors = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
    /** What there is to watch, by the end of its address. */
    val videos = java.util.concurrent.ConcurrentHashMap<String, (com.sun.net.httpserver.HttpExchange) -> Unit>()
    @Volatile var guideTitle = "News at Six"
    private val server = HttpServer.create(InetSocketAddress(port), 0)
    val port get() = server.address.port
    val url get() = "http://127.0.0.1:$port"

    fun start() = apply {
        server.executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it, "provider").apply { isDaemon = true } }
        server.createContext("/") { x ->
            visitors += x.remoteAddress.address.hostAddress to x.requestURI.path
            videos.entries.firstOrNull { x.requestURI.path.endsWith(it.key) }?.let { it.value(x); return@createContext }
            val q = x.requestURI.query.orEmpty().split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            val ok = q["username"] == USER && q["password"] == PASS
            val body = when {
                x.requestURI.path == "/player_api.php" && !ok -> """{"user_info":{"auth":0}}"""
                x.requestURI.path == "/player_api.php" -> when (q["action"]) {
                    "get_live_categories" -> """[{"category_id":"1","category_name":"UK | General"},{"category_id":"2","category_name":"UK | Sports"},{"category_id":"3","category_name":"UK | Odds and ends"},{"category_id":"4","category_name":"FR | Général"},{"category_id":"5","category_name":"FR | Sports"},{"category_id":"6","category_name":"US | Events"},{"category_id":"7","category_name":"UK | Club channels"}]"""
                    "get_live_streams" -> streams.joinToString(",", "[", "]") { """{"num":${it.id},"name":"${it.name.replace("\"", "\\\"")}","stream_type":"live","stream_id":${it.id},"stream_icon":"http://logos.example/${it.id}.png","epg_channel_id":"${it.guide.orEmpty()}","category_id":"${it.category}","tv_archive":${if (it.days > 0) 1 else 0},"tv_archive_duration":${it.days}}""" }
                    else -> """{"user_info":{"auth":1,"status":"Active","active_cons":"${inUse.get()}","max_connections":"2"},"server_info":{"timezone":"Europe/London"}}"""
                }
                x.requestURI.path == "/xmltv.php" && ok -> guide()
                x.requestURI.path.startsWith("/scores/") -> scoreboard(x.requestURI.path, q["dates"].orEmpty())
                else -> null
            }
            if (body == null) x.sendResponseHeaders(404, -1) else body.toByteArray().let { x.sendResponseHeaders(200, it.size.toLong()); x.responseBody.write(it) }
            x.close()
        }
        server.start()
    }
    fun stop() = server.stop(0)

    private val hour get() = System.currentTimeMillis() / 3_600_000 * 3_600_000

    private fun scoreboard(path: String, day: String) = matches.filter { "/eng.1/" in path }.map { it to Instant.ofEpochMilli(hour + it.from * 3_600_000L) }
        .filter { (_, at) -> DateTimeFormatter.BASIC_ISO_DATE.format(at.atZone(ZoneOffset.UTC).toLocalDate()) == day }
        .joinToString(",", """{"events":[""", "]}") { (m, at) -> """{"id":"${m.home}","date":"$at","status":{"type":{"state":"pre","shortDetail":"Later"}},"competitions":[{"competitors":[{"homeAway":"home","team":{"id":"1","displayName":"${m.home}"}},{"homeAway":"away","team":{"id":"2","displayName":"${m.away}"}}]}]}""" }

    /** How many hours of what has already been its guide has. */
    @Volatile var back = 1
    private fun guide(): String {
        val hour = hour
        val stamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC)
        val ids = streams.mapNotNull { it.guide }.distinct()
        return ids.joinToString("", "<?xml version=\"1.0\"?><tv>") { """<channel id="$it"><display-name>$it</display-name></channel>""" } +
            shows.joinToString("") { """<programme start="${stamp.format(Instant.ofEpochMilli(hour + it.from * 3_600_000L))}" stop="${stamp.format(Instant.ofEpochMilli(hour + (it.from + it.hours) * 3_600_000L))}" channel="${it.guide}"><title>${it.title}</title><desc>${it.about}</desc></programme>""" } +
            (ids - shows.map { it.guide }.toSet()).joinToString("") { id -> (-back..30).joinToString("") { h -> """<programme start="${stamp.format(Instant.ofEpochMilli(hour + h * 3_600_000L))}" stop="${stamp.format(Instant.ofEpochMilli(hour + (h + 1) * 3_600_000L))}" channel="$id"><title>$guideTitle &amp; more $h</title><desc>On $id</desc>${pictures?.let { """<icon src="$it/$id/$h.jpg?w=1&amp;h=2"/>""" }.orEmpty()}</programme>""" } } + "</tv>"
    }

    companion object { const val USER = "somebody"; const val PASS = "s3cret-pass" }
}
