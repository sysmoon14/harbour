package dev.sysmoon.harbour

import dev.sysmoon.harbour.link.OwnTv

/** Harbour without its live TV engine, which most tests have no use for. [OwnTvTest] and [LivePageTest] start it themselves. */
class TestApp : HarbourApp() {
    override fun onCreate() {
        OwnTv.asleep = true
        // Nothing answers there: the football on today is no part of a test.
        dev.sysmoon.harbour.tv.data.FootballData.api = "http://127.0.0.1:9"
        super.onCreate()
    }
}
