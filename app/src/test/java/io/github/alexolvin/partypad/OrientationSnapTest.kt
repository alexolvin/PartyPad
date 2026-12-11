package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.ui.main.OrientationSnap
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-UX4-1 (WP4 §1.3/§1.4): the sensor→content contract table on the pure
 * production mapping. A device rotated CW by `o` must show its content rotated
 * CCW by `o` (letters' top toward the sky), so the content angle is the mirror
 * of the snapped raw sector: portrait 0→0, CW90 90→270, 180→180, CCW90 270→90.
 * The raw-sector snapping boundaries and the hysteresis-free mid-sector values
 * are checked on the same functions the device source and the debug source run.
 */
class OrientationSnapTest {

    /** WP4 §1.3: device position → raw azimuth → required content angle. */
    private val contract = mapOf(
        0 to 0,     // portrait
        90 to 270,  // CW 90 (top to the right) → content −90°
        180 to 180, // upside down
        270 to 90,  // CCW 90 (top to the left) → content +90°
    )

    @Test
    fun contractTableHolds() {
        for ((raw, content) in contract) {
            assertEquals("raw=$raw", content, OrientationSnap.contentFromRaw(raw))
        }
    }

    @Test
    fun rawSnapBoundaries() {
        // Sector centers snap to their own sector; edges snap on the +45 boundary.
        assertEquals(0, OrientationSnap.snapRaw(0))
        assertEquals(0, OrientationSnap.snapRaw(44))
        assertEquals(90, OrientationSnap.snapRaw(45))
        assertEquals(90, OrientationSnap.snapRaw(134))
        assertEquals(180, OrientationSnap.snapRaw(135))
        assertEquals(270, OrientationSnap.snapRaw(314))
        assertEquals(0, OrientationSnap.snapRaw(315))
        assertEquals(0, OrientationSnap.snapRaw(359))
    }

    @Test
    fun midSectorRawValuesMatchTheirCenter() {
        for ((raw, content) in contract) {
            for (offset in intArrayOf(-44, -1, 1, 44)) {
                val o = (raw + offset + Tunables.orientationFullDeg) % Tunables.orientationFullDeg
                assertEquals("raw=$o near $raw", content, OrientationSnap.contentFromRaw(o))
            }
        }
    }

    @Test
    fun contentAnglesStayLegal() {
        for (raw in 0 until Tunables.orientationFullDeg) {
            val content = OrientationSnap.contentFromRaw(raw)
            assertEquals(
                "raw=$raw not a legal content angle",
                true,
                Tunables.legalContentAngles.contains(content),
            )
        }
    }
}