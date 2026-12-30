package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException

/**
 * This TV as one of the house's speakers, as Music Assistant sees it. Sendspin is its own way of sending music: the TV rings
 * the server, says what it can play, and is sent sound with the moment each piece should be heard, so rooms play together.
 *
 * Nothing has to be paired: the TV says anyone in the house may play on it, which Music Assistant takes as it is.
 * It goes by the version of Sendspin that Music Assistant ships, which is a little behind the published one.
 */
class Sendspin(private val wire: Wire, private val me: Keys, private val name: String, private val version: String, state: State, private val ear: Ear,
               private val now: () -> Long = { System.nanoTime() / 1000 }) : Closeable {
    /** How this TV stands as a speaker. Not [free] while something else has the sound: then the music goes on without it. */
    data class State(val free: Boolean, val volume: Int, val muted: Boolean = false, val delay: Int = 0)

    /** What the server asks of a speaker. All from the line's own thread, which must not be kept waiting. */
    interface Ear {
        /** The server knows this TV, and the clocks agree. */
        fun ready()
        fun start(rate: Int, channels: Int)
        /** Sound to be heard when the server's clock says [at], in [body] from [from] on. */
        fun sound(at: Long, body: ByteArray, from: Int)
        /** Forget what hasn't been heard yet, or only what was for [since] and later. */
        fun clear(since: Long?)
        fun end()
        /** Asked for from elsewhere: a phone, another room. */
        fun asked(state: State)
    }

    val pulse = Pulse()
    @Volatile var state = state
        private set

    private lateinit var them: ByteArray
    private lateinit var noise: Noise
    /** One message at a time, in the order they were sealed. */
    private val pen = Any()
    /** Between one set of keys and the next, nothing may be said. */
    private var hushed = true
    private var playing = false
    @Volatile private var told = false
    @Volatile private var over = false

    /** Stays on the line until it ends. */
    fun run() {
        try {
            greet()
            while (true) hear(wire.next() ?: return)
        } finally { over = true; synchronized(clock) { clock.notifyAll() } }
    }

    /** The first words are in the clear: who each is, and how they will talk. */
    private fun greet() {
        val hello = said("client/init", JSONObject().put("client_id", me.name).put("version", 1).put("suite", "25519_ChaChaPoly_SHA256"))
        wire.send(hello)
        val answer = words()
        val a = JSONObject(answer)
        if (a.optString("type") != "server/init") throw IOException(a.optJSONObject("payload")?.optString("reason").orEmpty().ifEmpty { "That isn't a music server" })
        them = Keys.bytes(a.getJSONObject("payload").getString("server_id"))
        val (line, reply) = shake(words(), hello.toByteArray() + answer.toByteArray())
        wire.send(reply); noise = line
    }

    private fun words(): String = wire.receive() ?: throw IOException("The music server hung up")

    /** The server's half of a handshake, and this TV's answer to it. */
    private fun shake(message: String, before: ByteArray): Pair<Noise, String> {
        val m = JSONObject(message)
        if (m.optString("type") != "noise/handshake") throw IOException(m.optJSONObject("payload")?.optString("reason").orEmpty().ifEmpty { "That isn't a music server" })
        val line = Noise(me, them, before)
        line.read(Keys.bytes(m.getJSONObject("payload").getString("data")))
        // The one key everyone knows. It keeps the line private, and leaves who may play here to the server.
        return line to said("noise/handshake", JSONObject().put("data", Keys.text(line.write(ANYONE, "{}".toByteArray()))))
    }

    private var parts: ByteArrayOutputStream? = null

    private fun hear(m: Wire.Message) {
        val at = now()
        if (m.words) throw IOException("The music server stopped keeping it private")
        val plain = noise.unseal(m.body)
        when (plain.firstOrNull()?.toInt() ?: throw IOException("Said nothing")) {
            // A long one, in pieces: whether it's the first or the last is in the second byte, and the first says what they make.
            1 -> {
                val flags = plain[1].toInt()
                val whole = if (flags and 2 != 0) ByteArrayOutputStream().also { parts = it } else parts ?: throw IOException("The end of something with no beginning")
                whole.write(plain, 2, plain.size - 2)
                if (whole.size() > MOST) throw IOException("Too long a message")
                if (flags and 1 != 0) { parts = null; take(whole.toByteArray(), at) }
            }
            else -> take(plain, at)
        }
    }

    private fun take(plain: ByteArray, at: Long) {
        when (plain[0].toInt()) {
            0 -> JSONObject(String(plain, 1, plain.size - 1)).let { hear(it.optString("type"), it.optJSONObject("payload") ?: JSONObject(), it, at) }
            SOUND -> if (playing && plain.size > HEAD) {
                var t = 0L; for (i in 1..8) t = (t shl 8) or (plain[i].toLong() and 0xFF)
                ear.sound(t, plain, HEAD)
            }
        }
    }

    private fun hear(what: String, p: JSONObject, whole: JSONObject, at: Long) {
        when (what) {
            "server/time" -> synchronized(clock) { if (p.optLong("client_transmitted") == asked) { answer = Pulse.Answer(asked, p.getLong("server_received"), p.getLong("server_transmitted"), at); clock.notifyAll() } }
            "server/hello" -> say("client/hello", hello(), always = true)
            "server/activate" -> activate(p)
            "noise/handshake" -> synchronized(pen) {
                hushed = true
                val (line, reply) = shake(whole.toString(), noise.hash)
                put(reply); noise = line
            }
            "stream/start" -> p.optJSONObject("player")?.let {
                if (it.optString("codec") != "pcm" || it.optInt("bit_depth") != 16) throw IOException("Sent something this TV never said it could play")
                playing = true; ear.start(it.getInt("sample_rate"), it.getInt("channels"))
            }
            "stream/clear" -> if (mine(p)) ear.clear(p.optJSONObject("player")?.takeIf { it.has("from_timestamp") }?.getLong("from_timestamp") ?: p.takeIf { it.has("from_timestamp") }?.getLong("from_timestamp"))
            "stream/end" -> if (mine(p)) { playing = false; ear.end() }
            "server/command" -> p.optJSONObject("player")?.let { c ->
                val next = when (c.optString("command")) {
                    "volume" -> state.copy(volume = c.optInt("volume", state.volume).coerceIn(0, 100))
                    "mute" -> state.copy(muted = c.optBoolean("mute", state.muted))
                    "set_output_delay" -> state.copy(delay = c.optInt("output_delay_ms", state.delay).coerceIn(0, 5000))
                    else -> return
                }
                tell(next); ear.asked(next)
            }
        }
    }

    /** Whether a message about streams is about this one. With no list it's about them all. */
    private fun mine(p: JSONObject) = p.optJSONArray("roles")?.let { r -> List(r.length()) { r.optString(it) }.any { it.substringBefore('@') == "player" } } ?: true

    private fun hello() = JSONObject().put("name", name).put("supported_roles", JSONArray(listOf(ROLE)))
        .put("device_info", JSONObject().put("product_name", "Harbour").put("manufacturer", "Harbour").put("software_version", version))
        .put("$ROLE" + "_support", JSONObject().put("buffer_capacity", ROOM).put("supported_formats", JSONArray(RATES.map { JSONObject().put("codec", "pcm").put("channels", 2).put("sample_rate", it).put("bit_depth", 16) })))
        .put("supported_pair_methods", JSONObject()).put("unpaired_access", JSONObject().put("enabled", true))

    /** What the server means to do here. Playing is all this TV is for. */
    private fun activate(p: JSONObject) {
        val todo = p.optJSONArray("activities")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
        synchronized(pen) { hushed = false }
        if ("pairing" in todo) say("pair/abort", JSONObject().put("reason", "method_not_supported").put("pairing_index", p.optJSONObject("pairing")?.optInt("pairing_index") ?: 0))
        if (told) tell(state)
        else if (keeper == null) keeper = Thread(::keep, "pulse").apply { isDaemon = true; start() }
    }

    /** Says how this TV stands now. Before the clocks agree there is no saying anything, and what's said last is what counts. */
    fun tell(next: State) {
        state = next
        if (told) say("client/state", JSONObject().put("available", next.free).put("player", JSONObject()
            .put("volume", next.volume).put("muted", next.muted).put("output_delay_ms", next.delay)
            .put("required_lead_time_ms", LEAD).put("min_buffer_ms", LEAST).put("supported_commands", JSONArray(listOf("volume", "mute", "set_output_delay")))))
    }

    private fun say(what: String, p: JSONObject, always: Boolean = false) = synchronized(pen) { if (always || !hushed) put(said(what, p)) }
    private fun put(text: String) = wire.send(noise.seal(byteArrayOf(0) + text.toByteArray()))

    // The clock.
    private val clock = Object()
    private var asked = 0L
    private var answer: Pulse.Answer? = null
    private var keeper: Thread? = null

    /** Asks the time eight times over, and believes the quickest answer. Often at first, then every few seconds. */
    private fun keep() {
        try {
            val since = now(); var silent = 0
            while (!over) {
                val all = ArrayList<Pulse.Answer>()
                while (all.size < 8) all += ask() ?: break
                if (over) return
                // One that never came means the line was stalled, and then the others were late too.
                val best = if (all.size < 8) null else all.filter { it.doubt > 0 }.minByOrNull { it.doubt }
                if (best != null) {
                    silent = 0; pulse.take(best)
                    if (!told) { told = true; tell(state); ear.ready() }
                } else if (++silent >= 3) return wire.close()
                synchronized(clock) { if (!over) clock.wait(if (now() - since < 10_000_000) 1_000 else 5_000) }
            }
        } catch (e: IOException) { runCatching { wire.close() } }
    }

    private fun ask(): Pulse.Answer? {
        synchronized(clock) { answer = null; asked = now() }
        say("client/time", JSONObject().put("client_transmitted", asked))
        val until = System.nanoTime() + 1_500_000_000
        synchronized(clock) {
            while (answer == null && !over) { val left = (until - System.nanoTime()) / 1_000_000; if (left <= 0) return null; clock.wait(left) }
            return answer
        }
    }

    /** Off the line, saying so. */
    override fun close() {
        runCatching { if (told) say("client/goodbye", JSONObject().put("reason", "shutdown")); wire.leave() }
        over = true; wire.close()
    }

    companion object {
        private const val ROLE = "player@v1"
        private const val SOUND = 4
        /** What comes before the sound: which kind it is, when it's for, and how early it was sent. */
        private const val HEAD = 13
        private const val MOST = 8 * 1024 * 1024
        /** What fits here, unheard: about twenty seconds, so the Wi-Fi may stumble. */
        const val ROOM = 4_000_000
        val RATES = listOf(48_000, 44_100)
        /** How long before it's heard the first of it should come, and how much there should always be, in ms. */
        const val LEAD = 500
        const val LEAST = 200
        /** The key for a speaker anyone may play on. It's published, so it proves nothing. */
        val ANYONE = Noise.sha("sendspin-sentinel-psk-v1".toByteArray())

        private fun said(what: String, p: JSONObject) = JSONObject().put("type", what).put("payload", p).toString()
    }
}
