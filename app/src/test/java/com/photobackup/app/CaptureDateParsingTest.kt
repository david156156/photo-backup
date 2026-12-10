package com.photobackup.app

import com.photobackup.app.backup.CaptureDateParsing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class CaptureDateParsingTest {

    private val now = LocalDateTime.of(2026, 12, 10, 18, 0, 0)
    private val israel = ZoneId.of("Asia/Jerusalem")

    @Test
    fun exif() {
        assertEquals(LocalDateTime.of(2026, 12, 10, 14, 32, 5), CaptureDateParsing.parseExif("2026:12:10 14:32:05", now))
        // יש מצלמות שמוסיפות תווים בסוף
        assertEquals(LocalDateTime.of(2026, 12, 10, 14, 32, 5), CaptureDateParsing.parseExif("2026:12:10 14:32:05\u0000", now))
        assertNull(CaptureDateParsing.parseExif("0000:00:00 00:00:00", now))
        assertNull(CaptureDateParsing.parseExif("", now))
        assertNull(CaptureDateParsing.parseExif(null, now))
        assertNull(CaptureDateParsing.parseExif("2030:01:01 00:00:00", now))
    }

    @Test
    fun videoUtcToLocal() {
        // 12:32 UTC = 14:32 בישראל בחורף
        assertEquals(
            LocalDateTime.of(2026, 12, 10, 14, 32, 5),
            CaptureDateParsing.parseVideo("20261210T123205.000Z", israel, now),
        )
        assertEquals(
            LocalDateTime.of(2026, 12, 10, 14, 32, 5),
            CaptureDateParsing.parseVideo("20261210T123205Z", israel, now),
        )
        assertNull(CaptureDateParsing.parseVideo("19040101T000000.000Z", israel, now))
        assertNull(CaptureDateParsing.parseVideo("garbage", israel, now))
        assertNull(CaptureDateParsing.parseVideo(null, israel, now))
    }

    @Test
    fun epochMillis() {
        val millis = LocalDateTime.of(2026, 12, 10, 14, 32, 5).atZone(israel).toInstant().toEpochMilli()
        assertEquals(LocalDateTime.of(2026, 12, 10, 14, 32, 5), CaptureDateParsing.fromEpochMillis(millis, israel, now))
        assertNull(CaptureDateParsing.fromEpochMillis(0, israel, now))
    }
}
