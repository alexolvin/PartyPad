package io.github.alexolvin.partypad.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import io.github.alexolvin.partypad.Diagnostics
import io.github.alexolvin.partypad.config.StandardConstants
import io.github.alexolvin.partypad.config.Tunables
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shared PCM decode pipeline (U2 addendum, Rule 1 — one mechanism): the
 * MediaExtractor + MediaCodec pass, kept as a single implementation so the
 * waveform peaks (domain.WaveformPeaks) decode with the SAME pipeline
 * («тот же конвейер») instead of a second implementation.
 *
 * The decoder emits interleaved PCM 16 chunks (native order) trimmed to
 * `[startMs, endMs)` (null bounds = whole file); float decoder outputs are
 * converted to PCM 16 with [StandardConstants.PCM16_FULL_SCALE]. Consumers
 * are callback sinks — one pass can feed several consumers of the same
 * bounds.
 *
 * Only PCM 16-bit and float outputs are supported (wall-device fixtures all
 * decode to 16-bit); anything else returns [Result] with `ok = false` and the
 * caller keeps its previous state instead of misreading the format.
 */
class PcmDecoder(private val context: Context) {

    /** Sink for one trimmed PCM16 chunk of a decode pass. */
    fun interface Consumer {
        fun onPcm(samples: ShortArray, sampleRateHz: Int, channelCount: Int)
    }

    /** `decoderCalls` = codec invocations (0 = raw PCM track, 1 = MediaCodec). */
    class Result(
        val ok: Boolean,
        val sampleRateHz: Int,
        val channelCount: Int,
        val decoderCalls: Int,
    )

    /** Decoder-output PCM layouts this decoder can emit. */
    enum class PcmFormat {
        PCM16,
        FLOAT,
    }

    /**
     * Decode [uri]'s clip `[startMs, endMs)` and push PCM16 chunks to
     * [consumers]. Never throws on a bad file: failure is `ok = false`.
     */
    fun decode(uri: Uri, startMs: Long?, endMs: Long?, vararg consumers: Consumer): Result {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            }
            if (track == null) {
                // UX4 §3.1: FLAC/WAV/OPUS diagnosis — extractor-side failures.
                Diagnostics.log("pcm decode: no audio track", uri)
                return Result(false, 0, 0, 0)
            }
            extractor.selectTrack(track)
            val trackFormat = extractor.getTrackFormat(track)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME)
            if (mime == null) {
                Diagnostics.log("pcm decode: no track mime", uri)
                return Result(false, 0, 0, 0)
            }
            val startUs = startMs?.let { it * Tunables.msPerSecond }
            val endUs = endMs?.let { it * Tunables.msPerSecond }
            if (startUs != null && startUs > 0) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }
            val rate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            Log.i(
                TAG, "decode: uri=$uri mime=$mime tracks=${extractor.trackCount} " +
                    "sel=$track rate=$rate ch=$channels rawPcm=${isRawPcm(mime)}",
            )
            if (rate <= 0 || channels <= 0) {
                Log.w(TAG, "decode: bad rate/ch rate=$rate ch=$channels")
                Diagnostics.log("pcm decode: bad rate/ch rate=$rate ch=$channels", uri)
                return Result(false, 0, 0, 0)
            }
            if (isRawPcm(mime)) {
                val ok = decodeRaw(extractor, trackFormat, startUs, endUs, consumers)
                return Result(ok, rate, channels, decoderCalls = 0)
            }
            val codecType = decoderTypeFor(mime)
            Log.i(TAG, "decode: codecType=$codecType")
            codec = MediaCodec.createDecoderByType(codecType)
            codec.configure(trackFormat, null, null, 0)
            codec.start()
            val out = decodeDecoded(codec, extractor, startUs, endUs, consumers)
            return Result(
                out.ok, out.sampleRateHz, out.channelCount, decoderCalls = 1,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "decode failed: uri=$uri", t)
            Diagnostics.log("pcm decode failed", uri, t)
            return Result(false, 0, 0, 0)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /** Extractor mimes that carry uncompressed PCM straight through. */
    private fun isRawPcm(mime: String): Boolean =
        mime == "audio/raw" || mime == "audio/wav" ||
            mime == "audio/x-wav" || mime == "audio/wave"

    /**
     * Decoder mime for containers whose reported mime is not a codec mime
     * (e.g. `audio/ogg-vorbis` → `audio/vorbis`). Unknown mimes pass through;
     * [MediaCodec.createDecoderByType] then throws and the caller skips.
     */
    private fun decoderTypeFor(mime: String): String {
        val entry = CODEC_MIME_FALLBACKS.entries.firstOrNull { mime.contains(it.key) }
        return entry?.value ?: mime
    }

    private companion object {
        const val TAG = "PP_PCMDEC"
        val CODEC_MIME_FALLBACKS = mapOf(
            "vorbis" to "audio/vorbis",
            "opus" to "audio/opus",
            "mp3" to "audio/mpeg",
            "mpeg" to "audio/mpeg",
        )
    }

    /** Raw PCM track (WAV): samples come straight from the extractor, no codec. */
    private fun decodeRaw(
        extractor: MediaExtractor,
        trackFormat: MediaFormat,
        startUs: Long?,
        endUs: Long?,
        consumers: Array<out Consumer>,
    ): Boolean {
        val encoding = if (trackFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            trackFormat.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_INVALID)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        if (encoding != AudioFormat.ENCODING_PCM_16BIT) {
            Log.w(TAG, "decodeRaw: unsupported pcm encoding $encoding")
            return false
        }
        val rate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var scratch: ByteBuffer? = null
        var samples = 0
        var zeroReads = 0
        while (true) {
            val sampleSize = extractor.getSampleSize()
            if (extractor.getSampleTrackIndex() < 0 || sampleSize <= 0) break
            if (scratch == null || scratch.capacity() < sampleSize) {
                scratch = ByteBuffer.allocate(sampleSize.toInt())
            }
            val ptsUs = extractor.getSampleTime()
            val read = extractor.readSampleData(scratch, 0)
            extractor.advance()
            if (read <= 0) {
                zeroReads++
                if (zeroReads >= Tunables.analyzerMaxZeroReads) {
                    Log.w(TAG, "decodeRaw: no sample progress, stop after $zeroReads zero reads")
                    break
                }
                continue
            }
            zeroReads = 0
            samples++
            // frames = bytes / (bytes-per-sample * channels); passing raw sample
            // count here overruns the chunk indexing by `channels`.
            emitTrimmed(
                rate, scratch, read / (Short.SIZE_BYTES * channels), channels,
                ptsUs, startUs, endUs, PcmFormat.PCM16, consumers,
            )
        }
        Log.i(TAG, "decodeRaw: done samples=$samples zeroReads=$zeroReads")
        return true
    }

    /**
     * Compressed track: MediaCodec decode, then trim + emit. The output format
     * is only valid once the decoder reports INFO_OUTPUT_FORMAT_CHANGED
     * (mid-drain), so rate/channels/format are learned at that point — reading
     * getOutputFormat() right after start() yields an empty format on every
     * real decoder and made every compressed fixture fail silently (P5 suite #1).
     */
    private fun decodeDecoded(
        codec: MediaCodec,
        extractor: MediaExtractor,
        startUs: Long?,
        endUs: Long?,
        consumers: Array<out Consumer>,
    ): Result {
        val info = MediaCodec.BufferInfo()
        var scratch: ByteBuffer? = null
        var inputEnded = false
        var iters = 0
        var format: PcmFormat? = null
        var bytesPerSample = 0
        var rate = 0
        var channels = 0
        while (true) {
            iters++
            if (!inputEnded) {
                val inIdx = codec.dequeueInputBuffer(Tunables.codecDequeueTimeoutUs)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    if (inBuf == null) {
                        codec.queueInputBuffer(
                            inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                        )
                        inputEnded = true
                    } else {
                        inBuf.clear()
                        val sampleSize = extractor.getSampleSize()
                        if (extractor.getSampleTrackIndex() < 0 || sampleSize <= 0) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputEnded = true
                        } else {
                            if (scratch == null || scratch.capacity() < sampleSize) {
                                scratch = ByteBuffer.allocate(sampleSize.toInt())
                            }
                            val ptsUs = extractor.getSampleTime()
                            val read = extractor.readSampleData(scratch, 0)
                            extractor.advance()
                            if (read > 0) {
                                inBuf.put(scratch.array(), 0, read)
                                codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                            } else {
                                codec.queueInputBuffer(
                                    inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputEnded = true
                            }
                        }
                    }
                }
            }
            val outIdx = codec.dequeueOutputBuffer(info, Tunables.codecDequeueTimeoutUs)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    // Input fully queued and the decoder idle: nothing left to drain.
                    if (inputEnded) {
                        Log.i(TAG, "decodeDecoded: done iters=$iters drain=tryAgain+eos")
                        break
                    }
                }

                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val outFormat = runCatching { codec.getOutputFormat() }.getOrNull()
                    if (outFormat == null) {
                        Log.w(TAG, "decodeDecoded: output format unreadable")
                        return Result(false, 0, 0, 0)
                    }
                    // Codec2.0 decoders often omit KEY_PCM_ENCODING from the output
                    // format; 16-bit is the universal PCM output for these codecs.
                    val encoding =
                        outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    val pcm = when (encoding) {
                        AudioFormat.ENCODING_PCM_16BIT -> PcmFormat.PCM16
                        AudioFormat.ENCODING_PCM_FLOAT -> PcmFormat.FLOAT
                        else -> null
                    }
                    if (pcm == null) {
                        Log.w(TAG, "decodeDecoded: unsupported pcm encoding $encoding")
                        return Result(false, 0, 0, 0)
                    }
                    val r = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0)
                    val c = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0)
                    if (r <= 0 || c <= 0) {
                        Log.w(TAG, "decodeDecoded: bad output rate/ch rate=$r ch=$c")
                        return Result(false, 0, 0, 0)
                    }
                    rate = r
                    channels = c
                    format = pcm
                    bytesPerSample =
                        if (pcm == PcmFormat.FLOAT) Float.SIZE_BYTES else Short.SIZE_BYTES
                    Log.i(TAG, "decodeDecoded: enc=$encoding rate=$r ch=$c fmt=$pcm")
                }

                outIdx >= 0 -> {
                    if (format != null) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val bytes = ByteArray(info.size)
                            outBuf.get(bytes)
                            val frames = info.size / (bytesPerSample * channels)
                            emitTrimmed(
                                rate, ByteBuffer.wrap(bytes), frames, channels,
                                info.presentationTimeUs, startUs, endUs, format!!, consumers,
                            )
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        Log.i(TAG, "decodeDecoded: done iters=$iters drain=flag")
                        break
                    }
                }

                else -> {} // INFO_OUTPUT_BUFFERS_CHANGED
            }
        }
        if (format == null) {
            Log.w(TAG, "decodeDecoded: no output format change (iters=$iters)")
            Diagnostics.log("pcm decode: no output format change")
            return Result(false, 0, 0, 0)
        }
        return Result(true, rate, channels, decoderCalls = 1)
    }

    /**
     * Trim [frames] samples of [buf] (position 0, native order) to
     * `[startUs, endUs)` and push them to [consumers] as interleaved PCM 16
     * (float inputs are converted).
     */
    private fun emitTrimmed(
        rate: Int,
        buf: ByteBuffer,
        frames: Int,
        channels: Int,
        ptsUs: Long,
        startUs: Long?,
        endUs: Long?,
        format: PcmFormat,
        consumers: Array<out Consumer>,
    ) {
        if (frames <= 0) return
        val stepUs = Tunables.microsPerSecond.toDouble() / rate
        val first = if (startUs == null) {
            0
        } else {
            max(0, ceil((startUs - ptsUs) / stepUs).toInt())
        }
        val last = if (endUs == null) {
            frames
        } else {
            min(frames, ceil((endUs - ptsUs) / stepUs).toInt())
        }
        if (last <= first) return
        val kept = ShortArray((last - first) * channels)
        val view = buf.order(ByteOrder.nativeOrder())
        var o = 0
        if (format == PcmFormat.PCM16) {
            val s = view.asShortBuffer()
            for (i in first until last) {
                for (ch in 0 until channels) kept[o++] = s.get(i * channels + ch)
            }
        } else {
            val f = view.asFloatBuffer()
            for (i in first until last) {
                for (ch in 0 until channels) {
                    val x = (f.get(i * channels + ch) * StandardConstants.PCM16_FULL_SCALE)
                        .roundToInt()
                    kept[o++] = x.coerceIn(
                        Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt(),
                    ).toShort()
                }
            }
        }
        consumers.forEach { it.onPcm(kept, rate, channels) }
    }
}