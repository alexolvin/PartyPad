package io.github.alexolvin.partypad.audio

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import io.github.alexolvin.partypad.Diagnostics
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.FadeCurve
import io.github.alexolvin.partypad.domain.PlaybackEffect
import io.github.alexolvin.partypad.domain.PlaybackEvent
import io.github.alexolvin.partypad.domain.PlaybackState
import io.github.alexolvin.partypad.domain.PlaybackStateMachine.transition
import io.github.alexolvin.partypad.domain.PlaybackUiState
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.eqDbX10Array
import io.github.alexolvin.partypad.domain.hasAudio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The single playback engine (gate G9): the only component that builds and drives
 * [ExoPlayer]s and writes volume. It keeps at most two players alive at once — always
 * exactly one active and at most one fading (3.2, 3.5 «ровно 2 экземпляра») — by creating a
 * player when a clip starts and releasing it when it stops or its fade finishes.
 *
 * Every state transition goes through the pure [io.github.alexolvin.partypad.domain.PlaybackStateMachine]
 * (3.2); this engine only executes its effects on real players. Player listeners feed the
 * machine the playout-start, focus/becoming-noisy, and clip-ended events (4.3), and the
 * engine reports through [PlaybackEventObserverProvider] — observers, never an alternate
 * execution path.
 */
class PlaybackEngine(
    private val context: Context,
    private val handler: Handler = Handler(Looper.getMainLooper()),
) {

    private val observer = PlaybackEventObserverProvider.get()

    /** OS audio focus (3.2/3.5): acquired on play, a permanent loss stops the active clip. */
    private val focusManager =
        AudioFocusManager(context) { onAudioFocusLost() }

    @Volatile private var currentTile: Tile? = null
    @Volatile private var currentPlayer: ExoPlayer? = null
    @Volatile private var currentState: PlaybackState = PlaybackState.IDLE

    /**
     * PLAY1 §1: the tile whose active clip is transport-paused (null otherwise).
     * The 3.2 table has no PAUSE row — pause/resume live at the transport level
     * (the same way as the editor preview), keyed by tile identity so any
     * displacement (fade, re-tap, stop, release) clears the flag by itself.
     */
    @Volatile private var pausedTileId: String? = null

    private var fadingTile: Tile? = null
    private var fadingPlayer: ExoPlayer? = null
    private var fadeController: FadeController? = null

    /** UX3 §1.1: the active player's fade-in ramp (null when A = 0 or finished). */
    private var rampInController: FadeController? = null

    /** Machine state of [fadingTile] (the active slot's state lives in [currentState]). */
    private var fadingState: PlaybackState = PlaybackState.IDLE

    /**
     * The UI-facing snapshot (3.6): the grid's animation overlay draws ONLY from this
     * StateFlow (no parallel «играет» flags in the UI). Published by [uiTick] while a
     * clip is alive; reset to the empty (IDLE) state when nothing plays.
     */
    private val _uiState = MutableStateFlow(PlaybackUiState())
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

    /** Monotonic origin of the pulse/spin phase (3.6); reset at every start/fade. */
    @Volatile private var phaseOriginNs = 0L

    /**
     * The UI tick (3.6): while a clip is alive, resample the player position, the fade
     * volume and the pulse phase into [_uiState] every [Tunables.uiTickMs]. Runs on the
     * main [handler] — the same thread that mutates the engine state — so the snapshot
     * is consistent. Stops itself once both players are gone.
     */
    private val uiTick = object : Runnable {
        override fun run() {
            // UX3 §1.2: the clip end is a fade-out too — fire FADE_AT_CLIP_END
            // when the position reaches End − D (shortened to Start + A when
            // that is later); with D = 0 the clip ends hard via CLIP_ENDED.
            scheduleClipEndFade()
            val p = currentPlayer
            val f = fadingPlayer
            val state: PlaybackState = when {
                currentTile != null -> currentState
                fadingTile != null -> fadingState
                else -> PlaybackState.IDLE
            }
            if (state == PlaybackState.IDLE) {
                _uiState.value = PlaybackUiState()
                return
            }
            val src = p ?: f
            val duration = src?.duration ?: 0L
            val progress = if (src != null && duration > 0) {
                (src.currentPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            // FADING: the overlay fades proportionally to the current volume (3.6).
            val alpha = if (fadingTile != null) fadeController?.currentVolume ?: 1f else 1f
            val periodNs = Tunables.pulsePeriodMs.toLong() * Tunables.nanosPerMs
            val phase =
                ((SystemClock.elapsedRealtimeNanos() - phaseOriginNs) % periodNs).toFloat() / periodNs.toFloat()
            _uiState.value = PlaybackUiState(
                tileId = currentTile?.id ?: fadingTile?.id,
                state = state,
                paused = activePaused(),
                progress = progress,
                overlayAlpha = alpha,
                phase = phase,
            )
            handler.postDelayed(this, Tunables.uiTickMs.toLong())
        }
    }

    /** (Re)start the UI tick from a fresh pulse origin (3.6). */
    private fun startUiTick() {
        phaseOriginNs = SystemClock.elapsedRealtimeNanos()
        handler.removeCallbacks(uiTick)
        handler.post(uiTick)
    }

    /** The wall-clock thread watching the active player for the clip-end fade. */
    private var clipEndFadeThread: Thread? = null

    /**
     * Anchor of the clip-end watcher, seeded on the main thread at playout start
     * ([anchorClipEndFade]) and moved by the [uiTick] loop ([scheduleClipEndFade])
     * only when the main-thread position read steps forward. ExoPlayer getters —
     * including [ExoPlayer.getDuration] — are application-thread-only, so the
     * watcher thread and the fade effects it triggers must never read confined
     * getters themselves.
     */
    private val anchorWallNs = java.util.concurrent.atomic.AtomicLong(0)
    private val anchorPosMs = java.util.concurrent.atomic.AtomicLong(0)

    @Volatile private var anchoredClipLenMs = -1L

    /**
     * UX3 §1.2: the clip-end fade must start when the player position reaches
     * [clipEndFadeTriggerMs]. Detecting it from [uiTick] fires late whenever the
     * main looper is busy — measured on the wall device mid-clip: the uiTick
     * chain runs at ~250 ms cadence, so FADE_AT_CLIP_END landed at position
     * End−D+115 ms, outside the ±50 ms acceptance tolerance. A watcher thread
     * polling `player.currentPosition` directly is not the answer either: the
     * ExoPlayer getters are application-thread-only (`verifyApplicationThread`
     * in `ExoPlayerImpl`), so an off-thread read returns the value the main
     * thread last wrote into `playbackInfo` — measured ~74 ms stale on the wall
     * device, again outside the tolerance. The watcher therefore predicts the
     * position from an anchor pair (position, wall) seeded on the main thread at
     * playout start ([anchorClipEndFade]) and moved only when the main-thread
     * position read steps forward ([scheduleClipEndFade]): the position read is
     * quantised on the wall device (measured: the value stays frozen for ~15
     * uiTicks, then jumps one ~250 ms step), so resetting the wall every tick
     * freezes the prediction below the trigger until the step jump lands (the
     * fire comes one step late — T-TP-6 run 032329Z), while a single
     * playout-start anchor carries the ~100 ms audio priming latency (run
     * 031408Z). Keeping the step value with its first-observation wall lets the
     * prediction accumulate across the step and fire mid-step; the remaining
     * error is one tick of drift plus the [Tunables.clipEndFadePollMs] polling
     * granularity. A tap-time anchor would not work either: while the player is
     * still buffering, `currentPosition` is 0 and `duration` is unset, so the
     * prediction would run ahead of the real position by the buffering delay
     * (and `duration` would stay unset forever if read only once). The
     * [uiTick] poll remains as a fallback and skips once the machine is already
     * in FADING.
     */
    private fun scheduleClipEndFadeAt(tile: Tile, player: ExoPlayer) {
        clipEndFadeThread?.interrupt()
        anchorWallNs.set(0)
        anchorPosMs.set(0)
        anchoredClipLenMs = -1L
        val th = object : Thread("clip-end-fade") {
            override fun run() {
                // No state gate: startActive runs as a process() effect BEFORE
                // currentState is assigned the new state, and the identity check
                // below already ends the thread the moment this player leaves the
                // active slot (fade, re-tap, stop, clip end).
                while (!isInterrupted && currentTile?.id == tile.id &&
                    currentPlayer === player
                ) {
                    // PLAY1 §1: a paused clip freezes its position; the
                    // prediction must not run past the pause point (the anchor
                    // is re-seeded by resumeTile before the gate lifts).
                    if (pausedTileId != null) {
                        try {
                            Thread.sleep(Tunables.clipEndFadePollMs.toLong())
                        } catch (_: InterruptedException) {
                            return
                        }
                        continue
                    }
                    val clipLenMs = anchoredClipLenMs
                    val wallNs = anchorWallNs.get()
                    if (clipLenMs > 0 && wallNs > 0) {
                        val triggerMs = clipEndFadeTriggerMs(tile, clipLenMs)
                        val posMs = anchorPosMs.get() +
                            (SystemClock.elapsedRealtimeNanos() - wallNs) /
                            Tunables.nanosPerMs
                        if (clipLenMs - triggerMs > 0 && posMs >= triggerMs) {
                            // ExoPlayer verifies the caller thread on stop()/release(),
                            // so the watcher hands the trigger to the application thread
                            // (S20+ instrumented suite 2026-12-10: player.stop() from
                            // 'clip-end-fade' threw IllegalStateException and killed the
                            // process). The identity re-check runs inside the post: the
                            // tile may have been re-tapped or stopped in between.
                            handler.post {
                                if (!isInterrupted && currentTile?.id == tile.id &&
                                    currentPlayer === player
                                ) {
                                    process(PlaybackEvent.FADE_AT_CLIP_END, tile)
                                }
                            }
                            return
                        }
                    }
                    try {
                        Thread.sleep(Tunables.clipEndFadePollMs.toLong())
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }
        }
        th.isDaemon = true
        th.start()
        clipEndFadeThread = th
    }

    /**
     * UX3 §1.2 «конец отрезка — тоже затухание»: while the active tile plays
     * with D > 0, the machine moves it PLAYING → FADING once the position
     * reaches [clipEndFadeTriggerMs] (`End − D` in clip coordinates, clamped to
     * at least the fade-in end `Start + A`), so the fade ends exactly at `End`.
     * A clip shorter than its fade starts the fade as early as the ramp allows
     * and runs it shortened to `End`; with D = 0 the clip ends hard at `End`
     * ([PlaybackEvent.CLIP_ENDED]) and this never fires.
     */
    private fun scheduleClipEndFade() {
        val tile = currentTile ?: return
        val player = currentPlayer ?: return
        if (tile.fadeOutMs <= 0) return
        val state = currentState
        if (state != PlaybackState.STARTING && state != PlaybackState.PLAYING) return
        if (activePaused()) return
        val clipLenMs = player.duration
        if (clipLenMs <= 0) return
        // Anchor refresh on the main thread every tick, but the (position, wall)
        // pair only moves when the position read steps forward: on the wall
        // device the position read updates in quantised steps (measured: the
        // value stays frozen for ~15 uiTicks, then jumps one step), so resetting
        // the wall every tick freezes the watcher's prediction below the
        // trigger until the jump lands (the fire then comes one step late,
        // T-TP-6 run 032329Z). Keeping the step value with its first-observation
        // wall lets the prediction accumulate across the step and fire mid-step.
        val posNow = player.currentPosition
        if (posNow != anchorPosMs.get()) {
            anchorPosMs.set(posNow)
            anchorWallNs.set(SystemClock.elapsedRealtimeNanos())
        }
        anchoredClipLenMs = clipLenMs
        val triggerMs = clipEndFadeTriggerMs(tile, clipLenMs)
        if (clipLenMs - triggerMs <= 0) return
        if (player.currentPosition >= triggerMs) {
            process(PlaybackEvent.FADE_AT_CLIP_END, tile)
        }
    }

    /** The clip-coordinate position (ms) at which the clip-end fade must start. */
    private fun clipEndFadeTriggerMs(tile: Tile, clipLenMs: Long): Long =
        maxOf(clipLenMs - tile.fadeOutMs, tile.fadeInMs.toLong(), 0)

    /**
     * Clip length for fade effects: a fresh read on the main thread, the anchored
     * value when the effect runs on the clip-end watcher thread (ExoPlayer getters
     * are application-thread-only, so the watcher must not read them itself).
     */
    private fun clipLenForFade(player: ExoPlayer): Long =
        if (Looper.myLooper() == Looper.getMainLooper()) player.duration else anchoredClipLenMs

    private var tapNs = 0L
    private var prepareNs = 0L
    private var readyNs = 0L

    /** Monotonic per-process player id, so debug logs from the pool players are unambiguous. */
    private var playerSeq = 0

    /**
     * UX7 §4.6: the [LiveGainSink] of the ACTIVE player's renderers factory
     * (captured via [PlayerFactory.create]'s `onRenderers` hook); null while no
     * player is alive. Set before `prepare()`, cleared on release.
     */
    private var liveGainSink: LiveGainSink? = null

    /**
     * UX12 §2: the [LiveEqSink] of the ACTIVE player's renderers factory — the
     * same factory and the same owner as [liveGainSink] (one capture hook in
     * [PlayerFactory.create] yields both), captured and cleared with it.
     */
    private var liveEqSink: LiveEqSink? = null

    /**
     * UX8 §2: the player whose renderers factory owns [liveGainSink] and
     * [liveEqSink]. The sink slots are single and every [startActive] overwrites
     * them, so a displaced player's release (the grid fade completing after the
     * preview started) must NOT null them — that is what silenced the editor's
     * volume slider (owner scenario). [stopAndRelease] nulls the sinks only for
     * their owner.
     */
    private var liveGainSinkOwner: ExoPlayer? = null

    /** UX8 §2 Phase 1: sink identity for the log. Each renderers factory owns
     *  exactly one TileGainProcessor (per-instance val), so the factory id
     *  identifies the processor that receives the PCM buffers. */
    private fun sinkDesc(s: LiveGainSink?): String =
        s?.let { "id${System.identityHashCode(it)}/${it.javaClass.simpleName}" } ?: "null"

    /** Same identity log for the [LiveEqSink] slot (UX12 §2). */
    private fun sinkDesc(s: LiveEqSink?): String =
        s?.let { "id${System.identityHashCode(it)}/${it.javaClass.simpleName}" } ?: "null"

    var onOpenEditor: ((Tile) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    // --- editor preview (U2) -------------------------------------------------
    // The editor pre-listens through the SAME machine/pool: a preview is a
    // synthetic Tile with [PREVIEW_TILE_ID], so exclusivity (U2-8: the playing
    // tile fades, the preview goes to PLAYING), focus handling, the per-tile
    // fade/gain params (UX3 §1) and the PP_EVT observer lines are identical to
    // a tile tap. Pause is a transport-level control — the 3.2 table has no
    // PAUSE row, so the machine is not touched for it.

    /** True while the editor preview clip is the active clip (U2 Play/Pause). */
    val isPreviewActive: Boolean
        get() = currentTile?.id == PREVIEW_TILE_ID

    /**
     * Start the editor preview clip [tile] (its startMs/endMs are the clip)
     * through the same machine path as a tile tap. Re-arming an active preview
     * restarts it without a fade — a crossfade would fade the preview into
     * itself.
     */
    fun startPreview(tile: Tile) {
        stopPreview()
        process(PlaybackEvent.SHORT_TAP_AVAILABLE, tile)
    }

    /** Pause the active preview (transport-level; the machine has no PAUSE row). */
    fun pausePreview() {
        if (currentTile?.id == PREVIEW_TILE_ID) currentPlayer?.pause()
    }

    /** Resume the paused preview. */
    fun resumePreview() {
        if (currentTile?.id == PREVIEW_TILE_ID) currentPlayer?.play()
    }

    /** Stop the preview without a fade (editor destroy — U2). */
    fun stopPreview() {
        val active = currentTile
        if (active == null) {
            Diagnostics.log("ux8 stopPreview: no active clip")
            return
        }
        Diagnostics.log(
            "ux8 stopPreview: active=${active.id} preview=${active.id == PREVIEW_TILE_ID}" +
                " player=id${currentPlayer?.let { System.identityHashCode(it) } ?: "null"}" +
                " sink=${sinkDesc(liveGainSink)}",
        )
        if (active.id != PREVIEW_TILE_ID) return
        // DS3 §2.1: LONG_TAP no longer stops (it opens the editor in every
        // state), so the editor's «Стоп» releases the preview player the same
        // transport-level way as pause — the 3.2 table has no stop row left.
        val from = currentState
        rampInController?.cancel()
        rampInController = null
        stopAndRelease(currentPlayer)
        currentTile = null
        currentPlayer = null
        currentState = PlaybackState.IDLE
        observer.onState(active.id, from.name, PlaybackState.IDLE.name)
        maybeReleaseFocus()
    }

    /**
     * UX8 §2 (owner scenario step 3): the editor's «Стоп» stops ANY sound
     * that is playing right now — a clip started from the grid included. Both
     * the active and the fading slots are released, the machine returns to
     * IDLE and the grid badge clears with the uiState reset. [stopPreview]
     * stays preview-only for [EditorActivity.onDestroy] and [startPreview]
     * (the Play path keeps the U2-8 crossfade: the displaced tile fades into
     * the preview instead of being cut).
     */
    fun stopActiveSound() {
        val active = currentTile
        val fading = fadingTile
        if (active == null && fading == null) {
            Diagnostics.log("ux8 stopActiveSound: no active clip")
            return
        }
        Diagnostics.log(
            "ux8 stopActiveSound: active=${active?.id}" +
                " preview=${active?.id == PREVIEW_TILE_ID} fading=${fading?.id}" +
                " player=id${currentPlayer?.let { System.identityHashCode(it) } ?: "null"}" +
                " sink=${sinkDesc(liveGainSink)}",
        )
        val from = currentState
        fadeController?.cancel()
        fadeController = null
        rampInController?.cancel()
        rampInController = null
        // The fading slot first: its player is never the sink owner (the owner
        // is the current player), so the sink survives until the active slot
        // release below nulls it.
        stopAndRelease(fadingPlayer)
        stopAndRelease(currentPlayer)
        active?.let { observer.onState(it.id, from.name, PlaybackState.IDLE.name) }
        fading?.let { observer.onState(it.id, fadingState.name, PlaybackState.IDLE.name) }
        currentTile = null
        currentPlayer = null
        currentState = PlaybackState.IDLE
        fadingTile = null
        fadingPlayer = null
        fadingState = PlaybackState.IDLE
        maybeReleaseFocus()
    }

    /**
     * UX8 §2 (owner scenario): retarget the live gain of the sound playing
     * right now, no matter where it started — the editor preview (always built
     * from the editor's draft) or the same tile's own grid clip. Returns false
     * when a DIFFERENT tile's clip plays or nothing plays; then the slider
     * only edits the draft and the next player starts with it.
     */
    fun retargetLiveGain(tileId: String, gainDbX10: Int): Boolean {
        if (currentTile?.id != PREVIEW_TILE_ID && currentTile?.id != tileId) {
            return false
        }
        val sink = liveGainSink
        if (sink == null) {
            Diagnostics.log(
                "ux8 retargetLiveGain: tile=$tileId gain=$gainDbX10 sink=null" +
                    " active=${currentTile?.id} -> no-op",
            )
            return false
        }
        sink.setGainDbX10(gainDbX10)
        Diagnostics.log(
            "ux8 retargetLiveGain: tile=$tileId gain=$gainDbX10" +
                " sink=${sinkDesc(sink)} processorTarget=${sink.liveGainDbX10}",
        )
        return true
    }

    /**
     * UX12 §2: retarget the live equalizer bands of the sound playing right
     * now — the same owner rule as [retargetLiveGain] (the editor preview or
     * the same tile's own grid clip). Returns false when a DIFFERENT tile's
     * clip plays or nothing plays; then the panel only edits the draft and the
     * next player starts with it.
     */
    fun retargetLiveEq(tileId: String, eqDbX10: IntArray): Boolean {
        if (currentTile?.id != PREVIEW_TILE_ID && currentTile?.id != tileId) {
            return false
        }
        val sink = liveEqSink
        if (sink == null) {
            Diagnostics.log(
                "ux12 retargetLiveEq: tile=$tileId bands=${eqDbX10.joinToString()}" +
                    " sink=null active=${currentTile?.id} -> no-op",
            )
            return false
        }
        sink.setEqDbX10(eqDbX10)
        Diagnostics.log(
            "ux12 retargetLiveEq: tile=$tileId bands=${eqDbX10.joinToString()}" +
                " sink=${sinkDesc(sink)}",
        )
        return true
    }

    /** The currently-active pool player (null when idle); read-only view for instrumented tests. */
    internal val activePlayer: ExoPlayer? get() = currentPlayer

    /** A short tap on a tile: start (or restart) its clip, or stop/fade it (3.2). */
    fun onTileTap(tile: Tile) {
        tapNs = SystemClock.elapsedRealtimeNanos()
        observer.onTap(tile.id)
        val event =
            if (tile.hasAudio) PlaybackEvent.SHORT_TAP_AVAILABLE
            else PlaybackEvent.SHORT_TAP_UNAVAILABLE
        process(event, tile)
    }

    // --- PLAY1 §1: transport pause / resume on a grid tile -------------------
    // The 3.2 table has no PAUSE row (the editor preview established the same
    // rule), so pause is a transport-level control: the machine keeps its
    // state, the uiState snapshot carries the flag, and the tile's round
    // button swaps pause glyph ↔ play triangle on it.

    /** True while the ACTIVE clip is transport-paused (PLAY1 §1). */
    private fun activePaused(): Boolean =
        pausedTileId != null && pausedTileId == currentTile?.id && currentPlayer != null

    /** PLAY1 §1: true when [tile]'s active clip is paused — any tap resumes it. */
    fun isPaused(tile: Tile): Boolean = activePaused() && pausedTileId == tile.id

    /**
     * PLAY1 §1: pause the active tile's clip where it stands. False when there
     * is nothing to pause: a fading clip keeps its old tap behaviour and an
     * idle or other tile's clip is untouched.
     */
    fun pauseTile(tile: Tile): Boolean {
        val player = currentPlayer
        if (player == null || currentTile?.id != tile.id) return false
        if (currentState != PlaybackState.STARTING &&
            currentState != PlaybackState.PLAYING
        ) {
            return false
        }
        if (pausedTileId != null) return false
        pausedTileId = tile.id
        player.pause()
        Diagnostics.log("play1 pauseTile: tile=${tile.id} pos=${player.currentPosition}")
        return true
    }

    /**
     * PLAY1 §1: resume the paused clip from its position. The clip-end anchor
     * is re-seeded at the resume point before the watcher's pause gate lifts,
     * so the end-fade prediction continues from where playback actually goes
     * on (a paused watcher never fires mid-pause).
     */
    fun resumeTile(tile: Tile) {
        if (pausedTileId != tile.id || currentTile?.id != tile.id) return
        val player = currentPlayer
        pausedTileId = null
        if (player != null) {
            anchorPosMs.set(player.currentPosition)
            anchorWallNs.set(SystemClock.elapsedRealtimeNanos())
            player.play()
            Diagnostics.log("play1 resumeTile: tile=${tile.id} pos=${player.currentPosition}")
        }
    }

    /** A long tap on a tile: open the editor (3.2). */
    fun onTileLongTap(tile: Tile) {
        process(PlaybackEvent.LONG_TAP, tile)
    }

    /** The app went to the background (ProcessLifecycleOwner ON_STOP) — 3.2. */
    fun onAppStopped() {
        val tile = currentTile ?: fadingTile ?: return
        process(PlaybackEvent.APP_TO_BACKGROUND, tile)
    }

    /** Release both players (activity destroy). */
    fun release() {
        fadeController?.cancel()
        rampInController?.cancel()
        clipEndFadeThread?.interrupt()
        clipEndFadeThread = null
        handler.removeCallbacks(uiTick)
        stopAndRelease(currentPlayer)
        stopAndRelease(fadingPlayer)
        currentTile = null
        currentPlayer = null
        currentState = PlaybackState.IDLE
        fadingTile = null
        fadingPlayer = null
        fadeController = null
        fadingState = PlaybackState.IDLE
        focusManager.release()
    }

    // --- state machine + effect execution -----------------------------------

    private fun process(event: PlaybackEvent, tile: Tile) {
        val fromState = stateOf(tile)
        val result = transition(fromState, event, tile.fadeOutMs)

        val oldCurrentTile = currentTile
        val oldCurrentPlayer = currentPlayer
        for (effect in result.effects) {
            when (effect) {
                PlaybackEffect.START_THIS -> startActive(tile)
                PlaybackEffect.FADE_THIS -> {
                    beginFade(
                        tile,
                        oldCurrentPlayer,
                        shortened = event == PlaybackEvent.FADE_AT_CLIP_END,
                    )
                    fadingState = result.state
                }
                PlaybackEffect.FADE_ACTIVE_OTHER -> oldCurrentTile?.let { displaceActive(it, oldCurrentPlayer) }
                PlaybackEffect.STOP_THIS -> {
                    // 3.2: STOP_THIS stops the tapped tile. A tile that reached FADING
                    // still owns the fading slot (PLAYER_ERROR / FOCUS_LOST on a fading
                    // tile; DS3 §2.1 removed LONG_TAP from the stop rows), so its stop
                    // must release the fade — not the active tile's player, which would
                    // keep fading on top.
                    if (tile.id == fadingTile?.id) {
                        stopFading()
                    } else {
                        rampInController?.cancel()
                        rampInController = null
                        stopAndRelease(oldCurrentPlayer)
                        currentTile = null
                        currentPlayer = null
                    }
                }

                PlaybackEffect.STOP_FADING_OTHER -> stopFaded()
                PlaybackEffect.OPEN_EDITOR -> onOpenEditor?.invoke(tile)
                PlaybackEffect.NOTIFY_ERROR -> onError?.invoke(tile.name)
            }
        }

        // State lines are emitted AFTER the effects: the displaced / stopped tiles
        // (FADE_ACTIVE_OTHER / STOP_FADING_OTHER) must already have emitted their
        // own lines, so the observer order follows the machine order.
        observer.onState(tile.id, fromState.name, result.state.name)
        // The active slot's state belongs to [currentTile] alone: an event on the fading
        // tile (e.g. its FADE_COMPLETED) must not clobber it to IDLE while another tile
        // keeps playing (v10 T-P4-7: B's PLAYING was clobbered to IDLE, so the next tap
        // read from=IDLE and hard-cut B instead of fading it).
        currentState = when {
            currentTile == null -> PlaybackState.IDLE
            currentTile?.id == tile.id -> result.state
            else -> currentState
        }
        maybeReleaseFocus()
    }

    /** The machine state the engine tracks for [tile]: active slot, fading slot, or IDLE. */
    private fun stateOf(tile: Tile): PlaybackState = when {
        currentTile?.id == tile.id -> currentState
        fadingTile?.id == tile.id -> fadingState
        else -> PlaybackState.IDLE
    }

    /**
     * Table 3.2 cross-tile clause for FADE_ACTIVE_OTHER: the displaced tile goes through
     * the machine (OTHER_TILE_TAPPED), so its PLAYING→FADING transition is a pure function
     * and gets its own observer line; then its effects are applied (stop the old fading
     * slot, fade this player).
     */
    private fun displaceActive(tile: Tile, player: ExoPlayer?) {
        val from = currentState
        val result = transition(from, PlaybackEvent.OTHER_TILE_TAPPED, tile.fadeOutMs)
        observer.onState(tile.id, from.name, result.state.name)
        for (effect in result.effects) {
            when (effect) {
                PlaybackEffect.STOP_FADING_OTHER -> stopFaded()
                PlaybackEffect.FADE_THIS -> {
                    beginFade(tile, player)
                    fadingState = result.state
                }
                // UX3 §1.2: the displaced tile's D = 0 stops it instantly.
                PlaybackEffect.STOP_THIS -> {
                    rampInController?.cancel()
                    rampInController = null
                    stopAndRelease(player)
                    currentTile = null
                    currentPlayer = null
                }
                else -> {}
            }
        }
    }

    /** STOP_FADING_OTHER: the fading tile's machine line (FADING→IDLE) before release. */
    private fun stopFaded() {
        fadingTile?.let { y ->
            val result = transition(fadingState, PlaybackEvent.OTHER_TILE_TAPPED, y.fadeOutMs)
            observer.onState(y.id, fadingState.name, result.state.name)
        }
        stopFading()
    }

    /** Release OS audio focus once no player (active or fading) is alive. */
    private fun maybeReleaseFocus() {
        if (currentPlayer == null && fadingPlayer == null) focusManager.release()
    }

    private fun startActive(tile: Tile) {
        // Table 3.2, FADING column, «короткий тап»: «→ STARTING с начала отрезка (этот
        // же плеер останавливается мгновенно)». The tile's own previous fade lives in
        // the fading slot; restarting the same tile must release it at once, or the
        // old fade tail keeps sounding over the fresh playback.
        if (fadingTile?.id == tile.id) stopFading()
        rampInController?.cancel()
        rampInController = null
        stopAndRelease(currentPlayer)
        // UX7 §4: clamp the stored gain into the −5…+10 dB range (belt-and-
        // braces next to the read-time clamp in TileMappers); UX7 §4.6: capture
        // the factory's gain sink so the editor can retarget it mid-play.
        // UX12 §2: the EQ bands are clamped into the ±20 dB range the same way
        // and travel to the EQ processor BEFORE the gain in the chain; the EQ
        // sink is captured next to the gain sink from the same hook.
        val player = PlayerFactory.create(
            context,
            tile.gainDbX10.coerceIn(Tunables.gainMinDbX10, Tunables.gainMaxDbX10),
            tile.eqDbX10Array().map { it.coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10) }
                .toIntArray(),
            onRenderers = {
                liveGainSink = it as? LiveGainSink
                liveEqSink = it as? LiveEqSink
            },
        )
        // UX8 §2: onRenderers ran synchronously inside create(), so the sink
        // captured above belongs to THIS player — record the ownership before
        // any release can observe it (stopAndRelease nulls the sink per owner).
        liveGainSinkOwner = player
        player.addListener(playerListener(tile, player))
        playerSeq += 1
        playerDebugHook?.invoke(player, "p$playerSeq")
        Diagnostics.log(
            "ux8 startActive: tile=${tile.id} player=id${System.identityHashCode(player)}" +
                " sink=${sinkDesc(liveGainSink)}",
        )
        val item = MediaItem.Builder()
            .setUri(tile.audioUri)
            .apply {
                if (tile.startMs != null && tile.endMs != null) {
                    setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(tile.startMs)
                            .setEndPositionMs(tile.endMs)
                            .build()
                    )
                }
            }
            .build()
        // Explicit prepare() before play(): on the MIUI wall device (and the headless instrumented
        // process), `setMediaItem` + `play()` without prepare() leaves the player in STATE_IDLE —
        // the source load is never scheduled (confirmed by the Step-4 ordering matrix: prepare 2/2
        // vs same/split/playFirst 0/2). prepare() forces the source load; play() then starts it.
        // Acquire OS audio focus before play (3.2/3.5). The player itself does not manage focus
        // (PlayerFactory sets handleAudioFocus=false); see AudioFocusManager.
        observer.onClipStart(tile.id, tile.startMs, tile.endMs)
        // UX3 §1.1: pre-set the floor amplitude before prepare() so the ramp-in
        // starts from the floor on the first audible sample (no full-volume
        // click); at A = 0 the volume stays 1.0 and no ramp runs. The gain trim
        // travels through the renderers factory (UX3 §1.3), not here. The
        // controller is created before prepare() so the preset goes through
        // FadeController — the sole `.volume` writer (gate G9).
        val rampInCtrl = if (tile.fadeInMs > 0) {
            FadeController(player, handler, onComplete = ::onFadeComplete)
        } else {
            null
        }
        rampInCtrl?.presetFloorAmplitude()
        focusManager.acquire()
        player.setMediaItem(item)
        player.prepare()
        prepareNs = SystemClock.elapsedRealtimeNanos()
        player.play()
        if (rampInCtrl != null) {
            val t0 = SystemClock.elapsedRealtimeNanos()
            observer.onFadeInStart(t0, tile.fadeInMs)
            rampInController = rampInCtrl
            rampInCtrl.startRampIn(t0, tile.fadeInMs)
        }
        currentTile = tile
        currentPlayer = player
        startUiTick()
        scheduleClipEndFadeAt(tile, player)
    }

    /** A permanent audio-focus loss (3.2 FOCUS_LOST_PERMANENT): stop the active clip. */
    private fun onAudioFocusLost() {
        val tile = currentTile ?: fadingTile ?: return
        process(PlaybackEvent.FOCUS_LOST_PERMANENT, tile)
    }

    /**
     * Move [player] into the fading slot and run its fade-out of the tile's own
     * `D` (UX3 §1.2). Two adjustments on top of the plain fade:
     *  - a re-tap during the ramp-in (UX3 §1.1) starts the fade at the current
     *    level L_cur with the shortened duration `D × (L_cur − floor) / (0 − floor)`;
     *  - `shortened` (the [PlaybackEvent.FADE_AT_CLIP_END] row) runs the fade
     *    from [clipEndFadeTriggerMs] to `End`, i.e. `clipLen − trigger`.
     */
    private fun beginFade(tile: Tile, player: ExoPlayer?, shortened: Boolean = false) {
        if (player == null) return
        Diagnostics.log(
            "ux8 beginFade: tile=${tile.id} player=id${System.identityHashCode(player)}" +
                " currentBefore=${currentTile?.id}",
        )
        stopFading()
        val ramp = rampInController
        ramp?.cancel()
        rampInController = null
        fadingTile = tile
        fadingPlayer = player
        val t0 = SystemClock.elapsedRealtimeNanos()
        var dMs = tile.fadeOutMs
        val clipLenMs = clipLenForFade(player)
        if (shortened && clipLenMs > 0) {
            val triggerMs = clipEndFadeTriggerMs(tile, clipLenMs)
            dMs = (clipLenMs - triggerMs).toInt()
        }
        val startDb = ramp?.currentLevelDb ?: 0.0
        val ctrl = FadeController(player, handler, onComplete = ::onFadeComplete)
        fadeController = ctrl
        if (startDb < 0.0) {
            dMs = FadeCurve.retapFadeDurationMs(dMs.toDouble(), startDb, Tunables.fadeFloorDb).toInt()
            ctrl.startRampOutFromLevel(t0, dMs.toDouble(), startDb)
        } else {
            ctrl.startRampOut(t0, dMs)
        }
        observer.onFadeStart(t0, dMs.toLong())
        if (currentTile?.id == tile.id) {
            currentTile = null
            currentPlayer = null
        }
        startUiTick()
    }

    private fun onFadeComplete(rampIn: Boolean) {
        if (rampIn) {
            // UX3 §1.1: the ramp ended — the clip simply runs at volume 1.0.
            observer.onFadeInEnd(SystemClock.elapsedRealtimeNanos())
            rampInController = null
            return
        }
        observer.onFadeEnd(SystemClock.elapsedRealtimeNanos())
        Diagnostics.log(
            "ux8 onFadeComplete: fading=${fadingTile?.id} current=${currentTile?.id}" +
                " player=id${currentPlayer?.let { System.identityHashCode(it) } ?: "null"}" +
                " sink=${sinkDesc(liveGainSink)}",
        )
        fadingTile?.let { tile -> process(PlaybackEvent.FADE_COMPLETED, tile) }
        stopAndRelease(fadingPlayer)
        fadingTile = null
        fadingPlayer = null
        fadeController = null
        fadingState = PlaybackState.IDLE
        maybeReleaseFocus()
    }

    private fun stopFading() {
        fadeController?.cancel()
        stopAndRelease(fadingPlayer)
        fadingTile = null
        fadingPlayer = null
        fadeController = null
        fadingState = PlaybackState.IDLE
    }

    private fun stopAndRelease(player: ExoPlayer?) {
        // release() detaches the per-player listener; no explicit removeListener needed.
        val sinkBefore = liveGainSink
        player?.stop()
        player?.release()
        // UX8 §2 (owner scenario): null the sink only when the released player
        // owns it. A displaced player (the grid clip fading out after the
        // preview started) must not kill the CURRENT player's live gain —
        // its factory's sink was already replaced by the fresh startActive.
        // UX12 §2: the EQ sink shares the same owner slot and clears with it.
        if (player != null && player === liveGainSinkOwner) {
            liveGainSink = null
            liveGainSinkOwner = null
            liveEqSink = null
        }
        Diagnostics.log(
            "ux8 stopAndRelease: player=id${player?.let { System.identityHashCode(it) } ?: "null"}" +
                " isCurrent=${player != null && player === currentPlayer}" +
                " sinkBefore=${sinkDesc(sinkBefore)}" +
                " sinkAfter=${sinkDesc(liveGainSink)}",
        )
    }

    /** Per-player listener: feeds the machine playout-start / focus / clip-ended events (4.3). */
    /**
     * Seed the watcher anchor on the main thread at playout start: the
     * (position, wall) pair is taken while the player is live, but the
     * prediction from a playout-start anchor alone carries the audio priming
     * latency — the [uiTick] loop moves the pair forward on each quantised
     * position step ([scheduleClipEndFade]).
     */
    private fun anchorClipEndFade(tile: Tile, player: ExoPlayer) {
        if (currentTile?.id != tile.id || currentPlayer !== player) return
        anchorPosMs.set(player.currentPosition)
        anchorWallNs.set(SystemClock.elapsedRealtimeNanos())
        anchoredClipLenMs = player.duration
    }

    private fun playerListener(tile: Tile, player: ExoPlayer): Player.Listener =
        object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && currentTile?.id == tile.id) {
                    anchorClipEndFade(tile, player)
                    val playoutNs = SystemClock.elapsedRealtimeNanos()
                    observer.onPlayoutStart(tile.id)
                    observer.onLatency(tapNs, playoutNs)
                    observer.onLatencyDetail(tapNs, prepareNs, readyNs, playoutNs)
                    process(PlaybackEvent.PLAYOUT_STARTED, tile)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (PlayerEvents.focusLostReason(reason)) {
                    process(PlaybackEvent.FOCUS_LOST_PERMANENT, currentTile ?: tile)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && currentTile?.id == tile.id) {
                    readyNs = SystemClock.elapsedRealtimeNanos()
                }
                if (playbackState == Player.STATE_ENDED && currentTile?.id == tile.id) {
                    process(PlaybackEvent.CLIP_ENDED, tile)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                // UX2 §2.1: a player failure must never be silent (owner B2 —
                // the preview «does not work» with no trace). Authority and
                // exception class only, never the URI; UX4 §3.1 adds the
                // sanitized message to the shared journal.
                Diagnostics.log(
                    "player error",
                    tile.audioUri?.let { Uri.parse(it) },
                    error,
                    error.message,
                )
            }
        }

    companion object {
        /**
         * The id of the editor preview clip (U2): the editor builds a synthetic
         * [Tile] with this id, so every preview goes through the same machine,
         * pool and observer lines as a tile — and the grid can tell a preview
         * apart from a real tile by id alone.
         */
        const val PREVIEW_TILE_ID = "editor-preview"

        /**
         * Pure state tracking: the engine's `currentState` after a transition. Extracted so the
         * JVM test can verify the full tap → PLAYOUT_STARTED → APP_TO_BACKGROUND sequence
         * without an Android runtime.
         */
        fun trackState(hasTile: Boolean, currentState: PlaybackState, resultState: PlaybackState): PlaybackState =
            when {
                !hasTile -> PlaybackState.IDLE
                else -> resultState
            }

        /**
         * Debug-only per-player attach hook (gate G6): `null` in release, so the release build
         * never references a debug class. The debug build installs a Media3 [EventLogger] plus a
         * `PP_EVT` [Player.Listener] (see `src/debug`, wired by `DebugInitProvider`). One concern,
         * one mechanism (G9) — the same pattern as [RenderersFactoryProvider] /
         * [PlaybackEventObserverProvider].
         */
        @Volatile
        var playerDebugHook: ((ExoPlayer, String) -> Unit)? = null
    }
}
