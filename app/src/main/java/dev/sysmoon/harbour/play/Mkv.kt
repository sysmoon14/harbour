package dev.sysmoon.harbour.play

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import dev.sysmoon.harbour.core.Place
import dev.sysmoon.harbour.core.Places

/**
 * Reads the kind of file most films are in. Such a file has an index of places to begin from, and in most of them that has
 * every subtitle in it as well as every whole picture. What the player comes with takes them all for whole pictures, so
 * after a skip there was nothing to show until the next one, which can be ten seconds of film away. This uses only the
 * real ones.
 */
@UnstableApi
internal class Mkv : MatroskaExtractor(DefaultSubtitleParserFactory(), FLAG_EMIT_RAW_SUBTITLE_DATA) {
    private val pictures = HashSet<Long>()
    private val index = ArrayList<Place>()
    private var number = 0L
    private var kind = 0L
    private var time = 0L
    private var whose = 0L

    override fun getElementType(id: Int) = super.getElementType(if (id == CUE_TRACK) CUE_CLUSTER else id)

    override fun startMasterElement(id: Int, at: Long, size: Long) {
        when (id) {
            TRACK -> { number = 0; kind = 0 }
            CUES -> index.clear()
            CUE_TRACKS -> whose = 0
        }
        super.startMasterElement(id, at, size)
    }

    override fun integerElement(id: Int, value: Long) {
        when (id) {
            CUE_TIME -> { time = value; return }
            CUE_TRACK -> { whose = value; return }
            CUE_CLUSTER -> { index += Place(time, whose, value); return }
            TRACK_NUMBER -> number = value
            TRACK_KIND -> kind = value
        }
        super.integerElement(id, value)
    }

    override fun endMasterElement(id: Int) {
        if (id == TRACK && kind == PICTURES) pictures += number
        if (id == CUES) {
            for (p in Places.whole(index, pictures)) {
                super.startMasterElement(CUE, 0, 0)
                super.integerElement(CUE_TIME, p.time)
                super.integerElement(CUE_CLUSTER, p.at)
            }
            index.clear()
        }
        super.endMasterElement(id)
    }

    /** This for those, and what the player comes with for the rest. */
    class Kinds : ExtractorsFactory {
        private val rest = DefaultExtractorsFactory()
        private fun with(all: Array<Extractor>): Array<Extractor> = (listOf<Extractor>(Mkv()) + all.filter { it !is MatroskaExtractor }).toTypedArray()
        override fun createExtractors() = with(rest.createExtractors())
        override fun createExtractors(uri: Uri, headers: Map<String, List<String>>) = with(rest.createExtractors(uri, headers))
        override fun setSubtitleParserFactory(f: SubtitleParser.Factory): ExtractorsFactory = apply { rest.setSubtitleParserFactory(f) }
        @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
        override fun experimentalSetTextTrackTranscodingEnabled(on: Boolean): ExtractorsFactory = apply { rest.experimentalSetTextTrackTranscodingEnabled(on) }
    }

    private companion object {
        const val TRACK = 0xAE
        const val TRACK_NUMBER = 0xD7
        const val TRACK_KIND = 0x83
        const val PICTURES = 1L
        const val CUES = 0x1C53BB6B
        const val CUE = 0xBB
        const val CUE_TIME = 0xB3
        const val CUE_TRACKS = 0xB7
        const val CUE_TRACK = 0xF7
        const val CUE_CLUSTER = 0xF1
    }
}
