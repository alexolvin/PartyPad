package io.github.alexolvin.partypad.config

/**
 * DS4 §4: the screen background choice — either a flat colour ([BackgroundChoice]
 * of DS3 §2.4) or one of the five owner-provided image backgrounds
 * (`res/drawable-nodpi/bg_1..5.webp`). The stored/manifest key is
 * `color:<key>` or `image:<1..5>`; a null or unknown key — including a `.ppad`
 * import whose manifest whitelists it — falls back to `color:auto`. Bare
 * legacy keys (`white`, … — what DS3 stored) are accepted as colours so an
 * existing install keeps its choice.
 */
sealed class AppBackground {

    /** A flat colour swatch (DS3 §2.4). */
    data class Color(val choice: BackgroundChoice) : AppBackground()

    /** One of [imageCount] image backgrounds, 1-based. */
    data class Image(val index: Int) : AppBackground()

    /** The stored/manifest key: `color:<key>` or `image:<n>`. */
    val key: String
        get() = when (this) {
            is Color -> "color:" + choice.key
            is Image -> "image:$index"
        }

    companion object {
        /** DS4 §4: the number of image backgrounds in `res/drawable-nodpi`. */
        const val imageCount = 5

        /** The drawable resource of image [index] (1-based). */
        fun drawableRes(index: Int): Int = when (index) {
            1 -> io.github.alexolvin.partypad.R.drawable.bg_1
            2 -> io.github.alexolvin.partypad.R.drawable.bg_2
            3 -> io.github.alexolvin.partypad.R.drawable.bg_3
            4 -> io.github.alexolvin.partypad.R.drawable.bg_4
            5 -> io.github.alexolvin.partypad.R.drawable.bg_5
            else -> throw IllegalArgumentException("image background index: $index")
        }

        /** Unknown / null key -> `color:auto` (DS4 §4: «неизвестный → color:auto»);
         *  bare legacy keys map to their colour. */
        fun fromKey(key: String?): AppBackground {
            val raw = key ?: return Color(BackgroundChoice.AUTO)
            return when {
                raw.startsWith("color:") ->
                    Color(BackgroundChoice.fromKey(raw.removePrefix("color:")))
                raw.startsWith("image:") -> {
                    val index = raw.removePrefix("image:").toIntOrNull()
                    if (index != null && index in 1..imageCount) Image(index)
                    else Color(BackgroundChoice.AUTO)
                }
                // DS3 legacy: the bare colour key.
                BackgroundChoice.ALL.any { it.key == raw } ->
                    Color(BackgroundChoice.fromKey(raw))
                else -> Color(BackgroundChoice.AUTO)
            }
        }

        /** The manifest/import normalisation (DS4 §4): an unknown key becomes
         *  `color:auto`, a legacy bare key gains the `color:` prefix. */
        fun normalizeKey(key: String?): String = fromKey(key).key
    }
}