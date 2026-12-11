package io.github.alexolvin.partypad

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.media.PhotoBounds
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import io.github.alexolvin.partypad.MainActivity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * T-UX6-6 (UX6 §2, WP5): at scale 1× every corner of the photo can reach the
 * centre of the crop frame — one-finger pan on the frame drives the stored
 * offset to its clamp bound (`±scale * cover / 2`), «Готово» stores the framing,
 * and the crop screen, the editor preview and the grid tile all render the
 * SAME frame: SSIM ≥ 0.90 over the content-box band ([UX2TransformSsimTest]
 * metric, band = 10..90 % × 36..66 % of the content box on all three renders).
 * The crop-screen screenshots go to `files/ux6/` for review/WP5/.
 */
@RunWith(AndroidJUnit4::class)
class Ux6CropSsimTest {

    // An EMPTY compose rule: the test drives editor -> crop -> editor -> grid
    // through plain ActivityScenarios (the UX5/E3 pattern).
    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()
    private val container: TestAppContainer get() = ctx.container as TestAppContainer

    @Test
    fun everyCornerReachesCenterAtOneXAndAllRendersMatch() {
        val photo = File(ctx.filesDir, "photos/$PHOTO_NAME")
        val photoAspect = checkNotNull(PhotoBounds.aspect(photo)) { "fixture photo unreadable" }
        val diag = JSONObject()
        var frameAspect = -1f
        var fitX = 1f
        var fitY = 1f
        var frameBox = Rect.Zero
        var editorBox = Rect.Zero
        var gridBox = Rect.Zero

        for ((corner, sx, sy) in CORNERS) {
            val (cropBand, editorBand) = withLaunched(
                Intent(ctx, EditorActivity::class.java)
                    .putExtra(EditorActivity.EXTRA_TILE_ID, TILE_ID),
            ) {
                // Pencil -> photo sheet -> «Кадрировать».
                rule.onNodeWithTag("btn_photo_edit").performClick()
                rule.onNodeWithTag("btn_photo_crop").performClick()
                awaitNode("crop_frame")
                val frame = boundsOf("crop_frame")
                frameBox = frame
                if (frameAspect < 0f) {
                    frameAspect = frame.width / frame.height
                    val cover = PhotoTransform.coverFractions(photoAspect, frameAspect)
                    fitX = cover.first
                    fitY = cover.second
                }
                // One finger pans; the instrumented injection delivers a single
                // move event whose offset delta is the drag fraction of the node
                // width, so TWO drags corner-to-corner saturate BOTH axes' clamp
                // (|pan| > scale * fit / 2) even from the previous corner's
                // stored offset (the corners run in one process in a row).
                repeat(2) {
                    rule.onNodeWithTag("crop_photo").performTouchInput {
                        val x0 = if (sx > 0) width * 0.05f else width * 0.95f
                        val x1 = if (sx > 0) width * 0.95f else width * 0.05f
                        val y0 = if (sy > 0) height * 0.05f else height * 0.95f
                        val y1 = if (sy > 0) height * 0.95f else height * 0.05f
                        down(Offset(x0, y0))
                        moveTo(Offset(x1, y1))
                        up()
                    }
                }
                rule.waitForIdle()
                Thread.sleep(400)
                val cBand = band(screenshot(), frame)
                dumpShot("crop_$corner.png")
                rule.onNodeWithTag("crop_done").performClick()
                awaitNode("btn_photo_edit")
                Thread.sleep(900) // the preview recomposes with the stored framing
                val ebox = boundsOf("content_1")
                editorBox = ebox
                Pair(cBand, band(screenshot(), ebox))
            }

            val stored = runBlocking {
                container.tileRepository.loadAll().first { it.id == TILE_ID }
            }.photoTransform
            // 1× throughout: the slider was never touched, the pan is one finger.
            assertTrue(
                "[$corner] scale ${stored.scale} must stay at 1x",
                abs(stored.scale - 1f) < 0.01f,
            )
            val maxOffX = fitX / 2f
            val maxOffY = fitY / 2f
            assertTrue(
                "[$corner] offsetX ${stored.offsetX} must reach the clamp bound " +
                    "${sx * maxOffX} (photo corner at frame centre)",
                abs(stored.offsetX - sx * maxOffX) < 0.03f,
            )
            assertTrue(
                "[$corner] offsetY ${stored.offsetY} must reach the clamp bound " +
                    "${sy * maxOffY} (photo corner at frame centre)",
                abs(stored.offsetY - sy * maxOffY) < 0.03f,
            )

            val gridBand = withLaunched(Intent(ctx, MainActivity::class.java)) {
                awaitNode("tile_1")
                val tile = boundsOf("tile_1")
                gridBox = tile
                val m = ThemeTokens.tileContentInsetDp.value *
                    ctx.resources.displayMetrics.density / 2f
                band(screenshot(), Rect(
                    tile.left + m, tile.top + m,
                    tile.right - m, tile.bottom - m,
                ))
            }

            val ssimEditor = ssimVs(cropBand, editorBand)
            val ssimGrid = ssimVs(cropBand, gridBand)
            android.util.Log.w(
                "PPDBG",
                "ux6 [$corner] ssimEditor=$ssimEditor ssimGrid=$ssimGrid " +
                    "frame=${frameAspect} photo=${photoAspect} " +
                    "bands=${cropBand.width}x${cropBand.height}/" +
                    "${editorBand.width}x${editorBand.height}/${gridBand.width}x${gridBand.height} " +
                    "boxes=frame${frameBox.width.toInt()}x${frameBox.height.toInt()}/" +
                    "editor${editorBox.width.toInt()}x${editorBox.height.toInt()}/" +
                    "grid${gridBox.width.toInt()}x${gridBox.height.toInt()}",
            )
            diag.put(corner, JSONObject()
                .put("offset_x", stored.offsetX.toDouble())
                .put("offset_y", stored.offsetY.toDouble())
                .put("clamp_x", (sx * maxOffX).toDouble())
                .put("clamp_y", (sy * maxOffY).toDouble())
                .put("ssim_crop_editor", ssimEditor)
                .put("ssim_crop_grid", ssimGrid))
            assertTrue(
                "[$corner] ssim(crop,editor)=$ssimEditor < 0.90 — the preview must show " +
                    "the framed region",
                ssimEditor >= 0.90,
            )
            assertTrue(
                "[$corner] ssim(crop,grid)=$ssimGrid < 0.90 — the tile must show " +
                    "the framed region",
                ssimGrid >= 0.90,
            )
            cropBand.recycle()
            editorBand.recycle()
            gridBand.recycle()
        }

        diag.put("frame_aspect", frameAspect.toDouble())
            .put("cover_x", fitX.toDouble())
            .put("cover_y", fitY.toDouble())
            .put("photo_aspect", photoAspect.toDouble())
        File(ctx.filesDir, "ux6").mkdirs()
        File(ctx.filesDir, "ux6/ux6_crop_ssim_result.json").writeText(diag.toString(2))
    }

    /** Launches [intent] as the process' only activity, runs [body], closes it. */
    private fun <T> withLaunched(intent: Intent, body: () -> T): T {
        val scenario = ActivityScenario.launch<android.app.Activity>(intent)
        try {
            return body()
        } finally {
            scenario.close()
        }
    }

    private fun awaitNode(tag: String) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (true) {
            val found = try {
                rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            } catch (e: AssertionError) {
                null
            }
            if (found != null) {
                rule.waitForIdle()
                Thread.sleep(600) // photo decode settles beyond compose idle
                return
            }
            check(SystemClock.elapsedRealtime() < deadline) { "node $tag never appeared" }
            Thread.sleep(150)
        }
    }

    private fun screenshot(): Bitmap =
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()

    private fun boundsOf(tag: String) =
        rule.onNodeWithTag(tag, true).fetchSemanticsNode().boundsInRoot

    /** The 10..90 % × 36..66 % band of [box] — the content-box-relative
     *  region every render shows the same pixels of (the photo band metric). */
    private fun band(shot: Bitmap, box: Rect): Bitmap {
        val x = (box.left + box.width * 0.10f).toInt().coerceIn(0, shot.width - 2)
        val y = (box.top + box.height * 0.36f).toInt().coerceIn(0, shot.height - 2)
        val w = (box.width * 0.80f).toInt().coerceAtMost(shot.width - x)
        val h = (box.height * 0.30f).toInt().coerceAtMost(shot.height - y)
        return Bitmap.createBitmap(shot, x, y, w, h)
    }

    /** SSIM of [a] resampled to [b]'s size against [b] — the ssim() metric
     *  requires equal dimensions, the bands of the three renders differ. */
    private fun ssimVs(a: Bitmap, b: Bitmap): Double {
        val scaled = Bitmap.createScaledBitmap(a, b.width, b.height, true)
        val ratio = UX2TransformSsimTest.ssim(
            UX2TransformSsimTest.gaussianBlur(b, UX2TransformSsimTest.E3_BLUR_SIGMA),
            UX2TransformSsimTest.gaussianBlur(scaled, UX2TransformSsimTest.E3_BLUR_SIGMA),
        )
        if (scaled !== a) scaled.recycle()
        return ratio
    }

    private fun dumpShot(name: String) {
        val dir = File(ctx.filesDir, "ux6").apply { mkdirs() }
        screenshot().let { shot ->
            File(dir, name).outputStream().use {
                shot.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    companion object {
        const val TILE_ID = "ux6-6-tile"
        const val PHOTO_NAME = "ux6-6.jpg"

        /** corner name -> pan direction (sign per axis): the drag runs from the
         *  frame corner OPPOSITE the edge that must reach the centre. */
        val CORNERS = listOf(
            Triple("TL", 1, 1), Triple("TR", -1, 1),
            Triple("BL", 1, -1), Triple("BR", -1, -1),
        )

        @BeforeClass
        @JvmStatic
        fun seed() {
            val ctx = ApplicationProvider.getApplicationContext<TestApp>()
            val container = ctx.container as TestAppContainer
            // The E3 low-frequency fixture: quadrant blocks + centred accent, so
            // the SSIM compares the FRAMED REGION, not raster resampling noise.
            val bmp = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val paint = Paint()
            c.drawColor(Color.rgb(30, 30, 200))
            paint.color = Color.rgb(200, 30, 30)
            c.drawRect(0f, 0f, 320f, 240f, paint)
            paint.color = Color.rgb(30, 160, 60)
            c.drawRect(320f, 240f, 640f, 480f, paint)
            paint.color = Color.WHITE
            c.drawRect(240f, 180f, 400f, 300f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 8f
            paint.color = Color.BLACK
            c.drawRect(236f, 176f, 404f, 304f, paint)
            // A fresh diag dir per run keeps the pulled evidence unambiguous.
            File(ctx.filesDir, "ux6").deleteRecursively()
            val photos = File(ctx.filesDir, "photos").apply { mkdirs() }
            File(photos, PHOTO_NAME).outputStream().use {
                bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)
            }
            runBlocking {
                container.database.tiles().deleteAll()
                container.tileRepository.upsertAll(
                    listOf(
                        Tile(
                            id = TILE_ID,
                            position = 0,
                            name = "6B",
                            photoPath = "photos/$PHOTO_NAME",
                            photoTransform = PhotoTransform.Identity,
                        ),
                    ),
                )
            }
        }
    }
}