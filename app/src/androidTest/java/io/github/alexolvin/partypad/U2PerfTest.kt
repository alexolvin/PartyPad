package io.github.alexolvin.partypad

import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.domain.Tile
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import java.io.File

/**
 * U2-9a (TZ addendum UX1): time from editor open to waveform display on the
 * 5-minute FLAC 96k fixture — measured as the single [PcmDecoder] peaks pass
 * over a cold (cache-miss) [io.github.alexolvin.partypad.audio.WaveformPeaksService],
 * which is exactly the work the editor's loading indicator waits for. The
 * driver compares it against `waveform_display_max_s`.
 */
class U2PerfTest {

    private val ctx = ApplicationProvider.getApplicationContext<TestApp>()

    @Test
    fun displayTime5minFlac() {
        val asset = "metro_96k24_300s.flac"
        val dest = File(ctx.filesDir, "audio/$asset")
        dest.parentFile?.mkdirs()
        if (!dest.exists() || dest.length() == 0L) {
            ctx.assets.open("fixtures/$asset").use { i ->
                dest.outputStream().use { o -> i.copyTo(o) }
            }
        }
        val uri = Uri.fromFile(dest).toString()
        // Cold cache: this instrument run is a fresh process with the in-memory
        // DB, so the first peaksFor() is the full decode pass.
        val t0 = SystemClock.elapsedRealtime()
        val peaks = runBlocking { ctx.container.waveformPeaksService.peaksFor(uri) }
        val computeMs = SystemClock.elapsedRealtime() - t0
        File(ctx.filesDir, "u2_perf.json").writeText(
            JSONObject()
                .put("asset", asset)
                .put("compute_ms", computeMs)
                .put("peaks_ok", peaks != null)
                .put("bins", peaks?.binCount ?: 0)
                .toString(2),
        )
    }
}