package dev.sysmoon.harbour.game

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import dev.sysmoon.harbour.core.Adb
import dev.sysmoon.harbour.core.Asking
import dev.sysmoon.harbour.core.GameList
import dev.sysmoon.harbour.core.Philips
import dev.sysmoon.harbour.core.TvLook
import dev.sysmoon.harbour.core.TvPicture
import java.io.IOException

/**
 * The TV's own game mode, for as long as a game is on. Android lets a game ask for it, but a Philips TV doesn't listen, and a
 * Shield only passes it on for the apps on a list. So on the one Harbour picks the picture for games itself, and on the other
 * it's on the list only while a game is. A game and the home screen are separate programs, so what there is to put back is
 * written down for both. It all waits for an answer, so none of it is for the main thread but [on], [kind] and [look].
 */
class TvMode(private val context: Context, private val den: Den = Den(context)) {
    enum class Kind { PHILIPS, SHIELD }

    /** Null on a TV that needs nothing from here, or before it's been looked at. */
    @Volatile var kind: Kind? = null
        private set
    @Volatile var on = false
        private set
    /** How it looks when there's no game on. For [change] to see to. */
    @Volatile var look = TvLook.AI
    private var tv: TvPicture? = null

    /** What's been set up. Quick. */
    fun load() {
        val pass = den.tv
        tv = pass?.let { Dial.tv(it) }
        look = den.calm
        on = pass != null || den.listed
        if (pass != null) kind = Kind.PHILIPS else if (Build.MANUFACTURER.equals("NVIDIA", ignoreCase = true)) kind = Kind.SHIELD
    }
    /** What there is to set up. */
    fun find() { load(); if (kind == null && Dial.tv(null).here()) kind = Kind.PHILIPS }

    // Setting it up.

    private var asker: TvPicture? = null
    /** The TV shows a code. */
    fun ask(): Asking = Dial.tv(null).also { asker = it }.begin()
    fun answer(a: Asking, code: String) {
        den.tv = checkNotNull(asker).grant(a, code)
        load()
        // It could be a game's picture already, which is what somebody without this would have chosen.
        den.owe(true, true); den.owe(false, true)
        settle(false)
    }
    /** The TV asks whoever is there, who has a minute to say yes. */
    fun allow() {
        Dial.shell(den.adb(), "true", 60_000)
        if (!remembered()) throw IOException(FORGOT)
        den.listed = true
        load()
        list(false)
    }
    /** Whether it's let in without asking, which is how it has to be with a game. A TV takes a moment to write down that it's always all right. */
    private fun remembered(): Boolean {
        repeat(6) { if (it > 0) Thread.sleep(400L * pace); try { Dial.shell(den.adb(), "true", 0); return true } catch (_: Adb.NotAllowed) { } }
        return false
    }

    fun off() {
        if (den.listed) list(false)
        settle(false)
        den.listed = false
        den.tv = null
        load()
    }

    /** Another [look]. For HDR that has to wait for something in HDR. */
    fun change() {
        val next = look
        den.calm = next
        runCatching { tv?.look(next.of(false)) }.onFailure(::log)
        if (tv != null) den.owe(true, true)
    }

    // Around a game.

    /** Before the screen a game is on: a Shield looks at its list as that opens, and not again. */
    fun before() { if (den.listed) list(true) }

    /** A game's picture is up. A TV takes a moment to change to HDR, and only then can what it does for HDR be changed, so it's looked at a few times. It goes on for as long as [still]. */
    fun during(bright: Boolean, still: () -> Boolean) {
        val t = tv ?: return
        den.owe(bright, true)
        // Too soon, and it's the other one that has changed.
        if (bright) den.owe(false, true)
        for (wait in if (bright) HDR else PLAIN) {
            val until = System.nanoTime() + wait * 1_000_000L * pace
            while (System.nanoTime() < until) { if (!still()) return; Thread.sleep(minOf(50L, wait)) }
            if (!still()) return
            runCatching { if (!t.gaming()) { t.look(Philips.game(bright)); Log.i("Harbour", "TV: a game's picture") } }.onFailure(::log)
        }
    }

    /** As it goes, and while its picture is still up. [bright] is null if there never was one. */
    fun after(bright: Boolean?) {
        if (den.listed) list(false)
        val t = tv ?: return
        if (bright != null) runCatching { t.look(look.of(bright)); if (!t.gaming()) den.owe(bright, false) }.onFailure(::log)
    }

    /** Whatever wasn't put back then is now, if what's on the screen is HDR, or isn't. */
    fun settle(bright: Boolean) {
        if (!bright && den.listed && GameList.has(list(), context.packageName)) list(false)
        val t = tv?.takeIf { den.owes(bright) } ?: return
        runCatching { if (t.gaming()) t.look(look.of(bright)); if (!t.gaming()) den.owe(bright, false) }.onFailure(::log)
    }

    private fun list() = Settings.System.getString(context.contentResolver, GameList.NAME).orEmpty()
    private fun list(on: Boolean) {
        runCatching {
            val now = list()
            val next = GameList.with(now, context.packageName, on)
            if (next != now) Dial.shell(den.adb(), checkNotNull(GameList.command(next)), 0)
        }.onFailure {
            log(it)
            // It's no use saying it's on.
            if (it is Adb.NotAllowed) { den.listed = false; load() }
        }
    }

    private fun log(e: Throwable) { Log.w("Harbour", "TV's game mode: ${e.message ?: e}") }

    companion object {
        private val HDR = listOf(600L, 500L, 500L, 1_500L, 3_000L)
        private val PLAIN = listOf(0L, 700L, 2_000L)
        /** Nought in a test. */
        var pace = 1
        /** Somebody said yes, but only for now. */
        const val FORGOT = "The TV didn't remember it"
        /** Nobody waits for the TV longer than this. */
        const val WORTH = 700L
    }
}
