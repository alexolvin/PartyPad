package io.github.alexolvin.partypad

import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.ui.main.TileSemantics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * T-UX4-1 (UX4 §1.1/§1.2, §5): the Activity is portrait-locked, so the grid
 * layout AND the bottom panel stay put while only tile *content* rotates. The
 * broker exposes no `user_rotation` control (verified against tools/pb/pb.py),
 * so the real-device rotation half of this test is owner-gated (NOTE in
 * WP3_REPORT); the app-logic half is driven deterministically here through the
 * [FakeOrientationSource] (0→90→180→270):
 *
 *  - every tile frame's root bounds stay within ±2 px (criteria: §5 ±2 px);
 *  - the bottom panel nodes (`ad_placeholder`, `btn_settings`) stay within ±2 px;
 *  - each tile's content-angle semantics equals the driven angle.
 *
 * The activity is auto-launched by the compose rule before the test body.
 */
@RunWith(AndroidJUnit4::class)
class Ux4RotationTest {

    /** Integer root-space frame of a node. */
    private data class Frame(val l: Int, val t: Int, val w: Int, val h: Int)

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    private fun frameOf(tag: String): Frame {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        return Frame(
            node.positionInRoot.x.toInt(),
            node.positionInRoot.y.toInt(),
            node.size.width,
            node.size.height,
        )
    }

    @Test
    fun layoutAndBottomPanelStayWhileContentRotates() {
        P2Setup.populate()
        P2Setup.awaitGrid(rule)

        val baseline = HashMap<String, Frame>()
        var maxDiffPx = 0

        for (angle in Tunables.legalContentAngles) {
            P2Setup.container().fakeOrientation.set(angle)
            rule.waitForIdle()

            // Tiles.
            for (index in 0 until P2Setup.visibleCount) {
                val tag = "tile_${index + 1}"
                val frame = frameOf(tag)
                val prev = baseline[tag]
                if (prev != null) {
                    val diff = maxOf(
                        abs(frame.l - prev.l), abs(frame.t - prev.t),
                        abs(frame.w - prev.w), abs(frame.h - prev.h),
                    )
                    maxDiffPx = maxOf(maxDiffPx, diff)
                    assertTrue("tile $tag moved/resized >2px at angle $angle (diff=$diff)", diff <= 2)
                } else {
                    baseline[tag] = frame
                }
            }

            // Bottom panel (§1.2): banner slot + gear must not move on rotation.
            for (tag in listOf("ad_placeholder", "btn_settings")) {
                val frame = frameOf(tag)
                val prev = baseline[tag]
                if (prev != null) {
                    val diff = maxOf(
                        abs(frame.l - prev.l), abs(frame.t - prev.t),
                        abs(frame.w - prev.w), abs(frame.h - prev.h),
                    )
                    maxDiffPx = maxOf(maxDiffPx, diff)
                    assertTrue("bottom panel $tag moved/resized >2px at angle $angle (diff=$diff)", diff <= 2)
                } else {
                    baseline[tag] = frame
                }
            }

            // Content rotates to the driven angle (§1.1, D3).
            for (index in 0 until P2Setup.visibleCount) {
                val content = rule.onNodeWithTag("content_${index + 1}", useUnmergedTree = true)
                    .fetchSemanticsNode()
                val actual = content.config[TileSemantics.contentAngle]
                assertEquals("tile ${index + 1} content angle at $angle", angle, actual)
            }
        }

        assertEquals("all visible tiles + panel captured", P2Setup.visibleCount + 2, baseline.size)
        assertTrue("layout/panel drift must be ≤2 px (got $maxDiffPx)", maxDiffPx <= 2)
    }
}