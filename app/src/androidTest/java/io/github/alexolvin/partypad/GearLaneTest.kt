package io.github.alexolvin.partypad

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.Tunables
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * U1-4 (TZ UX1, CONTROL): the gear (btn_settings) must never overlap a tile's
 * position badge, name or «No track» badge — for every L∈3..7, S∈1..4 and all
 * four content angles. The gear lives in its own reserved top lane
 * (ThemeTokens.gearLaneDp), so the intersection area must be 0 everywhere.
 */
@RunWith(AndroidJUnit4::class)
class GearLaneTest {

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    private class Rect(val l: Float, val t: Float, val r: Float, val b: Float)

    private fun rectOf(node: SemanticsNode): Rect = Rect(
        node.positionInRoot.x,
        node.positionInRoot.y,
        node.positionInRoot.x + node.size.width,
        node.positionInRoot.y + node.size.height,
    )

    /** Overlap area in px^2; 0 when the rects touch but do not cross. */
    private fun overlapArea(a: Rect, b: Rect): Int {
        val w = minOf(a.r, b.r) - maxOf(a.l, b.l)
        val h = minOf(a.b, b.b) - maxOf(a.t, b.t)
        return if (w > 0 && h > 0) (w * h).toInt() else 0
    }

    @Test
    fun gearNeverOverlapsTileLabels() {
        P2Setup.populate()
        P2Setup.awaitGrid(rule)
        var checked = 0
        for (angle in Tunables.legalContentAngles) {
            P2Setup.container().fakeOrientation.set(angle)
            rule.waitForIdle()
            for (l in Tunables.gridLongMin..Tunables.gridLongMax) {
                for (s in Tunables.gridShortMin..Tunables.gridShortMax) {
                    runBlocking {
                        P2Setup.container().settings.setGridLong(l)
                        P2Setup.container().settings.setGridShort(s)
                    }
                    // The grid re-renders reactively from the DataStore flow; wait
                    // for the emission and the recomposition to settle.
                    Thread.sleep(250)
                    rule.waitForIdle()
                    val gear = rectOf(
                        rule.onNodeWithTag("btn_settings", useUnmergedTree = true)
                            .fetchSemanticsNode(),
                    )
                    for (pos in 1..l * s) {
                        for (tag in listOf("posbadge_$pos", "name_$pos", "trackbadge_$pos")) {
                            val nodes = rule.onAllNodesWithTag(tag, useUnmergedTree = true)
                                .fetchSemanticsNodes()
                            if (nodes.isEmpty()) continue
                            val ov = overlapArea(gear, rectOf(nodes[0]))
                            assertTrue(
                                "gear overlaps $tag (area=$ov px^2) at L=$l S=$s angle=$angle",
                                ov == 0,
                            )
                            checked++
                        }
                    }
                }
            }
        }
        assertTrue("some labels must be checked (got $checked)", checked > 0)
    }
}