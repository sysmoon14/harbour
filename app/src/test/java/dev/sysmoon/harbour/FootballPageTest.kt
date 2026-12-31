package dev.sysmoon.harbour

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.bg.Clip
import dev.sysmoon.harbour.bg.Live
import dev.sysmoon.harbour.bg.LivePlayer
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Club
import dev.sysmoon.harbour.core.Cup
import dev.sysmoon.harbour.core.Fans
import dev.sysmoon.harbour.core.Lead
import dev.sysmoon.harbour.core.Line
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Match
import dev.sysmoon.harbour.core.MatchCards
import dev.sysmoon.harbour.core.Scores
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Signal
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.link.Telly
import dev.sysmoon.harbour.link.Updates
import dev.sysmoon.harbour.tv.play.PlaybackState
import dev.sysmoon.harbour.ui.Corner
import dev.sysmoon.harbour.ui.FootballPage
import dev.sysmoon.harbour.ui.GuidePage
import dev.sysmoon.harbour.ui.Tabs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList

/** The football on the TV, driven by the remote: its row on the home screen, the matches, where each is on, and back again. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30, 34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class FootballPageTest {
    private class Pretend(holder: SurfaceHolder, val stream: Stream, private val first: () -> Unit) : Clip(holder) {
        val gone get() = over
        override fun begin() = Unit
        override fun end() = Unit
        fun picture() { showing = true; first() }
        override val signal = Signal(1920, 1080, 50f, 8_200)
    }

    private val looper = shadowOf(Looper.getMainLooper())
    private val played = ArrayList<Pretend>()
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var badges: StandIn
    private fun club(id: String, name: String, short: String = name) = Club(id, name, short, "${badges.url}/$id.png")
    private val league = Cup("PL", "Premier League", "PL")
    private val europe = Cup("CL", "Champions League", "UCL")
    private fun at(day: Long, hour: Int, minute: Int = 0) = LocalDate.now().plusDays(day).atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val clubs by lazy { listOf("Arsenal", "Aston Villa", "Brighton", "Chelsea", "Everton", "Fulham", "Leeds United", "Liverpool", "Newcastle United", "Tottenham Hotspur", "West Ham United").mapIndexed { i, n -> club("${i + 1}", n, n.substringBefore(" United").substringBefore(" Hotspur")) } }
    private val on by lazy { Match("m1", league, System.currentTimeMillis() - 4_000_000, clubs[6], clubs[4], Match.State.ON, "67'", "2", "1", goals = listOf(Match.Goal(true, "D. James 12'"), Match.Goal(true, "J. Piroe 40'"), Match.Goal(false, "B. Beto 55'"))) }
    private val later by lazy { Match("m2", league, at(1, 17, 30), clubs[0], clubs[3]) }
    private val away by lazy { Match("m3", europe, at(3, 20), Club("90", "Internazionale", "Inter", ""), clubs[0]) }
    @Volatile private var league1 = emptyList<Match>()
    @Volatile private var fans = Fans()
    private var clock = 5 * 60_000L
    private val telly = object : Telly {
        override fun shelves() = LiveCards.Shelves(emptyList(), emptyMap())
        override fun favourites() = listOf(LiveCards.channel(0, "bbc1", "BBC One", ""), LiveCards.channel(1, "itv1", "ITV1", ""))
        override fun showing() = emptyMap<String, LiveCards.Showing>()
        override fun popular() = LiveCards.Popular(emptyList(), emptyMap())
        @Volatile var bells = emptyList<LiveCards.Bell>()
        override fun bells() = bells
        override fun stream(id: String, tried: List<String>, chosen: Boolean, most: Int?): Pair<Stream?, Snag?> = Stream("$id-1", "http://tv/$id.ts", "Harbour") to null
        override fun failed(id: String, stream: String) = Unit
        override fun find(text: String) = emptyList<LiveCards.Found>()
        override fun later(id: String) = emptyList<LiveCards.Later>()
        override fun remind(id: String, start: Long, on: Boolean) = Unit
        override fun channel(id: String): Card? = null
        override fun take() = emptyList<LiveCards.Bell>()

        override fun fans() = fans
        override fun kept(cups: List<Cup>) = emptyMap<String, List<Match>>()
        override fun clubs() = clubs
        override fun support(club: String, on: Boolean) { asked += "support $club $on"; fans = fans.copy(clubs = if (on) fans.clubs + club else fans.clubs - club) }
        override fun remind(match: Match, on: Boolean, every: Boolean) {
            asked += "remind ${match.id} $on $every"
            bells = if (on) listOf(LiveCards.Bell(match.id, match.cup.name, match.title, match.kickoff, match.kickoff, match.id, every)) else emptyList()
        }
        override fun scores(cups: List<Cup>, got: (Cup, Scores) -> Unit) { asked += "scores " + cups.joinToString { it.id }; for (c in cups) got(c, Scores(if (c == league) league1 else listOf(away), again = clock)) }
        override fun looking(on: Boolean) { asked += "looking $on" }
        override fun leads(match: Match, together: Int, found: (List<Lead>, Boolean) -> Unit): () -> Unit {
            asked += "leads ${match.id}"
            found(leads.take(2), false); found(leads, true)
            return { asked += "enough" }
        }
        override fun chose(match: Match, channels: List<String>) { asked += "chose ${match.id} ${channels.joinToString()}" }
        override fun onScreen(id: String?, stream: String?, state: PlaybackState, tape: Show?) { asked += "screen $id $stream $state" }
    }
    private val leads = listOf(
        Lead("sky1", "Sky Sports Main Event", 401, "", "Sky\u2019s own guide has Leeds United v Everton at 15:00", 97, "FHD", "UK", Lead.Sort.UK),
        Lead("sky2", "Sky Sports Premier League", 402, "", "It shows the Premier League", 70, "4K", "UK", Lead.Sort.UK),
        Lead("nbc", "USA Network", 0, "", "Its guide says \u201cPremier League: Leeds v Everton\u201d", 88, "HD", "US", Lead.Sort.OTHER),
        Lead("club", "Leeds United TV", 0, "", "A channel for this club", 40, "HD", "UK", Lead.Sort.EVENT))

    private lateinit var c: ActivityController<HomeActivity>
    private val a get() = c.get()

    @Before fun start() {
        Later.start(looper)
        dev.sysmoon.harbour.ui.Glass.behind(null)
        Updates.BASE = "http://127.0.0.1:9"
        badges = StandIn { r -> Answer(200, file = badge(r.path.filter(Char::isDigit).toInt())) }
        Backdrop.make = { _, holder, stream, _, first, _ -> Pretend(holder, stream, first).also { played += it } }
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").commit()
        league1 = listOf(on, later)
        fans = Fans(listOf(league, europe), setOf("1"))
        Hub.live.pretend = telly
        Live.on = false
        bare()
    }

    @After fun stop() {
        if (::c.isInitialized) c.pause().stop().destroy()
        Hub.live.pretend = null
        Backdrop.make = ::LivePlayer
        Hub.prefs.edit().clear().commit()
        badges.close()
    }

    /** A round badge with a stripe down it, put together by hand: Android's own drawing isn't there yet for whoever asks first. */
    private fun badge(n: Int): ByteArray {
        val colours = intArrayOf(0xEF0107, 0x670E36, 0x0057B8, 0x034694, 0x003399, 0x2B2B2B, 0xFFCD00, 0xC8102E, 0x241F20, 0x8FA3C8, 0x7A263A)
        // The first is white all over, as Liverpool's is.
        val c = if (n == 1) 0xFFFFFF else colours[n % colours.size]
        val side = 120
        val rows = ByteArrayOutputStream()
        for (y in 0 until side) { rows.write(0); for (x in 0 until side) {
            val far = kotlin.math.hypot(x - 59.5, y - 59.5)
            val p = if (far > 58) 0 else if (far > 48 || x in 50..69) c else 0xFFFFFF
            rows.write(p shr 16); rows.write(p shr 8); rows.write(p); rows.write(if (far > 58) 0 else 255)
        } }
        val packed = ByteArrayOutputStream().also { o -> java.util.zip.DeflaterOutputStream(o).use { it.write(rows.toByteArray()) } }.toByteArray()
        fun part(name: String, data: ByteArray) = java.nio.ByteBuffer.allocate(data.size + 12).putInt(data.size).put(name.toByteArray()).put(data).putInt(java.util.zip.CRC32().apply { update(name.toByteArray()); update(data) }.value.toInt()).array()
        val head = java.nio.ByteBuffer.allocate(13).putInt(side).putInt(side).put(byteArrayOf(8, 6, 0, 0, 0)).array()
        return byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + part("IHDR", head) + part("IDAT", packed) + part("IEND", ByteArray(0))
    }

    private fun home() {
        c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        until("the row is there", 100) { Hub.shelves[Hub.LIVE].getOrNull(1)?.cards.orEmpty().size > 1 }
        key(above, above, down, right, down)
    }
    private fun pass(ms: Long) = looper.idleFor(Duration.ofMillis(ms))
    private fun until(what: String, step: Long = 0, ok: () -> Boolean) {
        repeat(PATIENCE) { if (step > 0) pass(step) else looper.idle(); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("Never happened: $what. Asked: $asked. Played: ${played.map { it.stream.id }}. Rows: ${Hub.shelves[Hub.LIVE].map { r -> r.title + r.cards.map { it.title } }}")
    }
    private fun key(vararg codes: Int) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        a.dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0))
    }
    /** Back, for as long as it takes to leave the channel: the first only clears what's in front of it. */
    private fun out() { if (find(dev.sysmoon.harbour.ui.Banner::class.java).up) key(back); key(back) }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val above = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK
    /** As Android has it, when this is what's on the screen already: all three at once. */
    private fun goHome() { c.pause().newIntent(Intent(Intent.ACTION_MAIN)).resume(); pass(500) }

    private fun <T : View> find(type: Class<T>): T = seek(a.window.decorView, type)!!
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    private val menus: View get() = generateSequence<View>(find(Tabs::class.java)) { it.parent as? View }.elementAt(2)
    private val page get() = find(FootballPage::class.java)
    private val nav get() = Hub.live.matches.nav
    private val playing get() = played.filterNot { it.gone }
    private val row get() = Hub.shelves[Hub.LIVE].first { it.id == "football" }.cards
    /** At a match, from its card. */
    private fun opened() { home(); key(down, ok); until("where it's on", 50) { nav.leads.size == 4 } }

    private fun shot(name: String) {
        val view = a.window.decorView
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        // The badges are asked for as they're first drawn.
        repeat(6) { view.draw(Canvas(b)); pass(300); Thread.sleep(60) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name-${android.os.Build.VERSION.SDK_INT}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `there's a row of matches under your channels, and a press on one is where it's on`() {
        home()
        assertEquals(listOf("Your channels", "Sport"), Hub.shelves[Hub.LIVE].map { it.title })
        assertEquals(listOf("Leeds 2\u20131 Everton", "Arsenal v Chelsea", "Inter v Arsenal", "All sport"), row.map { it.title })
        assertEquals("2\u20131 \u00b7 67'", row[0].now)
        key(down); pass(500); shot("football-row")
        key(ok)
        assertTrue(page.open); assertEquals(on, nav.match)
        until("where it's on", 50) { nav.leads.size == 4 }
        assertEquals("Watch \u00b7 Sky Sports Main Event", nav.tabs.single().name)
        shot("football-match")
        key(back); assertTrue("to the matches, on that one", page.open && nav.match == null)
        key(back); pass(1_000)
        assertFalse(page.open); assertEquals(View.VISIBLE, menus.visibility); assertEquals(1f, menus.alpha)
        assertTrue("nothing more is looked for", "enough" in asked); assertEquals("looking false", asked.last { it.startsWith("looking") })
    }

    @Test fun `all of the matches`() {
        home(); key(down, right, right, right, ok)
        assertEquals("My teams", nav.tabs[nav.tab].name)
        key(right); assertEquals("Today", nav.tabs[nav.tab].name); shot("football-today")
        key(down); assertEquals(on, nav.shown); shot("football-on")
        key(above, right); assertEquals("Premier League", nav.tabs[nav.tab].name); key(down, down); assertEquals(later, nav.shown); shot("football-league")
        key(above, above, right, right); assertTrue(nav.wanting)
        until("the clubs come", 20) { nav.lines.isNotEmpty() }
        key(down, right); assertEquals("Aston Villa", nav.pointed?.name); shot("football-clubs")
        key(ok); assertEquals("Aston Villa", nav.club?.name); shot("football-club")
        key(ok); until("it's one of yours") { "support 2 true" in asked && "2" in nav.mine }
        assertEquals("Remove from your teams", nav.tabs.single().name)
        key(back, back); pass(500); assertFalse(page.open)
    }

    @Test fun `watching one, Back is to the match with it in the corner, and up and down are the other channels that may have it`() {
        opened(); key(ok); pass(500)
        assertFalse(page.open); assertEquals(View.INVISIBLE, menus.visibility)
        assertTrue("chose m1 sky1, sky2, nbc, club" in asked)
        until("it starts", 50) { played.size == 1 }; played[0].picture(); looper.idle()
        assertTrue(played[0].loud); assertTrue(asked.toString(), "screen sky1 sky1-1 PLAYING" in asked)
        key(above, ok); until("the next", 50) { played.size == 2 }; assertEquals("sky2-1", played[1].stream.id); played[1].picture()
        out(); pass(500)
        assertTrue(page.open && Hub.watching && playing.single() === played[1] && played[1].loud); assertEquals("on the one it was on", "sky2", nav.lead?.id); assertEquals("Sky Sports Premier League", page.corner)
        shot("football-back")
        key(ok); pass(300); assertTrue("which is all of it again", !page.open && Hub.watching && played.size == 2)
        out(); pass(500); assertTrue("and back", page.open); assertEquals("sky2", nav.lead?.id)
        key(down, ok); until("another", 50) { played.size == 3 }; assertEquals("nbc-1", played[2].stream.id); played[2].picture()
        out(); pass(300); key(back); assertEquals("the matches", null, nav.match); assertTrue(page.open)
        key(back); pass(500); assertFalse(page.open); assertEquals(View.VISIBLE, menus.visibility); assertEquals(1f, menus.alpha)
        assertTrue("still going", find(Corner::class.java).up && played[2].loud)
        key(down, above); assertEquals("and the menus are as they were", Hub.shelves[Hub.LIVE][1].id, "football")
    }

    @Test fun `stopping one is back to the match, for trying another`() {
        opened(); key(ok); pass(500); until("it starts", 50) { played.size == 1 }; played[0].picture()
        key(KeyEvent.KEYCODE_MEDIA_STOP); pass(500)
        assertTrue(page.open && playing.isEmpty() && !Hub.watching); assertEquals("sky1", nav.lead?.id); assertEquals("screen null null IDLE", asked.last { it.startsWith("screen") })
        key(back, back); pass(500); assertFalse(page.open); assertEquals(View.VISIBLE, menus.visibility)
    }

    @Test fun `Home from one watched like that is the menus, with it in the corner`() {
        opened(); key(ok); pass(300); until("it starts", 50) { played.size == 1 }; played[0].picture()
        goHome(); assertTrue(find(Corner::class.java).up && Hub.watching && !page.open); assertEquals(View.VISIBLE, menus.visibility)
        key(ok); pass(300); assertTrue("the football, with it in the corner", page.open && page.corner == "Sky Sports Main Event" && played[0].loud)
        shot("football-corner")
        key(back, back); pass(300); assertFalse(page.open); assertTrue(find(Corner::class.java).up && played[0].loud)
        goHome(); out(); key(back); pass(500)
        assertTrue("it's not from the match any more", !page.open && !Hub.watching); assertEquals(View.VISIBLE, menus.visibility)
    }

    @Test fun `the guide takes its place, and the other way about, with nothing showing between`() {
        opened(); shot("football-found"); assertEquals(View.INVISIBLE, menus.visibility)
        key(KeyEvent.KEYCODE_GUIDE); looper.idle(); assertFalse(page.open); assertTrue(find(GuidePage::class.java).open); assertEquals(View.INVISIBLE, menus.visibility)
        key(back); pass(500); assertEquals(View.VISIBLE, menus.visibility)
    }

    @Test fun `a reminder for one that's still to come, then for every one of theirs, then none`() {
        home(); key(down, right, ok); assertEquals(later, nav.match); assertEquals("remind", nav.tabs[nav.tab].id)
        until("where it's on", 50) { nav.leads.size == 4 }; shot("football-coming")
        key(ok); until("once") { "remind m2 true false" in asked && nav.tabs[1].name == "Reminder set" }
        key(ok); until("each") { "remind m2 true true" in asked && nav.tabs[1].name == "Reminded of every match" }
        key(ok); until("none") { "remind m2 false true" in asked && nav.tabs[1].name == "Remind me" }
    }

    @Test fun `Home held on a goal is that match, over whatever's on`() {
        home(); key(ok); pass(300); until("it starts", 50) { played.size == 1 }; played[0].picture()
        c.newIntent(Intent(Intent.ACTION_MAIN).putExtra(HomeActivity.MATCH, "m1")); pass(300)
        assertTrue(page.open && nav.match == on && page.corner == "BBC One" && played[0].loud)
        key(back, back); pass(300); assertTrue("back to the channel", !page.open && played[0].loud); assertEquals(View.INVISIBLE, menus.visibility)
        c.newIntent(Intent(Intent.ACTION_MAIN).putExtra(HomeActivity.MATCH, "gone")); pass(300)
        assertTrue("one nobody lists any more", page.open && nav.match == null)
    }

    @Test fun `new scores come by themselves, and the row can be turned off`() {
        clock = 30_000
        home()
        league1 = listOf(on.copy(homeScore = "3"), later)
        until("the score has changed", 1_000) { row[0].now.startsWith("3") }
        val times = asked.count { it.startsWith("scores") }
        Hub.live.matchRow = false; pass(1_000)
        assertEquals(listOf(""), Hub.shelves[Hub.LIVE].map { it.title }); assertEquals("there's still a way to it", MatchCards.ALL, Hub.shelves[Hub.LIVE][0].cards.last().id)
        pass(180_000); assertEquals("and nobody is asked", times, asked.count { it.startsWith("scores") })
    }

    @Test fun `with nothing on there's no row but still a way to it, and with nothing followed there's neither`() {
        league1 = emptyList(); fans = Fans(listOf(league))
        c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        until("a way to it", 100) { Hub.cards(Hub.LIVE).lastOrNull()?.id == MatchCards.ALL }; assertEquals(1, Hub.shelves[Hub.LIVE].size); val along = Hub.cards(Hub.LIVE).size - 1
        key(above, above, down, right, down); repeat(along) { key(right) }; key(ok); pass(500); assertTrue(page.open && nav.lines.isEmpty()); shot("football-none")
        key(down); assertTrue(nav.choosing); key(back); pass(500); assertFalse(page.open)
        fans = Fans(); Hub.live.changed(); until("no football", 100) { Hub.shelves[Hub.LIVE].flatMap { it.cards }.none { it.id == MatchCards.ALL } }
    }

    @Test fun `a race, and a day of cricket`() {
        val racing = Cup("F1", "Formula 1", "F1", football = false); val cricket = Cup("CR", "Cricket", football = false)
        val race = Match("r1", racing, System.currentTimeMillis() - 600_000, Club("f1", "Bahrain Grand Prix"), Club("", ""), Match.State.ON, "Lap 9", note = "Race")
        val test = Match("t1", cricket, System.currentTimeMillis() - 500_000, Club("90", "England"), Club("91", "India"), Match.State.ON, "Day 2", "312 & 45/2", "287", note = "2nd Test")
        fans = Fans(listOf(league, racing)); league1 = listOf(race, test)
        home()
        assertEquals(listOf("Bahrain Grand Prix", "England v India"), row.take(2).map { it.title }); assertEquals("Lap 9", row[0].now)
        assertEquals("neither has badges, and they aren't the same picture", 2, row.take(2).map { it.picture }.distinct().size)
        key(down); pass(500); shot("sport-row")
        key(ok); assertEquals(race, nav.match); until("where it's on", 50) { nav.leads.size == 4 }; shot("sport-race")
        key(back, above, down); pass(300); shot("sport-list")
        key(back); pass(500); assertFalse(page.open)
    }
}
