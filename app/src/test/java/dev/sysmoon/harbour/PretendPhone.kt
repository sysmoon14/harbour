package dev.sysmoon.harbour

import dev.sysmoon.harbour.core.Nearby
import dev.sysmoon.harbour.link.Whisper
import org.bouncycastle.tls.BasicTlsPSKExternal
import org.bouncycastle.tls.BasicTlsPSKIdentity
import org.bouncycastle.tls.CipherSuite
import org.bouncycastle.tls.PRFAlgorithm
import org.bouncycastle.tls.PSKTlsClient
import org.bouncycastle.tls.ProtocolVersion
import org.bouncycastle.tls.TlsClientProtocol
import org.bouncycastle.tls.TlsPSKExternal
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.Vector
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Silo's app on a phone, as far as a TV on the same network can tell. An iPhone's only knows the [older] way of keeping a line private. */
class PretendPhone(port: Int, private val older: Boolean = false, private val answers: Boolean = true) {
    private val socket = Socket(InetAddress.getLoopbackAddress(), port)
    private val line = TlsClientProtocol(socket.getInputStream(), socket.getOutputStream())
    val heard = CopyOnWriteArrayList<JSONObject>()
    @Volatile var over = false

    init {
        line.connect(object : PSKTlsClient(BcTlsCrypto(SecureRandom()), BasicTlsPSKIdentity(Whisper.NAME.toByteArray(), Whisper.key())) {
            override fun getSupportedCipherSuites() = if (older) intArrayOf(CipherSuite.TLS_PSK_WITH_AES_128_GCM_SHA256) else intArrayOf(CipherSuite.TLS_AES_128_GCM_SHA256, CipherSuite.TLS_PSK_WITH_AES_128_GCM_SHA256)
            override fun getSupportedVersions(): Array<ProtocolVersion> = if (older) arrayOf(ProtocolVersion.TLSv12) else arrayOf(ProtocolVersion.TLSv13, ProtocolVersion.TLSv12)
            override fun getExternalPSKs(): Vector<*>? = if (older) null else Vector<TlsPSKExternal>().apply { add(BasicTlsPSKExternal(Whisper.NAME.toByteArray(), crypto.createSecret(Whisper.key()), PRFAlgorithm.tls13_hkdf_sha256)) }
        })
        thread(isDaemon = true) {
            runCatching { while (true) { val o = Nearby.read(line.inputStream) ?: break; if (o.getString("type") == "ping") { if (answers) say("pong") } else heard += o } }
            over = true
        }
    }

    @Synchronized fun say(kind: String, what: JSONObject? = null) { line.outputStream.write(Nearby.pack(Nearby.say(kind, what))); line.outputStream.flush() }
    /** What Silo's app would never say. */
    @Synchronized fun nonsense(text: String) { val b = text.toByteArray(); line.outputStream.write(byteArrayOf((b.size ushr 24).toByte(), (b.size ushr 16).toByte(), (b.size ushr 8).toByte(), b.size.toByte()) + b); line.outputStream.flush() }
    fun hello(server: String, device: String = "phone-1", identity: String = "", can: List<String> = listOf("close_reason", "replace_confirmation", "handoff_approved", "context_actions_v1", "command_receipt_v1")) = say("hello",
        JSONObject().put("role", "phone").put("deviceName", "Nell's phone").put("deviceId", device).put("serverId", Nearby.id(server)).put("serverIdentity", identity).put("supportedVersions", JSONArray(listOf(2))).put("features", JSONArray(can)))
    fun offer(server: String, profile: String, id: String = "r1", more: Map<String, Any> = emptyMap()) = say("handoff_offer",
        JSONObject().put("requestId", id).put("serverId", Nearby.id(server)).put("serverURL", server).put("profileId", profile).also { o -> more.forEach { (k, v) -> o.put(k, v) } })
    fun launch(server: String, film: String, more: Map<String, Any> = emptyMap()) = say("launch", JSONObject().put("serverId", Nearby.id(server)).put("playback", JSONObject().put("contentId", film).put("startFromBeginning", false).also { o -> more.forEach { (k, v) -> o.put(k, v) } }))
    fun control(name: String, id: String = "", more: Map<String, Any?> = emptyMap()) = say("control", JSONObject().put("name", name).also { o -> if (id.isNotEmpty()) o.put("commandId", id); more.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } })

    fun all(kind: String) = heard.filter { it.getString("type") == kind }.map(Nearby::of)
    fun last(kind: String) = all(kind).lastOrNull()
    /** Whether something it asked for was done, or null if nobody has said. */
    fun did(id: String) = all("command_receipt").lastOrNull { it.getString("commandId") == id }?.getBoolean("accepted")
    fun close() { runCatching { socket.close() } }
}
