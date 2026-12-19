package io.github.alexolvin.partypad.audio

import android.content.Context
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/**
 * Release renderers factory (UX3 §1.3): ExoPlayer's default renderer set plus
 * two audio processors in the task's order — [TileEqProcessor] (UX12 §2 /
 * EQ2: the seven-band equalizer, EQ first) then [TileGainProcessor] (UX7 §4: the gain
 * trim; at 0 dB it copies the PCM byte-identically instead of bypassing, so
 * the gain can change live mid-play — UX7 §4.6). Both are live-retargetable
 * ([LiveGainSink] / [LiveEqSink], UX12 §2 «тем же путём, что громкость»).
 * EDT1 §2: the equalizer stays in the chain while flat as well — the
 * double-tap reset only retargets the bands to 0 (the processor then copies
 * the buffer byte-identically), so the chain is never rebuilt mid-edit.
 *
 * The debug build replaces this through [RenderersFactoryProvider] (its factory
 * also installs the PCM capture tee); release never references a debug class
 * (gate G6).
 */
class TileRenderersFactory(
    context: Context,
    private val gainDbX10: Int,
    eqDbX10: IntArray,
) : DefaultRenderersFactory(context), LiveGainSink, LiveEqSink {

    /** UX7 §4.6: the processor installed in the sink — the engine retargets it live. */
    val gainProcessor = TileGainProcessor(gainDbX10)

    /** UX12 §2: the equalizer processor — before the gain in the chain. */
    val eqProcessor = TileEqProcessor(eqDbX10)

    override fun setGainDbX10(gainDbX10: Int) = gainProcessor.setGainDbX10(gainDbX10)

    override val liveGainDbX10: Int get() = gainProcessor.liveGainDbX10

    override fun setEqDbX10(eqDbX10: IntArray) = eqProcessor.setEqDbX10(eqDbX10)

    override val liveEqDbX10: IntArray get() = eqProcessor.liveEqDbX10

    override fun buildAudioSink(
        context: Context,
        floatOutputEnabled: Boolean,
        enableOffload: Boolean,
    ): AudioSink? = DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(floatOutputEnabled)
        // UX12 §2 order: equalizer → gain (the task's «порядок»).
        .setAudioProcessors(arrayOf(eqProcessor, gainProcessor))
        .build()
}