package io.github.alexolvin.partypad.config

/**
 * DS4 §4.4: the WCAG colorimetry behind the image-background ink pick. The
 * numbers live here (gate G1 keeps them out of `ui/`): the top-strip fraction
 * of the picture, the sRGB linearisation constants and the luminance weights,
 * and the 4.5:1 contrast floor the picked ink has to reach.
 */
object InkMath {

    /** DS4 §4.4: the ink is picked from the average brightness of the top
     *  fraction of the picture rows. */
    const val topFraction = 0.15

    /** The contrast floor of the picked ink (DS4 §4.4: ≥ 4.5:1). */
    const val contrastMin = 4.5

    private const val LINEAR_THRESHOLD = 0.03928
    private const val LINEAR_DIVISOR = 12.92
    private const val LINEAR_OFFSET = 0.055
    private const val LINEAR_BASE = 1.055
    private const val GAMMA = 2.4
    private const val CONTRAST_OFFSET = 0.05
    private const val WEIGHT_RED = 0.2126
    private const val WEIGHT_GREEN = 0.7152
    private const val WEIGHT_BLUE = 0.0722

    /** One sRGB channel (0..1) linearised per WCAG. */
    fun channelLinear(v: Double): Double =
        if (v <= LINEAR_THRESHOLD) v / LINEAR_DIVISOR
        else ((v + LINEAR_OFFSET) / LINEAR_BASE).pow(GAMMA)

    /** Relative luminance of one 8-bit RGB pixel. */
    fun luminance8(color: Int): Double {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return WEIGHT_RED * channelLinear(r / 255.0) +
            WEIGHT_GREEN * channelLinear(g / 255.0) +
            WEIGHT_BLUE * channelLinear(b / 255.0)
    }

    /** Relative luminance of one float RGB color (0..1 channels). */
    fun luminanceF(r: Float, g: Float, b: Float): Double =
        WEIGHT_RED * channelLinear(r.toDouble()) +
            WEIGHT_GREEN * channelLinear(g.toDouble()) +
            WEIGHT_BLUE * channelLinear(b.toDouble())

    /** WCAG contrast ratio of two relative luminances. */
    fun contrastRatio(lumA: Double, lumB: Double): Double {
        val hi = maxOf(lumA, lumB)
        val lo = minOf(lumA, lumB)
        return (hi + CONTRAST_OFFSET) / (lo + CONTRAST_OFFSET)
    }

    private fun Double.pow(e: Double): Double = Math.pow(this, e)
}