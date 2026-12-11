package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.Tunables

/**
 * A field-level Start/End error (3.3.5), keyed so the UI can localize the message
 * shown under the offending field (ru + en, T-P3-8). Pure Kotlin (gate G11).
 */
enum class ClipError {
    /** The text does not match the `m:ss` / `m:ss.d` grammar. */
    INVALID_FORMAT,

    /** `start >= end`. Reported on the Start field. */
    START_NOT_LESS_THAN_END,

    /** `end` is past the end of the file. Reported on the End field. */
    END_EXCEEDS_DURATION,

    /** `end - start < minClip`. Reported on the End field. */
    CLIP_TOO_SHORT,
}

/**
 * Result of [ClipValidator.validate]: the resolved `start`/`end` in ms plus the
 * per-field error (null = that field is OK). [endMs] is null only when the End
 * field is empty and the file has no known duration (open-ended clip).
 */
data class ClipValidation(
    val startMs: Long,
    val endMs: Long?,
    val startError: ClipError?,
    val endError: ClipError?,
) {
    val ok: Boolean
        get() = startError == null && endError == null
}

/**
 * Start/End validation (3.3.5): `0 <= start < end <= duration` and
 * `end - start >= minClip` ([Tunables.minClipMs]). An empty Start means the start
 * of the file (0); an empty End means the end of the file ([durationMs]).
 * [durationMs] may be null (no track bound) — then the duration and clip-length
 * bounds are not enforced. Pure Kotlin (gate G11).
 */
object ClipValidator {

    fun validate(startText: String, endText: String, durationMs: Long?): ClipValidation {
        val startEmpty = startText.trim().isEmpty()
        val endEmpty = endText.trim().isEmpty()

        val startMs: Long
        var startError: ClipError? = null
        if (startEmpty) {
            startMs = 0L
        } else {
            val p = TimeCode.parse(startText)
            if (p == null) {
                startMs = 0L
                startError = ClipError.INVALID_FORMAT
            } else {
                startMs = p.ms
            }
        }

        val endMs: Long?
        var endError: ClipError? = null
        if (endEmpty) {
            endMs = durationMs
        } else {
            val p = TimeCode.parse(endText)
            if (p == null) {
                endMs = null
                endError = ClipError.INVALID_FORMAT
            } else {
                endMs = p.ms
            }
        }

        // Relationship checks only when both fields parse (no format error).
        if (startError == null && endError == null) {
            val resolvedEnd = endMs ?: durationMs
            if (resolvedEnd != null) {
                when {
                    durationMs != null && resolvedEnd > durationMs ->
                        endError = ClipError.END_EXCEEDS_DURATION
                    startMs >= resolvedEnd ->
                        startError = ClipError.START_NOT_LESS_THAN_END
                    resolvedEnd - startMs < Tunables.minClipMs ->
                        endError = ClipError.CLIP_TOO_SHORT
                }
            }
        }
        return ClipValidation(startMs, endMs, startError, endError)
    }
}
