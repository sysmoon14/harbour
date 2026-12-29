package dev.sysmoon.harbour.channels

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

/** A pretend TV provider, with the kind of login and the kind of list real ones have. */
class Provider(port: Int = 0) {
    class Stream(val id: Int, val name: String, val guide: String?, val category: Int)
    var streams = listOf(
        Stream(11, "UK: BBC ONE HD", "bbcone.uk", 1), Stream(12, "UK: BBC ONE FHD", "bbcone.uk", 1), Stream(13, "UK: BBC TWO FHD", "bbctwo.uk", 1),
        Stream(21, "UK: Sky Sports Main Event FHD", "skysportsmainevent.uk", 2), Stream(22, "UK: Sky Sports Main Event UHD", "skysportsmainevent.uk", 2),
        Stream(31, "UK: Fish & Chips \"TV\"", "fish.uk", 3), Stream(41, "FR: Chaîne Une", "une.fr", 4),
    )
    val inUse = AtomicInteger(0)
    @Volatile var guideTitle = "News at Six"
    private val server = HttpServer.create(InetSocketAddress(port), 0)
    val url get() = "http://127.0.0.1:${server.address.port}"

    fun start() = apply {
        server.createContext("/") { x ->
            val q = x.requestURI.query.orEmpty().split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            val ok = q["username"] == USER && q["password"] == PASS
            val body = when {
                x.requestURI.path == "/player_api.php" && !ok -> """{"user_info":{"auth":0}}"""
                x.requestURI.path == "/player_api.php" -> when (q["action"]) {
                    "get_live_categories" -> """[{"category_id":"1","category_name":"UK | General"},{"category_id":"2","category_name":"UK | Sports"},{"category_id":"3","category_name":"UK | Odds and ends"},{"category_id":"4","category_name":"FR | Général"}]"""
                    "get_live_streams" -> streams.joinToString(",", "[", "]") { """{"num":${it.id},"name":"${it.name.replace("\"", "\\\"")}","stream_type":"live","stream_id":${it.id},"stream_icon":"http://logos.example/${it.id}.png","epg_channel_id":"${it.guide}","category_id":"${it.category}","tv_archive":0}""" }
                    else -> """{"user_info":{"auth":1,"status":"Active","active_cons":"${inUse.get()}","max_connections":"2"},"server_info":{"timezone":"Europe/London"}}"""
                }
                x.requestURI.path == "/xmltv.php" && ok -> guide()
                else -> null
            }
            if (body == null) x.sendResponseHeaders(404, -1) else body.toByteArray().let { x.sendResponseHeaders(200, it.size.toLong()); x.responseBody.write(it) }
            x.close()
        }
        server.start()
    }
    fun stop() = server.stop(0)

    private fun guide(): String {
        val hour = System.currentTimeMillis() / 3_600_000 * 3_600_000
        val stamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC)
        val ids = streams.mapNotNull { it.guide }.distinct()
        return ids.joinToString("", "<?xml version=\"1.0\"?><tv>") { """<channel id="$it"><display-name>$it</display-name></channel>""" } +
            ids.joinToString("") { id -> (-1..30).joinToString("") { h -> """<programme start="${stamp.format(Instant.ofEpochMilli(hour + h * 3_600_000L))}" stop="${stamp.format(Instant.ofEpochMilli(hour + (h + 1) * 3_600_000L))}" channel="$id"><title>$guideTitle &amp; more $h</title><desc>On $id</desc></programme>""" } } + "</tv>"
    }

    companion object { const val USER = "somebody"; const val PASS = "s3cret-pass" }
}
