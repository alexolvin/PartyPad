package io.github.alexolvin.partypad.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import io.github.alexolvin.partypad.config.Tunables
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Applies the per-tile volume trim (UX3 §1.3) to the decoded PCM: the gain in
 * tenths of dB is converted to a linear amplitude factor `10^(dB/20)` and every
 * sample is hard-clamped to [-1, 1] (float) / [-32768, 32767] (16-bit) after
 * the gain — the §4.4 overflow guard that matters at the UX7 +10 dB ceiling.
 *
 * UX7 §4.6: the gain is MUTABLE — [setGainDbX10] (via [LiveGainSink]) retargets
 * the factor from the next PCM buffer, so the editor slider changes the volume
 * of a RUNNING clip without rebuilding the player. The engine passes the tapped
 * tile's [io.github.alexolvin.partypad.domain.Tile.gainDbX10] into the renderers
 * factory before `prepare()` as the initial value.
 *
 * UX7 §4: at 0 dB the processor stays ACTIVE but copies the input buffer
 * byte-for-byte (signal identical — T-TP-4: 0 dB ⇒ captured PCM == decoded
 * reference). It can no longer bypass itself at construction: a tile that
 * starts at 0 dB and is then turned up live must process from the first buffer
 * after the change, and [AudioProcessor.onConfigure] runs only once per stream.
 *
 * Formats: interleaved PCM 16-bit and 32-bit float — the two layouts the
 * platform decoders report on the wall device. Any other encoding bypasses the
 * processor rather than misreading samples.
 *
 * Placement: before the debug `TeeAudioProcessor` in the chain, so the captured
 * WAV contains the trimmed signal; in release it is the only processor on the
 * sink and the only mechanism that changes the signal level (UX3 §1.3).
 */
class TileGainProcessor(initialGainDbX10: Int) : BaseAudioProcessor(), LiveGainSink {

    /** False until [onConfigure] accepts the stream. */
    private var mode = Mode.BYPASS

    /** The live target (UX7 §4.6) — written from the UI thread, read per buffer. */
    @Volatile
    private var targetGainDbX10: Int = initialGainDbX10

    /** Cached linear factor + the gain it belongs to (recomputed on change only). */
    private var factorGainDbX10 = Tunables.gainDefaultDbX10
    private var factorLinear = 1.0

    /** Read-only view of the live target for the instrumented §4.6 check. */
    override val liveGainDbX10: Int get() = targetGainDbX10

    private enum class Mode {
        /** Inactive: the pipeline never routes buffers here. */
        BYPASS,

        /** Interleaved PCM 16-bit little-endian. */
        PCM16,

        /** Interleaved 32-bit-float little-endian. */
        FLOAT,
    }

    override fun setGainDbX10(gainDbX10: Int) {
        targetGainDbX10 = gainDbX10
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        mode = Mode.BYPASS
        if (inputAudioFormat == AudioProcessor.AudioFormat.NOT_SET) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        mode = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> Mode.PCM16
            C.ENCODING_PCM_FLOAT -> Mode.FLOAT
            else -> Mode.BYPASS
        }
        // UX7 §4: NO bypass at 0 dB — the format decides, the gain only decides
        // the per-buffer path (0 dB = byte-identical copy in [queueInput]).
        if (mode == Mode.BYPASS) return AudioProcessor.AudioFormat.NOT_SET
        // Passthrough: same samples, same format — only the values change.
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) {
            // The pipeline feeds the shared AudioProcessor.EMPTY_BUFFER on drains
            // (getOutput → processData); replaceOutputBuffer(0) returns that same
            // static instance, so a relative put() would be a self-put and throw
            // "The source buffer is this buffer". TeeAudioProcessor guards the same
            // way; without this, every 0 dB clip died on its first render.
            return
        }
        val bytesPerSample = when (mode) {
            Mode.PCM16 -> Short.SIZE_BYTES
            Mode.FLOAT -> Float.SIZE_BYTES
            Mode.BYPASS -> 0
        }
        if (mode == Mode.BYPASS || targetGainDbX10 == Tunables.gainDefaultDbX10) {
            // Defensive passthrough: the pipeline never routes to an inactive
            // processor; at 0 dB (UX7 §4) the output must stay byte-identical.
            val output = replaceOutputBuffer(bytes)
            output.put(inputBuffer)
            output.flip()
            return
        }
        val gain = targetGainDbX10
        if (gain != factorGainDbX10) {
            factorGainDbX10 = gain
            factorLinear = PcmGain.linearFactor(gain)
        }
        val samples = bytes / bytesPerSample
        val output = replaceOutputBuffer(bytes)
        val src = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val factor = factorLinear
        when (mode) {
            Mode.PCM16 -> {
                val inS = src.asShortBuffer()
                val outS = output.asShortBuffer()
                var i = 0
                while (i < samples) {
                    outS.put(i, PcmGain.apply16(inS.get(i).toInt(), factor).toShort())
                    i += 1
                }
            }

            Mode.FLOAT -> {
                val inF = src.asFloatBuffer()
                val outF = output.asFloatBuffer()
                var i = 0
                while (i < samples) {
                    outF.put(i, PcmGain.applyFloat(inF.get(i), factor))
                    i += 1
                }
            }

            else -> Unit
        }
        output.position(samples * bytesPerSample)
        output.flip()
        // AudioProcessingPipeline.processData re-feeds the same input buffer to every
        // processor until it is consumed (its continueLoop also checks output presence,
        // so an unconsumed-but-producing processor reprocesses one decoder block forever).
        inputBuffer.position(inputBuffer.position() + bytes)
    }
}