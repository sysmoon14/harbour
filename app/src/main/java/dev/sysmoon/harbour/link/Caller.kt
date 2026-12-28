package dev.sysmoon.harbour.link

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import dev.sysmoon.harbour.core.Called

/** Opens what an address points to: see [Called]. There's nothing of its own to see. */
class Caller : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val what = if (intent.action == PLAY) played(intent) else intent.dataString?.let(Called::of)
        if (what == null) Log.w("Harbour", "An address that leads nowhere") else FrontDoor.call(this, what)
        finish()
    }

    /** The other way of asking that Ferry had, from a command line. */
    private fun played(i: Intent): Called {
        val said = i.getStringExtra("channel_id")?.let { if (i.getBooleanExtra("exact", false)) "id:=$it" else "id:$it" } ?: i.getStringExtra("tvg_id")?.let { "tvg:$it" } ?: i.getStringExtra("name")?.let { "name:$it" }
            ?: i.getIntExtra("number", 0).takeIf { it > 0 }?.let { "number:$it" }
        return if (said == null) Called.Last else Called.Channel(listOf(said))
    }

    private companion object { const val PLAY = "dev.sysmoon.ferry.action.PLAY" }
}
