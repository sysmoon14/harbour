package dev.sysmoon.harbour.game

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.view.Display
import com.limelight.nvstream.NvConnection
import com.limelight.nvstream.jni.MoonBridge
import com.limelight.preferences.PreferenceConfiguration
import dev.sysmoon.harbour.core.Agreed
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.GamingPc
import dev.sysmoon.harbour.core.PcInfo

/** What Moonlight's half needs to be told, made out of what Harbour knows. */
object Streaming {
    fun sound(speakers: Int): MoonBridge.AudioConfiguration = when (speakers) {
        6 -> MoonBridge.AUDIO_CONFIGURATION_51_SURROUND
        8 -> MoonBridge.AUDIO_CONFIGURATION_71_SURROUND
        else -> MoonBridge.AUDIO_CONFIGURATION_STEREO
    }

    fun preferences(look: GameLook, lines: Int) = PreferenceConfiguration().apply {
        width = GameLook.wide(lines); height = lines; fps = look.fps
        bitrate = look.rate(lines)
        enablePerfOverlay = look.figures
    }

    fun plan(pc: GamingPc, info: PcInfo, agreed: Agreed, prefs: PreferenceConfiguration, speakers: Int, formats: Int, hz: Float) = NvConnection.Plan().apply {
        address = pc.address
        appVersion = info.version
        gfeVersion = info.gfe
        rtspSessionUrl = agreed.url.ifEmpty { null }
        serverCodecModeSupport = info.codecs
        width = prefs.width; height = prefs.height; fps = prefs.fps; bitrate = prefs.bitrate
        refreshRateX100 = (hz * 100).toInt()
        sound = Streaming.sound(speakers)
        videoFormats = formats
        colorSpace = MoonBridge.COLORSPACE_REC_709
        colorRange = MoonBridge.COLOR_RANGE_LIMITED
        key = agreed.key
        iv = agreed.iv
    }

    /** Whether the TV's own chip can keep up with a picture of so many [lines]. Never mind the oldest way of sending one: at that size nobody would. */
    fun able(lines: Int, fps: Int): Boolean = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
            !c.isEncoder && c.hard && c.supportedTypes.any { t -> (t.equals("video/hevc", true) || t.equals("video/av01", true)) && c.getCapabilitiesForType(t).videoCapabilities?.areSizeAndRateSupported(GameLook.wide(lines), lines, fps.toDouble()) == true }
        }
    }.getOrDefault(false)

    private val MediaCodecInfo.hard get() = if (Build.VERSION.SDK_INT >= 29) isHardwareAccelerated else name.lowercase().let { !it.startsWith("omx.google.") && !it.startsWith("c2.android.") }

    @Suppress("DEPRECATION")
    fun hdr(d: Display?) = d?.hdrCapabilities?.supportedHdrTypes?.contains(Display.HdrCapabilities.HDR_TYPE_HDR10) == true

    /** The graphics chip's name for itself. A few of them have oddities that Moonlight knows of. Asked on whichever thread wants to know, away from any screen. */
    fun chip(): String = runCatching {
        val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        EGL14.eglInitialize(d, IntArray(1), 0, IntArray(1), 0)
        val found = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(d, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, found, 0, 1, IntArray(1), 0)
        val c = EGL14.eglCreateContext(d, found[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        val s = EGL14.eglCreatePbufferSurface(d, found[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(d, s, s, c)
        val name = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty()
        // The rest of the app draws with the same one, so only what was made here is given back.
        EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(d, s)
        EGL14.eglDestroyContext(d, c)
        name
    }.getOrDefault("")
}
