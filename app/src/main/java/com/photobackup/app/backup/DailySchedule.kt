package com.photobackup.app.backup

import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime

/** חישוב הזמן עד ההרצה הבאה בשעה קבועה. לוגיקה טהורה – בלי אנדרואיד */
object DailySchedule {

    /** השעה של הגיבוי האוטומטי (החלטת המשתמש) */
    val BACKUP_TIME: LocalTime = LocalTime.of(2, 0)

    /** הזמן מעכשיו עד הפעם הבאה ש-time מגיע (אם בדיוק עכשיו – מחר) */
    fun delayUntilNext(now: LocalDateTime, time: LocalTime): Duration {
        var next = now.toLocalDate().atTime(time)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now, next)
    }
}
