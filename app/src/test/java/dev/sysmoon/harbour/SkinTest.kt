package dev.sysmoon.harbour

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Chip
import dev.sysmoon.harbour.core.House
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.Glass
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Shade
import dev.sysmoon.harbour.ui.Skin
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import kotlin.math.pow

/** Harbour in each of its skins. Pictures of them go to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class SkinTest {
    private val looper = shadowOf(Looper.getMainLooper())

    @Before fun later() {
        Later.start(looper)
        Hub.askWho = false
        Hub.prefs.edit().putString("bg.mode", "PLAIN").commit()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
        Hub.house.heard(emptyList<Chip>(), emptySet())
        Glass.behind(null)
    }

    /** The next test, in this class or any other, starts in the first one. */
    @After fun undressed() { Hub.prefs.edit().remove(Skin.KEY).commit(); Kit.dress(false) }

    private fun <T : View> find(v: View, type: Class<T>): T = seek(v, type)!!
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }

    private fun HomeActivity.key(vararg codes: Int) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0))
        looper.idleFor(Duration.ofMillis(400))
    }

    private fun drawn(view: View): Bitmap {
        looper.idleFor(Duration.ofSeconds(1))
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        // What's behind is drawn by a worker.
        repeat(4) { view.draw(Canvas(b)); Thread.sleep(60); looper.idleFor(Duration.ofMillis(600)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        return b
    }

    private fun shot(view: View, name: String) = drawn(view).also { b ->
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun fill() {
        Hub.put(Hub.CARRY_ON, listOf(
            Card("movie:1", CardKind.TITLE, "The Lighthouse Keepers", "Silo", "2018 \u00b7 1 h 6 min left", "[OK] Resume", progress = .23f, target = "movie:1", position = 1199.4, colour = 0xFF7A3B2E.toInt()),
            Card("ep:1", CardKind.TITLE, "Low Water", "Silo", "Series 3, episode 22 \u00b7 The Pilot Boat", "[OK] Resume", progress = .6f, target = "ep:1", colour = 0xFF2E6B62.toInt()),
            Card("ep:2", CardKind.TITLE, "North by the Marsh", "Silo", "Series 1, episode 1", target = "ep:2", colour = 0xFF5B4A86.toInt()),
            Card("ep:3", CardKind.TITLE, "The Quay", "Silo", "Series 2, episode 4", target = "ep:3", colour = 0xFF8A6A1F.toInt()),
            Card("movie:2", CardKind.TITLE, "A Fair Wind", "Silo", "2021", target = "movie:2", colour = 0xFF2F5D8A.toInt())))
        Hub.put(Hub.LIVE, LiveCards.on(Wired.cards("""[{"id":"1","name":"BBC One","tvgId":"BBCOne.uk"},{"id":"2","name":"Channel 4","tvgId":"C4.uk"}]"""), mapOf("live:1" to LiveCards.Showing("The evening news", 0, 100, "", 0), "live:2" to LiveCards.Showing("A quiz", 40, 100, "", 0)), 70) { "21:30" } + LiveCards.links)
        Hub.prefs.edit().putString("ha.room", "Den").commit()
        Hub.house.heard(listOf("""{"entity_id":"light.den_lamp","state":"on","attributes":{"friendly_name":"Den Lamp","brightness":102,"supported_color_modes":["color_temp"]}}""",
            """{"entity_id":"light.den_ceiling","state":"off","attributes":{"friendly_name":"Den Ceiling"}}""",
            """{"entity_id":"climate.den","state":"heat","attributes":{"friendly_name":"Den Heating","current_temperature":20.8,"temperature":21,"hvac_action":"heating"}}""",
            """{"entity_id":"cover.garage","state":"closed","attributes":{"friendly_name":"Garage"}}""").map { House.chip(JSONObject(it), "Den") }, emptySet())
    }

    @Test fun `each of them, on the real screens`() {
        val scene = System.getenv("HARBOUR_SCENE")?.let(BitmapFactory::decodeFile)
        for (skin in Skin.ALL) {
            Hub.prefs.edit().putString(Skin.KEY, skin.id).commit()
            val c = Robolectric.buildActivity(HomeActivity::class.java).setup(); val a = c.get(); val root = a.window.decorView
            assertSame(skin, Kit.skin)
            fill()
            shot(root, "skin-${skin.id}-home")
            scene?.let { find(root, Backdrop::class.java).show(it, Art.frosted(it, Shade.DARK)); shot(root, "skin-${skin.id}-picture") }
            a.key(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN)
            shot(root, "skin-${skin.id}-room")
            a.key(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT)
            shot(root, "skin-${skin.id}-live")
            a.key(KeyEvent.KEYCODE_MENU)
            shot(root, "skin-${skin.id}-settings")
            c.pause().stop().destroy()
        }
    }

    @Test fun `left and right in the settings go through them, and it's in force at once`() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup(); val a = c.get(); val root = a.window.decorView
        fill()
        val first = drawn(root)
        a.key(KeyEvent.KEYCODE_MENU)
        val list = find(root, Chooser::class.java)
        repeat(12) { if (list.picked?.id != "skin") a.key(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals("Harbour", list.picked!!.note)
        for (skin in Skin.ALL.drop(1)) {
            a.key(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertEquals(skin.label, list.picked!!.note); assertSame(skin, Kit.skin); assertSame(skin, Skin.chosen)
            assertTrue("and the list stays open", list.open)
        }
        a.key(KeyEvent.KEYCODE_DPAD_LEFT); assertEquals("Night watch", list.picked!!.note)
        a.key(KeyEvent.KEYCODE_BACK)
        assertFalse("it looks different", first.sameAs(drawn(root)))
        a.key(KeyEvent.KEYCODE_MENU)
        repeat(12) { if (list.picked?.id != "skin") a.key(KeyEvent.KEYCODE_DPAD_DOWN) }
        a.key(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT); assertEquals("and round to the first", "Harbour", list.picked!!.note)
        a.key(KeyEvent.KEYCODE_BACK)
        assertTrue("which is just as it was", first.sameAs(drawn(root)))
        c.pause().stop().destroy()
    }

    @Test fun `a child's screen has its own look, whichever is chosen`() {
        Kit.load(Robolectric.buildActivity(HomeActivity::class.java).get())
        Skin.chosen = Skin.TELETEXT
        Kit.dress(false); assertSame(Skin.TELETEXT, Kit.skin)
        Kit.dress(true); assertSame(Skin.HARBOUR, Kit.skin); assertTrue(Kit.young)
        Kit.dress(false); assertSame(Skin.TELETEXT, Kit.skin)
        Hub.prefs.edit().putString(Skin.KEY, "one from a later version").commit()
        assertSame("one it doesn't know is the first", Skin.HARBOUR, Skin.chosen)
    }

    @Test fun `what's drawn already changes with it, and goes back`() {
        Kit.load(Robolectric.buildActivity(HomeActivity::class.java).get())
        val words = Kit.text(Kit.strong, 20f, Kit.TEXT, -1f); val plate = Kit.fill(0x1FFFFFFF); val ring = Kit.ring(5f); val fading = Kit.fill(Kit.GOLD).apply { alpha = 90 }
        fun all() = listOf(words.color, words.typeface, words.letterSpacing, plate.color, ring.color, ring.strokeWidth, ring.pathEffect, fading.color)
        val before = all()
        for (skin in Skin.ALL.drop(1)) {
            Skin.chosen = skin; Kit.dress(false)
            assertNotEquals(skin.label, before, all())
            assertEquals("the same as if it had been made in it", Kit.text(Kit.strong, 20f, Kit.TEXT).run { color to typeface }, words.color to words.typeface)
            assertEquals(Kit.fill(0x1FFFFFFF).color, plate.color); assertEquals("half gone is still half gone", 90, fading.alpha)
            assertEquals("three sorts of lettering, each its own", 3, listOf(Kit.display, Kit.body, Kit.strong).distinct().size)
        }
        Skin.chosen = Skin.HARBOUR; Kit.dress(false)
        assertEquals(before, all())
    }

    @Test fun `Teletext makes blocks of a landscape, and leaves your own photos alone`() {
        val a = Robolectric.buildActivity(HomeActivity::class.java).get().also(Kit::load)
        val behind = Backdrop(a)
        fun wear(skin: Skin) { Skin.chosen = skin; Kit.dress(false); behind.dress() }
        val told = ArrayList<Boolean>(); behind.onFilled = { it, _ -> told += it }
        val hill = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).apply { Canvas(this).drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 1920f, 1080f, 0xFF20304A.toInt(), 0xFFE0A060.toInt(), android.graphics.Shader.TileMode.CLAMP) }) }
        behind.show(hill, Art.frosted(hill, Shade.DARK), ms = 0)
        assertSame(hill, behind.picture)
        wear(Skin.TELETEXT)
        val made = behind.picture!!
        val seen = IntArray(made.width * made.height).also { made.getPixels(it, 0, made.width, 0, 0, made.width, made.height) }.toSet()
        assertTrue("only full colours: ${seen.size}", seen.size in 3..8 && seen.all { p -> listOf(16, 8, 0).all { (p ushr it and 255).let { v -> v == 0 || v == 255 } } })
        behind.show(hill, Art.frosted(hill, Shade.DARK), ms = 0); assertSame("the same one again isn't a change", made, behind.picture)
        wear(Skin.CHART); assertSame(hill, behind.picture)
        wear(Skin.TELETEXT); assertSame(made, behind.picture)
        behind.show(hill, null, ms = 0); looper.idleFor(Duration.ofSeconds(2))
        assertSame("your own, which has no glass", hill, Backdrop(a).also { it.show(hill, null, ms = 0) }.picture)
        behind.clear()
        assertEquals("a picture, and then only the skin's own", listOf(true, false), told)
    }

    @Test fun `there's nothing too faint to read`() {
        fun light(c: Int) = listOf(16 to .2126, 8 to .7152, 0 to .0722).sumOf { (shift, much) -> ((c ushr shift and 255) / 255.0).let { if (it <= .04045) it / 12.92 else ((it + .055) / 1.055).pow(2.4) } * much }
        fun apart(a: Int, b: Int) = (maxOf(light(a), light(b)) + .05) / (minOf(light(a), light(b)) + .05)
        for (skin in Skin.ALL) {
            fun ok(what: String, words: Int, on: Int, least: Double = 4.5) = apart(skin.tone(words), skin.tone(on)).let { assertTrue("${skin.label}: $what is $it", it >= least) }
            for (dark in listOf(0xFF04080F.toInt(), 0xFF0B1420.toInt(), Kit.CHIP)) {
                ok("text", Kit.TEXT, dark, 7.0); ok("soft", 0xFFD5DDE6.toInt(), dark); ok("muted", Kit.MUTED, dark); ok("gold", Kit.GOLD, dark, 3.0)
            }
            ok("on gold", Kit.INK, Kit.GOLD); ok("lit", Kit.LIT_TEXT, Kit.LIT, 7.0); ok("lit, and less so", Kit.LIT_SUB, Kit.LIT)
        }
    }
}
