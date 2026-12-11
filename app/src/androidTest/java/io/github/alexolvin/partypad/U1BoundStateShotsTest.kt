package io.github.alexolvin.partypad

import android.content.Intent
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
 * UX2 §1.2: the bound-tile state shots the U1-2 contrast matrix missed.
 *
 * The U1-2 matrix only ever captured the editor of a FRESH install ("No
 * track"): the bound-track row (and the waveform block around it) never
 * entered the semantic tree, so the contrast checker never saw the node the
 * owner reported (black-on-black, 1.1:1). This test seeds one bound tile
 * (name + photo + track with a real duration) and captures, per theme, the
 * grid and the editor in that state — screenshot AND ui_dump — from inside
 * the instrumentation process (the TestAppContainer DB is in-memory, so the
 * shots must be taken here, like U3DemoGridTest; the driver pulls the files).
 *
 * Locale comes from the driver's `app_locale` before the run; the theme axis
 * is switched in-test through DataStore (applied live, U1-1).
 */
class U1BoundStateShotsTest {

    private val ctx = ApplicationProvider.getApplicationContext<TestApp>()
    private val instr get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun boundStateShots() {
        val out = File(ctx.filesDir, "u1bound")
        out.mkdirs()
        val shots = JSONArray()
        seedBoundTile()

        val tile = tileAt(0)
        val main: ActivityScenario<MainActivity> =
            ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
            Thread.sleep(SETTLE_MS)
            save("grid_bound_${theme.tag}", shots)
        }
        main.moveToState(Lifecycle.State.DESTROYED)
        Thread.sleep(800)

        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
            val editor: ActivityScenario<EditorActivity> = ActivityScenario.launch(
                Intent(ctx, EditorActivity::class.java)
                    .putExtra(EditorActivity.EXTRA_TILE_ID, tile.id),
            )
            awaitPeaks(tile.audioUri!!)
            Thread.sleep(SETTLE_MS)
            scrollEditorToBottom()
            Thread.sleep(SETTLE_MS)
            save("editor_bound_${theme.tag}", shots)
            editor.moveToState(Lifecycle.State.DESTROYED)
            Thread.sleep(800)
        }

        File(ctx.filesDir, "u1bound.json").writeText(
            JSONObject().put("shots", shots).toString(2),
        )
    }

    // --- seed ----------------------------------------------------------------

    /** Tile 0: name, border colour, photo and a generated metronome track. */
    private fun seedBoundTile() {
        P2Setup.populate()
        val photo = File(ctx.filesDir, "photos/u1-bound.jpg")
        photo.parentFile?.mkdirs()
        if (!photo.exists() || photo.length() == 0L) photo.outputStream().use {
            gradientBitmap(PHOTO_PX).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }
        val audio = File(ctx.filesDir, "audio/u1-bound.wav")
        if (!audio.exists() || audio.length() == 0L) writeMetronomeWav(audio)
        P2Setup.setTile(0) { t ->
            t.copy(
                name = "Nika",
                color = TileColor.BLUE,
                photoPath = "photos/u1-bound.jpg",
                audioUri = Uri.fromFile(audio).toString(),
                audioDisplayName = "metro.wav",
                audioDurationMs = durationMs(audio),
                startMs = 0L,
                endMs = CLIP_MS,
            )
        }
    }

    private fun tileAt(position: Int): io.github.alexolvin.partypad.domain.Tile =
        runBlocking { ctx.container.tileRepository.loadAll() }
            .first { it.position == position }

    /** 60 s mono metronome: a click each second over a 220 Hz tone (waveform
     *  content for the editor shots; the decoder needs a real signal). */
    private fun writeMetronomeWav(file: File) {
        file.parentFile?.mkdirs()
        val sr = 22050
        val frames = sr * WAV_SECONDS
        val samples = ShortArray(frames)
        var phase = 0.0
        for (i in 0 until frames) {
            val t = i.toDouble() / sr
            val second = t.toInt()
            val within = t - second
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

    private fun save(stem: String, shots: JSONArray) {
        val bmp = instr.uiAutomation.takeScreenshot()
        FileOutputStream(File(out(), stem + ".png")).use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bmp.recycle()
        val root = instr.uiAutomation.rootInActiveWindow
        checkNotNull(root) { "no active window for $stem" }
        val xml = StringBuilder("<hierarchy>")
        appendNode(root, xml)
        xml.append("</hierarchy>")
        FileOutputStream(File(out(), stem + "_uidump.xml")).use {
            it.write(xml.toString().toByteArray())
        }
        root.recycle()
        shots.put(stem)
    }

    private fun out() = File(ctx.filesDir, "u1bound")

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

    /** Scrolls the editor column to the bottom: unscrolled, the waveform
     *  nudge/transport row sits below the opaque system nav bar, so neither the
     *  shot nor the dump can see it (U1-2 then measured nav-bar icons as text).
     *  The top fields stay inside the viewport at the bottom scroll position. */
    private fun scrollEditorToBottom() {
        val root = instr.uiAutomation.rootInActiveWindow ?: return
        val scrollables = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo) {
            if (n.isScrollable) scrollables.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        walk(root)
        for (s in scrollables) {
            var guard = 0
            while (guard++ < 30 &&
                s.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                Thread.sleep(120)
            }
        }
        root.recycle()
    }

    private fun awaitPeaks(uri: String) {
        val deadline = SystemClock.elapsedRealtime() + PEAKS_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (ctx.container.waveformPeaksService.peaksForLoaded(uri) != null) return
            Thread.sleep(200)
        }
    }

    companion object {
        private const val SETTLE_MS = 1500L
        private const val PEAKS_TIMEOUT_MS = 30000L
        private const val PHOTO_PX = 96
        private const val WAV_SECONDS = 60
        private const val TONE_HZ = 220.0
        private const val CLIP_MS = 10_000L
    }
}