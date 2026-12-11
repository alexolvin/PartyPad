package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.Tunables
import java.util.UUID

/**
 * Tile border colour selector (DS2 §3.3): eight keys — blue, pink, orange,
 * grey (column 1) and violet, teal, green, red (column 2). Only the lowercase
 * [key] is stored (Room `color_key`, `.ppad`); the colour itself comes from
 * the active theme palette (ThemeTokens, the DS2 §3.3 palette values). DS2
 * has NO data migration: the keys already stored stay as they are; a `.ppad`
 * key that is not one of the eight imports as GREY (the DS1 migration table
 * is gone — violet/teal/green/red are their own colours now, indigo is
 * unknown).
 */
enum class TileColor {
    BLUE, PINK, ORANGE, GREY, VIOLET, TEAL, GREEN, RED;

    /** Storage key in Room (`color_key`) and `.ppad` (`color_key`). */
    val key: String get() = name.lowercase()

    companion object {
        /** DS2 §3.3: the eight palette keys; an unknown key (e.g. a `.ppad`
         *  from a future palette) imports as GREY instead of throwing (WP4 §5
         *  rule, kept). */
        fun fromKey(key: String): TileColor = when (key) {
            "blue" -> BLUE
            "pink" -> PINK
            "orange" -> ORANGE
            "grey" -> GREY
            "violet" -> VIOLET
            "teal" -> TEAL
            "green" -> GREEN
            "red" -> RED
            else -> GREY
        }

        /** UX4 §2.1 legacy map: `.ppad` v1 import and the Room v5→v6 migration. */
        fun fromLegacyGender(gender: String): TileColor = when (gender) {
            "MALE" -> BLUE
            "FEMALE" -> PINK
            else -> GREY
        }
    }
}

/**
 * Normalised photo framing (UX2 §3.2.5, UX6 §2): zoom [scale] (1 = the Fit base
 * draw of the content box) and the centred offset in content-box units. The
 * transform is stored per tile and applied identically in the grid, the editor
 * preview and the crop screen at any L x S, orientation and tile size, because
 * the zoom is centred and the offset is relative to the drawn content box,
 * never to pixels; the part of the box the photo does not cover is filled with
 * the theme's tile background colour.
 */
data class PhotoTransform(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
) {
    companion object {
        val Identity = PhotoTransform()

        /**
         * UX6 §2: the fraction of the content box each axis covers under the
         * Fit base draw (the photo keeps its aspect inside the box): a photo
         * wider than the frame is width-bound (fitX = 1), narrower height-bound.
         * [photoAspect] = width/height of the photo, [frameAspect] = the content
         * box aspect.
         */
        fun fitFractions(photoAspect: Float, frameAspect: Float): Pair<Float, Float> =
            if (photoAspect >= frameAspect) {
                Pair(1f, frameAspect / photoAspect)
            } else {
                Pair(photoAspect / frameAspect, 1f)
            }

        /**
         * Clamp to the gesture limits (UX6 §2): zoom inside [Tunables.photoZoomMin,
         * Tunables.photoZoomMax]; the offset inside ±`scale * fit / 2` per axis,
         * the shift that puts the photo's own edge at the frame centre — with
         * [fitX]/[fitY] from [fitFractions] every point of the photo can reach
         * the centre at any scale (a point at normalised photo position p needs
         * offset `(0.5 - p) * scale * fit`, and |0.5 - p| <= 0.5).
         */
        fun clamp(
            t: PhotoTransform,
            fitX: Float = 1f,
            fitY: Float = 1f,
        ): PhotoTransform {
            val s = t.scale.coerceIn(Tunables.photoZoomMin, Tunables.photoZoomMax)
            val maxOffX = s * fitX / Tunables.photoOffsetClampDivisor
            val maxOffY = s * fitY / Tunables.photoOffsetClampDivisor
            return PhotoTransform(
                s,
                t.offsetX.coerceIn(-maxOffX, maxOffX),
                t.offsetY.coerceIn(-maxOffY, maxOffY),
            )
        }
    }
}

/**
 * A single participant tile (3.7). The store always holds [io.github.alexolvin.partypad.config.Tunables.totalTiles]
 * tiles (positions 0..27); a given [GridSpec] shows the first `L*S` of them.
 *
 * Pure Kotlin — no android.* (gate G11). Persisted via Room in `data/`; the
 * [id] is immutable, [position] is unique in 0..27.
 */
data class Tile(
    val id: String = UUID.randomUUID().toString(),
    val position: Int,
    val name: String = "",
    val color: TileColor = TileColor.GREY,
    val photoPath: String? = null,
    val audioUri: String? = null,
    val audioDisplayName: String? = null,
    val audioDurationMs: Long? = null,
    val startMs: Long? = null,
    val endMs: Long? = null,
    val photoTransform: PhotoTransform = PhotoTransform.Identity,
    // UX3 §1: per-tile playback parameters — fade-in / fade-out durations (ms)
    // and the volume trim in tenths of dB.
    val fadeInMs: Int = Tunables.fadeInDefaultMs,
    val fadeOutMs: Int = Tunables.fadeOutDefaultMs,
    val gainDbX10: Int = Tunables.gainDefaultDbX10,
    val updatedAt: Long = 0L,
)

/** True when the tile has an audio clip assigned and a resolvable [audioUri]. */
val Tile.hasAudio: Boolean
    get() = audioUri != null

/**
 * REL1 §1: a tile "carries data" when it has at least one of: name, photo,
 * track, a colour other than [TileColor.GREY], or track parameters (fade /
 * gain) different from the defaults. The grid shrink ([GridShrinker]) uses
 * this to decide what must survive a smaller grid.
 */
val Tile.hasData: Boolean
    get() = name.isNotEmpty() || photoPath != null || audioUri != null ||
        color != TileColor.GREY ||
        fadeInMs != Tunables.fadeInDefaultMs ||
        fadeOutMs != Tunables.fadeOutDefaultMs ||
        gainDbX10 != Tunables.gainDefaultDbX10

/**
 * The 28 empty tiles that always exist in the store (3.1). Positions 0..27, no name,
 * color GREY. Seeded on first run; a [GridSpec] shows the first `L*S` of them.
 */
fun defaultTiles(): List<Tile> = (0 until Tunables.totalTiles).map { Tile(position = it) }
