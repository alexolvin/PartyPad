package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.StandardConstants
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
 * Normalised photo framing (UX2 §3.2.5, UX6 §2): zoom [scale] (1 = the Cover
 * base draw of the content box — the same draw the grid tile, the editor
 * preview and the crop screen all use) and the centred offset in content-box
 * units. The transform is stored per tile and applied identically in the grid,
 * the editor preview and the crop screen at any L x S, orientation and tile
 * size, because the zoom is centred and the offset is relative to the drawn
 * content box, never to pixels.
 */
data class PhotoTransform(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
) {
    companion object {
        val Identity = PhotoTransform()

        /**
         * The fraction of the content box the photo's own drawn size reaches on
         * each axis under the Cover base draw (the photo keeps its aspect and
         * covers the whole box, exactly like the grid tile): a photo wider than
         * the frame is height-bound (coverY = 1, the drawn width overflows the
         * box), narrower width-bound. [photoAspect] = width/height of the
         * photo, [frameAspect] = the content box aspect.
         */
        fun coverFractions(photoAspect: Float, frameAspect: Float): Pair<Float, Float> =
            if (photoAspect >= frameAspect) {
                Pair(photoAspect / frameAspect, 1f)
            } else {
                Pair(1f, frameAspect / photoAspect)
            }

        /**
         * Clamp to the gesture limits (UX6 §2): zoom inside [zoomMin,
         * [zoomMax]] — the crop screen passes its editing window (CROP1: a
         * Fit-base view whose zoom runs `maxCover` times the stored scale, so
         * the whole photo is visible at its floor); the offset inside
         * ±`scale * cover / 2` per axis, the shift that puts the photo's own
         * edge at the frame centre — with [coverX]/[coverY] from
         * [coverFractions] every point of the photo can reach the centre at
         * any scale (a point at normalised photo position p needs offset
         * `(0.5 - p) * scale * cover`, and |0.5 - p| <= 0.5).
         */
        fun clamp(
            t: PhotoTransform,
            coverX: Float = 1f,
            coverY: Float = 1f,
            zoomMin: Float = Tunables.photoZoomMin,
            zoomMax: Float = Tunables.photoZoomMax,
        ): PhotoTransform {
            val s = t.scale.coerceIn(zoomMin, zoomMax)
            val maxOffX = s * coverX / Tunables.photoOffsetClampDivisor
            val maxOffY = s * coverY / Tunables.photoOffsetClampDivisor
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
 * tiles; a given [GridSpec] page shows `L*S` of them (PGN1 — consecutive
 * windows of the same ordered store).
 *
 * Pure Kotlin — no android.* (gate G11). Persisted via Room in `data/`; the
 * [id] is immutable, [position] is unique within the store.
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
    // UX12 §2 / EQ2: the per-tile seven-band equalizer — one value per band in
    // tenths of dB (band order = [Tunables.eqBandFreqsHz]); the default list
    // is silence. A `List` (value equality) so the editor's draft state keeps
    // structural equality; the audio layer converts to `IntArray` per buffer.
    val eqDbX10: List<Int> = List(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 },
    val updatedAt: Long = 0L,
)

/** UX12 §2: the equalizer as the audio layer's `IntArray` (one allocation per retarget). */
fun Tile.eqDbX10Array(): IntArray = IntArray(Tunables.eqBandCount) { eqDbX10[it] }

/** True when the tile has an audio clip assigned and a resolvable [audioUri]. */
val Tile.hasAudio: Boolean
    get() = audioUri != null

/**
 * PLAY1 §2: the clip's length in whole seconds (the fraction dropped) for the
 * tile's corner badge — `end − start` in clip coordinates, falling back to the
 * whole file when the boundaries are unset; null when the tile has no audio or
 * no usable span.
 */
fun Tile.clipSeconds(): Long? {
    if (audioUri == null) return null
    val start = startMs ?: 0L
    val end = endMs ?: audioDurationMs ?: return null
    val spanMs = end - start
    return if (spanMs > 0) spanMs / StandardConstants.MS_PER_SECOND else null
}

/**
 * REL1 §1: a tile "carries data" when it has at least one of: name, photo,
 * track, a colour other than [TileColor.GREY], or track parameters (fade /
 * gain / equalizer, UX12 §2) different from the defaults. The grid shrink
 * ([GridShrinker]) uses this to decide what must survive a smaller grid.
 */
val Tile.hasData: Boolean
    get() = name.isNotEmpty() || photoPath != null || audioUri != null ||
        color != TileColor.GREY ||
        fadeInMs != Tunables.fadeInDefaultMs ||
        fadeOutMs != Tunables.fadeOutDefaultMs ||
        gainDbX10 != Tunables.gainDefaultDbX10 ||
        // UX12 §2: a non-default equalizer band is track data too.
        eqDbX10.any { it != Tunables.eqDefaultDbX10 }

/**
 * The empty tiles that always exist in the store (3.1, PGN1). Positions
 * 0..totalTiles-1, no name, color GREY. Seeded on first run (and topped up on
 * upgrade); a [GridSpec] page shows `L*S` of them.
 */
fun defaultTiles(): List<Tile> = (0 until Tunables.totalTiles).map { Tile(position = it) }
