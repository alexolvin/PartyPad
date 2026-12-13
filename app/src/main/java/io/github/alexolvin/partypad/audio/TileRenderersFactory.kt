package io.github.alexolvin.partypad.audio

import android.content.Context
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/**
 * Release renderers factory (UX3 §1.3): ExoPlayer's default renderer set plus one
 * audio processor — [TileGainProcessor], which applies the tapped tile's gain
 * trim (UX7 §4: at 0 dB it copies the PCM byte-identically instead of bypassing,
 * so the gain can change live mid-play — UX7 §4.6).
 *
 * The debug build replaces this through [RenderersFactoryProvider] (its factory
 * also installs the PCM capture tee); release never references a debug class
 * (gate G6).
 */
class TileRenderersFactory(
    context: Context,
    private val gainDbX10: Int,
) : DefaultRenderersFactory(context), LiveGainSink {

    /** UX7 §4.6: the processor installed in the sink — the engine retargets it live. */
    val gainProcessor = TileGainProcessor(gainDbX10)

    override fun setGainDbX10(gainDbX10: Int) = gainProcessor.setGainDbX10(gainDbX10)

    override val liveGainDbX10: Int get() = gainProcessor.liveGainDbX10

    override fun buildAudioSink(
        context: Context,
        floatOutputEnabled: Boolean,
        enableOffload: Boolean,
    ): AudioSink? = DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(floatOutputEnabled)
        .setAudioProcessors(arrayOf(gainProcessor))
        .build()
}