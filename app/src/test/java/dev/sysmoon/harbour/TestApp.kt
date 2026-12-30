package dev.sysmoon.harbour

import dev.sysmoon.harbour.link.OwnTv
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** Harbour without its live TV engine, which most tests have no use for. [OwnTvTest] and [LivePageTest] start it themselves. */
class TestApp : HarbourApp() {
    override fun onCreate() {
        Indoors.stay()
        OwnTv.asleep = true
        // Nothing answers there: the football on today is no part of a test.
        dev.sysmoon.harbour.tv.data.FootballData.api = "http://127.0.0.1:9"
        dev.sysmoon.harbour.tv.data.SportsGuides.site = "http://127.0.0.1:9/"
        // Android's drawing looks up a few classes the first time it's given a buffer. Off the main thread it doesn't always find them, and takes the whole run down with it.
        runCatching { android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.IntBuffer.allocate(1)) }
        super.onCreate()
    }

    /** Each test has a Harbour of its own. Left connected, one would lose its Home Assistant a minute and a half later and ring the next test's, with its own idea of what's on. */
    override fun onTerminate() {
        runCatching { Hub.prefs.edit().remove("ha.url").remove("ha.token").commit(); Hub.house.restart() }
        runCatching { Hub.prefs.edit().remove("music.url").remove("music.voices").commit(); Hub.music.restart(); Hub.music.sleep() }
        super.onTerminate()
    }
}

/** Tests only ever talk to this machine. Anywhere else is sent to a door nobody answers, at once: no looking it up, no waiting, and nothing fetched that could change what a test sees. */
private class Indoors(private val was: ProxySelector?) : ProxySelector() {
    override fun select(uri: URI): List<Proxy> = when {
        uri.scheme.orEmpty() !in setOf("http", "https") || HERE.matches(uri.host.orEmpty()) -> listOf(Proxy.NO_PROXY)
        // The Android that the tests run on is fetched the first time.
        "maven" in uri.host.orEmpty() -> was?.select(uri) ?: listOf(Proxy.NO_PROXY)
        else -> listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 9)))
    }
    override fun connectFailed(uri: URI?, at: SocketAddress?, e: IOException?) = Unit

    companion object {
        private val HERE = Regex("""localhost|127\.\d+\.\d+\.\d+|\[?::1]?""")
        /** For the whole process: each Android has its own copy of this class, but there's only the one Java underneath. */
        fun stay() { val now = ProxySelector.getDefault(); if (now?.javaClass?.name != Indoors::class.java.name) ProxySelector.setDefault(Indoors(now)) }
    }
}
