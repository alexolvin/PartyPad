package io.github.alexolvin.partypad

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.media.PhotoBounds
import io.github.alexolvin.partypad.ui.editor.CropScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.max

/**
 * CROP1 probe: the owner's complaint is a PORTRAIT photo selected in the
 * editor — «увеличивается до ограничения правого-левого края и сразу обрезается
 * сверху-снизу … должна быть возможность перемещения вверх-вниз». The UX6 SSIM
 * proof only covered a landscape fixture (640x480, coverY = 1), so this probe
 * renders [CropScreen] directly with a portrait fixture (coverY > 1), shoots the
 * initial frame, drags one finger vertically, shoots again and asserts the
 * stored offset moved (the photo visibly pans). Screenshots go to files/crop1/.
 */
@RunWith(AndroidJUnit4::class)
class Crop1PanProbeTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun portraitPhotoPansVerticallyOnCropScreen() {
        val photo = File(ctx.filesDir, "photos/crop1-portrait.png").apply {
            parentFile?.mkdirs()
        }
        val bands = 10
        val bmp = Bitmap.createBitmap(540, 1200, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint()
        for (i in 0 until bands) {
            paint.color = Color.HSVToColor(floatArrayOf(i * 36f, 0.8f, 0.9f))
            c.drawRect(0f, i * 120f, 540f, (i + 1) * 120f, paint)
        }
        photo.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val photoAspect = checkNotNull(PhotoBounds.aspect(photo)) { "fixture unreadable" }

        // The stand's tile content aspect is portrait-ish; 0.85 reproduces the
        // owner's geometry (portrait photo 0.45 in a 0.85 frame => coverY 1.89).
        val frameAspect = 0.85f
        val cover = PhotoTransform.coverFractions(photoAspect, frameAspect)
        // CROP1: the editing window — the Fit base draw equals the tile's Cover
        // draw at editing scale = storedScale * maxCover, so the clamps run in
        // editing units with the Cover fractions divided by maxCover.
        val maxCover = max(cover.first, cover.second)
        val editZoomMax = Tunables.photoZoomMax * maxCover

        // The screen opens at the editing floor: the WHOLE photo inside the
        // frame — the before shot must show it uncut.
        var transform by mutableStateOf(PhotoTransform(Tunables.photoZoomMin, 0f, 0f))
        val seen = mutableListOf<PhotoTransform>()
        rule.setContent {
            CropScreen(
                photoFile = photo,
                frameAspect = frameAspect,
                transform = transform,
                onTransformChange = {
                    seen += it
                    transform = PhotoTransform.clamp(
                        it,
                        cover.first / maxCover,
                        cover.second / maxCover,
                        Tunables.photoZoomMin,
                        editZoomMax,
                    )
                },
                onCancel = {},
                onDone = {},
            )
        }
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val found = try {
                rule.onNodeWithTag("crop_photo", useUnmergedTree = true).fetchSemanticsNode()
            } catch (e: AssertionError) {
                null
            }
            if (found != null) break
            Thread.sleep(150)
        }

        val shot0 = shoot("crop1_before.png")
        android.util.Log.w(
            "PPDBG",
            "crop1 photoAspect=$photoAspect frameAspect=$frameAspect " +
                "cover=${cover.first}/${cover.second} initial=$transform",
        )

        // One-finger vertical drag, two strokes like Ux6 (single move events
        // saturate the clamp from the previous offset).
        repeat(2) {
            rule.onNodeWithTag("crop_photo").performTouchInput {
                down(Offset(width * 0.5f, height * 0.25f))
                moveTo(Offset(width * 0.5f, height * 0.85f))
                up()
            }
        }
        rule.waitForIdle()
        Thread.sleep(400)
        val shot1 = shoot("crop1_after.png")

        android.util.Log.w(
            "PPDBG",
            "crop1 stored=$transform changes=${seen.size} last=${seen.lastOrNull()}",
        )
        val movedY = abs1(transform.offsetY) > 0.05f
        val pixelsDiffer = shot0 != shot1
        assertTrue(
            "vertical pan must move the photo: stored=$transform changes=${seen.size}",
            movedY && pixelsDiffer,
        )
    }

    private fun abs1(v: Float) = if (v < 0) -v else v

    private fun shoot(name: String): Bitmap {
        val dir = File(ctx.filesDir, "crop1").apply { mkdirs() }
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(dir, name).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return shot
    }
}