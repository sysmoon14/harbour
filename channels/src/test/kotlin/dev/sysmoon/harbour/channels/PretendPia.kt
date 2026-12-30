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
 * A pretend PIA: the login, the list, and one real WireGuard server (../../tunnel/pretend). It knows names that end in .example, which are
 * all this machine, and whatever it goes to it goes to from 127.0.0.9. [name] is who the server's certificate says it is.
 */
class PretendPia(name: String = NAME) {
    private val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("Pretend CA").build()
    // As PIA's are: the name only where it used to go.
    private val own = HeldCertificate.Builder().commonName(name).signedBy(ca).build()
    private val process = ProcessBuilder("$TUNNEL/pretend").redirectError(ProcessBuilder.Redirect.INHERIT).start()
    private val lines = process.inputStream.bufferedReader()
    private val about: JsonObject = Json.parseToJsonElement(lines.readLine()).jsonObject
    private val web = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    val logins = CopyOnWriteArrayList<String>()
    /** The tokens it still takes. */
    val tokens = CopyOnWriteArrayList<String>()
    /** Whether it lets anybody in just now. */
    @Volatile var open = true
    @Volatile var registered = 0

    @Synchronized private fun tell(what: String) { process.outputStream.apply { write("$what\n".toByteArray()); flush() }; check(lines.readLine() == "done") { "It wouldn't $what" } }
    /** Everything that comes for this port is passed on to the same one here. */
    fun reach(port: Int) = tell("open $port")
    fun forget() = tell("forget")

    fun start() = apply {
        web.createContext("/token") { x ->
            val said = String(x.requestBody.readAllBytes())
            logins += said
            if ("p1234567" in said && PASSWORD in said) { val t = "token-${logins.size}"; tokens += t; x.say(200, """{"token":"$t"}""") } else x.say(401, """{"message":"authentication failed"}""")
        }
        web.createContext("/list") { x ->
            x.say(200, """{"groups":{"wg":[{"name":"wireguard","ports":[${server.address.port}]}]},"regions":[{"id":"uk","name":"UK London","country":"GB","offline":false,"servers":{"wg":[{"ip":"127.0.0.1","cn":"$NAME"}]}},{"id":"gone","name":"Atlantis","country":"XX","offline":true,"servers":{"wg":[{"ip":"127.0.0.1","cn":"wet"}]}}]}""" + "\n\nc2lnbmF0dXJl\nbW9yZSBvZiBpdA==\n")
        }
        server.httpsConfigurator = HttpsConfigurator(HandshakeCertificates.Builder().heldCertificate(own).build().sslContext())
        server.createContext("/addKey") { x ->
            val q = x.requestURI.rawQuery.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            when {
                !open -> x.say(500, "")
                q["pt"] !in tokens -> x.say(200, """{"status":"ERROR","message":"Login failed!"}""")
                else -> {
                    tell("allow ${q["pubkey"]}")
                    registered++
                    x.say(200, """{"status":"OK","server_key":"${about.text("key")}","server_port":${about.text("endpoint")!!.substringAfter(':')},"server_ip":"127.0.0.1","server_vip":"${about.text("dns")}","peer_ip":"${about.text("address")}","peer_pubkey":"","dns_servers":["${about.text("dns")}"]}""")
                }
            }
        }
        web.start(); server.start()
    }
    fun stop() { web.stop(0); server.stop(0); process.destroy() }

    fun pia(ca: java.security.cert.X509Certificate = this.ca.certificate) = "http://127.0.0.1:${web.address.port}".let { Pia("$it/token", "$it/list", ca) }

    private fun HttpExchange.say(status: Int, body: String) { sendResponseHeaders(status, if (body.isEmpty()) -1 else body.toByteArray().size.toLong()); if (body.isNotEmpty()) responseBody.write(body.toByteArray()); close() }

    companion object {
        const val NAME = "london401"
        const val USER = "p1234567"
        const val PASSWORD = "a-pia-password"
        /** Where whatever goes through it comes from. */
        const val FROM = "127.0.0.9"
        val TUNNEL: String = checkNotNull(System.getProperty("tunnel")) { "Run these with Gradle, which builds the tunnel first" }
    }
}
