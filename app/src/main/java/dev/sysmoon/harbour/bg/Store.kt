package dev.sysmoon.harbour.bg

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Aerials
import dev.sysmoon.harbour.core.Commons
import dev.sysmoon.harbour.core.Idling
import dev.sysmoon.harbour.core.Immich
import dev.sysmoon.harbour.core.Kept
import dev.sysmoon.harbour.core.QuietGate
import dev.sysmoon.harbour.core.Rotation
import dev.sysmoon.harbour.core.Scene
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.core.Shelf
import dev.sysmoon.harbour.link.HttpFailure
import dev.sysmoon.harbour.link.Net
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Backgrounds already on this TV. Only these are ever shown, so nothing on
 * screen waits for the internet. New ones arrive while the remote is still.
 */
class Store(private val context: Context, private val gate: QuietGate) {
    private val dir = File(context.noBackupFilesDir, "backdrops")
    private val index = File(dir, "index.json")
    private val busy = AtomicBoolean()
    /** How many times the choices have changed. A run answers the one it began with, never a later one. */
    private val asks = AtomicInteger()
    /** The last ask that was answered, and when it is worth asking for more. */
    @Volatile private var rest = -1 to 0L

    /** One for the home screen and the TV's screensaver, whichever is up, so neither shows again what the other just has. */
    val rotation = Rotation(Random(), File(dir, "seen")) { Hub.io.execute(it) }
    /** Your photos as last asked for. Any others go first when there are too many. */
    @Volatile private var wanted = emptySet<String>()

    @Volatile var ready = emptyList<Scene>()
        private set
    @Volatile var onScreen: String? = null

    fun file(scene: Scene) = File(dir, scene.key)
    /** The choices changed: drop any run under way, and let the next request start afresh. */
    fun askAgain() { asks.incrementAndGet() }

    /** Worker thread. */
    fun load(): List<Scene> {
        if (ready.isEmpty()) ready = runCatching { Scene.list(index.readText()) }.getOrDefault(emptyList()).filter { file(it).exists() }
        return ready
    }

    fun drop(scene: Scene) {
        Hub.prefs.edit().putStringSet("bg.bad", Hub.prefs.getStringSet("bg.bad", emptySet()).orEmpty() + scene.key).apply()
        remove(listOf(scene.key))
    }

    /** Asks for more if the store is short or a day old. Does nothing during a run, or soon after one: hourly at most, or ten minutes after a failure. */
    fun refill(cancelled: () -> Boolean, done: () -> Unit = {}) {
        val now = SystemClock.elapsedRealtime()
        if (rest.let { (ask, until) -> ask == asks.get() && now < until }) return done()
        if (!busy.compareAndSet(false, true)) return done()
        Hub.slow.execute {
            val ask = asks.get()
            val stop = { asks.get() != ask || cancelled() }
            try { val ok = fill(stop); if (!stop()) rest = ask to now + if (ok) 60 * 60_000 else 10 * 60_000 } catch (e: Exception) { Log.w("Harbour", "Backgrounds: ${e.message}") } finally {
                busy.set(false)
                // New choices made during this run are started on now, not whenever someone next asks.
                if (asks.get() != ask && !cancelled()) refill(cancelled, done) else done()
            }
        }
    }

    private var swept = false
    /** Takes away pictures that nothing knows of, as one is when Harbour was stopped between fetching it and writing it down. Only a run fetches any, so there's none on its way. */
    private fun sweep() {
        if (swept) return
        swept = true
        val known = ready.mapTo(HashSet()) { it.key }
        dir.listFiles()?.filter { f -> f.name !in known && SceneKind.entries.any { f.name.endsWith(it.ending) } }?.forEach { it.delete() }
    }

    /** False when a source could not be reached. */
    private fun fill(cancelled: () -> Boolean): Boolean {
        dir.mkdirs()
        load()
        sweep()
        val mode = Mode.now()
        if (!gate.awaitQuiet(cancelled)) return true
        // Your own first: they come from inside the house, so they are here in seconds.
        val own = own(cancelled)
        val photos = mode == Mode.PLAIN || mode == Mode.AERIALS && ready.any { it.kind == SceneKind.PHOTO } || stock(SceneKind.PHOTO, 24, 6, cancelled) {
            Commons.parse(Net.text(Commons.query(('A'..'Z').random()))).shuffled()
        }
        val clips = (mode == Mode.PHOTOS || mode == Mode.PLAIN) && Idle.now() != Idle.BOTH || stock(SceneKind.AERIAL, 5, 1, cancelled) {
            CLIPS.flatMap { (url, by) -> Aerials.parse(Net.text(url), by) }.shuffled()
        }
        return own && photos && clips
    }

    /**
     * The household's photos, looked at again every day. Those that have been shown
     * make way for others, and one deleted or taken out of an album is off the TV by
     * the next day. If Immich can't be reached, they all stay.
     */
    private fun own(cancelled: () -> Boolean): Boolean {
        if (!Hub.immich.ready) { forgetOwn(); return true }
        // By the clock on the wall, because "on this day" is.
        val today = LocalDate.now().toEpochDay()
        if (Hub.prefs.getLong("bg.drawn.OWN", 0) == today) return true
        return try {
            val wanted = Hub.immich.find(OWN, ready.filter { it.kind == SceneKind.OWN }.mapTo(HashSet()) { it.key }, rotation.seen())
            this.wanted = wanted.mapTo(HashSet()) { it.key }
            take(wanted, OWN, Hub.prefs.getStringSet("bg.bad", emptySet()).orEmpty(), cancelled)
            if (!Hub.immich.ready) { forgetOwn(); return true }
            finish(wanted, today, cancelled)
            true
        } catch (e: Exception) {
            Log.w("Harbour", "Immich: ${e.message}")
            Hub.prefs.edit().putString("bg.note.OWN", e.message).apply()
            false
        }
    }

    /** That's today's done, unless the choices changed while the last photo was being put away. Never at the same time as [changeOwn]. */
    @Synchronized private fun finish(wanted: List<Scene>, today: Long, cancelled: () -> Boolean) {
        if (cancelled()) return
        val keep = wanted.mapTo(HashSet()) { it.key }
        remove(ready.filter { it.kind == SceneKind.OWN && it.key !in keep }.map { it.key })
        Hub.prefs.edit().putLong("bg.drawn.OWN", today).apply { if (wanted.isEmpty()) putString("bg.note.OWN", "Nothing matched today") else remove("bg.note.OWN") }.apply()
    }

    /**
     * Different photos were chosen: the old ones go at once, and new ones are asked for. All one step, so
     * a run that is just finishing, or just starting, can't take today as done with the old ones.
     */
    @Synchronized fun changeOwn() { forgetOwn(); askAgain() }

    /** Takes the household's photos off this TV, half-finished ones too. */
    @Synchronized private fun forgetOwn() {
        load()
        wanted = emptySet()
        if (!Hub.immich.connected) rotation.forget(SceneKind.OWN)
        Hub.prefs.edit().remove("bg.drawn.OWN").apply()
        remove(ready.filter { it.kind == SceneKind.OWN }.map { it.key })
        dir.listFiles()?.filter { SceneKind.OWN.ending in it.name }?.forEach { it.delete() }
    }

    /** Brings one kind up to [target], plus [daily] new ones a day. Each kind fails alone: no photos must not mean no aerials. */
    private fun stock(kind: SceneKind, target: Int, daily: Int, cancelled: () -> Boolean, find: () -> List<Scene>): Boolean {
        val today = System.currentTimeMillis() / 86_400_000L
        val fresh = Hub.prefs.getLong("bg.day.$kind", 0) != today
        // There may not be room for that many. Then it makes do until tomorrow, when one goes as another comes.
        val cramped = Hub.prefs.getLong("bg.full.$kind", 0) == today
        val want = maxOf(if (cramped) 0 else target - ready.count { it.kind == kind }, if (fresh) daily else 0)
        if (want <= 0) return true
        return try {
            take(find(), want, Hub.prefs.getStringSet("bg.bad", emptySet()).orEmpty(), cancelled)
            if (!cancelled()) Hub.prefs.edit().putLong("bg.day.$kind", today).remove("bg.note.$kind").apply()
            true
        } catch (e: Exception) {
            Log.w("Harbour", "$kind: ${e.message}")
            Hub.prefs.edit().putString("bg.note.$kind", e.message).apply()
            false
        }
    }

    internal fun take(from: List<Scene>, want: Int, bad: Set<String>, cancelled: () -> Boolean) {
        var left = want
        // One that was cut short is finished before another is started. If its source has dropped it, it's no use.
        val begun = dir.listFiles().orEmpty().filter { it.name.endsWith(".part") }.mapTo(HashSet()) { it.name.removeSuffix(".part") }
        val kind = from.firstOrNull()?.kind ?: return
        for (key in begun) if (key.endsWith(kind.ending) && (key in bad || from.none { it.key == key })) File(dir, "$key.part").delete()
        for (scene in from.sortedBy { it.key !in begun }) {
            if (left == 0 || cancelled()) return
            if (scene.key in bad || ready.any { it.key == scene.key }) continue
            val limit = if (scene.kind == SceneKind.AERIAL) 130L * MB else 6L * MB
            val own = scene.kind == SceneKind.OWN
            if (own && full()) return
            val got = try {
                Net.download(if (own) Hub.immich.picture(scene) else scene.url, file(scene), limit, if (own) Hub.immich.headers() else emptyMap(), follow = !own) { gate.awaitQuiet(cancelled) }
            } catch (e: Exception) {
                // Told to slow down: stop, and leave it for later.
                if (e is HttpFailure && e.code == 429) throw e
                // A photo can vanish between asking and fetching. Anything else would fail for all of them.
                if (own && (e as? HttpFailure)?.code != 404) throw if (e is HttpFailure) Hub.immich.explain(e) else e
                Log.w("Harbour", "${scene.title}: ${e.message}")
                false
            }
            if (!got) continue
            if (own && Immich.isJpegXl(file(scene).inputStream().use { i -> ByteArray(8).also { i.read(it) } })) {
                file(scene).delete()
                error("Immich is set to make JPEG XL previews, which Android can't open. Choose JPEG or WebP in its image settings")
            }
            if (!add(scene, cancelled)) return
            left--
            // Another would only push out one that has just come, which would then be wanted again, and so on for as long as the TV is on.
            if (tidy() && !own) { Hub.prefs.edit().putLong("bg.full.$kind", System.currentTimeMillis() / 86_400_000L).apply(); return }
        }
    }

    /** How much is free on this TV. */
    internal var free = { dir.usableSpace }
    private fun budget() = Shelf.budget(free(), dir.listFiles()?.sumOf { it.length() } ?: 0)

    /** Your photos may have half of the space, so a TV with little to spare makes do with fewer. */
    private fun full() = ready.sumOf { if (it.key in wanted) file(it).length() else 0L } + MB > budget() / 2

    /** True when some had to go for want of room. */
    private fun tidy(): Boolean {
        val kept = ready.map { Kept(it.key, file(it).length(), file(it).lastModified()) }
        val budget = budget()
        fun over(kind: SceneKind, most: Int) = kept.filter { it.key.endsWith(kind.ending) }.sortedBy { it.savedAt }.let { it.take((it.size - most).coerceAtLeast(0)) }
        val own = kept.filter { it.key.endsWith(SceneKind.OWN.ending) }
        val gone = Shelf.trim(own, OWN, budget / 2, wanted)
        val spare = over(SceneKind.PHOTO, 36)
        val room = budget - own.sumOf { it.bytes } + gone.sumOf { it.bytes }
        val squeezed = Shelf.evict(kept - own.toSet() - spare.toSet(), room, onScreen)
        remove((gone + spare + squeezed).map { it.key })
        return squeezed.isNotEmpty()
    }

    /** False if the choices changed while it was arriving. */
    @Synchronized private fun add(scene: Scene, cancelled: () -> Boolean): Boolean {
        if (scene.kind == SceneKind.OWN && cancelled()) { file(scene).delete(); return false }
        save(ready + scene)
        return true
    }

    @Synchronized private fun remove(keys: List<String>) {
        if (keys.isEmpty()) return
        save(ready.filterNot { it.key in keys })
        keys.forEach { File(dir, it).delete() }
    }

    @Synchronized private fun save(next: List<Scene>) {
        ready = next
        val tmp = File(dir, "index.tmp")
        // All of it on the disk before it takes the old one's place, or a power cut leaves neither.
        FileOutputStream(tmp).use { it.write(Scene.json(next).toByteArray()); it.fd.sync() }
        tmp.renameTo(index)
    }

    private companion object {
        const val MB = 1024 * 1024
        /** They change every 20 seconds, so that's an hour and forty minutes before any comes round again. */
        const val OWN = 300
        val CLIPS = listOf(
            "https://raw.githubusercontent.com/glouel/AerialCommunity/master/entries.json" to "Joshua Michaels and Hal Bergman",
            "https://raw.githubusercontent.com/RobinFrcd/AerialShots/master/entries.json" to "Robin Fourcade",
        )
    }
}

/** What happens as the home screen is left alone, and whether films and shows bring their own background. */
object Habits {
    val art get() = Idling.Art.entries.firstOrNull { it.name == Hub.prefs.getString("bg.art", null) } ?: Idling.Art.ALL
    val aside get() = Hub.prefs.getInt("idle.aside", Idling.ASIDE_USUAL)
    val away get() = Hub.prefs.getInt("idle.away", Idling.AWAY_USUAL)

    /** Main thread. Shows on the home screen straight away. */
    fun change(art: Idling.Art = this.art, aside: Int = this.aside, away: Int = this.away) {
        Hub.prefs.edit().putString("bg.art", art.name).putInt("idle.aside", aside).putInt("idle.away", away).apply()
        Hub.changed()
    }
}

enum class Mode(val label: String) {
    MIX("Photos and aerials"), PHOTOS("Photos"), AERIALS("Aerials"), PLAIN("Plain");

    companion object {
        fun now(): Mode {
            val chosen = entries.firstOrNull { it.name == Hub.prefs.getString("bg.mode", null) } ?: MIX
            // This TV couldn't keep up with video behind the menus.
            return if (Hub.prefs.getBoolean("bg.slow", false) && (chosen == MIX || chosen == AERIALS)) PHOTOS else chosen
        }
    }
}

/** What the resting screen and the TV's screensaver show. */
enum class Idle(val label: String) {
    OWN("Your photos"), BOTH("Your photos and aerials"), HOME("Same as the home screen");

    companion object {
        fun now(): Idle = if (!Hub.immich.ready) HOME else entries.firstOrNull { it.name == Hub.prefs.getString("bg.idle", null) } ?: OWN
    }
}

/** Tops the store up overnight, when the TV is idle and on home internet. */
class NightJob : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        Hub.gate.hold("night")
        Hub.backdrops.refill({ stopped }) { Hub.main.post { Hub.gate.release("night"); jobFinished(params, false) } }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return true
    }

    companion object {
        fun plan(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(1) != null) return
            jobs.schedule(JobInfo.Builder(1, ComponentName(context, NightJob::class.java)).setPeriodic(86_400_000L)
                .setRequiresDeviceIdle(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setPersisted(false).build())
        }
    }
}
