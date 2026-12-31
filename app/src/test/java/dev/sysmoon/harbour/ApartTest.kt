package dev.sysmoon.harbour

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import dev.sysmoon.harbour.game.GameActivity
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.play.PlayerActivity
import dev.sysmoon.harbour.play.TrailerActivity
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Skin
import java.io.DataInputStream
import java.lang.reflect.Modifier
import java.time.Duration
import java.util.TreeSet
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

/**
 * A film, a trailer and a game each run in a process of their own, where Harbour itself never starts and nothing the home screen has is
 * there. All the other tests have the one process for everything, so here it's taken away: whatever these need has to come with them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class ApartTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val app get() = RuntimeEnvironment.getApplication()
    private val died = CopyOnWriteArrayList<Throwable>()
    private val usual = Thread.getDefaultUncaughtExceptionHandler()

    /** What the home screen has, some of which another test may have left here. */
    private val had = Hub::class.java.declaredFields
        .filter { f -> Modifier.isStatic(f.modifiers) && !Modifier.isFinal(f.modifiers) && (f.type.name.startsWith("dev.sysmoon.harbour.") || f.type == Context::class.java || f.type == SharedPreferences::class.java) }
        .associateWith { it.isAccessible = true; it.get(null) }

    /** The home screen's end of things, with nobody at it. */
    private class Nobody : ContentProvider() {
        override fun call(method: String, arg: String?, extras: Bundle?) = Bundle()
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    }

    @Before fun away() {
        assertTrue("all of it: ${had.keys.map { it.name }}", had.size >= 15)
        had.keys.forEach { it.set(null, null) }
        for (at in listOf("player", "game")) ShadowContentResolver.registerProviderInternal("dev.sysmoon.harbour.$at", Nobody())
        Thread.setDefaultUncaughtExceptionHandler { _, e -> died += e }
    }

    @After fun back() {
        Skin.told(Intent()); Kit.dress(false)
        Thread.setDefaultUncaughtExceptionHandler(usual)
        had.forEach { (f, v) -> f.set(null, v) }
    }

    private fun rest() = repeat(5) { looper.idleFor(Duration.ofMillis(100)); Thread.sleep(10) }

    /** Drawn, as opening one doesn't here, with whatever OK brings up. */
    private fun look(a: Activity) {
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)); root.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        for (k in intArrayOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_DPAD_DOWN)) for (up in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) if (!a.isFinishing) { a.dispatchKeyEvent(KeyEvent(up, k)); rest(); root.draw(Canvas(b)) }
    }

    /** Opened in each skin, and then in each of the others while it's still there. */
    private fun <T : Activity> opens(type: Class<T>, by: () -> Intent) {
        var c: ActivityController<T>? = null
        for (s in Skin.ALL + Skin.ALL.first()) {
            val i = by().putExtra(Skin.KEY, s.id)
            c = c?.newIntent(i) ?: Robolectric.buildActivity(type, i).setup()
            rest()
            assertFalse("still there", c.get().isFinishing); assertSame(s, Kit.skin); assertTrue("$died", died.isEmpty())
            look(c.get()); assertTrue("$died", died.isEmpty())
            // What was pressed may have closed it, and then the next is a new one.
            if (c.get().isFinishing) { c.pause().stop().destroy(); c = null }
        }
        c?.run { pause().stop().destroy() }; rest()
        assertTrue("$died", died.isEmpty())
        // One that nobody has said anything to, which is how an update finds what was open before it.
        c = Robolectric.buildActivity(type, by().apply { removeExtra(Skin.KEY) }).setup(); rest(); assertSame(Skin.HARBOUR, Kit.skin); c.pause().stop().destroy(); rest(); assertTrue("$died", died.isEmpty())
    }

    /** What [name] was built from says every other of Harbour's own that it knows of. */
    private fun knows(name: String): Set<String> = DataInputStream(javaClass.classLoader!!.getResourceAsStream("$name.class")!!.buffered()).use { c ->
        c.skipBytes(8)
        val words = HashMap<Int, String>()
        val names = ArrayList<Int>()
        val n = c.readUnsignedShort()
        var i = 1
        while (i < n) {
            when (val kind = c.readUnsignedByte()) {
                1 -> words[i] = c.readUTF()
                7 -> names += c.readUnsignedShort()
                8, 16, 19, 20 -> c.skipBytes(2)
                15 -> c.skipBytes(3)
                3, 4, 9, 10, 11, 12, 17, 18 -> c.skipBytes(4)
                5, 6 -> { c.skipBytes(8); i++ }
                else -> throw AssertionError("$kind in $name")
            }
            i++
        }
        names.mapNotNull(words::get).filterTo(TreeSet()) { it.startsWith("dev/sysmoon/harbour/") && !it.startsWith("dev/sysmoon/harbour/core/") }
    }

    @Test fun `nothing that they're made of goes looking for what only the home screen has`() {
        val from = HashMap<String, String>()
        val to = ArrayDeque(listOf(PlayerActivity::class, TrailerActivity::class, GameActivity::class).map { it.java.name.replace('.', '/') }.onEach { from[it] = "" })
        val asks = ArrayList<String>()
        while (to.isNotEmpty()) {
            val one = to.removeFirst()
            for (other in knows(one)) {
                if (other == "dev/sysmoon/harbour/Hub") { if (one !in MAY) asks += generateSequence(one) { from[it]?.ifEmpty { null } }.joinToString(" < ") { it.substringAfterLast('/') } }
                else if (other !in AT_HOME && from.putIfAbsent(other, one) == null) to += other
            }
        }
        assertTrue("it went through them all: ${from.size}", from.size > 60)
        assertEquals("", asks.joinToString("\n"))
    }

    private fun film(child: Boolean = false) = PlayerActivity.of(app, "asked", "e4", Profile("p1", "Nell", false, child = child), "Low Water", "Series 2, episode 4", "", 0, 0, emptyList(), "http://127.0.0.1:9")

    @Test fun `a film opens by itself, in the skin it's told of`() = opens(PlayerActivity::class.java, ::film)
    @Test fun `and so does a trailer`() = opens(TrailerActivity::class.java) { TrailerActivity.of(app, listOf("abc-DEF_123"), "Official Trailer", "", emptyList()) }
    @Test fun `and a game`() = opens(GameActivity::class.java) { GameActivity.of(app, 3, "It Takes Two", "", -1, false) }

    @Test fun `a child's film has a child's look, whatever everybody else has`() {
        val c = Robolectric.buildActivity(PlayerActivity::class.java, film(child = true).putExtra(Skin.KEY, Skin.FOCUS.id)).setup(); rest()
        assertTrue(Kit.young); assertSame(Skin.HARBOUR, Kit.skin); assertEquals(Kit.SUN, Kit.gold)
        c.newIntent(film().putExtra(Skin.KEY, Skin.FOCUS.id)); rest(); assertFalse(Kit.young); assertSame(Skin.FOCUS, Kit.skin)
        c.pause().stop().destroy(); rest(); assertTrue("$died", died.isEmpty())
    }

    private companion object {
        /** The home screen itself, its ends of the lines to it, and its pictures. All that's borrowed of those is how to open a file. */
        val AT_HOME = setOf("HomeActivity", "play/Booth", "game/Line", "link/Art").map { "dev/sysmoon/harbour/$it" }
        /** Looks first whether it's there. */
        val MAY = setOf("dev/sysmoon/harbour/ui/Skin\$Companion")
    }
}
