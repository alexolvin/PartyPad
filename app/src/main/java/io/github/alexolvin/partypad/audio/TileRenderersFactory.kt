package io.github.alexolvin.partypad.audio

import android.content.Context
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/**
 * Release renderers factory (UX3 §1.3): ExoPlayer's default renderer set plus one
 * audio processor — [TileGainProcessor], which applies the tapped tile's gain trim
 * and BYPASSES itself at 0 dB (byte-identical PCM).
 *
 * The debug build replaces this through [RenderersFactoryProvider] (its factory
 * also installs the PCM capture tee); release never references a debug class
 * (gate G6).
 */
class TileRenderersFactory(
    context: Context,
    private val gainDbX10: Int,
) : DefaultRenderersFactory(context) {

    override fun buildAudioSink(
        context: Context,
        floatOutputEnabled: Boolean,
        enableOffload: Boolean,
    ): AudioSink? = DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(floatOutputEnabled)
        .setAudioProcessors(arrayOf(TileGainProcessor(gainDbX10)))
        .build()
}