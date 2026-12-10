package com.photobackup.app.backup

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** פענוח תאריכי צילום מהפורמטים של EXIF ושל סרטונים. לוגיקה טהורה – בלי אנדרואיד */
object CaptureDateParsing {

    private val exifFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)
    private val videoFormatters = listOf(
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'", Locale.US),
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.US),
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.US),
    )

    /** EXIF DateTimeOriginal: "2026:12:10 14:32:05" – כבר בשעון המקומי של המצלמה */
    fun parseExif(value: String?, now: LocalDateTime): LocalDateTime? {
        val text = value?.trim()?.takeIf { it.length >= 19 }?.substring(0, 19) ?: return null
        return try {
            LocalDateTime.parse(text, exifFormatter).takeIf { isPlausible(it, now) }
        } catch (e: DateTimeParseException) {
            null
        }
    }

    /** תאריך של סרטון (METADATA_KEY_DATE): "20261210T123205.000Z" – בשעון UTC, מומר לשעון המקומי */
    fun parseVideo(value: String?, zone: ZoneId, now: LocalDateTime): LocalDateTime? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        for (formatter in videoFormatters) {
            try {
                val utc = LocalDateTime.parse(text, formatter)
                val local = utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime()
                return local.takeIf { isPlausible(it, now) }
            } catch (e: DateTimeParseException) {
                // מנסים את הפורמט הבא
            }
        }
        return null
    }

    /** זמן מ-MediaStore (מילישניות מאז 1970) בשעון המקומי */
    fun fromEpochMillis(millis: Long, zone: ZoneId, now: LocalDateTime): LocalDateTime? {
        if (millis <= 0) return null
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).takeIf { isPlausible(it, now) }
    }

    /** תאריך סביר: משנת 2000 ועד יום אחד קדימה (מכשירים מחזירים לפעמים 1904 או 1970 כשאין תאריך) */
    private fun isPlausible(date: LocalDateTime, now: LocalDateTime): Boolean =
        date.year >= 2000 && !date.isAfter(now.plusDays(1))
}
