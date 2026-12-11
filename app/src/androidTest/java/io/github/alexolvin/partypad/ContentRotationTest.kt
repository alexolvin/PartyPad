package io.github.alexolvin.partypad

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.ui.main.TileSemantics
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * T-P2-2: the tile *content* rotates to the device orientation (3.1, D3). For each
 * legal angle the content-angle semantics must equal the driven angle, and each
 * tile is captured to a PNG (saved to the app data dir `files/p2capture/` so the
 * e2e driver can pull it into evidence).
 *
 * The activity is auto-launched by the compose rule before the test body.
 */
@RunWith(AndroidJUnit4::class)
class ContentRotationTest {

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    @Test
    fun contentRotatesToOrientationAndIsCaptured() {
        P2Setup.populate()
        P2Setup.awaitGrid(rule)

        val filesDir = ApplicationProvider.getApplicationContext<TestApp>()
            .filesDir.resolve("p2capture").apply { mkdirs() }

        for (angle in Tunables.legalContentAngles) {
            P2Setup.container().fakeOrientation.set(angle)
            rule.waitForIdle()
            for (index in 0 until P2Setup.visibleCount) {
                val pos = index + 1
                val content = rule.onNodeWithTag("content_$pos", useUnmergedTree = true).fetchSemanticsNode()
                val actual = content.config[TileSemantics.contentAngle]
                assertEquals("tile $pos content angle at $angle", angle, actual)
                // Capture the tile (frame + rotated content) to a PNG for evidence.
                val png = File(filesDir, "tile_${pos}_a${angle}.png")
                rule.onNodeWithTag("tile_$pos", useUnmergedTree = true)
                    .captureToImage().asAndroidBitmap()
                    .also { bmp -> FileOutputStream(png).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            }
        }
    }
}
