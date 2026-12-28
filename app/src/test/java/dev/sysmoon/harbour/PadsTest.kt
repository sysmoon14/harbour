package dev.sysmoon.harbour

import android.app.Activity
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import com.limelight.binding.input.ControllerHandler
import com.limelight.nvstream.NvConnection
import com.limelight.nvstream.input.ControllerPacket
import com.limelight.nvstream.jni.MoonBridge
import com.limelight.preferences.PreferenceConfiguration
import dev.sysmoon.harbour.core.Seats
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Everybody with a controller gets to play. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], shadows = [ShadowPad::class, ShadowPads::class, ShadowShake::class, ShadowBridge::class], instrumentedPackages = ["com.limelight.nvstream.jni"])
class PadsTest {
    private val seats = Seats()
    private var menus = 0
    private var menu = false
    private val news = ArrayList<String>()
    private val pressed = ArrayList<Int>()
    private val host = object : ControllerHandler.Host {
        override fun openMenu() { menus++ }
        override fun playerChanged(who: ControllerHandler.Player, here: Boolean) { news += "${who.number} ${if (here) "in" else "out"}" }
        override fun menuIsOpen() = menu
        override fun menuKey(keyCode: Int) { pressed += keyCode }
    }

    @Before fun clean() { Pads.clear(); ShadowBridge.clear() }
    @After fun tidy() = Pads.clear()

    private fun begin(first: Int = -1): ControllerHandler {
        val conn = NvConnection(NvConnection.Plan())
        // What it has to know is running, without a PC to run it.
        NvConnection::class.java.getDeclaredField("running").apply { isAccessible = true }.set(conn, true)
        return ControllerHandler(Robolectric.buildActivity(Activity::class.java).get(), conn, host, seats, PreferenceConfiguration()).also { it.joinAll(first) }
    }
    private fun after(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun ControllerHandler.press(pad: Int, key: Int) = handleButtonDown(Pads.key(pad, key, true))
    private fun ControllerHandler.lift(pad: Int, key: Int) = handleButtonUp(Pads.key(pad, key, false))
    private fun last(player: Int) = ShadowBridge.states.last { it.number == player }

    @Test fun `four of them are four players before anyone presses anything`() {
        for (i in 11..14) Pads.plug(i)
        val c = begin()
        assertEquals(listOf(0, 1, 2, 3), ShadowBridge.arrived)
        assertEquals(0b1111, ShadowBridge.states.last().mask)
        assertEquals(listOf(0, 1, 2, 3), c.players().map { it.number })
        assertEquals(4, ControllerHandler.count())
    }

    @Test fun `each one's buttons and sticks are its own`() {
        Pads.plug(11); Pads.plug(12, "Wireless Controller", Pads.SONY)
        val c = begin()
        c.press(12, KeyEvent.KEYCODE_BUTTON_A)
        c.press(11, KeyEvent.KEYCODE_BUTTON_X)
        c.handleMotionEvent(Pads.sticks(12, MotionEvent.AXIS_X to 1f))
        assertEquals(ControllerPacket.X_FLAG, last(0).buttons)
        assertEquals(ControllerPacket.A_FLAG, last(1).buttons)
        assertTrue(last(1).x > 30_000)
        assertEquals(0, last(0).x)
        c.lift(12, KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(0, last(1).buttons)
        assertEquals(ControllerPacket.X_FLAG, last(0).buttons)
    }

    @Test fun `whoever chose the game is player one`() {
        Pads.plug(11); Pads.plug(12)
        val c = begin(first = 12)
        assertEquals(listOf(12, 11), c.players().map { it.deviceId })
    }

    @Test fun `one switched on later joins in, and one that goes leaves the rest as they were`() {
        Pads.plug(11)
        val c = begin()
        Pads.plug(12); Pads.plug(13)
        assertEquals(listOf(0, 1, 2), ShadowBridge.arrived)
        Pads.unplug(12)
        assertEquals("1 is out, and the others aren't", 0b101, last(1).mask)
        assertEquals(listOf(0, 2), c.players().map { it.number })
        c.press(13, KeyEvent.KEYCODE_BUTTON_B)
        assertEquals(ControllerPacket.B_FLAG, last(2).buttons)
        assertEquals(listOf("0 in", "1 in", "2 in", "1 out"), news)
    }

    @Test fun `two that drop out and come back the other way round are still who they were`() {
        Pads.plug(11, unique = "blue"); Pads.plug(12, unique = "red")
        val c = begin()
        Pads.unplug(11); Pads.unplug(12)
        Pads.plug(21, unique = "red"); Pads.plug(22, unique = "blue")
        assertEquals(mapOf(21 to 1, 22 to 0), c.players().associate { it.deviceId to it.number })
    }

    @Test fun `they are who they were when the stream starts again`() {
        Pads.plug(11, unique = "blue"); Pads.plug(12, unique = "red")
        begin(first = 12).destroy()
        val c = begin()
        assertEquals(mapOf(12 to 0, 11 to 1), c.players().associate { it.deviceId to it.number })
    }

    @Test fun `a remote isn't a player, nor is a controller's touchpad or whatever feels it move`() {
        Pads.remote(5)
        Pads.plug(11, "Wireless Controller", Pads.SONY)
        Pads.plug(12, "Wireless Controller Touchpad", Pads.SONY, sources = android.view.InputDevice.SOURCE_TOUCHPAD, axes = false, hat = false)
        Pads.plug(13, "Wireless Controller Motion Sensors", Pads.SONY, sources = android.view.InputDevice.SOURCE_JOYSTICK, hat = false)
        val c = begin()
        assertEquals(listOf(11), c.players().map { it.deviceId })
    }

    @Test fun `a small one with only a D-pad is a player too`() {
        Pads.plug(11); Pads.plug(12, "8BitDo Zero", 0x2DC8, axes = false)
        val c = begin()
        assertEquals(listOf(11, 12), c.players().map { it.deviceId })
        c.handleMotionEvent(Pads.sticks(12, MotionEvent.AXIS_HAT_X to 1f))
        assertEquals(ControllerPacket.RIGHT_FLAG, last(1).buttons)
        assertEquals(0, last(0).buttons)
    }

    @Test fun `each shakes when it's told to, and the others don't`() {
        for (i in 11..13) Pads.plug(i)
        val c = begin()
        c.handleRumble(1, 20_000, 20_000)
        assertEquals(setOf(12), Pads.shaking)
        c.handleRumble(2, 20_000, 20_000); c.handleRumble(1, 0, 0)
        assertEquals(setOf(13), Pads.shaking)
    }

    @Test fun `a tap of Guide is the PC's, and holding it is Harbour's`() {
        Pads.plug(11); Pads.plug(12)
        val c = begin()
        c.press(12, KeyEvent.KEYCODE_BUTTON_MODE)
        after(100)
        assertEquals("nothing until it's known", 0, last(1).buttons)
        c.lift(12, KeyEvent.KEYCODE_BUTTON_MODE)
        assertEquals(ControllerPacket.SPECIAL_BUTTON_FLAG, last(1).buttons)
        after(200)
        assertEquals(0, last(1).buttons)
        assertEquals(0, menus)

        val before = ShadowBridge.states.size
        c.press(12, KeyEvent.KEYCODE_BUTTON_MODE)
        after(600)
        assertEquals(1, menus)
        c.lift(12, KeyEvent.KEYCODE_BUTTON_MODE)
        after(600)
        assertEquals(1, menus)
        assertFalse(ShadowBridge.states.drop(before).any { it.buttons != 0 })
    }

    @Test fun `Guide with something else is the PC's at once`() {
        Pads.plug(11)
        val c = begin()
        c.press(11, KeyEvent.KEYCODE_BUTTON_MODE)
        c.press(11, KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(ControllerPacket.SPECIAL_BUTTON_FLAG or ControllerPacket.A_FLAG, last(0).buttons)
        after(1000)
        c.lift(11, KeyEvent.KEYCODE_BUTTON_A); c.lift(11, KeyEvent.KEYCODE_BUTTON_MODE)
        assertEquals(0, last(0).buttons)
        assertEquals(0, menus)
    }

    @Test fun `Start, Select and both bumpers bring the menu too, once they're let go`() {
        Pads.plug(11)
        val c = begin()
        val all = listOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT)
        all.forEach { c.press(11, it) }
        assertEquals(0, menus)
        all.forEach { c.lift(11, it) }
        assertEquals(1, menus)
        c.press(11, KeyEvent.KEYCODE_BUTTON_A); c.lift(11, KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(1, menus)
    }

    @Test fun `everything is let go of when the menu opens`() {
        Pads.plug(11); Pads.plug(12)
        val c = begin()
        c.press(11, KeyEvent.KEYCODE_BUTTON_A)
        c.handleMotionEvent(Pads.sticks(12, MotionEvent.AXIS_X to 1f, MotionEvent.AXIS_GAS to 1f))
        assertEquals(255, last(1).right)
        c.letGo()
        for (p in 0..1) last(p).run { assertEquals(listOf(0, 0, 0), listOf(buttons, x, right)) }
    }

    @Test fun `a controller can be a mouse for a while`() {
        Pads.plug(11); Pads.plug(12)
        val c = begin()
        c.toggleMouse(1)
        assertEquals(listOf(false, true), c.players().map { it.mouse })
        c.handleMotionEvent(Pads.sticks(12, MotionEvent.AXIS_X to 1f))
        after(200)
        assertTrue(ShadowBridge.said("mouse").isNotEmpty())
        c.press(12, KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(1, ShadowBridge.said("click").size)
        assertFalse(ShadowBridge.states.any { it.number == 1 && it.buttons != 0 })
        c.toggleMouse(1)
        c.lift(12, KeyEvent.KEYCODE_BUTTON_A)
        c.press(12, KeyEvent.KEYCODE_BUTTON_B)
        assertEquals(ControllerPacket.B_FLAG, last(1).buttons)
    }

    /** One on a cable that the TV has no driver for. */
    private class Wire(id: Int, listener: ControllerHandler) : com.limelight.binding.input.driver.AbstractController(id, listener, Pads.XBOX, 0x02EA) {
        init { type = MoonBridge.LI_CTYPE_XBOX }
        override fun start() = true
        override fun stop() = Unit
        override fun rumble(low: Short, high: Short) = Unit
        override fun rumbleTriggers(l: Short, r: Short) = Unit
    }

    @Test fun `one on a cable is as good as any`() {
        Pads.plug(11)
        val c = begin()
        fun say(buttons: Int, x: Float = 0f) = Thread { c.reportControllerState(0, buttons, x, 0f, 0f, 0f, 0f, 0f) }.run { start(); join(); shadowOf(Looper.getMainLooper()).idle() }
        c.deviceAdded(Wire(0, c))
        assertEquals(listOf(0, 1), ShadowBridge.arrived)
        say(ControllerPacket.A_FLAG, 1f)
        assertEquals(ControllerPacket.A_FLAG, last(1).buttons)
        assertTrue(last(1).x > 30_000)
        say(0)

        say(ControllerPacket.SPECIAL_BUTTON_FLAG); say(0)
        assertEquals(ControllerPacket.SPECIAL_BUTTON_FLAG, last(1).buttons)
        after(200)
        assertEquals(0, last(1).buttons)

        say(ControllerPacket.SPECIAL_BUTTON_FLAG)
        after(600)
        assertEquals(1, menus)
        menu = true
        c.letGo()
        val before = ShadowBridge.states.size
        say(0); say(ControllerPacket.DOWN_FLAG); say(0); say(ControllerPacket.A_FLAG)
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_BUTTON_A), pressed)
        menu = false
        // Still held from choosing something, which isn't for the game.
        say(ControllerPacket.A_FLAG); say(0)
        assertFalse(ShadowBridge.states.drop(before).any { it.buttons != 0 })
        say(ControllerPacket.A_FLAG)
        assertEquals(ControllerPacket.A_FLAG, last(1).buttons)
    }
}
