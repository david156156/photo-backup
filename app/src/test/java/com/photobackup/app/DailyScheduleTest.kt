package com.photobackup.app

import com.photobackup.app.backup.DailySchedule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime

class DailyScheduleTest {

    private val twoAm = LocalTime.of(2, 0)

    @Test
    fun laterTodayOrTomorrow() {
        // בערב – הלילה ב-02:00
        assertEquals(Duration.ofHours(4), DailySchedule.delayUntilNext(LocalDateTime.of(2026, 12, 10, 22, 0), twoAm))
        // אחרי חצות, לפני 02:00 – עוד היום
        assertEquals(Duration.ofMinutes(30), DailySchedule.delayUntilNext(LocalDateTime.of(2026, 12, 11, 1, 30), twoAm))
        // בדיוק 02:00 – מחר
        assertEquals(Duration.ofHours(24), DailySchedule.delayUntilNext(LocalDateTime.of(2026, 12, 11, 2, 0), twoAm))
        // בבוקר – הלילה הבא
        assertEquals(Duration.ofHours(17), DailySchedule.delayUntilNext(LocalDateTime.of(2026, 12, 11, 9, 0), twoAm))
    }
}
