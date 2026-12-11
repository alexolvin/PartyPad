package io.github.alexolvin.partypad.audio

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * OS audio focus for the playback engine (3.5 «audio focus on»).
 *
 * The engine holds focus for the duration of playback and reports a permanent loss to the
 * caller (which stops the active clip — the 3.2 FOCUS_LOST_PERMANENT row). The [ExoPlayer]
 * itself is built with `handleAudioFocus=false` (see [PlayerFactory]) so it does NOT self-pause
 * when a background (headless) process is denied focus — that denial would otherwise surface as
 * a no-playout (the P4 isolation: `handleAudioFocus=true` + denied focus → `playWhenReady=false`
 * `reason=INTERNAL` within ~9 ms of `play()`). With the player's own focus handling off, focus is
 * managed here, explicitly, through [AudioManager].
 *
 * Becoming-noisy is still handled by the player (PlayerFactory sets
 * `setHandleAudioBecomingNoisy(true)`), so this class only manages the focus request/release and
 * the loss callback. All calls are on the application main thread.
 */
class AudioFocusManager(
    context: Context,
    private val onFocusLost: () -> Unit,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var request: AudioFocusRequest? = null

    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> onFocusLost()
            else -> Unit
        }
    }

    /** Acquire focus (idempotent). Call before starting playback. */
    fun acquire() {
        if (request != null) return
        val attrs = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(listener)
            .build()
        audioManager.requestAudioFocus(req)
        request = req
    }

    /** Release focus (idempotent). Call when playback has fully stopped. */
    fun release() {
        request?.let { audioManager.abandonAudioFocusRequest(it) }
        request = null
    }
}
