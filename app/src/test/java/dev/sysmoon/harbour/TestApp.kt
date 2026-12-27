package dev.sysmoon.harbour

import dev.sysmoon.harbour.link.OwnTv

/** Harbour without its live TV engine, which most tests have no use for. [OwnTvTest] and [LivePageTest] start it themselves. */
class TestApp : HarbourApp() {
    override fun onCreate() {
        OwnTv.asleep = true
        // Nothing answers there: the football on today is no part of a test.
        dev.sysmoon.harbour.tv.data.FootballData.api = "http://127.0.0.1:9"
        dev.sysmoon.harbour.tv.data.SportsGuides.site = "http://127.0.0.1:9/"
        // Android's drawing looks up a few classes the first time it's given a buffer. Off the main thread it doesn't always find them, and takes the whole run down with it.
        runCatching { android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.IntBuffer.allocate(1)) }
        super.onCreate()
    }
}
