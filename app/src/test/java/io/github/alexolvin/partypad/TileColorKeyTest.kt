package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.domain.TileColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * DS2 §3.3: the storage key contract of the eight-colour palette — every
 * entry round-trips through its lowercase key, the DS1 migration table is
 * gone (violet/teal/green/red are their own colours now), and an unknown key
 * (e.g. `indigo` from an old palette, or a `.ppad` written by a future
 * palette) imports as GREY instead of throwing.
 */
class TileColorKeyTest {

    @Test
    fun everyEntryRoundTripsThroughItsKey() {
        for (color in TileColor.entries) {
            assertSame(color, TileColor.fromKey(color.key))
        }
    }

    @Test
    fun unknownKeyImportsAsGrey() {
        assertSame(TileColor.GREY, TileColor.fromKey("magenta"))
        assertSame(TileColor.GREY, TileColor.fromKey(""))
    }

    @Test
    fun entriesAreTheEightDs2ColoursInOwnerOrder() {
        // DS2 §3.3: голубой, розовый, оранжевый, серый (столбец 1) и
        // фиолетовый, бирюзовый, зелёный, красный (столбец 2).
        assertEquals(
            listOf(
                TileColor.BLUE, TileColor.PINK, TileColor.ORANGE, TileColor.GREY,
                TileColor.VIOLET, TileColor.TEAL, TileColor.GREEN, TileColor.RED,
            ),
            TileColor.entries,
        )
    }

    @Test
    fun oldPaletteKeysAreTheirOwnColoursAndIndigoFallsToGrey() {
        // DS2 §3.3: no data migration — violet/teal/green/red are valid keys
        // of the new palette; indigo is unknown and imports as GREY. The Room
        // V6→V7 rewrite is historical and stays untouched.
        assertSame(TileColor.VIOLET, TileColor.fromKey("violet"))
        assertSame(TileColor.TEAL, TileColor.fromKey("teal"))
        assertSame(TileColor.GREEN, TileColor.fromKey("green"))
        assertSame(TileColor.RED, TileColor.fromKey("red"))
        assertSame(TileColor.GREY, TileColor.fromKey("indigo"))
    }
}