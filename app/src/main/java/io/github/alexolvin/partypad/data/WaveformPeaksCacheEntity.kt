package io.github.alexolvin.partypad.data

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * Room row for the `waveform_peaks` table (U2 addendum): the per-bin min/max
 * envelope of one file's decoded PCM, keyed by the FILE — (`audio_uri`) —
 * because peaks do not depend on the clip bounds (Start/End).
 *
 * [fileSize], [lastModified] and [peaksVersion] are the VALIDITY fields, not
 * part of the key: a cached row is a hit
 * only when all three match the current file and peaks version (U2-10 — a
 * second editor open must make zero decoder calls).
 *
 * The envelope is stored as little-endian int16 pairs ([WaveformPeaksCodec]);
 * [binCount] is stored next to it so a reader can validate the shape.
 */
@Entity(
    tableName = "waveform_peaks",
    primaryKeys = ["audio_uri"],
)
data class WaveformPeaksCacheEntity(
    @ColumnInfo(name = "audio_uri") val audioUri: String,
    @ColumnInfo(name = "file_size") val fileSize: Long,
    @ColumnInfo(name = "last_modified") val lastModified: Long,
    @ColumnInfo(name = "peaks_version") val peaksVersion: Int,
    @ColumnInfo(name = "bin_count") val binCount: Int,
    @ColumnInfo(name = "mins") val mins: ByteArray,
    @ColumnInfo(name = "maxs") val maxs: ByteArray,
    @ColumnInfo(name = "computed_at") val computedAt: Long,
) {

    /** True when the row was computed from the same file bytes + peaks version. */
    fun isValidFor(fileSize: Long, lastModified: Long, peaksVersion: Int): Boolean =
        this.fileSize == fileSize &&
            this.lastModified == lastModified &&
            this.peaksVersion == peaksVersion
}

/** Little-endian int16 serialization of the envelope arrays (Room BLOB). */
object WaveformPeaksCodec {

    fun encode(values: ShortArray): ByteArray {
        val out = ByteArray(values.size * 2)
        for (i in values.indices) {
            val v = values[i].toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = (v shr 8 and 0xFF).toByte()
        }
        return out
    }

    fun decode(bytes: ByteArray): ShortArray {
        val out = ShortArray(bytes.size / 2)
        for (i in out.indices) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }
}