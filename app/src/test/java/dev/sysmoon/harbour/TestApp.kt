package dev.sysmoon.harbour

import dev.sysmoon.harbour.link.OwnTv

/** Harbour without its live TV engine, which most tests have no use for. [OwnTvTest] and [LivePageTest] start it themselves. */
class TestApp : HarbourApp() {
    override fun onCreate() {
        OwnTv.asleep = true
        super.onCreate()
    }
}
