package io.github.alexolvin.partypad.domain

import java.text.BreakIterator

/**
 * Extended grapheme-cluster operations (3.3.2: the name limit is 20 *graphemes*,
 * not chars). Uses [BreakIterator] (java.text — not android.*, so G11-clean).
 *
 * Counts by user-perceived characters, so a ZWJ emoji family, a flag, or a
 * base+combining-diacritic sequence each count as one.
 *
 * Pure Kotlin — no android.* (gate G11).
 */
object Graphemes {

    /** Number of extended grapheme clusters in [s]. */
    fun count(s: String): Int {
        if (s.isEmpty()) return 0
        val it = BreakIterator.getCharacterInstance()
        it.setText(s)
        var n = 0
        var boundary = it.first()
        while (boundary != BreakIterator.DONE) {
            val next = it.next()
            if (next == BreakIterator.DONE) break
            n++
            boundary = next
        }
        return n
    }

    /** The prefix of [s] containing at most [limit] graphemes. */
    fun limit(s: String, limit: Int): String {
        if (limit <= 0) return ""
        val it = BreakIterator.getCharacterInstance()
        it.setText(s)
        var n = 0
        var boundary = it.first()
        while (boundary != BreakIterator.DONE) {
            val next = it.next()
            if (next == BreakIterator.DONE || n >= limit) break
            n++
            boundary = next
        }
        return s.substring(0, boundary)
    }
}
