package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.AppBackground
import io.github.alexolvin.partypad.config.BackgroundChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * BG2 §1/§2: the key contract of the two owner choices — a `disk:<name>` key
 * round-trips through [AppBackground.fromKey] (a legal name: non-empty,
 * bounded, no path separator or extension dot; anything else falls back to
 * `color:auto`) and a `custom:#RRGGBB` key round-trips as the exact sRGB
 * colour (lowercase input normalises to the uppercase key; a malformed hex or
 * a wrong length falls back). The DS4 §4 forms — `color:`, `image:` and the
 * legacy bare colour keys — keep their behaviour.
 */
class AppBackgroundKeyTest {

    @Test
    fun diskKeyRoundTripsThroughFromKey() {
        val background = AppBackground.Disk("vacation-sunset")
        assertEquals("disk:vacation-sunset", background.key)
        assertEquals(background, AppBackground.fromKey(background.key))
        assertEquals("vacation-sunset", AppBackground.diskNameOf(background.key))
    }

    @Test
    fun illegalDiskNamesFallBackToAuto() {
        // Empty, over the 96-char bound, and every separator the zip-slip rule
        // rejects ('/', '\\', ':') plus the extension dot — the key never
        // carries an extension.
        val tooLong = "x".repeat(AppBackground.MAX_DISK_NAME_LENGTH + 1)
        for (key in listOf("disk:", "disk:$tooLong", "disk:a/b", "disk:a\\b", "disk:a:b", "disk:a.jpg")) {
            assertSame(BackgroundChoice.AUTO, (AppBackground.fromKey(key) as AppBackground.Color).choice)
            assertNull(AppBackground.diskNameOf(key))
        }
    }

    @Test
    fun customKeyRoundTripsThroughFromKey() {
        val background = AppBackground.Custom(0x1A2B3CL)
        assertEquals("custom:#1A2B3C", background.key)
        assertEquals(background, AppBackground.fromKey(background.key))
        // Lowercase input parses to the same colour; its key is the uppercase
        // form, so the second round-trip is stable.
        assertEquals(background, AppBackground.fromKey("custom:#1a2b3c"))
        assertEquals(AppBackground.Custom(0xFFFFFFL), AppBackground.fromKey("custom:#ffffff"))
    }

    @Test
    fun malformedCustomKeysFallBackToAuto() {
        // A wrong length (too short / too long) or a non-hex body — including
        // the empty body — falls back to `color:auto` (DS4 §4).
        for (key in listOf("custom:#1A2B3", "custom:#1A2B3CD", "custom:#ZZZZZZ", "custom:#")) {
            assertSame(BackgroundChoice.AUTO, (AppBackground.fromKey(key) as AppBackground.Color).choice)
        }
    }

    @Test
    fun ds4FormsKeepTheirBehaviour() {
        // DS4 §4 regression: colour keys, image indices, the legacy bare keys
        // and the unknown/null fallback are untouched by BG2.
        assertEquals(AppBackground.Color(BackgroundChoice.NAVY), AppBackground.fromKey("color:navy"))
        assertEquals(AppBackground.Image(3), AppBackground.fromKey("image:3"))
        assertSame(BackgroundChoice.AUTO, (AppBackground.fromKey("image:6") as AppBackground.Color).choice)
        assertEquals(AppBackground.Color(BackgroundChoice.WHITE), AppBackground.fromKey("white"))
        assertSame(BackgroundChoice.AUTO, (AppBackground.fromKey("nonsense") as AppBackground.Color).choice)
        assertSame(BackgroundChoice.AUTO, (AppBackground.fromKey(null) as AppBackground.Color).choice)
    }

    @Test
    fun normalizeKeyCanonicalisesEveryForm() {
        assertEquals("color:white", AppBackground.normalizeKey("white"))
        assertEquals("color:auto", AppBackground.normalizeKey("nonsense"))
        assertEquals("color:auto", AppBackground.normalizeKey(null))
        assertEquals("image:2", AppBackground.normalizeKey("image:2"))
        assertEquals("disk:sunset", AppBackground.normalizeKey("disk:sunset"))
        assertEquals("custom:#0A1B2C", AppBackground.normalizeKey("custom:#0a1b2c"))
    }
}