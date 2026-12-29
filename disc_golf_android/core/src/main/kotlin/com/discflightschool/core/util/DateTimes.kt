package com.discflightschool.core.util

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

/**
 * ISO-8601 parsing and formatting compatible with what earlier versions of the
 * app persisted.
 *
 * Records written before this rewrite carry timestamps without a zone offset
 * (a local `DateTime.toIso8601String()`), so a strict [Instant.parse] would
 * reject a user's own saved history. Parsing tries UTC instants, then
 * ISO-8601 numeric offsets, and finally falls back to interpreting an
 * offset-less value in the device's zone, which is how it was written.
 */
object DateTimes {

    fun parse(value: String): Instant = try {
        Instant.parse(value)
    } catch (_: DateTimeParseException) {
        try {
            OffsetDateTime.parse(value).toInstant()
        } catch (_: DateTimeParseException) {
            LocalDateTime.parse(value).atZone(ZoneId.systemDefault()).toInstant()
        }
    }

    fun parseOrNull(value: String?): Instant? =
        value?.takeIf { it.isNotBlank() }?.let {
            runCatching { parse(it) }.getOrNull()
        }

    fun format(instant: Instant): String = instant.toString()
}
