package dev.sysmoon.harbour

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.core.About
import dev.sysmoon.harbour.core.Actor
import dev.sysmoon.harbour.core.Camera
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Chip
import dev.sysmoon.harbour.core.Copy
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Episode
import dev.sysmoon.harbour.core.Extra
import dev.sysmoon.harbour.core.Focus
import dev.sysmoon.harbour.core.Group
import dev.sysmoon.harbour.core.GuideWords
import dev.sysmoon.harbour.core.HomeNav
import dev.sysmoon.harbour.core.House
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Series
import dev.sysmoon.harbour.core.SiloFacts
import dev.sysmoon.harbour.core.Song
import dev.sysmoon.harbour.core.Weather
import dev.sysmoon.harbour.core.Zone
import dev.sysmoon.harbour.link.Listings
import dev.sysmoon.harbour.link.MusicLink
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.ui.Board
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.Cut
import dev.sysmoon.harbour.ui.Desk
import dev.sysmoon.harbour.ui.DetailsPage
import dev.sysmoon.harbour.ui.Dock
import dev.sysmoon.harbour.ui.Drawn
import dev.sysmoon.harbour.ui.Fitting
import dev.sysmoon.harbour.ui.FocusBoard
import dev.sysmoon.harbour.ui.GalleryBoard
import dev.sysmoon.harbour.ui.Glass
import dev.sysmoon.harbour.ui.GuidePage
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Pictures
import dev.sysmoon.harbour.ui.Room
import dev.sysmoon.harbour.ui.Shot
import dev.sysmoon.harbour.ui.Skin
import dev.sysmoon.harbour.ui.TopBar
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadPoolExecutor
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The skins that lay the home screen out for themselves, with something on every tab. Pictures of them go to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class LayoutsTest {
    private val looper = shadowOf(Looper.getMainLooper())

    @Before fun later() {
        Later.start(looper)
        Hub.askWho = false
        Hub.prefs.edit().putString("bg.mode", "PLAIN").commit()
        bare()
        Hub.house.heard(emptyList<Chip>(), emptySet())
        Glass.behind(null)
    }

    /** The next test, in this class or any other, starts in the first one. */
    @After fun undressed() { Hub.prefs.edit().remove(Skin.KEY).commit(); Kit.dress(false) }

    private fun HomeActivity.key(vararg codes: Int, holdMs: Long = 40) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); if (holdMs >= 500) dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1)); dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
        looper.idleFor(Duration.ofMillis(60))
    }

    private fun quiet() = (Hub.pictures as ThreadPoolExecutor).let { it.activeCount == 0 && it.queue.isEmpty() }

    private fun drawn(view: View): Bitmap {
        looper.idleFor(Duration.ofSeconds(1))
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        // Pictures are made by a worker, and asking for one is part of drawing.
        var still = 0
        for (i in 0 until 60) { view.draw(Canvas(b)); Thread.sleep(25); looper.idleFor(Duration.ofMillis(300)); if (quiet()) still++ else still = 0; if (still > 3) break }
        b.eraseColor(0)
        view.draw(Canvas(b))
        return b
    }

    private fun shot(view: View, name: String) = drawn(view).also { b ->
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun inside(skin: Skin, act: (HomeActivity, View) -> Unit) {
        Hub.prefs.edit().putString(Skin.KEY, skin.id).commit()
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        assertSame(skin, Skin.chosen)
        Shown.fill()
        act(c.get(), c.get().window.decorView)
        c.pause().stop().destroy()
    }

    @Test fun focus() = inside(Skin.FOCUS) { a, root ->
        shot(root, "focus-home")
        a.key(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT); shot(root, "focus-along")
        a.key(KeyEvent.KEYCODE_DPAD_DOWN); shot(root, "focus-next")
        a.key(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP); shot(root, "focus-tabs")
        a.key(KeyEvent.KEYCODE_DPAD_RIGHT); shot(root, "focus-live")
        a.key(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN); shot(root, "focus-room")
        a.key(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN); shot(root, "focus-apps")
        a.key(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN); shot(root, "focus-apps-second")
        a.key(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN); shot(root, "focus-apps-inputs")
    }

    /** The apps are all there at once, so an arrow goes to whatever is that way, and takes an app that's being moved with it. */
    private fun apps(skin: Skin, across: Int) = inside(skin) { a, root ->
        val nav = HomeActivity::class.java.getDeclaredField("nav").apply { isAccessible = true }.get(a) as HomeNav
        val down = KeyEvent.KEYCODE_DPAD_DOWN; val up = KeyEvent.KEYCODE_DPAD_UP; val right = KeyEvent.KEYCODE_DPAD_RIGHT; val ok = KeyEvent.KEYCODE_DPAD_CENTER
        val (there, next, into) = if (skin === Skin.GALLERY) Triple(KeyEvent.KEYCODE_DPAD_LEFT, down, right) else Triple(up, right, down)
        a.key(there); repeat(6) { if (nav.tab != Hub.APPS) a.key(next) }; a.key(into)
        assertEquals(Hub.APPS to Focus(Zone.RAIL, 0), nav.tab to nav.focus)
        a.key(right, down); assertEquals("one line down is so many along", across + 1, nav.card)
        val mine = Hub.cards(Hub.APPS); val list = seek(root, Chooser::class.java)!!
        a.key(ok, holdMs = 700); assertTrue(list.open); a.key(ok); assertFalse(list.open); shot(root, "${skin.id}-apps-moving")
        // As they are on the screen, since none of these is really on this TV.
        @Suppress("UNCHECKED_CAST") fun order() = (HomeActivity::class.java.getDeclaredField("shown").apply { isAccessible = true }.get(a) as Array<List<Row>>)[Hub.APPS][0].cards.map { it.title }
        a.key(down, right)
        val to = 2 * across + 2
        assertEquals("a line down and one along", mine[across + 1].title, order()[to]); assertEquals("the highlight went with it", to, nav.card)
        assertEquals("and nothing else changed places", mine.filter { it.kind == CardKind.APP }.map { it.title } - mine[across + 1].title, order() - mine[across + 1].title)
        a.key(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN); assertEquals("not off the end of them, nor in among the inputs", 0, nav.shelf)
        shot(root, "${skin.id}-apps-moved"); a.key(ok)
        // On to the inputs, which are a row of their own, and back.
        repeat(3) { if (nav.shelf == 0) a.key(down) }; assertEquals(1, nav.shelf); shot(root, "${skin.id}-apps-inputs"); a.key(up); assertEquals(0, nav.shelf)
    }
    @Test fun `apps in Focus`() = apps(Skin.FOCUS, FocusBoard.APPS)
    @Test fun `apps in Gallery`() = apps(Skin.GALLERY, GalleryBoard.APPS)

    private val evening = java.time.LocalDate.of(2026, 6, 10).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val quarter = evening + 20 * 3_600_000L + 14 * 60_000L

    /** The guide as [skin] has it, with nothing in the corner and then with something. */
    private fun guide(skin: Skin, name: String = skin.id) {
        Hub.prefs.edit().putString(Skin.KEY, skin.id).commit()
        Kit.load(Hub.app)
        Kit.dress(false)
        val desk = Listings({ error("Nobody asked") }, { quarter })
        val all = Shown.guide(evening)
        val lists = listOf(Group("mine", "Your channels", 9), Group("recent", "Recently watched", 4), Group("all", "All channels", 212), Group("film", "Films", 12), Group("sport", "Sport", 20), Group("news", "News", 9), Group("kids", "Children", 14))
        val page = GuidePage(Hub.app, desk, Hub.art) { quarter }
        page.belled = { s, p -> if (p.start > quarter && s.id == "s1") GuideWords.Bell.ONCE else GuideWords.Bell.NONE }
        desk.nav.setLists(lists)
        desk.nav.setRows(all.map { it.first })
        desk.nav.setShows(all.associate { it.first.key to it.second }, all = true)
        page.show()
        fun go(vararg d: Dir) { d.forEach { assertTrue(desk.nav.move(it)) }; page.lay() }
        go(Dir.DOWN); shot(page, "$name-guide")
        page.corner = "BBC Two"; page.through = .4f
        go(Dir.DOWN, Dir.RIGHT); shot(page, "$name-guide-corner")
        go(Dir.DOWN, Dir.DOWN, Dir.DOWN, Dir.RIGHT); shot(page, "$name-guide-down")
        page.corner = null
        desk.nav.choose(true); page.lay(); shot(page, "$name-guide-lists")
        // Every list and every channel can be got to, whichever way they go.
        val (next, into) = if (skin === Skin.GALLERY) Dir.DOWN to Dir.RIGHT else Dir.RIGHT to Dir.DOWN
        repeat(lists.size - 1) { go(next) }
        assertFalse(desk.nav.move(next)); assertEquals("kids", desk.nav.group!!.id)
        go(into); assertFalse(desk.nav.choosing)
        while (desk.nav.row < all.lastIndex) { go(Dir.DOWN); assertTrue(desk.nav.row in desk.nav.top until desk.nav.top + desk.nav.fits) }
        shot(page, "$name-guide-end")
    }
    @Test fun `the guide in Focus`() = guide(Skin.FOCUS)
    @Test fun `the guide in Gallery`() = guide(Skin.GALLERY)
    @Test fun `the guide in the first skin`() = guide(Skin.HARBOUR)

    /** A film's page and a show's as [skin] has them, with all there can be on each. */
    private fun titles(skin: Skin, name: String = skin.id) {
        Hub.prefs.edit().putString(Skin.KEY, skin.id).commit()
        Kit.load(Hub.app)
        val held = HashMap<String, Bitmap?>()
        fun picture(url: String) = held.getOrPut(url) { android.graphics.BitmapFactory.decodeFile(url) }
        val page = DetailsPage(Hub.app, Hub.art, ::picture) { true }
        Kit.dress(false); page.dress()
        val (film, show) = Shown.rows(Hub.LIBRARY)[0].cards
        val like = Shown.rows(Hub.LIBRARY).drop(1).flatMap { it.cards }.distinctBy { it.id }
        val cast = listOf("Ada Vale", "Bo Marsh", "Cleo Hart", "Dan Osei", "Edie Lund", "Finn Adair", "Greta Moss", "Hal Brandt-Williamson").mapIndexed { i, n -> Actor("$i", n, "The Keeper $i", "") }
        val about = About("1", "movie", film.title, 2024, 9_960.0, 0.0, "12A", listOf("Science fiction", "Adventure"), overview = "He joins those who live in the desert, and has to choose between the one he loves and everything that has been foretold. What he does about it changes a good deal for everyone, not all of it for the better, and there is more of it still to come than anybody there would like.",
            score = "8.5", quality = listOf("4K", "Dolby Vision", "Atmos"), cast = cast, crew = cast.take(2), extras = listOf(Extra("x", "trailer", "Trailer", 140.0), Extra("y", "behind_the_scenes", "In the sand", 900.0)),
            copies = listOf(Copy("9", "4K", "41.8 GB", listOf("English, Atmos"), listOf("English", "French")), Copy("10", "1080p", "9.2 GB", listOf("English, 5.1"), listOf("English"))), lines = listOf("Released on 1 March 2024", "Longshore Films"), loved = true, rated = 0)
        val all = listOf(DetailsPage.Button("play", "Resume", DetailsPage.PLAY), DetailsPage.Button("start", "From the start", "again"), DetailsPage.Button("trailer", "Trailer", "film"), DetailsPage.Button("want", "Watchlist", "plus"), DetailsPage.Button("seen", "Mark as watched", "tick"),
            DetailsPage.Button("love", "Favourite", "heart", quiet = true, on = true), DetailsPage.Button(DetailsPage.RATE, "Rate it", "star", quiet = true), DetailsPage.Button("more", "", "more"))
        fun go(vararg d: Dir) = d.forEach { assertTrue("$it", page.move(it)) }
        val f = page.open(film.copy(silo = SiloFacts("1", "movie")), picture(film.art))
        f.about = about; f.told = true; f.alike = like; f.going = "Leaves on Friday"
        page.buttons(f, all); page.lay(f); shot(page, "$name-film")
        // To each of them in turn, and on to the rows from there.
        val on = if (skin === Skin.GALLERY) Dir.DOWN else Dir.RIGHT
        repeat(6) { go(on) }
        assertEquals(DetailsPage.RATE, (page.pick as DetailsPage.Pick.Do).id)
        f.stars = 7; page.invalidate(); shot(page, "$name-film-rate"); f.stars = null
        go(on); assertEquals("more", (page.pick as DetailsPage.Pick.Do).id)
        go(if (skin === Skin.GALLERY) Dir.RIGHT else Dir.DOWN)
        assertTrue(page.pick is DetailsPage.Pick.Person); shot(page, "$name-film-cast")
        go(Dir.DOWN, Dir.DOWN, Dir.RIGHT); assertTrue(page.pick is DetailsPage.Pick.Title); shot(page, "$name-film-alike")
        go(Dir.DOWN); assertTrue(page.pick is DetailsPage.Pick.Take)
        go(Dir.UP, Dir.UP, Dir.UP, Dir.UP); assertEquals("more", (page.pick as DetailsPage.Pick.Do).id)

        val s = page.open(show.copy(silo = SiloFacts("2", "series", "2")), picture(show.art))
        s.about = about.copy(type = "series", title = show.title, series = 2, extras = emptyList(), copies = emptyList()); s.told = true; s.alike = like
        s.seasons = listOf(Series(1, count = 9, seen = 9), Series(2, count = 10, seen = 3)); s.season = s.seasons[1]
        s.episodes = (1..8).map { Episode("e$it", 2, it, "Part $it", "The boat comes in with nobody aboard, and part $it is about finding out why. The keeper has seen it before, a long time ago.", "3 May 2024", 2_700.0, like[it % like.size].art, seen = it < 4, at = if (it == 4) 900.0 else 0.0) }
        page.buttons(s, listOf(all[0].copy(label = "Resume episode 4"), all[1], DetailsPage.Button("mix", "Shuffle", "shuffle")) + all.drop(3).filter { it.id != "seen" })
        page.lay(s); page.episode(s, 3); shot(page, "$name-show")
        go(if (skin === Skin.GALLERY) Dir.RIGHT else Dir.DOWN); assertTrue(page.pick is DetailsPage.Pick.Watch); shot(page, "$name-show-episodes")
        assertTrue(page.back()); assertTrue(page.back()); assertSame(f, page.now); assertFalse(page.back())
    }
    @Test fun `a title in Focus`() = titles(Skin.FOCUS)
    @Test fun `a title in Gallery`() = titles(Skin.GALLERY)
    @Test fun `a title in the first skin`() = titles(Skin.HARBOUR)

    /** The tabs that only somebody with music or a gaming PC has, a song playing, and a room with all there can be in it. */
    private fun rest(skin: Skin, make: () -> Board, name: String = skin.id) {
        Hub.prefs.edit().putString(Skin.KEY, skin.id).commit()
        Kit.load(Hub.app); Kit.dress(false)
        val board = make().also { it.dress(); it.time = "20:54"; it.day = "Wed 10 Jun" }
        val song = MusicLink.Showing("den", Song("1", "u", "The Long Way Round the Harbour", "The Pilots", Shown.painted("tune9", 500, 500, 0xFF6B2E5B.toInt()), 240), true, false, listOf("den"), "Den", null, false, 0, 80.0, android.os.SystemClock.uptimeMillis())
        fun show(tab: Int, focus: Focus, shelf: Int = 0, at: Int = 0, corner: Boolean = false, tune: MusicLink.Showing? = song) {
            val rows = Shown.rows(tab)
            board.show(Desk(Hub.TABS, emptySet(), tab, focus, rows, shelf, at, rows[shelf].cards[at], null, Weather("rain", "9\u00b0"), true, false, "Den", emptyList(), "", tune, null, corner, moving = false, lines = tab == Hub.APPS, places = rows.map { 0 }), jump = true)
        }
        show(Hub.MUSIC, Focus(Zone.RAIL, 1), at = 1); shot(board, "$name-tab-music")
        show(Hub.MUSIC, Focus(Zone.CORNER, 0)); shot(board, "$name-tab-song")
        show(Hub.GAMES, Focus(Zone.RAIL, 0), tune = null); shot(board, "$name-tab-games")
        show(Hub.APPS, Focus(Zone.RAIL, 1), at = 1, corner = true, tune = null); shot(board, "$name-tab-apps")
        // One row to a tab has the room for larger ones.
        show(Hub.LIVE, Focus(Zone.RAIL, 1), at = 1, tune = null); shot(board, "$name-tab-live")

        Hub.house.heard(emptyList<Chip>(), emptySet())
        fun chip(id: String, name: String, state: String, more: String = "") = House.chip(JSONObject("""{"entity_id":"$id","state":"$state","attributes":{"friendly_name":"Den $name"$more}}"""), "Den")
        val chips = listOf(chip("light.a", "Lamp", "on", ""","brightness":102,"supported_color_modes":["color_temp"]"""), chip("light.b", "Ceiling", "off"), chip("climate.c", "Heating", "heat", ""","current_temperature":20.8,"temperature":21,"hvac_action":"heating""""), chip("cover.d", "Blind", "open"),
            chip("switch.e", "Fan", "on"), chip("light.f", "Shelves with the long name", "on"), chip("switch.g", "Fire", "off"), chip("light.h", "Desk", "on", ""","brightness":240,"supported_color_modes":["brightness"]"""))
        val cameras = listOf(Camera("camera.a", "Front door", true, true), Camera("camera.b", "Garden", false, true), Camera("camera.c", "Garage", true, false))
        for ((what, at) in listOf("" to 0, "-tune" to 1, "-camera" to 2)) {
            val view = object : dev.sysmoon.harbour.ui.Layer(Hub.app) {
                val look = Fitting.of(skin.plan, this)!!
                override fun paint(c: Canvas) { c.drawColor(Kit.skin.page); look.draw(c, Room("Den", "[OK] Turn off   Hold [OK] Dim", false, false, chips.chunked(look.columns), if (at == 0) 5 else -1, if (at == 1) 1 else -1, if (at == 2) 1 else -1, null, song, cameras, ""), 1f) }
            }
            shot(view, "$name-den$what")
        }
    }
    @Test fun `the rest of Focus`() = rest(Skin.FOCUS, { FocusBoard(Hub.app, Hub.art) })
    @Test fun `the rest of Gallery`() = rest(Skin.GALLERY, { GalleryBoard(Hub.app, Hub.art) })

    /** Wherever a skin puts a thing, it's there to be got to with the arrows, and does what it does in the first one. */
    private fun works(skin: Skin) = inside(skin) { a, root ->
        val nav = HomeActivity::class.java.getDeclaredField("nav").apply { isAccessible = true }.get(a) as HomeNav
        val list = seek(root, Chooser::class.java)!!
        val page = seek(root, DetailsPage::class.java)!!
        val dock = seek(root, Dock::class.java)!!
        val chance = java.util.Random(7)
        val arrows = intArrayOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN)
        val b = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        /** Any old way, for as long as it takes, drawing it now and then as a TV would. */
        fun to(what: String, there: () -> Boolean) {
            for (i in 0 until 4_000) { if (there()) return; a.key(arrows[chance.nextInt(4)]); if (i % 40 == 0) root.draw(Canvas(b).apply { scale(.25f, .25f) }) }
            fail("${skin.label}: never got to $what")
        }
        fun on(zone: Zone, index: Int) = nav.focus == Focus(zone, index)
        val ok = KeyEvent.KEYCODE_DPAD_CENTER
        fun leave(how: String, gone: () -> Boolean) { repeat(3) { if (!gone()) a.key(KeyEvent.KEYCODE_BACK) }; assertTrue("${skin.label}: still in $how", gone()) }
        shot(root, "walk-${skin.id}")

        to("the gear") { on(Zone.TOP, TopBar.SETTINGS) }
        a.key(ok); assertTrue(list.open); assertEquals("skin", list.also { l -> repeat(12) { if (l.picked?.id != "skin") a.key(KeyEvent.KEYCODE_DPAD_DOWN) } }.picked?.id)
        leave("the settings") { !list.open }
        for (tab in listOf(Hub.LIVE, Hub.APPS, Hub.LIBRARY)) to(Hub.TABS[tab]) { nav.tab == tab && nav.focus.zone == Zone.RAIL }
        to("the last thing on a row") { nav.focus.zone == Zone.RAIL && nav.tab == Hub.LIBRARY && nav.card == Hub.shelves[Hub.LIBRARY][nav.shelf].cards.lastIndex }
        to("the first thing there is") { nav.focus.zone == Zone.RAIL && nav.tab == Hub.LIBRARY && nav.shelf == 0 && nav.card == 0 }
        a.key(KeyEvent.KEYCODE_MENU); assertTrue(list.open); leave("the settings") { !list.open }
        to("the room") { nav.focus.zone == Zone.ROOM }
        assertTrue(dock.up); leave("the room") { !dock.up }
        to("who's watching") { on(Zone.TOP, TopBar.WHO) }
        to("search") { on(Zone.TOP, TopBar.FIND) }
        to("the screensaver") { on(Zone.TOP, TopBar.REST) }
        assertFalse(page.open)
    }
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    @Test fun `everything works in Focus`() = works(Skin.FOCUS)
    @Test fun `everything works in Gallery`() = works(Skin.GALLERY)
    @Test fun `everything works in the first skin`() = works(Skin.HARBOUR)

    @Test fun gallery() = inside(Skin.GALLERY) { a, root ->
        shot(root, "gallery-home")
        a.key(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT); shot(root, "gallery-along")
        a.key(KeyEvent.KEYCODE_DPAD_DOWN); shot(root, "gallery-next")
        a.key(KeyEvent.KEYCODE_DPAD_LEFT); shot(root, "gallery-side")
        a.key(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT); shot(root, "gallery-live")
        a.key(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT); shot(root, "gallery-apps")
        a.key(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN); shot(root, "gallery-room")
        a.key(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER); shot(root, "gallery-menu")
    }

    /** From one to the next, a moment at a time: it's the same picture the whole way, with more and more of it to be seen. */
    @Test fun `a picture opens out in Gallery`() = inside(Skin.GALLERY) { a, root ->
        drawn(root)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 0)); a.dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, 0))
        for (i in 0..6) {
            b.eraseColor(0); root.draw(Canvas(b)); File("build/screens/gallery-opening-$i.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            looper.idleFor(Duration.ofMillis(90))
        }
    }

    /** Nothing more is fetched while this goes on. */
    private fun held(act: () -> Unit) {
        val go = CountDownLatch(1)
        repeat((Hub.pictures as ThreadPoolExecutor).corePoolSize) { Hub.pictures.execute { go.await() } }
        try { act() } finally { go.countDown() }
    }

    /** Whichever way an arrow goes, what it comes to was fetched before it was pressed. */
    private fun waiting(skin: Skin) = inside(skin) { a, root ->
        val nav = HomeActivity::class.java.getDeclaredField("nav").apply { isAccessible = true }.get(a) as HomeNav
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        var frame = 0
        // The tabs are first, and the library is where there's more than one row.
        for (i in 0 until 9) if (nav.focus.zone != Zone.RAIL || nav.tab != Hub.LIBRARY) a.key(if (nav.focus.zone != Zone.TABS) KeyEvent.KEYCODE_BACK else if (nav.tab == Hub.LIBRARY) (if (skin === Skin.GALLERY) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_DOWN) else if (skin === Skin.GALLERY) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(Hub.LIBRARY, nav.tab); assertEquals(Zone.RAIL, nav.focus.zone); assertEquals(0, nav.shelf)
        // Every row has somewhere it was left.
        for (code in listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT)) {
            drawn(root)
            assertTrue("${skin.label} has all it wants", quiet())
            val was = nav.shelf to nav.card
            held {
                a.key(code)
                assertFalse("It went somewhere", was == nav.shelf to nav.card)
                val card = Hub.shelves[Hub.LIBRARY][nav.shelf].cards[nav.card]
                val at = "${skin.label}, row ${nav.shelf}, card ${nav.card}"
                assertTrue("$at: all of ${card.title} is here", Hub.art.shot(card, Cut.WIDE) != null)
                if (skin === Skin.GALLERY) Hub.shelves[Hub.LIBRARY].getOrNull(nav.shelf + 1)?.cards?.take(5)?.forEach { assertTrue("$at: so is ${it.title}, further down", Hub.art.shot(it, Cut.TALL) != null) }
                for (i in 0..6) {
                    b.eraseColor(0); root.draw(Canvas(b))
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN) File("build/screens/${skin.id}-rows-${frame++}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    looper.idleFor(Duration.ofMillis(90))
                }
            }
        }
    }
    @Test fun `up and down the rows in Gallery`() = waiting(Skin.GALLERY)
    @Test fun `up and down the rows in Focus`() = waiting(Skin.FOCUS)

    /** Each card in a colour of its own, tall in one and whole in another, but for those that aren't here yet. */
    private class Painted : Pictures {
        val late = HashSet<String>()
        private val made = HashMap<String, Shot>()
        override fun card(card: Card): Drawn? = null
        override fun lettering(card: Card): Bitmap? = null
        override fun coming(card: Card) = false
        override fun face(profile: Profile): Bitmap? = null
        override fun shot(card: Card, cut: Cut): Shot? = if ("$cut ${card.id}" in late) null else made.getOrPut("$cut ${card.id}") {
            fun plain(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(colour(card, cut)) }
            Shot(plain(cut.w, cut.h), plain(96, 54), named = true)
        }
        companion object { fun colour(card: Card, cut: Cut) = if (cut == Cut.TALL) Color.BLUE else if (cut == Cut.WIDE) Color.GREEN else Color.RED }
    }

    @Test fun `a card in Gallery stays shut until all of its picture is here`() {
        Hub.prefs.edit().putString(Skin.KEY, Skin.GALLERY.id).commit()
        Kit.load(Hub.app); Kit.dress(false)
        val pictures = Painted()
        val board = GalleryBoard(Hub.app, pictures).also { it.dress(); it.time = "20:54" }
        val rows = Shown.rows(Hub.LIBRARY)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        fun go(shelf: Int, at: Int = 0) = board.show(Desk(Hub.TABS, emptySet(), Hub.LIBRARY, Focus(Zone.RAIL, at), rows, shelf, at, rows[shelf].cards[at], null, null, false, false, null, emptyList(), "", null, null, false, moving = false, lines = false, places = rows.map { 0 }))
        fun look() { b.eraseColor(0); board.draw(Canvas(b)) }
        fun pass(ms: Long) = repeat((ms / 30).toInt()) { look(); looper.idleFor(Duration.ofMillis(30)) }
        // Half way up it, near its left, a little further than a shut one goes, and near its right when it's open.
        fun across(): List<Int> { look(); val s = board.stage; return listOf(.06f, .5f, .9f).map { b.getPixel((s.left + s.width() * it).toInt(), (s.top + s.height() * .35f).toInt()) } }
        board.layout(0, 0, 1920, 1080)
        go(0); pass(900)
        assertEquals("open, with all of it", List(3) { Color.GREEN }, across())
        val next = rows[1].cards[0]
        pictures.late += "${Cut.WIDE} ${next.id}"
        go(1)
        // All the way there, and for as long as it takes.
        repeat(40) { look(); looper.idleFor(Duration.ofMillis(30)) }
        assertEquals("shut, with the ones after it where they were", List(3) { Color.BLUE }, across())
        File("build/screens/gallery-late-shut.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        pictures.late.clear(); board.invalidate()
        looper.idleFor(Duration.ofMillis(30)); look(); looper.idleFor(Duration.ofMillis(90))
        assertEquals("it's the whole of it that opens", Color.GREEN, across().first())
        File("build/screens/gallery-late-opening.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        pass(600)
        assertEquals("open", List(3) { Color.GREEN }, across())
        // Back to one that was here all along: it opens as the highlight comes, and not after.
        go(0); pass(540)
        assertEquals("no waiting", List(3) { Color.GREEN }, across())
    }

    @Test fun `the guide's pictures fade in as each of them comes`() {
        Hub.prefs.edit().putString(Skin.KEY, Skin.GALLERY.id).commit()
        Kit.load(Hub.app); Kit.dress(false)
        val pictures = Painted()
        val desk = Listings({ error("Nobody asked") }, { quarter })
        // Two whose programmes at a quarter past eight have a picture.
        val all = Shown.guide(evening).let { listOf(it[1], it[5]) }
        val page = GuidePage(Hub.app, desk, pictures) { quarter }
        all.forEach { (s, _) -> pictures.late += "${Cut.SMALL} ${desk.card(s).id}" }
        desk.nav.setLists(listOf(Group("all", "All channels", all.size)))
        desk.nav.setRows(all.map { it.first })
        desk.nav.setShows(all.associate { it.first.key to it.second }, all = true)
        page.show(); page.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        fun red(row: Int): Int { b.eraseColor(0); page.draw(Canvas(b)); return Color.red(b.getPixel(640, 372 + row * 174 + 30)) }
        repeat(20) { red(0); looper.idleFor(Duration.ofMillis(60)) }
        val bare = red(0)
        // One of them comes, and the others don't wait for it or make it wait.
        pictures.late -= "${Cut.SMALL} ${desk.card(all[0].first).id}"
        red(0); looper.idleFor(Duration.ofMillis(150))
        val half = red(0)
        assertTrue("part of the way: $bare, $half", half in bare + 30..225)
        assertEquals("the next isn't here", bare, red(1))
        looper.idleFor(Duration.ofMillis(400))
        assertTrue("all of it", red(0) > 250)
    }

    /** If there weren't room for all that's asked for, each one that came would push out another, and they'd be fetched for ever. */
    @Test fun `there's room for every picture Gallery wants at once`() {
        Hub.prefs.edit().putString(Skin.KEY, Skin.GALLERY.id).commit()
        Kit.load(Hub.app); Kit.dress(false)
        val board = GalleryBoard(Hub.app, Hub.art).also { it.dress(); it.layout(0, 0, 1920, 1080) }
        val rows = (0 until 5).map { r -> Row("r$r", "Row $r", (0 until 9).map { n -> Card("movie:$r-$n", CardKind.TITLE, "Film $n", "Silo", "", "", Shown.painted("many$r-$n", 1280, 720, 0xFF203040.toInt() + r * 0x180000 + n * 0x1800)) }) }
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        fun go(shelf: Int) = board.show(Desk(Hub.TABS, emptySet(), Hub.LIBRARY, Focus(Zone.RAIL, 1), rows, shelf, 1, rows[shelf].cards[1], null, null, false, false, null, emptyList(), "", null, null, false, moving = false, lines = false, places = rows.map { 1 }))
        var shelf = 0
        val heard = { go(shelf) }
        Hub.listen(heard)
        try {
            for (s in listOf(0, 1, 2, 3, 2, 1)) {
                shelf = s; go(s)
                var still = 0
                for (i in 0 until 200) { board.draw(Canvas(b)); Thread.sleep(20); looper.idleFor(Duration.ofMillis(60)); if (quiet()) still++ else still = 0; if (still > 3) break }
                assertTrue("row $s settles", still > 3)
                // And nothing it wants has gone again.
                val had = (Hub.pictures as ThreadPoolExecutor).taskCount
                repeat(3) { go(s); board.draw(Canvas(b)); looper.idleFor(Duration.ofMillis(60)) }
                assertEquals("row $s has all it wants", had, (Hub.pictures as ThreadPoolExecutor).taskCount)
            }
        } finally { Hub.forget(heard) }
    }
}
