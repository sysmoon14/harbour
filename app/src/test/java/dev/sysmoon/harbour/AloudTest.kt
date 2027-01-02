package dev.sysmoon.harbour

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import dev.sysmoon.harbour.ui.Aloud
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Kit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** What somebody who has the TV read to them hears. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class AloudTest {
    @Test fun `what the highlight is on is said once, and only to a reader`() {
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        Kit.load(a)
        val heard = ArrayList<String>()
        val child = View(a)
        a.setContentView(object : FrameLayout(a) {
            override fun requestSendAccessibilityEvent(from: View, e: AccessibilityEvent): Boolean { if (e.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT) heard += e.text.joinToString(); return true }
        }.apply { addView(child) })
        val list = Chooser(a).apply { show("sleep", "Sleep timer", "", Chooser.Shape.LIST, listOf(Choice("off", "Off", on = true), Choice("30", "30 minutes", "Ends at 22:30"))) }
        val aloud = Aloud(child) { list.spoken }
        fun look() { aloud.look(); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300)) }
        val manager = shadowOf(a.getSystemService(AccessibilityManager::class.java))
        // Harbour's own service is one of these, and says nothing.
        manager.setEnabled(true); look(); assertEquals(emptyList<String>(), heard)
        manager.setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo().apply { feedbackType = AccessibilityServiceInfo.FEEDBACK_SPOKEN }))
        look(); look(); assertEquals(listOf("Sleep timer, Off, on"), heard)
        list.move(dev.sysmoon.harbour.core.Dir.DOWN); look(); assertEquals("Sleep timer, 30 minutes, Ends at 22:30", heard.last())
    }
}
