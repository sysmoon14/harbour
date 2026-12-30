package dev.sysmoon.harbour

import android.content.ComponentName
import android.hardware.input.InputManager
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import com.limelight.nvstream.jni.MoonBridge
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowInputEvent
import org.robolectric.util.ReflectionHelpers

/** Controllers, a remote, and whatever else might be connected to a TV. Android 11's, as that needs the least pretending. */
object Pads {
    const val XBOX = 0x045E
    const val SONY = 0x054C
    private const val STICKS = InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK
    val here = LinkedHashMap<Int, InputDevice>()
    val listeners = ArrayList<InputManager.InputDeviceListener>()
    val shaking = HashSet<Int>()

    /** Nothing connected. Only a Shield has the service that knows about its own controllers. */
    fun clear() {
        here.clear(); listeners.clear(); shaking.clear()
        shadowOf(RuntimeEnvironment.getApplication()).declareComponentUnbindable(ComponentName("com.nvidia.blakepairing", "com.nvidia.blakepairing.AccessoryService"))
    }

    /** [quietly] was here before anybody was listening. */
    fun plug(id: Int, name: String = "Xbox Wireless Controller", maker: Int = XBOX, unique: String = "pad $id", sources: Int = STICKS, axes: Boolean = true, hat: Boolean = true): InputDevice {
        val d = InputDevice::class.java.declaredConstructors.first { it.parameterCount > 10 }.apply { isAccessible = true }
            .newInstance(id, 1, 0, name, maker, 0x02FD, unique, true, sources, InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC, null as KeyCharacterMap?, true, false, false) as InputDevice
        val range = InputDevice::class.java.getDeclaredMethod("addMotionRange", Int::class.java, Int::class.java, Float::class.java, Float::class.java, Float::class.java, Float::class.java, Float::class.java).apply { isAccessible = true }
        fun axis(vararg a: Int, low: Float = -1f) = a.forEach { range.invoke(d, it, InputDevice.SOURCE_JOYSTICK, low, 1f, 0f, 0f, 0f) }
        if (axes) { axis(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ); axis(MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS, low = 0f) }
        if (hat) axis(MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y)
        here[id] = d
        listeners.toList().forEach { it.onInputDeviceAdded(id) }
        shadowOf(Looper.getMainLooper()).idle()
        return d
    }

    fun remote(id: Int) = plug(id, "Living room remote", 0x0957, sources = InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_DPAD, axes = false, hat = false)

    fun unplug(id: Int) {
        here.remove(id)
        listeners.toList().forEach { it.onInputDeviceRemoved(id) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    fun key(id: Int, code: Int, down: Boolean, again: Int = 0): KeyEvent {
        val now = SystemClock.uptimeMillis()
        return KeyEvent(now, now, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code, again, 0, id, 0, 0, here[id]?.sources ?: InputDevice.SOURCE_KEYBOARD).also { from(it, id) }
    }

    fun sticks(id: Int, vararg axes: Pair<Int, Float>): MotionEvent {
        val now = SystemClock.uptimeMillis()
        val p = MotionEvent.PointerProperties().apply { this.id = 0; toolType = MotionEvent.TOOL_TYPE_UNKNOWN }
        val c = MotionEvent.PointerCoords().apply { axes.forEach { (a, v) -> setAxisValue(a, v) } }
        return MotionEvent.obtain(now, now, MotionEvent.ACTION_MOVE, 1, arrayOf(p), arrayOf(c), 0, 0, 1f, 1f, id, 0, InputDevice.SOURCE_JOYSTICK, 0).also { from(it, id) }
    }

    /** Here an event has to be told whose it is. */
    private fun from(e: InputEvent, id: Int) = Shadow.extract<ShadowInputEvent>(e).setDevice(here[id])
}

@Implements(InputDevice::class)
class ShadowPad : org.robolectric.shadows.ShadowInputDevice() {
    @RealObject private lateinit var me: InputDevice
    @Implementation protected fun hasKeys(vararg keys: Int) = BooleanArray(keys.size) { keys[it] != 0 && me.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD }

    companion object {
        @JvmStatic @Implementation fun getDevice(id: Int): InputDevice? = Pads.here[id]
        @JvmStatic @Implementation fun getDeviceIds(): IntArray = Pads.here.keys.toIntArray()
    }
}

@Implements(InputManager::class)
class ShadowPads : org.robolectric.shadows.ShadowInputManager() {
    @Implementation protected fun getInputDevice(id: Int): InputDevice? = Pads.here[id]
    @Implementation override fun getInputDeviceIds(): IntArray = Pads.here.keys.toIntArray()
    @Implementation protected fun registerInputDeviceListener(l: InputManager.InputDeviceListener, h: Handler?) { Pads.listeners += l }
    @Implementation protected fun unregisterInputDeviceListener(l: InputManager.InputDeviceListener) { Pads.listeners -= l }
}

/** What shakes in a controller. */
@Implements(className = "android.hardware.input.InputManager\$InputDeviceVibrator", isInAndroidSdk = false)
class ShadowShake {
    @RealObject private lateinit var me: Any
    @Implementation protected fun hasVibrator() = true
    @Implementation protected fun vibrate(uid: Int, app: String?, how: VibrationEffect?, why: String?, what: AudioAttributes?) { Pads.shaking += ReflectionHelpers.getField<Int>(me, "mDeviceId") }
    @Implementation protected fun cancel() { Pads.shaking -= ReflectionHelpers.getField<Int>(me, "mDeviceId") }
}

/** The PC, as far as the native half goes: it keeps what it's sent. */
@Implements(MoonBridge::class)
class ShadowBridge {
    /** One controller's state. [mask] has a bit for every player there is. */
    data class State(val number: Int, val mask: Int, val buttons: Int, val left: Int = 0, val right: Int = 0, val x: Int = 0, val y: Int = 0)

    companion object {
        val sent = java.util.concurrent.CopyOnWriteArrayList<Any>()
        val states get() = sent.filterIsInstance<State>()
        /** Whose controllers have arrived, in order. */
        val arrived get() = sent.filterIsInstance<Pair<*, *>>().filter { it.first == "arrival" }.map { it.second as Int }
        fun said(what: String) = sent.filterIsInstance<Pair<*, *>>().filter { it.first == what }.map { it.second }
        var starts = 0
        var stops = 0
        /** What a start comes to. */
        var result = 0
        /** Moonlight's marks for the ports it can't get through, if there are any. */
        var shut = 0
        fun clear() { sent.clear(); starts = 0; stops = 0; result = 0; shut = 0 }

        @JvmStatic @Implementation fun __staticInitializer__() = ReflectionHelpers.setStaticField(MoonBridge::class.java, "AUDIO_CONFIGURATION_STEREO", MoonBridge.AudioConfiguration(2, 3))
        @JvmStatic @Implementation fun startConnection(address: String?, version: String?, gfe: String?, url: String?, codecs: Int, w: Int, h: Int, fps: Int, bitrate: Int, packet: Int, remote: Int, sound: Int, formats: Int, hz: Int, key: ByteArray?, iv: ByteArray?, caps: Int, space: Int, range: Int): Int {
            starts++
            sent += "start" to "$address ${w}x$h@$fps $bitrate"
            if (shut != 0) { MoonBridge.bridgeClStageFailed(shut, 110); return 110 }
            return result
        }
        @JvmStatic @Implementation fun stopConnection() { stops++ }
        @JvmStatic @Implementation fun interruptConnection() = Unit
        @JvmStatic @Implementation fun getLaunchUrlQueryParameters() = "&corever=1"
        @JvmStatic @Implementation fun getEstimatedRttInfo() = 0L
        @JvmStatic @Implementation fun guessControllerType(vendor: Int, product: Int): Byte = 0
        @JvmStatic @Implementation fun guessControllerHasPaddles(vendor: Int, product: Int) = false
        @JvmStatic @Implementation fun guessControllerHasShareButton(vendor: Int, product: Int) = false
        @JvmStatic @Implementation fun sendMultiControllerInput(number: Short, mask: Short, buttons: Int, l: Byte, r: Byte, x: Short, y: Short, x2: Short, y2: Short) { sent += State(number.toInt(), mask.toInt() and 0xFFFF, buttons, l.toInt() and 255, r.toInt() and 255, x.toInt(), y.toInt()) }
        @JvmStatic @Implementation fun sendControllerArrivalEvent(number: Byte, mask: Short, type: Byte, buttons: Int, can: Short): Int { sent += "arrival" to number.toInt(); return 0 }
        @JvmStatic @Implementation fun sendControllerBatteryEvent(number: Byte, state: Byte, percent: Byte) = 0
        @JvmStatic @Implementation fun sendControllerMotionEvent(number: Byte, type: Byte, x: Float, y: Float, z: Float) = 0
        @JvmStatic @Implementation fun sendKeyboardInput(key: Short, direction: Byte, modifier: Byte, flags: Byte) { sent += "key" to (key.toInt() and 0xFF) * (if (direction == com.limelight.nvstream.input.KeyboardPacket.KEY_DOWN) 1 else -1) }
        @JvmStatic @Implementation fun sendMouseMove(x: Short, y: Short) { sent += "mouse" to (x.toInt() to y.toInt()) }
        @JvmStatic @Implementation fun sendMouseButton(what: Byte, button: Byte) { sent += "click" to button.toInt() }
        @JvmStatic @Implementation fun getPortFlagsFromTerminationErrorCode(code: Int) = 0
        @JvmStatic @Implementation fun getPortFlagsFromStage(stage: Int) = stage
        @JvmStatic @Implementation fun getStageName(stage: Int) = "a stage"
    }
}
