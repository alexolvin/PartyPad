package io.github.alexolvin.partypad.domain

/** Tile playback state (3.2). */
enum class PlaybackState { IDLE, STARTING, PLAYING, FADING }

val PlaybackState.isActive: Boolean
    get() = this == PlaybackState.STARTING || this == PlaybackState.PLAYING

val PlaybackState.isFading: Boolean
    get() = this == PlaybackState.FADING

/**
 * The UI-facing playback snapshot (3.6): the single source the grid's animation
 * overlay draws from — the UI only displays it (no parallel «играет» flags). The
 * playback engine publishes it on every [io.github.alexolvin.partypad.config.Tunables.uiTickMs]
 * while a clip is active; IDLE means "no overlay".
 *
 * @param tileId the tile the overlay belongs to (null when idle)
 * @param state the machine state to display
 * @param paused PLAY1 §1: the active clip is transport-paused — the 3.2 table
 * has no PAUSE row, so pause lives at the transport level (as for the editor
 * preview) and the machine state keeps PLAYING/STARTING. The tile's round
 * button then shows the play triangle and any tap resumes the clip from its
 * position.
 * @param progress position / clip length, 0..1 — the progress-arc sweep fraction
 * @param overlayAlpha overlay opacity: 1 while active, the current fade volume while FADING (3.6)
 * @param phase pulse/spin phase 0..1, period = [io.github.alexolvin.partypad.config.Tunables.pulsePeriodMs]
 */
data class PlaybackUiState(
    val tileId: String? = null,
    val state: PlaybackState = PlaybackState.IDLE,
    val paused: Boolean = false,
    val progress: Float = 0f,
    val overlayAlpha: Float = 1f,
    val phase: Float = 0f,
)

/**
 * Events that drive the machine (rows of the 3.2 table).
 *
 * The two "short tap" variants split the table's "трек доступен / трека нет"
 * condition into distinct events so the transition stays a pure function of
 * (state, event).
 */
enum class PlaybackEvent {
    SHORT_TAP_AVAILABLE,
    SHORT_TAP_UNAVAILABLE,
    LONG_TAP,
    PLAYOUT_STARTED,
    CLIP_ENDED,
    FADE_COMPLETED,
    PLAYER_ERROR,
    APP_TO_BACKGROUND,
    FOCUS_LOST_PERMANENT,

    /**
     * Another tile was short-tapped while this tile is active / fading. The table 3.2
     * row «короткий тап, трек доступен» carries the cross-tile clause in one cell
     * («текущая STARTING/PLAYING → FADING; текущая FADING → немедленный stop → IDLE»);
     * this event is that clause as a per-tile transition, so the displaced tile's
     * PLAYING→FADING (and the stopped fading tile's →IDLE) go through the pure machine
     * and get their own observer state line.
     */
    OTHER_TILE_TAPPED,

    /**
     * The playback position reached `End − D` (UX3 §1.2: «конец отрезка — тоже
     * затухание»): the active tile starts its fade-out of its own per-tile `D`, so
     * the fade ends exactly at `End`. The engine fires this when the tile's
     * fade-out duration is > 0; with `D = 0` the clip simply ends at `End`
     * ([CLIP_ENDED]).
     */
    FADE_AT_CLIP_END,
}

/**
 * Engine-facing effects of a transition. The transition itself already sets
 * this tile's new [PlaybackState]; the effects are commands the playback engine
 * (P4) applies. Cross-tile effects target the *other* tile the engine currently
 * tracks as active / fading — which is how the "≤1 active + ≤1 fading" invariant
 * (3.2) is maintained by a per-tile pure function.
 */
enum class PlaybackEffect {
    START_THIS,
    FADE_THIS,
    STOP_THIS,
    FADE_ACTIVE_OTHER,
    STOP_FADING_OTHER,
    OPEN_EDITOR,
    NOTIFY_ERROR,
}

/** A transition result: this tile's new [state] and the [effects] for the engine. */
data class Transition(val state: PlaybackState, val effects: List<PlaybackEffect>)

/**
 * Pure playback state machine (3.2): `(state, event, fadeOutMs) -> (state, effects)`.
 *
 * Encodes the 3.2 table exactly. The only additions beyond the table's cell text
 * are the cross-tile effects that the table's global invariant requires:
 *  - starting a new active tile (IDLE/FADING + tap) fades the current active tile
 *    and stops the current fading tile;
 *  - turning a PLAYING tile into FADING (tap or going to background) stops the
 *    current fading tile, so "≤1 active + ≤1 fading" always holds;
 *  - UX3 §1.2: with the tile's own `D = 0` the fade-out is skipped entirely — a
 *    tap, a background move or another tile's tap stops the active tile at once
 *    (PLAYING → IDLE, no FADING, no fade_start).
 *
 * Pure Kotlin — no android.* (gate G11).
 */
object PlaybackStateMachine {

    /**
     * @param fadeOutMs the tapped / displaced tile's own fade-out duration
     *  (UX3 §1.2): `<= 0` selects the instant-stop rows instead of FADING.
     */
    fun transition(state: PlaybackState, event: PlaybackEvent, fadeOutMs: Int): Transition =
        when (state) {
        PlaybackState.IDLE -> when (event) {
            // STOP_FADING_OTHER first (release the old fading slot), then
            // FADE_ACTIVE_OTHER (move the old active player into the fading slot),
            // then START_THIS — startActive() releases currentPlayer, so it must run
            // AFTER the active player has been moved into the fading slot, or the
            // crossfade fades an already-released player (v9 T-P4-7: hard cut).
            PlaybackEvent.SHORT_TAP_AVAILABLE -> Transition(
                PlaybackState.STARTING,
                listOf(
                    PlaybackEffect.STOP_FADING_OTHER,
                    PlaybackEffect.FADE_ACTIVE_OTHER,
                    PlaybackEffect.START_THIS,
                ),
            )

            PlaybackEvent.SHORT_TAP_UNAVAILABLE -> Transition(
                PlaybackState.IDLE,
                listOf(PlaybackEffect.OPEN_EDITOR),
            )

            PlaybackEvent.LONG_TAP -> Transition(PlaybackState.IDLE, listOf(PlaybackEffect.OPEN_EDITOR))

            else -> Transition(PlaybackState.IDLE, emptyList())
        }

        PlaybackState.STARTING -> when (event) {
            // DS3 §2.1: «Долгий тап» opens the editor in EVERY state (table 3.2)
            // and playback continues — the long tap is no longer a stop.
            PlaybackEvent.LONG_TAP -> Transition(PlaybackState.STARTING, listOf(PlaybackEffect.OPEN_EDITOR))
            PlaybackEvent.PLAYOUT_STARTED -> Transition(PlaybackState.PLAYING, emptyList())
            PlaybackEvent.PLAYER_ERROR -> Transition(
                PlaybackState.IDLE,
                listOf(PlaybackEffect.STOP_THIS, PlaybackEffect.NOTIFY_ERROR),
            )

            PlaybackEvent.APP_TO_BACKGROUND -> Transition(PlaybackState.IDLE, listOf(PlaybackEffect.STOP_THIS))
            PlaybackEvent.FOCUS_LOST_PERMANENT -> Transition(
                PlaybackState.IDLE,
                listOf(PlaybackEffect.STOP_THIS),
            )

            // Cross-tile clause: another tile's tap fades this (still active)
            // tile — or, with D = 0 (UX3 §1.2), stops it instantly.
            PlaybackEvent.OTHER_TILE_TAPPED ->
                if (fadeOutMs <= 0) {
                    Transition(PlaybackState.IDLE, listOf(PlaybackEffect.STOP_THIS))
                } else {
                    Transition(
                        PlaybackState.FADING,
                        listOf(PlaybackEffect.STOP_FADING_OTHER, PlaybackEffect.FADE_THIS),
                    )
                }

            // UX3 §1.2: a clip shorter than its own fade-out reaches `End − D`
            // (or `Start + A`, shortened) while still starting — fade anyway.
            PlaybackEvent.FADE_AT_CLIP_END -> Transition(
                PlaybackState.FADING,
                listOf(PlaybackEffect.STOP_FADING_OTHER, PlaybackEffect.FADE_THIS),
            )

            else -> Transition(PlaybackState.STARTING, emptyList())
        }

        PlaybackState.PLAYING -> when (event) {
            // STOP_FADING_OTHER must run BEFORE FADE_THIS: beginFade moves this tile's
            // player into the single fading slot, so a later stopFading() would cancel
            // and release the fade we just started. The engine applies effects in list
            // order (the table's effect set is order-free).
            // UX3 §1.2: a re-tap, a background move or another tile's tap starts the
            // tile's own fade-out — with D = 0 there is no fade at all: the tile
            // stops at once (PLAYING → IDLE, no FADING, no fade_start).
            PlaybackEvent.SHORT_TAP_AVAILABLE,
            PlaybackEvent.APP_TO_BACKGROUND,
            PlaybackEvent.OTHER_TILE_TAPPED,
            ->
                if (fadeOutMs <= 0) {
                    Transition(PlaybackState.IDLE, listOf(PlaybackEffect.STOP_THIS))
                } else {
                    Transition(
                        PlaybackState.FADING,
                        listOf(PlaybackEffect.STOP_FADING_OTHER, PlaybackEffect.FADE_THIS),
                    )
                }

            // DS3 §2.1: long tap on a playing tile opens the editor and the tile
            // keeps playing (state unchanged, no STOP_THIS).
            PlaybackEvent.LONG_TAP -> Transition(PlaybackState.PLAYING, listOf(PlaybackEffect.OPEN_EDITOR))
            PlaybackEvent.CLIP_ENDED -> Transition(PlaybackState.IDLE, emptyList())
            PlaybackEvent.PLAYER_ERROR -> Transition(
                PlaybackState.IDLE,
                listOf(PlaybackEffect.STOP_THIS, PlaybackEffect.NOTIFY_ERROR),
            )

            PlaybackEvent.FOCUS_LOST_PERMANENT -> Transition(
                PlaybackState.IDLE,
                listOf(PlaybackEffect.STOP_THIS),
            )

            // UX3 §1.2: position reached `End − D` — the fade-out of the tile's own
            // `D`, ending exactly at `End`.
            PlaybackEvent.FADE_AT_CLIP_END -> Transition(
                PlaybackState.FADING,
                listOf(PlaybackEffect.STOP_FADING_OTHER, PlaybackEffect.FADE_THIS),
            )

            else -> Transition(PlaybackState.PLAYING, emptyList())
        }

        PlaybackState.FADING -> when (event) {
            // Restart from the beginning; the same player stops its fade instantly.
            // FADE_ACTIVE_OTHER before START_THIS: beginFade moves the current active
            // player into the fading slot (and its internal stopFading releases this
            // tile's own old player), so startActive's release of currentPlayer can
            // never kill a player the crossfade still owes a fade to.
            PlaybackEvent.SHORT_TAP_AVAILABLE -> Transition(
                PlaybackState.STARTING,
                listOf(PlaybackEffect.FADE_ACTIVE_OTHER, PlaybackEffect.START_THIS),
            )

            // DS3 §2.1: long tap on a fading tile opens the editor; the fade tail
            // keeps running (state unchanged, no STOP_THIS).
            PlaybackEvent.LONG_TAP -> Transition(PlaybackState.FADING, listOf(PlaybackEffect.OPEN_EDITOR))
            PlaybackEvent.CLIP_ENDED -> Transition(PlaybackState.IDLE, emptyList())
            PlaybackEvent.FADE_COMPLETED -> Transition(PlaybackState.IDLE, emptyList())
            PlaybackEvent.PLAYER_ERROR -> Transition(
                PlaybackState.IDLE,
                listOf(PlaybackEffect.STOP_THIS, PlaybackEffect.NOTIFY_ERROR),
            )

            PlaybackEvent.FOCUS_LOST_PERMANENT -> Transition(
                PlaybackState.IDLE,
                listOf(PlaybackEffect.STOP_THIS),
            )

            // Cross-tile clause: another tile's tap stops this fading tile instantly.
            PlaybackEvent.OTHER_TILE_TAPPED -> Transition(PlaybackState.IDLE, emptyList())

            // APP_TO_BACKGROUND ("продолжает") and the "—" cells stay FADING.
            else -> Transition(PlaybackState.FADING, emptyList())
        }
    }
}
