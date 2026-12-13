package io.github.alexolvin.partypad.audio

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import io.github.alexolvin.partypad.config.Tunables

/**
 * The sole place that constructs [ExoPlayer] instances (gate G9): every player gets the same
 * [AudioAttributes] (3.5 — USAGE_MEDIA / CONTENT_TYPE_MUSIC), OS audio focus on (3.2/3.5),
 * the becoming-noisy listener (3.2), and MP3 index-seeking (3.5, D10) for fast, accurate seeks.
 *
 * The MP3 index-seeking flag (3.5: «в ExoPlayer.Builder включить FLAG_ENABLE_INDEX_SEEKING»)
 * is wired through a [DefaultMediaSourceFactory] built on a [DefaultExtractorsFactory]: the flag
 * is a static on the MP3 extractor, so it is set on the extractors factory, not the player
 * builder. This also gives the debug build a clean place to install a PCM capture sink (4.3)
 * via [RenderersFactoryProvider] — a null hook in release (gate G6).
 */
object PlayerFactory {

    /** The MP3-index-seeking media source factory (3.5, D10). Exposed for the P4 no-playout isolation. */
    fun mediaSourceFactoryFor(context: Context): DefaultMediaSourceFactory {
        val extractors = DefaultExtractorsFactory()
            .setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
        return DefaultMediaSourceFactory(context, extractors)
    }

    /**
     * @param gainDbX10 the tapped tile's volume trim (UX3 §1.3), handed to the
     *  tile-gain processor before `prepare()` so it is visible in `onConfigure`.
     * @param eqDbX10 the tapped tile's equalizer bands (UX12 §2), handed to the
     *  EQ processor in the same way (before the gain in the chain).
     * @param onRenderers UX7 §4.6: invoked with the chosen renderers factory
     *  before `build()` — the engine captures its [LiveGainSink] and [LiveEqSink]
     *  so the gain / bands of a RUNNING clip can be retargeted live without
     *  rebuilding the player.
     */
    fun create(
        context: Context,
        gainDbX10: Int = Tunables.gainDefaultDbX10,
        eqDbX10: IntArray = IntArray(Tunables.eqBandCount) { Tunables.eqDefaultDbX10 },
        onRenderers: ((RenderersFactory) -> Unit)? = null,
    ): ExoPlayer {
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val mediaSourceFactory = mediaSourceFactoryFor(context)

        // handleAudioFocus=false: the player must NOT self-pause on a focus denial. In the
        // headless (background) instrumented process MIUI denies USAGE_MEDIA focus, and with
        // handleAudioFocus=true ExoPlayer pauses itself within ~9 ms of play() (P4 isolation:
        // `playWhenReady=false reason=INTERNAL` → no-playout). Focus is instead managed
        // explicitly by the engine's [AudioFocusManager] (3.2/3.5 «audio focus on»), which
        // acquires it on play and reports a permanent loss as FOCUS_LOST_PERMANENT.
        val builder = ExoPlayer.Builder(context)
            .setAudioAttributes(attributes, /* handleAudioFocus = */ false)
            .setHandleAudioBecomingNoisy(true)
            .setMediaSourceFactory(mediaSourceFactory)
        // Debug installs the capture chain through RenderersFactoryProvider (4.3);
        // release falls back to the tile-gain-only factory (UX3 §1.3).
        val renderers = RenderersFactoryProvider.factoryFor?.invoke(context, gainDbX10, eqDbX10)
            ?: TileRenderersFactory(context, gainDbX10, eqDbX10)
        onRenderers?.invoke(renderers)
        builder.setRenderersFactory(renderers)
        return builder.build()
    }
}
