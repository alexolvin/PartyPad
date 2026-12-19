package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.data.TileEntity
import io.github.alexolvin.partypad.data.toDomain
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * UX7 §4: a stored value below the new −5.0 dB floor (rows written by older
 * builds that used −6.0…+6.0) is clamped ON READ — the domain never sees an
 * out-of-range gain; in-range values pass through untouched.
 */
class TileGainClampTest {

    private fun entity(gainDbX10: Int) = TileEntity(
        id = "id-1",
        position = 0,
        name = "T",
        colorKey = "blue",
        photoPath = null,
        audioUri = null,
        audioDisplayName = null,
        audioDurationMs = null,
        startMs = null,
        endMs = null,
        photoScale = 1f,
        photoOffsetX = 0f,
        photoOffsetY = 0f,
        fadeInMs = 0,
        fadeOutMs = 0,
        gainDbX10 = gainDbX10,
        eqBand0DbX10 = 0,
        eqBand1DbX10 = 0,
        eqBand2DbX10 = 0,
        eqBand3DbX10 = 0,
        eqBand4DbX10 = 0,
        eqBand5DbX10 = 0,
        eqBand6DbX10 = 0,
        updatedAt = 0L,
    )

    @Test
    fun stored_below_floor_clamps_on_read() {
        assertEquals(Tunables.gainMinDbX10, entity(-60).toDomain().gainDbX10)
        assertEquals(Tunables.gainMinDbX10, entity(-999).toDomain().gainDbX10)
    }

    @Test
    fun stored_above_ceiling_clamps_on_read() {
        assertEquals(Tunables.gainMaxDbX10, entity(150).toDomain().gainDbX10)
    }

    @Test
    fun in_range_values_pass_through() {
        for (v in listOf(-50, -6, 0, 60, 100)) {
            assertEquals("read($v)", v, entity(v).toDomain().gainDbX10)
        }
    }
}