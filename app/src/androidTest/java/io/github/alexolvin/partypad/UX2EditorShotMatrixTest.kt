package io.github.alexolvin.partypad

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * UX2 §3.7 UX2-E9: the editor screenshot matrix — 3 tile states (empty,
 * photo, bound photo+track) x 2 themes x 2 orientations per locale (the
 * locale axis is set by the driver per instrument run via `app_locale`; the
 * track-only state is covered by U2ScreenshotMatrixTest / U2-11).
 *
 * Every shot is paired with an accessibility-tree dump so the driver feeds
 * the PNG+XML pair through the §1.2 per-node contrast checker: E9 requires
 * the FULL set and contrast PASS on it.
 */
class UX2EditorShotMatrixTest {

    private val ctx = ApplicationProvider.getApplicationContext<TestApp>()
    private val instr get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun editorShotMatrix() {
        val out = File(ctx.filesDir, OUT_DIR)
        out.mkdirs()
        val shots = JSONArray()
        seedTiles()

        for (state in STATES) {
            val tile = tileAt(state.position)
            for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
                runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
                for (orient in listOf(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)) {
                    val scenario: ActivityScenario<EditorActivity> = ActivityScenario.launch(
                        Intent(ctx, EditorActivity::class.java)
                            .putExtra(EditorActivity.EXTRA_TILE_ID, tile.id),
                    )
                    scenario.onActivity { it.requestedOrientation = orient }
                    if (state.bound) awaitPeaks(tile.audioUri!!)
                    Thread.sleep(SETTLE_MS)
                    save(out, shots, "editor_%s_%s_%s".format(
                        state.stem, theme.tag, orientSuffix(orient)))
                    scenario.moveToState(Lifecycle.State.DESTROYED)
                    Thread.sleep(800)
                }
            }
        }

        File(ctx.filesDir, "$OUT_DIR.json").writeText(
            JSONObject().put("shots", shots).toString(2),
        )
    }

    // --- seed ----------------------------------------------------------------

    private class State(val stem: String, val position: Int, val bound: Boolean)

    private companion object {
        const val OUT_DIR = "ux2e9"
        const val SETTLE_MS = 1500L
        const val PEAKS_TIMEOUT_MS = 30000L
        const val PHOTO_PX = 96
        const val WAV_SECONDS = 30
        const val TONE_HZ = 220.0
        const val CLIP_MS = 10_000L
        val STATES = listOf(
            State("empty", 0, bound = false),
            State("photo", 1, bound = false),
            State("bound", 2, bound = true),
        )
    }

    /** tile0 empty, tile1 photo+name, tile2 bound (photo+name+track clip). */
    private fun seedTiles() {
        P2Setup.populate()
        val photo = File(ctx.filesDir, "photos/ux2-e9.jpg")
        photo.parentFile?.mkdirs()
        if (!photo.exists() || photo.length() == 0L) photo.outputStream().use {
            gradientBitmap(PHOTO_PX).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }
        val audio = File(ctx.filesDir, "audio/ux2-e9.wav")
        if (!audio.exists() || audio.length() == 0L) writeMetronomeWav(audio)
        val duration = durationMs(audio)
        P2Setup.setTile(0) { t -> t.copy(name = "", color = TileColor.GREY) }
        P2Setup.setTile(1) { t ->
            t.copy(name = "Nika", color = TileColor.PINK,
                photoPath = "photos/ux2-e9.jpg")
        }
        P2Setup.setTile(2) { t ->
            t.copy(
                name = "Nika",
                color = TileColor.BLUE,
                photoPath = "photos/ux2-e9.jpg",
                audioUri = Uri.fromFile(audio).toString(),
                audioDisplayName = "metro.wav",
                audioDurationMs = duration,
                startMs = 0L,
                endMs = CLIP_MS,
            )
        }
    }

    private fun tileAt(position: Int): io.github.alexolvin.partypad.domain.Tile =
        runBlocking { ctx.container.tileRepository.loadAll() }
            .first { it.position == position }

    /** 30 s mono metronome: a click each second over a 220 Hz tone. */
    private fun writeMetronomeWav(file: File) {
        file.parentFile?.mkdirs()
        val sr = 22050
        val frames = sr * WAV_SECONDS
        val samples = ShortArray(frames)
        var phase = 0.0
        for (i in 0 until frames) {
            val t = i.toDouble() / sr
            val within = t - t.toInt()
            val click = within < 0.02 && t > 0.05
            val amp = if (click) 0.9 else 0.25
            phase += 2.0 * Math.PI * TONE_HZ / sr
            samples[i] = (amp * Math.sin(phase) * 32767.0).toInt().toShort()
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

    // --- shots + semantic-tree dumps ----------------------------------------

    private fun orientSuffix(orient: Int): String =
        if (orient == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) "portrait" else "landscape"

    private fun save(out: File, shots: JSONArray, stem: String) {
        val bmp = instr.uiAutomation.takeScreenshot()
        FileOutputStream(File(out, stem + ".png")).use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bmp.recycle()
        val root = instr.uiAutomation.rootInActiveWindow
        checkNotNull(root) { "no active window for $stem" }
        val xml = StringBuilder("<hierarchy>")
        appendNode(root, xml)
        xml.append("</hierarchy>")
        FileOutputStream(File(out, stem + "_uidump.xml")).use {
            it.write(xml.toString().toByteArray())
        }
        root.recycle()
        shots.put(stem)
    }

    /** Serialize the accessibility tree to the <node text/content-desc/bounds>
     *  shape the driver's contrast checker parses (screen coordinates). */
    private fun appendNode(node: AccessibilityNodeInfo, sb: StringBuilder) {
        val b = android.graphics.Rect()
        node.getBoundsInScreen(b)
        sb.append("<node")
        node.text?.toString()?.let { sb.append(" text=\"").append(escape(it)).append('"') }
        node.contentDescription?.toString()?.let {
            sb.append(" content-desc=\"").append(escape(it)).append('"')
        }
        sb.append(" bounds=\"[").append(b.left).append(',').append(b.top)
            .append("][").append(b.right).append(',').append(b.bottom).append("]\"")
        sb.append("/>")
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { appendNode(it, sb) }
        }
    }

    private fun escape(s: String) = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun awaitPeaks(uri: String) {
        val deadline = SystemClock.elapsedRealtime() + PEAKS_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (ctx.container.waveformPeaksService.peaksForLoaded(uri) != null) return
            Thread.sleep(200)
        }
    }
}