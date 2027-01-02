package dev.sysmoon.harbour

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.FrameMetrics
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import dev.sysmoon.harbour.ui.Aloud
import dev.sysmoon.harbour.ui.aloud
import dev.sysmoon.harbour.core.Post
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.bg.Director
import dev.sysmoon.harbour.bg.Habits
import dev.sysmoon.harbour.bg.Live
import dev.sysmoon.harbour.bg.Mode
import dev.sysmoon.harbour.bg.NightJob
import dev.sysmoon.harbour.core.AerialGuard
import dev.sysmoon.harbour.core.Both
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Cue
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Face
import dev.sysmoon.harbour.core.Leaver
import dev.sysmoon.harbour.core.Leaving
import dev.sysmoon.harbour.core.Library
import dev.sysmoon.harbour.core.Lists
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.MatchCards
import dev.sysmoon.harbour.core.Finding
import dev.sysmoon.harbour.core.HeadStart
import dev.sysmoon.harbour.core.Heard
import dev.sysmoon.harbour.core.GameCards
import dev.sysmoon.harbour.core.HomeNav
import dev.sysmoon.harbour.game.GameSettings
import com.limelight.binding.input.ControllerHandler
import dev.sysmoon.harbour.core.Idling
import dev.sysmoon.harbour.core.Mix
import dev.sysmoon.harbour.core.Recent
import dev.sysmoon.harbour.core.Rewind
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.SiloFacts
import dev.sysmoon.harbour.core.Song
import dev.sysmoon.harbour.core.Source
import dev.sysmoon.harbour.core.Tag
import dev.sysmoon.harbour.core.Tune
import dev.sysmoon.harbour.core.Wanted
import dev.sysmoon.harbour.core.Wing
import dev.sysmoon.harbour.core.Zone
import dev.sysmoon.harbour.link.Apps
import dev.sysmoon.harbour.link.Ears
import dev.sysmoon.harbour.link.FrontDoor
import dev.sysmoon.harbour.link.Inputs
import dev.sysmoon.harbour.link.MusicLink
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.link.Stage
import dev.sysmoon.harbour.live.LiveSettings
import dev.sysmoon.harbour.live.Tempo
import dev.sysmoon.harbour.live.Viewer
import dev.sysmoon.harbour.music.MusicSettings
import dev.sysmoon.harbour.play.Lines
import dev.sysmoon.harbour.play.Panel
import dev.sysmoon.harbour.play.TrailerActivity
import dev.sysmoon.harbour.setup.SetupActivity
import dev.sysmoon.harbour.ui.Browse
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Curtain
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.Dock
import dev.sysmoon.harbour.ui.Doorstep
import dev.sysmoon.harbour.ui.Banner
import dev.sysmoon.harbour.ui.Corner
import dev.sysmoon.harbour.ui.FootballPage
import dev.sysmoon.harbour.ui.GuidePage
import dev.sysmoon.harbour.ui.Headline
import dev.sysmoon.harbour.ui.Holding
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.LibraryPage
import dev.sysmoon.harbour.ui.Murmur
import dev.sysmoon.harbour.ui.MusicCard
import dev.sysmoon.harbour.ui.Nook
import dev.sysmoon.harbour.ui.NowPage
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.Others
import dev.sysmoon.harbour.ui.Question
import dev.sysmoon.harbour.ui.Rail
import dev.sysmoon.harbour.ui.RecordPage
import dev.sysmoon.harbour.ui.Rest
import dev.sysmoon.harbour.ui.Scrim
import dev.sysmoon.harbour.ui.Skin
import dev.sysmoon.harbour.ui.Speakers
import dev.sysmoon.harbour.ui.Tabs
import dev.sysmoon.harbour.ui.Toast
import dev.sysmoon.harbour.ui.TopBar
import dev.sysmoon.harbour.ui.Typed
import dev.sysmoon.harbour.ui.Veil
import dev.sysmoon.harbour.ui.WishPage
import dev.sysmoon.harbour.ui.direction
import dev.sysmoon.harbour.ui.Plan
import dev.sysmoon.harbour.ui.GalleryBoard
import dev.sysmoon.harbour.ui.FocusBoard
import dev.sysmoon.harbour.ui.Desk
import dev.sysmoon.harbour.ui.Board
import dev.sysmoon.harbour.core.Way
import java.io.File
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.sign

/** The home screen. Every press changes numbers and redraws; nothing on this thread reads a disk or a socket. */
class HomeActivity : Activity() {
    private lateinit var backdrop: Backdrop
    private lateinit var director: Director
    private lateinit var menu: FrameLayout
    /** The cards, and the words that go with them: they leave in different ways. */
    private lateinit var cards: Group
    private lateinit var words: Group
    private lateinit var sleeve: Group
    private lateinit var scrim: Scrim
    /** Darkens the picture when everything dims. */
    private lateinit var veil: Veil
    private lateinit var top: TopBar
    private lateinit var headline: Headline
    private lateinit var tabs: Tabs
    private lateinit var rail: Rail
    private lateinit var dock: Dock
    private lateinit var browse: Browse
    private lateinit var stacks: LibraryPage
    private lateinit var page: WishPage
    private lateinit var details: Details
    private lateinit var rest: Rest
    private lateinit var toast: Toast
    private lateinit var chooser: Chooser
    private lateinit var doorstep: Doorstep
    private lateinit var curtain: Curtain
    private lateinit var corner: Corner
    /** What's playing here, in the same corner, and what goes with it: the song by itself, the speakers it's on, and a question about it. */
    private lateinit var tune: MusicCard
    private lateinit var song: NowPage
    /** An album, a playlist or an artist, and what's in it. */
    private lateinit var record: RecordPage
    private lateinit var speakers: Speakers
    private lateinit var question: Question
    private lateinit var murmur: Murmur
    /** Something to do with music has the buttons. */
    private val musing get() = question.open || speakers.open || song.open || record.open
    private val placing by lazy { RowSettings(chooser) { toast.say(it) } }
    private val hearing by lazy { MusicSettings(chooser) { setUp(SetupActivity.MUSIC) } }
    /** What has been put on, wherever it's playing. */
    private lateinit var viewer: Viewer
    private val gaming by lazy { GameSettings(chooser, toast::say) { setUp(SetupActivity.GAMES) } }
    /** Whose controller pressed OK, as they'll be player one. Not one of theirs if it was the remote. */
    private var hand = -1
    private val tuning by lazy { LiveSettings(chooser, toast::say, { director.again() }) { setUp(SetupActivity.LIVE) } }

    private val nav = HomeNav(Hub.TABS.size, topCount = TopBar.COUNT)
    private val shown = Array(Hub.TABS.size) { emptyList<Row>() }
    private var shownTab = -1
    private var shownRow = ""
    private var shownShelf = 0
    private var resting = false
    /** The cards have moved out of the way of the picture. */
    private var aside = false
    private var held = false
    private var pressing = false
    /** An app being moved along its row. */
    private var moving = false
    private var minutes = 0
    private val onData: () -> Unit = { takeData() }
    private val onHome = { hasWindowFocus().also { if (it) pressedHome() } }
    private val onMurmur = { it: String -> if (viewer.full) murmur.say(it) else toast.say(it) }
    private val onNotice = { it: Post -> doorstep.post(it) }
    private val onRest = { setResting(true) }
    private val lateData = Runnable { takeData() }
    /** Somebody may be sitting back to watch what's in the corner, of the guide as well as of the menus, so that has the screen rather than anything else. */
    private val doze = Runnable { if (viewer.small) { closeAll(); viewer.shut(); viewer.grow() } else if (song.open && song.now?.on == true) linger() else setResting(true) }
    private val drift = Runnable { setAside(true) }
    private val tick = object : Runnable {
        override fun run() {
            // Woken a hair early, it shows the old minute, so the wait is from the time it showed: from any later, that would stay for another.
            val now = System.currentTimeMillis()
            clock(now)
            viewer.tick()
            Hub.live.refresh()
            Hub.games.refresh()
            // Left on the home screen all evening, the rows still keep up.
            if (++minutes % 10 == 0) Hub.silo.refresh()
            // It might be another day by now, too.
            Hub.leaving.refresh()
            Hub.dress()
            Hub.main.postDelayed(this, 60_000 - now % 60_000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Lets the aerial's layer appear later without the window blinking.
        window.setFormat(PixelFormat.TRANSLUCENT)
        Kit.load(this)
        backdrop = Backdrop(this)
        top = TopBar(this, Hub.art)
        headline = Headline(this, Hub.art)
        tabs = Tabs(this, Hub.TABS)
        rail = Rail(this, Hub.art)
        dock = Dock(this, speakers = { speakers.show(it) }) { Hub.errand = true; startActivity(CameraActivity.of(this, it.entity)) }
        tune = MusicCard(this)
        song = NowPage(this)
        song.covering = { cover(singing = it) }
        // It was left alone with the music on, and now it isn't on.
        song.bared = { gaze(); if (song.alone && !song.bare) sleepLater() }
        record = RecordPage(this, object : RecordPage.Home {
            override fun play(w: MusicLink.Wish) = put(w)
            override fun choose(t: Tune) = whose(t)
            override fun more(t: Tune) = aboutTune(Hub.music.card(t))
            override fun sing() { Hub.music.here()?.let(::sing) }
            override fun turned() = scene()
        })
        record.covering = { cover(reading = it) }
        speakers = Speakers(this).apply { opened = { song.beside = true }; closed = { song.beside = false } }
        question = Question(this)
        murmur = Murmur(this)
        rest = Rest(this).apply { alpha = 0f; visibility = View.INVISIBLE }
        toast = Toast(this)
        browse = Browse(this, Hub.art)
        stacks = LibraryPage(this, Hub.art, Both(Hub.silo.stock, Hub.games.stock)) { Hub.art.shelved() }
        chooser = Chooser(this)
        // Whatever is under a screenful of glass needn't be drawn.
        browse.covering = { cover(browsing = it) }
        browse.near = ::onward
        stacks.covering = { cover(shelving = it) }
        details = Details(this, looking)
        details.page.covering = { cover(telling = it) }
        details.recap.covering = { cover(recalling = it) }
        page = WishPage(this)
        page.covering = { cover(paging = it) }
        // A new version has all its drawing to work out again. The first time, home stays there behind the question while it does.
        var fresh = Hub.updates.fresh
        chooser.covering = { on ->
            if (on && fresh) Hub.main.postDelayed({ if (chooser.covered) cover(choosing = true) }, 1_500) else cover(choosing = on)
            fresh = false
        }
        chooser.naming = { toast.above = it }
        doorstep = Doorstep(this) {}.apply { alpha = 0f; visibility = View.INVISIBLE }
        menu = FrameLayout(this)
        scrim = Scrim(this)
        cards = Group(this).apply { addView(rail) }
        words = Group(this).apply { listOf(headline, tabs, dock).forEach(::addView) }
        veil = Veil(this).apply { alpha = 0f }
        sleeve = Group(this).apply { addView(tune) }
        listOf(scrim, veil, top, sleeve, cards, words).forEach(menu::addView)
        val root = FrameLayout(this)
        curtain = Curtain(this)
        corner = Corner(this)
        val on = Viewer.Views(Banner(this, Hub.art) { time.format(Date(it)) }, Others(this, Hub.art), Panel(this), Lines(this), Typed(this), GuidePage(this, Hub.live.guide, Hub.art), FootballPage(this, Hub.live.matches, Hub.art), corner)
        listOf(backdrop, on.lines, on.banner, on.others, on.panel, menu, corner, on.football, on.guide, on.typed, stacks, browse, details.page, details.bill, details.recap, page, record, song, chooser, speakers, question, curtain, rest, murmur, toast).forEach(root::addView)
        val k = resources.displayMetrics.widthPixels / 1920f
        root.addView(doorstep, FrameLayout.LayoutParams((Doorstep.W * k).toInt(), (Doorstep.H * k).toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        root.isFocusable = true
        root.isFocusableInTouchMode = true
        root.defaultFocusHighlightEnabled = false
        setContentView(root)
        @Suppress("DEPRECATION") dev.sysmoon.harbour.ui.Pace.keep(root, windowManager.defaultDisplay.refreshRate)
        // It's only there for before this. The backdrop fills the screen, so from now on it would be painted for nothing, every frame.
        window.setBackgroundDrawable(null)
        root.requestFocus()
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        backdrop.onShade = scrim::to
        backdrop.onFilled = { on -> rest.pictured = on }
        director = Director(backdrop, Hub.backdrops, Hub.gate, rest::show)
        director.missed = { if (song.open || record.open) scene() }
        viewer = Viewer(screen, director, backdrop, on)
        viewer.covering = { cover(guiding = it) }
        director.clear = { !browse.open && !stacks.open && !details.open && !page.open && !chooser.open && !moving && !Hub.askWho && !curtain.up && !viewer.football && !musing }
        window.addOnFrameMetricsAvailableListener(Frames(), Handler(frames.looper))
        takeData()
        Hub.main.post { NightJob.plan(this); summoned(intent) || arrived(intent) }
    }

    override fun onStart() {
        super.onStart()
        Hub.main.removeCallbacks(unseen)
        Hub.listen(onData)
        Hub.music.listen(onMusic)
        Hub.house.watch()
        Hub.onHome = onNotice
        Hub.onRest = onRest
        Hub.updates.front = this
        Hub.silo.phones.play = ::phoned
        Hub.art.retryFailed()
        if (resting) setResting(false)
        if (aside) setAside(false)
        dozeLater()
        if (Hub.updates.carryOn(toast::say)) Hub.askWho = false
        // Back from listening, what was heard is on its way, and says whether this is the same person.
        if (!speaking) askWho()
        returning = true
        takeData(now = true)
        returning = false
        tick.run()
        gaze()
        // After the first frame: the screen comes first, the freshening second.
        window.decorView.post { Hub.refresh() }
    }

    override fun onResume() {
        super.onResume()
        Hub.main.removeCallbacks(gone)
        Hub.main.postDelayed(settled, 4_000)
        Hub.homePressed = onHome
        Hub.errand = false
        // Over a channel it's a line at the foot of the picture. In front of the menus it's said where everything is.
        Hub.onMurmur = onMurmur
        Hub.music.make("")
        speaking = false
        // Back before it had even covered this, so it never began.
        playing = null
        if (curtain.visibility != View.GONE) uncover()
        // They may have watched some of it.
        details.again()
        Hub.gate.hold("home")
        director.start()
        askWho()
    }

    /** A screensaver can come and go without this screen ever having stopped. */
    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (focused) askWho()
    }

    /** A TV that has been showing HDR takes a moment to stop. */
    private val settled = Runnable { Hub.games.settle(bright = false) }

    /** Runs before the next app appears, so it gets the video decoder and the network to itself. */
    private val gone = Runnable { viewer.end(); director.stop() }

    /**
     * Something else is about to have the screen, or Home was pressed while this has it: Android says that with a pause, the press and
     * a resume, all in one go. What's on goes on through that, so it's let go of a moment later, unless this is back by then.
     */
    override fun onPause() {
        Hub.main.removeCallbacks(settled)
        // Another copy of this screen may have come up since, and then they're that one's.
        if (Hub.homePressed === onHome) Hub.homePressed = null
        if (Hub.onMurmur === onMurmur) Hub.onMurmur = null
        deafen()
        Hub.main.postAtFrontOfQueue(gone)
        Hub.gate.release("home")
        // Asked but not answered: whatever comes next, even another copy of this screen, has to ask again.
        if (asking) Hub.askWho = true
        super.onPause()
    }

    override fun onStop() {
        Hub.forget(onData)
        Hub.music.forget(onMusic)
        Hub.silo.phones.run { play = null; hush() }
        // Out of sight, so it can take its place at the front of the row before they're back.
        playing?.let { nav.held = it.id; Hub.silo.started(it) }
        playing = null
        Hub.house.unwatch()
        if (Hub.onHome === onNotice) Hub.onHome = null
        Hub.leaving.on = false
        if (Hub.onRest === onRest) Hub.onRest = null
        Hub.tags.waiting = null
        if (Hub.updates.front === this) Hub.updates.front = null
        if (!Hub.errand || !getSystemService(PowerManager::class.java).isInteractive) Hub.askWho = true
        doorstep.away()
        Hub.main.removeCallbacks(tick)
        Hub.main.removeCallbacks(doze)
        Hub.main.removeCallbacks(drift)
        Hub.main.removeCallbacks(rehearse)
        Hub.main.removeCallbacks(lateData)
        gaze(false)
        Hub.main.postDelayed(unseen, UNSEEN_MS)
        super.onStop()
    }

    override fun onDestroy() {
        Hub.main.removeCallbacks(gone)
        Hub.main.removeCallbacks(unseen)
        gone.run()
        viewer.forget()
        details.end()
        super.onDestroy()
    }

    /** Home pressed while already here: back to the first card. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // It was here all along after all, so it stays where they left it.
        if (summoned(intent) || intent.getBooleanExtra(AS_IT_WAS, false) || arrived(intent)) return
        pressedHome()
    }

    private fun pressedHome() {
        // Home from a channel is the menus, where it carries on in a corner. Home again is the channel.
        if (viewer.full || viewer.guide && viewer.on != null) return viewer.shrink()
        // On the way in from an app this can come first or second. Either way the question stands.
        if (resting) { setResting(false); return askWho() }
        if (aside) setAside(false)
        if (Hub.askWho || asking) return
        val clear = !chooser.open && !page.open && !details.open && !browse.open && !stacks.open && !moving && !musing
        if (viewer.small && clear) return viewer.grow()
        if (clear && !viewer.guide) Hub.music.here()?.takeIf { it.on }?.let { return sing(it) }
        viewer.shut()
        closeAll()
        moving = false
        if (nav.reset()) draw()
    }

    /** Whatever is open over the menus. */
    private fun closeAll() { chooser.close(); page.close(); details.close(); deafen(); browse.close(); stacks.close(); hushed() }
    private fun hushed() { question.close(); speakers.close(); song.close(); record.close() }

    /** Home was held on a reminder, or on a goal: here is its channel, or its match. */
    private fun summoned(intent: Intent): Boolean {
        val match = intent.getStringExtra(MATCH)
        val id = intent.getStringExtra(CHANNEL)
        val said = intent.getStringArrayExtra(SAID)
        val listings = intent.getBooleanExtra(GUIDE, false)
        if (match == null && id == null && said == null && !listings) return false
        for (x in arrayOf(MATCH, CHANNEL, SAID, GUIDE)) intent.removeExtra(x)
        if (Hub.silo.locked) return false
        if (Hub.LIVE in Hub.gone) { toast.say(NO_LIVE); return false }
        if (resting) setResting(false)
        Hub.askWho = false; lingered = false
        if (moving) settle()
        if (match != null) { football(match.ifEmpty { null }); return true }
        if (listings) { guide(); return true }
        val found = { card: Card? -> if (card == null) toast.say(if (Hub.live.here) "That channel has gone" else Hub.live.why) else if (!isFinishing) watch(card, emptyList()) }
        if (said != null) Hub.live.wanted(said.toList(), found) else Hub.live.channel(id!!, found)
        return true
    }

    /** Home was held on a note about something of Silo's. If something has come, here it is, with everything that can be done with it. If some are leaving, here they all are. */
    private fun arrived(intent: Intent): Boolean {
        if (intent.getBooleanExtra(LEAVING, false)) {
            intent.removeExtra(LEAVING)
            if (resting) setResting(false)
            if (Hub.silo.locked) return false
            Hub.askWho = false; lingered = false
            closeAll()
            goThrough()
            return true
        }
        val (id, title) = intent.getStringExtra(ABOUT)?.split(':', limit = 2)?.takeIf { it.size == 2 } ?: return false
        intent.removeExtra(ABOUT)
        if (resting) setResting(false)
        // Whoever it is has a PIN, and hasn't entered it. That comes first.
        if (Hub.silo.locked) return false
        Hub.askWho = false; lingered = false
        // Its page has the screen to itself, so whatever was on goes on in its corner.
        if (viewer.full || viewer.guide && viewer.on != null) viewer.shrink() else viewer.shut()
        closeAll()
        takeData(now = true)
        Hub.silo.find(title) { found ->
            val card = found?.cards?.firstOrNull { it.silo?.id == id }
            if (card != null) look(card) else toast.say(if (found == null) SILENT else "$title is in Films & shows")
        }
        return true
    }

    /** A button that has done its work on the way down, so letting go of it does nothing. */
    private var swallowed = 0

    private var underBrowse = false
    private var underChooser = false
    private var underPage = false
    private var underGuide = false
    private var underDetails = false
    private var underLibrary = false
    private var underSong = false
    private var underRecord = false
    private var underRecap = false
    private fun cover(browsing: Boolean = underBrowse, choosing: Boolean = underChooser, paging: Boolean = underPage, guiding: Boolean = underGuide, telling: Boolean = underDetails, shelving: Boolean = underLibrary, singing: Boolean = underSong, reading: Boolean = underRecord, recalling: Boolean = underRecap) {
        // What was behind those has nothing to do with what's under them.
        if (underSong && !singing || underRecord && !reading) Hub.main.post { if (!isDestroyed) { draw(); left() } }
        underBrowse = browsing
        underChooser = choosing
        underPage = paging
        underGuide = guiding
        underDetails = telling
        underLibrary = shelving
        underSong = singing
        underRecord = reading
        underRecap = recalling
        // While a channel is on they stay away, whatever closes behind it.
        menu.visibility = if (browsing || shelving || choosing || guiding || telling || singing || reading || away && menu.alpha == 0f) View.INVISIBLE else View.VISIBLE
        browse.alpha = if (choosing || paging || telling || singing || reading) 0f else 1f
        stacks.alpha = if (browsing || choosing || paging || telling || singing || reading) 0f else 1f
        for (v in arrayOf(details.page, details.bill, details.recap)) v.alpha = if (choosing || paging || singing || reading || recalling && v !== details.recap) 0f else 1f
        record.alpha = if (choosing || singing) 0f else 1f
        if (browsing || shelving || telling || reading && !singing) director.hush() else if (!choosing) director.again()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) { Hub.art.trim(); Hub.house.pictures.clear(); Hub.music.trim(); details.trim(); stacks.trim(); browse.trim() }
    }

    /**
     * Something else has had the screen for a while, and a film needs the room more than pictures nobody can see. Android may never
     * ask for it: on a Shield this counts as being in front even while a film is, so it isn't told that memory is short. The cameras'
     * stay, as holding Home shows them over anything. With the TV asleep nothing else wants the room, and it wakes to them all.
     */
    private val unseen = Runnable { if (getSystemService(PowerManager::class.java).isInteractive) { Hub.art.trim(); details.trim(); stacks.trim(); browse.trim() } }

    // Presses.

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        reader.look()
        if (down) {
            Hub.gate.onInput()
            overLive = backdrop.live && viewer.on == null
            director.press()
            if (e.repeatCount == 0) swallowed = 0
            // Still holding the button that started the screensaver, or the one that ended it.
            else if (resting || e.keyCode == swallowed) return true
            if (resting) {
                // The pictures needn't end for the next song.
                if (Hub.music.key(e.keyCode)) return true
                val by = Rest.turn(e.keyCode)
                if (by != null) { director.flip(by); return true }
                if (Rest.ignores(e.keyCode)) return super.dispatchKeyEvent(e)
                setResting(false)
                askWho()
                held = true
                swallowed = e.keyCode
                return true
            }
            if (aside) {
                setAside(false)
                // It can all still be seen, so a button does what it always does. Back has nothing to go back from but this.
                if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE) { held = true; swallowed = e.keyCode; dozeLater(); return true }
            }
            if (e.keyCode == KeyEvent.KEYCODE_GUIDE && !viewer.guide) { swallowed = e.keyCode; if (e.repeatCount == 0) guide(); return true }
            if (viewer.full) {
                if (!viewer.press(e)) return super.dispatchKeyEvent(e)
                // It took them out, and letting go of it is nothing to do with where they are now.
                if (!viewer.full) swallowed = e.keyCode
                return true
            }
            if (e.repeatCount == 0) { viewer.lasting(); if (e.keyCode != KeyEvent.KEYCODE_BACK && e.keyCode != KeyEvent.KEYCODE_ESCAPE) viewer.settled() }
            dozeLater()
        } else if (e.keyCode == swallowed) { swallowed = 0; pressing = false; held = false; return true }
        else if (viewer.full) return viewer.press(e) || super.dispatchKeyEvent(e)
        if (viewer.guide && !chooser.open && e.keyCode !in OK && direction(e.keyCode) == null) {
            if (!viewer.key(e)) return super.dispatchKeyEvent(e)
            if (down && !viewer.guide) swallowed = e.keyCode
            return true
        }
        val dir = direction(e.keyCode)
        if (dir != null) {
            if (down && question.open) question.move(dir)
            else if (down && speakers.open) speakers.move(dir)
            else if (down && chooser.open) { if (!turned(dir, e.repeatCount == 0)) chooser.move(dir) }
            else if (down && song.open) { if (e.repeatCount == 0 || song.listing) if (song.move(dir)) timed(e) else song.now?.takeIf { !it.starting }?.let { speakers.show(it.lead) } }
            else if (down && record.open) { if (record.move(dir)) timed(e) }
            else if (down && viewer.guide) { if (viewer.move(dir)) timed(e) }
            else if (down && page.open) { if (page.move(dir)) timed(e) }
            else if (down && details.open) { if (details.move(dir)) timed(e) }
            else if (down && browse.open) { if (browse.move(dir)) timed(e) }
            else if (down && stacks.open) { if (stacks.move(dir)) timed(e) }
            else if (down && moving) shift(dir)
            // Inside the controls their own highlight moves. Up from the top row falls through, and leaves them.
            else if (down && dock.up && dock.move(dir)) timed(e)
            else if (down && nav.move(dir)) { draw(); timed(e) }
            return true
        }
        when (e.keyCode) {
            in OK -> {
                if (down) {
                    if (e.repeatCount == 0) { held = false; pressing = true; hand = if (e.device?.let(ControllerHandler::isPad) == true) e.deviceId else -1 }
                    else if (!held && (e.isLongPress || e.eventTime - e.downTime >= 500)) { held = true; press(long = true) }
                } else {
                    // Only a press that began here counts, not one let go after leaving another app.
                    if (pressing && !held) press(long = false)
                    held = false
                    pressing = false
                }
                return true
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                if (!down) return true
                if (question.open) question.close()
                else if (speakers.open) speakers.close()
                else if (chooser.open) { if (chooser.kind == "pin" && allowed == null) whosWatching() else if (chooser.kind == "idle" || chooser.kind == LiveSettings.TOP || chooser.kind == MusicSettings.TOP || chooser.kind == RowSettings.TOP) settings(at = chooser.kind) else if (placing.back(chooser.kind)) takeData(now = true) else if (hearing.back(chooser.kind)) Unit else if (chooser.kind in GameSettings.MINE && fromSettings) settings(at = GameSettings.TOP) else if (!tuning.back(chooser.kind) && !gaming.back(chooser.kind)) { chooser.close(); takeData(now = true) } }
                else if (song.open) { if (!song.back()) song.close() }
                else if (record.open) { if (!record.back()) record.close() }
                else if (page.open) page.close()
                else if (details.open) { if (!details.back()) details.close() }
                else if (ears.on) deafen()
                else if (browse.open) {
                    if (browse.kind != Browse.Kind.COLLECTION && !browse.typing) browse.letters()
                    else { browse.close(); if (browse.kind == Browse.Kind.ICONS) facing?.let(::chooseFace) }
                }
                else if (stacks.open) { if (!stacks.back()) { if (stacks.led) regain() else stacks.close() } }
                else if (moving) settle()
                else if (Hub.music.waiting != null) Hub.music.nevermind()
                else if (nav.focus.zone == Zone.CORNER && !viewer.small) Hub.music.stop()
                else if (nav.focus.zone == Zone.CORNER || viewer.offered) { swallowed = e.keyCode; viewer.stop() }
                else if (dock.up) { if (!dock.back()) lower() }
                else if (nav.back()) draw()
                return true
            }
            // Over a title's page too, and it's still there after.
            KeyEvent.KEYCODE_MENU -> {
                if (down && !chooser.open && !moving && !question.open && !speakers.open) settings()
                return true
            }
            KeyEvent.KEYCODE_SEARCH -> {
                if (down && e.repeatCount == 0 && !chooser.open && !moving && !question.open && !speakers.open) { page.close(); details.close(); song.close(); record.close(); search() }
                return true
            }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> if (viewer.small) {
                if (down) viewer.hop(if (e.keyCode == KeyEvent.KEYCODE_CHANNEL_UP) 1 else -1)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_STOP -> if (viewer.small) { if (down) viewer.stop(); return true } else if (Hub.music.here() != null) { if (down) Hub.music.stop(); return true }
            // With a channel in the corner there's music only if it was stopped for that, and this isn't asking for it back.
            in MusicLink.ON, in MusicLink.BACK -> if (viewer.small) return true else if (Hub.music.here() != null) { if (down && e.repeatCount == 0) Hub.music.key(e.keyCode); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (Hub.music.here() != null) { if (down && e.repeatCount == 0) Hub.music.key(e.keyCode); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                // On a record's page it means the record, unless there's music on: then it's that, as it always is.
                if (record.open && !song.open && !chooser.open && !question.open && Hub.music.here()?.on != true) { if (down && e.repeatCount == 0) record.play(); return true }
                // On a film's own page it means the film, unless there's music to stop first.
                if (Hub.music.here()?.let { it.on || !details.open } == true) { if (down && e.repeatCount == 0) Hub.music.key(e.keyCode); return true }
                if (down && e.repeatCount == 0 && !chooser.open && !page.open && !moving) { if (details.open) details.play() else highlighted()?.let { c -> if (c.kind == CardKind.TITLE) open(c) else if (c.kind == CardKind.MUSIC) Hub.music.tune(c)?.let { put(MusicLink.Wish(it)) } } }
                return true
            }
        }
        if (down && typed(e)) return true
        return super.dispatchKeyEvent(e)
    }

    /** Numbers and letters from a remote or keyboard that has them. */
    private fun typed(e: KeyEvent): Boolean {
        val back = e.keyCode == KeyEvent.KEYCODE_DEL
        val c = if (e.isPrintingKey || e.keyCode == KeyEvent.KEYCODE_SPACE) e.unicodeChar.toChar().lowercaseChar() else null
        if (chooser.open) {
            if (chooser.kind != "pin" && chooser.kind != GameSettings.CODE) return false
            val key = if (back) "back" else if (c in '0'..'9') c.toString() else return false
            if (chooser.kind == "pin") digit(key) else gaming.digit(key)
            return true
        }
        if (moving || dock.up || page.open || details.open || musing) return false
        if (!back && (c == null || !c.isLetterOrDigit() && c != ' ')) return false
        if (!browse.open || browse.kind == Browse.Kind.COLLECTION) { if (back || c == ' ') return false; search() }
        spell(if (back) Finding.BACK else if (c == ' ') Finding.SPACE else c.toString())
        return true
    }

    /** For somebody who has the TV read the screen to them. */
    private val reader by lazy { Aloud(window.decorView) { when {
        question.open -> question.spoken
        speakers.open -> speakers.spoken
        chooser.open -> chooser.spoken
        song.open -> song.spoken
        record.open -> record.spoken
        viewer.guide || viewer.full -> viewer.spoken
        page.open -> page.spoken
        details.open -> details.page.spoken
        browse.open -> browse.spoken
        stacks.open -> stacks.spoken
        dock.up -> dock.spoken
        nav.focus.zone == Zone.TABS -> Hub.TABS.getOrNull(nav.tab).orEmpty()
        nav.focus.zone == Zone.RAIL -> aloud(row()?.title, headline.spoken)
        else -> ""
    } } }

    /** The title or app the highlight is on, wherever that is. */
    private fun highlighted(): Card? = when {
        browse.open -> browse.picked
        stacks.open -> stacks.picked
        nav.focus.zone == Zone.RAIL -> row()?.cards?.getOrNull(nav.card)
        else -> null
    }
    private fun row() = shown[nav.tab].getOrNull(nav.shelf)

    private fun press(long: Boolean) {
        if (question.open) { if (!long) question.press(); return }
        if (speakers.open) { if (!long) speakers.press(); return }
        if (song.open && !chooser.open) { if (long) lineOf() else song.press(); return }
        if (record.open && !chooser.open) { if (long) record.hold() else record.press(); return }
        if (chooser.open) { if (!long) picked() else if (chooser.kind == Details.SEASONS) chooser.picked?.let { details.hold(it.id) }; return }
        if (viewer.guide) return viewer.press(long)
        if (page.open) { if (!long) decide(page.press()); return }
        if (details.open) { if (long) details.hold() else details.press(); return }
        if (browse.open) {
            if (browse.typing) { if (!long) browse.key?.let { if (it == Finding.SPEAK) speak() else spell(it) } }
            else browse.picked?.let { deafen(); if (browse.kind == Browse.Kind.ICONS) { browse.close(); wear(it.art) } else if (it.id.startsWith(Recent.ID)) { if (long) unlook(it) else { browse.letters(); lookFor(it.target) } } else { if (finding) remember(browse.text); if (long) more(it) else if (!remind(it)) look(it) } }
            return
        }
        // Holding OK is only for titles. Anywhere else it's a press like any other.
        if (stacks.open) return if (long && stacks.picked?.kind.let { it == CardKind.TITLE || it == CardKind.GAME || it == CardKind.COLLECTION }) more(stacks.picked!!) else stacks.act()?.let(::look) ?: Unit
        if (moving) { if (!long) settle(); return }
        val f = nav.focus
        when (f.zone) {
            Zone.CORNER -> if (long) Unit else if (viewer.small) viewer.grow() else Hub.music.here()?.let(::sing) ?: Unit
            Zone.TOP -> when {
                f.index == TopBar.FIND -> search()
                f.index == TopBar.SETTINGS -> settings()
                f.index == TopBar.REST -> setResting(true)
                f.index == TopBar.ROOM -> if (nav.toRoom()) draw()
                !Hub.silo.ready -> setUp()
                else -> whosWatching()
            }
            Zone.TABS -> when {
                shown[nav.tab].isNotEmpty() || nav.tab == Hub.APPS -> if (nav.move(if (nav.way == Way.SIDE) Dir.RIGHT else Dir.DOWN)) draw()
                !Hub.silo.ready -> setUp()
                Hub.silo.locked -> whosWatching()
            }
            Zone.RAIL -> highlighted()?.let { if (long) more(it) else look(it) }
            Zone.ROOM -> dock.press(long)
        }
    }

    /** Back to the cards from the controls. */
    private fun lower() { if (board == null) { if (nav.move(Dir.UP)) draw() } else { nav.leaveRoom(); draw() } }

    private fun setUp(page: String = "") { Hub.errand = true; startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.PAGE, page)) }

    // Settings.

    /** Whether the update was known about when the list opened. If so it comes first; if not, nothing moves for it. */
    private var newFirst = false

    private fun settings(at: String = "") {
        // They're on somebody else's profile, and there's no button for them here.
        if (Hub.kept && Hub.silo.profile?.child == true) { chooser.close(); return }
        grown { showSettings(at) }
    }

    private fun showSettings(at: String) {
        newFirst = Hub.updates.ready != null
        chooser.show("settings", "Settings", Hub.updates.line, Chooser.Shape.LIST, settingsNow(), settingsNow().indexOfFirst { it.id == at }.coerceAtLeast(0))
        // Asked again each time it is opened, so what it says is so.
        Hub.updates.look(now = true) { if (chooser.open && chooser.kind == "settings") chooser.update(settingsNow(), Hub.updates.line) }
    }

    private fun settingsNow(): List<Choice> {
        val new = Hub.updates.ready
        val version = if (new != null) Choice("update", "Update to Harbour ${new.version}") else Choice("look", "Check for updates")
        val rest = listOfNotNull(
            Choice("tv", "TV settings", "Picture, sound, network"),
            Choice("phone", "Set up from your phone", "Rooms, Silo, photos"),
            Choice(LiveSettings.TOP, "Live TV", tuning.line),
            Choice(GameSettings.TOP, "Gaming PC", gaming.line),
            Choice(MusicSettings.TOP, "Music", hearing.line),
            if (placing.here) Choice(RowSettings.TOP, "Rows on the home screen", "Order, show or hide") else null,
            Choice("skin", "Skin", Skin.chosen.label, turns = true),
            Choice("idle", "Backgrounds and screensaver", "Pictures, timing"),
            if (Hub.silo.ready) Choice("rewind", "Rewind after a pause", Rewind.said(Hub.silo.player.rewind), turns = true) else null,
            if (Hub.silo.ready) Choice("lead", "Wait for the sound system", HeadStart.said(Hub.silo.player.lead), turns = true) else null,
            if (Hub.silo.ready && Hub.silo.player.says) Choice("said", "Just said on the pause screen", if (Hub.silo.player.said) "On" else "Off", turns = true) else null,
            if (FrontDoor.ours(this)) Choice("other", "Use a different home screen") else Choice("ours", "Make Harbour the home screen"))
        return if (newFirst) listOf(version) + rest else rest + version
    }

    private fun idling() = listOf(
        Choice("art", "Matching backgrounds", Habits.art.label, turns = true),
        Choice("aside", "Dim the screen after", Idling.seconds(Habits.aside), turns = true),
        Choice("away", "Screensaver after", Idling.minutes(Habits.away), turns = true),
        Choice("now", "Start the screensaver now"))

    /** Left and right go through what the highlighted setting can be. False if it isn't one of those. Holding one down doesn't race through them. */
    private fun turned(dir: Dir, first: Boolean): Boolean {
        val it = chooser.picked?.takeIf { c -> c.turns && (dir == Dir.LEFT || dir == Dir.RIGHT) } ?: return false
        val by = if (dir == Dir.LEFT) -1 else 1
        if (first && !tuning.chose(chooser.kind, it, by) && !gaming.chose(chooser.kind, it, by) && !hearing.chose(chooser.kind, it, by) && !placing.chose(chooser.kind, it, by)) if (chooser.kind == "idle") setIdle(it.id, by) else set(it.id, by)
        return true
    }

    /** Each press goes on to the next choice, or back to the one before, and is in force at once. */
    private fun setIdle(what: String, by: Int = 1) {
        when (what) {
            "art" -> Habits.change(art = Idling.Art.entries.let { it[Math.floorMod(Habits.art.ordinal + by, it.size)] })
            "aside" -> Habits.change(aside = Idling.after(Idling.ASIDE, Habits.aside, by))
            "away" -> Habits.change(away = Idling.after(Idling.AWAY, Habits.away, by))
            "now" -> return setResting(true)
        }
        chooser.update(idling())
        dozeLater()
    }

    /** What was picked in settings. */
    private fun set(what: String, by: Int = 1) {
        if (what == "idle") return chooser.show("idle", "Backgrounds and screensaver", "[Left][Right] Change", Chooser.Shape.LIST, idling())
        // Everything is there to be seen in it straight away, this list among it.
        if (what == "skin") { Skin.chosen = Skin.ALL.let { it[Math.floorMod(it.indexOf(Skin.chosen) + by, it.size)] }; dress(); return chooser.update(settingsNow()) }
        if (what == LiveSettings.TOP) return tuning.open()
        if (what == MusicSettings.TOP) return hearing.open()
        if (what == RowSettings.TOP) return placing.open(nav.tab)
        if (what == GameSettings.TOP) { fromSettings = true; return gaming.open() }
        if (what == "rewind") { Hub.silo.player.run { rewind = Idling.after(Rewind.ALL, rewind, by) }; return chooser.update(settingsNow()) }
        if (what == "lead") { Hub.silo.player.run { lead = Idling.after(HeadStart.ALL, lead, by) }; return chooser.update(settingsNow()) }
        if (what == "said") { Hub.silo.player.run { said = !said }; return chooser.update(settingsNow()) }
        if (what == "look") return Hub.updates.look(now = true) { ok ->
            toast.say(if (!ok) "GitHub isn't answering" else if (Hub.updates.ready == null) "This is the latest version" else "Harbour ${Hub.updates.ready!!.version} is ready")
            if (chooser.open && chooser.kind == "settings") chooser.update(settingsNow(), Hub.updates.line)
        }
        chooser.close()
        takeData(now = true)
        when (what) {
            "tv" -> runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }.onFailure { toast.say("Couldn't open the TV's settings") }
            "phone" -> setUp()
            "update" -> Hub.updates.install(toast::say)
            "other" -> if (!FrontDoor.choose(this)) toast.say("It's in the TV's settings, under Apps")
            "ours" -> { askedAt = SystemClock.uptimeMillis(); Hub.errand = true; if (!FrontDoor.ask(this, FRONT)) { Hub.errand = false; set("other") } }
        }
    }
    private var askedAt = 0L

    // Who's watching.

    /** Asked whenever you come home from an app, or the TV wakes. */
    private fun askWho() {
        if (!Hub.askWho) return
        lingered = false
        // The TV's own screensaver came up over Harbour's. One press ends both.
        if (resting) setResting(false)
        // A PIN is for keeping others out, so it doesn't outlast whoever entered it. Not even if Silo has signed this TV out.
        // That redraws, and until the question is up nothing should be said over it.
        allowed = null
        Hub.silo.lock()
        Hub.askWho = false
        if (!Hub.silo.ready) return
        page.close()
        details.close()
        browse.close()
        stacks.close()
        hushed()
        if (moving) settle()
        if (dock.up) lower()
        nav.reset()
        if (Hub.silo.profiles.size < 2 || !Hub.prefs.getBoolean("who.ask", true)) {
            chooser.close()
            // The highlight has gone back to the start, and a locked person's rows have gone altogether: show it now.
            return takeData(now = true)
        }
        chooser.showAtOnce("who", "Who's watching?", Chooser.Shape.FACES, faces(), current())
    }

    private fun faces() = Hub.silo.profiles.map(::face)
    private fun face(p: Profile) = Choice(p.id, p.name, if (p.pin) "Has a PIN" else "", who = p, picture = { Hub.art.face(p) })
    private fun current() = Hub.silo.profiles.indexOfFirst { it.id == Hub.silo.profile?.id }

    /** They're being asked who is watching, and nothing else happens until they've said. */
    private val asking get() = chooser.open && chooser.kind in WHO && allowed == null

    private fun whosWatching() { allowed = null; chooser.show("who", "Who's watching?", "", Chooser.Shape.FACES, faces(), current()) }

    /** What's waiting for a grown-up's PIN. Null when a PIN is only for saying who's watching. */
    private var allowed: (() -> Unit)? = null

    /** Does [then], but first has a grown-up enter their PIN if it could be a child asking. One without a PIN is anybody's, and then so is this. */
    private fun grown(then: () -> Unit) {
        val all = Hub.silo.profiles.filter { !it.child }
        if (!Hub.kept || all.any { !it.pin }) return then()
        val ask = Hub.silo.profile?.takeIf { !it.child }?.let(::listOf) ?: all
        allowed = then
        pin = ""
        if (ask.size == 1) chooser.askPin(face(ask[0])) else chooser.show("grown", "Ask a grown-up", "It needs one of their PINs", Chooser.Shape.FACES, ask.map(::face))
    }

    private var pin = ""

    private fun digit(key: String) {
        val who = chooser.person?.who ?: return
        if (pin.length == Chooser.PIN) return
        pin = if (key == "back") pin.dropLast(1) else pin + key
        chooser.digits = pin.length
        chooser.complaint = ""
        if (pin.length < Chooser.PIN) return
        // The answer can be slow. By then someone else may have been chosen, and it must change nothing.
        val then = allowed
        // A grown-up saying yes to something is still on the child's profile. One who was locked out of their own is back in it.
        val only = then != null && who.id != Hub.silo.profile?.id
        Hub.silo.unlock(who, pin, still = { chooser.open && chooser.kind == "pin" && chooser.person?.who?.id == who.id && allowed === then }, only = only) { wrong ->
            pin = ""
            // Nobody could be let in while Silo isn't there, so nobody is kept out either.
            if (wrong != null && (then == null || Hub.kept)) { chooser.digits = 0; chooser.complaint = wrong; return@unlock }
            allowed = null
            if (wrong == null && !only) welcome() else { chooser.close(); takeData(now = true) }
            then?.invoke()
        }
    }

    /** The new person's rows are in place before the glass clears, never the last person's. */
    private fun welcome() {
        nav.reset()
        page.close()
        details.close()
        browse.close()
        stacks.close()
        hushed()
        // What somebody else had on isn't for a child.
        if (Hub.silo.young) viewer.leave(quietly = true)
        takeData(now = true)
        chooser.close()
    }

    // Search, and looking inside a collection.

    /** Counts what has been asked for. Whoever is about to ask Silo looks at it from their own thread, to see whether they still should. */
    @Volatile private var asked = 0
    private val seek = Runnable { seek() }

    private fun search() {
        deafen()
        val speech = ears.can || Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(packageManager) != null
        asked++
        blank()
        stacks.led = false
        browse.start = Hub.gone.let { Browse.start(live = Hub.LIVE !in it, games = Hub.GAMES !in it, apps = Hub.APPS !in it, people = peopled, music = Hub.MUSIC !in it) }
        browse.tip = if (speech && Hub.MUSIC !in Hub.gone) Hub.music.saying?.let { "Say \u201c$it\u201d" }.orEmpty() else ""
        browse.search(speech)
        showWay()
        Hub.wishes.refresh(now = true, ::showWay)
    }

    /** Before anything is typed: what they've looked for lately, and what has been asked for and isn't here yet. */
    private fun showWay() {
        if (!browse.open || browse.kind != Browse.Kind.SEARCH || browse.text.isNotEmpty()) return
        browse.found(listOf("Recent searches" to Recent.cards(recent), "On its way" to Hub.wishes.cards(Hub.wishes.way(), way = true)), browse.start, keep = true)
    }

    /** What whoever is watching has found something by lately. Each of them has their own. */
    private var recent: List<String>
        get() = Recent.read(Hub.prefs.getString(recentKey, null))
        set(all) = Hub.prefs.edit().apply { if (all.isEmpty()) remove(recentKey) else putString(recentKey, Recent.json(all)) }.apply()
    private val recentKey get() = "search.recent.${Hub.silo.profile?.id.orEmpty()}"
    private fun remember(text: String) { recent = Recent.add(recent, text) }

    /** The search that's about to be taken off the list. */
    private var unlooked = ""
    private fun unlook(card: Card) {
        unlooked = card.target
        chooser.show("recent", "\u201c${card.target}\u201d", "", Chooser.Shape.LIST, listOf(Choice("one", "Remove it"), Choice("all", "Remove all recent searches")))
    }

    private fun spell(key: String) { deafen(); lookFor(Finding.typed(browse.text, key)) }

    private fun lookFor(text: String) {
        browse.type(text)
        asked++
        Hub.main.removeCallbacks(seek)
        Hub.main.removeCallbacks(further)
        if (text.isBlank() && browse.kind == Browse.Kind.SEARCH) { blank(); browse.found(emptyList(), ""); browse.type(text); showWay() } else Hub.main.postDelayed(seek, 220)
    }

    /** Nothing has been found. */
    private fun blank() { here = emptyList(); library = emptyList(); after = ""; fetching.clear(); people = emptyList(); unsung(); missing = emptyList(); aired = emptyList(); earlier = emptyList(); stations = emptyList() }

    private fun seek() {
        val text = browse.text.trim()
        if (browse.open && browse.kind == Browse.Kind.ICONS) return icons(text)
        if (!browse.open || browse.kind != Browse.Kind.SEARCH || text.isEmpty()) return
        val mine = ++asked
        // It goes on while they're looking inside something they found, for when they come back.
        val still = { mine == asked && (browse.open || browse.aside) }
        // Channels and apps are on this TV, so they're there at once, whatever Silo is doing.
        val gone = Hub.gone
        val channels = if (Hub.LIVE in gone) emptyList() else Hub.cards(Hub.LIVE).filter { it.kind == CardKind.CHANNEL }.distinctBy { it.id to it.title }
        // A child finds the apps that were chosen for them, and not the rest of what's on the TV.
        val apps = if (Hub.APPS in gone) emptyList() else if (Hub.silo.young) Hub.cards(Hub.APPS).filter { it.kind == CardKind.APP } else Hub.apps.everything()
        val games = if (Hub.GAMES in gone) emptyList() else Hub.games.all.toList()
        // There can be hundreds, and they have a row to themselves.
        here = Finding.here(text, channels + apps + if (Hub.APPS in gone) emptyList() else Hub.apps.inputs) + Finding.here(text, games)
        // Their own music is here too, and the rest of it comes when it comes.
        val sings = Hub.MUSIC !in gone
        val shelved = if (sings) Hub.music.mine(text) else emptyList()
        if (sings) {
            theirs = (shelved + theirs.filter { Finding.still(it.title, text) }).distinctBy { it.uri }
            tunes = tunes.filter { Finding.still(it.title, text) }
            mixes = mixes.filter { Finding.still(it.title, text) }
            arrange(text, afresh = true)
        } else unsung()
        val asks = sings && text.length > 1 && Hub.music.up
        singing = if (asks) SEEKING else null
        listing = singing
        if (text.length < 2) { after = ""; return browse.found(local() + music(), "Keep typing") }
        // What was found anywhere else for fewer letters does until there's an answer for these.
        library = library.filter { Finding.still(it.title, text) }
        missing = missing.filter { Finding.still(it.title, text) }
        aired = aired.filter { Finding.still(it.title, text) }
        earlier = earlier.filter { Finding.still(it.title, text) }
        stations = stations.filter { Finding.still(it.title, text) }
        // Two letters start half the names there are.
        val who = peopled && text.length > 2
        people = if (who) people.filter { Finding.named(it.title, text) } else emptyList()
        sought = text
        said = null
        after = ""
        fetching.clear()
        showFound(keep = false)
        // What's on TV goes under what Silo has. So it gives Silo a moment, rather than be there first and pushed down the screen.
        var ready = false
        val held = ArrayList<() -> Unit>()
        fun put(what: () -> Unit) { if (ready) { what(); showFound(keep = true) } else held += what }
        fun go() { ready = true; held.forEach { it() }; held.clear(); showFound(keep = true) }
        Hub.main.postDelayed({ if (still() && !ready) go() }, MOMENT_MS)
        if (asks) sing(text, shelved, still)
        if (who) Hub.silo.people(text) { found -> if (still()) put { people = found.orEmpty() } }
        Hub.live.find(text, still) { found ->
            put {
                stations = Finding.here(text, found.channels)
                aired = found.coming
                found.past?.let { earlier = it }
            }
        }
        Hub.silo.find(text, still) { found ->
            if (!still()) return@find
            said = found != null
            if (found != null) { library = found.cards; after = found.next }
            go()
            if (Hub.wishes.on) Hub.main.postDelayed(further, if (text.length < 3) 1_200 else 400)
        }
    }

    /**
     * Music has its rows from the start, so none of it waits for Silo and it moves nothing when it comes. What's in their libraries is there almost at once, and songs,
     * artists and albums soon after. Playlists can take Spotify seconds, and only so many people may ask it for them at once: that's left until the typing has stopped.
     */
    private fun sing(text: String, shelved: List<Tune>, still: () -> Boolean) {
        fun heard(what: () -> Unit) { if (!still()) return; what(); arrange(text, afresh = false); showFound(keep = true) }
        fun over(found: List<Tune>?, wrong: String?) = if (found == null) wrong ?: MusicLink.NOBODY else ""
        Hub.music.theirs(text, still) { found -> heard { theirs = (shelved + found).distinctBy { it.uri } } }
        Hub.music.find(text, Tune.SONGS, still) { found, wrong -> heard { if (found != null) tunes = found; singing = over(found, wrong) } }
        Hub.main.postDelayed({
            if (still()) Hub.music.find(text, Tune.LISTS, still) { found, wrong -> heard { if (found != null) mixes = found; listing = over(found, wrong) } }
        }, LISTS_MS)
    }

    /** Lays out what there is of music. Once somebody is going along it, what's there stays where it is. */
    private fun arrange(text: String, afresh: Boolean) {
        val going = !afresh && !browse.typing
        records = MUSIC.associate { (name, kind) -> name to Tune.row(text, listOf(kind), theirs, if (kind in Tune.LISTS) mixes else tunes, if (going) records[name].orEmpty() else emptyList()) }
    }
    private fun music() = MUSIC.map { (name, _) -> name to records[name].orEmpty().map(Hub.music::card) }

    private fun unsung() { theirs = emptyList(); tunes = emptyList(); mixes = emptyList(); records = emptyMap(); singing = null; listing = null }

    /** Whether people can be looked for. A child's collections aren't pages of their own, and what somebody is in would be one. */
    private val peopled get() = !Hub.silo.young && Hub.silo.can("people")
    private var people = emptyList<Card>()
    /** What all of this was found for. */
    private var sought = ""
    /** What's on this TV: channels, apps and games. */
    private var here = emptyList<Card>()
    /** What Silo has. */
    private var library = emptyList<Card>()
    private var missing = emptyList<Wanted>()
    private var aired = emptyList<LiveCards.Found>()
    /** What was on in the last few days, and any channel that isn't among the cards. */
    private var earlier = emptyList<LiveCards.Found>()
    private var stations = emptyList<Card>()
    /** Music that's in their own libraries, then what else there is of songs, artists and albums, and of playlists. */
    private var theirs = emptyList<Tune>()
    private var tunes = emptyList<Tune>()
    private var mixes = emptyList<Tune>()
    /** The rows of it, by name. */
    private var records = emptyMap<String, List<Tune>>()
    /** How the looking went for songs, artists and albums, and for playlists: nothing if it went well, or else why it didn't. It's [SEEKING] until then, and null when there's nobody to ask. */
    private var singing: String? = null
    private var listing: String? = null
    /** Where Silo's next lot of films starts, if it has more. */
    private var after = ""
    /** The rows that more has been asked for, by what's asked. */
    private val fetching = HashSet<String>()
    /** Whether Silo could say what it has. Null until it has done one or the other. */
    private var said: Boolean? = null

    /** Channels, apps and games, a row for each. */
    private fun local() = listOf("Channels" to (here.filter { it.kind == CardKind.CHANNEL } + stations).distinctBy { it.id }, "Apps" to here.filter { it.kind != CardKind.CHANNEL && it.kind != CardKind.GAME }, "Games" to here.filter { it.kind == CardKind.GAME })

    /**
     * What Silo has comes first, and it has its place while it's being looked for. Then what's on this TV, music, what's on and what could be asked for. Silo finds a film by
     * who's in it too, so looking for somebody finds a screenful of those. With nothing really called that, it's the person they meant, and they come first. Otherwise they're after it all.
     */
    private fun showFound(keep: Boolean) {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val seeking = setOfNotNull(singing, listing).any { it == SEEKING }
        val (called, others) = Hub.leaving.mark(library).partition { people.isEmpty() || it.kind != CardKind.TITLE || Finding.named(it.title, sought) }
        val who = listOf("People" to people, ALSO to others)
        val meant = said != null && called.isEmpty()
        val rows = listOf(Browse.FILMS to called) + (if (meant) who else emptyList()) + local().map { (name, all) -> name to Hub.leaving.mark(all) } + music() +
            listOf("On TV" to aired.filter { it.stop > now }.map { it.card(now, zone) }, "Watch again" to earlier.map { it.card(now, zone) }) + (if (meant) emptyList() else who) + listOf("Not in your library" to Hub.wishes.cards(missing))
        val longer = rows.filter { (name, all) -> more(name) || all.size >= Finding.LOTS }.mapTo(HashSet()) { it.first }
        val n = rows.sumOf { it.second.size } - missing.size
        val much = if (n == 0) "" else if (n == 1) "1 result" else "$n${if (longer.isEmpty()) "" else "+"} results"
        val more = if (singing == SEEKING) "Still searching for music\u2026" else if (listing == SEEKING) "Still searching for playlists\u2026" else ""
        // Once for both, when it's the same thing that's wrong.
        val quiet = if (Hub.MUSIC in Hub.gone) "" else if (singing == null) Hub.music.note.ifEmpty { MusicLink.NOBODY } else listOfNotNull(singing, listing).filter { it != SEEKING }.distinct().filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
        val note = if (said == null) "Searching\u2026" else listOf(much.ifEmpty { if (said == true && more.isEmpty()) "Nothing called \u201c${browse.text.trim()}\u201d" else "" }, more, quiet, if (said == false) SILENT else "").filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
        browse.found(rows, note, keep, waiting = listOfNotNull(Browse.FILMS.takeIf { said == null }).toSet() + MUSIC.filter { (_, kind) -> kind != "radio" && (if (kind in Tune.LISTS) listing else singing) == SEEKING }.map { it.first }, longer = longer, busy = said == null || seeking)
    }

    /** Whether there's more of that row than there is here. */
    private fun more(name: String): Boolean {
        if (name == Browse.FILMS || name == ALSO) return after.isNotEmpty() && library.size < ENOUGH
        // It was asked for so many of each, and if that's how many came it has more.
        val kind = MUSIC.firstOrNull { it.first == name }?.second ?: return false
        return name !in fetching && (if (kind in Tune.LISTS) mixes else tunes).count { it.kind == kind } >= MusicLink.FOUND
    }

    /** They're nearly at the end of a row, so what comes after it is fetched. Whatever is there stays where it is. */
    private fun onward(name: String) {
        if (browse.kind == Browse.Kind.COLLECTION) return deeper()
        if (!finding || !more(name)) return
        val mine = asked
        val still = { mine == asked && (browse.open || browse.aside) }
        if (name == Browse.FILMS || name == ALSO) {
            if (!fetching.add(after)) return
            Hub.silo.find(sought, still, after) { found ->
                if (!still()) return@find
                // It can be asked again, by going along again.
                if (found == null) { fetching.remove(after); return@find }
                library = (library + found.cards).distinctBy { it.id }
                after = found.next
                showFound(keep = true)
            }
            return
        }
        val kind = MUSIC.first { it.first == name }.second
        fetching += name
        Hub.music.find(sought, listOf(kind), still, MusicLink.ALL) { found, _ ->
            if (!still()) return@find
            if (found == null) fetching -= name
            else if (kind in Tune.LISTS) mixes = (mixes + found).distinctBy { it.uri } else tunes = (tunes + found).distinctBy { it.uri }
            arrange(sought, afresh = false)
            showFound(keep = true)
        }
    }

    /** OK on something that's to come on TV, or has been: sets a reminder for it, or plays it. False when it's some other card. */
    private fun remind(card: Card): Boolean {
        val now = System.currentTimeMillis()
        earlier.firstOrNull { it.card(now, ZoneId.systemDefault()).id == card.id }?.let { viewer.replay(it.channel, Show(it.title, it.start, it.stop)); return true }
        val f = aired.firstOrNull { it.start > now && it.card(now, ZoneId.systemDefault()).id == card.id } ?: return false
        fun mark(on: Boolean) { aired = aired.map { if (it.start == f.start && it.channel.id == f.channel.id) it.copy(bell = on) else it }; if (finding) showFound(keep = true) }
        mark(!f.bell)
        Hub.live.remind(card, f.start, !f.bell) { ok -> if (!ok) { mark(f.bell); toast.say(TRY) } }
        return true
    }

    private val finding get() = browse.open && browse.kind == Browse.Kind.SEARCH && browse.text.isNotBlank()

    /** Once the typing has stopped, what Silo hasn't got goes underneath. The library never waits for it, and nothing above it moves. */
    private val further = Runnable {
        val text = browse.text.trim()
        val mine = asked
        Hub.wishes.find(text, still = { mine == asked }) { found ->
            if (mine != asked || !browse.open || browse.kind != Browse.Kind.SEARCH) return@find
            missing = found
            showFound(keep = true)
        }
    }

    /** One that isn't in the library: what it is first, and then whether to ask for it. */
    private fun wish(card: Card) {
        wish(Hub.wishes.of(card) ?: return, Hub.art.card(card)?.bitmap)
    }

    private fun wish(w: Wanted, small: Bitmap?) {
        page.show(w, small)
        val wide = w.backdrop.isNotEmpty()
        Wanted.picture(w.backdrop.ifEmpty { w.poster }, if (wide) Wanted.LARGE else Wanted.SMALL).takeIf { it.isNotEmpty() }?.let { url ->
            Hub.art.wide(url, if (wide) 1280 else 560, if (wide) 720 else 840) { page.picture(w.id, it) }
        }
        Hub.wishes.more(w) { full -> if (page.open && page.wish?.id == w.id) page.fill(full) }
    }

    private fun decide(what: WishPage.Does) {
        val w = page.wish ?: return
        fun over(wrong: String?, done: String) {
            if (wrong != null) return if (page.open && page.wish?.id == w.id) page.complain(wrong) else toast.say(wrong)
            if (page.wish?.id == w.id) page.close()
            toast.say(done)
            if (!browse.open || browse.kind != Browse.Kind.SEARCH) return
            missing = missing.map { m -> if (m.id == w.id) Hub.wishes.of(m.card(0)) ?: m else m }
            if (browse.text.isEmpty()) showWay() else showFound(keep = true)
        }
        when (what) {
            WishPage.Does.NOTHING -> Unit
            WishPage.Does.LEAVE -> page.close()
            WishPage.Does.ASK, WishPage.Does.ALL -> {
                val series = if (what == WishPage.Does.ASK) page.wanted else page.everything
                page.wait("Asking")
                Hub.wishes.ask(w, series) { over(it, if (Hub.wishes.of(w.card(0))?.state == "pending") "Requested. Waiting for approval." else "Requested. You'll be told when it's here.") }
            }
            WishPage.Does.UNDO -> { page.wait("Cancelling the request"); Hub.wishes.takeBack(w) { over(it, "Request cancelled") } }
        }
    }

    /** The words appear as they're said, and what they find comes up as if they'd been typed. */
    private val ears by lazy { Ears(this, object : Ears.Screen {
        override fun ready() = browse.listen("Listening")
        override fun loud(level: Float) = browse.loud(level)
        override fun words(text: String) { browse.listen(""); lookFor(text) }
        override fun over(why: String?) { browse.listen(null); if (why != null) toast.say(why) else order(browse.text) }
    }) }

    private fun deafen() { if (ears.on) { ears.hush(); browse.listen(null) } }

    /** The microphone was pressed: starts listening, or if it is already, that's all they have to say. */
    private fun speak() {
        if (ears.on) return ears.enough()
        if (!ears.can) return askTv()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return listen()
        Hub.errand = true
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE)
    }

    private fun listen() { browse.listen("One moment"); ears.listen() }

    override fun onRequestPermissionsResult(request: Int, names: Array<out String>, answers: IntArray) {
        super.onRequestPermissionsResult(request, names, answers)
        // No answer at all is Back.
        if (request != MICROPHONE || answers.isEmpty() || !browse.open || browse.kind != Browse.Kind.SEARCH) return
        if (answers[0] == PackageManager.PERMISSION_GRANTED) listen() else toast.say(Heard.DENIED)
    }

    /** Another app is listening for this screen. Only an answer from it counts as never having left. */
    private var speaking = false
    private var spokeAt = 0L

    /** For a TV that only lets its own screen listen. */
    private fun askTv() {
        speaking = true
        spokeAt = SystemClock.uptimeMillis()
        val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH).putExtra(RecognizerIntent.EXTRA_PROMPT, "What would you like to watch?")
        @Suppress("DEPRECATION") runCatching { startActivityForResult(ask, SPEECH) }.onFailure { speaking = false; toast.say("This TV can't listen") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(request, result, data)
        // Turned down before anyone could have read it means Android won't ask. The TV's own list still works.
        if (request == FRONT) return if (result == RESULT_OK) toast.say("This TV now opens on Harbour") else if (SystemClock.uptimeMillis() - askedAt < 1_200) set("other") else Unit
        if (request != SPEECH) return
        val said = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        // Gone sooner than anyone could have spoken, or thought better of it.
        if (said == null) return if (SystemClock.uptimeMillis() - spokeAt < 1_200) toast.say(Heard.BROKEN) else Unit
        if (speaking) Hub.askWho = false
        if (browse.open) { lookFor(Heard.plain(said)); order(browse.text) }
    }

    /** A child's collections open as they always have. Anybody else's are part of the library, with what there is to choose by. */
    private fun lookInside(card: Card) {
        if (!Hub.silo.young) return if (finding) { stacks.follow(Source.inside(card)); browse.aside() } else stacks.open(Source.inside(card))
        val mine = ++asked
        browse.collection(card.title, "Opening")
        within = card
        after = ""
        fetching.clear()
        Hub.silo.inside(card) { found ->
            if (mine != asked || !browse.open) return@inside
            after = found?.next.orEmpty()
            browse.show(Hub.leaving.mark(found?.cards.orEmpty()), if (found == null) SILENT else "Nothing to watch in here")
        }
    }

    /** The collection that's open, for a child. */
    private var within: Card? = null
    /** The rest of it, when they've nearly come to the end of what there is. */
    private fun deeper() {
        val card = within ?: return
        if (after.isEmpty() || !fetching.add(after)) return
        val mine = asked
        Hub.silo.inside(card, after) { found ->
            if (mine != asked || !browse.open) return@inside
            if (found == null) { fetching.remove(after); return@inside }
            after = found.next
            browse.show((browse.cards + Hub.leaving.mark(found.cards)).distinctBy { it.id }, "", keep = true)
        }
    }

    /** Back to the search that led here, just as it was. */
    private fun regain() {
        browse.again()
        stacks.leave()
        // What Silo hasn't got may have turned up while nobody was there to see it.
        if (missing.isEmpty() && Hub.wishes.on) Hub.main.post(further)
    }

    // Choosing.

    /** Where they go is up to anyone. Which there are isn't a child's to say, and Android's page about one leads to the rest of the TV. */
    private fun aboutApp(card: Card) = chooser.show("app", card.title, "", Chooser.Shape.LIST,
        listOf(Choice("move", "Move"), Choice("off", "Remove from this row"), Choice("face", "Change its picture"), Choice("choose", "Choose apps"), Choice("info", "App info")).filter { !Hub.kept || it.id in setOf("move", "choose") })

    /** The app whose picture is being chosen. */
    private var facing: Card? = null

    private fun chooseFace(app: Card) {
        facing = app
        fun tiles(found: List<String>) = listOf(Choice(Face.OWN, "Original picture", picture = { Hub.art.card(app.copy(art = Face.OWN))?.bitmap })) +
            (if (Hub.packs.all.isEmpty()) emptyList() else listOf(Choice(ALL, "All icons", "Browse or search the pack"))) +
            found.map { f -> Choice(f, Face.packed(f)?.picture.orEmpty().replace('_', ' '), picture = { Hub.art.card(app.copy(art = f))?.bitmap }) } +
            Choice(PHONE, "From your phone", "Use your own picture")
        chooser.show("face", "A picture for ${app.title}", if (Hub.packs.all.isEmpty()) "Install an icon pack for more" else "", Chooser.Shape.TILES, tiles(emptyList()))
        if (Hub.packs.all.isEmpty()) return
        Hub.quick.execute {
            val found = Hub.packs.faces(app)
            Hub.main.post { if (chooser.open && chooser.kind == "face" && facing === app) chooser.fill(tiles(found)) }
        }
    }

    private fun wear(face: String, app: Card? = facing) {
        // Going with the pack, or with its own picture if there isn't one, is the usual way of things.
        Hub.apps.wear((app ?: return).id, if (face == Face.OWN && Hub.apps.pack.isEmpty()) null else face)
        takeData(now = true)
    }

    /** The pack's icons with [typed] in their names, or as many as anyone would look through. */
    private fun icons(typed: String) {
        val app = facing ?: return
        val mine = ++asked
        Hub.quick.execute {
            val (found, all) = Hub.packs.every(typed, MANY)
            val names = Hub.packs.all.associate { it.id to it.label }
            val cards = found.map { f -> checkNotNull(Face.packed(f)).let { p -> p.picture.replace('_', ' ').trim().let { called -> app.copy(id = f, title = called, big = called, meta = names[p.pack].orEmpty(), hint = "[OK] Use", art = f) } } }
            Hub.main.post {
                if (mine != asked || !browse.open || browse.kind != Browse.Kind.ICONS) return@post
                browse.show(cards, if (cards.isEmpty()) "No icon called \u201c$typed\u201d" else if (all > cards.size) "First ${cards.size} of $all. Type a name." else if (all == 1) "1 icon" else "$all icons")
            }
        }
    }

    private fun ticks() = everyApp.map { a -> Choice(a.id, a.title, on = Hub.apps.shows(a), picture = { Hub.art.card(a)?.bitmap }) }
    /** Kept in one order while the list is open, so ticking an app doesn't move it. */
    private var everyApp = emptyList<Card>()

    private fun chooseApps() {
        everyApp = Hub.apps.everything()
        if (everyApp.isEmpty()) return toast.say("Finding your apps")
        val whose = Hub.silo.profile?.name?.takeIf { Hub.silo.profiles.size > 1 }
        chooser.show("apps", "Choose apps", (if (whose == null) "" else "For $whose   ") + "[OK] Add or remove   [Back] Done", Chooser.Shape.TILES, ticks())
    }

    private fun picked() {
        val choice = chooser.picked ?: return
        if (viewer.chose(chooser.kind, choice.id) || tuning.chose(chooser.kind, choice) || gaming.chose(chooser.kind, choice) || hearing.chose(chooser.kind, choice) || placing.chose(chooser.kind, choice)) return
        when (chooser.kind) {
            "grown" -> { pin = ""; chooser.askPin(choice) }
            "who" -> {
                val same = choice.id == Hub.silo.profile?.id
                allowed = null
                if (choice.who?.pin == true && (!same || Hub.silo.locked)) { pin = ""; return chooser.askPin(choice) }
                if (!same) Hub.silo.choose(choice.id)
                welcome()
            }
            "pin" -> digit(choice.id)
            "settings" -> set(choice.id)
            "idle" -> setIdle(choice.id)
            "game" -> {
                chooser.close()
                takeData(now = true)
                val card = game ?: return
                when (choice.id) { "play" -> open(card); "close" -> closeGame(card); "more" -> details.open(card); "looks" -> games() }
            }
            "face" -> {
                val app = facing ?: return
                chooser.close()
                when (choice.id) { PHONE -> setUp(); ALL -> { browse.icons(); icons("") }; else -> wear(choice.id, app) }
            }
            "title" -> {
                chooser.close()
                if (' ' in choice.id) details.does(choice.id) else about?.let { if (choice.id == "seen" && it.silo?.type == "series") sure(it) else act(choice.id, it) }
            }
            "tune" -> { chooser.close(); about?.let { heardOf(choice.id, it) } }
            "line" -> { chooser.close(); lined?.let { (s, one) -> lineUp(choice.id, s, one) } }
            "whose" -> { chooser.close(); record.from(choice.id) }
            "recent" -> { chooser.close(); recent = if (choice.id == "all") emptyList() else recent - unlooked; showWay() }
            "forget" -> { chooser.close(); if (choice.id == "yes") about?.let { act("forgotten", it.copy(position = 0.0, progress = -1f)) } }
            "sure" -> { chooser.close(); if (choice.id == "seen") about?.let { act(choice.id, it) } }
            Details.PART -> { chooser.close(); details.does(choice.id) }
            Details.SEASONS -> { chooser.close(); details.turn(choice.id) }
            "later" -> if (choice.id == "more") tuned?.let(viewer::about) else tune(choice.id)
            "tag" -> if (choice.id == "way") { ways = ways.drop(1) + ways.first(); chooser.update(cardChoices()) } else { chooser.close(); takeData(now = true) }
            "collection" -> { chooser.close(); takeData(now = true); about?.let { if (choice.id == "mix") shuffleAll(Library.mix(Source.inside(it))) else if (stacks.open) stacks.enter(it) else open(it) } }
            "mixes" -> { chooser.close(); takeData(now = true); shuffled(choice.label, Mix("library", choice.id)) }
            "leaving" -> { keep(choice.id, choice.label, choice.on == false, quietly = true); ticked() }
            "apps" -> {
                Hub.apps.show(everyApp.first { it.id == choice.id }, choice.on == false)
                chooser.update(ticks())
                takeData(now = true)
            }
            "app" -> {
                chooser.close()
                val card = row()?.cards?.getOrNull(nav.card) ?: return
                when (choice.id) {
                    "move" -> { moving = true; draw() }
                    "off" -> { Hub.apps.show(card, false); takeData(now = true); toast.say("${card.title} removed") }
                    "choose" -> { takeData(); grown(::chooseApps) }
                    "face" -> { takeData(); chooseFace(card) }
                    "info" -> ComponentName.unflattenFromString(card.target)?.packageName?.let { name ->
                        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$name"))) }
                    }
                }
            }
        }
    }

    // What's on a channel later, and reminders for it.

    private var tuned: Card? = null
    private var laters = emptyList<LiveCards.Later>()

    private fun later(card: Card) {
        tuned = card
        laters = Hub.live.known(card)
        chooser.show("later", card.big.ifEmpty { card.title }, LATER, Chooser.Shape.LIST, listings(), if (laters.size > 1) 1 else 0, room = MOST_LATER)
        Hub.live.later(card) { found ->
            if (!chooser.open || chooser.kind != "later" || tuned !== card) return@later
            if (found != null) laters = found.take(MOST_LATER)
            chooser.fill(listings(), if (found == null) "That didn\u2019t work. Try again." else if (found.isEmpty()) "No guide for this channel" else LATER)
        }
    }

    private fun listings(): List<Choice> {
        val now = System.currentTimeMillis()
        return laters.map { p -> if (p.start <= now) Choice(p.start.toString(), p.title, "until ${time.format(Date(p.stop))}", lead = "Now") else Choice(p.start.toString(), p.title, on = p.bell, lead = time.format(Date(p.start))) }
            .ifEmpty { listOf(Choice("now", "Watch it now")) } + listOfNotNull(if (Hub.live.here) Choice("more", "More about this channel") else null)
    }

    /** OK on what's on now tunes in. On anything later it sets a reminder, or takes it off, and the list stays. */
    private fun tune(id: String) {
        val card = tuned ?: return
        val p = laters.firstOrNull { it.start.toString() == id }
        if (p == null || p.start <= System.currentTimeMillis()) { chooser.close(); takeData(now = true); return open(card) }
        fun mark(on: Boolean) {
            laters = laters.map { if (it.start == p.start) it.copy(bell = on) else it }
            if (chooser.open && chooser.kind == "later" && tuned === card) chooser.update(listings())
        }
        mark(!p.bell)
        Hub.live.remind(card, p.start, !p.bell) { ok ->
            if (!ok) { mark(p.bell); toast.say(TRY) }
            // The same programme may be among what was searched for.
            aired = Hub.live.belled(aired)
            if (finding && aired.isNotEmpty()) showFound(keep = true)
        }
    }

    /** OK on a card. A film or a show says more about itself first, and anything else just does what it does. */
    private fun look(card: Card) = when {
        card.kind == CardKind.TITLE && card.silo != null && !Hub.silo.locked -> details.open(card)
        // A game that can be played is, from the home screen. Among all of them it says what it is first.
        card.kind == CardKind.GAME && (stacks.open || GameCards.id(card) == null || Hub.games.taken(card)) -> details.open(card)
        else -> open(card)
    }

    private val looking = object : Details.Home {
        override fun play(card: Card, fresh: Boolean, file: String) = open(card, fresh, file)
        override fun behind(card: Card) = director.kept(card) to director.behind(card).second
        override fun wish(w: Wanted) { wish(Hub.wishes.note(w), null) }
        override fun tube(card: Card, names: List<String>) = trailer(card, names)
        override fun choose(kind: String, title: String, hint: String, choices: List<Choice>, start: Int) = chooser.show(kind, title, hint, Chooser.Shape.LIST, choices, start)
        override fun shuffle(card: Card, mix: Mix) = open(card.copy(meta = ""), mix = mix)
        override fun held(card: Card) = this@HomeActivity.more(card)
        override fun say(what: String) = toast.say(what)
        override fun game(what: String, card: Card) { if (what == "close") closeGame(card) else games() }
        override fun changed(card: Card) { Hub.leaving.mark(listOf(card)).first().let { browse.swap(it); stacks.swap(it) }; stacks.listed(); Hub.leaving.marked(card) }
        override fun keep(card: Card) = this@HomeActivity.keep(card)
        override fun forget(card: Card) = this@HomeActivity.forget(card)

        override fun seldom(card: Card?, whole: Card) = dots(card, whole).isNotEmpty()

        override fun more(card: Card?, whole: Card, first: List<Choice>) {
            val all = first + dots(card, whole)
            // It has come off Carry on since, and that was all there was.
            if (all.isEmpty()) return details.marked()
            about = card ?: whole
            leaving = carried(whole)
            chooser.show("title", whole.title, "", Chooser.Shape.LIST, all)
        }

        /** Why [whole] is on Carry on, if it can be taken off. That's as it is now: what was pressed to get here may have been watched since. */
        private fun carried(whole: Card): SiloFacts? {
            val from = Hub.carry.asSequence().flatMap { it.cards }.mapNotNull { it.silo }.firstOrNull { it.id == whole.silo?.id || it.series.isNotEmpty() && it.series == whole.silo?.id }
            return from?.takeIf { it.from == "next_up" && it.series.isNotEmpty() || it.from == "in_progress" && it.stamp.isNotEmpty() }
        }

        /** What's behind the three dots. The ones on the page itself aren't said again. A child has only the last. */
        private fun dots(card: Card?, whole: Card): List<Choice> {
            val from = carried(whole)
            return listOfNotNull(
                if (Hub.tags.able && Hub.silo.profile?.child != true) Choice("tag", "Put it on a card") else null,
                if (from != null) Choice("drop", "Remove from Carry on") else null)
        }
    }
    /** Why it's on Carry on, if it can be taken off. */
    private var leaving: SiloFacts? = null

    /** What's in the list for a title: whatever is seldom wanted, or everything it can do for one that's leaving. */
    private var about: Card? = null

    private fun aboutTitle(card: Card) {
        val f = card.silo?.takeIf { it.type in PLAIN && !Hub.silo.locked } ?: return look(card)
        // There's nothing on a child's list for a film that its page doesn't have.
        val child = Hub.silo.young
        if (child && f.type == "movie") return look(card)
        about = card
        leaving = f
        val show = f.type == "series" || f.type == "season"
        val going = card.leaves.takeIf { !child }
        val all = listOfNotNull(
            Choice("play", if (card.position > 0) "Resume" else if (show) "Play the next episode" else "Play"),
            if (going == null) null else Choice("keep", if (going.kept) "Don't keep it" else if (f.type == "movie") "Keep it" else "Keep this show", going.note),
            if (card.position > 0) Choice("start", "From the start") else null,
            if (f.type == "movie" || !show && f.series.isEmpty()) null else Choice("mix", "Shuffle"),
            if (child) null else Choice("seen", "Mark ${if (f.type == "episode" && f.episode >= 0) "episode ${f.episode} " else ""}as ${if (f.seen) "not watched" else "watched"}"),
            if (!child && (f.type == "movie" || f.type == "series")) Choice("want", if (f.listed) "Remove from your watchlist" else "Add to your watchlist") else null,
            if (!child && (f.type == "movie" || f.type == "series")) Choice("love", if (f.loved) "Remove from your favourites" else "Add to your favourites") else null,
            if (!child && (f.type == "movie" || f.type == "series") && Hub.silo.can("not-interested")) Choice("spurn", if (f.unwanted) "Interested after all" else "Not interested") else null,
            if (Hub.tags.able && !child) Choice("tag", "Put it on a card") else null,
            // What they've only begun is on Watched as well, and so is what they've since said they haven't seen.
            if (!child && (f.type == "movie" || f.type == "series") && (f.seen || stacks.open && !browse.open && !details.open && stacks.among == Lists.WATCHED)) Choice("forget", FORGET) else null,
            // Silo hides the whole show until you watch some of it again.
            if (f.from == "next_up" && f.series.isNotEmpty() || f.from == "in_progress" && f.stamp.isNotEmpty()) Choice("drop", "Remove from Carry on") else null)
        // Something that's leaving is held to keep it, so that's where it starts.
        chooser.show("title", card.title, card.meta, Chooser.Shape.LIST, all, all.indexOfFirst { it.id == "keep" }.coerceAtLeast(0))
    }

    /** There's no undoing it, so they're asked, and the highlight starts on leaving it alone. */
    private fun forget(card: Card) {
        val f = card.silo ?: return
        about = card
        chooser.show("forget", "Remove ${card.title}?", if (f.type == "movie") "Silo forgets you\u2019ve watched it. You can\u2019t undo this." else "Silo forgets every episode you\u2019ve watched. You can\u2019t undo this.",
            Chooser.Shape.LIST, listOf(Choice("yes", FORGET), Choice("no", "Leave it")), 1)
    }

    // What's leaving: see [Leaving].

    private fun keep(card: Card) { Hub.leaving.of(card)?.let { l -> keep(l.id, l.title, !l.kept, quietly = false) } }

    /** Shown as done at once, and put back if Scryer didn't agree. [quietly] where the tick says it all. */
    private fun keep(id: String, title: String, on: Boolean, quietly: Boolean) {
        val leaves = Hub.leaving.of(id)?.let(Hub.leaving::leaves)
        Hub.leaving.keep(id, on) { ok ->
            if (!ok) toast.say("Scryer didn't answer. $title ${if (on) "isn't kept yet" else "is still kept"}.")
            else if (!quietly) toast.say(if (on) "$title will be kept" else if (leaves == null || Hub.leaving.undated(id)) "$title isn't kept any more." else "$title ${leaves.copy(kept = false).fate}.")
            details.marked()
            ticked()
        }
        details.marked()
        takeData(now = true)
    }

    /** Kept in one order while they're gone through, and none of them goes from under the highlight. */
    private var leavers = emptyList<Leaver>()

    /** All that's leaving, to tick the ones to keep. */
    private fun goThrough() {
        leavers = Hub.leaving.going()
        if (leavers.isEmpty()) return toast.say("Nothing is leaving")
        chooser.show("leaving", "Leaving soon", Leaving.tally(leavers.map(Hub.leaving::leaves)), Chooser.Shape.TILES, choosing())
    }

    private fun choosing() = leavers.map { l ->
        val card = Hub.leaving.card(l)
        val leaves = Hub.leaving.leaves(l)
        Choice(l.id, l.title, on = l.kept, picture = { Hub.art.card(card)?.bitmap }, pill = leaves.pill, says = leaves.fate, named = { Hub.art.card(card)?.named != false })
    }

    /** They've changed: something was pressed, or Scryer has said something new. */
    private fun ticked() {
        if (!chooser.open || chooser.kind != "leaving") return
        leavers = leavers.map { Hub.leaving.of(it.id) ?: it }
        chooser.update(choosing(), Leaving.tally(leavers.map(Hub.leaving::leaves)))
    }

    /** All of a show, from its card. That's asked about first, as it is on its page. */
    private fun sure(card: Card) = chooser.show("sure", card.title, Details.LOST, Chooser.Shape.LIST, Details.sure("seen", card.silo?.seen != true))

    private fun act(what: String, card: Card) {
        val f = card.silo ?: return
        fun said(yes: String, next: SiloFacts?): (Boolean) -> Unit = { ok ->
            toast.say(if (ok) yes else "Silo didn't answer")
            if (ok && next != null) { browse.swap(card.copy(silo = next)); stacks.swap(card.copy(silo = next)); stacks.listed(); Hub.leaving.marked(card.copy(silo = next)) }
            if (ok) details.again()
        }
        when (what) {
            "play" -> open(card)
            "start" -> open(card.copy(position = 0.0), fresh = true)
            "mix" -> open(card.copy(meta = ""), mix = if (f.type == "season") Mix("season", f.id) else Mix("series", f.series.ifEmpty { f.id }))
            "tag" -> putOnCard(card)
            "forget" -> forget(card)
            "forgotten" -> Hub.silo.forget(card, said("Removed from Watched", f.copy(seen = false)))
            "keep" -> keep(card)
            "want" -> Hub.silo.want(card, !f.listed, said(if (f.listed) "Removed from your watchlist" else "Added to your watchlist", f.copy(listed = !f.listed)))
            "love" -> Hub.silo.love(card, !f.loved, said(if (f.loved) "Removed from your favourites" else "Added to your favourites", f.copy(loved = !f.loved)))
            "spurn" -> Hub.silo.spurn(card, !f.unwanted, said(if (f.unwanted) "Back among what Silo suggests" else "Silo will suggest less like it", f.copy(unwanted = !f.unwanted)))
            "seen" -> Hub.silo.seen(card, !f.seen, said(if (f.seen) "Marked as not watched" else "Marked as watched", f.copy(seen = !f.seen)))
            "drop" -> { Hub.silo.drop(leaving?.let { card.copy(id = "silo:${it.id}", silo = it) } ?: card, said("Removed from Carry on", null)); takeData(now = true) }
        }
    }

    // Putting something on a card for the reader.

    /** What each tap of the card would play, the likeliest first. */
    private var ways = emptyList<Pair<String, Tag>>()

    private fun putOnCard(card: Card) {
        val f = card.silo ?: return
        // An episode is how a show turns up on Carry on, so it's probably the show they mean.
        val show = if (f.type == "episode") f.series else if (f.type == "movie") "" else f.id
        val kind = if (f.type == "season") "season" else "series"
        // What's here describes the episode, so the show is looked up.
        val known = card.takeIf { f.type != "episode" }
        ways = listOfNotNull(
            if (show.isEmpty()) null else "Any episode" to Tag("", show, kind, card = known),
            if (show.isEmpty()) null else "The next episode" to Tag("", show, kind, next = true, card = known),
            if (f.type == "movie" || f.type == "episode") "Just this" to Tag("", f.id, f.type, card = card) else null)
        chooser.show("tag", "Tap the card on the reader", "${card.title} goes on it", Chooser.Shape.LIST, cardChoices(), if (ways.size > 1) 1 else 0)
        Hub.tags.waiting = { id, by ->
            if (!chooser.open || chooser.kind != "tag") false else {
                val had = Hub.tags.put(ways.first().second.copy(id = id), by)
                chooser.close()
                takeData(now = true)
                val was = had?.takeIf { it.plays != ways.first().second.plays }?.card?.title.orEmpty()
                toast.say("${card.title} is on that card now" + if (was.isEmpty()) "" else ", instead of $was")
                true
            }
        }
    }

    private fun cardChoices() = listOfNotNull(if (ways.size > 1) Choice("way", "Each tap plays", ways.first().first) else null, Choice("stop", "Not now"))

    /** Moves the held app one place, or a whole line where there are lines of them, taking the highlight with it. */
    private fun shift(dir: Dir) {
        val row = row() ?: return
        val from = nav.card
        val to = from + when (dir) { Dir.LEFT -> -1; Dir.RIGHT -> 1; Dir.UP -> -nav.fold; Dir.DOWN -> nav.fold }
        if (to == from) return
        // The last card opens the list, and stays last.
        if (row.cards.getOrNull(to)?.kind != CardKind.APP) return
        val next = row.copy(cards = row.cards.toMutableList().also { it.add(to, it.removeAt(from)) })
        shown[Hub.APPS] = shown[Hub.APPS].map { if (it.id == next.id) next else it }
        // Row and all, or going left from the start of a line would be going to the list beside it.
        nav.setRows(Hub.APPS, shown[Hub.APPS], follow = false)
        nav.point(next.cards[to].id)
        draw()
    }

    private fun settle() {
        moving = false
        Hub.apps.arrange(shown[Hub.APPS].flatMap { it.cards }.filter { it.kind == CardKind.APP }.map { it.id })
        takeData(now = true)
    }

    /** Opens it now, whatever it is. A film plays: [fresh] from the beginning, and from [file] if they've chosen a copy. */
    private fun open(card: Card, fresh: Boolean = false, file: String = "", mix: Mix? = null, cue: Cue? = null) {
        if (card.id == Apps.CHOOSE.id) return grown(::chooseApps)
        if (card.id == Leaving.ALL) return goThrough()
        if (card.id == Library.MIX) return shuffleAll(card)
        if (card.id == Library.DOOR) return stacks.open(Wing.FILMS)
        if (card.id == Library.SHELVES) return stacks.open(Wing.COLLECTIONS)
        if (card.id.startsWith(Library.MORE)) return stacks.open(Source.row(card.target, row()?.title.orEmpty()))
        if (card.kind == CardKind.COLLECTION) return lookInside(card)
        if (card.id == GameCards.PC) return games()
        if (card.id == GameCards.ALL || card.id == GameCards.READY) return stacks.open(Source.games(ready = card.id == GameCards.READY))
        if (card.id.startsWith(GameCards.IN)) return stacks.open(Source.games(ready = false, inside = card.target))
        if (card.kind == CardKind.WISH) return wish(card)
        if (card.kind == CardKind.MUSIC) return listenTo(card)
        if (Hub.live.here && (card.kind == CardKind.CHANNEL || card.id == LAST)) if (card.id == LAST) return lastWatched() else return watch(card)
        if (Hub.live.here) (LiveCards.list(card) ?: "".takeIf { card.id == LiveCards.GUIDE })?.let { return guide(it.ifEmpty { null }) }
        if (Hub.live.here && (card.kind == CardKind.MATCH || card.id == MatchCards.ALL)) return football(MatchCards.match(card))
        if (card.id == LiveCards.SETUP) return if (Hub.kept && Hub.silo.profile?.child == true) toast.say("Ask a grown-up to set this up") else grown { setUp(SetupActivity.LIVE) }
        if (card.kind == CardKind.CHANNEL || card.kind == CardKind.MATCH || card.kind == CardKind.LINK) return toast.say(Hub.live.why)
        // Whoever it is has a PIN, and hasn't entered it. That comes first.
        if (card.kind == CardKind.TITLE && Hub.silo.locked) return whosWatching()
        // Free the decoder first: whatever is about to open wants it.
        viewer.end()
        director.stop()
        Hub.music.make(card.title)
        val ok = runCatching {
            when (card.kind) {
                CardKind.TITLE -> film(card, checkNotNull(Hub.silo.profile), fresh, file, mix, cue)
                CardKind.GAME -> play(card)
                CardKind.INPUT -> { startActivity(Inputs.open(card)); Hub.music.giveWay(card.title) }
                CardKind.COLLECTION, CardKind.WISH, CardKind.CHANNEL, CardKind.MATCH, CardKind.LINK, CardKind.MUSIC -> Unit
                CardKind.APP -> {
                    Hub.apps.used(card)
                    startActivity(Intent(Intent.ACTION_MAIN).setComponent(ComponentName.unflattenFromString(card.target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
                }
            }
        }.isSuccess
        if (!ok) { toast.say("${card.title} wouldn't open"); director.start() } else if (card.kind == CardKind.TITLE) playing = card
    }

    /** Any of a collection, or of a whole library, and then the others. With more than one library of the kind, they say which. */
    private fun shuffleAll(card: Card) {
        val (kind, id) = card.target.split(':', limit = 2)
        if (kind != "library") return shuffled(card.title, Mix(kind, id))
        val where = stacks.open
        Hub.silo.libraries(Wing.valueOf(id)) { all ->
            when {
                // They've gone somewhere else since.
                stacks.open != where || details.open || chooser.open -> Unit
                all == null -> toast.say(SILENT)
                all.isEmpty() -> toast.say("Nothing to shuffle")
                all.size == 1 -> shuffled(card.title, Mix("library", all[0].first))
                else -> chooser.show("mixes", "Shuffle", "Which library?", Chooser.Shape.LIST, all.map { (l, name) -> Choice(l, name) })
            }
        }
    }
    private fun shuffled(title: String, mix: Mix) = open(Card("mix:${mix.id}", CardKind.TITLE, title, "Silo"), mix = mix)

    /** Holding OK on a collection. */
    private fun aboutCollection(card: Card) {
        if (Hub.silo.locked || !Hub.silo.can("shuffle ${Source.inside(card).mix}")) return if (stacks.open && !browse.open) stacks.enter(card) else open(card)
        about = card
        chooser.show("collection", card.title, card.meta, Chooser.Shape.LIST, listOf(Choice("open", "Open"), Choice("mix", "Shuffle")), 1)
    }

    /** Sent here from Silo's app on a phone that's signed in as whoever this is for. */
    private fun phoned(card: Card, cue: Cue): Boolean {
        if (isFinishing || Hub.silo.locked) return false
        if (resting) setResting(false)
        Hub.askWho = false; lingered = false
        allowed = null
        closeAll()
        if (moving) settle()
        if (dock.up) lower()
        open(card, cue = cue)
        return playing === card
    }

    /** The remote's own button for it, wherever you are. Not past somebody's PIN: who's watching comes first, and it says so if that's what's being asked. */
    private fun guide(list: String? = null) {
        if (Hub.askWho) return
        if (asking) return toast.say(if (chooser.kind == "pin") "Enter the PIN first" else "Choose who\u2019s watching first")
        if (Hub.silo.locked) return whosWatching()
        if (Hub.LIVE in Hub.gone) return toast.say(NO_LIVE)
        if (moving) settle()
        if (!Hub.live.here) return if (Hub.live.own.stage == Stage.EMPTY && !Hub.kept) tuning.open() else toast.say(Hub.live.why)
        clearWay()
        viewer.open(list)
    }

    /** The football, at the match called [id] if there is one. */
    private fun football(id: String? = null) { if (Hub.silo.young) return toast.say("No sport on this profile"); clearWay(); viewer.football(id) }
    private fun clearWay() { closeAll(); if (dock.up) lower(); if (aside) setAside(false) }

    // Music.

    private val onMusic: () -> Unit = { heard() }

    /** It has changed, or how far it has got isn't what it was. */
    private fun heard() {
        val s = Hub.music.here()
        val before = tune.up
        tune.show(if (viewer.small) null else s, if (viewer.small) null else Hub.music.waiting)
        toast.low = tune.up && !song.open
        if (song.open) if (s != null) { song.take(s); scene() } else if (song.alone) setResting(true) else { speakers.close(); song.close() }
        speakers.again()
        if (speakers.open || dock.up) reader.look()
        record.again()
        rest.tune = s?.takeIf { it.on }
        stayOn()
        if (tune.up != before && !away && !viewer.guide) draw() else if (dock.up) controls()
    }

    /** Behind a song, or a record, is whoever it's by. The next one's is fetched while this one plays. */
    private fun scene() {
        val again = { if (song.open || record.open) scene() }
        val lost = ::lost
        val s = song.now?.takeIf { song.open }
        // Whatever is up stays there until this one is known.
        val at = (if (s != null) Hub.music.behind(s.song, lost, again) else record.tune?.let { Hub.music.behind(it, lost, again) }) ?: return
        val soon = if (s == null) emptyList() else listOfNotNull(Hub.music.coming(s).getOrNull(1), s.song).mapNotNull { Hub.music.soon(it, lost, again) }
        director.about(sung(at), soon.filter { it.isNotEmpty() && it != at }.distinct().map(::sung))
        if (s != null && at != gazed) { gazed = at; gaze() }
    }
    private fun sung(at: String) = if (at.isEmpty()) SONG else SONG.copy(id = "song $at", behind = at)
    private fun lost(at: String) = at.isNotEmpty() && director.lost(sung(at))

    /** The last picture there was behind a song. */
    private var gazed = ""
    /** With a song's picture there to be looked at it moves a little, and before long there's another. */
    private fun gaze(on: Boolean = song.bare) {
        director.gazing = on
        Hub.main.removeCallbacks(another)
        if (on) Hub.main.postDelayed(another, ANOTHER_MS)
    }
    private val another = Runnable {
        // The next song has one of its own, so there's none for the last few seconds.
        song.nudge()
        song.now?.takeIf { !chooser.open && (it.song.seconds == 0 || it.song.seconds - it.place() > ENDING) }?.let { if (Hub.music.turn(it.song, ::lost)) scene() }
        gaze()
    }

    /** The song that's on, with the screen to itself. */
    private fun sing(s: MusicLink.Showing) {
        if (dock.up) lower()
        if (aside) setAside(false)
        song.clock = top.time
        song.show(s)
        toast.low = false
        draw()
    }

    /** OK on some music. If it's on already that's the way to it, and if it was paused it goes on. A record opens, and a song or a station plays. */
    private fun listenTo(card: Card) {
        val t = Hub.music.tune(card) ?: return
        val s = Hub.music.isOn(card)
        if (s != null) return if (s.on || Hub.music.waiting != null) sing(s) else Hub.music.carryOn(s)
        if (t.opens) read(t) else put(MusicLink.Wish(t))
    }

    private fun read(t: Tune) {
        if (dock.up) lower()
        if (aside) setAside(false)
        record.show(t)
    }

    /**
     * Puts it on, here or in [room]. One Spotify account plays one thing at a time, so if theirs is on somewhere else they say which it's
     * to be. If two people are on this profile, the other's account comes first: it's the only answer that stops nobody's music.
     */
    private fun put(w: MusicLink.Wish, room: String? = null) {
        val c = if (room == null) Hub.music.clash(w) else null
        if (c == null) return start(w) { Hub.music.play(w, room) }
        val b = c.busy
        // "The kitchen", but never "IPhone".
        val they = if (b.inside.startsWith("the ")) b.inside.replaceFirstChar { it.uppercase() } else b.inside
        val s = if (b.many) "" else "s"
        question.ask("${c.whose} is playing ${b.where}", "One account plays one thing at a time.", listOfNotNull(
            c.other?.let { o -> Question.Answer("Play it from ${o.name}", "$they carr${if (b.many) "y" else "ies"} on") { w.by(o.user).let { mine -> record.from(o.user); start(mine) { Hub.music.play(mine) } } } },
            Question.Answer("Play ${w.title} here instead", "$they stop$s") { start(w) { Hub.music.play(w, stop = b.lead) } },
            if (b.both) Question.Answer(if (b.many) "Play it here as well" else "Play it in both rooms", "$they change$s to ${w.title}") { start(w) { Hub.music.both(c) } } else null,
            Question.Answer("Leave ${b.inside} alone", "Nothing changes") {}))
    }

    private fun start(w: MusicLink.Wish, play: () -> Unit) {
        // A channel in the corner would have to be silent, so it goes.
        if (viewer.small) viewer.leave(quietly = true)
        play()
        // On the menus there's its card. Over a page of results, or a record's own, there's nothing to say it has begun, so it's shown.
        if ((browse.open || record.open) && Hub.music.asked?.let { it.wish.title == w.title && it.room == null } == true) Hub.music.here()?.let(::sing)
    }

    /** Whose account to play from, and what each is doing. */
    private fun whose(t: Tune) {
        val all = Hub.music.picks(t)
        chooser.show("whose", "Play from", t.title, Chooser.Shape.LIST, all.map { Choice(it.user, it.name, it.doing) }, all.indexOfFirst { it.user == Hub.music.pick(t)?.user }.coerceAtLeast(0))
    }

    /** Holding OK on some. */
    private fun aboutTune(card: Card) {
        val t = Hub.music.tune(card) ?: return
        about = card
        val on = Hub.music.here()?.takeIf { !it.outside } != null
        val here = Hub.music.pick(t)
        // On its own page there's nowhere to go to, and its buttons are there already.
        val own = record.open && record.tune?.uri == t.uri
        chooser.show("tune", card.title, t.line, Chooser.Shape.LIST, listOfNotNull(
            if (t.opens && !own) Choice("open", "Open") else null,
            Choice("play", "Play"),
            if (t.opens && !t.endless) Choice("mix", "Shuffle") else null) + Hub.music.picks(t).filter { it.user != here?.user }.map { Choice(FROM + it.user, "Play from ${it.name}", it.busy?.let { b -> "Playing ${b.where}" }.orEmpty()) } + listOfNotNull(
            if (on && t.kind != "radio" && !t.endless) Choice("next", "Play it next") else null,
            if (on && t.kind != "radio" && !t.endless) Choice("end", "Add it to the end") else null,
            t.album?.takeIf { it.uri != record.tune?.uri || !record.open }?.let { Choice("album", "Go to the album", it.title) },
            t.artist?.takeIf { it.uri != record.tune?.uri || !record.open }?.let { Choice("artist", "Go to the artist", it.title) }) + radios(t))
    }

    /** Songs like [t], to play or to look at first. */
    private fun radios(t: Tune?) = if (t?.seeds != true) emptyList() else t.what.lowercase().let { listOf(Choice("radio", "Play $it radio", "Similar songs, without an end"), Choice("view", "View $it radio")) }

    /** Holding OK over the song that's on, or one that's coming. */
    private fun lineOf() {
        val s = song.now?.takeIf { !it.starting } ?: return
        val one = song.picked ?: return
        val t = one.tune
        val all = listOfNotNull(
            if (song.ahead) Choice("play", "Play it now") else null,
            if (song.ahead) Choice("soon", "Play it next") else null,
            if (song.ahead) Choice("move", "Move it") else null,
            if (song.ahead) Choice("last", "Move it to the end") else null,
            if (song.ahead) Choice("out", "Take it out") else null,
            t?.album?.let { Choice("album", "Go to the album", it.title) },
            t?.artist?.let { Choice("artist", "Go to the artist", it.title) }) + radios(t)
        if (all.isEmpty()) return
        lined = s to one
        chooser.show("line", one.title, one.by, Chooser.Shape.LIST, all)
    }
    private var lined: Pair<MusicLink.Showing, Song>? = null

    private fun lineUp(what: String, s: MusicLink.Showing, one: Song) {
        fun to(o: Tune?) { o ?: return; song.close(); read(o.copy(from = o.from.ifEmpty { one.from })) }
        when (what) {
            "play" -> Hub.music.jump(s, one)
            "soon" -> Hub.music.soon(s, one)
            "move" -> song.lift()
            "last" -> Hub.music.last(s, one)
            "out" -> Hub.music.remove(s, one)
            "album" -> to(one.tune?.album)
            "artist" -> to(one.tune?.artist)
            "radio" -> one.tune?.let { put(MusicLink.Wish(it.copy(from = it.from.ifEmpty { one.from }).radio())) }
            "view" -> to(one.tune?.radio())
        }
    }

    private fun heardOf(what: String, card: Card) {
        val t = Hub.music.tune(card) ?: return
        fun with(o: Tune?) = o?.let { read(it.copy(whose = t.whose, from = it.from.ifEmpty { t.from })) }
        when (what) {
            "open" -> read(t)
            "play" -> put(MusicLink.Wish(t))
            "mix" -> put(MusicLink.Wish(t, shuffle = true))
            "next" -> Hub.music.add(t, next = true)
            "end" -> Hub.music.add(t, next = false)
            "album" -> with(t.album)
            "artist" -> with(t.artist)
            "radio" -> put(MusicLink.Wish(t.radio()))
            "view" -> read(t.radio())
            else -> if (what.startsWith(FROM)) put(MusicLink.Wish(t).by(what.removePrefix(FROM)))
        }
    }

    /** "Play" and something, said to the search page. A film by that very name comes first, unless they said which room. */
    private fun order(said: String) {
        if (Hub.MUSIC in Hub.gone) return
        val r = Hub.music.order(said) ?: return
        val mine = asked
        fun play() = Hub.music.fetch(r) { t, room -> if (mine == asked && browse.open) { put(MusicLink.Wish(t), room); if (room != null) browse.close() } }
        if (r.where != null || !Hub.silo.ready || Hub.silo.locked) return play()
        Hub.silo.find(r.words) { found ->
            if (mine != asked || !browse.open) return@find
            found?.cards?.firstOrNull { it.kind == CardKind.TITLE && Tune.plain(it.title) == Tune.plain(r.words) }?.let(::look) ?: play()
        }
    }

    /** The TV would go to sleep in the middle of a record, as far as it knows nobody is there. */
    private fun stayOn() {
        val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (watching || rest.tune != null) window.addFlags(flag) else window.clearFlags(flag)
    }
    private var watching = false

    // Watching a channel. It plays in the same place as it did behind the menus, so all that happens is that they get out of its way.

    /** The menus are away, for a channel to have the screen. */
    private var away = false

    private fun watch(card: Card, line: List<Card> = row()?.cards.orEmpty().filter { it.kind == CardKind.CHANNEL }) { Hub.music.make(card.title); viewer.watch(card, line) }
    private fun lastWatched() {
        val last = Viewer.last() ?: return toast.say("No last channel yet")
        if (Hub.silo.profile?.child != true) return watch(last)
        // It was one of theirs when they had it on. If it isn't now, it's as if they never had.
        Hub.live.channel(LiveCards.channel(last)) { now -> if (!isFinishing && !away) (now ?: Hub.live.mine.firstOrNull())?.let { watch(it) } ?: toast.say("No last channel yet") }
    }

    private val screen = object : Viewer.Home {
        override val under get() = !away
        override fun away() {
            away = true
            for (r in arrayOf(doze, drift, rehearse)) Hub.main.removeCallbacks(r)
            if (aside) standUp()
            // Whatever was open over the menus goes with them.
            menu.animate().cancel()
            if (menu.visibility != View.VISIBLE) menu.alpha = 0f
            closeAll()
            menu.animate().alpha(0f).setStartDelay(0).setDuration(140).withEndAction { if (away) menu.visibility = View.INVISIBLE }
        }
        override fun back(card: Card?, quietly: Boolean) {
            away = false
            card?.let { nav.point(it.id) }
            menu.visibility = View.VISIBLE
            menu.animate().cancel()
            if (quietly) menu.alpha = 1f else menu.animate().alpha(1f).setStartDelay(0).setDuration(140).withEndAction(null)
            redraw()
        }
        override fun redraw() { takeData(now = true); dozeLater() }
        override fun lively(on: Boolean) { headline.silent = on; board?.live = on }
        override fun awake(on: Boolean) { watching = on; stayOn() }
        override val tempo by lazy { Tempo(window) }
        override fun say(what: String) = toast.say(what)
        override fun highlighted() = this@HomeActivity.highlighted()?.takeIf { it.kind == CardKind.CHANNEL }
        override fun choose(kind: String, title: String, hint: String, choices: List<Choice>, start: Int) {
            if (start < 0) { if (chooser.open && chooser.kind == kind) chooser.fill(choices, hint) } else chooser.show(kind, title, hint, Chooser.Shape.LIST, choices, start)
        }
        override fun chosen() { chooser.close(); if (!viewer.guide) takeData(now = true) }
    }

    /** The player takes a moment to come up, so the film's picture and name do now, just as it will have them. */
    private fun film(card: Card, who: Profile, fresh: Boolean, file: String, mix: Mix?, cue: Cue?) {
        Hub.errand = true
        val (files, ready) = director.behind(card, details.art(card))
        startActivity(Hub.silo.player.open(card, who, fresh, files, file, mix, cue))
        lower(card, who, files, ready)
    }

    /** One that's on YouTube, and plays here all the same. */
    private fun trailer(card: Card, names: List<String>) {
        // Free the decoder first, as for a film.
        viewer.end()
        director.stop()
        Hub.music.make(card.title)
        Hub.errand = true
        val (files, ready) = director.behind(card, details.art(card))
        startActivity(TrailerActivity.of(this, names, card.title, card.meta, files))
        lower(card, null, files, ready)
    }

    /** The curtain, for what's about to play. */
    private fun lower(card: Card, who: Profile?, files: List<File>, ready: Bitmap?) {
        curtain.title = card.title
        curtain.logo = Hub.art.lettering(card)
        curtain.hold = curtain.logo == null && Hub.art.coming(card)
        curtain.who = who
        curtain.face = who?.let(Hub.art::face)
        curtain.show(files, ready)
        for (v in arrayOf(menu, browse, stacks, details.page, details.bill, details.recap, chooser)) v.animate().alpha(0f).setStartDelay(0).setDuration(140)
    }

    /** A game. It takes a moment to start, and longer if the PC is asleep, so its name is up meanwhile. */
    private fun play(card: Card) {
        Hub.errand = true
        val (files, up) = if (card.behind.isNotEmpty()) director.behind(card) else listOfNotNull(Hub.games.behind(card)) to null
        val game = Hub.games.open(card, hand, files.firstOrNull(File::exists), Hub.art.lettered(card))
        Hub.games.ready { startActivity(game) }
        nav.held = card.id
        lower(card, null, files, up)
    }

    /** The PC, and how its games look. */
    private fun games() = grown { fromSettings = false; gaming.open() }
    /** Whether that was from the settings, which is then where Back goes. */
    private var fromSettings = false

    /** The game whose list is open. */
    private var game: Card? = null

    private fun aboutGame(card: Card) {
        game = card
        val on = GameCards.on(card)
        if (GameCards.id(card) == null || stacks.open) return details.open(card)
        chooser.show("game", card.title, card.meta, Chooser.Shape.LIST, listOfNotNull(Choice("play", if (on) "Resume" else "Play"), if (on) Choice("close", "Close it", "Anything not saved is lost") else null, Choice("more", "More about it"), Choice("looks", "Picture and sound")))
    }

    private fun closeGame(card: Card) = Hub.games.close { ok -> toast.say(if (ok) "${card.title} is closed" else "${Hub.games.pc?.name ?: "The PC"} didn\u2019t close it") }

    private fun uncover() {
        curtain.away()
        for (v in arrayOf(menu, browse, stacks, details.page, details.bill, details.recap, chooser)) { v.animate().cancel(); v.alpha = 1f }
        cover()
    }

    /** What has been sent off to play. */
    private var playing: Card? = null

    private fun more(card: Card) {
        if (Holding.learning && Holding.hint(card, !browse.open).isNotEmpty()) Hub.prefs.edit().putInt(HELD, Hub.prefs.getInt(HELD, 0) + 1).apply()
        mores(card)
    }
    private fun mores(card: Card) = when {
        card.kind == CardKind.TITLE -> aboutTitle(card)
        card.kind == CardKind.COLLECTION -> aboutCollection(card)
        card.kind == CardKind.APP && !browse.open -> aboutApp(card)
        card.kind == CardKind.GAME -> aboutGame(card)
        card.kind == CardKind.MUSIC -> aboutTune(card)
        card.kind == CardKind.CHANNEL && !Hub.silo.young -> later(card)
        // Theirs is the short list, with the one thing in it they'd want: making it one of their channels.
        card.kind == CardKind.CHANNEL && !Hub.silo.locked && Hub.live.here -> viewer.about(card)
        else -> open(card)
    }

    // What is on screen.

    private var news = 0

    private fun carry(rows: List<Row>) = rows.firstOrNull { it.id == Hub.CARRY_ON }

    /** Fresh rows wait for a pause in pressing, so cards never move under your thumb. */
    private fun takeData(now: Boolean = false) {
        viewer.turned()
        Hub.music.turned()
        Hub.silo.phones.listen()
        // An app in hand, or whose menu is open, stays where it is until you're done with it.
        if (moving || chooser.open && chooser.kind == "app") return
        if (!now && shownTab >= 0 && Hub.gate.quietFor() < 700) {
            Hub.main.removeCallbacks(lateData)
            Hub.main.postDelayed(lateData, 700)
            draw()
            return
        }
        // Something has been watched or marked, and whatever is open may say so.
        if (carry(Hub.shelves[Hub.LIBRARY]) != carry(shown[Hub.LIBRARY]) || news != Hub.games.news && details.page.now?.game == true) details.again()
        news = Hub.games.news
        for (tab in shown.indices) {
            val next = Hub.shelves[tab]
            if (next === shown[tab]) continue
            shown[tab] = next
            nav.setRows(tab, next)
        }
        browse.mark(Hub.leaving::mark)
        stacks.mark(Hub.leaving::mark)
        ticked()
        gaming.redraw()
        draw()
        if (!resting && !chooser.open && !Hub.askWho) { Hub.updates.news(settings = !(Hub.kept && Hub.silo.profile?.child == true))?.let(toast::say); if (!away) Hub.leaving.tell() }
        // Behind "Who's watching?" nothing is drawn, but whoever it is wants their cards when it clears. Last asked, first made.
        if (asking) row()?.let { Hub.art.ahead(it.cards) }
    }

    /** A child's screen is the same one in different clothes. Nobody gets them who has only been locked out of their own. */
    private fun dress() {
        val child = Hub.silo.profile?.child == true
        // The lettering is shared, and another copy of this screen may have changed it.
        val same = child == dressed && child == Kit.young
        Kit.dress(child)
        if (same && Kit.skin === wearing) return
        val skin = Kit.skin !== wearing
        dressed = child
        wearing = Kit.skin
        lay()
        for (layer in listOf(top, headline, tabs, rail, dock, browse, stacks, details.page, details.bill, details.recap, page, chooser, curtain, rest, toast, corner, tune, song, record, speakers)) layer.dress()
        if (skin) { for (layer in listOf(scrim, veil, question, murmur)) layer.dress(); doorstep.invalidate(); viewer.dress(); backdrop.dress() }
        director.young = child
    }

    /** The home screen of a skin that lays it out for itself. The first one's is made of the layers there have always been. */
    private var board: Board? = null
    private var plan = Plan.HARBOUR
    private val boards = HashMap<Plan, Board>()

    private fun lay() {
        val next = Kit.skin.plan
        if (next == plan) { board?.dress(); return }
        plan = next
        nav.fold(Hub.APPS, when (next) { Plan.HARBOUR -> 0; Plan.FOCUS -> FocusBoard.APPS; Plan.GALLERY -> GalleryBoard.APPS })
        nav.way = when (next) { Plan.HARBOUR -> Way.STACK; Plan.FOCUS -> Way.BAR; Plan.GALLERY -> Way.SIDE }
        board?.let { it.visibility = View.GONE; it.live = false }
        board = if (next == Plan.HARBOUR) null else boards.getOrPut(next) {
            (if (next == Plan.GALLERY) GalleryBoard(this, Hub.art) else FocusBoard(this, Hub.art)).also { menu.addView(it, 0) }
        }
        board?.apply { dress(); visibility = View.VISIBLE; live = headline.silent }
        board?.let { it.time = top.time; it.day = top.day }
        // Gone altogether, so that they aren't even looked at.
        for (v in listOf(scrim, veil, top, sleeve, cards, headline, tabs)) v.visibility = if (board == null) View.VISIBLE else View.GONE
        if (!viewer.small && !viewer.full) backdrop.tuck(board?.stage, 0, board?.stageRound ?: 0f)
        // Its pictures are another size.
        Hub.silo.freshen()
    }

    /** What a [board] is told. */
    private fun desk(rows: List<Row>, card: Card, fitted: Boolean) = Desk(Hub.TABS, Hub.gone, nav.tab, nav.focus, rows, nav.shelf, nav.card, card,
        Hub.silo.profile, Hub.house.weather, Hub.updates.ready != null, top.kept, Hub.house.room.takeIf { fitted }, Hub.chips, Hub.house.note,
        Hub.music.here().takeIf { !viewer.small }, Hub.music.waiting.takeIf { !viewer.small }, viewer.small, moving, nav.fold > 0, nav.places)

    /** What the settings say about backgrounds and being left alone. They can change from a phone while you watch. */
    private fun habits() {
        director.staged = Habits.aside > 0
        director.mode = Mode.now()
        director.follow = Habits.art.let { it == Idling.Art.ALL || it == Idling.Art.CHILD && Hub.silo.profile?.child == true }
        val next = Habits.aside to Habits.away
        if (next != timing) { timing = next; if (!resting) { if (aside && next.first == 0) setAside(false); dozeLater() } }
    }
    private var timing = Habits.aside to Habits.away
    private var dressed = false
    /** What these layers were last drawn in. */
    private var wearing = Kit.skin

    private fun draw() {
        // Nobody can see it. It's all done as the menus come back.
        if (away || viewer.guide) return viewer.arrived()
        habits()
        dress()
        val fitted = Hub.chips.isNotEmpty() || Hub.cameras.isNotEmpty() || Hub.music.house() != null
        nav.setRoom(fitted)
        // A channel there comes before music, which only then goes on in another room.
        tune.show(if (viewer.small) null else Hub.music.here(), if (viewer.small) null else Hub.music.waiting)
        toast.low = tune.up && !song.open
        nav.setCorner(viewer.small || tune.up)
        val room = if (viewer.small) Nook.HOME else null
        scrim.gap = room
        veil.gap = room
        val gone = Hub.gone
        nav.hideTabs(gone)
        val kept = Hub.kept && Hub.silo.profile?.child == true
        nav.hideTops(if (kept) setOf(TopBar.SETTINGS) else emptySet())
        top.kept = kept
        val f = nav.focus
        val rows = shown[nav.tab]
        val row = row()
        val cards = row?.cards.orEmpty()
        top.profile = Hub.silo.profile
        top.weather = Hub.house.weather
        top.news = Hub.updates.ready != null
        top.room = Hub.house.room.takeIf { fitted }
        top.look()
        corner.lit = f.zone == Zone.CORNER && viewer.small
        tune.lit = f.zone == Zone.CORNER && !viewer.small
        top.focused = if (f.zone == Zone.TOP) f.index else -1
        tabs.show(nav.tab, f.zone == Zone.TABS, gone)
        Hub.leaving.on = nav.tab == Hub.LIBRARY && row?.id == Leaving.ROW
        val same = nav.tab == shownTab
        if (board == null) rail.show(cards, row?.title.orEmpty(), nav.card, f.zone == Zone.RAIL, jump = !same || row?.id != shownRow || returning && nav.card != shownCard, from = if (same) (nav.shelf - shownShelf).sign else 0)
        // A row with a name needs room for it, so everything above moves up a little.
        val lift = if (row?.title.isNullOrEmpty()) 0f else -52f * resources.displayMetrics.widthPixels / 1920f
        if (lift != raised) { raised = lift; for (v in arrayOf(headline, tabs)) v.animate().translationY(lift).setStartDelay(0).setDuration(170).setInterpolator(EASE) }
        val card = cards.getOrNull(nav.card) ?: empty(nav.tab)
        headline.show(if (moving) card.copy(hint = "[Left][Right] Move   [OK] Done") else if (Live.on && !Kit.young) LiveCards.onAir(card) else card, told = moving || card.id == "none")
        board?.let {
            it.show(desk(rows, card, fitted), jump = returning)
            it.clear(f.zone == Zone.ROOM)
            // A channel plays where its picture is, and grows from there if it's watched.
            if (!viewer.small && !viewer.full) backdrop.tuck(it.stage, if (director.onAir) Backdrop.TUCK_MS else 0, it.stageRound)
        }
        if (song.open || record.open) scene() else director.about(card, cards.drop((nav.card - 1).coerceAtLeast(0)))
        // The neighbours' lettering and the next row's pictures, so they are there before you are.
        for (i in nav.card - 2..nav.card + 3) cards.getOrNull(i)?.let(Hub.art::lettering)
        if (board == null) for (r in intArrayOf(nav.shelf + 1, nav.shelf + 2)) rows.getOrNull(r)?.cards?.take(Rail.SHOWN)?.forEach(Hub.art::card)
        // Its lettering landed after OK was pressed.
        if (curtain.up && curtain.hold) playing?.let(Hub.art::lettering)?.let { curtain.logo = it; curtain.hold = false }
        if (chooser.open) chooser.invalidate()
        if (browse.open) browse.invalidate()
        if (details.open) { details.page.invalidate(); if (details.recap.open) details.recap.invalidate() }
        controls()
        dock.next = if (f.zone == Zone.RAIL || f.zone == Zone.TABS) below(rows.drop(nav.shelf + 1)) else ""
        if (dock.up != (f.zone == Zone.ROOM)) {
            dock.raise(!dock.up)
            val ms = if (dock.up) 130L else 200L
            // Closing, they start back once the glass is on its way and most of its words have gone.
            if (board == null) for (v in arrayOf(headline, tabs, rail)) v.animate().alpha(if (dock.up) 0f else 1f).setStartDelay(if (dock.up) 0L else 70L).setDuration(ms)
            top.animate().alpha(if (dock.up) .55f else 1f).setDuration(ms)
        }
        shownTab = nav.tab
        shownRow = row?.id.orEmpty()
        shownShelf = nav.shelf
        shownCard = nav.card
    }
    private fun controls() = dock.show(Hub.house.room, Hub.chips, Hub.cameras, Hub.house.note, Hub.music.house()).also { if (dock.up) reader.look() }

    /** The next row down by name, and how many there are after it. */
    private fun below(rows: List<Row>): String {
        val next = rows.firstOrNull()?.title.orEmpty()
        return if (next.isEmpty() || rows.size == 1) next else "$next and ${rows.size - 1} more"
    }

    /** Just back: things are where they are now, rather than on their way there. */
    private var returning = false
    private var shownCard = 0
    private var raised = 0f

    private fun empty(tab: Int): Card = when {
        tab == Hub.APPS -> Card("none", CardKind.LINK, "Finding your apps", "Apps")
        tab == Hub.GAMES -> Card("none", CardKind.LINK, "Nothing here yet", "Games")
        tab == Hub.MUSIC -> if (Hub.music.up) Card("none", CardKind.LINK, "Nothing here yet", "Music", "Playlists and albums from Music Assistant show up here") else Card("none", CardKind.LINK, "Finding your music", "Music", Hub.music.note)
        !Hub.silo.ready -> Card("none", CardKind.LINK, "Connect Silo", "Set up", "Your films and shows appear here", "[OK] Set up")
        Hub.silo.locked && tab != Hub.LIVE -> Card("none", CardKind.LINK, "${Hub.silo.profile?.name}'s rows are locked", "Silo", "", "[OK] Enter the PIN")
        else -> Card("none", CardKind.LINK, "Nothing here yet", "Silo")
    }

    private fun clock(at: Long) {
        val now = Date(at)
        top.time = time.format(now)
        top.day = day.format(now)
        board?.let { it.time = top.time; it.day = top.day }
        rest.at(now)
        song.clock = top.time
    }

    private fun dozeLater() {
        song.alone = false
        Hub.main.removeCallbacks(drift)
        sleepLater()
        if (away) return
        if (Habits.aside > 0) Hub.main.postDelayed(drift, Habits.aside * 1_000L)
        Hub.main.removeCallbacks(rehearse)
        Hub.main.postDelayed(rehearse, 700)
    }
    private fun sleepLater() {
        Hub.main.removeCallbacks(doze)
        if (!away && Habits.away > 0) Hub.main.postDelayed(doze, Habits.away * 60_000L)
    }

    /** Left alone with a song's page up and the music on, that's what they want to look at. Anything open over it goes. */
    private fun linger() {
        question.close(); chooser.close(); speakers.close()
        if (dock.up) lower()
        song.alone = true
        lingered = true
    }
    /** It has been up for as long as the screensaver would have waited, so whoever leaves it may be someone else, as with that. */
    private var lingered = false
    private fun left() {
        if (!lingered || song.open || record.open || resting || isDestroyed) return
        Hub.askWho = true
        askWho()
    }

    /**
     * A moment without a press is the time to get the home controls ready to open. That includes the rest making way for them:
     * for two frames it's a shade less than solid, which takes the graphics chip some work the first time and can't be seen.
     */
    private val rehearse = Runnable {
        if (resting || aside || moving || chooser.open || details.open || browse.open || stacks.open || musing || !dock.rehearse()) return@Runnable
        val all = listOf(headline, tabs, rail, top).filter { it.alpha == 1f }
        for (v in all) v.alpha = .99f
        rail.postOnAnimation { rail.postOnAnimation { for (v in all) if (v.alpha == .99f) v.alpha = 1f } }
    }

    /** Left alone for a few seconds, everything dims where it is, the picture too, as if the lights had gone down. It comes back quicker than it went. */
    private fun setAside(on: Boolean) {
        if (on == aside) return
        if (on && (resting || chooser.open || details.open || browse.open || stacks.open || dock.up || moving || viewer.guide || Hub.askWho || musing)) return
        // Nothing to see yet. There may be in a moment.
        if (on && board == null && !director.scenic) { Hub.main.postDelayed(drift, 5_000); return }
        aside = on
        // There's no picture behind one of these to show more of.
        board?.let { return it.dusk(on) }
        director.aside(on)
        val ms = if (on) 900L else 190L
        val how = if (on) DRIFT else EASE
        for ((v, dim) in dims) v.animate().alpha(if (on) dim else 1f).setDuration(ms).setInterpolator(how)
        veil.animate().alpha(if (on) .5f else 0f).setDuration(ms).setInterpolator(how)
    }

    /** What each layer keeps of itself: the time can still be read across the room, and the highlight found. */
    private val dims by lazy { listOf(cards to .4f, words to .42f, top to .7f, sleeve to .6f) }

    /** As it was, with nobody looking. */
    private fun standUp() {
        aside = false
        board?.dusk(false)
        for ((v, _) in dims) { v.animate().cancel(); v.alpha = 1f }
        veil.animate().cancel()
        veil.alpha = 0f
    }

    private fun setResting(on: Boolean) {
        if (on) viewer.end()
        dozeLater()
        if (on == resting) return
        resting = on
        // Left alone this long, whoever ends it may be someone else, however they do it.
        if (!on) Hub.askWho = true
        lingered = false
        if (on) { chooser.close(); page.close(); details.close(); browse.close(); stacks.close(); hushed(); if (moving) settle(); if (dock.up) lower() }
        if (!on) standUp()
        director.rest(on)
        rest.visibility = View.VISIBLE
        rest.animate().alpha(if (on) 1f else 0f).setDuration(if (on) 1_200 else 140).withEndAction { if (!resting) rest.visibility = View.INVISIBLE }
        menu.animate().alpha(if (on) 0f else 1f).setDuration(if (on) 1_200 else 140)
    }

    // Measuring, on its own thread, so the numbers cost nothing.

    @Volatile private var pressedAt = 0L
    @Volatile private var drawnAt = 0L
    /** The last press came while a channel was playing. */
    @Volatile private var overLive = false

    private fun timed(e: KeyEvent) { pressedAt = e.eventTime; drawnAt = SystemClock.uptimeMillis() }

    private inner class Frames : Window.OnFrameMetricsAvailableListener {
        private val guard = AerialGuard(1000f / 60f)
        private val liveGuard = AerialGuard(1000f / 60f)
        private var counted = 0L

        override fun onFrameMetricsAvailable(w: Window, m: FrameMetrics, dropped: Int) {
            val took = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000f
            val at = pressedAt
            val vsync = m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP) / 1_000_000
            if (at != counted && vsync >= drawnAt) {
                counted = at
                Hub.presses.add(vsync - at + took)
                if (overLive) Live.presses.add(vsync - at + took)
            }
            val busy = SystemClock.uptimeMillis() - at < 1_000
            // Leaving a channel counts as much as staying on it.
            if (liveGuard.frame(took, overLive, busy)) Hub.main.post {
                Live.on = false
                director.again()
                toast.say("Channel previews are off. They slowed the menus.")
            }
            if (guard.frame(took, backdrop.playing && !backdrop.live, busy)) {
                Hub.prefs.edit().putBoolean("bg.slow", true).apply()
                Hub.main.post { director.settleForStills() }
            }
        }
    }

    /** Several layers that move or fade together. They don't overlap, so fading them needs no drawing of its own. */
    private class Group(context: Context) : FrameLayout(context) { override fun hasOverlappingRendering() = false }

    internal companion object {
        const val FORGET = "Remove from Watched"
        /** Said by a film that has finished and couldn't see this behind it. */
        const val AS_IT_WAS = "as_it_was"
        /** A title that has come, as its id in Silo and its name. */
        const val ABOUT = "about"
        /** A channel to put on, as its id. */
        const val CHANNEL = "channel"
        /** A football match to open, by its own name. */
        const val MATCH = "match"
        /** A channel asked for by its name, its number or the like, and the TV guide. */
        const val SAID = "said"
        const val GUIDE = "guide"
        /** Everything that's leaving, to choose what to keep. */
        const val LEAVING = "leaving"
        /** Long enough that a quick look at something else doesn't cost it its pictures. */
        const val UNSEEN_MS = 10_000L
        /** As many as fit without the list touching the top of the screen. */
        const val MOST_LATER = 7
        private val SONG = Card("song", CardKind.MUSIC, "", "")
        /** How long a picture is behind a song before there's another, and how near the end of it is too near, in seconds. */
        private const val ANOTHER_MS = 20_000L
        private const val ENDING = 8
        private const val FROM = "from:"
        /** Whatever was on last. */
        const val LAST = "live:last"
        const val LATER = "[OK] Remind me or watch"
        /** What Silo has that can be played, shuffled and marked. */
        private val PLAIN = setOf("movie", "series", "season", "episode")
        const val NO_LIVE = "No live TV on this profile"
        const val TRY = "That didn't work. Try again."
        const val SILENT = "Silo isn't answering"
        /** How long Silo has before what's on TV is shown without it. */
        private const val MOMENT_MS = 600L
        /** On top of the wait before anything is looked for: about a second after the last letter. */
        private const val LISTS_MS = 800L
        /** How often somebody has held OK on a card. */
        const val HELD = "held"
        private const val SEEKING = "seeking"
        /** The rows of music in a search, and what Music Assistant calls what's in them. */
        private val MUSIC = listOf("Songs" to "track", "Artists" to "artist", "Albums" to "album", "Playlists" to "playlist", "Radio" to "radio")
        /** What has the person in it who was searched for. */
        private const val ALSO = "Also in your library"
        /** As many films as anybody would go along. */
        private const val ENOUGH = 300
        val DRIFT = AccelerateDecelerateInterpolator()
        const val PHONE = "phone"
        const val ALL = "all"
        /** Of the icons in a pack. More than this and it's quicker to type a name. */
        const val MANY = 400
        const val SPEECH = 7
        const val MICROPHONE = 9
        const val FRONT = 8
        val WHO = setOf("who", "pin")
        val EASE = DecelerateInterpolator(2f)
        val frames = HandlerThread("frames").apply { start() }
        val time = SimpleDateFormat("HH:mm", Locale.UK)
        val day = SimpleDateFormat("EEE d MMM", Locale.UK)
    }
}
