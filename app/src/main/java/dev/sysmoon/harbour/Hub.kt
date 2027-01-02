package dev.sysmoon.harbour

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.StrictMode
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.bg.Store
import dev.sysmoon.harbour.core.Camera
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Chip
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Notice
import dev.sysmoon.harbour.core.Post
import dev.sysmoon.harbour.core.QuietGate
import dev.sysmoon.harbour.core.Arrangement
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Timings
import dev.sysmoon.harbour.link.Apps
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.link.LiveLink
import dev.sysmoon.harbour.link.GamesLink
import dev.sysmoon.harbour.link.HouseLink
import dev.sysmoon.harbour.link.IconPacks
import dev.sysmoon.harbour.link.ImmichLink
import dev.sysmoon.harbour.link.MusicLink
import dev.sysmoon.harbour.link.ScryerLink
import dev.sysmoon.harbour.link.SiloLink
import dev.sysmoon.harbour.link.Updates
import dev.sysmoon.harbour.link.TagLink
import dev.sysmoon.harbour.link.WishLink
import dev.sysmoon.harbour.setup.SetupPage
import java.io.File
import java.util.concurrent.BlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

open class HarbourApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The player runs on its own, and has no use for rows, lights or photos.
        if (getProcessName() != packageName) return
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectNetwork().detectDiskWrites().penaltyLog().build())
        }
        Hub.start(this)
    }
}

/** What the screens show, and the workers that keep it fresh. State here is touched on the main thread only. */
object Hub {
    const val LIBRARY = 0
    const val LIVE = 1
    const val MUSIC = 2
    const val GAMES = 3
    const val APPS = 4
    val TABS = listOf("Films & shows", "Live TV", "Music", "Games", "Apps")
    /** The row of what they're part way through, which is the first of their films and shows. */
    const val CARRY_ON = "silo:carry"

    lateinit var app: Context private set
    lateinit var prefs: SharedPreferences private set
    /** Whether any of this is here at all. A film, a trailer and a game each run apart from it, and have to be told whatever they need. */
    val here get() = ::prefs.isInitialized
    lateinit var silo: SiloLink private set
    lateinit var live: LiveLink private set
    lateinit var wishes: WishLink private set
    lateinit var leaving: ScryerLink private set
    lateinit var tags: TagLink private set
    lateinit var house: HouseLink private set
    lateinit var immich: ImmichLink private set
    lateinit var games: GamesLink private set
    lateinit var music: MusicLink private set
    lateinit var apps: Apps private set
    lateinit var packs: IconPacks private set
    lateinit var art: Art private set
    lateinit var backdrops: Store private set
    lateinit var updates: Updates private set

    val main = Handler(Looper.getMainLooper())
    val gate = QuietGate(quietMs = 2_500) { SystemClock.uptimeMillis() }
    /** Button press to finished frame, in milliseconds. */
    val presses = Timings()

    /** Each tab's rows of cards, top to bottom, as whoever is watching has put them. */
    val shelves = Array(TABS.size) { emptyList<Row>() }
    /** The same, as they come, with those that have been left out. */
    val whole = Array(TABS.size) { emptyList<Row>() }
    /** Silo's own, before it's said what is leaving: what they're part way through, and everything else. */
    var carry = emptyList<Row>()
        private set
    private var library = emptyList<Row>()
    private val others = setOf(LIVE, MUSIC, GAMES, APPS)
    /** Tabs the person watching doesn't have: everything but Silo, on a child's profile, if you've chosen that. Until a PIN is entered it could be anyone. There are games only with a PC to play them on, and music only for those with some of their own. */
    val gone: Set<Int> get() = if (silo.young && prefs.getBoolean("child.only", false)) others else setOfNotNull(LIVE.takeIf { silo.locked && live.limited }, GAMES.takeIf { !games.here }, MUSIC.takeIf { silo.locked || !music.here })
    /**
     * A child is watching, or could be, as nobody has entered the PIN. So how the TV is set up is for somebody else, who has a profile of
     * their own to do it from. It's for anyone when there's no such profile, or when all of them need a PIN and Silo isn't there to check
     * one: then there would be no way in at all.
     */
    val kept: Boolean get() = silo.ready && (silo.profile?.child == true || silo.locked && silo.profiles.any { it.child }) &&
        silo.profiles.filter { !it.child }.let { all -> all.isNotEmpty() && !(silo.silent && all.all { it.pin }) }
    fun cards(tab: Int): List<Card> = shelves[tab].flatMap { it.cards }
    /** The room's controls. The heating isn't for a child to change. */
    val chips: List<Chip> get() = if (kept && silo.profile?.child == true) controls.filter { !it.entity.startsWith("climate.") } else controls
    private var controls = emptyList<Chip>()
    var cameras = emptyList<Camera>()
        set(next) { if (field != next) { field = next; changed() } }
    private val listeners = LinkedHashSet<() -> Unit>()

    /** Who puts a notice on the screen: the service that can draw over any app, or else the home screen while it's showing. */
    var overlay: ((Post) -> Unit)? = null
    var onHome: ((Post) -> Unit)? = null
    /** Home, while the home screen is what they're looking at. It's quicker to say so than to have Android open what's open. False if it isn't after all. */
    var homePressed: (() -> Boolean)? = null
    /** Shows the screensaver now, while the home screen is up. */
    var onRest: (() -> Unit)? = null
    fun post(post: Post) { (overlay ?: onHome)?.invoke(post) }
    fun say(notice: Notice) = post(Post.Say(notice))
    /** A few words in the corner that nobody has to answer, over whatever is on. */
    var onMurmur: ((String) -> Unit)? = null
    var overMurmur: ((String) -> Unit)? = null
    fun murmur(what: String) { (onMurmur ?: overMurmur)?.invoke(what) }
    /** Somebody would see it: the TV is on, and there's something to show it with. */
    val canSay get() = (overlay ?: onHome) != null && app.getSystemService(PowerManager::class.java).isInteractive

    /** Nobody has said who is watching since the TV last left the home screen, or went to sleep. */
    var askWho = true
    /** A channel is on, with its sound. */
    @Volatile var watching = false
    /** Off to a screen of Harbour's own, so coming back isn't coming home. */
    var errand = false

    /** What's on this TV already and wanted on the screen now, like the rows from last time. Nothing here asks the network, so none of it waits for a server that isn't answering. */
    val near: ExecutorService = pool(1, "near", Process.THREAD_PRIORITY_DEFAULT)
    /** Two low-priority threads for everything the screen can wait for. */
    val io: ExecutorService = pool(2, "io")
    /**
     * Pictures, newest wanted first, so the card in front of you never waits for one you've gone past. These
     * aren't "background" to Android: that would share a sliver of the processor, and cards would sit empty.
     */
    val pictures: ExecutorService = pool(3, "pictures", Process.THREAD_PRIORITY_DEFAULT + 4, object : LinkedBlockingDeque<Runnable>() {
        override fun offer(e: Runnable) = offerFirst(e)
    })
    /** One of those goes to the front, unless it has been started on already. */
    fun sooner(picture: Runnable) = (pictures as ThreadPoolExecutor).queue.let { if (it.remove(picture)) it.offer(picture) }
    /** Light switches and the like, so a press never waits behind a row of films. */
    val hands: ExecutorService = pool(3, "house", Process.THREAD_PRIORITY_DEFAULT)
    /** What someone is waiting to know about live TV: what to play for a channel they've stopped on, or what's on later. It can take a while, and no light switch should wait for that. */
    val tuner: ExecutorService = pool(2, "tuner", Process.THREAD_PRIORITY_DEFAULT)
    /** What's in the TV guide. One at a time, so a list somebody has gone past is never read. */
    val listings: ExecutorService = pool(1, "listings", Process.THREAD_PRIORITY_DEFAULT)
    /** Answers while you type, so it never waits behind a queue of pictures. Two at once, so the next letter needn't wait for Silo to have finished with the last. */
    val quick: ExecutorService = pool(2, "search", Process.THREAD_PRIORITY_DEFAULT)
    /** What somebody has pressed that Silo has to hear about: a PIN, a film they've seen. In the order they were pressed, and never behind a search. */
    val tells: ExecutorService = pool(1, "tells", Process.THREAD_PRIORITY_DEFAULT)
    /** The same for live TV, which has nothing to do with whether Silo is there: reminders, and whatever is changed about the channels. */
    val channels: ExecutorService = pool(1, "channels", Process.THREAD_PRIORITY_DEFAULT)
    /** Looking beyond the library, which can take Silo a second or two. It mustn't hold up a search of what's here. */
    val wish: ExecutorService = pool(1, "wishes")
    /** Everything about one title. Somebody is looking at where it goes, so its parts don't wait for each other. */
    val pages: ExecutorService = pool(3, "pages", Process.THREAD_PRIORITY_DEFAULT)
    /** One more for the background store, so a long download never holds up a row. */
    val slow: ExecutorService = pool(1, "backdrops")
    /** The gaming PC. Waking it takes a while, and shouldn't hold up asking it anything else. */
    val gaming: ExecutorService = pool(2, "gaming", Process.THREAD_PRIORITY_DEFAULT)
    /** What's said to Music Assistant. One at a time, so it hears things in the order they were pressed. */
    val tunes: ExecutorService = pool(1, "tunes", Process.THREAD_PRIORITY_DEFAULT)
    /** What Music Assistant is asked for whoever the line isn't open for. A playlist can take it most of a minute, and a film's page has nothing to do with that. */
    val records: ExecutorService = pool(4, "records", Process.THREAD_PRIORITY_DEFAULT)
    /** Finding pictures for behind a child's cards. */
    val scenery: ExecutorService = pool(1, "scenery")
    /** Reading one back: someone is looking at the screen. */
    val scene: ExecutorService = pool(1, "scene", Process.THREAD_PRIORITY_DEFAULT + 4)

    fun start(context: Context) {
        app = context
        prefs = context.getSharedPreferences("harbour", Context.MODE_PRIVATE)
        art = Art(context)
        silo = SiloLink(context)
        live = LiveLink()
        wishes = WishLink(silo)
        leaving = ScryerLink(silo)
        tags = TagLink()
        house = HouseLink()
        immich = ImmichLink()
        games = GamesLink(context)
        music = MusicLink(context)
        packs = IconPacks(context)
        apps = Apps(context)
        backdrops = Store(context, gate)
        updates = Updates(context)
        silo.player.warm()
        live.own.start()
        // Asleep, or left long enough for a screensaver: whoever picks up the remote next may be someone else.
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action != Intent.ACTION_SCREEN_ON) askWho = true
                // A phone has no business with a TV that's off.
                if (i.action == Intent.ACTION_SCREEN_ON) silo.door.open() else if (i.action == Intent.ACTION_SCREEN_OFF) silo.door.shut()
                if (i.action == Intent.ACTION_SCREEN_ON) { music.wake(); house.woke() } else if (i.action == Intent.ACTION_SCREEN_OFF) music.sleep()
            }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_DREAMING_STARTED) })
        listOf(Row("only", "", LiveCards.links)).let { whole[LIVE] = it; shelves[LIVE] = it }
        // Last time's rows straight away; fresh ones replace them when they land.
        live.restore()
        apps.restore()
        games.restore()
        silo.recall()
        silo.restore()
        leaving.restore()
        music.restore()
        // Left on from last time.
        SetupPage.settle()
        // Rows from before each person had their own.
        io.execute { for (old in listOf("row0.json", "row2.json")) File(app.filesDir, old).delete() }
    }

    /** Puts back what was last on [tab], if [still] nothing newer has arrived by the time it is read. */
    fun restore(tab: Int, file: String, still: () -> Boolean) = near.execute {
        val saved = kept(file).ifEmpty { return@execute }
        main.post { if (still()) lay(tab, saved, save = null) }
    }
    /** On a worker. What was there last time. */
    fun kept(file: String): List<Row> = runCatching { Row.list(File(app.filesDir, file).readText()) }.getOrDefault(emptyList())

    fun listen(on: () -> Unit) { listeners += on }
    fun forget(on: () -> Unit) { listeners -= on }
    fun changed() = listeners.toList().forEach { it() }

    /** One row with no name of its own. */
    fun put(tab: Int, cards: List<Card>, save: Boolean = true) = lay(tab, if (cards.isEmpty()) emptyList() else listOf(Row("only", "", cards)), if (save) "row$tab.json" else null)

    fun lay(tab: Int, rows: List<Row>, save: String?) {
        if (whole[tab] == rows) return
        whole[tab] = rows
        arranged(tab).let { if (it != shelves[tab]) { shelves[tab] = it; changed() } }
        if (save != null) keep(save, rows)
    }

    // How they've been put. Each person has their own, and everybody's are the same until they do.

    private fun order(tab: Int) = "rows.$tab.${silo.profile?.id.orEmpty()}"
    /** Silo has an order of its own for these, so what's kept here is only where the rest go among them. */
    fun led(tab: Int): (String) -> Boolean = { tab == LIBRARY && SiloLink.section(it) != null }
    fun arrangement(tab: Int) = Arrangement.read(prefs.getString(order(tab), null))
    private fun arranged(tab: Int) = arrangement(tab).on(whole[tab], led(tab))
    /** Main thread. */
    fun arrange(tab: Int, how: Arrangement) { prefs.edit().putString(order(tab), how.json()).apply(); rearrange() }
    /** Somebody else is watching, or they've been moved. */
    fun rearrange() { var other = false; for (t in shelves.indices) arranged(t).let { if (it != shelves[t]) { shelves[t] = it; other = true } }; if (other) changed() }

    /** What they're part way through is different, and nothing else is. */
    fun carry(rows: List<Row>) = lay(rows, library)

    /** Silo's rows: what they're part way through, and everything else. [files] is where to keep each for next time. */
    fun lay(carry: List<Row>, library: List<Row>, files: Pair<String, String>? = null) {
        val (a, b) = this.carry to this.library
        this.carry = carry
        this.library = library
        dress()
        if (files == null) return
        if (a != carry) keep(files.first, carry)
        if (b != library) keep(files.second, library)
    }

    /**
     * Puts what they're part way through above the rest of Silo's rows, and the ways into the whole library on those, and then says what is leaving, as that has its
     * own place among them. They're the same rows as before unless something has changed.
     */
    fun dress() = lay(LIBRARY, leaving.onto(carry.map { it.copy(title = "Carry on") }, silo.onto(library)), save = null)

    /** For next time, to show straight away. */
    fun keep(file: String, rows: List<Row>) = io.execute { runCatching { val to = File(app.filesDir, file); val part = File(app.filesDir, "$file.part"); part.writeText(Row.json(rows)); part.renameTo(to) } }

    /** It's not to be shown again. */
    fun drop(file: String) = io.execute { File(app.filesDir, file).delete() }

    fun put(next: List<Chip>) {
        if (controls == next) return
        controls = next
        changed()
    }

    /** Called when the home screen appears. Everything here returns at once. */
    fun refresh() {
        apps.refresh()
        silo.refresh()
        live.refresh(home = true)
        live.take()
        wishes.refresh()
        wishes.watch(soon = true)
        leaving.refresh()
        games.refresh()
        music.refresh()
        tags.fill()
        silo.door.open()
        updates.look()
    }

    /** Runs [work] on a worker and logs what goes wrong; the screen keeps its last good rows. */
    fun background(what: String, work: () -> Unit) = io.execute {
        try { work() } catch (e: Exception) { Log.w("Harbour", "$what: ${e.message}") }
    }

    private fun pool(threads: Int, name: String, priority: Int = Process.THREAD_PRIORITY_BACKGROUND, queue: BlockingQueue<Runnable> = LinkedBlockingQueue()): ExecutorService =
        ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, queue) { work ->
            Thread({ Process.setThreadPriority(priority); work.run() }, name).apply {
                // Nothing in the background is worth losing the home screen for.
                setUncaughtExceptionHandler { _, e -> Log.e("Harbour", "$name failed", e) }
            }
        }.apply { allowCoreThreadTimeOut(true) }
}
