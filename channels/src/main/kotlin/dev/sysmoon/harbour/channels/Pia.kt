package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** They won't have it, and asking again won't change that. */
class Refused(message: String) : IOException(message)

/**
 * Private Internet Access. It has no WireGuard files to hand out: a login is good for a token, a token for having a key let in at one of
 * its servers, and that says the rest. It's done as in PIA's own scripts, https://github.com/pia-foss/manual-connections, which is where
 * the certificate comes from too.
 */
class Pia(private val login: String = "https://www.privateinternetaccess.com/api/client/v2/token", private val list: String = "https://serverlist.piaservers.net/vpninfo/servers/v6", ca: X509Certificate = own()) {
    class Server(val ip: String, val name: String, val port: Int)
    class Region(val id: String, val name: String, val country: String, val servers: List<Server>)
    /** What a server says to a key it lets in. */
    class Granted(val key: String, val endpoint: String, val address: String, val dns: List<String>)

    private val http = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    /** For the servers themselves, which are known by PIA's own certificate and nobody else's. */
    private val safe = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).connectTimeout(2_500, TimeUnit.MILLISECONDS).readTimeout(4, TimeUnit.SECONDS).run {
        val known = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); setCertificateEntry("pia", ca) }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(known) }.trustManagers.filterIsInstance<X509TrustManager>().single()
        sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust)
            .hostnameVerifier { name, session -> (session.peerCertificates.firstOrNull() as? X509Certificate)?.let { called(it, name) } == true }.build()
    }

    /** Where the list is kept, for a day when it can't be had. */
    @Volatile var file: File? = null
    @Volatile private var had: Pair<Long, List<Region>>? = null
    private val one = Any()

    /** Everywhere it has servers. What was heard a while ago will do if nobody answers now. */
    fun regions(): List<Region> = if (age() < KEPT_MS) checkNotNull(had).second else try { ask() } catch (e: IOException) { old() ?: throw e }
    /** The same, from whenever it was last heard. That's as good for finding a server, and nobody has to wait for it. */
    fun known(): List<Region> = old() ?: ask()
    /** How long ago it was heard, in milliseconds. */
    fun age(): Long = had?.let { System.nanoTime() / 1_000_000 - it.first } ?: Long.MAX_VALUE

    /** Asks for it now. */
    fun ask(): List<Region> = synchronized(one) {
        try {
            val said = get(list)
            read(said).also { all ->
                had = System.nanoTime() / 1_000_000 to all
                file?.let { f -> try { val part = File(f.path + ".part"); part.writeText(said); Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING) } catch (e: IOException) { Logs.w("Vpn", "PIA\u2019s list couldn\u2019t be kept: ${e.message}") } }
            }
        } catch (e: IOException) { throw IOException("PIA\u2019s list of servers can\u2019t be reached") }
    }
    private fun old(): List<Region>? = had?.second ?: try { file?.takeIf { it.exists() }?.let { read(it.readText()) } } catch (e: IOException) { null }

    /** Good for a day. */
    fun token(user: String, password: String): String {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("username", user).addFormDataPart("password", password).build()
        val (code, said) = try { http.newCall(Request.Builder().url(login).post(form).build()).execute().use { it.code to it.body?.string().orEmpty() } }
            catch (e: IOException) { throw IOException("PIA can\u2019t be reached to sign in") }
        if (code == 429) throw IOException("PIA wants a while before anybody tries that login again")
        if (code == 400 || code == 401 || code == 403) throw Refused("PIA didn\u2019t accept that username and password")
        return parse(said)?.text("token")?.ifEmpty { null } ?: throw IOException("PIA couldn\u2019t sign in just now (it said $code)")
    }

    /** Has [key] let in at [to]. [Refused] is that the [token] is no good any more. */
    fun register(to: Server, token: String, key: String): Granted {
        val url = HttpUrl.Builder().scheme("https").host(to.name).port(to.port).addPathSegment("addKey").addQueryParameter("pt", token).addQueryParameter("pubkey", key).build()
        val at = InetAddress.getByName(to.ip)
        val (code, said) = try { safe.newBuilder().dns(object : Dns { override fun lookup(hostname: String) = listOf(at) }).build().newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body?.string().orEmpty() } }
            // What went wrong could have the token in it.
            catch (e: IOException) { throw IOException("PIA\u2019s server ${to.name} isn\u2019t answering") }
        val o = parse(said)
        if (code == 401 || code == 403 || o?.text("status").let { it != null && it != "OK" }) throw Refused("PIA\u2019s server ${to.name} turned us away")
        fun must(what: String) = o?.text(what)?.ifEmpty { null } ?: throw IOException("PIA\u2019s server ${to.name} said something that makes no sense")
        return Granted(must("server_key"), "${to.ip}:${must("server_port")}", must("peer_ip"), (o?.get("dns_servers") as? JsonArray).orEmpty().mapNotNull { it.string() }.ifEmpty { throw IOException("PIA\u2019s server ${to.name} said nowhere to look names up") })
    }

    private fun get(url: String): String = http.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body?.string().orEmpty() else throw IOException("It said ${it.code}") }

    companion object {
        private const val KEPT_MS = 6 * 3_600_000L

        private fun own() = checkNotNull(Pia::class.java.getResourceAsStream("/pia.crt")).use { CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate }

        /** The list, which has a signature after it on lines of its own. */
        internal fun read(said: String): List<Region> {
            val o = parse(said.trimStart().substringBefore('\n')) ?: throw IOException("That isn\u2019t a list of servers")
            val port = ((((o["groups"] as? JsonObject)?.get("wg") as? JsonArray)?.firstOrNull() as? JsonObject)?.get("ports") as? JsonArray)?.firstOrNull()?.string()?.toIntOrNull() ?: 1337
            return (o["regions"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { r ->
                val servers = ((r["servers"] as? JsonObject)?.get("wg") as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { s -> Server(s.text("ip") ?: return@mapNotNull null, s.text("cn") ?: return@mapNotNull null, port) }
                val id = r.text("id") ?: return@mapNotNull null
                if (servers.isEmpty() || r.text("offline") == "true") null else Region(id, r.text("name") ?: id, r.text("country").orEmpty(), servers)
            }.sortedBy { it.name }.ifEmpty { throw IOException("There are no servers in that list") }
        }

        /** Whether a certificate is [name]'s own. PIA's have it in the older place, where nobody else looks these days. */
        internal fun called(c: X509Certificate, name: String): Boolean {
            val names = c.subjectAlternativeNames.orEmpty().filter { it[0] == 2 }.map { it[1].toString() }
            val common = javax.naming.ldap.LdapName(c.subjectX500Principal.name).rdns.firstOrNull { it.type.equals("CN", ignoreCase = true) }?.value?.toString()
            return (names + listOfNotNull(common)).any { it.equals(name, ignoreCase = true) }
        }

        private fun parse(said: String): JsonObject? = try { Json.parseToJsonElement(said) as? JsonObject } catch (e: IllegalArgumentException) { null }
    }
}
