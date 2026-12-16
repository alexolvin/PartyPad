package io.github.alexolvin.partypad.config

/**
 * DS4 §4: the screen background choice — either a flat colour ([BackgroundChoice]
 * of DS3 §2.4) or one of the five owner-provided image backgrounds
 * (`res/drawable-nodpi/bg_1..5.webp`). BG2 adds two choices of the owner's
 * own: a picture loaded from disk (`disk:<name>` — a JPEG under
 * `filesDir/backgrounds/`) and an arbitrary colour from the picker
 * (`custom:#RRGGBB`). The stored/manifest key is one of those four forms; a
 * null or unknown key — including a `.ppad` import whose manifest whitelists
 * it — falls back to `color:auto`. Bare legacy keys (`white`, … — what DS3
 * stored) are accepted as colours so an existing install keeps its choice.
 */
sealed class AppBackground {

    /** A flat colour swatch (DS3 §2.4). */
    data class Color(val choice: BackgroundChoice) : AppBackground()

    /** One of [imageCount] image backgrounds, 1-based. */
    data class Image(val index: Int) : AppBackground()

    /** A picture the owner loaded from disk (BG2 §1): the file name under
     *  `filesDir/backgrounds/`, written there by the background store as
     *  `disk:<name>`. */
    data class Disk(val name: String) : AppBackground()

    /** An arbitrary colour from the picker (BG2 §2), stored as `custom:#RRGGBB`. */
    data class Custom(val rgb: Long) : AppBackground()

    /** The stored/manifest key: `color:<key>`, `image:<n>`, `disk:<name>`
     *  or `custom:#RRGGBB`. */
    val key: String
        get() = when (this) {
            is Color -> "color:" + choice.key
            is Image -> "image:$index"
            is Disk -> "disk:$name"
            is Custom -> "custom:#%06X".format(rgb and 0xFFFFFF)
        }

    companion object {
        /** DS4 §4: the number of image backgrounds in `res/drawable-nodpi`. */
        const val imageCount = 5

        /** BG2 §1: the longest legal `disk:` file name (the store appends
         *  `.jpg`, so the key never carries an extension). */
        const val MAX_DISK_NAME_LENGTH = 96

        /** BG2 §2: the length of a `custom:#RRGGBB` key. */
        const val CUSTOM_KEY_LENGTH = "custom:#RRGGBB".length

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
         *  bare legacy keys map to their colour; a `disk:` name with no file on
         *  this device still resolves (the render falls back to `color:auto`
         *  when the file is gone — BG2 §1). */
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
                raw.startsWith("disk:") -> {
                    val name = raw.removePrefix("disk:")
                    if (isValidDiskName(name)) Disk(name)
                    else Color(BackgroundChoice.AUTO)
                }
                raw.startsWith("custom:#") -> {
                    val rgb = raw.removePrefix("custom:#").toLongOrNull(16)
                    if (rgb != null && raw.length == CUSTOM_KEY_LENGTH) Custom(rgb)
                    else Color(BackgroundChoice.AUTO)
                }
                // DS3 legacy: the bare colour key.
                BackgroundChoice.ALL.any { it.key == raw } ->
                    Color(BackgroundChoice.fromKey(raw))
                else -> Color(BackgroundChoice.AUTO)
            }
        }

        /** BG2 §1: a legal `disk:` file name — non-empty, bounded, no path
         *  segment or separator (the zip-slip rule of PpadArchive §2.3). */
        fun isValidDiskName(name: String): Boolean =
            name.isNotEmpty() && name.length <= MAX_DISK_NAME_LENGTH &&
                name.none { it == '/' || it == '\\' || it == ':' || it == '.' }

        /** BG2 §2: the sRGB colour of a [Custom] choice (opaque). */
        fun colorOf(choice: Custom): androidx.compose.ui.graphics.Color =
            androidx.compose.ui.graphics.Color(0xFF000000L or choice.rgb)

        /** The file name behind a `disk:` key, or null for any other key. */
        fun diskNameOf(key: String?): String? =
            (fromKey(key) as? Disk)?.name

        /** The manifest/import normalisation (DS4 §4): an unknown key becomes
         *  `color:auto`, a legacy bare key gains the `color:` prefix. */
        fun normalizeKey(key: String?): String = fromKey(key).key
    }
}