package io.github.alexolvin.partypad.domain

/**
 * Per-bin min/max envelope of decoded PCM16 for the waveform editor (U2).
 *
 * Pure Kotlin (gates G11/G1). The SAME function consumes samples on-device
 * from the shared PcmDecoder pass and in the JVM test U2-1 against the numpy
 * reference (tools/e2e/gen_u2_peaks_ref.py), tolerance ≤ 1 LSB.
 *
 * Binning contract — mirrored 1:1 by the reference generator:
 * `frames = samples.size / channels`; `step = frames / binCount` (integer);
 * bin `i` covers `[i*step, (i+1)*step)`, the LAST bin takes the remainder;
 * an empty bin stays (0, 0); when `step == 0` (more bins than frames) every
 * bin stays (0, 0). Min/max is taken over every channel of a frame.
 */
object WaveformPeaks {

    /** Per-bin envelope; [mins]/[maxs] are aligned with bin indices. */
    class Peaks(val binCount: Int, val mins: ShortArray, val maxs: ShortArray)

    fun compute(samples: ShortArray, channels: Int, binCount: Int): Peaks {
        require(channels > 0) { "channels must be > 0" }
        require(binCount > 0) { "binCount must be > 0" }
        val mins = ShortArray(binCount)
        val maxs = ShortArray(binCount)
        val frames = samples.size / channels
        if (frames == 0) return Peaks(binCount, mins, maxs)
        val step = frames / binCount
        // More bins than frames: no bin can be formed, the envelope stays flat.
        if (step == 0) return Peaks(binCount, mins, maxs)
        var i = 0
        while (i < binCount) {
            val from = i * step
            val to = if (i == binCount - 1) frames else (i + 1) * step
            if (to > from) {
                var mn = Short.MAX_VALUE
                var mx = Short.MIN_VALUE
                var f = from
                while (f < to) {
                    var c = 0
                    while (c < channels) {
                        val s = samples[f * channels + c]
                        if (s < mn) mn = s
                        if (s > mx) mx = s
                        c++
                    }
                    f++
                }
                mins[i] = mn
                maxs[i] = mx
            }
            i++
        }
        return Peaks(binCount, mins, maxs)
    }
}