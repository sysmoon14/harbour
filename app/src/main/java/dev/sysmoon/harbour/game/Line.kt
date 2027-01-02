package dev.sysmoon.harbour.game

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import dev.sysmoon.harbour.Hub

/**
 * Between a game and the home screen, which are separate programs. The game says when it's on, so that its card can say so too,
 * and the Home button's service can hand it a controller's own button. Closed to every other app.
 */
class Line : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val game = arg?.toIntOrNull() ?: 0
        when (method) {
            // Whoever is playing may be gone without saying so.
            ON -> extras?.getBinder(WHO)?.takeIf { it != who }?.let { b -> runCatching { b.linkToDeath({ if (who === b) who = null }, 0); who = b } }
            OFF -> if (extras?.getBinder(WHO) == who) who = null
            RUNNING -> Hub.main.post { Hub.games.running(game) }
        }
        return Bundle.EMPTY
    }

    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        private val ADDRESS = Uri.parse("content://dev.sysmoon.harbour.game")
        private const val WHO = "who"
        private const val ON = "on"
        private const val OFF = "off"
        private const val RUNNING = "running"
        const val GUIDE = 1

        @Volatile private var who: IBinder? = null
        /** Somebody is in the middle of a game. */
        val playing get() = who != null

        /** On the home screen's side. The TV took [pad]'s Guide button for its own Home, so a game that's on should have it back. False if there isn't one. */
        fun guide(pad: Int, down: Boolean): Boolean {
            val b = who ?: return false
            return try { Messenger(b).send(Message.obtain(null, GUIDE, pad, if (down) 1 else 0)); true } catch (e: RemoteException) { who = null; false }
        }

        // On the game's side, and not on its main thread: the home screen may be starting up again to hear it.
        fun on(context: Context, to: Messenger) = tell(context, ON, null, Bundle().apply { putBinder(WHO, to.binder) })
        /** Another may have started since, and that one is still on. */
        fun off(context: Context, to: Messenger) = tell(context, OFF, null, Bundle().apply { putBinder(WHO, to.binder) })
        /** What the PC has running now, or nought. */
        fun running(context: Context, game: Int) = tell(context, RUNNING, "$game", null)

        // The unstable kind: with the other, Android would end the game if the home screen ever failed.
        private fun tell(context: Context, what: String, arg: String?, with: Bundle?) { runCatching { context.contentResolver.acquireUnstableContentProviderClient(ADDRESS)?.use { it.call(what, arg, with) } } }
    }
}
