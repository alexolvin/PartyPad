package io.github.alexolvin.partypad.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room row for the `tiles` table (3.7). The store always holds
 * [io.github.alexolvin.partypad.config.Tunables.totalTiles] rows (PGN1);
 * [position] is unique. [colorKey] is the lowercase [io.github.alexolvin.partypad.domain.TileColor]
 * key (`blue`…`grey`, UX4 §2.1), never a hex value.
 */
@Entity(tableName = "tiles", indices = [Index(value = ["position"], unique = true)])
data class TileEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "color_key") val colorKey: String,
    @ColumnInfo(name = "photo_path") val photoPath: String?,
    @ColumnInfo(name = "audio_uri") val audioUri: String?,
    @ColumnInfo(name = "audio_display_name") val audioDisplayName: String?,
    @ColumnInfo(name = "audio_duration_ms") val audioDurationMs: Long?,
    @ColumnInfo(name = "start_ms") val startMs: Long?,
    @ColumnInfo(name = "end_ms") val endMs: Long?,
    // UX2 §3.2.5: normalised photo framing (zoom + centred offset).
    @ColumnInfo(name = "photo_scale") val photoScale: Float,
    @ColumnInfo(name = "photo_offset_x") val photoOffsetX: Float,
    @ColumnInfo(name = "photo_offset_y") val photoOffsetY: Float,
    // UX3 §1: per-tile playback parameters (fade-in / fade-out ms, gain in tenths of dB).
    @ColumnInfo(name = "fade_in_ms") val fadeInMs: Int,
    @ColumnInfo(name = "fade_out_ms") val fadeOutMs: Int,
    @ColumnInfo(name = "gain_db_x10") val gainDbX10: Int,
    // UX12 §2 / EQ2: the per-tile seven-band equalizer — one column per band
    // in tenths of dB (band order = [io.github.alexolvin.partypad.config.Tunables.eqBandFreqsHz]);
    // the v7→v8 migration adds bands 0–4 and the v8→v9 migration adds bands
    // 5–6, each with 0 (silence) as the default.
    @ColumnInfo(name = "eq_db_x10_0") val eqBand0DbX10: Int,
    @ColumnInfo(name = "eq_db_x10_1") val eqBand1DbX10: Int,
    @ColumnInfo(name = "eq_db_x10_2") val eqBand2DbX10: Int,
    @ColumnInfo(name = "eq_db_x10_3") val eqBand3DbX10: Int,
    @ColumnInfo(name = "eq_db_x10_4") val eqBand4DbX10: Int,
    @ColumnInfo(name = "eq_db_x10_5") val eqBand5DbX10: Int,
    @ColumnInfo(name = "eq_db_x10_6") val eqBand6DbX10: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
