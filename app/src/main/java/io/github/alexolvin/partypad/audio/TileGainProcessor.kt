package io.github.alexolvin.partypad.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import io.github.alexolvin.partypad.config.StandardConstants
import io.github.alexolvin.partypad.config.Tunables
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * Applies the per-tile volume trim (UX3 §1.3) to the decoded PCM: the gain in
 * tenths of dB is fixed at construction (the engine passes the tapped tile's
 * [io.github.alexolvin.partypad.domain.Tile.gainDbX10] into the renderers
 * factory before `prepare()`), converted once per stream to a linear amplitude
 * factor `10^(dB/20)`. Samples are hard-clamped to [-1, 1] (float) /
 * [-32768, 32767] (16-bit) after the gain.
 *
 * At 0 dB — or for a non-PCM format — [onConfigure] returns
 * [AudioProcessor.AudioFormat.NOT_SET], which makes [BaseAudioProcessor.isActive]
 * false and the pipeline BYPASS the processor entirely: the signal stays
 * byte-identical (T-TP-4: 0 dB ⇒ captured PCM == decoded reference).
 *
 * Formats: interleaved PCM 16-bit and 32-bit float — the two layouts the
 * platform decoders report on the wall device. Any other encoding bypasses the
 * processor rather than misreading samples.
 *
 * Placement: before the debug `TeeAudioProcessor` in the chain, so the captured
 * WAV contains the trimmed signal; in release it is the only processor on the
 * sink and the only mechanism that changes the signal level (UX3 §1.3).
 */
class TileGainProcessor(private val gainDbX10: Int) : BaseAudioProcessor() {

    /** False until [onConfigure] accepts the stream with a non-zero gain. */
    private var mode = Mode.BYPASS

    private var gainLinear = 1.0

    private enum class Mode {
        /** Inactive: the pipeline never routes buffers here. */
        BYPASS,

        /** Interleaved PCM 16-bit little-endian. */
        PCM16,

        /** Interleaved 32-bit-float little-endian. */
        FLOAT,
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        mode = Mode.BYPASS
        gainLinear = 1.0
        if (inputAudioFormat == AudioProcessor.AudioFormat.NOT_SET) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        mode = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> Mode.PCM16
            C.ENCODING_PCM_FLOAT -> Mode.FLOAT
            else -> Mode.BYPASS
        }
        if (mode == Mode.BYPASS) return AudioProcessor.AudioFormat.NOT_SET
        if (gainDbX10 == Tunables.gainDefaultDbX10) return AudioProcessor.AudioFormat.NOT_SET
        val gainDb = gainDbX10.toDouble() / Tunables.gainDbX10PerDb
        gainLinear = StandardConstants.DB_BASE.pow(gainDb / StandardConstants.AMPLITUDE_DB_FACTOR)
        // Passthrough: same samples, same format — only the values change.
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        val bytesPerSample = when (mode) {
            Mode.PCM16 -> Short.SIZE_BYTES
            Mode.FLOAT -> Float.SIZE_BYTES
            Mode.BYPASS -> 0
        }
        if (mode == Mode.BYPASS) {
            // Defensive passthrough: the pipeline never routes to an inactive processor;
            // consume the input anyway so the contract holds if that ever changes.
            val output = replaceOutputBuffer(bytes)
            output.put(inputBuffer)
            output.flip()
            return
        }
        val samples = bytes / bytesPerSample
        val output = replaceOutputBuffer(bytes)
        val src = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        when (mode) {
            Mode.PCM16 -> {
                val inS = src.asShortBuffer()
                val outS = output.asShortBuffer()
                var i = 0
                while (i < samples) {
                    val v = Math.round(inS.get(i).toFloat() * gainLinear.toFloat())
                    outS.put(
                        i,
                        v.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    )
                    i += 1
                }
            }

            Mode.FLOAT -> {
                val inF = src.asFloatBuffer()
                val outF = output.asFloatBuffer()
                var i = 0
                while (i < samples) {
                    outF.put(i, (inF.get(i) * gainLinear.toFloat()).coerceIn(-1.0f, 1.0f))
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