package io.github.alexolvin.partypad

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.ui.tile.TileLayoutProbe
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * UX9 §2: rotation coverage by MEASURED LAYER BOUNDS — replaces the UX7 §1
 * pixel-colour search (the ring/corner `nearBg` checks passed on the broken
 * code because the 90/270 strips show photo/placeholder/tile-fill content,
 * never page background — UX8 §1.3). For every combination (4 angles × 2 grid
 * proportions × 2 photo states) the test reads the [TileLayoutProbe] hook —
 * the same probe the UX8 §1.2 diagnostic used — and checks per tile:
 *
 *  - the caption lays out at the SWAPPED tile size (capW×capH) at 90/270 and
 *    its rotated footprint maps back onto the tile rect (±1 px). On the
 *    pre-UX9 code the parent BoxWithConstraints' tight constraints clamp the
 *    caption `.size()` to min(w,h)×min(w,h) and this check fails;
 *  - the scrim spans the full tile height at 90/270 (layout width == tile
 *    height, ±1 px) with depth == nameScrimFraction × tile height (±1 px) —
 *    the pre-UX9 code measured 0.4×480 = 192 px instead of 0.4×719 = 288 px
 *    in the tall grid, and only reached 480 px of the 719 px tile height.
 *
 * Scope (UX9 §2): the coverage layers (content, photoBox, photo/placeholder)
 * and the name row are checked by the device diagnostic instead
 * (tools/ux9/rotation_verify_xiaomi.py + rotation_verdict.py — fresh logcat
 * per round, all 8 layers, the UX8 §1.5 criterion). Their layout is
 * angle-invariant, so onGloballyPositioned does not re-report them on angle
 * changes and LazyGrid transitions leave transient duplicate placements: in
 * the instrumented run their accumulated probe entries mix settled and stale
 * values (proven by the pre-fix R1 run), which would make the checks flaky
 * rather than defective. The caption and the scrim are the layers UX9 §1
 * changes; their probe entries re-report on every angle change (the caption
 * box layout swaps) and were consistent in every combo of both runs.
 *
 * Both results required by UX9 §2 are in `.handoff/UX9_REPORT.md`: FAIL on
 * the pre-fix code (ca036c55) and PASS after the UX9 §1 fix.
 */
@RunWith(AndroidJUnit4::class)
class Ux7RotationCoverageTest {

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    private data class LayerBox(val w: Int, val h: Int, val winX: Int, val winY: Int)

    /** Latest probe report per (position, layer); accumulated across the run. */
    private val captured = mutableMapOf<Int, MutableMap<String, LayerBox>>()

    @Test
    fun layerBoundsMatchTheTileAtEveryAngleProportionAndPhotoState() {
        val ctx = ApplicationProvider.getApplicationContext<TestApp>()
        P2Setup.populate()
        P2Setup.awaitGrid(rule)
        runBlocking { P2Setup.container().settings.setThemeMode(ThemeMode.DARK.tag) }
        rule.waitForIdle()
        Thread.sleep(700)

        // Install the probe collector (overrides the logcat logger the debug
        // init provider installed; the test reads the values directly).
        TileLayoutProbe.onLayer = { pos, layer, wPx, hPx, winLeftPx, winTopPx ->
            synchronized(captured) {
                captured.getOrPut(pos) { mutableMapOf() }[layer] =
                    LayerBox(wPx, hPx, winLeftPx, winTopPx)
            }
        }

        // The photo fixture: a solid mid-blue frame — far from the background,
        // so a fixture-resolution miss is visible in the layer presence check.
        val photoFile = File(ctx.filesDir, "ux7photo.png")
        val shot = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        shot.eraseColor(0xFF4488CC.toInt())
        FileOutputStream(photoFile).use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        shot.recycle()

        val outDir = File(ctx.filesDir, "ux9shots").apply { mkdirs() }

        // (proportion tag, GridSpec L, GridSpec S): on-screen the grid is
        // L rows × S cols — (5,2) tall cells, (3,4) wide cells.
        val reports = mutableListOf<Triple<String, List<String>, JSONObject>>()
        for (prop in listOf(Triple("tall", 5, 2), Triple("wide", 3, 4))) {
            val (tag, long, short) = prop
            runBlocking {
                P2Setup.container().settings.setGridLong(long)
                P2Setup.container().settings.setGridShort(short)
            }
            rule.waitForIdle()
            Thread.sleep(500)
            // (state tag, photo?, name?): the photo-less state carries NO
            // name — UX7 §4a: the colour dot must stay visible on a name-less
            // tile in every capture. The name is set explicitly per state (a
            // copy from the previous tile would inherit the cleared name).
            for (stateCombo in listOf(Triple("photo", true, true), Triple("plain", false, false))) {
                val (state, photo, named) = stateCombo
                P2Setup.setTile(0) { t ->
                    t.copy(
                        color = TileColor.ORANGE,
                        // photoFile() resolves RELATIVE to filesDir
                        // (PhotoImporter.kt:101) — an absolute path would be
                        // joined onto filesDir and miss the fixture.
                        photoPath = if (photo) photoFile.name else null,
                        name = if (named) "Тест" else "",
                    )
                }
                rule.waitForIdle()
                Thread.sleep(500)
                for (angle in Tunables.legalContentAngles) {
                    P2Setup.container().fakeOrientation.set(angle)
                    rule.waitForIdle()
                    Thread.sleep(450)
                    val snapshot: Map<Int, Map<String, LayerBox>> = synchronized(captured) {
                        captured.mapValues { (_, m) -> m.toMap() }
                    }
                    val root = Ux4Pixel.captureContent(rule.activity)
                    val node = rule.onNodeWithTag("tile_1", useUnmergedTree = true)
                        .fetchSemanticsNode()
                    val b = node.boundsInRoot
                    val w = (b.right - b.left).toInt()
                    val h = (b.bottom - b.top).toInt()
                    val name = "ux9_rot_${tag}_a${angle}_$state"
                    val crop = Bitmap.createBitmap(root, b.left.toInt(), b.top.toInt(), w, h)
                    FileOutputStream(File(outDir, "$name.png"))
                        .use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    root.recycle()
                    crop.recycle()
                    val (violations, measured) = checkBounds(name, b, angle, photo, snapshot)
                    reports += Triple(name, violations, measured)
                }
            }
        }

        val results = JSONObject()
        for ((name, violations, measured) in reports) {
            results.put(
                name,
                JSONObject().apply {
                    put("violations", violations)
                    put("measured", measured)
                },
            )
        }
        File(outDir, "ux9_rotation_bounds.json").writeText(results.toString(2))

        assertEquals("16 combos (4 angles × 2 proportions × 2 photo states)", 16, reports.size)
        val allViolations = reports.flatMap { it.second }
        assertTrue(
            "layer-bound violations (the pre-UX9 code fails here by design — " +
                "UX9 §2 requires FAIL on ca036c55):\n" + allViolations.joinToString("\n"),
            allViolations.isEmpty(),
        )
    }

    /**
     * The UX9 §2 boundary checks for one combo. Finds the probe position
     * whose `tile` layer matches the tile_1 semantics bounds, then checks the
     * caption layout + rotated footprint and the scrim span/depth against the
     * measured tile rect (±1 px). Coverage layers and the name row are out of
     * scope here — see the class KDoc (device diagnostic covers them).
     */
    private fun checkBounds(
        name: String,
        b: androidx.compose.ui.geometry.Rect,
        angle: Int,
        photo: Boolean,
        snapshot: Map<Int, Map<String, LayerBox>>,
    ): Pair<List<String>, JSONObject> {
        val tileW = (b.right - b.left).toInt()
        val tileH = (b.bottom - b.top).toInt()
        val pos = snapshot.entries.firstOrNull { (_, layers) ->
            val t = layers["tile"]
            t != null &&
                abs(t.winX - b.left) <= 2 && abs(t.winY - b.top) <= 2 &&
                abs(t.w - tileW) <= 2 && abs(t.h - tileH) <= 2
        }?.key
        val measured = JSONObject().put("angle", angle).put("photo", photo)
        if (pos == null) {
            return Pair(
                listOf("[$name] no probe position matches the tile_1 bounds"),
                measured,
            )
        }
        val layers = snapshot.getValue(pos)
        val tile = layers["tile"] ?: return Pair(
            listOf("[$name] tile layer missing at position $pos"), measured,
        )
        measured.put("tile", JSONObject().put("w", tile.w).put("h", tile.h))

        val v = mutableListOf<String>()
        val swap = angle in Tunables.constraintSwapAngles
        val capW = if (swap) tile.h else tile.w
        val capH = if (swap) tile.w else tile.h

        // Scope note (UX9 §2): the coverage layers (content, photoBox,
        // photo/placeholder) and the name row are NOT checked here. Their
        // layout is angle-invariant (fillMaxSize; rotate() is draw-time), so
        // onGloballyPositioned does not re-report them on angle changes and
        // LazyGrid transitions leave transient duplicate placements — the
        // accumulated probe map mixes settled and stale entries for exactly
        // these layers (the pre-fix R1 run showed frozen photoBox/placeholder
        // entries from other cells). Their tile-boundary criterion is
        // verified by the device diagnostic instead (tools/ux9/
        // rotation_verify_xiaomi.py + rotation_verdict.py: fresh logcat per
        // round, all 8 layers, UX8 §1.5 criterion). This test checks the
        // defect layers — the ones UX9 §1 changes: the caption (swapped
        // layout + rotated footprint) and the scrim (span + depth).

        // Caption: swapped layout at 90/270 + rotated footprint == tile rect.
        val cap = layers["caption"]
        if (cap == null) {
            v += "[$name] caption layer missing"
        } else {
            measured.put("caption", JSONObject().put("w", cap.w).put("h", cap.h))
            if (abs(cap.w - capW) > 1 || abs(cap.h - capH) > 1) {
                v += "[$name] caption layout ${cap.w}x${cap.h}, expected " +
                    "$capW x $capH at $angle° (tight parent constraints clamped .size()?)"
            }
            val (fw, fh) = if (angle % 180 == 90) cap.h to cap.w else cap.w to cap.h
            val cx = cap.winX + cap.w / 2.0
            val cy = cap.winY + cap.h / 2.0
            val fl = cx - fw / 2.0
            val ft = cy - fh / 2.0
            val fr = cx + fw / 2.0
            val fb = cy + fh / 2.0
            val tileL = tile.winX.toDouble()
            val tileT = tile.winY.toDouble()
            val tileR = tileL + tile.w
            val tileB = tileT + tile.h
            if (abs(fl - tileL) > 1 || abs(ft - tileT) > 1 ||
                abs(fr - tileR) > 1 || abs(fb - tileB) > 1
            ) {
                v += "[$name] caption rotated footprint " +
                    "(%.1f,%.1f)-(%.1f,%.1f) != tile (%d,%d)-(%d,%d) (±1 px)".format(
                        fl, ft, fr, fb, tile.winX, tile.winY,
                        tile.winX + tile.w, tile.winY + tile.h,
                    )
            }
        }

        // Scrim: full tile-height span at 90/270 + fraction-of-tile-height depth.
        val scrim = layers["scrim"]
        if (scrim == null) {
            v += "[$name] scrim layer missing"
        } else {
            measured.put("scrim", JSONObject().put("w", scrim.w).put("h", scrim.h))
            val expectedDepth = (ThemeTokens.nameScrimFraction * tile.h).roundToInt()
            if (abs(scrim.h - expectedDepth) > 1) {
                v += "[$name] scrim depth ${scrim.h}, expected $expectedDepth " +
                    "(nameScrimFraction × tile height ${tile.h})"
            }
            if (swap && abs(scrim.w - tile.h) > 1) {
                v += "[$name] scrim does not span the full tile height at $angle°: " +
                    "${scrim.w} vs ${tile.h}"
            }
        }

        return Pair(v, measured)
    }
}