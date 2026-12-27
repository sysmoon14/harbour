package dev.sysmoon.harbour.play

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import dev.sysmoon.harbour.core.Actor
import dev.sysmoon.harbour.core.Faces
import dev.sysmoon.harbour.link.Net
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Says who is on the screen. While a film plays this keeps a few small pictures of the last quarter of a minute, and
 * does nothing with them. When it's paused, or someone asks who's in it, they go to Immich's face matcher at home and
 * what comes back is compared with Silo's photos of the cast. Nothing here is ever waited for: [found] says who, on
 * the main thread, again each time there's someone else. Everything is asked for on the main thread too.
 */
class Lookout(private val dir: File, private val video: SurfaceView, private val frames: Frames, private val found: (List<String>) -> Unit) {
    private class Glimpse(val at: Double, val jpeg: ByteArray)

    private val main = Handler(Looper.getMainLooper())
    private val queue = LinkedBlockingDeque<Runnable>()
    private val hand = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, queue) { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 4); r.run() }, "who that is") }
    /** Copying what's on the screen holds up whoever asks for it, so that's never the main thread. */
    private val eyes = lazy { HandlerThread("glimpses", Process.THREAD_PRIORITY_DEFAULT + 4).apply { start() } }
    private val eye by lazy { Handler(eyes.value.looper) }

    /** Each film, and each time of asking. What was asked for an older one is let go. */
    @Volatile private var film = 0
    @Volatile private var turn = 0
    @Volatile private var url = ""
    /** Those there's any point in looking for. Null until Silo has said who's in it. */
    private var cast: List<Actor>? = null
    private val past = ArrayDeque<Glimpse>()
    private var asked = -1.0
    /** Where in the film the last answer was about. */
    private var told = -1.0
    /** Copies that didn't work, in a row. Some TVs can't copy some films. */
    private var blind = 0

    // On the eye's thread.
    private var sheet: Bitmap? = null

    // On the worker.
    private val known = LinkedHashMap<String, FloatArray>()
    private val faceless = HashSet<String>()
    private var pictures = ArrayList<List<Faces.Face>>()
    /** How many of those are the scene itself. Any more are from before it. */
    private var recent = 0
    private var said = emptyList<String>()
    /** Which time of asking those are for. */
    private var whose = 0
    /** When the face matcher last didn't answer. */
    private var away = 0L

    val on get() = url.isNotEmpty()

    /** Another film, with the face matcher at [url], or nothing if there isn't one. */
    fun begin(url: String) { end(); this.url = url }

    fun end() {
        film++; turn++
        main.removeCallbacks(say)
        // Most TVs have nobody to ask, and then none of this is ever set going.
        val was = on
        url = ""
        cast = null
        past.clear()
        asked = -1.0
        told = -1.0
        blind = 0
        if (!was || hand.isShutdown) return
        queue.clear()
        hand.execute { known.clear(); faceless.clear(); pictures = ArrayList(); said = emptyList(); away = 0 }
    }

    fun close() { if (on) { end(); hand.execute(::prune) }; hand.shutdown(); if (eyes.isInitialized()) eyes.value.quitSafely() }

    /** Learns the faces of [all] who are in it. Each is only ever done once, so for most films it's nothing. False if there's nobody to look for. */
    fun meet(all: List<Actor>): Boolean {
        if (!on) return false
        cast = all.filter(Faces::seen)
        learn()
        return cast!!.isNotEmpty()
    }

    private fun learn() {
        val mine = film
        cast?.forEach { a ->
            hand.execute {
                if (mine != film || a.id in known || a.id in faceless) return@execute
                val file = File(dir, Frames.name(a.picture))
                val kept = file.takeIf { it.exists() }?.readBytes()
                if (kept != null && (kept.isEmpty() || kept.size == Faces.SIZE * 4)) return@execute keep(a, kept)
                frames.file(a.picture) { photo -> if (mine == film) hand.execute { if (mine == film && a.id !in known && a.id !in faceless) study(a, photo, file) } }
            }
        }
    }

    private fun study(a: Actor, photo: File, to: File) {
        // Nobody in some of them: they're a drawing, or somebody's back.
        val like = (ask(photo.readBytes()) ?: return).firstOrNull()?.like
        val b = if (like == null) ByteArray(0) else ByteBuffer.allocate(like.size * 4).also { it.asFloatBuffer().put(like) }.array()
        dir.mkdirs()
        runCatching { to.writeBytes(b) }
        keep(a, b)
    }

    private fun keep(a: Actor, b: ByteArray) {
        if (b.isEmpty()) { faceless += a.id; return }
        known[a.id] = FloatArray(Faces.SIZE).also { ByteBuffer.wrap(b).asFloatBuffer().get(it) }
        // They may be who was asked about while this was still being found out.
        if (whose == turn) tell(whose, first = false, more = true)
    }

    /** Keeps a picture of what's on now, [at] this far in. */
    fun glimpse(at: Double) {
        if (!on || blind >= GIVEN_UP) return
        val mine = film
        take { b -> if (mine == film && b != null) { past.addFirst(Glimpse(at, b)); while (past.size > KEPT) past.removeLast() } }
    }

    /** Lets go of who was somewhere else in the film. */
    fun fresh(at: Double) { if (told >= 0 && abs(at - told) > RECENT) { told = -1.0; found(emptyList()) } }

    /** Someone may want to know who's on the screen, [at] this far in. */
    fun look(at: Double) {
        if (!on || cast?.isEmpty() == true || abs(at - asked) < 1) return
        asked = at
        val mine = ++turn
        main.removeCallbacks(say)
        fresh(at)
        // Whoever wasn't learnt because nobody was answering.
        learn()
        take { b ->
            if (mine != turn) return@take
            val before = past.filter { it.at > at - RECENT && it.at < at + 1 }.sortedByDescending { it.at }
            val close = listOfNotNull(b) + before.filter { it.at > at - CLOSE }.map { it.jpeg }
            val far = before.filter { it.at <= at - CLOSE }.map { it.jpeg }
            // The little ones Silo made will do, for a film this TV won't copy.
            if (close.isEmpty() && far.isEmpty()) frames.cuts(List(3) { (at - it * maxOf(frames.every, 4.0)).coerceAtLeast(0.0) }.distinct()) { compare(mine, it, emptyList()) } else compare(mine, close, far)
        }
    }

    /** They've gone on watching. */
    fun forget() { if (asked < 0) return; asked = -1.0; turn++; main.removeCallbacks(say) }

    /** The [close] ones are the scene. The [far] ones may be another, so they're only any use while nobody has been found. */
    private fun compare(mine: Int, close: List<ByteArray>, far: List<ByteArray>) {
        if (hand.isShutdown) return
        // Before anyone still being learnt. What's on the screen goes first, and is answered before the rest are asked about.
        val began = SystemClock.elapsedRealtime()
        queue.offerFirst(Runnable {
            if (mine != turn) return@Runnable
            whose = mine
            pictures = ArrayList()
            recent = close.size
            said = emptyList()
            (close + far).forEachIndexed { i, jpeg ->
                if (mine != turn || i >= close.size && said.isNotEmpty()) return@Runnable
                val got = ask(jpeg) ?: return@Runnable
                pictures += got
                tell(mine, pictures.size == 1, i < close.size - 1)
                Log.i("Harbour", "Who that is: ${said.size} of ${got.size} known, from picture ${i + 1} of ${close.size} and ${far.size}, after ${SystemClock.elapsedRealtime() - began} ms, with ${known.size} learnt")
            }
        })
        hand.prestartAllCoreThreads()
    }

    /** With [more] about to come it's held for a moment, so that everyone finds their place at once rather than one after another. */
    private fun tell(mine: Int, first: Boolean, more: Boolean) {
        val who = Faces.scene(pictures.take(recent), known).ifEmpty { Faces.scene(pictures.drop(recent), known) }
        if (who == said && !first && more) return
        said = who
        main.post {
            main.removeCallbacks(say)
            if (mine != turn) return@post
            ready = who
            if (more) main.postDelayed(say, HOLD) else say.run()
        }
    }
    private var ready = emptyList<String>()
    private val say = Runnable { told = asked; found(ready) }

    /** The faces in a picture. Null if nobody's answering, and then they're left alone for a while. */
    private fun ask(jpeg: ByteArray): List<Faces.Face>? {
        val to = url
        if (to.isEmpty() || away > 0 && SystemClock.elapsedRealtime() - away < REST) return null
        return runCatching { Faces.of(JSONObject(Net.send("$to/predict", Faces.TYPE, Faces.ask(jpeg)))).also { away = 0 } }
            .onFailure { Log.w("Harbour", "Who that is: ${it.message}"); away = SystemClock.elapsedRealtime() }.getOrNull()
    }

    /** What's on the screen without anything of ours over it, or null if it can't be had or there's nothing to see. */
    private fun take(then: (ByteArray?) -> Unit) {
        val w = video.width
        val h = video.height
        if (w == 0 || h == 0 || hand.isShutdown) return then(null)
        val high = maxOf(2, WIDE * h / w)
        fun done(ok: Boolean, b: ByteArray?) { main.post { blind = if (ok) 0 else blind + 1; if (blind == GIVEN_UP) Log.i("Harbour", "This TV can't copy this film"); then(b) } }
        eye.post {
            val b = sheet?.takeIf { it.height == high } ?: Bitmap.createBitmap(WIDE, high, Bitmap.Config.ARGB_8888).also { sheet = it }
            runCatching { copy(video, b, eye) { ok -> done(ok, if (ok && !dark(b)) jpeg(b) else null) } }.onFailure { done(false, null) }
        }
    }

    /** All black. That's what a film that mustn't be copied looks like, and there's nobody in it either way. */
    private fun dark(b: Bitmap): Boolean {
        for (y in 1..8) for (x in 1..15) { val c = b.getPixel(b.width * x / 16, b.height * y / 9); if (maxOf(c shr 16 and 255, c shr 8 and 255, c and 255) > 20) return false }
        return true
    }

    private fun prune() { dir.listFiles()?.let { l -> if (l.size > MOST) l.sortedBy { it.lastModified() }.take(l.size - MOST * 2 / 3).forEach { it.delete() } } }

    internal companion object {
        /** Tests have their own way: there's no film on what they run on. */
        var copy: (SurfaceView, Bitmap, Handler, (Boolean) -> Unit) -> Unit = { from, to, on, then -> PixelCopy.request(from, to, { then(it == PixelCopy.SUCCESS) }, on) }
        /** Wide enough to know anyone by who could be known at all: larger found nobody else. */
        const val WIDE = 960
        /** How many pictures, and how many seconds back they may be from. */
        private const val KEPT = 4
        private const val RECENT = 20.0
        /** Further back than this may be somewhere else, with somebody else. */
        private const val CLOSE = 9.0
        private const val HOLD = 200L
        /** How often to take one, in milliseconds. */
        const val EVERY = 4_000L
        private const val GIVEN_UP = 3
        private const val REST = 30_000L
        private const val MOST = 6_000

        fun jpeg(b: Bitmap): ByteArray = ByteArrayOutputStream(80_000).also { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }
}
