package io.github.alexolvin.partypad.domain

import io.github.alexolvin.partypad.config.Tunables
import java.text.BreakIterator

/**
 * Name-length rule (3.3.2, D9): the limit is counted in **graphemes** (user-perceived
 * characters), not UTF-16 chars — so an emoji pair is one unit. [BreakIterator]
 * (java.text, not android.*) gives the grapheme boundaries. Pure Kotlin (gate G11).
 */
object NameLimit {

    val maxGraphemes: Int
        get() = Tunables.maxNameGraphemes

    /** The number of graphemes in [s]. */
    fun count(s: String): Int {
        if (s.isEmpty()) return 0
        val it = BreakIterator.getCharacterInstance()
        it.setText(s)
        var n = 0
        var pos = it.first()
        while (pos != BreakIterator.DONE) {
            val next = it.next()
            if (next == BreakIterator.DONE) break
            n++
            pos = next
        }
        return n
    }

    /** True when [s] has at most [maxGraphemes] graphemes (3.3.2). */
    fun fits(s: String): Boolean = count(s) <= maxGraphemes

    /** Cut [s] to at most [maxGraphemes] graphemes (never crosses a grapheme). */
    fun truncate(s: String): String {
        if (s.isEmpty()) return s
        val it = BreakIterator.getCharacterInstance()
        it.setText(s)
        var n = 0
        var pos = it.first()
        while (pos != BreakIterator.DONE) {
            val next = it.next()
            if (next == BreakIterator.DONE) break
            n++
            pos = next
            if (n == maxGraphemes) return s.substring(0, pos)
        }
        return s
    }
}
