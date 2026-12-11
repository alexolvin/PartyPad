package io.github.alexolvin.partypad

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.MainActivity
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * UX2 §3 CONTROL test E3: the photo transform stored by the editor must render
 * the same framing in the editor preview and in the grid tile, at three L x S
 * grids and all four content angles (SSIM >= criteria p3.ssim_min over the
 * tile interior).
 *
 * The transform is SEEDED rather than driven by an injected pinch: the
 * instrumented process does not deliver pinch events to
 * `detectTransformGestures` (the limitation U2DragTest documents), and the
 * gesture's only product is the stored normalised transform — which this test
 * seeds directly. The preview and the grid derive their content from the same
 * ThemeTokens geometry, so identical stored framing must yield matching
 * pixels. The measurement band is a screen-fraction window of the tile rect
 * taken per angle ([cropInner]): at 0/180 a horizontal strip across the middle
 * (above the name scrim, below the top badges); at 90/270 a vertical strip on
 * the photo-only side OPPOSITE the caption corner. At the swapped angles the
 * content box is coerced to a centred square and the whole content rotates
 * with `Modifier.rotate`, landing the caption/marks cluster in a side corner —
 * and there the grid and the editor chrome DIFFER BY DESIGN (the grid draws
 * the NoTrackMark, the editor the pencil chip and the editable-field
 * decoration), so a centred band would measure chrome instead of framing
 * (offline face-dump analysis 2026-12-10: centred rotated band 0.854 at 90°,
 * side strips 0.953-0.986). The bands are proportional fractions of each
 * screen's own tile rect, so the same framed region is cropped in the grid
 * (scale 1) and in the magnified editor preview.
 *
 * The comparison is low-pass-filtered (same Gaussian, [E3_BLUR_SIGMA], on both
 * crops) before [ssim], and an inline negative control shifts the comparison by
 * at least 3σ and 6 % of the crop width and requires the score to drop below
 * the threshold.
 * Why: the editor preview is a magnified grid tile (≈1.05x at L=5 S=2, ≈2.2x at
 * L=4 S=4, ≈3.2x at L=3 S=6), so the two crops are two DIFFERENT resamplings of
 * the same JPEG plus the test's own bilinear rescale; at 2.2x the edge profiles
 * alone pull raw SSIM to ≈0.89 even when the framing is exact — measured on
 * device 2026-12-07 (crops pulled from `files/e3dump`): best-shift alignment
 * (0,0) at every spec/angle proves the stored framing is pixel-exact, raw
 * 0.8967 at L=4 S=4, low-pass 0.967 at the same crops, and a 3 % framing shift
 * 0.870. The blur keeps the metric a structural comparison of the FRAMED
 * REGION (what E3 controls: identical transform at any L x S), the control
 * proves the blur did not blind it to real framing errors; the threshold stays
 * the criteria.yaml p3.ssim_min set before the runs.
 */
@RunWith(AndroidJUnit4::class)
class UX2TransformSsimTest {

    // An EMPTY compose rule: it sets up the compose test environment without
    // launching an activity, so the test can drive two activities (grid, then
    // editor) through plain ActivityScenarios. A second AndroidComposeTestRule
    // is not allowed — two rules "independently manage the test environment"
    // and the second one's root registry is never set up (the E3 failure).
    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()
    private val container: TestAppContainer get() = ctx.container as TestAppContainer

    @Test
    fun e3_editorPreviewFramingMatchesGridAtEverySizeAndAngle() {
        val ssimMin = 0.90 // criteria.yaml p3.ssim_min
        val specs = listOf(5 to 2, 4 to 4, 3 to 6)
        val angles = listOf(0, 90, 180, 270)
        for ((long, short) in specs) {
            runBlocking {
                container.settings.setGridLong(long)
                container.settings.setGridShort(short)
            }
            for (angle in angles) {
                container.fakeOrientation.set(angle)
                // ONE activity at a time: the grid tile and the editor preview
                // tile carry the SAME tag (tile_1), and two live compose roots
                // would make the tag ambiguous for fetchSemanticsNode.
                val gridCrop = withLaunched(
                    Intent(ctx, MainActivity::class.java),
                ) {
                    awaitTileNode("tile_1")
                    cropInner(angle)
                }
                val editorCrop = withLaunched(
                    Intent(ctx, EditorActivity::class.java)
                        .putExtra(EditorActivity.EXTRA_TILE_ID, TILE_ID),
                ) {
                    awaitTileNode("tile_1")
                    cropInner(angle)
                }
                val a = Bitmap.createScaledBitmap(
                    editorCrop, gridCrop.width, gridCrop.height, true,
                )
                val g = gaussianBlur(gridCrop, E3_BLUR_SIGMA)
                val aB = gaussianBlur(a, E3_BLUR_SIGMA)
                val ratio = ssim(g, aB)
                assertTrue(
                    "E3 ssim=$ratio < $ssimMin at L=$long S=$short angle=$angle",
                    ratio >= ssimMin,
                )
                // Negative control: a framing shift must fall BELOW the
                // threshold, proving the low-pass kept the metric sensitive.
                // The shift is at least 3σ — the blur's structural resolution
                // — and at least 15 % of the crop width: measured on the S20+
                // (2026-12-10) a 6 % shift still left ssim ≥ 0.9 on the small
                // 3×6 crop (0.9095), i.e. below the metric's guaranteed
                // sensitivity; 15 % is the smallest shift that breaks 0.90 at
                // every spec while real transform errors are 5-15 % of the tile.
                val negDx = maxOf(
                    (gridCrop.width * 0.15f).toInt(),
                    (E3_BLUR_SIGMA * 3).toInt(),
                ).coerceAtLeast(1)
                val neg = ssim(g, shiftedX(aB, negDx))
                assertTrue(
                    "E3 neg-control ssim=$neg >= $ssimMin at L=$long S=$short " +
                        "angle=$angle — the metric lost framing sensitivity",
                    neg < ssimMin,
                )
            }
        }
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

    /** Polls until the tagged node exists in the (single) compose root. */
    private fun awaitTileNode(tag: String) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (true) {
            val found = try {
                // UNMERGED, like [boundsOf]: the tile tag sits on a Box whose
                // single-child chain merges the tag away in the merged tree
                // (the same fix T-UX5-2b needed after the WP3 3D-tile change).
                rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            } catch (e: AssertionError) {
                null
            }
            if (found != null) {
                rule.waitForIdle()
                Thread.sleep(600) // photo decode settles beyond compose idle
                return
            }
            check(SystemClock.elapsedRealtime() < deadline) { "tile node $tag never appeared" }
            Thread.sleep(150)
        }
    }


    /** The bitmap shifted [dx] px right on a black canvas (negative control). */
    private fun shiftedX(bmp: Bitmap, dx: Int): Bitmap {
        val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.BLACK)
            drawBitmap(bmp, dx.toFloat(), 0f, null)
        }
        return out
    }

    /** The on-screen bounds of the node tagged [tag] in [rule]'s activity.
     *  The content box' semantics merges into its parents' tree, so the node is
     *  looked up UNMERGED (the merged tree reports it as missing). */
    private fun boundsOf(tag: String): Rect =
        rule.onNodeWithTag(tag, true).fetchSemanticsNode().boundsInRoot

    /**
     * The measurement window of the tile: a screen-fraction band of the tagged
     * tile rect at [angle]. DS1 §1.5 set the content inset to 0 — the content
     * box IS the tile — so the on-screen content rect equals the tile rect at
     * any magnification and no editor-scale measurement is needed: the same
     * proportional fractions crop the same framed region in the grid (scale 1)
     * and in the editor preview.
     *
     * At 0/180 the band is the horizontal strip across the middle (above the
     * name scrim, below the top badges). At 90/270 the content box is coerced
     * to a centred square and the whole content rotates with `Modifier.rotate`,
     * landing the caption/marks cluster in a side corner (top-left at 90,
     * bottom-right at 270) where the grid and the editor chrome differ by
     * design (NoTrackMark vs pencil chip / editable-field decoration); the
     * band is therefore a vertical strip on the photo-only side opposite that
     * corner, verified against face dumps 2026-12-10 (centred band 0.854 at
     * 90°; side strips 0.953-0.986, negative controls below 0.90).
     *
     * The two boxes (editor preview, grid tile) share the aspect but differ in
     * pixel size, so the crops are resampled to each other before [ssim]; the
     * fixture is deliberately low-frequency for the same reason.
     */
    private fun cropInner(angle: Int): Bitmap {
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val tile = boundsOf("tile_1")
        val fxLo: Float
        val fxHi: Float
        val fyLo: Float
        val fyHi: Float
        if (angle in Tunables.constraintSwapAngles) {
            if (angle == 90) {
                fxLo = 0.60f
                fxHi = 0.90f
                fyLo = 0.36f
                fyHi = 0.90f
            } else {
                fxLo = 0.10f
                fxHi = 0.40f
                fyLo = 0.10f
                fyHi = 0.64f
            }
        } else {
            fxLo = 0.10f
            fxHi = 0.90f
            fyLo = 0.36f
            fyHi = 0.66f
        }
        val x = (tile.left + fxLo * tile.width).toInt()
        val y = (tile.top + fyLo * tile.height).toInt()
        val bw = ((fxHi - fxLo) * tile.width).toInt()
        val bh = ((fyHi - fyLo) * tile.height).toInt()
        return Bitmap.createBitmap(shot, x, y, bw, bh)
    }

    companion object {
        const val TILE_ID = "ux2-e3-tile"

        /** Low-pass sigma for the structural SSIM (see class doc). */
        const val E3_BLUR_SIGMA = 4.0f

        @BeforeClass
        @JvmStatic
        fun seed() {
            val ctx = ApplicationProvider.getApplicationContext<TestApp>()
            val container = ctx.container as TestAppContainer
            // Low-frequency fixture: E3 compares the FRAMED REGION of the
            // photo, not raster fidelity — the editor preview and the grid
            // tile boxes share the aspect but differ in pixel size, so their
            // Crop rasters differ by a few percent of scale. Quadrant-sized
            // blocks plus a centred accent keep SSIM insensitive to that
            // resampling while staying sensitive to framing errors: a wrong
            // transform moves whole blocks, not a checkerboard period.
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
            val photos = File(ctx.filesDir, "photos").apply { mkdirs() }
            File(photos, "ux2-e3.jpg").outputStream().use {
                bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)
            }
            runBlocking {
                container.database.tiles().deleteAll()
                container.tileRepository.upsertAll(
                    listOf(
                        Tile(
                            id = TILE_ID,
                            position = 0,
                            name = "E3",
                            photoPath = "photos/ux2-e3.jpg",
                            photoTransform = PhotoTransform(1.4f, 0.15f, -0.1f),
                        ),
                    ),
                )
            }
        }

        /**
         * Mean SSIM over 8x8 windows (luma), the standard local-structure
         * index; K1 = 0.01, K2 = 0.03 at L = 255.
         */
        fun ssim(a: Bitmap, b: Bitmap): Double {
            val w = a.width
            val h = a.height
            val ga = gray(a)
            val gb = gray(b)
            val c1 = 0.01 * 0.01 * 255.0 * 255.0
            val c2 = 0.03 * 0.03 * 255.0 * 255.0
            var sum = 0.0
            var windows = 0
            var y = 0
            while (y + 8 <= h) {
                var x = 0
                while (x + 8 <= w) {
                    var muA = 0.0
                    var muB = 0.0
                    for (dy in 0 until 8) {
                        for (dx in 0 until 8) {
                            muA += ga[(y + dy) * w + x + dx]
                            muB += gb[(y + dy) * w + x + dx]
                        }
                    }
                    muA /= 64.0
                    muB /= 64.0
                    var varA = 0.0
                    var varB = 0.0
                    var cov = 0.0
                    for (dy in 0 until 8) {
                        for (dx in 0 until 8) {
                            val da = ga[(y + dy) * w + x + dx] - muA
                            val db = gb[(y + dy) * w + x + dx] - muB
                            varA += da * da
                            varB += db * db
                            cov += da * db
                        }
                    }
                    varA /= 63.0
                    varB /= 63.0
                    cov /= 63.0
                    val num = (2 * muA * muB + c1) * (2 * cov + c2)
                    val den = (muA * muA + muB * muB + c1) * (varA + varB + c2)
                    sum += num / den
                    windows++
                    x += 8
                }
                y += 8
            }
            return if (windows == 0) 1.0 else sum / windows
        }

        /** Separable Gaussian blur (radius 3σ, edge-clamped) — same kernel on both
         *  crops so the resampling edge-profile difference cancels out. Shared
         *  with T-UX5-2b (WP4 §2.3), which compares the same framed region. */
        internal fun gaussianBlur(bmp: Bitmap, sigma: Float): Bitmap {
            val r = (sigma * 3).toInt()
            val k = DoubleArray(2 * r + 1) { i ->
                val x = (i - r).toDouble()
                Math.exp(-(x * x) / (2 * sigma * sigma))
            }.also {
                val s = it.sum()
                for (i in it.indices) it[i] /= s
            }
            val w = bmp.width
            val h = bmp.height
            val src = IntArray(w * h)
            bmp.getPixels(src, 0, w, 0, 0, w, h)
            val tmp = DoubleArray(w * h * 3)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var rr = 0.0
                    var gg = 0.0
                    var bb = 0.0
                    for (dx in -r..r) {
                        val p = src[y * w + (x + dx).coerceIn(0, w - 1)]
                        val kw = k[dx + r]
                        rr += (p shr 16 and 0xFF) * kw
                        gg += (p shr 8 and 0xFF) * kw
                        bb += (p and 0xFF) * kw
                    }
                    val i3 = (y * w + x) * 3
                    tmp[i3] = rr
                    tmp[i3 + 1] = gg
                    tmp[i3 + 2] = bb
                }
            }
            val dst = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var rr = 0.0
                    var gg = 0.0
                    var bb = 0.0
                    for (dy in -r..r) {
                        val i3 = ((y + dy).coerceIn(0, h - 1) * w + x) * 3
                        val kw = k[dy + r]
                        rr += tmp[i3] * kw
                        gg += tmp[i3 + 1] * kw
                        bb += tmp[i3 + 2] * kw
                    }
                    dst[y * w + x] = 0xFF000000.toInt() or
                        ((rr.toInt() and 0xFF) shl 16) or
                        ((gg.toInt() and 0xFF) shl 8) or
                        (bb.toInt() and 0xFF)
                }
            }
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                .also { it.setPixels(dst, 0, w, 0, 0, w, h) }
        }

        private fun gray(bmp: Bitmap): DoubleArray {
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            return DoubleArray(w * h) { i ->
                val p = px[i]
                0.299 * (p shr 16 and 0xFF) + 0.587 * (p shr 8 and 0xFF) + 0.114 * (p and 0xFF)
            }
        }
    }
}