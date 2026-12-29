package com.discflightschool.core

import com.discflightschool.core.util.DateTimes
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DateTimesTest {

    @Test
    fun `parses UTC Z instants with and without fractional seconds`() {
        assertEquals(
            Instant.parse("2026-04-12T18:45:00Z"),
            DateTimes.parse("2026-04-12T18:45:00Z"),
        )
        assertEquals(
            Instant.parse("2026-04-12T18:45:00.123Z"),
            DateTimes.parse("2026-04-12T18:45:00.123Z"),
        )
    }

    @Test
    fun `parses positive and negative ISO-8601 numeric offsets to exact UTC instant`() {
        assertEquals(
            Instant.parse("2026-04-12T16:45:00Z"),
            DateTimes.parse("2026-04-12T18:45:00+02:00"),
        )
        assertEquals(
            Instant.parse("2026-04-12T23:45:00Z"),
            DateTimes.parse("2026-04-12T18:45:00-05:00"),
        )
        assertEquals(
            Instant.parse("2026-04-12T13:15:00.500Z"),
            DateTimes.parse("2026-04-12T18:45:00.500+05:30"),
        )
    }

    @Test
    fun `parses legacy offset-less Flutter local timestamps in system zone`() {
        val raw = "2026-04-12T18:45:00.250"
        val expected = LocalDateTime.parse(raw).atZone(ZoneId.systemDefault()).toInstant()
        assertEquals(expected, DateTimes.parse(raw))
    }

    @Test
    fun `parseOrNull handles null, blank, invalid, and valid values`() {
        assertNull(DateTimes.parseOrNull(null))
        assertNull(DateTimes.parseOrNull(""))
        assertNull(DateTimes.parseOrNull("   "))
        assertNull(DateTimes.parseOrNull("not-a-timestamp"))
        assertEquals(
            Instant.parse("2026-04-12T16:45:00Z"),
            DateTimes.parseOrNull("2026-04-12T18:45:00+02:00"),
        )
    }

    @Test
    fun `format round-trips cleanly through parse`() {
        val instant = Instant.parse("2026-12-28T15:30:45.789Z")
        val formatted = DateTimes.format(instant)
        assertEquals(instant, DateTimes.parse(formatted))
    }
}
