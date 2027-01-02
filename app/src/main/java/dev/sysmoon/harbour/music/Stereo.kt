package dev.sysmoon.harbour.music

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import android.util.Log
import dev.sysmoon.harbour.BuildConfig
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Keys
import dev.sysmoon.harbour.core.Reel
import dev.sysmoon.harbour.core.Sendspin
import dev.sysmoon.harbour.core.Wire
import java.net.URI
import kotlin.math.pow

/**
 * This TV as a speaker: it rings Music Assistant, and plays what it's sent, each piece at its own moment so that rooms are in time.
 *
 * Three things go on at once. One thread is on the line, one keeps the loudspeaker fed, and everything that's decided is decided on
 * the main thread. The TV's own volume is left alone: the music has one of its own, as every speaker in Music Assistant does.
 */
class Stereo(private val context: Context, private val home: Home) {
    /** Who hears about it. All on the main thread. */
    interface Home {
        /** The first of it can be heard, or it has stopped. */
        fun sounding(on: Boolean)
        /** Something else has the sound now. */
        fun lost()
        /** Its volume was changed from somewhere else. */
        fun turned(volume: Int, muted: Boolean, delay: Int)
    }

    @Volatile private var run = 0
    @Volatile private var line: Sendspin? = null
    @Volatile private var wire: Wire? = null
    private var open = false
    private var state = Sendspin.State(true, 60)
    /** The one who's talking to us knows it's us. */
    @Volatile var ready = false
        private set
    /** It's being heard. Main thread. */
    var sounding = false
        private set

    val volume get() = state.volume

    /** Rings [url], and goes on ringing. Main thread, but [me] is asked for on the line's own, as it can take a moment. */
    fun on(url: String, me: () -> Keys, name: String, state: Sendspin.State) {
        off()
        this.state = state
        open = true
        val mine = ++run
        Thread({
            var pause = 500L
            while (run == mine) {
                val since = System.nanoTime()
                val why = runCatching { talk(mine, url, me(), name) }.exceptionOrNull()
                if (run != mine) return@Thread
                Log.i("Harbour", "Music line closed: ${why?.message ?: "goodbye"}")
                if (System.nanoTime() - since > 30_000_000_000) pause = 500L
                runCatching { Thread.sleep(pause) }
                pause = (pause * 2).coerceAtMost(20_000)
            }
        }, "speaker").apply { isDaemon = true; start() }
    }

    fun off() {
        if (!open) return
        open = false
        val (l, w) = synchronized(this) { run++; (line to wire).also { line = null; wire = null } }
        ready = false
        firm = false
        finish()
        if (l != null || w != null) Hub.tunes.execute { runCatching { l?.close() }; runCatching { w?.close() } }
    }

    private fun talk(mine: Int, url: String, me: Keys, name: String) {
        val at = URI(url)
        val w = Wire.open("http://${at.host}:$PORT", "/sendspin", 40_000)
        try {
            val l = Sendspin(w, me, name, BuildConfig.VERSION_NAME, state, Ear(mine))
            synchronized(this) { if (run != mine) return; line = l; wire = w }
            l.run()
        } finally {
            synchronized(this) { if (wire === w) { line = null; wire = null; ready = false } }
            runCatching { w.close() }
            Hub.main.post { if (run == mine) finish() }
        }
    }

    /** What the server says, on the line's own thread: so nothing here waits for anything. */
    private inner class Ear(private val mine: Int) : Sendspin.Ear {
        private var record: Record? = null
        override fun ready() { ready = true }
        override fun start(rate: Int, channels: Int) {
            record?.takeIf { it.rate == rate && it.channels == channels && it.again() }?.let { return }
            record?.stop()
            record = Record(rate, channels).also { it.begin() }
        }
        override fun sound(at: Long, body: ByteArray, from: Int) { record?.takeIf { !it.gone }?.reel?.add(at, body, from) }
        // Another song, or another place in this one. It was quiet until now, if they pressed for it here.
        override fun clear(since: Long?) { record?.run { reel.clear(since); if (since == null) { wiped = true; Hub.main.post { fresh(this) } } } }
        override fun end() { record?.stop() }
        override fun asked(state: Sendspin.State) { Hub.main.post { if (run == mine) { this@Stereo.state = this@Stereo.state.copy(volume = state.volume, muted = state.muted, delay = state.delay); level(); home.turned(state.volume, state.muted, state.delay) } } }
    }

    // How loud. Main thread.

    /**
     * Quiet at once, whatever the server has still to say about it. Whatever it starts next is heard, or with [firm] nothing is until
     * [release]: somebody going through a few songs doesn't want to hear the ones on the way.
     */
    fun hush(firm: Boolean = false) { hushes++; hushed = now; this.firm = firm; begun = false; level() }
    fun unhush() { hushes++; hushed = null; firm = false; level() }
    private var hushes = 0
    private var hushed: Record? = null
    private var firm = false
    /** Something has started since, though nobody can hear it yet. */
    private var begun = false
    private fun fresh(r: Record) { if (firm) begun = true else if (hushed === r) unhush() }
    /** What has started so far isn't what they stopped at. */
    fun passed() { begun = false }
    /** What they stopped at is on. It's heard now if it has started, and if it hasn't, as soon as it does. */
    fun release() {
        if (!firm) return
        if (begun) return unhush()
        firm = false
        hushed = now
        level()
        // It says it's playing. If the start of it was missed, it mustn't be silent all the way through.
        val was = hushes
        Hub.main.postDelayed({ if (hushes == was) unhush() }, 2_500)
    }
    private var ducked = false
    /** Something short has the sound: a doorbell, or somebody talking to the TV. */
    private var held = false

    fun turn(to: Int) { state = state.copy(volume = to.coerceIn(0, 100), muted = false); level(); tell() }
    /** How far ahead of the picture, so to speak, this TV's sound has to be sent, in milliseconds. */
    fun delay(ms: Int) { state = state.copy(delay = ms); tell() }
    /** Whether this TV can play at all just now. */
    fun free(on: Boolean) { if (state.free != on) { state = state.copy(free = on); tell() } }
    private fun tell() { val s = state; Hub.tunes.execute { runCatching { line?.tell(s) } } }

    private fun level() { now?.gain = if (state.muted || held || firm || now != null && hushed === now) 0f else (state.volume / 100f).pow(1.5f) * if (ducked) .2f else 1f }

    // The sound itself.

    /** What's being played, if anything is. Main thread. */
    private var now: Record? = null

    private fun heard(r: Record) {
        if (now !== r || sounding) return
        sounding = true
        home.sounding(true)
    }

    private fun finish() {
        now?.stop()
        now = null
        hushed = null
        if (sounding) { sounding = false; home.sounding(false) }
        // Between one song and the next, nobody else gets a turn.
        Hub.main.removeCallbacks(give)
        Hub.main.postDelayed(give, 1_500)
    }

    /** One stretch of music, from the server's start to its end, and the loudspeaker it's for. */
    private inner class Record(val rate: Int, val channels: Int) {
        val reel = Reel(rate, channels)
        @Volatile var over = false
        /** What the loudspeaker still has in hand isn't wanted either. */
        @Volatile var wiped = false
        @Volatile var gain = 0f
        /** Nobody is playing it any more, so there's no sense in giving it more to play. */
        @Volatile var gone = false
            private set

        /** The next stretch follows on from this one, if it's not too late. */
        @Synchronized fun again(): Boolean { if (gone) return false; over = false; reel.clear(); wiped = true; Hub.main.post { if (now === this) fresh(this) }; return true }
        @Synchronized private fun leave(): Boolean { if (over) gone = true; return gone }

        /** Not another note, whatever is still in hand. */
        fun stop() { over = true; reel.clear(); wiped = true }

        fun begin() {
            Hub.main.post { now = this; if (firm) begun = true; Hub.main.removeCallbacks(give); level(); if (!take()) { stop(); now = null; home.lost() } }
            Thread(::play, "stereo").apply { priority = Thread.MAX_PRIORITY; start() }
        }

        private fun play() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            // A loudspeaker can go: the sound system was switched, or HDMI let go for a moment. There's most likely another to be had.
            var tries = 0
            var failed = false
            while (true) {
                val since = System.nanoTime()
                try { feed(); break } catch (e: Exception) {
                    Log.w("Harbour", "The loudspeaker stopped: ${e.message}")
                    if (System.nanoTime() - since > 30_000_000_000) tries = 0
                    if (leave()) break
                    if (++tries > TRIES) { failed = true; break }
                    reel.lost()
                    Thread.sleep(250L shl tries)
                }
            }
            synchronized(this) { gone = true; over = true; reel.clear() }
            Hub.main.post { if (now === this) { if (failed) { hush(); home.lost() }; finish() } }
        }

        private fun feed() {
            val step = channels * 2
            val quiet = ByteArray(rate / 100 * step)
            var out = loudspeaker(rate, channels)
            try {
                var wrote = 0L
                var began = System.nanoTime()
                var loud = 0f
                var dry = 0
                var told = false
                var spare = 0
                while (true) {
                    // What it has in hand is from before. A new one is surer to know its place than one that has been emptied.
                    if (wiped) { wiped = false; if (wrote > 0) { out.close(); out = loudspeaker(rate, channels); wrote = 0; began = System.nanoTime(); loud = 0f; dry = 0 }; reel.lost() }
                    if (loud != gain) { loud = gain; out.loud(loud) }
                    out.dry.let { if (it != dry) { dry = it; reel.lost() } }
                    // When the next of it will be heard. Until it can say, it's given silence to get going on.
                    val sure = out.heard(wrote)
                    val heard = sure ?: (began / 1000 + wrote * 1_000_000 / rate + GUESS).coerceAtLeast(System.nanoTime() / 1000)
                    val pulse = line?.pulse
                    val b = if (pulse == null || sure == null && System.nanoTime() - began < 400_000_000L) null else reel.next(heard) { pulse.here(it) - state.delay * 1000L }
                    if (b == null && over && reel.empty) {
                        // Whatever is still on its way out has to have been heard first, and something may be right behind it.
                        if (spare++ > out.room * 100 / rate + 5 && leave()) break
                    } else spare = 0
                    val next = b ?: quiet
                    wrote += out.write(next) / step
                    if (!told && b != null && b.any { it != 0.toByte() }) { told = true; Hub.main.postDelayed({ heard(this) }, ((heard - System.nanoTime() / 1000) / 1000).coerceIn(0, 2_000)) }
                }
            } finally { out.close() }
        }
    }

    /** As much of a loudspeaker as matters here. It starts silent. */
    interface Out {
        /** How many steps it holds. */
        val room: Int
        /** How often it has run out. */
        val dry: Int
        /** Waits for room. How many bytes it took. */
        fun write(b: ByteArray): Int
        fun loud(v: Float)
        /** When the step after [wrote] of them is heard, in millionths of a second by this TV's clock, or null while it can't say. */
        fun heard(wrote: Long): Long?
        fun close()
    }

    private class Track(private val rate: Int, channels: Int) : Out {
        private val stamp = AudioTimestamp()
        private val track: AudioTrack
        init {
            val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO).build()
            val least = AudioTrack.getMinBufferSize(rate, format.channelMask, format.encoding).coerceAtLeast(rate / 50 * channels * 2)
            track = AudioTrack.Builder().setAudioAttributes(MUSIC).setAudioFormat(format).setBufferSizeInBytes(least * 4).setTransferMode(AudioTrack.MODE_STREAM).build()
            if (Build.VERSION.SDK_INT >= 31) track.setStartThresholdInFrames(1)
            track.setVolume(0f)
            track.play()
        }
        override val room get() = track.bufferSizeInFrames
        override val dry get() = track.underrunCount
        override fun write(b: ByteArray): Int = track.write(b, 0, b.size, AudioTrack.WRITE_BLOCKING).also { check(it >= 0) { "error $it" } }
        override fun loud(v: Float) { track.setVolume(v) }
        override fun heard(wrote: Long): Long? = if (track.getTimestamp(stamp) && stamp.framePosition > 0) stamp.nanoTime / 1000 + (wrote - stamp.framePosition) * 1_000_000 / rate else null
        // What it still has in hand isn't heard.
        override fun close() { runCatching { track.pause(); track.flush() }; track.release() }
    }

    // Whose turn it is to make a sound. Main thread.

    private val sound = context.getSystemService(AudioManager::class.java)
    private var mine = false
    private val give: Runnable = Runnable { if (now == null && mine) { mine = false; sound.abandonAudioFocusRequest(ask); runCatching { context.unregisterReceiver(unplugged) } } }
    private val tooLong: Runnable = Runnable { if (held) { mine = false; sound.abandonAudioFocusRequest(ask); held = false; hush(); home.lost() } }
    private val ask: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(MUSIC).setOnAudioFocusChangeListener({ change ->
        Hub.main.removeCallbacks(tooLong)
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> { mine = false; held = false; hush(); home.lost() }
            // Something short, it says. If it goes on, it wasn't.
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { held = true; Hub.main.postDelayed(tooLong, 8_000) }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> ducked = true
            AudioManager.AUDIOFOCUS_GAIN -> { held = false; ducked = false }
        }
        level()
    }, Hub.main).build()

    private fun take(): Boolean {
        if (mine) return true
        held = false
        ducked = false
        mine = sound.requestAudioFocus(ask) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (mine) context.registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        return mine
    }

    /** Headphones came out, or the sound system went off: not out loud. */
    private val unplugged = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { if (now != null) { hush(); home.lost() } } }

    companion object {
        /** Where Music Assistant's own way of sending music is answered. */
        var PORT = 8927
        private const val GUESS = 60_000L
        /** Loudspeakers that can fail one after another before the music stops here, which is after half a minute. */
        internal var TRIES = 6
        /** Something to be heard from. A test has one of its own. */
        var loudspeaker: (Int, Int) -> Out = ::Track
        val MUSIC: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    }
}
