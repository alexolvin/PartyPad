package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.Tunables

/**
 * A time value in milliseconds. Accepts both colon (`m:ss[.d]`) and digit-only
 * (`ss`, `mss`, `mss.d`) input forms. The colon is unreachable on a numeric
 * keyboard, so the digit-only forms are first-class (owner decision 2026-12-04).
 *
 * Grammar (parsed from a trimmed string):
 * - empty → [ZERO]
 * - `ss` (2 digits) → 0 min, ss sec
 * - `mss` (3+ digits, no colon/dot) → last 2 = sec, rest = min
 * - `ss.d` / `mss.d` (dot, no colon) → digit-only + one tenths digit
 * - `m:ss` (colon) → m min, ss sec
 * - `m:ss.d` (colon + dot) → m min, ss sec, d tenths
 *
 * Seconds must be 0..59. Anything else is invalid → [parse] returns null.
 *
 * Pure Kotlin — no android.* (gate G11); all constants from [Tunables] (gate G1).
 */
data class TimeCode(val ms: Long) {

    /**
     * Format as `m:ss.d` ALWAYS (UX2 §3.6.3: the read-only time label above each
     * waveform handle). Unlike [format] the tenths digit is always shown, so the
     * label does not jump between two widths while a handle is dragged.
     */
    fun formatTenths(): String {
        val totalSeconds = ms / Tunables.msPerSecond
        val minutes = totalSeconds / Tunables.secondsPerMinute
        val seconds = totalSeconds % Tunables.secondsPerMinute
        val tenths = (ms % Tunables.msPerSecond) / Tunables.msPerTenth
        return "$minutes:" + seconds.toString().padStart(Tunables.timeCodeSecondsDigits, '0') +
            "." + tenths
    }

    /**
     * This value quantized to whole tenths of a second — exactly what
     * [formatTenths] displays (the tenths digit truncates the remainder).
     * UX7 §2: the clip duration is computed from the quantized Start/End, so
     * «Конец − Начало» always equals the difference of the two displayed labels.
     */
    fun quantizedMs(): Long = ms - (ms % Tunables.msPerTenth)

    /** Format as `m:ss`, or `m:ss.d` when a non-zero tenths digit is present. */
    fun format(): String {
        val totalSeconds = ms / Tunables.msPerSecond
        val minutes = totalSeconds / Tunables.secondsPerMinute
        val seconds = totalSeconds % Tunables.secondsPerMinute
        val tenths = (ms % Tunables.msPerSecond) / Tunables.msPerTenth
        val base = "$minutes:" + seconds.toString().padStart(Tunables.timeCodeSecondsDigits, '0')
        return if (tenths == 0L) base else "$base.$tenths"
    }

    companion object {
        val ZERO = TimeCode(0L)

        /** Parse a user time string; null when invalid, [ZERO] for empty input. */
        fun parse(input: String): TimeCode? {
            val s = input.trim()
            if (s.isEmpty()) return ZERO

            // Colon form: m:ss or m:ss.d
            if (s.contains(':')) {
                val sep = s.indexOf(':')
                if (sep < 1) return null
                val minPart = s.substring(0, sep)
                if (minPart.isEmpty() || !minPart.all(::isDigit)) return null
                val (secStr, tenthsStr) = splitTenths(s.substring(sep + 1)) ?: return null
                if (secStr.length != Tunables.timeCodeSecondsDigits || !secStr.all(::isDigit)) return null
                val sec = secStr.toInt()
                if (sec !in 0 until Tunables.secondsPerMinute) return null
                var ms = minPart.toLong() * Tunables.secondsPerMinute * Tunables.msPerSecond
                ms += sec.toLong() * Tunables.msPerSecond
                if (tenthsStr != null) {
                    val t = tenthsStr[0]
                    if (!isDigit(t)) return null
                    ms += (t - '0').toLong() * Tunables.msPerTenth
                }
                return TimeCode(ms)
            }

            // Digit-only (with or without a single tenths dot): ss, mss, ss.d, mss.d
            val (intPart, tenthsStr) = splitTenths(s) ?: return null
            if (intPart.isEmpty() || !intPart.all(::isDigit)) return null
            val (minutes, seconds) = parseDigits(intPart) ?: return null
            var ms = minutes * Tunables.secondsPerMinute * Tunables.msPerSecond
            ms += seconds.toLong() * Tunables.msPerSecond
            if (tenthsStr != null) {
                ms += (tenthsStr[0] - '0').toLong() * Tunables.msPerTenth
            }
            return TimeCode(ms)
        }

        /**
         * Digit-only (no colon): 1–2 digits → 0 min, N sec; 3+ digits → last 2 = sec,
         * rest = min. Returns (minutes, seconds) or null if seconds > 59.
         */
        private fun parseDigits(s: String): Pair<Long, Int>? {
            val (minStr, secStr) = when {
                s.length <= Tunables.timeCodeSecondsDigits ->
                    Pair("", s.padStart(Tunables.timeCodeSecondsDigits, '0'))
                else ->
                    Pair(
                        s.substring(0, s.length - Tunables.timeCodeSecondsDigits),
                        s.substring(s.length - Tunables.timeCodeSecondsDigits),
                    )
            }
            val sec = secStr.toInt()
            if (sec !in 0 until Tunables.secondsPerMinute) return null
            val min = if (minStr.isEmpty()) 0L else minStr.toLong()
            return Pair(min, sec)
        }

        private fun isDigit(c: Char): Boolean = c in '0'..'9'

        /** Split `X[.d]` into (X, optional single digit d); null if the decimal part
         *  is present but is not exactly one digit. */
        private fun splitTenths(rest: String): Pair<String, String?>? {
            val dot = rest.indexOf('.')
            if (dot < 0) return Pair(rest, null)
            val tenths = rest.substring(dot + 1)
            if (tenths.length != 1) return null
            return Pair(rest.substring(0, dot), tenths)
        }
    }
}
