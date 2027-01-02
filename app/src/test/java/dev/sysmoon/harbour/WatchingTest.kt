package dev.sysmoon.harbour

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.media3.common.TrackSelectionParameters
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.bg.Clip
import dev.sysmoon.harbour.bg.Live
import dev.sysmoon.harbour.bg.LivePlayer
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Group
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Signal
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.core.Track
import dev.sysmoon.harbour.link.Telly
import dev.sysmoon.harbour.link.Updates
import dev.sysmoon.harbour.play.Panel
import dev.sysmoon.harbour.tv.Feed
import dev.sysmoon.harbour.ui.Banner
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.Corner
import dev.sysmoon.harbour.ui.GuidePage
import dev.sysmoon.harbour.ui.Others
import dev.sysmoon.harbour.ui.Tabs
import dev.sysmoon.harbour.ui.Typed
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

private const val HOUR = 3_600_000L
private const val PINK = 0xFFFF00FF.toInt()

/** Channels watched in Harbour itself: OK gives the one behind the card its sound, and the menus get out of its way. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30, 34], shadows = [ShadowMatching::class], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class WatchingTest {
    private class Pretend(holder: SurfaceHolder, val stream: Stream, private val first: () -> Unit, private val end: (Snag) -> Unit) : Clip(holder) {
        val gone get() = over
        override fun begin() = Unit
        override fun end() = Unit
        fun picture(fourK: Boolean = false) { showing = true; grand = fourK; if (fourK) lines = 2160; first() }
        private var lines = 1080
        fun runsDry(still: Boolean = false) = dry(still)
        var nudged = 0
        override var at = 0L
        override var reach = 0L
        override var coming = true
        override var moment = 0L
        override fun goTo(moment: Long) { this.moment = moment }
        val sought = ArrayList<Long>()
        override fun seek(to: Long) { sought += to; at = to }
        var heard = ""
        override fun hear(track: String) { heard = track }
        override var picks: TrackSelectionParameters? = null
        override fun keep(picks: TrackSelectionParameters) { this.picks = picks }
        override val sounds = listOf(Track("0/0", "English \u00b7 stereo", true), Track("1/0", "English \u00b7 describes the picture", false))
        var frames = 50f
        /** It's going on, whoever wanted it to wait. */
        val plays get() = going
        override val signal get() = Signal(lines * 16 / 9, lines, frames, 8_200, picture = "H.264", sound = "Dolby Digital", speakers = 6)
        override fun carryOn() { nudged++ }
        fun trouble(why: Snag) { showing = false; end(why) }
    }

    private val looper = shadowOf(Looper.getMainLooper())
    private val played = ArrayList<Pretend>()
    private val asked = CopyOnWriteArrayList<String>()
    private val turnedDown = CopyOnWriteArrayList<String>()
    /** What there is to play, best first. The first few of each channel's are too sharp for behind the menus. */
    @Volatile private var streams: (String) -> List<String> = { listOf("$it-1", "$it-2") }
    @Volatile private var sharp = emptySet<String>()
    @Volatile private var full = false
    private val telly = object : Telly {
        override fun shelves() = LiveCards.Shelves(if (!guided) emptyList() else listOf(LiveCards.Shelf("sport", "Sport", 40, listOf(channel("ch5", "Channel number 5"), channel("ch6", "Channel number 6")))), emptyMap())
        override fun favourites() = channels.filter { it.kind == CardKind.CHANNEL }
        override fun showing() = System.currentTimeMillis().let { t -> favourites().filter { it.now.isNotEmpty() }.associate { it.id to LiveCards.Showing(it.now, t - HOUR, t + 24 * HOUR, "", 0) } }
        override fun popular() = LiveCards.Popular(emptyList(), emptyMap())
        override fun bells() = emptyList<LiveCards.Bell>()
        override fun stream(id: String, tried: List<String>, chosen: Boolean, most: Int?): Pair<Stream?, Snag?> {
            asked += id + (if (chosen) " chosen" else "") + tried.joinToString("") { " -$it" }
            if (full) return null to Snag.FULL
            val s = streams(id).firstOrNull { it !in tried && (chosen && most == null || it !in sharp) } ?: return null to Snag.NONE
            return Stream(s, if (keeps) "silo:$id" else "http://tv/$s.ts", "Harbour") to null
        }
        override fun failed(id: String, stream: String) { turnedDown += stream }
        override fun find(text: String) = emptyList<LiveCards.Found>()
        override fun later(id: String) = emptyList<LiveCards.Later>()
        override fun remind(id: String, start: Long, on: Boolean) { asked += "$id reminder $on" }
        override fun channel(id: String) = if (id == "film4") channel("film4", "Film4") else null
        override fun wanted(said: List<String>) = if ("tvg:Film4.uk" in said) channel("film4") else if ("number:220" in said) channel("ch20", "Channel number 20") else null
        override fun station(id: String) = many.firstOrNull { it.id == id }
        override fun take() = emptyList<LiveCards.Bell>()

        // Its guide: an hour for each programme, on the hour.
        override fun lists() = if (guided) listOf(Group("mine", "Your channels", 3), Group("recent", "Recently watched", 1), Group("all", "All channels", many.size), Group("film", "Films", 12), Group("sport", "Sport", 20), Group("news", "News", 9)) else emptyList()
        override fun sources() = (1..40).map { Group("source:$it", "Category $it", it) }
        override fun stations(list: String) = held?.let { it.await(20, java.util.concurrent.TimeUnit.SECONDS); null } ?: when { list == "all" -> many; list == "mine" -> many.take(3).map { it.copy(star = true) }; list == "recent" -> many.take(1); list.startsWith("source:") -> many.takeLast(4).map { it.copy(id = "=" + it.id) }; else -> many.drop(5).take(12) }
        override fun listings(keys: List<String>, from: Long, until: Long) = keys.associateWith { k -> if (k == "ch9") emptyList() else if (edge > 0) listOf(Show("The first one", edge - HOUR, edge), Show("The next one", edge, edge + HOUR)) else (from / HOUR until until / HOUR).map { h -> Show("$k at ${Math.floorMod(h, 24L)}", h * HOUR, (h + 1) * HOUR, "What happens in this one, said in enough words that they go on to a second line and are then cut short, as they would be from a real guide with a lot to say for itself.") } }
        override fun until() = System.currentTimeMillis() + 5 * 24 * HOUR
        override fun numbered(number: Int) = many.firstOrNull { it.number == number }
        override fun replay(id: String, show: Show, from: Long): Stream? { asked += "$id again ${show.title} +${from / 60_000}"; return if (recorded) Stream("$id-tape", "http://tv/$id/tape", "Harbour") else null }
        override fun follows(id: String, stop: Long) = Show("What came next", stop, stop + HOUR)
        override fun feeds(id: String): List<Feed> = fed?.let { it.await(20, java.util.concurrent.TimeUnit.SECONDS); error("nobody there") } ?: if (alone) emptyList() else listOf(Feed("$id-1", "$id HD", "1080p", true, false, true), Feed("$id-2", "$id SD", "576p", false, false, false))
        override fun every(id: String, start: Long, on: Boolean) { asked += "$id every $on" }
        override fun star(id: String, on: Boolean) { asked += "$id star $on" }
        override fun hide(id: String, on: Boolean) { asked += "$id hide $on" }
        override fun pick(id: String, stream: String?) { asked += "$id pick $stream" }
        override fun watched(id: String) { asked += "$id watched" }
    }
    @Volatile private var guided = false
    /** It's a while before the streams say nothing at all. */
    @Volatile private var fed: java.util.concurrent.CountDownLatch? = null
    @Volatile private var alone = false
    /** When one programme ends and the next begins, if that isn't to be on the hour. */
    @Volatile private var edge = 0L
    @Volatile private var recorded = true
    /** They come from Silo, which keeps them. What it has been asked to keep, one after another, and since when it has. */
    @Volatile private var keeps = false
    private val kept = ArrayList<String?>()
    private var keptSince: Long? = null
    private val many = listOf("bbc1" to "BBC One", "itv1" to "ITV1", "c4" to "Channel 4").mapIndexed { i, (id, name) -> Station(id, 101 + i, name, archive = if (i == 0) 7 else 0) } + (1..40).map { Station("ch$it", 200 + it, "Channel number $it", archive = if (it == 20) 7 else 0) }
    private lateinit var c: ActivityController<HomeActivity>
    private val a get() = c.get()

    private fun channel(id: String, name: String, now: String = "") = Card("live:$id", CardKind.CHANNEL, name, LiveCards.SOURCE, if (now.isEmpty()) "" else "$now \u00b7 until 21:00", "[OK] Watch", big = name, now = now, progress = if (now.isEmpty()) -1f else .4f)
    private val channels = LiveCards.row(listOf(channel("bbc1", "BBC One", "The Repair Shop"), channel("itv1", "ITV1", "Coronation Street"), channel("c4", "Channel 4")))

    @Before fun start() {
        Later.start(looper)
        dev.sysmoon.harbour.ui.Glass.behind(null)
        Updates.BASE = "http://127.0.0.1:9"
        Backdrop.make = { _, holder, stream, _, first, end -> Pretend(holder, stream, first, end).also { played += it } }
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").commit()
        Hub.live.pretend = telly
        Live.keeper = object : Live.Keeper { override fun keep(stream: String?) { kept += stream }; override fun since(stream: String) = keptSince?.takeIf { kept.lastOrNull() == stream } }
        Live.on = true
        bare()
    }

    @After fun stop() {
        if (::c.isInitialized) c.pause().stop().destroy()
        Hub.live.pretend = null
        Backdrop.make = ::LivePlayer
        Live.keeper = Live.seats()
        Live.on = false
        Hub.prefs.edit().clear().commit()
    }

    private fun home() {
        c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        looper.idleFor(Duration.ofSeconds(1))
        Hub.lay(Hub.LIVE, listOf(Row("only", "", channels)), save = null)
        looper.idleFor(Duration.ofSeconds(1))
        key(above, above, down, right, down)
    }
    private fun pass(ms: Long) = looper.idleFor(Duration.ofMillis(ms))
    private fun until(what: String, step: Long = 0, ok: () -> Boolean) {
        repeat(PATIENCE) { if (step > 0) pass(step) else looper.idle(); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("Never happened: $what. Asked: $asked. Played: ${played.map { it.stream.id }}")
    }
    private fun key(vararg codes: Int) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        a.dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0))
    }
    /** Back, for as long as it takes to leave the channel: the first only clears what's in front of it. */
    private fun out() { if (banner.up) key(back); key(back) }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val above = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK

    private fun hold(code: Int) {
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        a.dispatchKeyEvent(KeyEvent(t, t + 600, KeyEvent.ACTION_DOWN, code, 12))
        a.dispatchKeyEvent(KeyEvent(t, t + 700, KeyEvent.ACTION_UP, code, 0))
    }
    /** As Android has it, when this is what's on the screen already: all three at once. */
    private fun goHome() { c.pause().newIntent(android.content.Intent(android.content.Intent.ACTION_MAIN)).resume(); pass(500) }
    private fun number(n: Int) = "$n".forEach { key(KeyEvent.KEYCODE_0 + (it - '0')) }

    private fun <T : View> find(type: Class<T>): T = seek(a.window.decorView, type)!!
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    private val menus: View get() = generateSequence<View>(find(Tabs::class.java)) { it.parent as? View }.elementAt(2)
    private val banner get() = find(Banner::class.java)
    private val corner get() = find(Corner::class.java)
    private val toast get() = find(dev.sysmoon.harbour.ui.Toast::class.java).let { t -> t.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(t) as String }
    private val others get() = find(Others::class.java)
    private val panel get() = find(Panel::class.java)
    private val page get() = find(GuidePage::class.java)
    private val chooser get() = find(Chooser::class.java)
    private val typed get() = find(Typed::class.java)
    private val nav get() = Hub.live.guide.nav
    private val video get() = find(android.view.SurfaceView::class.java).parent as View
    private val awake get() = a.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
    private val playing get() = played.filterNot { it.gone }
    private fun behind() { home(); until("the first channel starts", 100) { played.size == 1 }; played[0].picture() }
    private fun watching() { behind(); key(ok); pass(500) }

    @Test fun `OK gives the channel behind the card its sound, without starting it again`() {
        behind()
        assertFalse("silent behind the menus", played[0].loud)
        key(ok)
        assertTrue("by the time the press is over", played[0].loud)
        assertNull("nothing else opens", shadowOf(a).nextStartedActivity)
        pass(500)
        assertEquals(View.INVISIBLE, menus.visibility)
        assertTrue(awake && Hub.watching && banner.up)
        until("the best there is is asked about") { "bbc1 chosen" in asked }
        pass(4_500)
        assertEquals("it was the best already, so it carries on", 1, played.size)
        assertFalse(played[0].gone)
        assertFalse("what it is goes away by itself", banner.up)
    }

    @Test fun `Back is the same as Home, and Back again straight away stops it`() {
        watching()
        out(); pass(500)
        assertTrue("it goes on in the corner, with its sound", Hub.watching && corner.up && played[0].loud && !played[0].gone)
        assertEquals("[Back] Again to stop", corner.tip); shot("corner-back")
        assertEquals(View.VISIBLE, menus.visibility); assertEquals(1f, menus.alpha)
        key(back); pass(1_000)
        assertTrue(played[0].gone && !Hub.watching && !corner.up && !awake)
        assertEquals(View.VISIBLE, menus.visibility)
        pass(20_000); assertEquals("and it doesn't start again behind its card", 1, played.size)
        key(right); until("though the next one does", 100) { played.size == 2 }; assertFalse(played[1].loud)
        key(left); until("and then so can this", 100) { played.size == 3 }; assertEquals("bbc1-1", played[2].stream.id)
    }

    @Test fun `Back is the menus' own again once they've gone on, or left it a while`() {
        watching(); out(); pass(500)
        key(right); assertEquals("", corner.tip); key(back); assertTrue(Hub.watching && corner.up)
        goHome(); out(); pass(6_000); assertEquals("", corner.tip); key(back); assertTrue(Hub.watching && corner.up)
    }

    @Test fun `it can be stopped from its own list, and with the button for it`() {
        watching(); hold(ok); pass(300); repeat(14) { if (panel.picked?.id != "stop") key(down) }; shot("panel-stop")
        key(ok); pass(500); assertTrue(played[0].gone && !Hub.watching && !corner.up); assertEquals(View.VISIBLE, menus.visibility)
        key(ok); until("again", 50) { played.size == 2 }; played[1].picture(); assertTrue(played[1].loud)
        key(KeyEvent.KEYCODE_MEDIA_STOP); pass(500); assertTrue(played[1].gone && !Hub.watching && !corner.up)
    }

    @Test fun `Home has it carry on in a corner of the menus, and Home again is all of it`() {
        watching()
        goHome()
        assertTrue("with its sound", Hub.watching && played[0].loud && !played[0].gone)
        assertEquals(View.VISIBLE, menus.visibility)
        assertTrue(corner.up && awake && !banner.up)
        assertEquals("a quarter of the size", .25f, video.scaleX)
        shot("corner")
        key(right); pass(3_000); key(left); pass(3_000)
        assertEquals("nothing else plays while it does", 1, played.size)
        goHome()
        assertEquals(View.INVISIBLE, menus.visibility)
        assertEquals(1f, video.scaleX)
        assertTrue(played[0].loud && !corner.up && banner.up)
        assertEquals("it's never been touched", 1, played.size)
        out(); pass(500)
        assertTrue("and Back is the same", Hub.watching && corner.up && played[0].loud)
    }

    @Test fun `Home is answered at once when this has the screen, and leaving for another app lets the channel go`() {
        watching()
        a.onWindowFocusChanged(true)
        org.robolectric.Shadows.shadowOf(a.window.decorView).run { }
        val pressed = Hub.homePressed!!
        if (a.hasWindowFocus()) { assertTrue(pressed()); pass(500); assertTrue(corner.up && Hub.watching); assertTrue(pressed()); pass(500); assertFalse(corner.up) } else assertFalse(pressed())
        c.pause()
        assertNull("not while something else is in front", Hub.homePressed)
        looper.idle()
        assertTrue(played[0].gone && !Hub.watching)
        c.resume()
    }

    /** The channels take their time while this is here. */
    @Volatile private var held: java.util.concurrent.CountDownLatch? = null

    @Test fun `an address from outside opens what it points to`() {
        home()
        val app = org.robolectric.Shadows.shadowOf(Hub.app as android.app.Application)
        fun open(i: android.content.Intent) {
            while (app.nextStartedActivity != null) Unit
            assertTrue(org.robolectric.Robolectric.buildActivity(dev.sysmoon.harbour.link.Caller::class.java, i).create().get().isFinishing)
            app.nextStartedActivity?.let { c.pause(); looper.idle(); c.newIntent(it).resume(); pass(500) }
        }
        fun open(address: String) = open(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(address)))
        open("harbour://nowhere"); assertFalse(Hub.watching)
        open("harbour://channel/old?tvg=Film4.uk"); until("Film4", 50) { Hub.watching && banner.about == "live:film4" }
        open("harbour://guide"); assertTrue(page.open); key(back); pass(500)
        open("harbour://tvg/Film4.uk"); until("Film4 again", 50) { Hub.watching && banner.about == "live:film4" }
        out(); key(back); pass(500); assertFalse(Hub.watching)
        open("harbour://last"); until("the last one", 50) { Hub.watching && banner.about == "live:film4" }

        // A screensaver would stay on top of it. A TV that's off isn't turned on.
        val screen = org.robolectric.Shadows.shadowOf(Hub.app.getSystemService(android.os.PowerManager::class.java)) as org.robolectric.shadows.ShadowPowerManager
        fun roused(on: Boolean): Boolean { screen.turnScreenOn(on); org.robolectric.shadows.ShadowPowerManager.clearWakeLocks(); open("harbour://last"); return org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock() != null }
        assertFalse(roused(false)); assertTrue(roused(true))

        // And Android knows to bring them here.
        val said = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("harbour://last"))
        assertEquals(dev.sysmoon.harbour.link.Caller::class.java.name, Hub.app.packageManager.resolveActivity(said, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.name)
    }

    @Test fun `what Home Assistant asks for is done to what's on, wherever that is`() {
        home()
        fun ask(what: String, how: String = "") = Hub.live.asked!!(what, how)
        assertFalse("there's nothing on", ask("up") || ask("pause") || ask("stop"))
        key(ok); until("on", 50) { played.isNotEmpty() && played.last().loud }
        assertTrue(ask("up")); until("the next one", 50) { played.size >= 2 && played.last().loud }
        assertEquals("live:itv1", banner.about)
        assertTrue(ask("previous_channel")); until("and back", 50) { banner.about == "live:bbc1" && played.last().stream.id == "bbc1-1" && played.last().loud }
        assertTrue(ask("pause")); pass(200); assertTrue(played.last().held)
        assertTrue(ask("pause")); pass(200); assertFalse(played.last().held)
        assertTrue(ask("play")); assertFalse("it's on already", played.last().held)
        assertTrue(ask("hold")); assertTrue(played.last().held); assertTrue(ask("hold")); assertTrue(played.last().held)
        assertTrue(ask("play")); assertFalse(played.last().held)
        assertTrue(ask("sleep", "30")); assertTrue(Hub.live.bedtime.value > System.currentTimeMillis() + 29 * 60_000)
        assertTrue(ask("sleep", "0")); assertEquals(0L, Hub.live.bedtime.value)
        goHome(); assertTrue(corner.up)
        assertTrue(ask("sleep", "15")); assertTrue("that needn't disturb the menus", corner.up)
        assertTrue(ask("down")); pass(500); assertFalse("but another channel is looked at", corner.up)
        assertEquals(View.INVISIBLE, menus.visibility)
        key(KeyEvent.KEYCODE_GUIDE); pass(300); assertTrue(page.open)
        assertTrue(ask("up")); pass(500); assertFalse(page.open); assertTrue(Hub.watching)
        assertTrue(ask("stop")); pass(500)
        assertFalse(Hub.watching); assertEquals(View.VISIBLE, menus.visibility); assertEquals(0L, Hub.live.bedtime.value)
    }

    @Test fun `what's said about it in the corner goes once it has its picture again`() {
        fun said() = corner.javaClass.getDeclaredField("name").apply { isAccessible = true }.get(corner) as String
        watching(); goHome(); assertTrue(said(), said().startsWith("BBC One"))
        played[0].trouble(Snag.DROPPED); assertEquals("It stopped. Starting it again\u2026", said())
        until("it's started again", 50) { played.size == 2 }; played[1].picture()
        assertTrue(said(), said().startsWith("BBC One"))
    }

    @Test fun `another stream for the one in the corner leaves it there`() {
        guided = true; watching(); until("the guide") { nav.rows.isNotEmpty() }; goHome()
        hold(ok); pass(500)
        fun choose(id: String) { until("$id is offered") { chooser.open && run { repeat(8) { key(above) }; repeat(8) { if (chooser.picked?.id != id) key(down) }; chooser.picked?.id == id } }; key(ok); pass(300) }
        choose("more"); choose("streams"); until("its streams") { chooser.kind == "feed" }; key(down, ok)
        until("it's picked") { asked.any { " pick " in it } }; until("it starts again", 50) { played.size == 2 }; played[1].picture(); pass(300)
        assertTrue(corner.up && !banner.up && played[1].loud); assertEquals(View.VISIBLE, menus.visibility); assertEquals(.25f, video.scaleX)
        key(right); pass(3_000); assertEquals("and it's still the only one", 1, playing.size)
        goHome(); assertTrue(!corner.up && banner.up); assertEquals(1f, video.scaleX)
    }

    @Test fun `left alone in the guide with one in its corner, that has the screen instead of a screensaver`() {
        guided = true; watching(); goHome(); key(KeyEvent.KEYCODE_GUIDE); assertTrue(page.open); pass(500)
        pass(10 * 60_000)
        assertTrue(played[0].loud && !played[0].gone && Hub.watching); assertFalse(page.open || corner.up)
        assertEquals(View.INVISIBLE, menus.visibility); assertEquals(1f, video.scaleX)
    }

    @Test fun `the guide is drawn again as each of its pictures comes, and not only when something is pressed`() {
        guided = true; watching(); goHome(); key(KeyEvent.KEYCODE_GUIDE); until("its listings") { nav.show != null }; pass(1_500)
        page.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(480, 270, android.graphics.Bitmap.Config.ARGB_8888)))
        assertTrue(page.open); assertFalse("nothing is happening", page.isDirty)
        Hub.changed()
        assertTrue(page.isDirty)
    }

    @Test fun `the corner is reached from the top, where OK opens it and Back stops it`() {
        watching(); goHome()
        key(above, above, above)
        assertTrue(corner.lit)
        key(down); assertFalse(corner.lit)
        key(above); assertTrue(corner.lit)
        key(ok); pass(500)
        assertEquals(View.INVISIBLE, menus.visibility)
        assertTrue(played[0].loud)
        goHome(); key(back); assertTrue("Back is the menus' own, unless it's on the corner", Hub.watching)
        key(above, above, above); assertTrue(corner.lit)
        key(back)
        assertTrue(played[0].gone && !Hub.watching && !corner.up)
        pass(1_000)
        assertEquals("the whole screen is there for whatever's next", 1f, video.scaleX)
        assertEquals(View.VISIBLE, menus.visibility)
        assertFalse(awake)
    }

    @Test fun `another channel can go on from the menus while one is in the corner`() {
        watching(); goHome()
        key(right, ok); pass(500)
        assertEquals("live:itv1", banner.about)
        until("it starts", 50) { played.size == 2 }
        assertTrue(played[0].gone && played[1].loud && !corner.up)
        assertEquals(1f, video.scaleX)
        goHome(); key(KeyEvent.KEYCODE_CHANNEL_DOWN)
        until("and the corner can change channel", 50) { played.size == 3 }
        assertEquals("bbc1-1", played[2].stream.id)
        assertTrue(corner.up && played[2].loud)
    }

    @Test fun `left alone with one in the corner, it has the screen instead of a screensaver`() {
        watching(); goHome()
        pass(20 * 60_000)
        assertTrue(played[0].loud && !played[0].gone && !corner.up)
        assertEquals(View.INVISIBLE, menus.visibility)
        assertEquals(1f, video.scaleX)
    }

    @Test fun `what's on the others is one press to the right`() {
        watching()
        key(right); assertTrue(others.open && !banner.up)
        assertEquals("live:itv1", others.picked?.id)
        pass(300); shot("others")
        key(right); assertEquals("live:c4", others.picked?.id)
        key(ok); assertFalse(others.open)
        until("it's on", 50) { played.size == 2 }
        assertEquals("c4-1", played[1].stream.id)
        key(left)
        until("left is the one before", 50) { played.size == 3 }
        assertEquals("bbc1-1", played[2].stream.id)
        key(right); assertTrue(others.open)
        key(back); assertTrue("Back only closes that", !others.open && Hub.watching)
        key(right); pass(9_000); assertFalse("it goes by itself", others.open)
    }

    @Test fun `holding OK has the rest of what can be done`() {
        guided = true
        watching()
        until("the guide is known") { nav.rows.isNotEmpty() }
        hold(ok); assertTrue(panel.open)
        pass(400); shot("panel")
        repeat(12) { if (panel.picked?.id != "sound") key(down) }
        key(ok); assertEquals("sound", panel.kind)
        key(down, ok); assertEquals("1/0", played[0].heard)
        assertFalse(panel.open)
        hold(ok); repeat(12) { if (panel.picked?.id != "streams") key(down) }
        key(ok); until("its streams") { panel.picked?.id == "bbc1-1" }
        key(down, ok)
        until("the one chosen") { "bbc1 pick bbc1-2" in asked }
        until("and it starts", 50) { played.size == 2 }
        hold(ok); repeat(12) { if (panel.picked?.id != "facts") key(down) }
        key(ok); pass(1_200); assertTrue(typed.facts.isNotEmpty()); shot("facts")
        hold(ok); key(back); assertTrue("Back only closes that", !panel.open && Hub.watching)
        hold(ok); repeat(12) { if (panel.picked?.id != "sleep") key(down) }
        key(ok, down, ok)
        pass(14 * 60_000 + 1_000); assertTrue("it says so first", banner.up && Hub.watching)
        pass(60_000); assertFalse(Hub.watching)
    }

    @Test fun `a number is a channel`() {
        guided = true
        watching()
        number(207); assertEquals("207", typed.digits)
        until("it's on", 50) { played.size == 2 }
        assertEquals("ch7-1", played[1].stream.id)
        assertEquals("", typed.digits)
        played[1].picture()
        key(above); assertEquals("up and down go on from there", "live:ch8", banner.about)
        number(999); pass(1_000); until("there isn't one") { banner.up && typed.digits.isEmpty() }
        assertEquals("which is about the one that's on", "live:ch7", banner.about)
    }

    @Test fun `a channel from outside has its number, and can be watched from the start, before the guide has had cause to know it`() {
        guided = true
        home()
        until("your own channels") { nav.rows.size == 3 }
        c.pause().newIntent(android.content.Intent(android.content.Intent.ACTION_MAIN).putExtra(HomeActivity.SAID, arrayOf("number:220"))).resume()
        until("it's on", 50) { banner.about == "live:ch20" && played.lastOrNull()?.stream?.id == "ch20-1" }
        played.last().picture()
        until("what there is to know of it") { Hub.live.guide.station("ch20")?.number == 220 }
        assertTrue("none of the lists has it", nav.rows.none { it.id == "ch20" })
        pass(200); shot("from-outside")
        hold(ok); repeat(12) { if (panel.picked?.id != "start") key(down) }
        assertEquals("start", panel.picked?.id)
        key(ok); until("its recording", 50) { asked.any { it.startsWith("ch20 again ch20 at") } }
        until("which plays", 50) { played.last().stream.id == "ch20-tape" }
        played.last().picture(); pass(200); shot("from-the-start")
        // The guide being fetched again doesn't lose it.
        Hub.live.guide.refresh(); pass(200); until("still there") { Hub.live.guide.station("ch20")?.number == 220 }
    }

    /** Onto what was before [now]. In the second half of an hour the first press only goes back to where [now] began. */
    private fun before(now: Show) = repeat(2) { if (nav.show!!.stop > now.start) key(left) }

    @Test fun `what it showed earlier plays from the provider's recording`() {
        guided = true
        watching()
        key(KeyEvent.KEYCODE_GUIDE)
        until("its listings") { nav.show != null }
        val now = nav.show!!
        before(now); assertTrue(nav.show!!.stop <= now.start)
        key(ok)
        until("it's asked for", 50) { played.size == 2 }
        assertEquals("bbc1-tape", played[1].stream.id)
        assertTrue(asked.any { it.startsWith("bbc1 again bbc1 at") && it.endsWith("+0") })
        val tape = played[1].apply { picture() }
        assertFalse(page.open)
        tape.at = 10 * 60_000; tape.reach = tape.at + 50_000
        key(right); assertEquals("half a minute on", 10 * 60_000L + 30_000, tape.sought.single())
        shot("recording")
        // Further than the TV already has, it's asked for afresh, and only for where they end up. That goes by whole minutes.
        key(right, right); pass(200); assertEquals("not in what it has", 1, tape.sought.size); assertEquals(2, played.size)
        until("asked for", 50) { played.size == 3 }; assertTrue(tape.gone); assertEquals(1, asked.count { it.endsWith("+12") }); assertTrue(asked.none { it.endsWith("+11") })
        played[2].picture(); key(left, left, left); until("and back", 50) { played.size == 4 }; assertTrue(asked.any { it.endsWith("+10") }); assertTrue(tape.sought.size == 1 && played[2].sought.isEmpty())
        played[3].picture(); pass(90_000)
        played[3].at = 20 * 60_000L
        played[3].trouble(Snag.DROPPED)
        until("on from where it broke off", 50) { asked.any { it.endsWith("+30") } && played.size == 5 }
        played[4].picture()
        pass(90_000)
        played[4].at = 29 * 60_000L
        played[4].trouble(Snag.DROPPED)
        until("and then what came next", 50) { "bbc1 again What came next +0" in asked || played.last().stream.id == "bbc1-1" }
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        until("down is back to now", 50) { played.last().stream.id == "bbc1-1" }
    }

    @Test fun `a recording that trips up is picked up again, and only so often`() {
        guided = true
        watching(); until("its listings") { nav.rows.isNotEmpty() && nav.shows.isNotEmpty() }
        key(KeyEvent.KEYCODE_GUIDE); until("and in the guide") { nav.show != null }; before(nav.show!!); key(ok)
        until("the recording", 50) { played.size == 2 }; played[1].picture()
        key(right); until("a skip", 50) { played.size == 3 }; assertTrue(asked.last { "again" in it }.endsWith("+1"))
        played[2].trouble(Snag.LATE); assertTrue("not back to live", Hub.watching); pass(300); assertEquals("a moment for the provider", 3, played.size)
        until("asked again, for the same place", 50) { played.size == 4 }; assertEquals("bbc1-tape", played[3].stream.id); assertEquals(2, asked.count { "again" in it && it.endsWith("+1") })
        played[3].picture(); played[3].trouble(Snag.DROPPED); until("and once more", 50) { played.size == 5 }; assertEquals("bbc1-tape", played[4].stream.id)
        played[4].trouble(Snag.GONE); until("and then it gives up on it", 100) { played.size == 6 }; assertEquals("bbc1-1", played[5].stream.id)
    }

    @Test fun `without a recording it says so, and what's on now plays`() {
        guided = true; recorded = false
        watching()
        key(KeyEvent.KEYCODE_GUIDE); until("its listings") { nav.show != null }
        before(nav.show!!); key(ok)
        until("what's on now", 50) { played.size == 2 }
        assertEquals("bbc1-1", played[1].stream.id)
        assertTrue(Hub.watching && played[1].loud)
    }

    @Test fun `it can be stopped and carried on, from the recording if it's been a while`() {
        guided = true
        watching()
        until("its listings") { nav.rows.isNotEmpty() && nav.shows.isNotEmpty() }
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); assertTrue(played[0].held && banner.up)
        pass(10_000); key(ok); assertFalse("still in hand", played[0].held)
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); pass(120_000)
        played[0].coming = false
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        until("the recording takes over", 50) { played.size == 2 }
        assertEquals("bbc1-tape", played[1].stream.id)
        assertTrue(played[1].loud)
        // One that can't be wound back.
        key(KeyEvent.KEYCODE_CHANNEL_UP); until("the next", 50) { played.size == 3 }
        played[2].picture()
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); pass(120_000); played[2].coming = false
        played[2].trouble(Snag.DROPPED)
        key(ok)
        until("what's on now", 50) { played.size == 4 }
        assertEquals("itv1-1", played[3].stream.id)
    }

    @Test fun `the guide opens over the menus on the channel they were on, playing it in its corner`() {
        guided = true
        behind()
        key(KeyEvent.KEYCODE_GUIDE)
        assertTrue(page.open)
        until("the channels") { nav.dial?.id == "bbc1" }
        assertFalse("still without its sound", played[0].loud || played[0].gone)
        pass(500)
        assertEquals(.25f, video.scaleX)
        drawn(null); pass(300); drawn(null)
        assertEquals("nothing is drawn under it", View.INVISIBLE, menus.visibility)
        shot("guide")
        key(down)
        until("the next one plays once they stop there", 50) { played.size == 2 }
        assertEquals("itv1-1", played[1].stream.id)
        assertTrue(played[0].gone && !played[1].loud)
        played[1].picture()
        key(right); assertTrue("later on", nav.show!!.start > System.currentTimeMillis())
        key(ok); until("a reminder") { "itv1 reminder true" in asked }
        key(right, right, right)
        key(back); assertTrue("Back is now, first", page.open && nav.show!!.start <= System.currentTimeMillis())
        key(ok); pass(500)
        assertTrue(played[1].loud && Hub.watching && !page.open)
        assertEquals("the same picture, all over the screen", 1f, video.scaleX)
        assertTrue(menus.visibility == View.INVISIBLE)
        key(above); assertEquals("up and down follow the guide's list", "live:c4", banner.about)
        key(down); pass(1_000)
        key(KeyEvent.KEYCODE_GUIDE); pass(500)
        assertTrue("over the channel, which carries on", page.open && playing.single().loud && Hub.watching)
        key(KeyEvent.KEYCODE_GUIDE); pass(500)
        assertTrue(!page.open && Hub.watching)
        assertEquals(1f, video.scaleX)
        out(); pass(500); assertEquals(View.VISIBLE, menus.visibility)
    }

    @Test fun `the menus are there until the guide covers them, and as soon as it starts to go`() {
        guided = true
        behind(); until("its channels") { nav.rows.isNotEmpty() }
        key(KeyEvent.KEYCODE_GUIDE)
        assertEquals(0f, page.alpha); assertEquals(View.VISIBLE, menus.visibility)
        pass(300)
        assertEquals(1f, page.alpha); assertEquals("with a hole for the channel", View.LAYER_TYPE_NONE, page.layerType); assertEquals(View.INVISIBLE, menus.visibility)
        key(back, back); assertEquals("there at once", View.VISIBLE, menus.visibility)
        // Asked for again before it has gone.
        key(KeyEvent.KEYCODE_GUIDE); pass(300); assertTrue(page.open); assertEquals(1f, page.alpha); assertEquals(View.VISIBLE, page.visibility); assertEquals(View.INVISIBLE, menus.visibility)
        key(back, back); pass(300); assertEquals(View.INVISIBLE, page.visibility); assertEquals(View.VISIBLE, menus.visibility)
    }

    @Test fun `Back from the guide is the menus as they were`() {
        guided = true
        behind()
        key(KeyEvent.KEYCODE_GUIDE); until("the channels") { nav.dial?.id == "bbc1" }
        key(down); until("the next", 50) { played.size == 2 }; played[1].picture()
        drawn(null); pass(300); drawn(null)
        key(back); assertTrue("the groups, first", page.open && nav.choosing)
        key(back); pass(1_000)
        assertFalse(page.open || Hub.watching)
        assertEquals(View.VISIBLE, menus.visibility)
        assertEquals(1f, video.scaleX)
        until("the card they were on plays again", 100) { playing.singleOrNull()?.stream?.id == "bbc1-1" }
    }

    @Test fun `a guide opened before the channels are there is at the one they were on, in the first list that has it`() {
        guided = true
        for ((channel, list) in listOf("bbc1" to "mine", "ch30" to "all")) {
            // The last one may still be asking, and there's one thread for it.
            repeat(4) { Hub.listings.submit {}.get(); looper.idle() }
            held = java.util.concurrent.CountDownLatch(1)
            val guide = dev.sysmoon.harbour.link.Listings({ telly })
            guide.warm(); until("the lists") { guide.nav.lists.isNotEmpty() }
            guide.open(channel)
            assertTrue(guide.nav.rows.isEmpty())
            held!!.countDown(); held = null
            until(channel) { guide.nav.dial?.id == channel }
            assertEquals(list, guide.nav.group?.id); assertFalse(guide.nav.choosing)
        }
    }

    @Test fun `the guide's lists, the provider's own, and what there is to do with a channel`() {
        guided = true
        home()
        key(KeyEvent.KEYCODE_GUIDE); until("the channels") { nav.dial?.id == "bbc1" }
        key(above); assertTrue(nav.choosing)
        key(right, right); assertEquals("all", nav.group?.id)
        until("all of them") { nav.rows.size == many.size }
        key(down); pass(500); shot("guide-all")
        key(KeyEvent.KEYCODE_CHANNEL_DOWN); assertEquals("a page at a time", 6, nav.row)
        number(230); pass(1_000); assertEquals("ch30", nav.dial?.id)
        hold(ok); assertTrue(chooser.open)
        until("its streams") { chooser.count == 5 }
        shot("guide-channel")
        key(down, ok); until("one of theirs") { "ch30 star true" in asked }
        assertTrue(page.open && !chooser.open)
        hold(ok); until("its streams") { chooser.count == 5 }; repeat(6) { key(down) }
        key(ok); assertEquals("asked first", "hide", chooser.kind)
        key(down, ok); until("hidden") { "ch30 hide true" in asked }
        hold(ok); key(down, down, ok); assertEquals("evening", chooser.kind)
        key(down, ok); until("that evening") { nav.show.let { it != null && it.start > System.currentTimeMillis() } }
        key(back)
        repeat(60) { if (!nav.choosing) key(above) }
        repeat(9) { key(right) }
        assertEquals("sources", nav.group?.id)
        key(ok); until("the provider's") { chooser.count == 40 }
        repeat(20) { key(down) }; pass(500); shot("guide-sources")
        key(ok); until("just as it comes") { nav.rows.size == 4 }
        assertEquals("source:21", nav.group?.id)
        assertTrue(page.open)
        key(back, back); pass(300); assertFalse(page.open)
    }

    @Test fun `the other groups are one press from anywhere in a long list`() {
        guided = true
        behind(); key(KeyEvent.KEYCODE_GUIDE); until("the channels") { nav.dial?.id == "bbc1" }
        key(above, right, right); until("all of them") { nav.group?.id == "all" && nav.rows.size == 43 }
        key(down); repeat(30) { key(down) }; assertEquals("ch28", nav.dial?.id)
        key(back); assertTrue(page.open && nav.choosing); assertEquals("all", nav.group?.id); pass(500); shot("guide-groups")
        key(down); assertEquals("just where they were", "ch28", nav.dial?.id)
        key(back, right, right); until("another") { nav.group?.id == "sport" && nav.dial?.id == "ch3" }
        key(down); assertFalse(nav.choosing); key(ok); pass(500); assertTrue(!page.open && Hub.watching); assertEquals("live:ch3", banner.about)
    }

    @Test fun `Home from the guide is the menus`() {
        guided = true
        behind()
        key(KeyEvent.KEYCODE_GUIDE); until("the channels") { nav.dial?.id == "bbc1" }
        goHome(); assertFalse(page.open)
        assertEquals(View.VISIBLE, menus.visibility)
        key(down, down, down); key(above, above, down, right, down); until("on", 100) { playing.size == 1 }
        key(ok); pass(500); assertTrue(Hub.watching)
        key(KeyEvent.KEYCODE_GUIDE); pass(300)
        goHome()
        assertTrue("with what they were watching in its corner", !page.open && corner.up && playing.single().loud)
        assertEquals(View.VISIBLE, menus.visibility)
        assertEquals(1f, menus.alpha)
    }

    @Test fun `a child doesn't get what somebody else had on`() {
        watching(); goHome()
        assertTrue(Hub.watching)
        c.pause(); looper.idle(); c.resume(); pass(300)
        assertFalse(Hub.watching || corner.up)
        assertEquals(1f, video.scaleX)
    }

    /** Signed in to Silo as [id], with nobody there to ask. */
    private fun person(id: String) {
        val all = listOf(dev.sysmoon.harbour.link.Profile("dad", "Dad", false), dev.sysmoon.harbour.link.Profile("nell", "Nell", false, child = true), dev.sysmoon.harbour.link.Profile("sam", "Sam", false, child = true))
        Hub.prefs.edit().putString("silo.refresh", "r").putString("silo.profile", id).commit()
        fun set(name: String, v: Any?) = Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
        set("profiles", all); set("profile", all.firstOrNull { it.id == id })
        Hub.live.refresh(); Hub.changed(); pass(300)
    }
    private fun nobody() { for ((name, v) in listOf("profiles" to emptyList<Any>(), "profile" to null)) Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v) }

    @Test fun `each child has their own last channel, and none of it is a grown-up's`() {
        Live.on = false
        try {
            home(); person("dad")
            fun put(id: String) { Hub.live.channel(id) {}; its<dev.sysmoon.harbour.live.Viewer>("viewer").watch(channel(id, id)); pass(500) }
            val last = { dev.sysmoon.harbour.live.Viewer.last()?.id }
            put("itv1"); assertEquals("live:itv1", last())
            person("nell"); assertFalse("what he had on has gone", Hub.watching)
            assertNotEquals("live:itv1", last())
            put("c4"); assertEquals("live:c4", last())
            person("sam"); assertNotEquals("nor is one child's the other's", "live:c4", last())
            person("nell"); assertEquals("live:c4", last())
            person("dad"); assertEquals("live:itv1", last())
        } finally { nobody() }
    }
    @Test fun `a channel that stops being a child's stops, and only for them`() {
        Live.on = false
        try {
            home(); person("nell")
            fun put(id: String) { its<dev.sysmoon.harbour.live.Viewer>("viewer").watch(channel(id, id)); pass(500); assertTrue(Hub.watching) }
            // Film4 is the only one there is to be had when it's asked for again.
            put("film4"); Hub.live.changed(); repeat(20) { pass(50); Thread.sleep(10) }; assertTrue("still theirs", Hub.watching)
            put("c4"); Hub.live.changed(); until("it has gone", 50) { !Hub.watching }
            person("dad"); put("c4"); Hub.live.changed(); repeat(20) { pass(50); Thread.sleep(10) }; assertTrue("nobody chooses for him", Hub.watching)
        } finally { nobody() }
    }

    @Test fun `the Guide button is no way round a child's profile having only Silo`() {
        guided = true; Live.on = false
        try {
            home(); person("nell")
            key(KeyEvent.KEYCODE_GUIDE); pass(500); assertTrue("they have Live TV", page.open); goHome(); assertFalse(page.open)
            Hub.prefs.edit().putBoolean("child.only", true).commit(); Hub.changed(); pass(300)
            key(KeyEvent.KEYCODE_GUIDE); pass(500); assertFalse(page.open)
            person("dad"); key(KeyEvent.KEYCODE_GUIDE); pass(500); assertTrue(page.open)
        } finally { nobody() }
    }

    private fun <T> its(name: String): T { @Suppress("UNCHECKED_CAST") return HomeActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a) as T }

    @Test fun `with nothing playing behind the menus, OK still plays it here and Back twice stops it`() {
        Live.on = false
        home()
        pass(3_000)
        assertTrue(asked.isEmpty())
        key(ok)
        assertTrue("its name is up while it comes", banner.up)
        until("it starts") { played.size == 1 }
        assertTrue(played[0].loud)
        pass(6_000)
        assertTrue("still up, as there's nothing else to see", banner.up)
        played[0].picture()
        pass(4_500)
        assertFalse(banner.up)
        key(back, back); pass(1_000)
        assertTrue(played[0].gone)
        assertEquals(View.VISIBLE, menus.visibility)
    }

    @Test fun `a sharper stream takes over once somebody is watching`() {
        sharp = setOf("bbc1-1")
        behind()
        assertEquals("bbc1-2", played[0].stream.id)
        key(ok)
        until("the sharper one starts") { played.size == 2 }
        assertEquals("bbc1-1", played[1].stream.id)
        assertTrue(played[1].loud && played[0].gone)
    }

    @Test fun `the guide is one press from the first channel, and has the remote's button`() {
        home()
        assertEquals("live:guide", Hub.cards(Hub.LIVE).first().id)
        key(ok); assertEquals("the highlight is still on a channel", "live:bbc1", banner.about)
        out(); pass(500)
        key(left, ok)
        assertTrue(page.open)
        assertNull("Harbour's own", shadowOf(a).nextStartedActivity)
        key(back); pass(500); assertFalse(page.open)
        key(right, ok); assertTrue(Hub.watching)
        key(KeyEvent.KEYCODE_GUIDE)
        assertTrue(page.open && Hub.watching)
    }

    /** The next test's Harbour has another. Asked late, that was the real one, which nothing has started here: each waited for it for 20 seconds, and before long there was nobody left to ask anything. */
    @Test fun `your channels are asked of whoever there was when they were asked for`() {
        val first = CopyOnWriteArrayList<String>(); val second = CopyOnWriteArrayList<String>()
        fun saying(to: MutableList<String>) = object : Telly by telly { override fun favourites() = telly.favourites().also { to += "asked" } }
        val busy = java.util.concurrent.CountDownLatch(1)
        repeat(2) { Hub.io.execute { busy.await(20, java.util.concurrent.TimeUnit.SECONDS) } }
        Hub.live.pretend = saying(first); Hub.live.changed()
        Hub.live.pretend = saying(second); busy.countDown()
        until("asked") { first.size + second.size > 0 }
        assertEquals("only the first", listOf("asked") to emptyList<String>(), first.toList() to second.toList())
    }

    @Test fun `each group has a row, and the rest of it is in the guide`() {
        guided = true
        home()
        Hub.live.changed()
        until("the row of sport", 100) { Hub.shelves[Hub.LIVE].map { it.title } == listOf("Your channels", "Sport") }
        // They wait for a pause in pressing, and for longer if something else turns up in the meantime.
        until("it's on the screen", 100) { its<Array<List<Row>>>("shown")[Hub.LIVE] === Hub.shelves[Hub.LIVE] }
        key(down); pass(600); shot("groups")
        key(ok); assertEquals("live:ch5", banner.about)
        until("it's on", 50) { played.lastOrNull()?.stream?.id == "ch5-1" }
        key(above, ok); until("the next in that row", 50) { played.last().stream.id == "ch6-1" }
        out(); pass(1_000)
        repeat(2) { key(right) }
        key(ok); assertTrue(page.open)
        until("at that list, on its first channel") { nav.group?.id == "sport" && nav.dial?.id == "ch3" }
        // And from its own card it opens as it always did.
        key(back, back); pass(500); assertFalse(page.open)
    }

    /** What [v] leaves to be seen of something pink under it, which is where a channel is: always a square one. */
    private fun over(v: View): (Int, Int) -> Int {
        drawn(null)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(3) { b.eraseColor(PINK); v.draw(Canvas(b)); pass(300) }
        return { x, y -> b.getPixel(x, y) }
    }
    private fun corners(at: android.graphics.RectF) = listOf(at.left.toInt() + 1 to at.top.toInt() + 1, at.right.toInt() - 2 to at.top.toInt() + 1, at.left.toInt() + 1 to at.bottom.toInt() - 2, at.right.toInt() - 2 to at.bottom.toInt() - 2)

    @Test fun `with no picture behind the menus, the one in the corner is still round at its corners`() {
        watching(); goHome(); pass(1_000)
        assertNull("nothing behind it", find(Backdrop::class.java).picture)
        val still = (find(Backdrop::class.java) as android.view.ViewGroup).getChildAt(1)
        val at = dev.sysmoon.harbour.ui.Nook.HOME.at
        over(still).let { p ->
            for ((x, y) in corners(at)) assertEquals("$x, $y", dev.sysmoon.harbour.ui.Kit.INK, p(x, y))
            assertEquals("and the channel is there", PINK, p(at.centerX().toInt(), at.centerY().toInt()))
        }
        // Stopped, its last picture goes at once rather than when the player has been put away.
        key(KeyEvent.KEYCODE_MEDIA_STOP); pass(400)
        assertEquals("it's still there, holding its last picture", View.VISIBLE, find(android.view.SurfaceView::class.java).visibility)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).apply { eraseColor(PINK) }
        still.draw(Canvas(b))
        for ((x, y) in corners(at) + (at.centerX().toInt() to at.centerY().toInt()) + (200 to 900)) assertEquals("$x, $y", dev.sysmoon.harbour.ui.Kit.INK, b.getPixel(x, y))
    }

    @Test fun `the corners in the guide are the guide's own, whatever is behind it`() {
        guided = true
        watching(); key(KeyEvent.KEYCODE_GUIDE); until("the guide is open") { page.open && nav.rows.isNotEmpty() }
        // Light on the left and dark on the right, so no one colour would do.
        val light = Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888).also { Canvas(it).drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(100f, 0f, 192f, 0f, 0xFFE8E0D0.toInt(), 0xFF203040.toInt(), android.graphics.Shader.TileMode.CLAMP) }) }
        dev.sysmoon.harbour.ui.Glass.behind(light)
        val at = dev.sysmoon.harbour.ui.Nook.GUIDE.at
        val p = over(page)
        for ((x, y) in corners(at)) {
            val beside = p(if (x < at.centerX()) x - 4 else x + 4, y)
            for (shift in intArrayOf(0, 8, 16)) assertTrue("$x, $y: ${Integer.toHexString(p(x, y))} beside ${Integer.toHexString(beside)}", kotlin.math.abs((p(x, y) shr shift and 255) - (beside shr shift and 255)) <= 4)
        }
        assertEquals("and the channel is there", PINK, p(at.centerX().toInt(), at.top.toInt() + 90))
        shot("guide-light")
        dev.sysmoon.harbour.ui.Glass.behind(null)
    }

    @Test fun `Back clears the screen before it leaves it`() {
        watching(); assertTrue(banner.up)
        key(back); pass(300)
        assertTrue("only what was in front of it", !banner.up && !corner.up && Hub.watching && played[0].loud)
        assertEquals(View.INVISIBLE, menus.visibility)
        key(back); pass(1_000)
        assertTrue("and then it goes to the corner", corner.up && Hub.watching)
        goHome(); pass(300); key(back); key(back); pass(500); assertTrue("as quickly as they like", corner.up)
        // A number half typed, and the details of the picture, are in front of it too.
        goHome(); pass(6_000); assertFalse(banner.up)
        key(KeyEvent.KEYCODE_1); assertEquals("1", typed.digits); key(back); assertEquals("", typed.digits)
        pass(6_000); assertTrue("it was never put on", Hub.watching && !corner.up && banner.about == "live:bbc1")
        key(back); pass(500); assertTrue(corner.up)
    }

    @Test fun `cleared away before there's a picture, it stays away`() {
        home(); key(ok); until("it's tuned", 50) { played.isNotEmpty() }
        assertTrue(banner.up); key(back); pass(300); assertFalse(banner.up)
        played.last().picture(); pass(300)
        assertTrue(!banner.up && Hub.watching && !corner.up)
    }

    @Test fun `4K goes on in the corner like any other`() {
        sharp = setOf("bbc1-1")
        behind()
        key(ok)
        until("the sharper one starts") { played.size == 2 }
        played[1].picture(fourK = true)
        out(); pass(1_000)
        assertTrue(corner.up && playing.single() === played[1] && played[1].loud)
    }

    @Test fun `a press brings the sound back if something else took it`() {
        watching()
        key(right)
        until("it's told") { played[0].nudged > 0 }
    }

    @Test fun `from search, the menus aren't seen on the way`() {
        behind()
        key(KeyEvent.KEYCODE_SEARCH); drawn(null); pass(1_500); drawn(null)
        assertEquals(View.INVISIBLE, menus.visibility)
        a.javaClass.getDeclaredMethod("watch", Card::class.java, List::class.java).apply { isAccessible = true }.invoke(a, channels[1], emptyList<Card>())
        assertTrue(menus.visibility == View.INVISIBLE || menus.alpha == 0f)
        pass(500)
        assertTrue(menus.visibility == View.INVISIBLE || menus.alpha == 0f)
        assertTrue(Hub.watching)
        out(); pass(500)
        assertEquals(View.VISIBLE, menus.visibility)
        assertEquals(1f, menus.alpha)
    }

    @Test fun `up and down show the other channels, and OK goes to one`() {
        watching()
        key(above); assertEquals("live:itv1", banner.about); pass(300); shot("aiming")
        pass(100); key(above); assertEquals("live:c4", banner.about)
        pass(5_000); assertTrue("what's on carries on", banner.up && playing.single() === played[0] && played[0].loud)
        key(ok); assertTrue(asked.none { it.startsWith("itv1") })
        until("it's tuned", 50) { played.size == 2 }
        assertEquals("c4-1", played[1].stream.id); assertTrue(played[1].loud); assertEquals(1, playing.size)
        // Round past the end, over the cards that aren't channels.
        played[1].picture(); key(above); assertEquals("live:bbc1", banner.about)
        key(down); assertEquals("the one that's on", "live:c4", banner.about); pass(5_000); assertFalse("which goes by itself", banner.up)
        key(back); pass(500); assertTrue(corner.up)
        key(ok)
        assertEquals("the menus are where they left off", "live:c4", banner.about)
    }

    @Test fun `thinking better of it stays where they were`() {
        guided = true
        watching(); until("the guide") { nav.rows.size == 3 }
        key(above, above); assertEquals("live:c4", banner.about)
        key(back); pass(500); assertTrue("Back only closes that", Hub.watching && !banner.up && !corner.up)
        key(above); assertEquals("and it starts from the one that's on", "live:itv1", banner.about)
        pass(10_500); assertFalse("it goes by itself", banner.up)
        key(above); assertEquals("live:itv1", banner.about); key(left); pass(300); assertFalse(banner.up)
        key(above, right); assertTrue("what's on the others, from the one that's on", others.open); assertEquals("live:itv1", others.picked?.id); key(back)
        key(above); hold(ok); assertTrue("OK goes to it, and held has its list", panel.open); until("it's on", 50) { played.size == 2 }; assertEquals("itv1-1", played[1].stream.id)
    }

    @Test fun `the channel buttons change channel by themselves, and only the one they stop on is opened`() {
        watching()
        key(KeyEvent.KEYCODE_CHANNEL_UP); assertEquals("live:itv1", banner.about)
        pass(100); key(KeyEvent.KEYCODE_CHANNEL_UP); assertEquals("live:c4", banner.about)
        assertFalse("the last one stays until there's another", played[0].gone)
        until("it's tuned", 50) { played.size == 2 }
        assertEquals("c4-1", played[1].stream.id)
        assertTrue(played[1].loud && playing.size == 1 && asked.none { it.startsWith("itv1") })
        played[1].picture(); key(above); key(KeyEvent.KEYCODE_CHANNEL_DOWN); assertEquals("from the one that's on", "live:itv1", banner.about)
    }

    private val hdmi = org.robolectric.shadows.AudioDeviceInfoBuilder.newBuilder().setType(android.media.AudioDeviceInfo.TYPE_HDMI).build()
    private val outputs get() = shadowOf(org.robolectric.RuntimeEnvironment.getApplication().getSystemService(android.media.AudioManager::class.java))
    private fun <V> from(type: Class<V>, value: Any) = org.robolectric.util.ReflectionHelpers.ClassParameter.from(type, value)
    /** Has the TV be one with [rates], going at the one called [now]: they're numbered from 1. */
    private fun screen(now: Int, vararg rates: Float = floatArrayOf(60f, 50f, 23.976f)) {
        val modes = rates.mapIndexed { i, hz -> org.robolectric.util.ReflectionHelpers.callConstructor(android.view.Display.Mode::class.java, from(Int::class.java, i + 1), from(Int::class.java, 1920), from(Int::class.java, 1080), from(Float::class.java, hz)) }
        val change = org.robolectric.util.Consumer<org.robolectric.android.internal.DisplayConfig> { it.supportedModes = modes.toTypedArray(); it.modeId = now }
        org.robolectric.util.ReflectionHelpers.callStaticMethod<Any?>(org.robolectric.shadows.ShadowDisplayManager::class.java, "changeDisplay", from(Int::class.java, 0), from(org.robolectric.util.Consumer::class.java, change))
        looper.idle()
    }
    /** What the TV has been asked to go at. 0 is as it likes. */
    private val mode get() = a.window.attributes.preferredDisplayModeId
    /** OK on Match the screen, for what's on. */
    private fun matching() { hold(ok); pass(200); repeat(12) { if (panel.picked?.id != "match") key(down) }; assertEquals("match", panel.picked?.id); key(ok); pass(50); assertFalse(panel.open) }

    @Test fun `the screen goes at a channel's own rate if they've asked for that, once they've stayed on it`() {
        screen(1); watching(); pass(20_000); assertEquals("not unless it's wanted", 0, mode)
        hold(ok); pass(300); assertEquals("Off", panel.javaClass.getDeclaredField("choices").apply { isAccessible = true }.get(panel).let { all -> (all as List<*>).filterIsInstance<dev.sysmoon.harbour.ui.Choice>().single { it.id == "match" }.note }); shot("panel-match"); key(back)
        matching(); assertEquals("asked for, it's done at once", 2, mode); assertEquals("Matching the screen to this channel", banner.note)
        assertFalse("it waits for the screen", played[0].plays); assertFalse("they haven't stopped it", played[0].held)
        screen(2); assertTrue("which is back, and a TV's own speakers never went", played[0].plays)
        // The next one can do as it is, as it goes at the same rate, and so can the last.
        key(KeyEvent.KEYCODE_CHANNEL_UP); until("the next", 50) { played.size == 2 }; played[1].picture(); pass(10_000); assertEquals(2, mode); assertTrue(played[1].plays)
        // One that can't has the screen back as it was, though not for anybody going past.
        key(KeyEvent.KEYCODE_CHANNEL_UP); until("one from America", 50) { played.size == 3 }; played[2].frames = 59.94f; played[2].picture(); pass(3_500); assertEquals(2, mode); assertTrue(played[2].plays)
        pass(1_500); assertEquals(0, mode); assertFalse(played[2].plays); screen(1); assertTrue(played[2].plays)
        // It's remembered for the one it was asked of, and only that.
        key(KeyEvent.KEYCODE_CHANNEL_DOWN); until("the one before", 50) { played.size == 4 }; played[3].picture(); pass(10_000); assertEquals(0, mode)
        key(KeyEvent.KEYCODE_CHANNEL_DOWN); until("and the first", 50) { played.size == 5 }; played[4].picture(); pass(3_000); assertEquals(0, mode); pass(1_500); assertEquals(2, mode); screen(2)
        // In a corner it stays as it is. Over, it goes back.
        goHome(); pass(10_000); assertEquals(2, mode); key(back); pass(500); goHome(); goHome(); pass(500)
        if (!Hub.watching) assertEquals(0, mode) else { key(KeyEvent.KEYCODE_MEDIA_STOP); pass(500); assertEquals(0, mode) }
        assertFalse(Hub.watching)
    }

    @Test fun `no longer wanted, the screen goes back at once`() {
        screen(1); watching(); matching(); screen(2)
        matching(); assertEquals(0, mode); assertEquals("The screen is going back to normal", banner.note); assertFalse(played[0].plays); screen(1); assertTrue(played[0].plays)
        pass(10_000); assertEquals(0, mode)
    }

    @Test fun `on a box it waits for HDMI's sound as well, which goes and comes back after the picture`() {
        outputs.addOutputDevice(hdmi, true); screen(1); watching()
        matching(); screen(2); pass(1_500); assertFalse("it's about to go", played[0].plays)
        outputs.removeOutputDevice(hdmi, true); pass(3_500); assertFalse("this one is slow about it", played[0].plays)
        outputs.addOutputDevice(hdmi, true); looper.idle(); assertTrue(played[0].plays)
        outputs.removeOutputDevice(hdmi, true); pass(100); assertTrue("only for the change", played[0].plays); outputs.addOutputDevice(hdmi, true); looper.idle()
        // Some never lose it, some never get it back, and a screen may not change at all.
        matching(); screen(1); pass(1_900); assertFalse(played[0].plays); pass(200); assertTrue(played[0].plays)
        matching(); screen(2); outputs.removeOutputDevice(hdmi, true); pass(3_900); assertFalse(played[0].plays); pass(200); assertTrue(played[0].plays); outputs.addOutputDevice(hdmi, true)
        matching(); pass(2_200); assertFalse("it may yet change", played[0].plays); pass(400); assertTrue("it isn't going to", played[0].plays); screen(1)
        // It has been and gone before anybody hears about the picture.
        matching(); outputs.removeOutputDevice(hdmi, true); outputs.addOutputDevice(hdmi, true); looper.idle(); assertFalse(played[0].plays); screen(2); assertTrue(played[0].plays)
        // Paused meanwhile, it stays paused.
        matching(); key(KeyEvent.KEYCODE_MEDIA_PAUSE); screen(1); pass(5_000); assertFalse(played[0].plays); key(KeyEvent.KEYCODE_MEDIA_PLAY); assertTrue(played[0].plays)
    }

    @Test fun `a list of streams that isn't here yet, or never comes, changes nothing`() {
        watching(); val had = played.size
        fun streams() { hold(ok); repeat(12) { if (panel.picked?.id != "streams") key(down) }; key(ok) }
        fed = java.util.concurrent.CountDownLatch(1); streams(); assertEquals("wait", panel.picked?.id)
        key(ok); pass(200); assertTrue("there's nothing to choose yet", asked.none { " pick " in it })
        fed!!.countDown(); until("it says so") { banner.note == "Its streams can\u2019t be had just now" }; assertFalse(panel.open)
        fed = null; alone = true; streams(); until("so does that") { banner.note == "It has no others" }; assertFalse(panel.open)
        assertEquals(had, played.size); assertTrue(asked.none { " pick " in it })
    }

    @Test fun `it isn't changed in the middle of anything, or for nothing`() {
        Hub.prefs.edit().putStringSet("live.match", setOf("bbc1")).commit()
        screen(1); watching(); key(above); pass(6_000); assertEquals("they're choosing another", 0, mode); key(back); pass(1_100); assertEquals(2, mode); screen(2)
        key(KeyEvent.KEYCODE_MEDIA_STOP); pass(1_000); assertEquals(0, mode); screen(1); assertEquals(View.VISIBLE, menus.visibility)
        // It never says how fast it goes.
        val had = played.size; key(ok); until("on again", 50) { played.size > had }; played.last().frames = 0f; played.last().picture(); pass(60_000); assertEquals(0, mode)
        matching(); assertEquals("The screen won\u2019t change for this channel", banner.note)
        matching(); assertEquals("The screen will match this channel in a moment", banner.note)
        played.last().frames = 50f; pass(5_500); assertEquals(2, mode); screen(2); matching(); screen(1)
        played.last().frames = 60f; matching(); assertEquals("The screen already matches this channel", banner.note); assertEquals(0, mode); matching()
        played.last().frames = 25f; screen(1, 60f, 59.94f); matching(); assertEquals("Your TV can\u2019t match this channel", banner.note); assertEquals(0, mode); matching()
        // Somebody has told the TV never to.
        screen(1); android.provider.Settings.Secure.putInt(a.contentResolver, "match_content_frame_rate", 0)
        matching(); assertEquals("Your TV\u2019s display settings say never to match", banner.note); pass(10_000); assertEquals(0, mode)
        // And with only one way to go, it isn't there to be asked for.
        screen(1, 60f); hold(ok); pass(200); repeat(12) { key(down); assertFalse(panel.picked?.id == "match") }
    }

    /** How much of the last channel's picture there is to be seen: all of it, or none if the menus' own has covered it. */
    private fun through(): Float {
        fun of(o: Any, name: String) = o.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(o)!!
        return (of(of(find(Backdrop::class.java), "still"), "open") as dev.sysmoon.harbour.ui.Glide).target
    }

    @Test fun `the last picture stays until there's another, however many they go past`() {
        watching(); assertEquals(1f, through())
        for (n in 2..4) { key(KeyEvent.KEYCODE_CHANNEL_UP); until("the next is tuned", 25) { played.size == n }; pass(700); assertEquals("with $n opened", 1f, through()) }
        played.last().picture(); pass(1_000); assertEquals(1f, through())
        key(KeyEvent.KEYCODE_CHANNEL_UP); until("one more", 25) { played.size == 5 }; key(KeyEvent.KEYCODE_MEDIA_STOP); pass(1_000)
        assertEquals("the menus have their own", 0f, through()); assertEquals(View.VISIBLE, menus.visibility)
    }

    @Test fun `the channel buttons go on from the one that's on, wherever they've been looking in the guide`() {
        guided = true
        watching(); key(KeyEvent.KEYCODE_GUIDE); until("the channels") { nav.dial?.id == "bbc1" }
        key(above, right, right); until("all of them") { nav.group?.id == "all" && nav.rows.size == many.size }
        key(down); number(207); pass(1_000); assertEquals("ch7", nav.dial?.id); key(ok); pass(500); assertEquals("live:ch7", banner.about)
        played.last().picture()
        key(KeyEvent.KEYCODE_GUIDE); repeat(10) { key(down) }; assertEquals("ch17", nav.dial?.id); key(KeyEvent.KEYCODE_GUIDE); pass(500); assertFalse(page.open)
        key(KeyEvent.KEYCODE_CHANNEL_UP); assertEquals("live:ch8", banner.about); until("it's on", 50) { played.last().stream.id == "ch8-1" }; played.last().picture()
        // In a list that hasn't got it, and looking at tomorrow.
        key(KeyEvent.KEYCODE_GUIDE); until("the guide") { nav.dial?.id == "ch8" }; key(back, left, left); until("their own") { nav.group?.id == "mine" && nav.rows.size == 3 }; key(down); repeat(6) { key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) }
        key(KeyEvent.KEYCODE_GUIDE); pass(500); assertFalse(page.open)
        key(above); assertEquals("up and down as well, in the list they started from", "live:ch9", banner.about); key(back)
        key(KeyEvent.KEYCODE_CHANNEL_DOWN); assertEquals("live:ch7", banner.about); assertEquals("all", nav.group?.id)
        // Home from the guide, and then the buttons.
        until("it's on", 50) { played.last().stream.id == "ch7-1" }; played.last().picture()
        key(KeyEvent.KEYCODE_GUIDE); repeat(4) { key(down) }; goHome(); assertTrue(corner.up)
        key(KeyEvent.KEYCODE_CHANNEL_UP); until("the next one along", 50) { played.last().stream.id == "ch8-1" }
    }

    private fun its() = its<dev.sysmoon.harbour.live.Viewer>("viewer").let { v -> v.javaClass.getDeclaredMethod("airing", Card::class.java).apply { isAccessible = true }.invoke(v, v.on) as dev.sysmoon.harbour.ui.Airing }
    private val rewind = KeyEvent.KEYCODE_MEDIA_REWIND; private val on = KeyEvent.KEYCODE_MEDIA_FAST_FORWARD; private val toggle = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
    private fun near(what: String, at: Long, is_: Long) = assertTrue("$what: ${(is_ - at) / 1000} s out", kotlin.math.abs(is_ - at) < 5_000)
    private fun moment(p: Pretend) = p.stream.url.substringAfterLast("/kept/").toLong()

    @Test fun `it goes back in what Silo has kept, and before that in the provider's`() {
        guided = true; keeps = true; edge = System.currentTimeMillis() + 30 * 60_000L
        watching(); until("its listings") { nav.rows.isNotEmpty() && nav.shows.isNotEmpty() }
        assertEquals("not for one they've only just come to", emptyList<String?>(), kept.filterNotNull()); pass(10_000); assertEquals(listOf("silo:bbc1"), kept.filterNotNull())
        val now = System.currentTimeMillis(); keptSince = now - 10 * 60_000
        key(ok); if (!banner.up) key(ok); shot("kept-live")
        key(rewind, rewind, rewind, rewind); assertEquals("only once they've stopped", 1, played.size)
        until("what Silo has", 50) { played.size == 2 }; val back = played[1]; assertEquals("kept", back.stream.id); near("two minutes back", now - 120_000, moment(back)); assertTrue(asked.none { "again" in it })
        assertEquals("still being kept", "silo:bbc1", kept.last()); back.picture(); back.moment = now - 120_000
        key(ok); if (!banner.up) key(ok); assertEquals("2 min behind", its().mark); shot("kept-back")
        // Within it there's nothing to ask for, and left and right do it too.
        key(left, left); until("back a bit more", 50) { back.moment < now - 170_000 }; near("three minutes", now - 180_000, back.moment); key(right); until("on", 50) { back.moment > now - 170_000 }; assertEquals(2, played.size)
        // Pausing there is as long as they like, while it's kept.
        key(toggle); assertTrue(back.held); pass(200_000); back.coming = false; key(toggle); assertFalse("it's still got it", back.held); assertEquals(2, played.size)
        // Further than that is the provider's, and then only that, as it may only send the one.
        repeat(18) { key(rewind) }; until("the provider's", 50) { played.size == 3 }; assertEquals("bbc1-tape", played[2].stream.id); pass(100); assertNull(kept.last()); played[2].picture()
        key(down); until("back to live", 50) { played.size == 4 }; assertEquals("silo:bbc1", played[3].stream.url); played[3].picture(); pass(11_000); assertEquals("and kept again", "silo:bbc1", kept.last())
        // All the way on is what's on now.
        key(rewind, rewind); until("back once more", 50) { played.size == 5 }; played[4].picture(); played[4].moment = System.currentTimeMillis() - 60_000
        key(on, on); until("caught up", 50) { played.size == 6 }; assertEquals("silo:bbc1", played[5].stream.url)
        key(KeyEvent.KEYCODE_CHANNEL_UP); pass(1_000); assertNull("another channel, so it's over with", kept.last())
    }

    @Test fun `with only what Silo has kept, that's as far back as it goes`() {
        keeps = true; watching(); key(KeyEvent.KEYCODE_CHANNEL_UP); until("one without a recording", 50) { played.size == 2 }; played[1].picture(); pass(11_000)
        assertEquals("silo:itv1", kept.last()); key(rewind); pass(500); assertEquals("nothing kept yet", 2, played.size); assertTrue(banner.note.contains("rewound"))
        val since = System.currentTimeMillis() - 60_000; keptSince = since
        repeat(6) { key(rewind) }; until("as far as there is", 50) { played.size == 3 }; assertEquals(since, moment(played[2])); played[2].picture(); played[2].moment = since
        // It trips up twice, and after that it's what's on now.
        played[2].trouble(Snag.DROPPED); until("again", 50) { played.size == 4 }; near("from there", since, moment(played[3])); played[3].picture(); played[3].trouble(Snag.DROPPED); until("and again", 50) { played.size == 5 }; assertEquals("kept", played[4].stream.id)
        played[4].trouble(Snag.DROPPED); until("live", 50) { played.size == 6 }; assertEquals("silo:itv1", played[5].stream.url); assertTrue(Hub.watching); played[5].picture()
        // Left for so long that where they were has gone.
        key(rewind); until("back", 50) { played.size == 7 }; played[6].picture(); played[6].moment = System.currentTimeMillis() - 30_000; key(toggle); keptSince = System.currentTimeMillis(); key(toggle)
        until("only what's on now is left", 50) { played.size == 8 }; assertEquals("silo:itv1", played[7].stream.url)
    }

    @Test fun `stopped for a while, it carries on from what Silo has kept, and none is if that's off`() {
        // It started longer ago than Silo goes back at first, whatever the time is now.
        edge = System.currentTimeMillis() + 30 * 60_000L
        guided = true; keeps = true; watching(); until("its listings") { nav.rows.isNotEmpty() && nav.shows.isNotEmpty() }; pass(10_000); keptSince = System.currentTimeMillis() - 600_000
        val at = System.currentTimeMillis(); key(toggle); assertTrue("Skip" in banner.note); pass(120_000); played[0].coming = false; key(toggle)
        until("what's kept", 50) { played.size == 2 }; assertEquals("kept", played[1].stream.id); near("where they left it", at, moment(played[1])); played[1].picture()
        // From the beginning is the provider's unless Silo goes back that far.
        key(KeyEvent.KEYCODE_MEDIA_PREVIOUS); until("the start", 50) { played.size == 3 }; assertEquals("bbc1-tape", played[2].stream.id); played[2].picture(); key(down); until("live", 50) { played.size == 4 }; played[3].picture(); pass(11_000)
        keptSince = System.currentTimeMillis() - 2 * HOUR; key(KeyEvent.KEYCODE_MEDIA_PREVIOUS); until("the start, from Silo", 50) { played.size == 5 }; assertEquals("kept", played[4].stream.id)
        key(down); until("live again", 50) { played.size == 6 }; played[5].picture(); Live.remembers = false
        key(KeyEvent.KEYCODE_CHANNEL_UP); until("another", 50) { played.size == 7 }; played[6].picture(); pass(30_000); assertNull(kept.last())
    }

    @Test fun `paused until its programme is over, it carries on with that one`() {
        guided = true; edge = System.currentTimeMillis() + 600_000
        watching(); until("its listings") { nav.rows.isNotEmpty() && nav.shows.isNotEmpty() }
        fun left(until: Long) { edge = System.currentTimeMillis() + until; Hub.live.guide.refresh(); until("the new times") { nav.shows["bbc1"]?.first()?.stop == edge } }
        fun over() { while (System.currentTimeMillis() < edge + 50) Thread.sleep(20) }
        left(1_500); key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); assertTrue(played[0].held); assertTrue("it was still on", System.currentTimeMillis() < edge)
        over(); pass(120_000); played[0].coming = false
        assertEquals("The first one", its<dev.sysmoon.harbour.live.Viewer>("viewer").let { v -> v.javaClass.getDeclaredMethod("airing", Card::class.java).apply { isAccessible = true }.invoke(v, v.on) as dev.sysmoon.harbour.ui.Airing }.title)
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        until("the rest of it", 50) { played.size == 2 }; assertEquals("bbc1-tape", played[1].stream.id)
        assertEquals("bbc1 again The first one +59", asked.last { "again" in it }); played[1].picture()
        // Winding back from there, before carrying on, is the same.
        key(down); until("what's on now", 50) { played.size == 3 }; played[2].picture()
        left(1_500); key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); over(); key(KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_REWIND)
        until("a couple of minutes before", 50) { played.size == 4 }; assertEquals("bbc1 again The first one +57", asked.last { "again" in it }); played[3].picture()
        // And so is starting it from the beginning.
        key(down); until("what's on now", 50) { played.size == 5 }; played[4].picture()
        left(1_500); key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); over(); key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        until("all of it", 50) { played.size == 6 }; assertEquals("bbc1 again The first one +0", asked.last { "again" in it })
    }

    @Test fun `one that stops is started again, then another is tried, saying so`() {
        watching()
        played[0].trouble(Snag.DROPPED)
        assertTrue(banner.up)
        until("the same one again", 100) { played.size == 2 }
        assertEquals("bbc1-1", played[1].stream.id)
        played[1].trouble(Snag.GONE)
        until("the other", 100) { played.size == 3 }
        assertEquals("bbc1-2", played[2].stream.id)
        assertTrue("it may only have been the connection", turnedDown.isEmpty())
        played[2].picture()
        until("but then another would have been no better, so it's remembered") { turnedDown.toList() == listOf("bbc1-1") }
        assertTrue(played[2].loud)
        assertEquals(View.INVISIBLE, menus.visibility)
    }

    /** The same as [pass], with time for what's asked on the way to be answered. */
    private fun along(ms: Long) = repeat((ms / 100).toInt()) { pass(100); Thread.sleep(3) }

    /** Has every go fail with [snag] for [ms], or until it's given up on, and gives how long that was and what was said. */
    private fun without(ms: Long, snag: Snag): Pair<Long, List<String>> {
        val said = LinkedHashSet<String>()
        val dealt = played.toMutableSet()
        var at = 0L
        while (at < ms && Hub.watching) {
            pass(100); at += 100; Thread.sleep(2)
            if (banner.note.isNotEmpty()) said += banner.note
            for (p in played.toList()) if (dealt.add(p)) p.trouble(snag)
        }
        return at to said.toList()
    }

    @Test fun `one whose connection goes is waited for, and is there again when that comes back`() {
        watching(); pass(40_000)
        played[0].trouble(Snag.DROPPED)
        val (_, said) = without(40_000, Snag.UNREACHED)
        assertTrue(Hub.watching); assertEquals(View.INVISIBLE, menus.visibility)
        assertEquals(listOf("It stopped. Starting it again\u2026", "Lost the connection. Trying again\u2026"), said)
        assertEquals("the last picture is still there", 1f, through())
        var had = played.size
        shot("lost")
        until("the next go", 50) { played.size > had && (played.last().stream.id == "bbc1-1" || run { had = played.size; played.last().trouble(Snag.UNREACHED); false }) }
        played.last().picture(); pass(200); assertEquals("", banner.note)
        pass(6_000); assertTrue(Hub.watching && !banner.up && playing.single().loud)
        repeat(20) { looper.idle(); Thread.sleep(10) }; assertTrue("it was nobody's fault: $turnedDown", turnedDown.isEmpty())
    }

    @Test fun `after a minute without a connection it's given up on, and the streams aren't blamed`() {
        watching(); pass(40_000)
        played[0].trouble(Snag.DROPPED)
        val (took, _) = without(120_000, Snag.UNREACHED)
        assertTrue("$took ms", took in 55_000..70_000)
        assertFalse(Hub.watching); assertEquals("Can\u2019t reach your TV provider just now", toast)
        pass(1_000); assertEquals(View.VISIBLE, menus.visibility); assertEquals("nothing is left of it behind them", 0f, through())
        repeat(20) { looper.idle(); Thread.sleep(10) }; assertTrue("$turnedDown", turnedDown.isEmpty())
    }

    @Test fun `without a connection to start with, it's soon given up on`() {
        home(); key(ok)
        until("the first go", 50) { played.isNotEmpty() }; played[0].trouble(Snag.UNREACHED)
        val (took, _) = without(120_000, Snag.UNREACHED)
        assertTrue("$took ms", took in 10_000..25_000); assertFalse(Hub.watching)
        repeat(20) { looper.idle(); Thread.sleep(10) }; assertTrue("$turnedDown", turnedDown.isEmpty())
    }

    @Test fun `what they had wound back to is kept while there's no connection`() {
        guided = true
        watching(); until("its listings") { nav.rows.isNotEmpty() && nav.shows.isNotEmpty() }
        key(KeyEvent.KEYCODE_GUIDE); until("and in the guide") { nav.show != null }; before(nav.show!!); key(ok)
        until("what it showed", 50) { played.size == 2 }; played[1].picture(); pass(70_000)
        played[1].at = 20 * 60_000L; played[1].trouble(Snag.DROPPED)
        until("asked for again", 50) { played.size == 3 }; assertTrue(asked.last { "again" in it }.endsWith("+20"))
        played[2].trouble(Snag.UNREACHED)
        without(30_000, Snag.UNREACHED)
        assertTrue(played.size > 6); assertTrue("never what's on now", played.drop(1).all { it.stream.id == "bbc1-tape" })
        val had = played.size
        until("it's there again", 50) { played.size > had }; played.last().picture()
        assertTrue(asked.last { "again" in it }.endsWith("+20")); assertEquals("bbc1-tape", playing.single().stream.id)
        // Not for ever, though.
        played.last().trouble(Snag.DROPPED); without(90_000, Snag.UNREACHED)
        assertTrue("what's on now has its turn, and its own minute at most: ${played.map { it.stream.id }}", played.any { it.stream.id == "bbc1-1" && it !== played[0] })
    }

    @Test fun `what they were going to put on instead stays up, whatever is said meanwhile`() {
        watching()
        full = true; played[0].trouble(Snag.FULL)
        until("it says so") { banner.note.startsWith("Your TV account is in use") }
        key(above, above); assertEquals("live:c4", banner.about)
        along(3_000); assertTrue(banner.up); assertEquals("live:c4", banner.about); assertEquals("", banner.note)
        full = false; key(ok); until("it's on", 50) { played.lastOrNull()?.stream?.id == "c4-1" }
        // Put off, it goes back to saying what's wrong.
        full = true; played.last().trouble(Snag.FULL); until("it says so") { banner.note.isNotEmpty() }
        key(above); along(2_600); assertEquals("live:bbc1", banner.about); assertEquals("", banner.note)
        key(back); assertEquals("live:c4", banner.about); assertTrue(banner.up && banner.note.startsWith("Your TV account is in use"))
        along(3_000); assertTrue("for as long as it's so", banner.up)
    }

    @Test fun `given up on while they're choosing another, they aren't sent back to the menus`() {
        watching()
        full = true; played[0].trouble(Snag.FULL); key(above); assertEquals("live:itv1", banner.about)
        along(8_000); key(above); along(6_000)
        assertTrue("it has been given up on by now", asked.count { it == "bbc1 chosen" } >= 5 && playing.isEmpty())
        assertTrue(Hub.watching && banner.up); assertEquals("live:c4", banner.about); assertEquals(View.INVISIBLE, menus.visibility)
        // Staying after all is asking for it again.
        full = false; val had = played.size
        key(back); assertEquals("live:bbc1", banner.about); until("it's on again", 50) { played.size == had + 1 }
        assertEquals("bbc1-1", played.last().stream.id); played.last().picture(); pass(6_000); assertTrue(Hub.watching && !banner.up)
        // And going somewhere else is only that.
        full = true; played.last().trouble(Snag.FULL); key(above); along(9_000); key(above); along(6_000); full = false
        val asks = asked.size; key(KeyEvent.KEYCODE_CHANNEL_UP); until("the next", 50) { played.size == had + 2 }
        assertEquals("itv1-1", played.last().stream.id); assertTrue("${asked.drop(asks)}", asked.drop(asks).none { it.startsWith("bbc1 chosen") })
        // With nothing else chosen, giving up is the menus.
        full = true; played.last().trouble(Snag.FULL); until("given up", 100) { !Hub.watching }; pass(500); assertEquals(View.VISIBLE, menus.visibility)
    }

    @Test fun `started again, it still has the subtitles they picked, and another channel doesn't`() {
        watching()
        val picks = TrackSelectionParameters.Builder().setPreferredTextLanguage("en").build()
        played[0].picks = picks
        played[0].trouble(Snag.DROPPED); until("the same one again", 100) { played.size == 2 }
        assertEquals("bbc1-1", played[1].stream.id); assertTrue(picks === played[1].picks)
        played[1].picture(); key(KeyEvent.KEYCODE_CHANNEL_UP); until("the next", 50) { played.size == 3 }; assertNull(played[2].picks)
        played[2].picture(); key(KeyEvent.KEYCODE_CHANNEL_DOWN); until("and back", 50) { played.size == 4 }; assertEquals("bbc1-1", played[3].stream.id); assertNull("they left it", played[3].picks)
    }

    @Test fun `one that keeps stopping gives way to another, even if it plays well in between`() {
        watching()
        repeat(2) { i ->
            pass(40_000); played[i].trouble(Snag.DROPPED)
            until("the same one again", 100) { played.size == i + 2 }; assertEquals("bbc1-1", played[i + 1].stream.id)
            played[i + 1].picture()
        }
        pass(40_000); played[2].trouble(Snag.DROPPED)
        until("the other", 100) { played.size == 4 }; assertEquals("bbc1-2", played[3].stream.id)
        assertTrue("it isn't held against the stream", turnedDown.isEmpty())
        // Now and then is only bad luck.
        played[3].picture(); pass(40_000); played[3].trouble(Snag.DROPPED)
        until("that one again", 100) { played.size == 5 }; assertEquals("bbc1-2", played[4].stream.id)
    }

    /** Three streams, two of them 4K, with the best of them on. */
    private fun inFourK(): Pretend {
        streams = { listOf("$it-4k", "$it-4k2", "$it-hd") }; sharp = setOf("bbc1-4k", "bbc1-4k2")
        behind(); key(ok)
        until("the 4K one") { played.size == 2 }; assertEquals("bbc1-4k", played[1].stream.id)
        played[1].picture(fourK = true); pass(6_000)
        return played[1]
    }

    @Test fun `4K that keeps running dry gives way to HD, and HD is what it starts with for a while`() {
        val best = inFourK()
        best.runsDry(); pass(20_000)
        assertTrue("once is nothing", playing.single() === best && !best.gone)
        best.runsDry()
        until("the HD one, not the next 4K one", 50) { played.size == 3 }
        assertEquals("bbc1-hd", played[2].stream.id)
        assertTrue(best.gone && played[2].loud && Hub.watching)
        played[2].picture(); pass(200); assertTrue(banner.up); assertEquals("Switched to a backup stream", banner.note); shot("fourk-to-hd")
        pass(20_000); assertFalse(banner.up)
        assertTrue("it isn't held against the stream", turnedDown.isEmpty())
        key(KeyEvent.KEYCODE_MEDIA_STOP); pass(1_000); val had = played.size
        key(ok); until("on again", 50) { Hub.watching && playing.any { it.loud } }; pass(2_000)
        assertTrue("HD from the start: ${played.map { it.stream.id }}", played.drop(had - 1).none { it.stream.id in sharp && !it.gone })
        Live.trust(channels.first { it.id == "live:bbc1" })
    }

    @Test fun `4K that stops for a long time isn't waited for`() {
        val best = inFourK()
        best.runsDry(); best.runsDry(still = true)
        until("HD", 50) { played.size == 3 }; assertEquals("bbc1-hd", played[2].stream.id)
        Live.trust(channels.first { it.id == "live:bbc1" })
    }

    @Test fun `one that drops while it's being looked into can still give way to HD later`() {
        val best = inFourK()
        best.runsDry(); best.runsDry(); best.trouble(Snag.DROPPED)
        until("the same one again", 50) { played.size == 3 }; assertEquals("bbc1-4k", played[2].stream.id)
        played[2].picture(fourK = true); pass(3_000)
        played[2].runsDry(); pass(6_000); played[2].runsDry()
        until("HD after all", 50) { played.size == 4 }; assertEquals("bbc1-hd", played[3].stream.id)
        Live.trust(channels.first { it.id == "live:bbc1" })
    }

    @Test fun `with nothing easier to go to, one that runs dry is left to it`() {
        streams = { listOf("$it-1") }
        behind(); key(ok); played[0].picture(); pass(500)
        repeat(3) { played[0].runsDry(); pass(5_000) }
        until("it's looked for", 50) { "bbc1 chosen -bbc1-1" in asked }
        repeat(4) { played[0].runsDry(); pass(5_000); Thread.sleep(20) }
        assertTrue(playing.single() === played[0] && !played[0].gone && Hub.watching)
        assertEquals("asked once, not every time", 1, asked.count { it == "bbc1 chosen -bbc1-1" })
    }

    @Test fun `one the provider turns down for a moment is asked for again, and is the one that plays`() {
        watching()
        played[0].trouble(Snag.REFUSED); until("the same one", 100) { played.size == 2 }; assertEquals("bbc1-1", played[1].stream.id)
        played[1].trouble(Snag.REFUSED); until("and once more", 100) { played.size == 3 }; assertEquals("bbc1-1", played[2].stream.id)
        played[2].picture(); pass(1_000)
        assertEquals("nothing to explain", "", banner.note)
        assertTrue("nor to hold against it", turnedDown.isEmpty())
    }

    @Test fun `turned down for good, another is tried and it says why`() {
        watching()
        repeat(3) { i -> played[i].trouble(Snag.REFUSED); until("another go", 100) { played.size == i + 2 } }
        assertEquals(listOf("bbc1-1", "bbc1-1", "bbc1-1", "bbc1-2"), played.map { it.stream.id })
        until("it's remembered") { turnedDown.toList() == listOf("bbc1-1") }
        played[3].picture(); pass(300)
        assertTrue(banner.up); assertEquals("Switched to a backup stream because the provider refused that one", banner.note); shot("refused")
        pass(6_000); assertFalse(banner.up)
        key(ok); assertEquals("said once", "", banner.note)
    }

    @Test fun `with nothing left to try, the menus come back`() {
        watching()
        streams = { emptyList() }
        played[0].trouble(Snag.BROKEN)
        until("given up", 200) { !Hub.watching }
        pass(500)
        assertEquals(View.VISIBLE, menus.visibility)
        assertTrue(playing.isEmpty())
    }

    @Test fun `a full account is tried for a while`() {
        full = true
        home()
        key(ok)
        until("given up", 200) { !Hub.watching }
        assertEquals(5, asked.count { it.startsWith("bbc1 chosen") })
    }

    @Test fun `another app has the decoder and the sound to itself`() {
        watching()
        c.pause(); looper.idle()
        assertTrue(played[0].gone)
        assertFalse(Hub.watching || awake)
        c.stop()
        pass(2_000)
        assertEquals(1, played.size)
        c.restart().start().resume()
        pass(300)
        assertEquals("the menus are there to come back to", View.VISIBLE, menus.visibility)
        assertEquals(1f, menus.alpha)
    }

    @Test fun `left alone, it isn't interrupted`() {
        watching()
        pass(30 * 60_000)
        assertFalse(played[0].gone)
        assertTrue(played[0].loud)
        assertEquals(1, played.size)
    }

    @Test fun `after hours without a press it asks, and then gives the stream back`() {
        watching()
        pass(3_600_000L - 60_000)
        assertFalse(banner.up)
        pass(61_000)
        assertTrue(banner.up)
        key(right)
        pass(5 * 60_000)
        assertTrue("somebody is there", Hub.watching)
        pass(3_600_000L)
        assertFalse("nobody is", Hub.watching)
        pass(5 * 60_000)
        assertTrue(playing.isEmpty())
    }

    @Test fun `a reminder puts its channel on, whatever is there already`() {
        watching()
        c.pause().newIntent(android.content.Intent(android.content.Intent.ACTION_MAIN).putExtra(HomeActivity.CHANNEL, "film4")).resume()
        until("it's on") { banner.about == "live:film4" && played.size == 2 }
        assertEquals("film4-1", played[1].stream.id)
        assertTrue(played[1].loud && played[0].gone && Hub.watching)
        c.newIntent(android.content.Intent(android.content.Intent.ACTION_MAIN).putExtra(HomeActivity.CHANNEL, "nothing"))
        pass(500)
        assertTrue("one that has gone changes nothing", Hub.watching && !played[1].gone)
    }

    @Test fun `the last channel is a card of its own`() {
        watching()
        key(above, ok); pass(1_000); out(); key(back); pass(500)
        val before = played.size
        key(right, right)
        until("nothing's behind that one", 100) { playing.isEmpty() || played.size > before }
        key(ok)
        assertEquals("live:itv1", banner.about)
        assertTrue(Hub.watching)
    }

    /** The screen as it is, over [behind] where the channel would be. */
    private fun drawn(behind: String?): Bitmap {
        val view = a.window.decorView
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(3) { view.draw(Canvas(b)); pass(300) }
        b.eraseColor(0)
        val c = Canvas(b)
        val still = behind?.let { android.graphics.BitmapFactory.decodeFile(it) }
        if (still != null) {
            c.drawBitmap(still, null, android.graphics.Rect(0, 0, 1920, 1080), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            a.window.setBackgroundDrawable(null)
            find(Backdrop::class.java).visibility = View.INVISIBLE
        }
        view.draw(c)
        if (still != null) find(Backdrop::class.java).visibility = View.VISIBLE
        return b
    }
    private fun shot(name: String, behind: String? = null) {
        val b = drawn(behind)
        File("build/screens").mkdirs()
        File("build/screens/$name-${android.os.Build.VERSION.SDK_INT}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `a channel's own logo is in the corner of its picture, for as long as somebody is watching`() {
        watching(); key(back); pass(500)
        assertFalse(banner.up)
        val red = 0xFFFF0000.toInt()
        val logo = Bitmap.createBitmap(500, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(red) }
        val ident = dev.sysmoon.harbour.core.Ident(left = true, top = true, screen = false, white = false, wide = .16f, x = .04f, y = .04f, opacity = 1f, every = 0, lasts = 20, clear = true, greets = false)
        // Well inside it, as it's never in quite the same place.
        fun at(x: Int, y: Int) = drawn(null).getPixel(x, y)
        assertTrue("nothing yet", at(200, 100) != red)
        played[0].wears(dev.sysmoon.harbour.link.Wears(ident, logo, emptyList()))
        assertEquals(red, at(200, 100)); assertEquals(red, at(90, 90)); assertEquals(red, at(370, 140)); assertTrue(at(400, 100) != red); assertTrue(at(200, 60) != red); assertTrue(at(200, 170) != red)
        shot("channel-logo")
        // In the corner of the home screen it goes with the picture, and when that's over so is the logo.
        played[0].wears(dev.sysmoon.harbour.link.Wears(ident.copy(white = true), logo, emptyList()))
        assertEquals("in white", -1, at(200, 100))
        key(back); pass(1_000); assertTrue(corner.up); assertTrue(at(200, 100) != -1); shot("channel-logo-corner")
        key(back); pass(1_000); shot("channel-logo-gone")
    }

    @Test fun `what's drawn over it`() { watching(); shot("watching") }

    /** Screens to show someone, over pictures from the folder in HARBOUR_STILLS. */
    @Test fun `screens to show`() {
        val stills = System.getenv("HARBOUR_STILLS")
        org.junit.Assume.assumeNotNull(stills)
        val row = listOf(channel("bbc1", "BBC One", "The Repair Shop"), channel("itv1", "ITV1", "Coronation Street"), channel("c4", "Channel 4", "Grand Designs"), channel("bbc2", "BBC Two", "University Challenge"), channel("film4", "Film4", "Local Hero"))
        home()
        Hub.lay(Hub.LIVE, listOf(Row("mine", "Your channels", LiveCards.row(row)), Row("popular", "On now for you", row.reversed())), save = null)
        pass(1_500)
        until("it starts", 100) { playing.isNotEmpty() }
        playing.single().picture()
        shot("show-1", "$stills/p_drama.webp")
        key(ok); pass(400)
        shot("show-3", "$stills/p_drama.webp")
        key(above, ok); pass(400)
        until("the next starts", 50) { playing.singleOrNull()?.stream?.id == "itv1-1" }
        playing.single().picture()
        shot("show-4", "$stills/p_dragon.webp")
        key(back); pass(500); key(left); pass(300); key(left); pass(600)
        shot("show-2", "$stills/p_drama.webp")
        key(KeyEvent.KEYCODE_MENU); pass(500)
        val list = find(dev.sysmoon.harbour.ui.Chooser::class.java)
        repeat(12) { if (list.picked?.id != "live-tv") key(down) }
        shot("show-5")
    }
}
