package io.github.alexolvin.partypad.audio

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.Decibels
import io.github.alexolvin.partypad.domain.FadeCurve

/**
 * The sole writer of [ExoPlayer.volume] during a fade (gate G9): every tick sets
 * `volume = [FadeCurve.volumeRamp]` — the dB-linear ramp between the start and
 * end levels over the fade duration. Three shapes share it (3.5 + UX3 §1):
 *  - fade-out: 0 dB → [Tunables.fadeFloorDb] over D;
 *  - fade-in (UX3 §1.1): the mirror, [Tunables.fadeFloorDb] → 0 dB over A; the
 *    caller only ramps for A > 0 — at A = 0 the volume is 1.0 from the first
 *    sample and no controller runs;
 *  - re-tap during the ramp (UX3 §1.1): the fade-out starts at the current
 *    level L_cur and lasts `D × (L_cur − floor) / (0 − floor)`.
 *
 * Driven on the main [Handler] every [Tunables.fadeTickMs]; time is the
 * monotonic [SystemClock.elapsedRealtimeNanos] (3.5: a monotonic clock,
 * resampled every tick). A completed ramp-in leaves the player playing at
 * volume 1.0 and fires [onComplete] with `rampIn = true`; a completed fade-out
 * stops the player and fires it with `rampIn = false`, letting the engine
 * recycle the player.
 */
class FadeController(
    private val player: ExoPlayer,
    private val handler: Handler = Handler(Looper.getMainLooper()),
    private val onComplete: (rampIn: Boolean) -> Unit,
) {

    private var t0Ns = 0L
    private var durationMs = 0.0
    private var startDb = 0.0
    private var endDb = Tunables.fadeFloorDb
    private var rampIn = false
    private var running = false

    /** The volume of the last tick (0..1): the FADING overlay fades proportionally to it (3.6). */
    var currentVolume: Float = 1f
        private set

    /** The current level in dB (the UX3 §1.1 re-tap formula input): [startDb] at t = 0. */
    var currentLevelDb: Double = 0.0
        private set

    /** True while this controller is a fade-in ramp (the player keeps playing on completion). */
    val isRampIn: Boolean
        get() = rampIn

    private val tick =
        object : Runnable {
            override fun run() {
                if (!running) return
                // [FadeCurve] takes one time unit for all arguments — milliseconds
                // (nanosPerMs converts the monotonic clock to ms; durations are ms).
                val elapsedMs =
                    (SystemClock.elapsedRealtimeNanos() - t0Ns).toDouble() / Tunables.nanosPerMs
                if (FadeCurve.isComplete(elapsedMs, durationMs)) {
                    running = false
                    if (rampIn) {
                        applyVolume(1f)
                        currentVolume = 1f
                        currentLevelDb = 0.0
                        onComplete(true)
                    } else {
                        player.stop()
                        onComplete(false)
                    }
                } else {
                    val v = FadeCurve.volumeRamp(elapsedMs, durationMs, startDb, endDb).toFloat()
                    applyVolume(v)
                    currentVolume = v
                    currentLevelDb = startDb + (endDb - startDb) * (elapsedMs / durationMs)
                    handler.postDelayed(this, Tunables.fadeTickMs.toLong())
                }
            }
        }

    /**
     * Begin a fade-in ramp over [aMs] ms (UX3 §1.1) starting at the monotonic
     * wallclock [t0Ns]: the volume jumps to the floor amplitude here (the
     * caller pre-sets it before `prepare()` so the first sample is already at
     * the floor) and ramps to 1.0 over [aMs].
     */
    fun startRampIn(t0Ns: Long, aMs: Int) =
        start(t0Ns, aMs.toDouble(), Tunables.fadeFloorDb, 0.0, true)

    /** Begin a fade-out over [dMs] ms from 0 dB down to the floor (3.5). */
    fun startRampOut(t0Ns: Long, dMs: Int) =
        start(t0Ns, dMs.toDouble(), 0.0, Tunables.fadeFloorDb, false)

    /** Begin a fade-out over [dMs] ms from the current level [startDb] (UX3 §1.1 re-tap). */
    fun startRampOutFromLevel(t0Ns: Long, dMs: Double, startDb: Double) =
        start(t0Ns, dMs, startDb, Tunables.fadeFloorDb, false)

    private fun start(
        t0Ns: Long,
        durationMs: Double,
        startDb: Double,
        endDb: Double,
        rampIn: Boolean,
    ) {
        this.t0Ns = t0Ns
        this.durationMs = durationMs
        this.startDb = startDb
        this.endDb = endDb
        this.rampIn = rampIn
        this.currentLevelDb = startDb
        val v0 = FadeCurve.volumeRamp(0.0, durationMs, startDb, endDb).toFloat()
        this.currentVolume = v0
        // The first write is posted to the fade handler: the controller can be
        // started from a non-main thread (the clip-end watcher), and player.volume
        // belongs to the application thread. The ramp is anchored to [t0Ns], so
        // the queued write does not shift the curve.
        handler.post { applyVolume(v0) }
        this.running = true
        handler.post(tick)
    }

    /** The single `.volume` write site (gate G9): every level write goes here. */
    private fun applyVolume(v: Float) {
        player.volume = v
    }

    /** UX3 §1.1: pre-set the floor amplitude before `prepare()` so the ramp-in
     *  starts from the floor on the first audible sample (no full-volume click). */
    fun presetFloorAmplitude() {
        applyVolume(Decibels.amplitudeFromDb(Tunables.fadeFloorDb).toFloat())
    }

    /** Stop the fade (a new clip takes over, or the app is destroyed). */
    fun cancel() {
        running = false
        handler.removeCallbacks(tick)
    }
}