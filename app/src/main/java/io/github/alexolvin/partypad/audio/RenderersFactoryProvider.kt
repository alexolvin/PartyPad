package io.github.alexolvin.partypad.audio

import android.content.Context
import androidx.media3.exoplayer.RenderersFactory

/**
 * The single place that (optionally) supplies an [ExoPlayer.Builder][androidx.media3.exoplayer.ExoPlayer.Builder]
 * renderers factory (gate G9 — one mechanism for renderer configuration).
 *
 * Default is `null`: production builds use [TileRenderersFactory] and never
 * reference a debug class (gate G6). The debug build overwrites [factoryFor] at
 * startup to install a PCM capture sink on the audio pipeline (4.3); the hook
 * receives the tapped tile's gain trim (UX3 §1.3) and equalizer bands (UX12 §2)
 * so both factories build the same processor chain.
 */
object RenderersFactoryProvider {

    @Volatile
    var factoryFor: ((context: Context, gainDbX10: Int, eqDbX10: IntArray) -> RenderersFactory)? =
        null
}