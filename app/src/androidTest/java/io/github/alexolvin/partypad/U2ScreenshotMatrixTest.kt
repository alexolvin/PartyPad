package io.github.alexolvin.partypad

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * U2-11 (TZ addendum UX1): the editor screenshot matrix — 2 themes x 2
 * orientations (the locale axis is set by the driver per instrument run via
 * `app_locale`). Each shot is taken through the instrumentation UiAutomation
 * (the same mechanism as ThemeModeSwitchTest) with the waveform fully loaded,
 * so the PNGs show the real envelope in every theme/orientation combination.
 */
class U2ScreenshotMatrixTest {

    private val ctx = ApplicationProvider.getApplicationContext<TestApp>()

    @Test
    fun editorMatrix() {
        val uri = assetUri()
        val out = File(ctx.filesDir, "u2_11")
        out.mkdirs()
        val shots = JSONArray()
        for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
            for (orient in listOf(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)) {
                val scenario: ActivityScenario<EditorActivity> = ActivityScenario.launch(
                    Intent(ctx, EditorActivity::class.java)
                        .putExtra(EditorActivity.EXTRA_TILE_ID, TILE_ID),
                )
                scenario.onActivity { it.requestedOrientation = orient }
                awaitPeaks(uri)
                Thread.sleep(SETTLE_MS)
                val bmp: Bitmap =
                    InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                val name = "%s_%s.png".format(theme.tag, orientSuffix(orient))
                FileOutputStream(File(out, name)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                shots.put(name)
                scenario.moveToState(Lifecycle.State.DESTROYED)
                Thread.sleep(800)
            }
        }
        File(ctx.filesDir, "u2_11.json").writeText(
            JSONObject().put("shots", shots).toString(2),
        )
    }

    private fun orientSuffix(orient: Int): String =
        if (orient == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) "portrait" else "landscape"

    private fun assetUri(): String {
        val dest = File(ctx.filesDir, "audio/$ASSET")
        dest.parentFile?.mkdirs()
        if (!dest.exists() || dest.length() == 0L) {
            ctx.assets.open("fixtures/$ASSET").use { i ->
                dest.outputStream().use { o -> i.copyTo(o) }
            }
        }
        val tile = Tile(
            id = TILE_ID,
            position = 28,
            name = "U2-11",
            audioUri = Uri.fromFile(dest).toString(),
            audioDisplayName = ASSET,
            audioDurationMs = DURATION_MS,
        )
        runBlocking { ctx.container.tileRepository.upsertAll(listOf(tile)) }
        return Uri.fromFile(dest).toString()
    }

    private fun awaitPeaks(uri: String) {
        val deadline = SystemClock.elapsedRealtime() + PEAKS_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (ctx.container.waveformPeaksService.peaksForLoaded(uri) != null) return
            Thread.sleep(200)
        }
    }

    companion object {
        private const val TILE_ID = "u2-11-tile"
        private const val ASSET = "metro_44k16.flac"
        private const val DURATION_MS = 120000L
        private const val PEAKS_TIMEOUT_MS = 30000L
        private const val SETTLE_MS = 1500L
    }
}