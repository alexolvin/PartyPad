package io.github.alexolvin.partypad

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * U3 (TZ UX1, store graphics): the demo-grid screenshot set for one locale.
 * The driver sets the locale per instrument run via `app_locale`; the theme
 * axis is switched inside the test through DataStore (applied live, U1-1).
 *
 * Seeds the 10 demo tiles (fictional names, alternating border colours, generated
 * demo avatars as photos, generated metronome fixtures as tracks), plays one
 * tile so the progress arc is on screen, then captures per theme: the grid
 * (portrait, plus a NATIVE landscape render — the activity forced to landscape
 * and the grid reflowed onto the reference frame, content upright for the
 * viewer), the editor with the waveform and handles, and the settings screen.
 * Screenshots go through the instrumentation UiAutomation — the same
 * mechanism as U2ScreenshotMatrixTest — so no Compose test rule is involved
 * (the playing-tile pulse overlay never blocks an idler).
 */
class U3DemoGridTest {

    private val ctx = ApplicationProvider.getApplicationContext<TestApp>()
    private val instr get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun demoGridShots() {
        val out = File(ctx.filesDir, "u3")
        out.mkdirs()
        val shots = JSONArray()
        seedDemo()

        // Grid: tile at PLAYING_POS plays while both themes are captured.
        val playingTile = tileAt(PLAYING_POS)
        val main: ActivityScenario<MainActivity> =
            ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        // Engine transport calls are main-looper-only (the U2PreviewTest /
        // P6AnimationSyncTest convention): the machine mutates engine state on
        // the thread where uiTick samples the player.
        onMain { ctx.container.playbackEngine.onTileTap(playingTile) }
        Thread.sleep(PLAY_SETTLE_MS)
        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
            Thread.sleep(SETTLE_MS)
            save(shot(), "grid_${theme.tag}.png", shots)
        }
        // Owner 2026-12-06: the landscape shot is a native landscape render —
        // the activity is forced to landscape (the manifest follows the device,
        // fullSensor) and the grid reflows onto the reference frame (S rows x
        // L cols), so the tile content is upright for the viewer. The device
        // stays physically portrait, hence the content angle stays 0.
        main.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        Thread.sleep(SETTLE_MS)
        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
            Thread.sleep(SETTLE_MS)
            save(shot(), "grid_${theme.tag}_landscape.png", shots)
        }
        main.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        Thread.sleep(SETTLE_MS)

        // Settings (gear via accessibility action on the merged semantics node)
        // — captured BEFORE the editor loop. The device destroys backgrounded
        // activities (MainActivity went STOPPED -> DESTROYED 46 ms after
        // EditorActivity covered it — "don't keep activities"), so once the
        // editor covers MainActivity it can no longer be resumed for these shots.
        clickSettings()
        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
            Thread.sleep(SETTLE_MS)
            save(shot(), "settings_${theme.tag}.png", shots)
        }
        main.moveToState(Lifecycle.State.DESTROYED)
        Thread.sleep(800)

        // Editor: waveform + handles, per theme — runs last because launching
        // EditorActivity covers (and the device then destroys) MainActivity,
        // which is no longer needed once the settings shots are on disk.
        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
            val editor: ActivityScenario<EditorActivity> = ActivityScenario.launch(
                Intent(ctx, EditorActivity::class.java)
                    .putExtra(EditorActivity.EXTRA_TILE_ID, playingTile.id),
            )
            awaitPeaks(playingTile.audioUri!!)
            Thread.sleep(SETTLE_MS)
            save(shot(), "editor_${theme.tag}.png", shots)
            editor.moveToState(Lifecycle.State.DESTROYED)
            Thread.sleep(800)
        }

        File(ctx.filesDir, "u3.json").writeText(
            JSONObject().put("shots", shots).toString(2),
        )
    }

    // --- demo seed -----------------------------------------------------------

    /** Fill tiles 0..9 with names, border colours, avatar photos and tracks. */
    private fun seedDemo() {
        P2Setup.populate()
        val photoDir = File(ctx.filesDir, "photos").apply { mkdirs() }
        val audioDir = File(ctx.filesDir, "audio").apply { mkdirs() }
        for (i in 0 until DEMO_COUNT) {
            val avatarName = "avatar-%02d.png".format(i + 1)
            val photo = File(photoDir, avatarName)
            if (!photo.exists() || photo.length() == 0L) {
                // The avatars live in the debug VARIANT's assets (src/debug/
                // assets): the e2e suite installs debug builds, and the
                // release APK stays free of the demo content. The app context
                // sees them exactly like the fixtures (one asset mechanism).
                ctx.assets.open("demo/avatars/$avatarName").use { i ->
                    photo.outputStream().use { o -> i.copyTo(o) }
                }
            }
            val audioName = AUDIO_FIXTURES[i]
            val audio = File(audioDir, audioName)
            if (!audio.exists() || audio.length() == 0L) {
                ctx.assets.open("fixtures/$audioName").use { i ->
                    audio.outputStream().use { o -> i.copyTo(o) }
                }
            }
            val duration = durationMs(audio)
            P2Setup.setTile(i) { t ->
                t.copy(
                    name = NAMES[i],
                    color = if (i % 2 == 0) TileColor.BLUE else TileColor.PINK,
                    photoPath = "photos/$avatarName",
                    audioUri = Uri.fromFile(audio).toString(),
                    audioDisplayName = audioName,
                    audioDurationMs = duration,
                    startMs = null,
                    endMs = null,
                )
            }
        }
    }

    /**
     * Runs [block] on the main looper and waits for it. The engine's transport
     * calls must run on the main thread (same helper shape as U2PreviewTest);
     * the timeout keeps a wedged main thread a loud failure instead of a hang.
     */
    private fun onMain(block: () -> Unit) {
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        check(latch.await(ON_MAIN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            "main-thread call timed out"
        }
    }

    private fun tileAt(position: Int): Tile =
        runBlocking { ctx.container.tileRepository.loadAll() }
            .first { it.position == position }

    private fun durationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } finally {
            retriever.release()
        }
    }

    // --- shots ---------------------------------------------------------------

    private fun shot(): Bitmap = instr.uiAutomation.takeScreenshot()

    private fun save(bmp: Bitmap, name: String, shots: JSONArray) {
        FileOutputStream(File(File(ctx.filesDir, "u3"), name)).use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bmp.recycle()
        shots.put(name)
    }

    private fun awaitPeaks(uri: String) {
        val deadline = SystemClock.elapsedRealtime() + PEAKS_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (ctx.container.waveformPeaksService.peaksForLoaded(uri) != null) return
            Thread.sleep(200)
        }
    }

    /**
     * Open settings: click the gear through its accessibility node. The
     * contentDescription sits on the gear's Icon, which is not itself the
     * clickable node — the clickable Box wrapping it is — so the click goes to
     * the clickable node whose subtree carries the description.
     */
    private fun clickSettings() {
        val desc = ctx.getString(R.string.settings_title)
        val deadline = SystemClock.elapsedRealtime() + SETTINGS_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (clickGear(instr.uiAutomation.rootInActiveWindow, desc)) return
            Thread.sleep(200)
        }
        throw AssertionError("settings gear (desc=$desc) not found in the active window")
    }

    /**
     * Click the first clickable node whose subtree carries [desc] and accepts
     * ACTION_CLICK, recursing otherwise. Returns true once a click is sent.
     */
    private fun clickGear(node: AccessibilityNodeInfo?, desc: String): Boolean {
        if (node == null) return false
        if (node.isClickable && subtreeHasDesc(node, desc) &&
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        ) {
            return true
        }
        for (i in 0 until node.childCount) {
            if (clickGear(node.getChild(i), desc)) return true
        }
        return false
    }

    private fun subtreeHasDesc(node: AccessibilityNodeInfo?, desc: String): Boolean {
        if (node == null) return false
        if (node.contentDescription?.toString() == desc) return true
        for (i in 0 until node.childCount) {
            if (subtreeHasDesc(node.getChild(i), desc)) return true
        }
        return false
    }

    companion object {
        private const val DEMO_COUNT = 10
        private const val PLAYING_POS = 2
        private const val PLAY_SETTLE_MS = 3500L
        private const val SETTLE_MS = 1500L
        private const val PEAKS_TIMEOUT_MS = 30000L
        private const val SETTINGS_TIMEOUT_MS = 10000L
        private const val ON_MAIN_TIMEOUT_MS = 2000L

        // Fictional names — no real people, locale-neutral data (U3-2).
        private val NAMES = listOf(
            "Aria", "Milo", "Nika", "Omar", "Vera",
            "Kai", "Luna", "Rex", "Iris", "Zoya",
        )

        // The ten generated metronome fixtures shipped in app assets (U3-2).
        private val AUDIO_FIXTURES = listOf(
            "metro_44k16.flac", "metro_96k24.flac", "metro.wav",
            "metro.m4a", "metro.ogg", "metro.opus",
            "metro_cbr.mp3", "metro_vbr.mp3",
            "metro_44k16_noseek.flac", "metro_96k24_300s.flac",
        )
    }
}