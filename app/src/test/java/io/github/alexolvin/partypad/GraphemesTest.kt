package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.Graphemes
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-P1-4: the 20-grapheme name limit is counted by extended grapheme clusters,
 * not chars — Latin, Cyrillic, ZWJ emoji, flags, combining diacritics.
 */
class GraphemesTest {

    private val limit = Tunables.maxNameGraphemes

    @Test
    fun latin_countsPerChar() {
        assertEquals(5, Graphemes.count("Hello"))
        assertEquals(0, Graphemes.count(""))
        assertEquals(20, Graphemes.count("a".repeat(20)))
        assertEquals(21, Graphemes.count("a".repeat(21)))
    }

    @Test
    fun cyrillic_countsPerChar() {
        assertEquals(6, Graphemes.count("Привет"))
        assertEquals(20, Graphemes.count("а".repeat(20)))
    }

    @Test
    fun zwjEmoji_familyIsOneGrapheme() {
        // Man + ZWJ + Woman + ZWJ + Girl + ZWJ + Boy = one family cluster.
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66"
        assertEquals(1, Graphemes.count(family))
    }

    @Test
    fun flagIsOneGrapheme() {
        // Two regional indicators (RU) = one flag cluster.
        val flag = "\uD83C\uDDF7\uD83C\uDDFA"
        assertEquals(1, Graphemes.count(flag))
    }

    @Test
    fun combiningDiacritics_isOneGrapheme() {
        // "e" + combining acute (U+0301) = one cluster.
        val decomposed = "e\u0301"
        assertEquals(1, Graphemes.count(decomposed))
        // "cafe" + combining acute on the final e = 4 graphemes (same as "café").
        assertEquals(4, Graphemes.count("caf" + "e\u0301"))
        assertEquals(4, Graphemes.count("caf\u00E9"))
    }

    @Test
    fun mixed_countsGraphemesNotChars() {
        // "a" + flag + "b" = 3 graphemes but 6 code units (surrogate pairs).
        val flag = "\uD83C\uDDF7\uD83C\uDDFA"
        val s = "a" + flag + "b"
        assertEquals(3, Graphemes.count(s))
    }

    @Test
    fun limit_isByGraphemes() {
        // 25 plain Latin: limit to 20 keeps 20.
        assertEquals(20, Graphemes.limit("a".repeat(25), limit).length)
        // 25 single grapheme (family) clusters: limit keeps 20 clusters.
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals(limit, Graphemes.count(Graphemes.limit(family.repeat(25), limit)))
        // Exactly 20 graphemes is unchanged by the limit.
        val exact = "x".repeat(limit)
        assertEquals(exact, Graphemes.limit(exact, limit))
        // 20 graphemes of a flag: limit keeps all 20, and 19 drops the last.
        val flag = "\uD83C\uDDF7\uD83C\uDDFA"
        assertEquals(limit, Graphemes.count(Graphemes.limit(flag.repeat(limit), limit)))
        assertEquals(limit - 1, Graphemes.count(Graphemes.limit(flag.repeat(limit), limit - 1)))
    }
}
