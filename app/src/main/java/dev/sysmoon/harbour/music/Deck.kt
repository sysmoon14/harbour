package dev.sysmoon.harbour.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState as Playback
import android.os.Build
import android.util.Log
import dev.sysmoon.harbour.HomeActivity
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.R
import dev.sysmoon.harbour.link.MusicLink

/** Tells Android what's playing, so that it goes on in other apps, and the remote's Play button, a phone or Home Assistant can stop it. Main thread. */
class Deck(private val context: Context, private val music: MusicLink) {
    private data class Shown(val title: String, val by: String, val list: String, val seconds: Int, val on: Boolean)
    private var session: MediaSession? = null
    private var said: Shown? = null
    private var kept = false

    private fun make() = MediaSession(context, "Harbour music").apply {
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() { music.here()?.let { if (!it.on) music.carryOn(it) } }
            override fun onPause() { music.here()?.let { if (it.on) music.pause(it) } }
            override fun onStop() = music.stop()
            override fun onSkipToNext() = music.next()
            override fun onSkipToPrevious() = music.previous()
            // What a remote has instead, on most TVs.
            override fun onFastForward() = music.next()
            override fun onRewind() = music.previous()
        }, Hub.main)
        setPlaybackToLocal(Stereo.MUSIC)
    }.also { session = it }

    /** [s] is what's on here, and [sounding] whether this TV is one of those playing it. */
    fun show(s: MusicLink.Showing?, sounding: Boolean) {
        keep(sounding)
        // With something else on, the remote's Play button is for that.
        val next = s?.takeIf { !it.starting && it.why == null }?.let { Shown(it.song.title, it.song.by, it.song.list, it.song.seconds, it.on) }
        if (next == said) return
        said = next
        if (next == null || s == null) {
            session?.run { setPlaybackState(Playback.Builder().setState(Playback.STATE_STOPPED, Playback.PLAYBACK_POSITION_UNKNOWN, 0f).build()); setMetadata(null); isActive = false }
            return
        }
        (session ?: make()).run {
            setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, next.title).putString(MediaMetadata.METADATA_KEY_ARTIST, next.by).putString(MediaMetadata.METADATA_KEY_ALBUM, next.list)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, if (next.seconds > 0) next.seconds * 1000L else -1).build())
            setPlaybackState(Playback.Builder().setState(if (next.on) Playback.STATE_PLAYING else Playback.STATE_PAUSED, (s.place() * 1000).toLong(), if (next.on) 1f else 0f).setActions(CAN).build())
            isActive = true
        }
    }

    /** While there's sound Android has to leave Harbour running, whatever app is in front. */
    private fun keep(on: Boolean) {
        if (kept == on) return
        kept = on
        Playing.wanted = on
        // One that's still starting has to finish first: Android stops the whole app otherwise. It sees that it isn't wanted.
        if (!on && !Playing.up) return
        val i = Intent(context, Playing::class.java)
        runCatching { if (on) context.startForegroundService(i) else context.stopService(i) }.onFailure { kept = false; Log.w("Harbour", "Music may stop in other apps: ${it.message}") }
    }

    class Playing : Service() {
        override fun onBind(i: Intent?) = null
        override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
            getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("music", "Music", NotificationManager.IMPORTANCE_LOW))
            val n = Notification.Builder(this, "music").setSmallIcon(R.drawable.ic_note).setContentTitle("Music").setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
            runCatching { if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(7, n) }.onFailure { Log.w("Harbour", "Music may stop in other apps: ${it.message}"); stopSelf() }
            up = true
            if (!wanted) stopSelf()
            return START_NOT_STICKY
        }

        override fun onDestroy() { up = false }

        companion object { var wanted = false; var up = false }
    }

    private companion object {
        const val CAN = Playback.ACTION_PLAY or Playback.ACTION_PAUSE or Playback.ACTION_PLAY_PAUSE or Playback.ACTION_STOP or Playback.ACTION_SKIP_TO_NEXT or Playback.ACTION_SKIP_TO_PREVIOUS or
            Playback.ACTION_FAST_FORWARD or Playback.ACTION_REWIND
    }
}
