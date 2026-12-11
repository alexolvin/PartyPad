package io.github.alexolvin.partypad.audio

import android.content.Context
import android.net.Uri
import android.util.Log
import io.github.alexolvin.partypad.Diagnostics
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.data.WaveformPeaksCacheDao
import io.github.alexolvin.partypad.data.WaveformPeaksCacheEntity
import io.github.alexolvin.partypad.data.WaveformPeaksCodec
import io.github.alexolvin.partypad.domain.WaveformPeaks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Waveform envelope provider for the editor (U2 addendum): the per-bin
 * min/max peaks of one file, computed with the [PcmDecoder] pipeline (Rule 1)
 * and cached in `waveform_peaks` keyed by the file — peaks do not depend on
 * Start/End (U2-10: a second editor open makes zero decoder calls).
 *
 * Analysis is fire-and-forget background work: [ensureLoaded] while the
 * editor shows its indicator, [peaksForLoaded] as the synchronous mirror read
 * for Compose. A decode failure yields null — the editor keeps a flat
 * envelope instead of crashing on a bad file.
 */
class WaveformPeaksService(
    private val context: Context,
    private val cacheDao: WaveformPeaksCacheDao,
    private val scope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    /** Uri → last validated envelope (in-memory mirror for the UI). */
    private val results = ConcurrentHashMap<String, WaveformPeaks.Peaks>()

    private val running = ConcurrentHashMap.newKeySet<String>()

    /** Uris with a peaks load in flight (editor indicator). */
    private val _loadingUris = MutableStateFlow<Set<String>>(emptySet())
    val loadingUris: StateFlow<Set<String>> = _loadingUris.asStateFlow()

    // --- public surface -----------------------------------------------------

    /** Start a background peaks load for [uri] unless one is already running. */
    fun ensureLoaded(uri: String) {
        if (!running.add(uri)) return
        _loadingUris.update { it + uri }
        scope.launch {
            try {
                peaksFor(uri)
            } finally {
                running.remove(uri)
                _loadingUris.update { it - uri }
            }
        }
    }

    /** The envelope the UI should draw for [uri], or null while loading/failed. */
    fun peaksForLoaded(uri: String): WaveformPeaks.Peaks? = results[uri]

    /**
     * Cache-first envelope for [uri]: in-memory mirror → `waveform_peaks`
     * row validated by (size, mtime, version) → one [PcmDecoder] pass over the
     * whole file + upsert. Null = no file stats or decode failed.
     */
    suspend fun peaksFor(uri: String): WaveformPeaks.Peaks? {
        // UX4 §3.1: the journal records the waveform path (which branch served
        // the envelope); authority only, never the URI.
        results[uri]?.let {
            Log.i(TAG, "peaksFor: in-memory cache hit $uri")
            Diagnostics.log("waveform: in-memory hit", Uri.parse(uri))
            return it
        }
        val parsed = Uri.parse(uri)
        val stats = uriFileStats(context, parsed) ?: run {
            Log.w(TAG, "peaksFor: no file stats for $uri")
            Diagnostics.log("waveform: no file stats", parsed)
            return null
        }
        val (size, lastModified) = stats
        val version = Tunables.waveformPeaksVersion
        cacheDao.find(uri)
            ?.takeIf { it.isValidFor(size, lastModified, version) }?.let { row ->
                val peaks = WaveformPeaks.Peaks(
                    row.binCount,
                    WaveformPeaksCodec.decode(row.mins),
                    WaveformPeaksCodec.decode(row.maxs),
                )
                results[uri] = peaks
                Log.i(TAG, "peaksFor: Room cache hit $uri bins=${peaks.binCount}")
                Diagnostics.log("waveform: room cache hit bins=${peaks.binCount}", parsed)
                return peaks
            }
        val peaks = decodePeaks(parsed) ?: run {
            Log.w(TAG, "peaksFor: decode failed for $uri")
            Diagnostics.log("waveform: decode failed", parsed)
            return null
        }
        cacheDao.upsert(
            WaveformPeaksCacheEntity(
                audioUri = uri,
                fileSize = size,
                lastModified = lastModified,
                peaksVersion = version,
                binCount = peaks.binCount,
                mins = WaveformPeaksCodec.encode(peaks.mins),
                maxs = WaveformPeaksCodec.encode(peaks.maxs),
                computedAt = System.currentTimeMillis(),
            ),
        )
        results[uri] = peaks
        Log.i(TAG, "peaksFor: computed $uri bins=${peaks.binCount} frames-buffered")
        Diagnostics.log("waveform: computed bins=${peaks.binCount}", parsed)
        return peaks
    }

    // --- decode pass ----------------------------------------------------------

    /**
     * One whole-file [PcmDecoder] pass: chunks accumulate in memory (the
     * binning contract needs the EXACT total frame count — `step = frames /
     * binCount` — so the envelope cannot be folded per chunk), then
     * [WaveformPeaks.compute] bins them exactly like the JVM U2-1 test and
     * the numpy reference.
     */
    private fun decodePeaks(uri: Uri): WaveformPeaks.Peaks? {
        val chunks = ArrayList<ShortArray>()
        var buffered = 0
        var channels = 0
        var rate = 0
        val result = PcmDecoder(context).decode(
            uri, null, null,
            PcmDecoder.Consumer { samples, sampleRate, channelCount ->
                chunks.add(samples)
                buffered += samples.size
                channels = channelCount
                rate = sampleRate
            },
        )
        if (!result.ok || channels == 0) return null
        val samples = ShortArray(buffered)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(samples, offset)
            offset += chunk.size
        }
        chunks.clear()
        Log.i(TAG, "decodePeaks: uri=$uri rate=$rate ch=$channels samples=$buffered")
        return WaveformPeaks.compute(samples, channels, Tunables.waveformBins)
    }

    private companion object {
        const val TAG = "PP_PEAKS"
    }
}