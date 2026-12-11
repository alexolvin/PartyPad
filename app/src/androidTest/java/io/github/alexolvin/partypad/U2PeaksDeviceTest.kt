package io.github.alexolvin.partypad

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.audio.WaveformPeaksService
import io.github.alexolvin.partypad.data.AppDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File

/**
 * U2-2 (TZ addendum UX1): the on-device decode+peaks pass for the P4
 * fixtures F1, F2, F4, F6-F9 through the SAME [WaveformPeaksService] /
 * `PcmDecoder` pipeline the editor uses (Rule 1). The e2e driver pulls
 * `filesDir/u2_device_peaks.json` and compares every bin against the host
 * numpy reference (ffmpeg decode + `gen_u2_peaks_ref.py`, 1000 bins) within
 * `u2.peaks_tol_full_scale` of full scale.
 *
 * U2-10 (cache): the second half re-runs [WaveformPeaksService.peaksFor]
 * with a FRESH service (cold in-memory mirror) over the SAME Room DB — the
 * row written by the first pass must serve the envelope with zero decoder
 * passes (the driver additionally counts `PP_PEAKS` logcat lines).
 */
class U2PeaksDeviceTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun devicePeaksAndCache() {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val out = JSONObject()
        for (asset in ASSETS) {
            val uri = assetUri(asset).toString()
            // Pass 1: cold service = one decode pass + Room upsert.
            val first = runBlocking {
                WaveformPeaksService(ctx, db.waveformPeaksCache()).peaksFor(uri)
            }
            assertNotNull("$asset: first peaks pass failed", first)
            // Pass 2: fresh service over the same DB = cache row must serve.
            val t0 = System.currentTimeMillis()
            val second = runBlocking {
                WaveformPeaksService(ctx, db.waveformPeaksCache()).peaksFor(uri)
            }
            val cacheMs = System.currentTimeMillis() - t0
            assertNotNull("$asset: second (cached) pass failed", second)
            assertEquals("$asset: cached binCount", first!!.binCount, second!!.binCount)
            assertEquals("$asset: cached mins", first.mins.toList(), second.mins.toList())
            assertEquals("$asset: cached maxs", first.maxs.toList(), second.maxs.toList())
            out.put(asset, JSONObject().apply {
                put("ok", true)
                put("binCount", first.binCount)
                put("cache_ms", cacheMs)
                put("mins", JSONArray().apply { first.mins.forEach { put(it.toInt()) } })
                put("maxs", JSONArray().apply { first.maxs.forEach { put(it.toInt()) } })
            })
        }
        File(ctx.filesDir, "u2_device_peaks.json").writeText(out.toString(2))
    }

    private fun assetUri(asset: String): Uri {
        val file = File(ctx.filesDir, "audio/$asset")
        if (!file.exists() || file.length() == 0L) {
            file.parentFile?.mkdirs()
            ctx.assets.open("fixtures/$asset").use { i ->
                file.outputStream().use { o -> i.copyTo(o) }
            }
        }
        return Uri.fromFile(file)
    }

    companion object {
        // P4 fixture naming (e2e_driver P4_FIXTURES): F1, F2, F4, F6-F9.
        private val ASSETS = listOf(
            "metro_44k16.flac",
            "metro_96k24.flac",
            "metro_vbr.mp3",
            "metro.m4a",
            "metro.ogg",
            "metro.opus",
            "metro.wav",
        )
    }
}