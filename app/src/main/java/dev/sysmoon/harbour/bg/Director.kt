package dev.sysmoon.harbour.bg

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Drift
import dev.sysmoon.harbour.core.Frame
import dev.sysmoon.harbour.core.QuietGate
import dev.sysmoon.harbour.core.Scene
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Toys
import dev.sysmoon.harbour.core.Trail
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
 * While resting it shows your own photos, if you chose any, and Left and Right go
 * through them. Each moves a little, very slowly. They give way to a landscape as the menus come back.
 *
 * Unless that is turned off, stopping on a film or show puts a picture from it there. Behind everything else is a
 * landscape or, for a child, one of the drawn scenes. Left alone, the
 * menus dim: the film's picture stays, and aerials have their turn at the rest.
 *
 * Stopping on a channel can have that channel playing there instead, once it has a picture. Until then, and if it never
 * does, what is up stays up.
 */
class Director(private val view: Backdrop, private val store: Store, private val gate: QuietGate, private val onScene: (Scene?, Frame?, Boolean, Int) -> Unit) {
    private val rotation = store.rotation
    private var running = false
    private var still: Scene? = null
    private var stillAt = 0L
    @Volatile private var resting = false
    /** The menus have dimmed, so this is what there is to look at. */
    private var aside = false
    private var turns = 0
    private val toys = Toybox(Hub.app)
    /** What is up was chosen for somebody else. */
    private var stale = false

    /** The film or show the highlight is on, those near it, and whose picture is up. */
    private var stopped: Card? = null
    /** The channel somebody has just stopped. It doesn't start again behind the menus until they've been to another. */
    private var spent: String? = null
    private var near: List<Card> = emptyList()
    private var up: String? = null
    /** A child's drawn scene is up. */
    private var toy = false
    /** Counts what has been asked for and shown, so that something late can tell it has been overtaken. */
    @Volatile private var asks = 0
    private var shows = 0
    private val scenery = Scenery(File(Hub.app.cacheDir, "behind"), gate).apply { landed = { if (it == stopped?.let(this::key)) settle() } }
    private val arriving = Runnable { arrive() }
    /** The last film's picture has been up long enough for one that's nothing to do with it. */
    private val tired = Runnable { if (running && follow && !resting && !shut && !full && up != null && up != stopped?.let(scenery::key)) nextStill(first = true, ms = QUICK) }
    /** The menus have dimmed and something is playing there, so a picture waits for that. */
    private val shut get() = aside && view.busy

    /** The channel behind the menus, if there is one. */
    val live: Live = Live(view) {
        onLive(showing)
        // In a corner, nothing round it has anything to do with it.
        if (small) return@Live
        // The picture under it isn't about this channel, so it changes while nobody can see it, or now if there's to be nothing over it.
        Hub.main.removeCallbacks(bare)
        if (showing) Hub.main.postDelayed(bare, 1_000) else { if (!view.busy) Hub.main.postDelayed(cover, COVER_MS); settle() }
    }
    private val showing: Boolean get() = live.showing
    /** The picture of a channel has come or gone. */
    var onLive: (Boolean) -> Unit = {}
    /** Nothing is over the menus that would hide a channel, or have to be answered first. */
    var clear: () -> Boolean = { true }
    /** Left alone with a channel for so long that somebody else may want its stream. */
    private var enough = false
    private val tooLong = Runnable { enough = true; hush() }
    private val coming = Runnable { if (!aside) stopped?.let { if (welcome(it)) live.ready(it) } }
    /** A film's picture has no business behind a channel. */
    private val bare = Runnable { if (running && !resting && !small && up != null && live.with(stopped)) nextStill(first = true, ms = QUICK) }

    private fun welcome(card: Card) = !live.watched && card.id != spent && Live.on && card.kind == CardKind.CHANNEL && running && !young && !Hub.silo.young && !resting && !enough && clear()

    /** A channel's picture is up. */
    val onAir: Boolean get() = live.showing
    /** What there is to say about the channel now that it has its picture. Only once. */
    fun word() = live.word()
    /** The channel somebody is watching has gone to a corner, so everything else goes on as if there wasn't one, but for aerials and other channels. */
    var small = false
        set(v) {
            if (field == v) return
            field = v
            asks++
            // Whatever is found out about the menus while it fills the screen again is too late.
            if (!v) { for (r in arrayOf(coming, arriving)) Hub.main.removeCallbacks(r); live.on?.let { stopped = it } } else { schedule(STILL_MS); settle() }
        }
    private val full get() = live.watched && !small
    var said: (String, Boolean) -> Unit by live::said

    /** Puts [card] on with its sound. The menus are on their way out. */
    fun watch(card: Card) {
        for (r in arrayOf(tooLong, coming, arriving, cover, bare)) Hub.main.removeCallbacks(r)
        asks++
        small = false
        spent = null
        stopped = card
        live.watch(card)
    }

    /** The same for something it showed earlier. */
    fun replay(card: Card, show: Show, from: Long = 0) {
        for (r in arrayOf(tooLong, coming, arriving, cover, bare)) Hub.main.removeCallbacks(r)
        asks++
        small = false
        spent = null
        stopped = card
        live.replay(card, show, from)
    }

    /** Somebody pressed something while watching. */
    fun nudge() = view.nudge()

    /** The menus are coming back, over the same channel if that's wanted. */
    fun unwatch() {
        if (!live.watched) return
        small = false
        live.unwatch()
        if (!live.taken) { onLive(false); if (!view.busy) Hub.main.postDelayed(cover, COVER_MS) }
        press()
    }

    /** It's over. [asked] when that's what somebody wanted. */
    fun quit(asked: Boolean = false) {
        if (!live.watched) return
        spent = if (asked) live.on?.id else null
        live.unwatch()
        live.stop()
        small = false
        stopped = null
        onLive(false)
        view.fade()
        Hub.main.postDelayed(cover, COVER_MS)
    }

    /** Something is going to cover the menus for a while, so a channel behind them would be playing to nobody. */
    fun hush() {
        if (live.watched || !live.taken) return
        val was = live.showing
        live.stop()
        Hub.main.removeCallbacks(bare)
        if (!view.busy) Hub.main.postDelayed(cover, COVER_MS)
        if (was) onLive(false)
    }

    /** Called on every press, so it only takes note. */
    fun about(card: Card, row: List<Card>) {
        if (full || !follow && !Live.on) return
        val was = near
        near = row
        if (card.id != spent) spent = null
        // What's next after a song isn't known until it's playing, and its picture can be on its way by then.
        if (card == stopped) { if (card.kind == CardKind.MUSIC && row != was) settle(); return }
        if (card.id != stopped?.id && !live.watched) { hush(); live.arrived = SystemClock.uptimeMillis() }
        stopped = card
        settle()
    }

    /** Someone pressed something: the picture waits until they've stopped. */
    fun press() {
        if (full) return
        enough = false
        view.press()
        Hub.main.removeCallbacks(tooLong)
        if (small) return settle()
        if (!follow && !Live.on) return
        if (running && Live.on) Hub.main.postDelayed(tooLong, LONGEST_MS)
        settle()
    }

    /** The menus can be seen again, or a setting has changed. */
    fun again() { if (Live.on || follow) settle(); if (!Live.on) hush() }

    private fun settle() {
        asks++
        Hub.main.removeCallbacks(arriving)
        Hub.main.removeCallbacks(coming)
        Hub.main.removeCallbacks(tired)
        if (!running || resting || shut || full || !follow && !Live.on) return
        Hub.main.postDelayed(arriving, STOP_MS)
        if (Live.on && !aside) Hub.main.postDelayed(coming, ASK_MS)
    }

    /** [fresh] when what is up was for somebody else, and has to go whatever is found. */
    private fun arrive(fresh: Boolean = false) {
        if (!running || resting || shut || full) return
        val card = stopped
        if (!fresh && card != null && !small && !aside) {
            if (live.showing && live.with(card)) return
            if (welcome(card) && live.play(card)) {
                Hub.main.removeCallbacks(bare)
                Hub.main.postDelayed(bare, PATIENCE_MS)
                // An aerial it takes the place of won't be there to say when the next one is due.
                return schedule(BETWEEN_MS)
            }
        }
        if (!follow) return
        val key = card?.let(scenery::key)
        fun landscape() { if (fresh) nextStill(first = true) else if (up != null) nextStill(first = true, ms = QUICK) }
        if (card == null || key == null) return landscape()
        scenery.want((listOf(card) + near + Hub.shelves[Hub.LIBRARY].flatMap { if (it.id == Hub.CARRY_ON) it.cards else it.cards.take(AHEAD) }).take(MOST))
        if (key == up) return
        val ask = asks
        Hub.scene.execute {
            val found = if (ask == asks) scenery.open(key, NOTHING) else null
            Hub.main.post {
                if (!running || !follow || resting || shut) return@post
                // Not known yet, or no longer wanted: what is up stays up, though not for ever. This is asked again when it is known.
                if (ask != asks || found == null) {
                    if (fresh) landscape() else if (ask == asks && up != null && card.kind != CardKind.MUSIC) Hub.main.postDelayed(tired, LINGER_MS)
                    return@post
                }
                if (found === NOTHING) {
                    // There may be another of theirs.
                    if (card.kind == CardKind.MUSIC) missed()
                    return@post if (stopped == card) landscape() else Unit
                }
                shows++
                up = key
                still = null
                toy = false
                // A child's has its shading in it already.
                val sung = card.kind == CardKind.MUSIC
                view.show(found.picture, found.frosted, if (young) Shade.NONE else Shade.DARK, if (fresh || sung && gate.quietFor() > COVER_MS) Backdrop.SLOW else QUICK, drift = if (sung) sway() else null)
                if (view.busy && !small) { view.stopAerial(); Hub.main.postDelayed(cover, COVER_MS); schedule(STILL_MS) }
                tell(null)
            }
        }
    }

    /** A song's picture is there to be looked at, so it may move. */
    var gazing = false
        set(v) { if (field == v) return; field = v; view.drifting(v || resting) }
    /** A picture for some music couldn't be had, so another would do. */
    var missed: () -> Unit = {}
    fun lost(card: Card) = scenery.key(card)?.let(scenery::lost) == true
    private fun sway() = if (ValueAnimator.areAnimatorsEnabled()) Drift.sway(SystemClock.uptimeMillis(), SWAY_MS, .08f, random, not = swayed?.x ?: -1f).also { swayed = it } else null
    private var swayed: Drift? = null

    /** A picture from the film or show the highlight has stopped on goes behind the cards. */
    var follow = false
        set(v) {
            if (field == v) return
            field = v
            if (v && running) scenery.start() else scenery.stop()
            if (!v) { if (!Live.on) stopped = null; Hub.main.removeCallbacks(arriving); if (running && up != null) nextStill(first = true) }
            settle()
        }
    /** What was chosen for the landscapes. Something different shows at once, unless a film's picture is up. */
    var mode = Mode.now()
        set(v) {
            if (field == v) return
            field = v
            if (!running || young || resting || up != null) return
            if (live.taken) { nextStill(first = true); return }
            view.stopAerial()
            Hub.main.postDelayed(cover, COVER_MS)
            nextStill(first = true)
            schedule(if (staged && !aside) STILL_MS else FIRST_CLIP_MS)
        }

    /** The menus dim after a while, and the aerials wait for that. */
    var staged = false

    /** A child is watching. */
    var young = false
        set(v) {
            if (field == v) return
            field = v
            scenery.young = v
            hush()
            stale = true
            stopped = null
            up = null
            if (running) { view.stopAerial(); Hub.main.postDelayed(cover, COVER_MS); if (follow) Hub.main.post { arrive(fresh = true) } else nextStill(first = true); schedule(if (v) STILL_MS else FIRST_CLIP_MS) }
        }
    private val failures = HashMap<String, Int>()
    private val change = Runnable { change() }
    /** Once the picture has faded over a finished clip, the decoder and the surface go. Losing a surface lays the whole window out again, so never while someone is pressing. */
    private val cover: Runnable = Runnable {
        if (live.taken) return@Runnable
        if (running && gate.quietFor() < COVER_MS) { Hub.main.postDelayed(cover, COVER_MS); return@Runnable }
        view.stopAerial()
        view.hideSurface()
    }

    fun start() {
        if (running) return
        running = true
        if (stale || !resting && still?.kind == SceneKind.OWN || !young && up == null && (still == null || !resting && Mode.now() == Mode.PLAIN)) nextStill(first = true)
        schedule(if (resting && Idle.now() != Idle.HOME) OWN_MS else if (young) STILL_MS else FIRST_CLIP_MS)
        store.refill({ !running })
        if (follow) scenery.start()
        enough = false
        live.arrived = SystemClock.uptimeMillis()
        if (Live.on) Hub.main.postDelayed(tooLong, LONGEST_MS)
        settle()
    }

    fun stop() {
        if (running && resting) left = SystemClock.uptimeMillis()
        running = false
        live.unwatch()
        hush()
        Hub.main.removeCallbacks(tooLong)
        scenery.stop()
        settle()
        Hub.main.removeCallbacks(change)
        view.stopAerial()
    }

    /** The menus have faded, or are coming back. Call before or after [start]. */
    fun rest(on: Boolean) {
        if (on == resting) return
        val had = on && live.showing
        if (on) hush()
        resting = on
        aside = false
        view.drifting(on || gazing)
        if (!running) return
        if (on && ownTurn() || !on && still?.kind == SceneKind.OWN) {
            view.stopAerial()
            Hub.main.postDelayed(cover, COVER_MS)
            nextStill(first = !on)
            schedule(if (on) OWN_MS else if (young) STILL_MS else FIRST_CLIP_MS)
        } else if (on && up != null) nextStill(first = true)
        // The landscape that was under the channel hasn't been named yet.
        else if (had) tell(still)
        // Shaded for words, so with the menus away a landscape is better.
        settle()
    }

    /** Someone wants the next picture, or with -1 the one before. An aerial gives way to it. */
    fun flip(by: Int) {
        if (!running || !resting) return
        view.stopAerial()
        Hub.main.postDelayed(cover, COVER_MS)
        nextStill(ms = QUICK, by = by)
        schedule(if (ownTurn()) OWN_MS else STILL_MS)
    }

    /** Whether there would be anything to look at with the menus dimmed. */
    val scenic get() = young || up != null || still != null || view.busy

    /** The menus have dimmed, or are coming back. */
    fun aside(on: Boolean) {
        if (on == aside || resting) return
        aside = on
        if (!running) return
        if (on) {
            if (small) schedule(ASIDE_STILL_MS)
            else if (!view.busy) schedule(if (young) STILL_MS else if (Mode.now().let { it == Mode.MIX || it == Mode.AERIALS }) ASIDE_CLIP_MS else ASIDE_STILL_MS)
        } else if (!view.busy) schedule(STILL_MS)
        settle()
    }

    /**
     * For a film that's about to open: files that may hold a picture for it, the best first, and that picture if it's up already.
     * [art] is where Silo has another of it, if its own page has shown one.
     */
    fun behind(card: Card, art: String = ""): Pair<List<File>, Bitmap?> {
        val key = scenery.key(card)
        // With none chosen for it yet, there's what its page had, or what's on its card.
        val own = key?.let(scenery::any).orEmpty() + if (card.kind == CardKind.TITLE) listOf(art, card.art).flatMap(Hub.art::kept) else emptyList()
        // A landscape will do, but not a photo of yours, nor somebody else's film.
        return (own + listOfNotNull(landscape())).distinct() to view.picture.takeIf { key != null && up == key }
    }

    /** The one that's up, or that was before a film's picture took its place. */
    private fun landscape(): File? = (still?.takeIf { it.kind == SceneKind.PHOTO } ?: if (young || Mode.now() == Mode.PLAIN) null else store.ready.firstOrNull { it.kind == SceneKind.PHOTO && it.key == Hub.prefs.getString("bg.last", null) })?.let(store::file)

    /** Where its picture is if there's one here, and it isn't up already. It may turn out not to be there. */
    fun kept(card: Card): File? = scenery.key(card)?.let(scenery::kept)

    private fun ownTurn() = resting && Idle.now() != Idle.HOME && store.ready.any { it.kind == SceneKind.OWN }

    /** This TV struggled with an aerial: back to stills, for good. */
    fun settleForStills() {
        view.stopAerial()
        Hub.main.postDelayed(cover, COVER_MS)
        schedule(STILL_MS)
    }

    private fun schedule(ms: Long) {
        Hub.main.removeCallbacks(change)
        if (running) Hub.main.postDelayed(change, ms)
    }

    private fun change() {
        if (!running) return
        if (live.taken && !small) return schedule(BETWEEN_MS)
        if (!gate.isQuiet()) return schedule(1_000)
        if (up != null && !resting) return schedule(STILL_MS)
        // While someone is choosing a landscape stays put. The next has its turn when the menus have dimmed.
        val left = STILL_MS - (SystemClock.uptimeMillis() - stillAt)
        if (staged && !resting && !aside && still != null && left > 0) return schedule(left)
        store.refill({ !running })
        val mode = Mode.now()
        val own = ownTurn()
        // Resting, there are no menus to slow down, so any TV can have its aerials.
        val aerial = if (small) false else if (own) Idle.now() == Idle.BOTH && ++turns % OWN_PER_CLIP == 0 else !young && (mode == Mode.MIX || mode == Mode.AERIALS) && (resting || aside || !staged)
        val clip = if (aerial) rotation.next(store.ready, SceneKind.AERIAL) else null
        if (clip == null) {
            nextStill()
            if (own) return schedule(OWN_MS)
            // On a new TV nothing has arrived yet, so look again soon.
            return schedule(if (still == null && !young && mode != Mode.PLAIN) 3_000 else if (aside) ASIDE_STILL_MS else STILL_MS)
        }
        Hub.main.removeCallbacks(cover)
        store.onScreen = clip.key
        view.play(store.file(clip)) { failed ->
            // Once may be another app holding the video decoder. Twice is the clip.
            if (failed && failures.merge(clip.key, 1, Int::plus) == 2) Hub.io.execute { store.drop(clip) }
            nextStill()
            Hub.main.postDelayed(cover, COVER_MS)
            schedule(if (own) OWN_MS else if (mode == Mode.AERIALS) 4_000 else BETWEEN_MS)
        }
        tell(clip, ms = if (ValueAnimator.areAnimatorsEnabled()) Sheet.SLIDE else 0)
    }

    /** What is up now, for the words over it. Among your photos the clock keeps to the side the last upright one left it. */
    private fun tell(scene: Scene?, frame: Frame? = null, ms: Int = 0) = onScene(scene, frame, onLeft && ownTurn(), ms)

    /** Which picture is wanted, so that those flipped straight past are never opened. */
    @Volatile private var wanted = 0

    private fun nextStill(first: Boolean = false, ms: Int = Backdrop.SLOW, by: Int = 1) {
        stale = false
        val turn = ++wanted
        // The TV's screensaver goes on from the photo the home screen was resting on.
        val along = if (first && SystemClock.uptimeMillis() - left < 5_000) 0 else by
        val w = view.width.takeIf { it > 0 } ?: view.resources.displayMetrics.widthPixels
        val h = view.height.takeIf { it > 0 } ?: view.resources.displayMetrics.heightPixels
        val shown = shows
        // One that's wanted now never waits behind a server that isn't answering.
        (if (resting || first) Hub.scene else Hub.io).execute {
            val ready = store.load()
            val own = ownTurn()
            if (young && !own) return@execute nextToy(first, w, h, shown, ms)
            val last = if (first && !own) ready.firstOrNull { it.key == Hub.prefs.getString("bg.last", null) } else null
            val kind = if (own) SceneKind.OWN else SceneKind.PHOTO
            val scene = if (!own && Mode.now() == Mode.PLAIN) null
                else if (resting && last == null) ready.mapTo(HashSet()) { it.key }.let { here -> trail.step(along, { it.kind == kind && it.key in here }) { rotation.next(ready, kind) } }
                else (last ?: rotation.next(ready, kind))?.also { if (resting) trail.put(it) }
            if (scene == null) return@execute clearLater(turn, shown)
            if (turn != wanted) return@execute
            val file = store.file(scene)
            val (picture, framed) = try { if (own) Art.own(file, w, h).let { it.behind to it.framed } else Art.decode(file, w, h) to null } catch (e: Exception) {
                store.drop(scene)
                // Another will do, or what's up would stay there with nothing to say it shouldn't.
                Hub.main.post { if (turn == wanted && shown == shows) nextStill(first, ms, by) }
                return@execute
            }
            // Your own photos only ever show with the menus away, so there is no glass to see them through.
            val frosted = if (own) null else runCatching { Art.frosted(file, Shade.DARK) }.getOrNull()
            Hub.main.post {
                // Woken while it was being decoded: your photos stay off the menus.
                if (own && !resting || young && !own) return@post
                // A film's picture got there first.
                if (shown != shows) return@post
                still = scene
                stillAt = SystemClock.uptimeMillis()
                up = null
                toy = false
                // Upright ones take turns at either side. The same one again stays where it was.
                if (framed != null && along != 0) onLeft = !onLeft
                val clear = !view.playing
                view.show(picture, frosted, ms = ms, drift = if (resting) drift(own, same = along == 0) else null, framed = framed?.on(onLeft)) { slide ->
                    if (clear) tell(scene, framed?.frame, slide)
                }
                // The cards may have come back meanwhile, wanting theirs.
                if (!own) settle()
                if (!own) Hub.prefs.edit().putString("bg.last", scene.key).apply()
            }
        }
    }

    /** The [same] photo on another screen goes on as it was. Someone who has turned animations off on their TV means these too. */
    private fun drift(own: Boolean, same: Boolean): Drift? {
        if (!ValueAnimator.areAnimatorsEnabled()) return null
        val was = drift
        val now = SystemClock.uptimeMillis()
        // Still on its way as the next one fades in over it.
        val ms = (if (own) OWN_MS else STILL_MS) + 2_000
        val by = if (own) .05f else .1f
        return (if (was == null) Drift.of(now, ms, by, random) else if (same) was else was.next(now, ms, by, random)).also { drift = it }
    }

    /** On a worker. The last one again on the way in, as with the landscapes. */
    private fun nextToy(first: Boolean, w: Int, h: Int, shown: Int, ms: Int) {
        val toy = Toys.next(toys.all, LocalTime.now().hour, Hub.prefs.getString(TOY, null), keep = first) ?: return
        val (picture, frosted) = try { toys.open(toy, w, h) } catch (e: Exception) { Log.w("Harbour", "Scene ${toy.name}: $e"); return }
        Hub.main.post {
            if (!young || ownTurn() || shown != shows) return@post
            still = null
            up = null
            this.toy = true
            view.show(picture, frosted, Shade.SOFT, ms)
            settle()
            tell(null)
            Hub.prefs.edit().putString(TOY, toy.name).apply()
        }
    }

    /** Nothing else to show, so one of your photos must not be left up, nor anything once you've chosen plain. */
    private fun clearLater(turn: Int, shown: Int) = Hub.main.post {
        // A film's picture got there first, or something else has been asked for.
        if (young || shown != shows || turn != wanted) return@post
        val last = still
        // Nor may a child's scene stay for a grown-up, or a film's picture for something else.
        if (if (last == null) !toy && up == null else last.kind != SceneKind.OWN && Mode.now() != Mode.PLAIN) return@post
        still = null
        up = null
        toy = false
        view.clear()
        tell(null)
        settle()
    }.let { }

    private companion object {
        /** The photos seen so far, by the home screen and the TV's screensaver alike, and when either last stopped showing them. */
        val trail = Trail<Scene>()
        var left = -5_000L
        var drift: Drift? = null
        /** The last upright photo was on the left. */
        var onLeft = true
        val random = Random()
        const val TOY = "bg.toy"
        /** Long enough that going along a row changes nothing until you stop. */
        const val STOP_MS = 500L
        const val COVER_MS = 1_200L
        /** What to play for a channel is looked up this much sooner than anything is played. */
        const val ASK_MS = 250L
        /** How long a film's picture is left up waiting for a channel's. */
        const val PATIENCE_MS = 2_500L
        /** And how long for the next film's, when that has still to be found. Usually it's here by then. */
        const val LINGER_MS = 6_000L
        /** With nobody touching the remote. The TV account only has so many streams to go round. */
        const val LONGEST_MS = 3 * 60_000L
        const val QUICK = 450
        /** How far along each row to have pictures ready before anyone goes there. */
        const val AHEAD = 10
        /** Well under what is kept, or the first would be thrown out to make room for the last. */
        const val MOST = 100
        val NOTHING = Scenery.Found(Bitmap.createBitmap(1, 1, Bitmap.Config.ALPHA_8), null)
        const val FIRST_CLIP_MS = 8_000L
        const val BETWEEN_MS = 45_000L
        /** Once the menus have dimmed, and how often a landscape changes while they are. */
        const val ASIDE_CLIP_MS = 1_800L
        const val ASIDE_STILL_MS = 30_000L
        const val STILL_MS = 120_000L
        const val OWN_MS = 20_000L
        const val SWAY_MS = 40_000L
        const val OWN_PER_CLIP = 7
    }
}
