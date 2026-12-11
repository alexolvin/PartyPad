package io.github.alexolvin.partypad

import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.ui.main.TileSemantics
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T-P2-3: the tile name auto-fits so it is never clipped, at every angle (3.1). A
 * 20-wide-grapheme name is laid out with swapped constraints at 90/270 (the
 * critical narrow case); its TextLayoutResult must report no visual overflow at
 * all four angles (criteria.yaml).
 *
 * The activity is auto-launched by the compose rule before the test body.
 */
@RunWith(AndroidJUnit4::class)
class NameFitTest {

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    @Test
    fun wideNameNeverOverflowsAtAnyAngle() {
        P2Setup.populate()
        // position 2 (1-based) gets a 20-wide-grapheme name (the auto-fit target).
        P2Setup.setTile(1) { it.copy(name = "M".repeat(20)) }
        P2Setup.awaitGrid(rule)

        for (angle in Tunables.legalContentAngles) {
            P2Setup.container().fakeOrientation.set(angle)
            rule.waitForIdle()
            val name = rule.onNodeWithTag("name_2", useUnmergedTree = true).fetchSemanticsNode()
            val overflow = name.config[TileSemantics.nameOverflows]
            assertTrue("name node must expose nameOverflows at $angle", overflow != null)
            assertFalse(
                "20-grapheme name must not overflow at angle $angle",
                overflow == true,
            )
        }
    }
}
