package dev.sysmoon.harbour

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.TrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import dev.sysmoon.harbour.play.PlayerActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The real thing that picks tracks, rather than something standing in for it: it has the last word on what's heard and read. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class PickerTest {
    private val app: android.content.Context = RuntimeEnvironment.getApplication()
    private var asked = 0
    private val picker = PlayerActivity.Picker(app).apply { init({ asked++ }, DefaultBandwidthMeter.getSingletonInstance(app)) }
    private var cannot = ""

    private fun able(type: Int) = object : RendererCapabilities {
        override fun getName() = "$type"
        override fun getTrackType() = type
        override fun supportsMixedMimeTypeAdaptation() = 0
        override fun supportsFormat(f: Format) = RendererCapabilities.create(
            if (MimeTypes.getTrackType(f.sampleMimeType) != type) C.FORMAT_UNSUPPORTED_TYPE else if (f.id == cannot) C.FORMAT_UNSUPPORTED_SUBTYPE else C.FORMAT_HANDLED)
    }

    private fun track(id: Int, mime: String, language: String, flags: Int = 0) =
        TrackGroup("$id", Format.Builder().setId(id).setSampleMimeType(mime).setLanguage(language).setSelectionFlags(flags).setChannelCount(if (mime.startsWith("audio")) 6 else -1).build())

    private val film = TrackGroupArray(track(1, MimeTypes.VIDEO_H265, "und"),
        track(2, MimeTypes.AUDIO_E_AC3, "en", C.SELECTION_FLAG_DEFAULT), track(3, MimeTypes.AUDIO_E_AC3, "fr"), track(4, MimeTypes.AUDIO_E_AC3, "en"),
        track(5, MimeTypes.APPLICATION_SUBRIP, "en", C.SELECTION_FLAG_DEFAULT), track(6, MimeTypes.APPLICATION_SUBRIP, "fr", C.SELECTION_FLAG_FORCED), track(9, MimeTypes.APPLICATION_PGS, "de"))

    /** What would play, by its number in the film. */
    private fun plays(): String {
        val kinds = arrayOf<RendererCapabilities>(able(C.TRACK_TYPE_VIDEO), able(C.TRACK_TYPE_AUDIO), able(C.TRACK_TYPE_TEXT))
        val out: TrackSelector = picker
        return out.selectTracks(kinds, film, MediaSource.MediaPeriodId(Any()), Timeline.EMPTY).selections.joinToString { it?.selectedFormat?.id ?: "-" }
    }

    @Test fun `what was asked for is what plays`() {
        assertEquals("nobody has said", "1, 2, -", plays())
        picker.choose(1, 3, ""); assertEquals("the French", "1, 3, -", plays())
        picker.choose(2, 3, "6"); assertEquals("the director, in French", "1, 4, 6", plays())
        picker.choose(2, 3, "9"); assertEquals("pictures of words", "1, 4, 9", plays())
        picker.choose(0, 3, ""); assertEquals("off means off, whatever the film would like", "1, 2, -", plays())
        assertEquals("told every time", 4, asked)
        picker.choose(0, 3, ""); assertEquals("and not when nothing's changed", 4, asked)
    }

    @Test fun `what can't be had`() {
        picker.choose(1, 2, "7"); assertEquals("Silo knows of two sounds and there are three, so which is which is anyone's guess", "1, 2, -", plays())
        cannot = "3"; picker.choose(1, 3, ""); assertEquals("something is better than silence", "1, 2, -", plays())
    }
}
