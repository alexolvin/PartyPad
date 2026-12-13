package io.github.alexolvin.partypad

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import io.github.alexolvin.partypad.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/**
 * T-UX5-2b (WP4 §2.3): the crop screen drives the stored framing — the scale
 * slider to 2x and a one-finger pan, then «Готово» — and the editor preview and
 * the grid tile must show the SAME frame (SSIM >= 0.90 over the tile's photo
 * band, the [UX2TransformSsimTest] metric). The slider is driven by single
 * touches with a semantics readback between (M3's gesture contract varies by
 * version: press-on-track sets the value, or only a drag from the thumb
 * moves it), the pan is one drag on the photo (the instrumented injection
 * coalesces it to a single move, so the offset check is at one step's
 * magnitude); the stored transform is read back from the store to prove the
 * crop screen wrote it (§2.2: the transform is stored, the file is not cut).
 *
 * The crop-screen screenshot is dumped to `files/wp4/` for review/WP4/.
 */
@RunWith(AndroidJUnit4::class)
class Ux5CropSsimTest {

    // An EMPTY compose rule: the test drives editor -> crop -> grid -> editor
    // through plain ActivityScenarios (the UX2-E3 pattern: two live compose
    // roots must stay unambiguous by tag).
    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()
    private val container: TestAppContainer get() = ctx.container as TestAppContainer

    @Test
    fun sliderZoomAndPanGiveSameFrameInPreviewAndGrid() {
        // CROP1: the stored scale the test expects from the slider target (2×
        // editing zoom maps to 2 / maxCover stored, floored at 1×); set from
        // the device's frame aspect inside the launched editor.
        var expectStoredScale = 1f
        withLaunched(
            Intent(ctx, EditorActivity::class.java)
                .putExtra(EditorActivity.EXTRA_TILE_ID, TILE_ID),
        ) {
            // Пencil -> photo sheet -> «Кадрировать» (WP4 §2.2 re-entry).
            rule.onNodeWithTag("btn_photo_edit").performClick()
            rule.onNodeWithTag("btn_photo_crop").performClick()
            awaitNode("crop_slider")

            // §2.2: the slider duplicates the pinch and is driven by ONE touch.
            // M3's gesture contract differs between versions (press anywhere on
            // the track sets the value vs. only a drag that starts on the thumb
            // moves it), so probe both with a semantics readback between and
            // close on 2x with linear feedback; every probe lands in the diag
            // file so a device run tells which contract the version implements.
            // CROP1: the slider spans the editing window (whole photo ..
            // 4× of the tile zoom = 4 * maxCover), so the track geometry
            // constants follow the range width.
            val frameB = boundsOf("crop_frame")
            val cover = PhotoTransform.coverFractions(
                FIXTURE_ASPECT,
                frameB.width.toFloat() / frameB.height,
            )
            val maxCover = max(cover.first, cover.second)
            expectStoredScale = max(1f, 2f / maxCover)
            val range = Tunables.photoZoomMax * maxCover - Tunables.photoZoomMin
            val unitsPerFrac = range / 0.84f
            val fracPerUnit = 0.84f / range
            val v0 = sliderValue()
            assertTrue(
                "slider must start at the whole-photo floor " +
                    "${Tunables.photoZoomMin}, got $v0",
                abs(v0 - Tunables.photoZoomMin) < 0.05f,
            )
            diag("slider v0=$v0 maxCover=$maxCover")
            tapAt(0.36f)
            val v1 = sliderValue()
            diag("tap f=0.36 -> v=$v1")
            if (abs(v1 - v0) > 0.01f) {
                // Press-to-set: the tap set the value from the track fraction;
                // correct linearly onto 2x.
                var f = 0.36f
                var v = v1
                repeat(2) {
                    f = (f + (2f - v) / unitsPerFrac).coerceIn(0.06f, 0.94f)
                    tapAt(f)
                    v = sliderValue()
                    diag("tap f=$f -> v=$v")
                }
                assertTrue(
                    "crop slider press-to-set left v=$v, expected ~2x",
                    abs(v - 2f) < 0.15f,
                )
            } else {
                // Drag-from-thumb: the thumb sits at the track start at v0; a
                // drag off the thumb is ignored, so every correction starts at
                // the thumb's current position.
                dragFromTo(THUMB_F, THUMB_F + fracPerUnit)
                var v = sliderValue()
                diag("drag $THUMB_F->${THUMB_F + fracPerUnit} -> v=$v")
                repeat(2) {
                    val from = (THUMB_F + (v - v0) * fracPerUnit).coerceIn(0.04f, 0.9f)
                    val to = (from + (2f - v) * fracPerUnit).coerceIn(0.04f, 0.96f)
                    if (abs(to - from) < 0.02f) return@repeat
                    dragFromTo(from, to)
                    v = sliderValue()
                    diag("drag $from->$to -> v=$v")
                }
                assertTrue(
                    "crop slider thumb-drag left v=$v, expected ~2x",
                    abs(v - 2f) < 0.15f,
                )
            }
            // One-finger pan on the photo: right + up, as discrete touches (the
            // broker's input style). The photo box equals the crop frame, so
            // the normalised offset delta is the drag fraction.
            rule.onNodeWithTag("crop_photo").performTouchInput {
                down(Offset(width / 2f, height / 2f))
                repeat(6) { i ->
                    moveTo(
                        Offset(
                            width * (0.5f + 0.2f * (i + 1) / 6f),
                            height * (0.5f - 0.1f * (i + 1) / 6f),
                        ),
                    )
                    // Let the UI thread consume each move before the next one
                    // is enqueued: a burst coalesces into a single step here.
                    Thread.sleep(40)
                }
                up()
            }
            rule.waitForIdle()
            dumpShot("crop_screen.png")
            rule.onNodeWithTag("crop_done").performClick()
            // The editor is the remaining root; wait for the crop result to land.
            awaitNode("btn_photo_edit")
        }

        // §2.2: the crop screen stored the framing; the file is untouched.
        val stored = runBlocking {
            container.tileRepository.loadAll().first { it.id == TILE_ID }
        }.photoTransform
        // CROP1: «Готово» maps the editing view (Fit base) back to the Cover
        // transform: the stored scale is the editing scale / maxCover, the
        // offset carries the framing.
        assertTrue(
            "Done must store scale $expectStoredScale (editing 2× / maxCover), " +
                "got ${stored.scale}",
            kotlin.math.abs(stored.scale - expectStoredScale) < 0.16f,
        )
        // The instrumented injection delivers ONE coalesced move to
        // detectTransformGestures (measured: exactly one 1/6 step lands, at
        // any injection timing — the same limitation class as the pinch one
        // UX2-E3 documents), so this proves the gesture -> store plumbing at
        // one step's magnitude; the full-drag pan is the owner's device check.
        assertTrue(
            "one-finger pan left offsetX at ${stored.offsetX}, expected > 0.01",
            stored.offsetX > 0.01f,
        )

        // §2.3: the same stored framing must render the same frame in the grid
        // tile and the editor preview (SSIM over the photo band, angle 0).
        val gridCrop = withLaunched(Intent(ctx, MainActivity::class.java)) {
            dumpShot("grid_launch.png")
            awaitNode("tile_1")
            cropBand("grid")
        }
        val editorCrop = withLaunched(
            Intent(ctx, EditorActivity::class.java)
                .putExtra(EditorActivity.EXTRA_TILE_ID, TILE_ID),
        ) {
            awaitNode("tile_1")
            dumpShot("editor_preview.png")
            cropBand("editor")
        }
        val a = Bitmap.createScaledBitmap(editorCrop, gridCrop.width, gridCrop.height, true)
        val ratio = UX2TransformSsimTest.ssim(
            UX2TransformSsimTest.gaussianBlur(gridCrop, UX2TransformSsimTest.E3_BLUR_SIGMA),
            UX2TransformSsimTest.gaussianBlur(a, UX2TransformSsimTest.E3_BLUR_SIGMA),
        )
        diag("ssim(grid,editor)=$ratio")
        assertTrue("T-UX5-2b ssim=$ratio < 0.90", ratio >= 0.90)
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
        var lastErr = ""
        while (true) {
            val found = try {
                // useUnmergedTree: the tile tag sits on a Box whose single-child
                // chain merges the TestTag away in the merged tree (the compose
                // failure message itself says the unmerged tree carries it).
                rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            } catch (e: AssertionError) {
                lastErr = e.message ?: e.toString()
                null
            }
            if (found != null) {
                rule.waitForIdle()
                Thread.sleep(600) // photo decode settles beyond compose idle
                return
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                // Distinguish the failure classes on device: no root registered,
                // an ambiguous tag across live roots, or a rendered-but-untagged
                // screen (the always-composed grid tag btn_settings tells them
                // apart).
                diag("awaitNode($tag) timeout; lastErr=$lastErr; ${rootDump()}")
                check(false) { "node $tag never appeared" }
            }
            Thread.sleep(150)
        }
    }

    /** The semantics state at an awaitNode timeout: node count, tags, grid tag. */
    private fun rootDump(): String = runCatching {
        val all = rule.onAllNodes(
            SemanticsMatcher("all") { true },
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        val tags = all.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
        val btn = runCatching {
            rule.onNodeWithTag("btn_settings").fetchSemanticsNode() != null
        }.getOrElse { "err: ${it.message}" }
        "nodes=${all.size} tags=${tags.take(30)} btn_settings=$btn"
    }.getOrElse { "rootDump failed: $it" }

    /** Writes a screenshot into `files/wp4/` (pulled to review/WP4/ after). */
    private fun dumpShot(name: String) {
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val dir = File(ctx.filesDir, "wp4").apply { mkdirs() }
        File(dir, name).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun boundsOf(tag: String) =
        rule.onNodeWithTag(tag, true).fetchSemanticsNode().boundsInRoot

    /** The crop slider's current value from its semantics range (readback). */
    private fun sliderValue(): Float = checkNotNull(
        rule.onNodeWithTag("crop_slider").fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current,
    ) { "crop_slider carries no ProgressBarRangeInfo semantics" }

    /** One touch at node fraction [fraction]: down, a 2 % nudge, up. */
    private fun tapAt(fraction: Float) {
        rule.onNodeWithTag("crop_slider").performTouchInput {
            val x = width * fraction
            down(Offset(x, height / 2f))
            moveTo(Offset(x + width * 0.02f, height / 2f))
            up()
        }
        rule.waitForIdle()
        Thread.sleep(250) // the recomposed value settles beyond compose idle
    }

    /** One touch dragged from node fraction [from] to [to] in equal steps. */
    private fun dragFromTo(from: Float, to: Float) {
        rule.onNodeWithTag("crop_slider").performTouchInput {
            down(Offset(width * from, height / 2f))
            repeat(4) { i ->
                moveTo(Offset(width * (from + (to - from) * (i + 1) / 4), height / 2f))
                Thread.sleep(40)
            }
            up()
        }
        rule.waitForIdle()
        Thread.sleep(250)
    }

    /** Appends a line to `files/wp4/t-ux5-2b-diag.txt`. */
    private fun diag(line: String) {
        val dir = File(ctx.filesDir, "wp4").apply { mkdirs() }
        File(dir, "t-ux5-2b-diag.txt").appendText(line + "\n")
    }

    /**
     * The photo-only band of tile 1 at angle 0 (the [UX2TransformSsimTest]
     * metric's band, unrotated): taken from the content box, so the same
     * relative band is cut in the grid and in the editor preview. Deriving it
     * from the tile inset instead divides by `tileContentInsetDp`, which is
     * 0.dp since DS1 — a 0/0 NaN made the band zero-sized.
     */
    private fun cropBand(label: String): Bitmap {
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val t = boundsOf("tile_1")
        val c = boundsOf("content_1")
        val x = (c.left + c.width * 0.10f).toInt()
        val y = (c.top + c.height * 0.36f).toInt()
        val bw = (c.width * 0.80f).toInt()
        val bh = (c.height * 0.30f).toInt()
        android.util.Log.w(
            "PPDBG",
            "ux5 [$label] tile=${t.width}x${t.height} content=${c.width}x${c.height} " +
                "band=${bw}x${bh}@($x,$y) shot=${shot.width}x${shot.height}",
        )
        return Bitmap.createBitmap(shot, x, y, bw, bh)
    }

    companion object {
        const val TILE_ID = "ux5-2b-tile"

        /** The E3 fixture photo aspect (640x480), for the CROP1 slider floor. */
        const val FIXTURE_ASPECT = 640f / 480f

        /** Node fraction of the thumb centre at the value minimum (the track
         *  starts at half a thumb width inside the node). */
        const val THUMB_F = 0.05f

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
            // The diag file is appended across runs; a fresh one per run keeps
            // the pulled evidence unambiguous.
            File(ctx.filesDir, "wp4").deleteRecursively()
            val photos = File(ctx.filesDir, "photos").apply { mkdirs() }
            File(photos, "ux5-2b.jpg").outputStream().use {
                bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)
            }
            runBlocking {
                container.database.tiles().deleteAll()
                container.tileRepository.upsertAll(
                    listOf(
                        Tile(
                            id = TILE_ID,
                            position = 0,
                            name = "2B",
                            photoPath = "photos/ux5-2b.jpg",
                            photoTransform = PhotoTransform.Identity,
                        ),
                    ),
                )
            }
            // The tile zoom range stays 1x..4x (§2.2); the crop slider spans
            // the editing window above it (CROP1).
            assertEquals(4.0f, Tunables.photoZoomMax, 0.0f)
        }
    }
}