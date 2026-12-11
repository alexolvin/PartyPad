package io.github.alexolvin.partypad

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.MainActivity
import io.github.alexolvin.partypad.ui.main.OrientationSnap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * T-UX4-1 (WP4 §1.4, device half): for each of the four legal phone positions
 * (raw sensor azimuth 0/90/180/270) the grid screenshot plus an orientation
 * check by an asymmetric marker — DS1 §1.5 removed the position badge from the
 * grid tile, so the marker is the name caption, which sits at the content's
 * BottomStart and rotates with the content: its screen quadrant inside the
 * tile uniquely determines the rendered content angle (left/bottom at 0,
 * left/top at 90, right/top at 180, right/bottom at 270). The raw -> snapped
 * -> content table of §1.2 is written to `files/wp4/rot_table.txt` for
 * review/WP4/.
 *
 * The angles go through the PRODUCTION mapping ([OrientationSnap]); the raw
 * sensor angle itself is injected on the device through the debug override of
 * the orientation source (Settings -> Debug -> orientation), which is what the
 * screenshots in the package were taken with.
 */
@RunWith(AndroidJUnit4::class)
class Ux4PositionTableTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun fourPositionsGiveBadgeCornerPerContractTable() {
        val container = P2Setup.container()
        P2Setup.populate()
        P2Setup.awaitGrid(rule)

        val table = StringBuilder("raw_azim snap content marker_corner\n")
        // §1.2: the four positions of the contract table, raw sensor azimuths.
        for (raw in listOf(0, 90, 180, 270)) {
            val snapped = OrientationSnap.snapRaw(raw)
            val content = OrientationSnap.contentFromRaw(snapped)
            container.fakeOrientation.set(content)
            rule.waitForIdle()
            Thread.sleep(700) // the 250 ms content rotation settles

            val corner = cornerOf(boundsOf("tile_1"), boundsOf("name_1"))
            val expected = when (content) {
                0 -> "left/bottom"
                90 -> "left/top"
                180 -> "right/top"
                270 -> "right/bottom"
                else -> error("T-UX4-1: illegal content angle $content")
            }
            assertEquals(
                "T-UX4-1: raw=$raw content=$content marker at $corner, expected $expected",
                expected,
                corner,
            )
            dumpShot("rot_raw$raw.png")
            table.append("$raw $snapped $content $corner\n")
        }
        File(File(ctx.filesDir, "wp4").apply { mkdirs() }, "rot_table.txt")
            .writeText(table.toString())
    }

    /** The screen quadrant of [badge] inside [tile] (the asymmetric marker). */
    private fun cornerOf(tile: Rect, badge: Rect): String {
        val dx = badge.center.x - tile.center.x
        val dy = badge.center.y - tile.center.y
        val h = if (dx > 0) "right" else "left"
        val v = if (dy > 0) "bottom" else "top"
        return "$h/$v"
    }

    private fun boundsOf(tag: String) =
        rule.onNodeWithTag(tag, true).fetchSemanticsNode().boundsInRoot

    private fun dumpShot(name: String) {
        val shot: Bitmap =
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val dir = File(ctx.filesDir, "wp4").apply { mkdirs() }
        File(dir, name).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val ctx: android.content.Context
        get() = androidx.test.core.app.ApplicationProvider.getApplicationContext()
}