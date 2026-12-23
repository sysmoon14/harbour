package dev.sysmoon.harbour.bg

import android.graphics.Bitmap
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.QuietGate
import dev.sysmoon.harbour.core.Rotation
import dev.sysmoon.harbour.core.Scene
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.core.Toys
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.ui.Shade
import java.io.File
import java.time.LocalTime
import java.util.Random

/**
 * Chooses what is behind the home screen and when it changes.
 *
 * The last picture is back within a frame or two of opening. Changes wait for
 * the remote to be still, and an aerial only ever starts from a still picture.
 *
 * While resting it shows your own photos, if you chose any. They give way to a
 * landscape as the menus come back.
 *
 * For a child it is a picture from the film or show they have stopped on, and one of the drawn scenes behind everything else.
 */
class Director(private val view: Backdrop, private val store: Store, private val gate: QuietGate, private val onScene: (Scene?) -> Unit) {
    private val rotation = Rotation(Random())
    private var running = false
    private var still: Scene? = null
    @Volatile private var resting = false
    private var turns = 0
    private val toys = Toybox(Hub.app)
    /** What is up was chosen for somebody else. */
    private var stale = false

    /** The film or show a child is on, those near it, and whose picture is up. */
    private var stopped: Card? = null
    private var near: List<Card> = emptyList()
    private var up: String? = null
    /** Counts what has been asked for and shown, so that something late can tell it has been overtaken. */
    @Volatile private var asks = 0
    private var shows = 0
    private val scenery = Scenery(File(Hub.app.cacheDir, "behind"), gate).apply { landed = { if (it == stopped?.let(this::key)) settle() } }
    private val arriving = Runnable { arrive() }

    /** Called on every press, so it only takes note. */
    fun about(card: Card, row: List<Card>) {
        if (!young) return
        near = row
        if (card == stopped) return
        stopped = card
        settle()
    }

    /** Someone pressed something: the picture waits until they've stopped. */
    fun press() { if (young) settle() }

    private fun settle() {
        asks++
        Hub.main.removeCallbacks(arriving)
        if (running && young && !resting) Hub.main.postDelayed(arriving, STOP_MS)
    }

    /** [fresh] when what is up was for somebody else, and has to go whatever is found. */
    private fun arrive(fresh: Boolean = false) {
        if (!running || !young || resting) return
        val card = stopped
        val key = card?.let(scenery::key)
        fun landscape() { if (fresh) nextStill(first = true) else if (up != null) nextStill(first = true, ms = QUICK) }
        if (card == null || key == null) return landscape()
        scenery.want(listOf(card) + near + Hub.cards(Hub.CARRY_ON) + Hub.cards(Hub.LIBRARY))
        if (key == up) return
        val ask = asks
        Hub.scene.execute {
            val found = if (ask == asks) scenery.open(key, NOTHING) else null
            Hub.main.post {
                if (!running || !young || resting) return@post
                // Not known yet, or no longer wanted: what is up stays up. This is asked again when it is known.
                if (ask != asks || found == null) { if (fresh) landscape(); return@post }
                if (found === NOTHING) return@post landscape()
                shows++
                up = key
                still = null
                view.show(found.picture, found.frosted, Shade.NONE, if (fresh) Backdrop.SLOW else QUICK)
                onScene(null)
            }
        }
    }

    /** A child is watching. */
    var young = false
        set(v) {
            if (field == v) return
            field = v
            stale = true
            stopped = null
            up = null
            if (v && running) scenery.start() else scenery.stop()
            if (running) { view.stopAerial(); Hub.main.postDelayed(cover, 1_200); if (v) Hub.main.post { arrive(fresh = true) } else nextStill(first = true); schedule(if (v) STILL_MS else FIRST_CLIP_MS) }
        }
    private val failures = HashMap<String, Int>()
    private val change = Runnable { change() }
    /** Once the picture has faded over a finished clip, the decoder and the surface go. */
    private val cover = Runnable { view.stopAerial(); view.hideSurface() }

    fun start() {
        if (running) return
        running = true
        if (stale || !resting && still?.kind == SceneKind.OWN || !young && (still == null || !resting && Mode.now() == Mode.PLAIN)) nextStill(first = true)
        schedule(if (resting && Idle.now() != Idle.HOME) OWN_MS else if (young) STILL_MS else FIRST_CLIP_MS)
        store.refill({ !running })
        if (young) { scenery.start(); settle() }
    }

    fun stop() {
        running = false
        scenery.stop()
        settle()
        Hub.main.removeCallbacks(change)
        view.stopAerial()
    }

    /** The menus have faded, or are coming back. Call before or after [start]. */
    fun rest(on: Boolean) {
        if (on == resting) return
        resting = on
        if (!running) return
        if (on && ownTurn() || !on && still?.kind == SceneKind.OWN) {
            view.stopAerial()
            Hub.main.postDelayed(cover, 1_200)
            nextStill(first = !on)
            schedule(if (on) OWN_MS else if (young) STILL_MS else FIRST_CLIP_MS)
        } else if (on && up != null) nextStill(first = true)
        // Shaded for words, so with the menus away a landscape is better.
        settle()
    }

    private fun ownTurn() = resting && Idle.now() != Idle.HOME && store.ready.any { it.kind == SceneKind.OWN }

    /** This TV struggled with an aerial: back to stills, for good. */
    fun settleForStills() {
        view.stopAerial()
        Hub.main.postDelayed(cover, 1_200)
        schedule(STILL_MS)
    }

    private fun schedule(ms: Long) {
        Hub.main.removeCallbacks(change)
        if (running) Hub.main.postDelayed(change, ms)
    }

    private fun change() {
        if (!running) return
        if (!gate.isQuiet()) return schedule(1_000)
        if (up != null && !resting) return schedule(STILL_MS)
        store.refill({ !running })
        val mode = Mode.now()
        val own = ownTurn()
        // Resting, there are no menus to slow down, so any TV can have its aerials.
        val aerial = if (own) Idle.now() == Idle.BOTH && ++turns % OWN_PER_CLIP == 0 else !young && (mode == Mode.MIX || mode == Mode.AERIALS)
        val clip = if (aerial) rotation.next(store.ready, SceneKind.AERIAL) else null
        if (clip == null) {
            nextStill()
            if (own) return schedule(OWN_MS)
            // On a new TV nothing has arrived yet, so look again soon.
            return schedule(if (still == null && !young) 3_000 else STILL_MS)
        }
        Hub.main.removeCallbacks(cover)
        store.onScreen = clip.key
        view.play(store.file(clip)) { failed ->
            // Once may be another app holding the video decoder. Twice is the clip.
            if (failed && failures.merge(clip.key, 1, Int::plus) == 2) Hub.io.execute { store.drop(clip) }
            nextStill()
            Hub.main.postDelayed(cover, 1_200)
            schedule(if (own) OWN_MS else if (mode == Mode.AERIALS) 4_000 else BETWEEN_MS)
        }
        onScene(clip)
    }

    private fun nextStill(first: Boolean = false, ms: Int = Backdrop.SLOW) {
        stale = false
        val w = view.width.takeIf { it > 0 } ?: view.resources.displayMetrics.widthPixels
        val h = view.height.takeIf { it > 0 } ?: view.resources.displayMetrics.heightPixels
        val shown = shows
        Hub.io.execute {
            val ready = store.load()
            val own = ownTurn()
            if (young && !own) return@execute nextToy(first, w, h, shown, ms)
            val last = if (first && !own) ready.firstOrNull { it.key == Hub.prefs.getString("bg.last", null) } else null
            val scene = if (!own && Mode.now() == Mode.PLAIN) null else last ?: rotation.next(ready, if (own) SceneKind.OWN else SceneKind.PHOTO)
            if (scene == null) return@execute clearLater()
            val file = store.file(scene)
            val picture: Bitmap = try { if (own) Art.frame(file, w, h) else Art.decode(file, w, h) } catch (e: Exception) { store.drop(scene); return@execute }
            // Your own photos only ever show with the menus away, so there is no glass to see them through.
            val frosted = if (own) null else runCatching { Art.frosted(file) }.getOrNull()
            Hub.main.post {
                // Woken while it was being decoded: your photos stay off the menus.
                if (own && !resting || young && !own) return@post
                still = scene
                up = null
                view.show(picture, frosted)
                if (!view.playing) onScene(scene)
                if (!own) Hub.prefs.edit().putString("bg.last", scene.key).apply()
            }
        }
    }

    /** On a worker. The last one again on the way in, as with the landscapes. */
    private fun nextToy(first: Boolean, w: Int, h: Int, shown: Int, ms: Int) {
        val toy = Toys.next(toys.all, LocalTime.now().hour, Hub.prefs.getString(TOY, null), keep = first) ?: return
        val (picture, frosted) = try { toys.open(toy, w, h) } catch (e: Exception) { Log.w("Harbour", "Scene ${toy.name}: $e"); return }
        Hub.main.post {
            if (!young || ownTurn() || shown != shows) return@post
            still = null
            up = null
            view.show(picture, frosted, Shade.SOFT, ms)
            settle()
            onScene(null)
            Hub.prefs.edit().putString(TOY, toy.name).apply()
        }
    }

    /** Nothing else to show, so one of your photos must not be left up, nor anything once you've chosen plain. */
    private fun clearLater() = Hub.main.post {
        if (young) return@post
        val last = still
        // Nor may a child's scene stay for a grown-up.
        if (if (last == null) !view.childs else last.kind != SceneKind.OWN && Mode.now() != Mode.PLAIN) return@post
        still = null
        view.clear()
        onScene(null)
    }.let { }

    private companion object {
        const val TOY = "bg.toy"
        /** Long enough that going along a row changes nothing until you stop. */
        const val STOP_MS = 500L
        const val QUICK = 450
        val NOTHING = Scenery.Found(Bitmap.createBitmap(1, 1, Bitmap.Config.ALPHA_8), null)
        const val FIRST_CLIP_MS = 8_000L
        const val BETWEEN_MS = 45_000L
        const val STILL_MS = 120_000L
        const val OWN_MS = 20_000L
        const val OWN_PER_CLIP = 7
    }
}
