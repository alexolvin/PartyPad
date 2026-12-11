package io.github.alexolvin.partypad

import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.Tunables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * T-P2-1: the grid is fixed on the portrait screen; only tile *content* rotates
 * (3.1, D3). Driven through the [FakeOrientationSource] (0→90→180→270), every
 * tile frame's bounds in root (position + size) must be unchanged — 0 px
 * difference (criteria.yaml `p2.grid_bounds_max_px`).
 *
 * The activity is auto-launched by the compose rule before the test body.
 */
@RunWith(AndroidJUnit4::class)
class GridRotationTest {

    /** Integer root-space frame of a tile node. */
    private data class Frame(val l: Int, val t: Int, val w: Int, val h: Int)

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    @Test
    fun gridBoundsUnchangedAcrossOrientation() {
        P2Setup.populate()
        P2Setup.awaitGrid(rule)

        val bounds = HashMap<Int, Frame>()
        var maxDiffPx = 0
        for (angle in Tunables.legalContentAngles) {
            P2Setup.container().fakeOrientation.set(angle)
            rule.waitForIdle()
            for (index in 0 until P2Setup.visibleCount) {
                val tag = "tile_${index + 1}"
                val node = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
                val frame = Frame(
                    node.positionInRoot.x.toInt(),
                    node.positionInRoot.y.toInt(),
                    node.size.width,
                    node.size.height,
                )
                val prev = bounds[index]
                if (prev != null) {
                    maxDiffPx = maxOf(
                        maxDiffPx,
                        abs(frame.l - prev.l),
                        abs(frame.t - prev.t),
                        abs(frame.w - prev.w),
                        abs(frame.h - prev.h),
                    )
                    assertTrue("tile $tag moved/resized at angle $angle", frame == prev)
                } else {
                    bounds[index] = frame
                }
            }
        }
        assertEquals("all visible tiles captured", P2Setup.visibleCount, bounds.size)
        assertEquals("tile bounds must not move (0 px)", 0, maxDiffPx)
        assertTrue("grid populated", bounds.isNotEmpty())
    }
}
