package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.domain.TimeCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * T-P1-3: TimeCode parse/format — a table of 40+ cases (valid, 0:00, 599:59.9,
 * whitespace, 1:60, -1:00, 1:5, 1:05.25, empty), plus format and round-trip.
 */
class TimeCodeTest {

    // (input, expectedMs); null expectedMs == invalid.
    private val table = listOf(
        // valid — colon m:ss
        "0:00" to 0L,
        "0:01" to 1000L,
        "0:10" to 10000L,
        "0:59" to 59000L,
        "1:00" to 60000L,
        "1:05" to 65000L,
        "1:59" to 119000L,
        "2:30" to 150000L,
        "3:07" to 187000L,
        "10:00" to 600000L,
        "12:34.5" to 754500L,
        "60:00" to 3600000L,
        "100:00" to 6000000L,
        // valid — colon + tenths
        "0:00.1" to 100L,
        "0:00.9" to 900L,
        "0:00.0" to 0L,
        "1:05.0" to 65000L,
        "1:05.5" to 65500L,
        "599:59.9" to 35999900L,
        "99:59.9" to 5999900L,
        // valid — digit-only ss (1-2 digits)
        "1" to 1000L,
        "00" to 0L,
        "01" to 1000L,
        "40" to 40000L,
        "59" to 59000L,
        // valid — digit-only mss (3+ digits)
        "100" to 60000L,
        "140" to 100000L,
        "159" to 119000L,
        "5140" to 3100000L,
        "5959" to 3599000L,
        "12345" to 7425000L,
        // valid — digit-only ss.d
        "05.5" to 5500L,
        "10.5" to 10500L,
        "40.0" to 40000L,
        // valid — digit-only mss.d
        "140.5" to 100500L,
        "105.9" to 65900L,
        "5140.3" to 3100300L,
        // valid — whitespace (leading/trailing trimmed)
        "  2:30  " to 150000L,
        " 1:05 " to 65000L,
        "  140  " to 100000L,
        // empty == start of file (0)
        "" to 0L,
        "   " to 0L,
        // ambiguous — "0" = 0 seconds = ZERO
        "0" to 0L,
        // invalid — seconds > 59 (ss form)
        "60" to null,
        "99" to null,
        // invalid — seconds > 59 (mss form)
        "160" to null,
        "299" to null,
        // invalid — seconds > 59 (mmss form)
        "99999" to null,
        // invalid — colon form seconds > 59
        "1:60" to null,
        "0:60" to null,
        // invalid — colon form structure
        "1:5" to null,
        "1:05.25" to null,
        "-1:00" to null,
        "1:-05" to null,
        "1: 05" to null,
        ":05" to null,
        "1:" to null,
        "1:05." to null,
        "1:05.55" to null,
        "1:005" to null,
        "+1:00" to null,
        "1:05 -" to null,
        "1:0x" to null,
        "01:5:0" to null,
        // invalid — dot form
        "1.05" to null,
        "140.55" to null,
        "140." to null,
        ".5" to null,
        "1.5.5" to null,
        // invalid — non-numeric
        "abc" to null,
        "1a:05" to null,
        "1a40" to null,
    )

    @Test
    fun parse_table() {
        org.junit.Assert.assertTrue("table must have >= 40 cases", table.size >= 40)
        for ((input, expected) in table) {
            val parsed = TimeCode.parse(input)
            if (expected == null) {
                assertNull("expected invalid: '$input'", parsed)
            } else {
                assertEquals("parse('$input')", TimeCode(expected), parsed)
            }
        }
    }

    @Test
    fun format_values() {
        assertEquals("0:00", TimeCode(0).format())
        assertEquals("0:00.1", TimeCode(100).format())
        assertEquals("0:01", TimeCode(1000).format())
        assertEquals("1:05", TimeCode(65000).format())
        assertEquals("1:05.5", TimeCode(65500).format())
        assertEquals("2:30", TimeCode(150000).format())
        assertEquals("599:59.9", TimeCode(35999900).format())
    }

    @Test
    fun formatTenths_values() {
        // ICON1 §2: boundary labels are M:SS.d — the tenths digit is never dropped
        assertEquals("0:00.0", TimeCode(0).formatTenths())
        assertEquals("0:00.1", TimeCode(100).formatTenths())
        assertEquals("0:20.0", TimeCode(20000).formatTenths())
        assertEquals("1:05.0", TimeCode(65000).formatTenths())
        assertEquals("1:25.6", TimeCode(85600).formatTenths())
        assertEquals("599:59.9", TimeCode(35999900).formatTenths())
    }

    @Test
    fun parseFormat_roundTrip_multiplesOfTenth() {
        for (ms in listOf(0L, 100L, 900L, 60000L, 65500L, 150000L, 754500L, 35999900L)) {
            assertEquals("round-trip $ms", TimeCode(ms), TimeCode.parse(TimeCode(ms).format()))
        }
    }

    @Test
    fun quantizedMs_truncatesToTheDisplayedTenth() {
        // UX7 §2: quantizedMs() is exactly what formatTenths() displays.
        assertEquals(0L, TimeCode(0).quantizedMs())
        assertEquals(100L, TimeCode(199).quantizedMs())
        assertEquals(20000L, TimeCode(20099).quantizedMs())
        assertEquals(65500L, TimeCode(65599).quantizedMs())
        assertEquals(85600L, TimeCode(85649).quantizedMs())
    }

    @Test
    fun duration_label_equals_difference_of_the_two_labels() {
        // UX7 §2: the duration is computed from the quantized Start/End, so its
        // label always equals (displayed end) − (displayed start) in tenths.
        val start = TimeCode(12345) // displays 0:12.3
        val end = TimeCode(87654) // displays 1:27.6
        val dur = TimeCode(end.quantizedMs() - start.quantizedMs())
        assertEquals("0:12.3", start.formatTenths())
        assertEquals("1:27.6", end.formatTenths())
        assertEquals("1:15.3", dur.formatTenths())
        assertEquals(75300L, dur.ms)
    }

    @Test
    fun duration_crossing_a_minute_matches_the_two_labels() {
        // UX7 §2 task example: 1:44.7 → 2:01.1 shows 0:16.4 (the pair crosses
        // the 2:00 minute boundary); unquantized ms would display 0:16.4 too
        // here, but a raw difference of untruncated values can drift a tenth.
        val start = TimeCode(104700) // 1:44.7
        val end = TimeCode(121100) // 2:01.1
        assertEquals("1:44.7", start.formatTenths())
        assertEquals("2:01.1", end.formatTenths())
        val dur = TimeCode(end.quantizedMs() - start.quantizedMs())
        assertEquals("0:16.4", dur.formatTenths())
        // The same rule with untruncated inputs: labels still subtract exactly.
        val rawStart = TimeCode(104749) // still displays 1:44.7
        val rawEnd = TimeCode(121150) // still displays 2:01.1
        assertEquals(
            "1:44.7",
            rawStart.formatTenths(),
        )
        assertEquals("2:01.1", rawEnd.formatTenths())
        assertEquals(
            "0:16.4",
            TimeCode(rawEnd.quantizedMs() - rawStart.quantizedMs()).formatTenths(),
        )
    }
}
