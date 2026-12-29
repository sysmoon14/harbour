package dev.sysmoon.harbour.play

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo.CodecProfileLevel
import android.os.Build
import android.util.Log
import android.view.Display
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import dev.sysmoon.harbour.BuildConfig
import dev.sysmoon.harbour.core.Decoder
import dev.sysmoon.harbour.core.Light
import dev.sysmoon.harbour.core.Skills

/** What this TV can really play, asked of the same places the player will ask. Never on the main thread: the first time takes a while. */
@UnstableApi
object Talents {
    /** Decoders don't come and go. */
    private val decoders by lazy { VIDEO.mapNotNull { (codec, mime) -> all(mime).firstOrNull { it.hardwareAccelerated }?.let { of(codec, it) } } }
    private val hears by lazy { SOUND.filter { (_, mime) -> all(mime).isNotEmpty() }.map { it.first }.toSet() + PLAIN }
    /** The sound most broadcasts have. */
    val mp2 by lazy { all(MimeTypes.AUDIO_MPEG_L2).isNotEmpty() }
    private val dolby by lazy {
        val best = sortedMapOf<Int, Int>()
        for (d in all(MimeTypes.VIDEO_DOLBY_VISION)) for (p in d.profileLevels) {
            val profile = bit(p.profile)
            // Android's levels start from 0, and Dolby's from 1.
            best[profile] = maxOf(best[profile] ?: 0, bit(p.level) + 1)
        }
        best.toMap()
    }

    /** The screen and the soundbar can be changed or switched off, so those are asked about each time. */
    fun of(context: Context): Skills {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        @Suppress("DEPRECATION") val kinds = display?.hdrCapabilities?.supportedHdrTypes?.toSet()
        val light = kinds?.let {
            Light(Display.HdrCapabilities.HDR_TYPE_HDR10 in it, Build.VERSION.SDK_INT >= 29 && Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS in it, Display.HdrCapabilities.HDR_TYPE_HLG in it,
                if (Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in it) dolby else emptyMap())
        }
        val out = AudioCapabilities.getCapabilities(context, FILM, null)
        val passes = PASSED.filter { out.supportsEncoding(it.first) }.associate { it.second to it.third }
        return Skills(decoders, hears, passes, light, Build.MODEL, Build.MANUFACTURER, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
    }

    private fun all(mime: String): List<MediaCodecInfo> = runCatching { MediaCodecUtil.getDecoderInfos(mime, false, false) }.onFailure { Log.w("Harbour", "No list of $mime decoders", it) }.getOrDefault(emptyList())

    private fun of(codec: String, d: MediaCodecInfo): Decoder {
        val sizes = d.capabilities?.videoCapabilities
        // The largest shape films come in, not the largest square a decoder could manage.
        val height = listOf(4320, 2160, 1080, 720).firstOrNull { h -> sizes?.isSizeSupported(h * 16 / 9, h) == true } ?: 0
        val width = if (height == 0) 0 else runCatching { sizes!!.getSupportedWidthsFor(height).upper }.getOrDefault(height * 16 / 9)
        val rate = if (height == 0) 0.0 else runCatching { sizes!!.getSupportedFrameRatesFor(height * 16 / 9, height).upper }.getOrDefault(0.0)
        val can = d.profileLevels
        val profiles = can.map { it.profile }.toSet()
        fun has(vararg p: Int) = p.any { it in profiles }
        val named: List<String>
        val deep: Boolean
        when (codec) {
            "hevc" -> {
                deep = has(CodecProfileLevel.HEVCProfileMain10, CodecProfileLevel.HEVCProfileMain10HDR10, CodecProfileLevel.HEVCProfileMain10HDR10Plus)
                named = listOf("main") + if (deep) listOf("main 10", "main10") else emptyList()
            }
            "h264" -> {
                deep = has(CodecProfileLevel.AVCProfileHigh10)
                named = listOf("constrained baseline", "baseline", "main") + (if (has(CodecProfileLevel.AVCProfileHigh)) listOf("high") else emptyList()) + if (deep) listOf("high 10") else emptyList()
            }
            "av1" -> { deep = has(CodecProfileLevel.AV1ProfileMain10, CodecProfileLevel.AV1ProfileMain10HDR10, CodecProfileLevel.AV1ProfileMain10HDR10Plus); named = listOf("main") }
            "vp9" -> { deep = has(CodecProfileLevel.VP9Profile2, CodecProfileLevel.VP9Profile2HDR); named = listOf("profile 0") + if (deep) listOf("profile 2") else emptyList() }
            else -> { deep = false; named = emptyList() }
        }
        val level = can.maxOfOrNull { bit(it.level) }?.let { top ->
            when (codec) {
                // Two bits to a level: the lower for the main tier, the higher for the high one.
                "hevc" -> HEVC.getOrNull(top / 2)
                "h264" -> AVC.getOrNull(top)
                "av1" -> top
                else -> null
            }
        }
        return Decoder(codec, d.name, named, listOfNotNull(level), if (deep) listOf(8, 10) else listOf(8), width, height, rate)
    }

    private fun bit(flag: Int) = 31 - Integer.numberOfLeadingZeros(flag.coerceAtLeast(1))

    val FILM: AudioAttributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
    private val VIDEO = listOf("hevc" to MimeTypes.VIDEO_H265, "h264" to MimeTypes.VIDEO_H264, "av1" to MimeTypes.VIDEO_AV1, "vp9" to MimeTypes.VIDEO_VP9, "mpeg2video" to MimeTypes.VIDEO_MPEG2)
    private val SOUND = listOf("aac" to MimeTypes.AUDIO_AAC, "mp3" to MimeTypes.AUDIO_MPEG, "ac3" to MimeTypes.AUDIO_AC3, "eac3" to MimeTypes.AUDIO_E_AC3, "truehd" to MimeTypes.AUDIO_TRUEHD, "dts" to MimeTypes.AUDIO_DTS,
        "flac" to MimeTypes.AUDIO_FLAC, "opus" to MimeTypes.AUDIO_OPUS, "vorbis" to MimeTypes.AUDIO_VORBIS)
    /** Not compressed at all, so there is nothing to decode. */
    private val PLAIN = listOf("pcm_s16le", "pcm_s24le")
    private val PASSED = listOf(Triple(C.ENCODING_AC3, "ac3", 6), Triple(C.ENCODING_E_AC3, "eac3", 8), Triple(C.ENCODING_DTS, "dts", 8), Triple(C.ENCODING_DOLBY_TRUEHD, "truehd", 8))
    /** Each level as the films themselves write it. */
    private val HEVC = listOf(30, 60, 63, 90, 93, 120, 123, 150, 153, 156, 180, 183, 186)
    private val AVC = listOf(10, 9, 11, 12, 13, 20, 21, 22, 30, 31, 32, 40, 41, 42, 50, 51, 52, 60, 61, 62)
}
