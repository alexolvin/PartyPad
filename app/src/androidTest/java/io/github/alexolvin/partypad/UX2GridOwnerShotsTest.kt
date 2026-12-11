package io.github.alexolvin.partypad

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.domain.PlaybackState
import io.github.alexolvin.partypad.domain.TileColor
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * UX2 §4.4: the owner-facing grid shots — both themes, PORTRAIT, one tile
 * in PLAYING (colour glow + Stop button, DS1 §1.6) and one held in the
 * pressed state («утапливается») in the SAME frame, so the owner sees the 3D
 * effect working next to a playing tile.
 *
 * The app is portrait-locked (UX4 §1.1; the owner's 2026-12-08 amendment
 * removed the U3.5 landscape reflow), so the grid is captured in its natural
 * portrait orientation. Forcing a landscape window squeezed the fixed 5x2
 * grid into degenerate ~11:1 flat strips in which no visual state is visible.
 *
 * While a clip is active the grid recomposes every [uiTickMs], so compose-test
 * actions (which synchronize on idle) would hang: every interaction here is a
 * raw [MotionEvent] through UiAutomation at coordinates taken from the
 * semantics bounds BEFORE playback starts. The pressed state is a real
 * pointer-down; the screenshot is taken while the pointer is still down.
 *
 * Locale is set by the driver (`app_locale`) before the run.
 */
@RunWith(AndroidJUnit4::class)
class UX2GridOwnerShotsTest {

    // An empty compose rule: the test launches the activity itself (and the
    // theme switch recreates it), and an AndroidComposeTestRule stays bound to
    // the destroyed view of the recreated activity — its root registry then
    // sees no nodes at all (the GRID-OWNER tile_0 failure).
    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<TestApp>()
    private val instr get() = InstrumentationRegistry.getInstrumentation()

    /** The live activity instance; re-captured after the theme-switch recreate. */
    private lateinit var activity: MainActivity

    @Test
    fun ownerGridShots() {
        seedTiles()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            scenario.onActivity { activity = it }
            // No orientation forcing: the app is portrait-locked (UX4 §1.1),
            // so the activity launches portrait and the fixed 5x2 grid gets
            // near-square tiles. (A landscape window degenerated them.)
            awaitGridTiles()
            warmScreenshot()
            ownerShots()
        } finally {
            scenario.close()
        }
    }

    private fun ownerShots() {
        val out = File(ctx.filesDir, OUT_DIR)
        out.mkdirs()
        val shots = JSONArray()
        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
            Thread.sleep(SETTLE_MS)
            // Coordinates while the tree is still idle (no clip active).
            val play = centerOf(TAG_PLAY)
            val pressed = centerOf(TAG_PRESSED)
            tap(play)
            val playing = runBlocking {
                withTimeoutOrNull(PLAY_TIMEOUT_MS) {
                    ctx.container.playbackEngine.uiState.first {
                        it.state == PlaybackState.PLAYING
                    }
                }
            }
            checkNotNull(playing) { "tile 0 did not reach PLAYING" }
            Thread.sleep(SETTLE_MS)
            // Hold tile 2 down: the pressed scale/elevation is live until the
            // gesture is released. The capture stays inside the hold; the PNG
            // encode waits until after the release.
            inject(MotionEvent.ACTION_DOWN, pressed)
            val holdStart = SystemClock.uptimeMillis()
            Thread.sleep(PRESS_MS)
            val name = "grid_%s_portrait".format(theme.tag)
            val bmp: Bitmap = instr.uiAutomation.takeScreenshot()
            val captureMs = SystemClock.uptimeMillis() - holdStart
            // Release without a click. tile_2 has no audioUri, so a plain UP
            // is a click and MainActivity.onTileTap opens the editor over the
            // grid (the 2026-12-10 ownerGridShots failure — the hold itself
            // was never the problem). Try the terminators that fire neither
            // onClick nor onLongClick — a drag-cancel MOVE past the touch
            // slop, then ACTION_CANCEL — but Android 13 silently drops
            // injected continuation events (the MOVE never reached
            // InputDispatcher), so the UP is the fallback and the editor is
            // closed via BACK if it still opens. The screenshot is already
            // taken, so the pressed frame is safe either way.
            val cancelled = Pair(pressed.first + CANCEL_DX, pressed.second)
            val moveOk = inject(MotionEvent.ACTION_MOVE, cancelled)
            val holdMs = SystemClock.uptimeMillis() - holdStart
            val cancelOk = inject(MotionEvent.ACTION_CANCEL, cancelled)
            val upOk = inject(MotionEvent.ACTION_UP, cancelled)
            android.util.Log.i(
                "PPDBG",
                "gridowner [$name] holdMs=$holdMs captureMs=$captureMs " +
                    "moveOk=$moveOk cancelOk=$cancelOk upOk=$upOk",
            )
            FileOutputStream(File(out, name + ".png")).use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bmp.recycle()
            // The UP fallback opens the editor on the audio-less tile_2; close
            // it before the grid queries of the next theme.
            Thread.sleep(RELEASE_SETTLE_MS)
            if (editorVisible()) {
                android.util.Log.w(
                    "PPDBG", "gridowner [$name] editor opened on release — closing via BACK",
                )
                instr.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK")
                Thread.sleep(BACK_SETTLE_MS)
                check(!editorVisible()) { "editor stayed open after BACK [$name]" }
            }
            Thread.sleep(SETTLE_MS)
            tap(play)  // stop playback for the next theme
            runBlocking {
                withTimeoutOrNull(PLAY_TIMEOUT_MS) {
                    ctx.container.playbackEngine.uiState.first {
                        it.state == PlaybackState.IDLE
                    }
                }
            }
            shots.put(name)
        }
        File(ctx.filesDir, "$OUT_DIR.json").writeText(
            JSONObject().put("shots", shots).toString(2),
        )
    }

    // --- raw pointer injection ----------------------------------------------

    /** Screen coordinates of a tile's centre: content-view offset + semantics
     *  bounds (the compose tree root is `android.R.id.content`). The node is
     *  polled: after a theme switch the activity recreates and the compose
     *  root re-registers, so a single read misses the tile (the GRID-OWNER
     *  tile_0 failure). */
    private fun centerOf(tag: String): Pair<Float, Float> {
        // 30 s, not 10: on the owner's S20+ a theme switch recreates the
        // activity while the device is still loaded from the suite run, and
        // the compose root re-registers late (2026-12-10 tile_1 failure).
        val deadline = System.currentTimeMillis() + 30_000
        var lastLog = 0L
        while (true) {
            val b = try {
                rule.onNodeWithTag(tag, useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
            } catch (e: AssertionError) {
                if (System.currentTimeMillis() >= deadline) {
                    android.util.Log.w("PPDBG", "gridowner [$tag] TIMEOUT: ${rootDump()}")
                    throw e
                }
                // The editor on top unregisters the grid's compose root, so
                // the tile will never appear — fail fast instead of hiding the
                // regression behind the 30 s poll (UX2-GRID-OWNER). The editor
                // gets here via a click on release (the audio-less tile opens
                // it) or a long-press; either way the hold is not recoverable.
                if (editorVisible()) {
                    throw AssertionError(
                        "EDITOR_OPEN: [$tag] — the editor covers the grid; the " +
                            "pressed tile's release was read as a click. ${rootDump()}",
                        e,
                    )
                }
                if (System.currentTimeMillis() - lastLog > 3000) {
                    lastLog = System.currentTimeMillis()
                    android.util.Log.w("PPDBG", "gridowner [$tag] waiting: ${rootDump()}")
                }
                null
            }
            if (b != null) {
                val loc = IntArray(2)
                activity.findViewById<View>(android.R.id.content).getLocationOnScreen(loc)
                return Pair(loc[0] + (b.left + b.right) / 2f, loc[1] + (b.top + b.bottom) / 2f)
            }
            Thread.sleep(150)
        }
    }

    /** The semantics state for a centerOf timeout: node count, tags, activity. */
    private fun rootDump(): String = runCatching {
        val all = rule.onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher("all") { true },
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        val tags = all.mapNotNull {
            it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)
        }
        val act = runCatching {
            "act=${System.identityHashCode(activity)} destroyed=${activity.isDestroyed} " +
                "finishing=${activity.isFinishing}"
        }.getOrElse { "act-err: $it" }
        "nodes=${all.size} tags=${tags.take(20)} $act"
    }.getOrElse { "rootDump failed: $it" }

    /** True when the editor is the visible compose tree (its root tag). */
    private fun editorVisible(): Boolean = runCatching {
        rule.onAllNodesWithTag("editor_title", useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
    }.getOrDefault(false)

    /** Absorbs the one-time EGL/Gralloc init of the screenshot pipeline
     *  (~400 ms on the S20+) so the in-hold capture stays far below the
     *  long-press timeout. The cost is logged, not swallowed: a failed or
     *  slow warm-up directly predicts a too-long hold. */
    private fun warmScreenshot() {
        val started = SystemClock.uptimeMillis()
        try {
            instr.uiAutomation.takeScreenshot().recycle()
            android.util.Log.i(
                "PPDBG", "gridowner warmScreenshot=${SystemClock.uptimeMillis() - started}ms",
            )
        } catch (e: Exception) {
            android.util.Log.w("PPDBG", "gridowner warmScreenshot FAILED: $e")
        }
    }

    /** Waits until the grid has read the DB (tile nodes are in the tree). */
    private fun awaitGridTiles() {
        val deadline = SystemClock.elapsedRealtime() + 30_000
        while (true) {
            val nodes = rule.onAllNodesWithTag(TAG_PLAY, useUnmergedTree = true)
                .fetchSemanticsNodes()
            if (nodes.isNotEmpty()) return
            check(SystemClock.elapsedRealtime() < deadline) {
                "grid tile $TAG_PLAY never appeared after launch"
            }
            Thread.sleep(150)
        }
    }

    /** Injects a motion event; the return is logged because Android 13
     *  silently drops some injected continuation events (ACTION_MOVE). */
    private fun inject(action: Int, at: Pair<Float, Float>): Boolean {
        val ev = MotionEvent.obtain(
            0L, SystemClock.uptimeMillis(), action, at.first, at.second, 0,
        )
        try {
            return instr.uiAutomation.injectInputEvent(ev, true)
        } finally {
            ev.recycle()
        }
    }

    private fun tap(at: Pair<Float, Float>) {
        inject(MotionEvent.ACTION_DOWN, at)
        Thread.sleep(TAP_MS)
        inject(MotionEvent.ACTION_UP, at)
        Thread.sleep(TAP_MS)
    }

    // --- seed ----------------------------------------------------------------

    private fun seedTiles() {
        P2Setup.populate()
        val photo = File(ctx.filesDir, "photos/ux2-grid.jpg")
        photo.parentFile?.mkdirs()
        if (!photo.exists() || photo.length() == 0L) photo.outputStream().use {
            gradientBitmap(PHOTO_PX).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }
        val audio = File(ctx.filesDir, "audio/ux2-grid.wav")
        if (!audio.exists() || audio.length() == 0L) writeToneWav(audio)
        P2Setup.setTile(0) { t ->
            t.copy(
                name = "Nika",
                color = TileColor.BLUE,
                audioUri = Uri.fromFile(audio).toString(),
                audioDisplayName = "metro.wav",
                audioDurationMs = TONE_MS,
                startMs = 0L,
                endMs = CLIP_MS,
            )
        }
        P2Setup.setTile(1) { t ->
            t.copy(name = "Foto", color = TileColor.PINK,
                photoPath = "photos/ux2-grid.jpg")
        }
    }

    /** 20 s mono 220 Hz tone — a real signal the engine can play and fade. */
    private fun writeToneWav(file: File) {
        file.parentFile?.mkdirs()
        val sr = 22050
        val frames = sr * TONE_SECONDS
        val samples = ShortArray(frames)
        var phase = 0.0
        for (i in 0 until frames) {
            phase += 2.0 * Math.PI * TONE_HZ / sr
            samples[i] = (0.5 * Math.sin(phase) * 32767.0).toInt().toShort()
        }
        file.outputStream().use { os ->
            fun le32(v: Int) = os.write(byteArrayOf(
                (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
                ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte(),
            ))
            fun le16(v: Int) = os.write(byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte()))
            val dataBytes = frames * 2
            os.write("RIFF".toByteArray())
            le32(36 + dataBytes)
            os.write("WAVE".toByteArray())
            os.write("fmt ".toByteArray())
            le32(16); le16(1); le16(1); le32(sr); le32(sr * 2); le16(2); le16(16)
            os.write("data".toByteArray())
            le32(dataBytes)
            for (s in samples) le16(s.toInt() and 0xFFFF)
        }
    }

    private fun gradientBitmap(px: Int): Bitmap =
        Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { bmp ->
            val canvas = Canvas(bmp)
            val paint = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, px.toFloat(), px.toFloat(),
                    Color.parseColor("#4FC3F7"), Color.parseColor("#F48FB1"),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, px.toFloat(), px.toFloat(), paint)
        }

    private companion object {
        const val OUT_DIR = "ux2grid"
        const val SETTLE_MS = 1200L
        const val TAP_MS = 60L
        // The press animates to 0.96 in tilePressAnimMs=120, so 150 ms still
        // captures a fully pressed tile. The hold also covers takeScreenshot()
        // (~60-150 ms warm on the S20+), keeping the total well under the
        // 500 ms long-press timeout. The release click is handled by the
        // drag-cancel/CANCEL/BACK recovery below — the 2026-12-10
        // ownerGridShots failure was a plain UP on the audio-less tile_2 being
        // read as a click, not a long-press timeout.
        const val PRESS_MS = 150L
        // Horizontal offset for the drag-cancel MOVE: past the ~8 dp touch
        // slop, so a device that accepts the injected MOVE turns the release
        // into a drag (no onClick/onLongClick). Harmless if the MOVE is dropped.
        const val CANCEL_DX = 120f
        // Settle after the gesture release before checking for the editor the
        // UP fallback may have opened on the audio-less tile_2.
        const val RELEASE_SETTLE_MS = 500L
        const val BACK_SETTLE_MS = 800L
        const val PLAY_TIMEOUT_MS = 15000L
        const val PHOTO_PX = 96
        const val TONE_SECONDS = 20
        const val TONE_HZ = 220.0
        const val TONE_MS = 20_000L
        const val CLIP_MS = 15_000L
        // Tile tags are 1-based (TileView renders tile_<position>, position 1..N).
        const val TAG_PLAY = "tile_1"
        const val TAG_PRESSED = "tile_2"
    }
}