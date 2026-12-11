package io.github.alexolvin.partypad

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.audio.PcmDecoder
import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.data.AudioAvailability
import io.github.alexolvin.partypad.data.Availability
import io.github.alexolvin.partypad.domain.Tile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owner directive 2026-12-10: every audio format (FLAC, Opus, MP3, WAV, MP4)
 * must load from BOTH the SD card and internal storage. The fixtures live in
 * `Music/PartyPadFormats/` on each volume (pushed via adb + MediaStore-scanned),
 * so this test queries MediaStore for that directory and, per file, proves the
 * three load gates the editor relies on:
 *
 *  1. [AudioAvailability.check] — the content-URI read opens (the gate that
 *     failed before READ_MEDIA_AUDIO was requested at runtime);
 *  2. [PcmDecoder] whole-file decode — the waveform pipeline reads the samples;
 *  3. [PlaybackEngine] playout to STATE_ENDED — ExoPlayer prepares + plays it.
 *
 * Results land in filesDir/formats_load_result.json (pulled with od.py).
 */
class FormatVolumeLoadTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun onMain(block: () -> Unit) {
        val latch = CountDownLatch(1)
        mainHandler.post {
            try { block() } finally { latch.countDown() }
        }
        latch.await()
    }

    @Test
    fun allFormatsLoadFromBothVolumes() {
        val rows = queryPartyPadFormats()
        Log.i(TAG, "found ${rows.size} PartyPadFormats rows")
        val results = mutableListOf<Map<String, Any>>()
        for (row in rows) {
            val id = row[0]
            val path = row[1]
            val mime = row[2]
            val msDuration = row[3].toLongOrNull() ?: -1L
            val volumeName = row[4]
            val volume = if (volumeName.contains("2dd4", ignoreCase = true)) "sd" else "internal"

            val uri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
            val availability = AudioAvailability.check(ctx, uri)
            val available = availability is Availability.Available

            var decodedSamples = 0
            val decode = PcmDecoder(ctx).decode(uri, null, null,
                PcmDecoder.Consumer { samples, _, _ -> decodedSamples += samples.size })
            val decodeOk = decode.ok && decodedSamples > 0

            val playbackOk = playWhole(uri)

            val entry = mapOf(
                "file" to path,
                "format" to path.substringAfterLast('.', "?"),
                "volume" to volume,
                "volume_name" to volumeName,
                "mime" to mime,
                "ms_duration" to msDuration,
                "available" to available,
                "availability" to availability.javaClass.simpleName,
                "decode_ok" to decodeOk,
                "decoded_samples" to decodedSamples,
                "playback_ok" to playbackOk,
            )
            results.add(entry)
            Log.i(TAG, "load $volume/${path.substringAfterLast('/')} " +
                "avail=$available decode=$decodeOk play=$playbackOk")
        }
        writeResult(results)
    }

    /** Query MediaStore audio rows under Music/PartyPadFormats on every volume. */
    private fun queryPartyPadFormats(): List<Array<String>> {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DURATION,
            MediaStore.MediaColumns.VOLUME_NAME,
        )
        val out = mutableListOf<Array<String>>()
        ctx.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf("%PartyPadFormats%"),
            null,
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val iData = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val iMime = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val iVol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.VOLUME_NAME)
            while (c.moveToNext()) {
                out.add(arrayOf(
                    c.getString(iId), c.getString(iData), c.getString(iMime),
                    c.getString(iDur), c.getString(iVol),
                ))
            }
        }
        return out
    }

    /** Play [uri] whole through the production PlaybackEngine; true if it reached STATE_ENDED. */
    private fun playWhole(uri: Uri): Boolean {
        val engine = PlaybackEngine(ctx)
        val tile = Tile(position = 0, audioUri = uri.toString(), startMs = 0L, endMs = null)
        onMain { engine.onTileTap(tile) }
        val ended = waitForEnd(engine)
        onMain { engine.release() }
        return ended
    }

    /**
     * STATE_ENDED lasts only ~14 ms before the engine releases the player (the
     * clip-end fade completes and `stopAndRelease` runs), so a 100 ms poll misses
     * it. Detect completion by the reliable signal instead: the player was seen
     * active and then released. A direct STATE_ENDED / playerError observation is
     * still preferred when the poll happens to catch it.
     */
    private fun waitForEnd(engine: PlaybackEngine): Boolean {
        val reached = AtomicBoolean(false)
        val errored = AtomicBoolean(false)
        val sawActive = AtomicBoolean(false)
        val released = AtomicBoolean(false)
        val done = AtomicBoolean(false)
        val ticker = object : Runnable {
            override fun run() {
                val p = engine.activePlayer
                if (p != null) {
                    sawActive.set(true)
                    if (p.playbackState == Player.STATE_ENDED) reached.set(true)
                    if (p.playerError != null) errored.set(true)
                    mainHandler.postDelayed(this, 50)
                } else if (sawActive.get()) {
                    // The player existed and is gone => the clip finished.
                    released.set(true)
                    done.set(true)
                } else {
                    mainHandler.postDelayed(this, 50)
                }
            }
        }
        mainHandler.postDelayed(ticker, 50)
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!done.get() && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(50)
        }
        mainHandler.post { mainHandler.removeCallbacks(ticker) }
        return reached.get() || (released.get() && sawActive.get() && !errored.get())
    }

    private fun writeResult(results: List<Map<String, Any>>) {
        val json = JSONObject()
        val arr = JSONArray()
        for (r in results) {
            val obj = JSONObject()
            for ((k, v) in r) obj.put(k, v)
            arr.put(obj)
        }
        json.put("files", arr)
        json.put("count", results.size)
        json.put("timestamp_ms", SystemClock.elapsedRealtime())
        File(ctx.filesDir, "formats_load_result.json").writeText(json.toString(2))
        Log.i(TAG, "result written, files=${results.size}")
    }

    companion object {
        private const val TAG = "PP_FMTLOAD"
        private const val TIMEOUT_MS = 20000L
    }
}