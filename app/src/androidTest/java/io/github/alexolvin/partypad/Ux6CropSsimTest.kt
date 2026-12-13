package io.github.alexolvin.partypad

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
import kotlin.math.max
import kotlin.math.min

/**
 * T-UX6-6 (UX6 §2, WP5): at scale 1× every corner of the photo can reach the
 * centre of the crop frame — one-finger pan on the frame drives the stored
 * offset to its clamp bound (`±scale * cover / 2`), «Готово» stores the framing,
 * and the crop screen, the editor preview and the grid tile all render the
 * SAME frame: SSIM ≥ 0.90 over the PURE-PHOTO sub-band of the content box
 * ([UX2TransformSsimTest] metric). The sub-band is the region the stored
 * framing covers with photo in every render; the uncovered fill around it is
 * NOT part of the metric — the three renders fill it differently by design
 * (the editor card carries the ICON1 §3.2 gradient, the crop frame and the
 * grid tile the theme surface), so a full-box band would compare chrome, not
 * the framed region. The sub-band also stays above the name-scrim zone: the
 * editor preview and the grid darken the bottom [ThemeTokens.nameScrimFraction]
 * of the tile (ICON1b §1) while the crop screen draws no scrim, so a band
 * dipping into it would compare a dark gradient against a bright photo. The
 * full-box band SSIM is logged to the diag JSON as evidence. The screenshots
 * go to `files/ux6/` for review/WP5/.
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
        var gridContent = Rect.Zero
        // CROP1: the per-corner expectations (editing scale at open, the stored
        // scale and offsets the saturated pan must produce); set inside the
        // launched editor from the device's frame aspect and slider readback.
        var v0 = 1f
        var expectScale = 1f
        var expectOffX = 0f
        var expectOffY = 0f

        // WP4 §2.2 / §3.2.1: the editor preview — and with it the crop frame's
        // aspect — mirrors the grid's cell aspect through GridGeometryCache; in
        // production the grid is the launcher and lays out first, warming the
        // cache. A direct editor launch on a cold cache falls back to a
        // window-derived aspect that differs from the grid cell, so warm the
        // cache here to reproduce the production order.
        withLaunched(Intent(ctx, MainActivity::class.java)) { awaitNode("tile_1") }

        for ((corner, sx, sy) in CORNERS) {
            var chrome = Rect.Zero
            val (cropShot, editorShot) = withLaunched(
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
                // CROP1: the editing scale this corner opens at — 1× (whole
                // photo) for a fresh tile, storedScale * maxCover once a first
                // Done stored a framing. The saturated pan reaches the editing
                // clamp bound; «Готово» maps it back to the Cover transform.
                v0 = sliderValue()
                val maxCover = max(fitX, fitY)
                val shrink = min(1f, v0 / maxCover)
                expectScale = max(1f, v0 / maxCover)
                expectOffX = sx * 0.5f * v0 * (fitX / maxCover) * shrink
                expectOffY = sy * 0.5f * v0 * (fitY / maxCover) * shrink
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
                dumpShot("crop_${corner}_editing.png")
                rule.onNodeWithTag("crop_done").performClick()
                awaitNode("btn_photo_edit")
                // CROP1: the screen opens whole and «Готово» stores the Cover
                // transform of the framed region — the comparison needs the
                // crop screen showing what the tile will show, so reopen (the
                // saved framing reopens at its own window view) and shoot it.
                rule.onNodeWithTag("btn_photo_edit").performClick()
                rule.onNodeWithTag("btn_photo_crop").performClick()
                awaitNode("crop_frame")
                Thread.sleep(600)
                val cShot = screenshot()
                dumpShot("crop_$corner.png")
                rule.onNodeWithTag("crop_done").performClick()
                awaitNode("btn_photo_edit")
                Thread.sleep(900) // the preview recomposes with the stored framing
                val ebox = boundsOf("content_1")
                editorBox = ebox
                val eShot = screenshot()
                dumpShot("editor_$corner.png")
                // DS5 §2.2: the preview carries the round pencil top-right — the
                // only chrome of the three renders over the photo (the grid and
                // the crop screen draw none), so its content-box fraction is
                // excluded from the shared band of every render.
                val pencil = boundsOf("btn_photo_edit")
                chrome = Rect(
                    ((pencil.left - ebox.left) / ebox.width).coerceIn(0f, 1f),
                    ((pencil.top - ebox.top) / ebox.height).coerceIn(0f, 1f),
                    ((pencil.right - ebox.left) / ebox.width).coerceIn(0f, 1f),
                    ((pencil.bottom - ebox.top) / ebox.height).coerceIn(0f, 1f),
                )
                Pair(cShot, eShot)
            }

            val stored = runBlocking {
                container.tileRepository.loadAll().first { it.id == TILE_ID }
            }.photoTransform
            // CROP1: the saturated pan at the opening editing scale maps back
            // to the Cover transform of the framed region.
            assertTrue(
                "[$corner] scale ${stored.scale} must be $expectScale " +
                    "(editing $v0 / maxCover)",
                abs(stored.scale - expectScale) < 0.02f,
            )
            assertTrue(
                "[$corner] offsetX ${stored.offsetX} must reach the clamp bound " +
                    "$expectOffX (photo corner at frame centre)",
                abs(stored.offsetX - expectOffX) < 0.03f,
            )
            assertTrue(
                "[$corner] offsetY ${stored.offsetY} must reach the clamp bound " +
                    "$expectOffY (photo corner at frame centre)",
                abs(stored.offsetY - expectOffY) < 0.03f,
            )

            val gridShot = withLaunched(Intent(ctx, MainActivity::class.java)) {
                awaitNode("tile_1")
                val tile = boundsOf("tile_1")
                gridBox = tile
                val m = ThemeTokens.tileContentInsetDp.value *
                    ctx.resources.displayMetrics.density / 2f
                gridContent = Rect(
                    tile.left + m, tile.top + m,
                    tile.right - m, tile.bottom - m,
                )
                screenshot()
            }

            // The gate compares the PURE-PHOTO window of the framed region;
            // the full-box band SSIM is evidence only (the uncovered fill
            // differs per render by design — ICON1 §3.2 card gradient in the
            // editor, theme surface in the crop frame and the grid).
            val cropBand = photoBand(
                cropShot, frameBox, stored.scale, stored.offsetX, stored.offsetY, fitX, fitY,
                chrome,
            )
            val editorBand = photoBand(
                editorShot, editorBox, stored.scale, stored.offsetX, stored.offsetY, fitX, fitY,
                chrome,
            )
            val gridBand = photoBand(
                gridShot, gridContent, stored.scale, stored.offsetX, stored.offsetY, fitX, fitY,
                chrome,
            )
            val ssimEditor = ssimVs(cropBand, editorBand)
            val ssimGrid = ssimVs(cropBand, gridBand)
            val fullEditor = ssimVs(band(cropShot, frameBox), band(editorShot, editorBox))
            val fullGrid = ssimVs(band(cropShot, frameBox), band(gridShot, gridContent))
            diag.put(corner, JSONObject()
                .put("offset_x", stored.offsetX.toDouble())
                .put("offset_y", stored.offsetY.toDouble())
                .put("expect_scale", expectScale.toDouble())
                .put("expect_offset", "$expectOffX/$expectOffY")
                .put("ssim_crop_editor", ssimEditor)
                .put("ssim_crop_grid", ssimGrid)
                .put("band_ssim_crop_editor", fullEditor)
                .put("band_ssim_crop_grid", fullGrid))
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
            cropShot.recycle()
            editorShot.recycle()
            gridShot.recycle()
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

    /** The crop slider's current value from its semantics range (readback). */
    private fun sliderValue(): Float = checkNotNull(
        rule.onNodeWithTag("crop_slider").fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current,
    ) { "crop_slider carries no ProgressBarRangeInfo semantics" }

    /** The 10..90 % × 36..66 % band of [box] — the content-box-relative
     *  region every render shows the same pixels of (the photo band metric). */
    private fun band(shot: Bitmap, box: Rect): Bitmap {
        val x = (box.left + box.width * 0.10f).toInt().coerceIn(0, shot.width - 2)
        val y = (box.top + box.height * 0.36f).toInt().coerceIn(0, shot.height - 2)
        val w = (box.width * 0.80f).toInt().coerceAtMost(shot.width - x)
        val h = (box.height * 0.30f).toInt().coerceAtMost(shot.height - y)
        return Bitmap.createBitmap(shot, x, y, w, h)
    }

    /** The PURE-PHOTO window of [box] for the stored framing: the centred
     *  Cover draw of [s] with the [coverX]/[coverY] overflow fractions shifted
     *  by the offsets covers the box fraction [covX0..covX1]×[covY0..covY1],
     *  and the window is the margin-inset intersection of that coverage with
     *  the scrim-free zone — the editor preview and the grid darken the bottom
     *  [ThemeTokens.nameScrimFraction] of the tile with the name scrim while
     *  the crop screen draws none, so a band dipping into it compares a dark
     *  gradient against a bright photo. [chrome] is the content-box fraction of
     *  the preview pencil (DS5 §2.2) — the only chrome of the three renders over
     *  the photo (the grid and the crop screen draw none): of the two regions
     *  around it the band keeps the larger one, so the window holds only pixels
     *  every render draws as photo. The window holds the framed-region pixels
     *  every render shows, without the per-render uncovered fill. */
    private fun photoBand(
        shot: Bitmap,
        box: Rect,
        s: Float,
        ox: Float,
        oy: Float,
        coverX: Float,
        coverY: Float,
        chrome: Rect,
    ): Bitmap {
        val m = 0.04f
        val covX0 = 0.5f + ox - 0.5f * s * coverX
        val covX1 = covX0 + s * coverX
        val covY0 = 0.5f + oy - 0.5f * s * coverY
        val covY1 = covY0 + s * coverY
        var x0 = max(covX0, 0f) + m
        var x1 = min(covX1, 1f) - m
        var y0 = max(covY0, 0f) + m
        var y1 = min(covY1, 1f - ThemeTokens.nameScrimFraction) - m
        // The pencil sits in a corner of the box: keep the larger of the two
        // regions around it (left of / below it); the other renders draw no
        // pencil, so the same window stays pure photo in all three.
        if (x1 > chrome.left && y0 < chrome.bottom) {
            val leftArea = (min(x1, chrome.left) - x0) * (y1 - y0)
            val belowArea = (x1 - x0) * (y1 - max(y0, chrome.bottom))
            if (belowArea > leftArea) {
                y0 = max(y0, chrome.bottom)
            } else {
                x1 = min(x1, chrome.left)
            }
            check(x1 - x0 > 0f && y1 - y0 > 0f) {
                "the chrome fraction ($chrome) covers the whole photo band"
            }
        }
        val x = (box.left + box.width * x0).toInt().coerceIn(0, shot.width - 2)
        val y = (box.top + box.height * y0).toInt().coerceIn(0, shot.height - 2)
        val w = (box.width * (x1 - x0)).toInt().coerceAtMost(shot.width - x)
        val h = (box.height * (y1 - y0)).toInt().coerceAtMost(shot.height - y)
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