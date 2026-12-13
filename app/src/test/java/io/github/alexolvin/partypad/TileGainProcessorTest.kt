package io.github.alexolvin.partypad

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessingPipeline
import com.google.common.collect.ImmutableList
import io.github.alexolvin.partypad.audio.TileGainProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

/**
 * UX7 §4.6 on-device regression: [AudioProcessingPipeline.getOutput] feeds the
 * shared [AudioProcessor.EMPTY_BUFFER] on drains; a relative put() of that
 * static instance into the processor's own output buffer is a self-put and
 * threw "The source buffer is this buffer", killing playback of every 0 dB
 * clip a few ms after start (TeeAudioProcessor guards the same case).
 */
class TileGainProcessorTest {

    private val pcm16 = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)

    private val pattern = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)

    private fun pipeline(gainDbX10: Int) =
        AudioProcessingPipeline(ImmutableList.of(TileGainProcessor(gainDbX10)))

    @Test
    fun zero_db_clip_copies_bytes_and_survives_empty_drain() {
        val p = pipeline(0)
        p.configure(pcm16)
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        // On-device order: the first render tick drains (getOutput → processData
        // with EMPTY_BUFFER) before any decoder buffer is queued.
        assertEquals(0, p.getOutput().remaining())
        p.queueInput(ByteBuffer.wrap(pattern))
        val out = p.getOutput()
        assertEquals(8, out.remaining())
        val actual = ByteArray(8)
        out.get(actual)
        assertArrayEquals(pattern, actual)
        // The drain path: pipeline feeds EMPTY_BUFFER into every active processor.
        assertEquals(0, p.getOutput().remaining())
    }

    @Test
    fun gained_clip_survives_empty_drain() {
        val p = pipeline(100)
        p.configure(pcm16)
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertEquals(0, p.getOutput().remaining())
        p.queueInput(ByteBuffer.wrap(pattern))
        val out = p.getOutput()
        assertEquals(8, out.remaining())
        val discard = ByteArray(8)
        out.get(discard)
        assertEquals(0, p.getOutput().remaining())
    }
}