package io.github.alexolvin.partypad

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.WindowInsets
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.debug.DebugWaveformProbe
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.WaveformGeometry
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * T-UX5-3a (WP4 §3a) + §4: the waveform opens at the auto-scale window —
 * [WaveformGeometry.autoWindowMs] = 2 × the clip segment, here a seed clip of
 * a quarter of the track, so the visible window is ~50 % of the track length
 * and fills the canvas width ([DebugWaveformProbe] reads the live scale and
 * scroll) — the overview strip re-centres the window on a tap, the «Начало»/
 * «Конец» groups keep their nudge buttons and each press shifts its own
 * boundary by [Tunables.waveformSnapMs] with the window staying on the track,
 * and the editor title sits below the status-bar inset (§4). The waveform
 * screenshot is dumped to `files/wp4/` for review/WP4/.
 */
@RunWith(AndroidJUnit4::class)
class Ux5WaveAutoScaleTest {

    @get:Rule
    val rule: AndroidComposeTestRule<ActivityScenarioRule<EditorActivity>, EditorActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<EditorActivity>(
                Intent(ApplicationProvider.getApplicationContext(), EditorActivity::class.java)
                    .putExtra(EditorActivity.EXTRA_TILE_ID, TILE_ID),
            ),
        ) { r ->
            var captured: EditorActivity? = null
            r.scenario.onActivity { captured = it }
            checkNotNull(captured) { "EditorActivity not set" }
        }

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()
    private val diag = JSONObject()

    @Test
    fun autoWindowFillsWidthOverviewRecentersAndNudgeGroupsHold() {
        val uri = Uri.fromFile(File(ctx.filesDir, "audio/$ASSET")).toString()
        awaitPeaks(uri)
        val canvas = rule.onNodeWithTag("waveform_canvas")
        canvas.performScrollTo()
        rule.waitForIdle()
        val pxPerMs = awaitStablePxPerMs()
        val widthPx = canvas.fetchSemanticsNode().boundsInRoot.width.toFloat()
        // The probe's scale is per DIP (the canvas pairs it with widthDp), so
        // the window in ms is widthPx / (density × pxPerMs).
        val density = rule.activity.resources.displayMetrics.density
        val windowMs = widthPx / (density * pxPerMs)
        val wantWindow =
            WaveformGeometry.autoWindowMs(SEGMENT_MS, DURATION_MS)
        val seeded = runBlocking {
            ctx.container.tileRepository.loadAll().first { it.id == TILE_ID }
        }
        // Diag BEFORE the assertions: a failed window check still leaves the
        // measured scale, canvas width, seeded boundaries and decoded duration
        // on the device.
        diag.put("window_ms", windowMs).put("want_window_ms", wantWindow)
            .put("px_per_ms", pxPerMs).put("width_px", widthPx.toDouble())
            .put("seed_start", seeded.startMs ?: -1).put("seed_end", seeded.endMs ?: -1)
            .put("seed_dur", seeded.audioDurationMs ?: -1)
            .put("peak_bins", ctx.container.waveformPeaksService
                .peaksForLoaded(uri)?.binCount ?: -1)
        File(ctx.filesDir, "ux5_wave_diag.json").writeText(diag.toString(2))
        // §3a.1: the window is the auto-scale length (2 × the clip = half the
        // track here) and spans the whole canvas width.
        assertTrue(
            "auto window $windowMs ms deviates from ${wantWindow}ms by more than the tolerance",
            abs(windowMs - wantWindow) <= Tunables.waveformAutoWindowTolMs,
        )
        assertTrue(
            "auto window is not ~50 % of the track: $windowMs / $DURATION_MS",
            abs(windowMs / DURATION_MS - 0.5f) < 0.05f,
        )
        dumpShot("wave_auto_window.png")

        // §3a.2: a tap on the overview strip re-centres the window on the tap
        // point (0.5 of the track here, inside the clamp range).
        val overview = rule.onNodeWithTag("waveform_overview", useUnmergedTree = true)
        overview.performScrollTo()
        rule.waitForIdle()
        overview.performTouchInput {
            down(Offset(width / 2f, height / 2f))
            up()
        }
        val centred = awaitCentred(0.5f, windowMs)
        diag.put("scroll_after_overview_tap", centred)
        dumpShot("wave_overview_tap.png")

        // §3a.3/§3a.4: the groups and their buttons stay, and a press shifts
        // its own boundary by the snap step with the window on the track.
        rule.onNodeWithTag("waveform_group_start", useUnmergedTree = true)
            .performScrollTo()
        rule.waitForIdle()
        assertTrue(
            "«Конец» group missing",
            rule.onAllNodesWithTag("waveform_group_end", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
        val plus = rule.onNodeWithTag("btn_nudge_start_plus", useUnmergedTree = true)
        plus.performScrollTo()
        rule.waitForIdle()
        plus.performClick()
        rule.waitForIdle()
        val tile = runBlocking { ctx.container.tileRepository.loadAll().first { it.id == TILE_ID } }
        diag.put("start_after_nudge", tile.startMs?.toDouble())
        assertEquals(
            "«Начало +» must shift the start boundary by the snap step",
            SEGMENT_START_MS + Tunables.waveformSnapMs,
            tile.startMs,
        )
        val scroll = DebugWaveformProbe.scrollMs
        assertTrue(
            "window left the track after the nudge: scroll=$scroll",
            scroll >= 0.0 && scroll <= DURATION_MS - windowMs + Tunables.waveformAutoWindowTolMs,
        )

        // §4: the title block starts at the status-bar inset (the tag sits
        // outside the 8 dp pad, which pushes the glyphs further down), so the
        // text can no longer be clipped under the status bar.
        @Suppress("DEPRECATION")
        val statusBarPx = rule.activity.window.decorView.rootWindowInsets
            ?.getInsets(WindowInsets.Type.statusBars())?.top ?: 0
        val titleTop = rule.onNodeWithTag("editor_title", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.top
        val padPx = ThemeTokens.editorTitleTopPadDp.value * density
        diag.put("title_top", titleTop.toFloat()).put("status_bar_px", statusBarPx.toFloat())
            .put("title_pad_px", padPx)
        assertTrue(
            "editor title top $titleTop is not the status-bar inset ($statusBarPx)",
            abs(titleTop - statusBarPx) <= 2f,
        )
        assertTrue(
            "title glyphs ($titleTop + $padPx) are not below the status bar ($statusBarPx)",
            titleTop + padPx >= statusBarPx,
        )
        File(ctx.filesDir, "ux5_wave_result.json").writeText(diag.toString(2))
    }

    /** Waits until the probe reports a stable scale (the window animation ended). */
    private fun awaitStablePxPerMs(): Double {
        val deadline = SystemClock.elapsedRealtime() + PEAKS_TIMEOUT_MS
        var last = -1.0
        while (SystemClock.elapsedRealtime() < deadline) {
            rule.waitForIdle()
            val now = DebugWaveformProbe.pxPerMs
            if (now > 0.0 && abs(now - last) < 1e-6) return now
            last = now
            Thread.sleep(150)
        }
        throw AssertionError("waveform scale never stabilised: pxPerMs=${DebugWaveformProbe.pxPerMs}")
    }

    /** Waits until the probe scroll centres the window on [fraction] of the track. */
    private fun awaitCentred(fraction: Float, windowMs: Double): Double {
        val want = fraction * DURATION_MS - windowMs / 2.0
        val deadline = SystemClock.elapsedRealtime() + 5000
        while (SystemClock.elapsedRealtime() < deadline) {
            rule.waitForIdle()
            val scroll = DebugWaveformProbe.scrollMs
            if (abs(scroll - want) <= Tunables.waveformAutoWindowTolMs) return scroll
            Thread.sleep(150)
        }
        throw AssertionError(
            "window never centred on $fraction: scroll=${DebugWaveformProbe.scrollMs}, want=$want",
        )
    }

    private fun awaitPeaks(uri: String) {
        val deadline = SystemClock.elapsedRealtime() + PEAKS_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            rule.waitForIdle()
            if (ctx.container.waveformPeaksService.peaksForLoaded(uri) != null) return
            Thread.sleep(200)
        }
        throw AssertionError("waveform peaks never loaded for $uri")
    }

    private fun dumpShot(name: String) {
        val shot = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .uiAutomation.takeScreenshot()
        val dir = File(ctx.filesDir, "wp4").apply { mkdirs() }
        File(dir, name).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    companion object {
        const val TILE_ID = "ux5-wave-tile"
        const val ASSET = "ladder_test.wav"
        const val DURATION_MS = 10000L
        // A quarter-of-the-track clip: the auto window (2 × the segment) is then
        // half the track (§3a.1), and the centred window never clamps.
        const val SEGMENT_START_MS = 2500L
        const val SEGMENT_MS = 2500L
        const val PEAKS_TIMEOUT_MS = 30000L

        @BeforeClass
        @JvmStatic
        fun seedTile() {
            val ctx = ApplicationProvider.getApplicationContext<TestApp>()
            val file = File(ctx.filesDir, "audio/$ASSET")
            if (!file.exists() || file.length() == 0L) {
                file.parentFile?.mkdirs()
                ctx.assets.open(ASSET).use { i ->
                    file.outputStream().use { o -> i.copyTo(o) }
                }
            }
            val tile = Tile(
                id = TILE_ID,
                position = 41,
                name = "UX5W",
                audioUri = Uri.fromFile(file).toString(),
                audioDisplayName = ASSET,
                audioDurationMs = DURATION_MS,
                startMs = SEGMENT_START_MS,
                endMs = SEGMENT_START_MS + SEGMENT_MS,
            )
            runBlocking { ctx.container.tileRepository.upsertAll(listOf(tile)) }
        }
    }
}