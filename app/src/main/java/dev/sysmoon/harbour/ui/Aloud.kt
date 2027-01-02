package dev.sysmoon.harbour.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityManager

/**
 * For TalkBack and the like. Everything here is drawn, so there's nothing on the screen that one could find to read out: it's told what the
 * highlight is on instead, each time that changes. [what] says so, and is only asked while somebody is listening. Harbour has a service of its own
 * that Android counts among them, so it goes by whether any of them speaks.
 */
class Aloud(private val from: View, private val what: () -> String) {
    private val ears = from.context.getSystemService(AccessibilityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var last = ""
    private val look = Runnable { if (on) what().let { if (it != last) { last = it; if (it.isNotBlank()) from.announceForAccessibility(it) } } }
    private val on get() = ears != null && ears.isEnabled && ears.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN).isNotEmpty()

    /** A button has been pressed, or something has come or gone. By the time it looks, whatever that did is done. */
    fun look() { main.removeCallbacks(look); main.postDelayed(look, SOON_MS) }

    private companion object { const val SOON_MS = 120L }
}

/** The parts of it that have anything in them. */
internal fun aloud(vararg parts: String?): String = parts.filter { !it.isNullOrBlank() }.joinToString(", ")
internal fun Choice.aloud(): String = aloud(lead, label, if (on == true) "on" else if (on == false) "off" else null, note)
