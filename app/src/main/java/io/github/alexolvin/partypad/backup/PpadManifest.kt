package io.github.alexolvin.partypad.backup

import io.github.alexolvin.partypad.config.AppBackground
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.TileColor
import org.json.JSONArray
import org.json.JSONObject

/**
 * The `.ppad` manifest model (UX3 §2.2, UX4 §2.1). A tile entry carries every
 * `tiles` column except `id`, `audio_uri`, `photo_path`, `updated_at`, plus
 * the archive-relative references: `"photo": "photos/<n>.jpg"|null` and
 * `"track": {"file", "display_name", "duration_ms"}|null`, `<n>` = tile
 * position. Since `format_version` 2 the tile carries `color_key` (the
 * lowercase [TileColor] key); since `format_version` 3 it carries
 * `eq_db_x10` (UX12 §2 — equalizer bands in tenths of a dB; EQ2: seven bands
 * since the app v9 schema, and a document whose array length differs from
 * the current band count imports with zero bands — its old settings are
 * ignored, not half-mapped). Since `format_version` 4 the settings
 * carry `grid_pages` (PGN1 — the paged grid; a v1–v3 document imports with
 * the store default page count and its tile rows padded empty up to the full
 * store). Since `format_version` 5 a `disk:` background key carries its
 * picture under `backgrounds/` (BG2 §1 — a document without the file imports
 * with the auto fallback). A v1 document's `gender` is translated
 * on import by the same map as the Room migration (MALE→blue, FEMALE→pink,
 * NONE→grey). The settings object holds every DataStore key except
 * `app_locale`.
 */

/** One track of the archive: the raw file under `tracks/` and its metadata. */
data class PpadTrackEntry(
    val file: String,
    val displayName: String?,
    val durationMs: Long?,
)

/** One tile of the manifest (see [PpadManifest] for the field contract). */
data class PpadTileEntry(
    val position: Int,
    val name: String,
    val colorKey: String,
    val audioDisplayName: String?,
    val audioDurationMs: Long?,
    val startMs: Long?,
    val endMs: Long?,
    val photoScale: Float,
    val photoOffsetX: Float,
    val photoOffsetY: Float,
    val fadeInMs: Int,
    val fadeOutMs: Int,
    val gainDbX10: Int,
    /** UX12 §2 / EQ2: the seven equalizer bands in tenths of a dB (format v3);
     *  v1–v2 documents and documents with a mismatched array length import
     *  with the store default (all zeros). */
    val eqDbX10: List<Int> = List(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 },
    val photo: String?,
    val track: PpadTrackEntry?,
)

/** The parsed `manifest.json` document. */
data class PpadManifest(
    val format: String,
    val formatVersion: Int,
    val appVersion: String,
    val createdUtc: String,
    val gridLong: Int?,
    val gridShort: Int?,
    /** PGN1: the page count (format v4); a v1–v3 document has none — the
     *  store default applies on import. */
    val gridPages: Int? = null,
    val themeMode: String?,
    val bgColor: String? = null,
    /** PGN2: per-page names ("" = not renamed); absent in documents older
     *  than the feature — the store default (no names) applies on import. */
    val pageNames: List<String> = emptyList(),
    val tiles: List<PpadTileEntry>,
)

/** Serialises a manifest to the `manifest.json` object (DEFLATED in the zip). */
fun PpadManifest.toJsonObject(): JSONObject {
    val tilesArray = JSONArray()
    tiles.forEach { tile ->
        // UX12 §2: the equalizer bands travel as a JSON array of eqBandCount
        // ints (tenths of a dB; the length is the band-count contract the
        // import checks); built element-wise — JSONArray has no collection
        // constructor on every runtime this suite sees.
        val eqArray = JSONArray()
        tile.eqDbX10.forEach { eqArray.put(it) }
        val o = JSONObject()
            .put("position", tile.position)
            .put("name", tile.name)
            .put("color_key", tile.colorKey)
            .put("audio_display_name", tile.audioDisplayName)
            .put("audio_duration_ms", tile.audioDurationMs)
            .put("start_ms", tile.startMs)
            .put("end_ms", tile.endMs)
            .put("photo_scale", tile.photoScale.toDouble())
            .put("photo_offset_x", tile.photoOffsetX.toDouble())
            .put("photo_offset_y", tile.photoOffsetY.toDouble())
            .put("fade_in_ms", tile.fadeInMs)
            .put("fade_out_ms", tile.fadeOutMs)
            .put("gain_db_x10", tile.gainDbX10)
            .put("eq_db_x10", eqArray)
        tile.photo?.let { o.put("photo", it) } ?: o.put("photo", JSONObject.NULL)
        val track = tile.track
        if (track == null) {
            o.put("track", JSONObject.NULL)
        } else {
            o.put(
                "track",
                JSONObject()
                    .put("file", track.file)
                    .put("display_name", track.displayName)
                    .put("duration_ms", track.durationMs),
            )
        }
        tilesArray.put(o)
    }
    val settings = JSONObject()
        .put("grid_long", gridLong)
        .put("grid_short", gridShort)
        .put("grid_pages", gridPages)
    themeMode?.let { settings.put("theme_mode", it) }
    bgColor?.let { settings.put("bg_color", it) }
    // PGN2: page names travel with the archive; the key is omitted entirely
    // when no page is renamed (documents stay byte-lean).
    if (pageNames.any { it.isNotBlank() }) {
        val namesArray = JSONArray()
        pageNames.take(Tunables.gridPagesMax).forEach { namesArray.put(it) }
        settings.put("page_names", namesArray)
    }
    return JSONObject()
        .put("format", format)
        .put("format_version", formatVersion)
        .put("app_version", appVersion)
        .put("created_utc", createdUtc)
        .put("settings", settings)
        .put("tiles", tilesArray)
}

/**
 * Parses `manifest.json`. Throws [org.json.JSONException] on a malformed or
 * structurally wrong document — the caller turns that into
 * [PpadErrorKind.INVALID_ARCHIVE].
 */
fun JSONObject.toManifest(): PpadManifest {
    val settings = optJSONObject("settings") ?: JSONObject()
    val tilesArray = getJSONArray("tiles")
    val tiles = (0 until tilesArray.length()).map { i ->
        val o = tilesArray.getJSONObject(i)
        val track = o.optJSONObject("track")
        PpadTileEntry(
            position = o.getInt("position"),
            name = o.getString("name"),
            // UX10: a document older than the colour map may omit both fields;
            // the default colour then applies instead of a hard rejection.
            colorKey = when {
                o.has("color_key") -> o.getString("color_key")
                o.has("gender") -> TileColor.fromLegacyGender(o.getString("gender")).key
                else -> TileColor.GREY.key
            },
            audioDisplayName = o.optStringOrNull("audio_display_name"),
            audioDurationMs = o.optLongOrNull("audio_duration_ms"),
            startMs = o.optLongOrNull("start_ms"),
            endMs = o.optLongOrNull("end_ms"),
            photoScale = o.optDouble("photo_scale", 1.0).toFloat(),
            photoOffsetX = o.optDouble("photo_offset_x", 0.0).toFloat(),
            photoOffsetY = o.optDouble("photo_offset_y", 0.0).toFloat(),
            // UX10: pre-fade-era documents omit these; the store defaults apply.
            fadeInMs = o.optInt("fade_in_ms", Tunables.fadeInDefaultMs),
            fadeOutMs = o.optInt("fade_out_ms", Tunables.fadeOutDefaultMs),
            gainDbX10 = o.optInt("gain_db_x10", Tunables.gainDefaultDbX10),
            // UX12 §2: v1–v2 documents carry no eq_db_x10 — the equalizer
            // imports as zero bands; EQ2: a document whose array length
            // differs from the current band count (the five-band UX12 files)
            // is ignored too — flat zero bands, not a half-mapped mix. Values
            // outside the ±12 dB range (a hand-edited document) are clamped,
            // the same clamp the editor and the Room read path apply.
            eqDbX10 = o.optJSONArray("eq_db_x10")
                ?.takeIf { it.length() == Tunables.eqBandCount }
                ?.let { arr ->
                    List(Tunables.eqBandCount) { i ->
                        arr.optInt(i, Tunables.eqDefaultDbX10)
                            .coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10)
                    }
                } ?: List(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 },
            photo = o.optStringOrNull("photo"),
            track = track?.let {
                PpadTrackEntry(
                    file = it.getString("file"),
                    displayName = it.optStringOrNull("display_name"),
                    durationMs = it.optLongOrNull("duration_ms"),
                )
            },
        )
    }
    return PpadManifest(
        format = getString("format"),
        formatVersion = getInt("format_version"),
        appVersion = optString("app_version", ""),
        createdUtc = optString("created_utc", ""),
        gridLong = settings.optIntOrNull("grid_long"),
        gridShort = settings.optIntOrNull("grid_short"),
        // PGN1: a v1–v3 document has no grid_pages — null, the store default applies.
        gridPages = settings.optIntOrNull("grid_pages"),
        themeMode = settings.optStringOrNull("theme_mode"),
        // DS4 §4: an unknown background key imports as `color:auto`; a legacy
        // bare key gains the `color:` prefix.
        bgColor = settings.optStringOrNull("bg_color")?.let { AppBackground.normalizeKey(it) },
        // PGN2: a document without page_names (everything before PGN2) imports
        // with no names; a short array pads with empty entries.
        pageNames = settings.optJSONArray("page_names")?.let { arr ->
            (0 until Tunables.gridPagesMax).map { i -> arr.optString(i, "") }
        } ?: emptyList(),
        tiles = tiles,
    )
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !JSONObject.NULL.equals(get(key))) optString(key) else null

private fun JSONObject.optLongOrNull(key: String): Long? =
    if (has(key) && !JSONObject.NULL.equals(get(key))) optLong(key) else null

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !JSONObject.NULL.equals(get(key))) optInt(key) else null