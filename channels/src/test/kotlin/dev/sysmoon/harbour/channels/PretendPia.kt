package dev.sysmoon.harbour.channels

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A pretend PIA: the login, the list, and real WireGuard servers (../../tunnel/pretend). They know names that end in .example, which are
 * all this machine, and whatever they go to they go to from 127.0.0.9. There's one, in London, unless there are to be [others].
 * [name] is who its certificate says it is.
 */
class PretendPia(name: String = NAME, others: List<Triple<String, String, String>> = emptyList(), ip: String = "127.0.0.1") {
    private val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("Pretend CA").build()
    private val web = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    /** A server at [ip], which the list calls [name], and its certificate [says]. */
    inner class Server(val region: String, val ip: String, val name: String, says: String = name, port: Int = 0) {
        // As PIA's are: the name only where it used to go.
        private val own = HeldCertificate.Builder().commonName(says).signedBy(ca).build()
        private val process = ProcessBuilder("$TUNNEL/pretend").redirectError(ProcessBuilder.Redirect.INHERIT).start()
        private val lines = process.inputStream.bufferedReader()
        private val about: JsonObject = Json.parseToJsonElement(lines.readLine()).jsonObject
        private var server = begin(port)
        val port = server.address.port
        /** Whether it lets anybody in just now. */
        @Volatile var open = true
        @Volatile var registered = 0
        private var hole: List<java.io.Closeable>? = null

        @Synchronized internal fun tell(what: String) { process.outputStream.apply { write("$what\n".toByteArray()); flush() }; check(lines.readLine() == "done") { "It wouldn't $what" } }

        /** The one that had the port may take a moment to let go of it. */
        private fun <T> once(free: () -> T): T { repeat(40) { try { return free() } catch (e: java.net.BindException) { Thread.sleep(50) } }; return free() }

        private fun begin(port: Int): HttpsServer {
            val s = once { HttpsServer.create(InetSocketAddress(ip, port), 0) }
            s.httpsConfigurator = HttpsConfigurator(HandshakeCertificates.Builder().heldCertificate(own).build().sslContext())
            s.createContext("/addKey") { x ->
                val q = x.requestURI.rawQuery.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                when {
                    !open -> x.say(500, "")
                    q["pt"] !in tokens -> x.say(200, """{"status":"ERROR","message":"Login failed!"}""")
                    else -> {
                        tell("allow ${q["pubkey"]}")
                        registered++
                        x.say(200, """{"status":"OK","server_key":"${about.text("key")}","server_port":${about.text("endpoint")!!.substringAfter(':')},"server_ip":"$ip","server_vip":"${about.text("dns")}","peer_ip":"${about.text("address")}","peer_pubkey":"","dns_servers":["${about.text("dns")}"]}""")
                    }
                }
            }
            s.start()
            return s
        }

        /** The power goes: whoever is on it hears nothing more, and whoever comes to it gets no answer of any kind. */
        fun unplug() {
            tell("forget")
            server.stop(0)
            // With as many waiting as there's room for, nobody else is so much as turned away.
            val full = once { java.net.ServerSocket().apply { reuseAddress = true; try { bind(InetSocketAddress(ip, port), 1) } catch (e: java.io.IOException) { close(); throw e } } }
            hole = listOf<java.io.Closeable>(full) + List(3) { java.nio.channels.SocketChannel.open().apply { configureBlocking(false); connect(InetSocketAddress(ip, port)) } }
        }
        fun plugIn() { hole?.forEach { it.close() }; hole = null; server = begin(port) }
        fun stop() { hole?.forEach { it.close() }; server.stop(0); process.destroy() }
    }

    private val first = Server("uk", ip, NAME, name)
    val servers: List<Server> = listOf(first) + others.map { (region, ip, called) -> Server(region, ip, called, port = first.port) }
    operator fun get(name: String) = servers.first { it.name == name }

    val logins = CopyOnWriteArrayList<String>()
    /** The tokens it still takes. */
    val tokens = CopyOnWriteArrayList<String>()
    var open by first::open
    val registered get() = first.registered
    /** Where anybody can sign in, or see the list. */
    @Volatile var answering = true
    @Volatile var listed = 0
    /** Regions that are to be left off the list. */
    val missing = CopyOnWriteArrayList<String>()

    /** Everything that comes for this port is passed on to the same one here. */
    fun reach(port: Int) = servers.forEach { it.tell("open $port") }
    fun forget() = first.tell("forget")
    fun unplug() { answering = false; servers.forEach { it.unplug() } }
    fun plugIn() { answering = true; servers.forEach { it.plugIn() } }

    fun start() = apply {
        web.executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it, "pretend pia").apply { isDaemon = true } }
        web.createContext("/token") { x ->
            if (!answering) return@createContext x.close()
            val said = String(x.requestBody.readAllBytes())
            logins += said
            if ("p1234567" in said && PASSWORD in said) { val t = "token-${logins.size}"; tokens += t; x.say(200, """{"token":"$t"}""") } else x.say(401, """{"message":"authentication failed"}""")
        }
        web.createContext("/list") { x ->
            if (!answering) return@createContext x.close()
            listed++
            val regions = servers.groupBy { it.region }.filterKeys { it !in missing }.map { (id, all) -> """{"id":"$id","name":"${PLACES.getValue(id)}","country":"${if (id == "fr") "FR" else "GB"}","offline":false,"servers":{"wg":[${all.joinToString(",") { """{"ip":"${it.ip}","cn":"${it.name}"}""" }}]}}""" }
            x.say(200, """{"groups":{"wg":[{"name":"wireguard","ports":[${first.port}]}]},"regions":[${(regions + """{"id":"gone","name":"Atlantis","country":"XX","offline":true,"servers":{"wg":[{"ip":"127.0.0.1","cn":"wet"}]}}""").joinToString(",")}]}""" + "\n\nc2lnbmF0dXJl\nbW9yZSBvZiBpdA==\n")
        }
        web.start()
    }
    fun stop() { web.stop(0); servers.forEach { it.stop() } }

    fun pia(ca: java.security.cert.X509Certificate = this.ca.certificate) = "http://127.0.0.1:${web.address.port}".let { Pia("$it/token", "$it/list", ca) }

    private fun HttpExchange.say(status: Int, body: String) { sendResponseHeaders(status, if (body.isEmpty()) -1 else body.toByteArray().size.toLong()); if (body.isNotEmpty()) responseBody.write(body.toByteArray()); close() }

    companion object {
        const val NAME = "london401"
        const val USER = "p1234567"
        const val PASSWORD = "a-pia-password"
        /** Where whatever goes through it comes from. */
        const val FROM = "127.0.0.9"
        val PLACES = mapOf("uk" to "UK London", "uk_2" to "UK Streaming", "uk_m" to "UK Manchester", "fr" to "France")
        val TUNNEL: String = checkNotNull(System.getProperty("tunnel")) { "Run these with Gradle, which builds the tunnel first" }
    }
}
