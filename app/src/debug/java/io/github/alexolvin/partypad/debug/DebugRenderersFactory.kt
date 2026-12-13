package io.github.alexolvin.partypad.debug

import android.content.Context
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import io.github.alexolvin.partypad.audio.LiveGainSink
import io.github.alexolvin.partypad.audio.TileGainProcessor
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Debug [RenderersFactory] (4.3): routes the decoded audio through a
 * [TeeAudioProcessor] → [WavFileAudioBufferSink] so every clip is captured as a WAV in
 * `files/pcm/capture-<n>_0001.wav` for offline verification (T-P4-1/2/3, T-TP-4). The prefix is
 * reported via [DebugEventLog.pcmCapture] so the e2e driver knows which file to pull.
 *
 * Release builds never reference this class (gate G6): [RenderersFactoryProvider.factoryFor]
 * stays null, so [PlayerFactory] uses [io.github.alexolvin.partypad.audio.TileRenderersFactory]
 * and the sink is absent from the release dex.
 */
class DebugRenderersFactory(
    context: Context,
    private val gainDbX10: Int,
) : DefaultRenderersFactory(context), LiveGainSink {

    /** UX7 §4.6: the processor installed in the sink — the engine retargets it live. */
    val gainProcessor = TileGainProcessor(gainDbX10)

    override fun setGainDbX10(gainDbX10: Int) = gainProcessor.setGainDbX10(gainDbX10)

    override val liveGainDbX10: Int get() = gainProcessor.liveGainDbX10

    override fun buildAudioSink(
        context: Context,
        floatOutputEnabled: Boolean,
        enableOffload: Boolean,
    ): AudioSink? {
        val n = counter.incrementAndGet()
        // The WavFileAudioBufferSink opens <prefix>-0000.wav with RandomAccessFile, which does NOT
        // create parent directories — and the e2e test wipes files/ via clear_data before each run.
        // Create files/pcm/ here so the sink's first write doesn't fail with ENOENT.
        val filesDir = context.filesDir
        val pcmDir = File(filesDir, "pcm")
        pcmDir.mkdirs()
        val prefix = File(pcmDir, "capture-$n").absolutePath
        val sink = TeeAudioProcessor.WavFileAudioBufferSink(prefix)
        DebugEventLog.pcmCapture(prefix)
        // Gain first, tee second: the captured WAV contains the tile-trimmed
        // signal (UX3 §1.3); with gain 0 the gain processor copies byte-for-byte
        // (UX7 §4) and the capture stays identical to the decode (T-TP-4).
        val gain: AudioProcessor = gainProcessor
        val tee: AudioProcessor = TeeAudioProcessor(sink)
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(floatOutputEnabled)
            .setAudioProcessors(arrayOf(gain, tee))
            .build()
    }

    companion object {
        private val counter = AtomicInteger()
    }
}
