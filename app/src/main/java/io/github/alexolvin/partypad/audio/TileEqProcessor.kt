package io.github.alexolvin.partypad.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import io.github.alexolvin.partypad.config.StandardConstants.BYTES_PER_SAMPLE_FLOAT
import io.github.alexolvin.partypad.config.StandardConstants.BYTES_PER_SAMPLE_PCM16
import io.github.alexolvin.partypad.config.StandardConstants.MORPH_HALF
import io.github.alexolvin.partypad.config.Tunables
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * UX12 §2 / EQ2: the per-tile seven-band parametric equalizer — the EQ sibling of
 * [TileGainProcessor], installed BEFORE it in the sink chain (task: «порядок:
 * эквалайзер → громкость»), so the debug tee captures the equalised signal and
 * the volume stage remains the chain's final saturation point.
 *
 * Coefficients come from [EqBiquads] (the W3C Audio EQ Cookbook, copied in
 * evidence/UX12/cookbook/). Per buffer:
 *  - all bands at 0 dB → the input bytes are copied to the output byte-for-byte
 *    (the task's passthrough); the filter state stays untouched;
 *  - otherwise each band runs one Direct Form 1 step per sample of EVERY
 *    channel — the channels are filtered independently, each with its own
 *    state, because the coefficients assume the format's FRAME rate: feeding
 *    an interleaved stereo buffer as one sample stream would run the bands at
 *    twice their set frequencies. A live retarget morphs the coefficients
 *    from the previous block to the new one across the buffer
 *    ([EqBiquads.lerpBlock], t = (f + 0.5)/N frames) — the task's «без
 *    щелчков … за один буфер или быстрее» (no clicks, ≤1 buffer);
 *  - saturation happens once per sample at the processor exit with the same
 *    coerceIn the gain stage uses ([PcmGain.apply16] / [PcmGain.applyFloat]
 *    bounds): ±32767…32768 for 16-bit, ±1 for float.
 *
 * UX12 §2 / UX7 §4.6: the bands are MUTABLE — [setEqDbX10] (via [LiveEqSink])
 * retargets them from the next buffer, so the editor sliders change the sound
 * of a RUNNING clip without rebuilding the player.
 *
 * Formats: interleaved PCM 16-bit and 32-bit float — the two layouts the
 * platform decoders report; any other encoding bypasses the processor.
 */
class TileEqProcessor(initialEqDbX10: IntArray) : BaseAudioProcessor(), LiveEqSink {

    /** False until [onConfigure] accepts the stream. */
    private var mode = Mode.BYPASS

    /** The track sample rate captured at [onConfigure] — the Nyquist guard's base. */
    private var sampleRate = 0

    /** The channel count captured at [onConfigure] — one filter state set each. */
    private var channels = 1

    /** The live target (UX12 §2) — written from the UI thread, read per buffer. */
    @Volatile
    private var targetEqDbX10: IntArray = initialEqDbX10.copyOf()

    /** Read-only view of the live target for the §4.6-style check. */
    override val liveEqDbX10: IntArray get() = targetEqDbX10

    /** Previous buffer's coefficients; null until the first processed buffer. */
    private var prevCoeffs: FloatArray? = null

    /** The buffer's destination block the coefficients morph into. */
    private val blend = FloatArray(EqBiquads.COEFFS_PER_BAND * Tunables.eqBandCount)

    /** The new target block, computed once per buffer. */
    private val nextCoeffs = FloatArray(EqBiquads.COEFFS_PER_BAND * Tunables.eqBandCount)

    /** Direct Form 1 state per channel per band — (re)allocated in [onConfigure]. */
    private var states: Array<Array<EqBiquadState>> =
        arrayOf(Array(Tunables.eqBandCount) { EqBiquadState() })

    override fun setEqDbX10(eqDbX10: IntArray) {
        targetEqDbX10 = eqDbX10.copyOf()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        mode = Mode.BYPASS
        prevCoeffs = null
        if (inputAudioFormat == AudioProcessor.AudioFormat.NOT_SET) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        mode = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> Mode.PCM16
            C.ENCODING_PCM_FLOAT -> Mode.FLOAT
            else -> Mode.BYPASS
        }
        if (mode == Mode.BYPASS) return AudioProcessor.AudioFormat.NOT_SET
        sampleRate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        // Fresh per-channel history — a reconfigure restarts the signal.
        states = Array(channels) { Array(Tunables.eqBandCount) { EqBiquadState() } }
        // Passthrough: same samples, same format — only the values change.
        return inputAudioFormat
    }

    override fun onFlush() {
        // A seek restarts the signal; the band history must not leak the
        // pre-seek samples into the first post-seek buffer.
        states.forEach { channelStates -> channelStates.forEach { it.reset() } }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) {
            // Same drain guard as [TileGainProcessor]: the pipeline feeds the
            // shared EMPTY_BUFFER on drains and replaceOutputBuffer(0) returns
            // that same static instance.
            return
        }
        val bytesPerSample = if (mode == Mode.FLOAT) BYTES_PER_SAMPLE_FLOAT else BYTES_PER_SAMPLE_PCM16
        val samples = bytes / bytesPerSample
        val output = replaceOutputBuffer(bytes)
        val src = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val tgt = targetEqDbX10
        if (EqBiquads.isAllZero(tgt)) {
            // UX12 §2: all bands at 0 — byte-identical passthrough.
            val tmp = ByteArray(bytes)
            src.get(tmp)
            output.put(tmp)
            output.position(bytes)
            output.flip()
            inputBuffer.position(inputBuffer.position() + bytes)
            return
        }
        // Coefficients for this buffer: the previous block (identity before the
        // first processed buffer) morphs into the new target per frame below
        // (t from 0.5/N to 1 − 0.5/N).
        for (band in 0 until Tunables.eqBandCount) {
            EqBiquads.coeffsInto(
                nextCoeffs,
                band * EqBiquads.COEFFS_PER_BAND,
                band,
                tgt[band],
                sampleRate,
            )
        }
        val from = prevCoeffs ?: IDENTITY_BLOCK
        val frames = samples / channels
        when (mode) {
            Mode.PCM16 -> {
                val inS = src.asShortBuffer()
                val outS = output.asShortBuffer()
                var f = 0
                while (f < frames) {
                    val t = (f + MORPH_HALF) / frames
                    var c = 0
                    while (c < channels) {
                        val idx = f * channels + c
                        var x = inS.get(idx).toFloat()
                        var band = 0
                        while (band < Tunables.eqBandCount) {
                            val off = band * EqBiquads.COEFFS_PER_BAND
                            EqBiquads.lerpBlock(blend, off, from, nextCoeffs, t)
                            x = states[c][band].process(x, blend, off)
                            band += 1
                        }
                        outS.put(idx, Math.round(x).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                        c += 1
                    }
                    f += 1
                }
            }

            Mode.FLOAT -> {
                val inF = src.asFloatBuffer()
                val outF = output.asFloatBuffer()
                var f = 0
                while (f < frames) {
                    val t = (f + MORPH_HALF) / frames
                    var c = 0
                    while (c < channels) {
                        val idx = f * channels + c
                        var x = inF.get(idx)
                        var band = 0
                        while (band < Tunables.eqBandCount) {
                            val off = band * EqBiquads.COEFFS_PER_BAND
                            EqBiquads.lerpBlock(blend, off, from, nextCoeffs, t)
                            x = states[c][band].process(x, blend, off)
                            band += 1
                        }
                        outF.put(idx, x.coerceIn(-1.0f, 1.0f))
                        c += 1
                    }
                    f += 1
                }
            }

            else -> Unit
        }
        prevCoeffs = nextCoeffs.copyOf()
        output.position(samples * bytesPerSample)
        output.flip()
        // Same consume contract as [TileGainProcessor]: the pipeline re-feeds
        // the input buffer until it is consumed.
        inputBuffer.position(inputBuffer.position() + bytes)
    }

    private enum class Mode {
        /** Inactive: the pipeline never routes buffers here. */
        BYPASS,

        /** Interleaved PCM 16-bit little-endian. */
        PCM16,

        /** Interleaved 32-bit-float little-endian. */
        FLOAT,
    }

    private companion object {
        /** A shared identity block — the morph's starting point before any buffer. */
        val IDENTITY_BLOCK = FloatArray(EqBiquads.COEFFS_PER_BAND * Tunables.eqBandCount) { 0f }
            .also { block ->
                var band = 0
                while (band < Tunables.eqBandCount) {
                    EqBiquads.identityBlock(block, band * EqBiquads.COEFFS_PER_BAND)
                    band += 1
                }
            }
    }
}