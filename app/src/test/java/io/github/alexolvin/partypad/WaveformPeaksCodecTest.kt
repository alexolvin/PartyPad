package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.data.WaveformPeaksCacheEntity
import io.github.alexolvin.partypad.data.WaveformPeaksCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** U2 peaks-cache codec + validity fields (JVM). */
class WaveformPeaksCodecTest {

    @Test
    fun codecRoundTripsExtremesAndNegatives() {
        val values = shortArrayOf(
            Short.MIN_VALUE, Short.MAX_VALUE, 0, -1, 1, -32768, 32767, -256, 256,
        )
        assertArrayEquals(values, WaveformPeaksCodec.decode(WaveformPeaksCodec.encode(values)))
    }

    @Test
    fun encodeIsLittleEndianPairs() {
        val bytes = WaveformPeaksCodec.encode(shortArrayOf(-2))
        // -2 = 0xFFFE little-endian: low byte first.
        assertArrayEquals(byteArrayOf(0xFE.toByte(), 0xFF.toByte()), bytes)
        assertEquals(2, bytes.size)
    }

    @Test
    fun validityFieldsGateCacheHits() {
        val row = WaveformPeaksCacheEntity(
            audioUri = "content://u",
            fileSize = 10L,
            lastModified = 2L,
            peaksVersion = 1,
            binCount = 2,
            mins = ByteArray(4),
            maxs = ByteArray(4),
            computedAt = 3L,
        )
        assertTrue(row.isValidFor(10L, 2L, 1))
        assertFalse(row.isValidFor(11L, 2L, 1))
        assertFalse(row.isValidFor(10L, 3L, 1))
        assertFalse(row.isValidFor(10L, 2L, 2))
    }
}