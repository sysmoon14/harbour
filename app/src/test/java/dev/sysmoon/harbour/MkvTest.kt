package dev.sysmoon.harbour

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import dev.sysmoon.harbour.play.Mkv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer

/** Where a film can be begun from, by its own index. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class MkvTest {
    private fun id(v: Long): ByteArray = generateSequence(v) { it shr 8 }.takeWhile { it > 0 }.map { it.toByte() }.toList().reversed().toByteArray()
    private fun el(id: Long, vararg parts: ByteArray): ByteArray { val body = parts.fold(ByteArray(0)) { a, b -> a + b }; return id(id) + ByteBuffer.allocate(8).putLong(body.size.toLong() or (1L shl 56)).array() + body }
    private fun n(id: Long, v: Long) = el(id, ByteBuffer.allocate(8).putLong(v).array())
    private fun cue(time: Long, vararg of: Pair<Long, Long>) = el(0xBB, n(0xB3, time), *of.map { (track, at) -> el(0xB7, n(0xF7, track), n(0xF1, at)) }.toTypedArray())

    /** Track 1 is the picture and 3 is subtitles. */
    private fun film(vararg cues: ByteArray) = el(0x1A45DFA3, el(0x4282, "matroska".toByteArray()), n(0x4287, 4), n(0x4285, 2)) + el(0x18538067,
        el(0x1549A966, n(0x2AD7B1, 1_000_000), el(0x4489, ByteBuffer.allocate(8).putDouble(90_000.0).array())),
        el(0x1654AE6B,
            el(0xAE, n(0xD7, 1), n(0x73C5, 1), n(0x83, 1), el(0x86, "V_VP9".toByteArray()), el(0xE0, n(0xB0, 1920), n(0xBA, 1080))),
            el(0xAE, n(0xD7, 3), n(0x73C5, 3), n(0x83, 17), el(0x86, "S_TEXT/UTF8".toByteArray()))),
        el(0x1C53BB6B, *cues),
        el(0x1F43B675, n(0xE7, 0), el(0xA3, byteArrayOf(0x81.toByte(), 0, 0, 0x80.toByte(), 1, 2, 3))))

    private fun index(e: Extractor, film: ByteArray): SeekMap {
        var map: SeekMap? = null
        e.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = DiscardingTrackOutput()
            override fun endTracks() = Unit
            override fun seekMap(m: SeekMap) { map = m }
        })
        fun from(at: Long): ExtractorInput { val s = ByteArrayInputStream(film, at.toInt(), film.size - at.toInt()); return DefaultExtractorInput(DataReader { b, o, l -> s.read(b, o, l) }, at, film.size.toLong()) }
        assertTrue(e.sniff(from(0)))
        var input = from(0); val holder = PositionHolder()
        while (map == null) when (e.read(input, holder)) { Extractor.RESULT_SEEK -> input = from(holder.position); Extractor.RESULT_END_OF_INPUT -> break }
        return map!!
    }

    private val film = film(cue(0, 1L to 100), cue(3_000, 3L to 150), cue(10_000, 3L to 210, 1L to 200), cue(14_000, 3L to 260), cue(20_000, 1L to 300))
    private fun SeekMap.around(s: Double) = getSeekPoints((s * 1e6).toLong()).let { listOf(it.first.timeUs / 1000, it.second.timeUs / 1000) }

    @Test fun `it only begins where there's a whole picture`() {
        val theirs = index(MatroskaExtractor(androidx.media3.extractor.text.DefaultSubtitleParserFactory()), film)
        assertEquals("what comes with the player would begin at a subtitle. If this fails it has been put right there, and this can go", listOf(14_000L, 20_000L), theirs.around(15.0))
        val ours = index(Mkv(), film)
        assertEquals(listOf(10_000L, 20_000L), ours.around(15.0))
        assertEquals(listOf(0L, 10_000L), ours.around(4.0))
        assertEquals("the picture's place, not the subtitle's beside it", 100L, ours.getSeekPoints(10_000_000).first.position - ours.getSeekPoints(0).first.position)
        assertEquals(90_000_000L, ours.durationUs)
    }

    @Test fun `an index with nothing of the picture's in it is better than none`() {
        assertEquals(listOf(3_000L, 14_000L), index(Mkv(), film(cue(0, 1L to 100), cue(3_000, 3L to 150), cue(14_000, 3L to 260))).around(5.0))
    }

    @Test fun `every other kind of file is still read`() {
        val theirs = androidx.media3.extractor.DefaultExtractorsFactory().createExtractors().map { it.javaClass.simpleName }
        val ours = Mkv.Kinds().createExtractors().map { it.javaClass.simpleName }
        assertEquals(theirs.map { if (it == "MatroskaExtractor") "Mkv" else it }.sorted(), ours.sorted())
    }
}
