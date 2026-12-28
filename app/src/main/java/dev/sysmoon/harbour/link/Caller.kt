package dev.sysmoon.harbour.link

import android.app.Activity
import android.os.Bundle
import android.util.Log
import dev.sysmoon.harbour.core.Called

/** Opens what an address points to: see [Called]. There's nothing of its own to see. */
class Caller : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val what = intent.dataString?.let(Called::of)
        if (what == null) Log.w("Harbour", "An address that leads nowhere") else FrontDoor.call(this, what)
        finish()
    }
}
