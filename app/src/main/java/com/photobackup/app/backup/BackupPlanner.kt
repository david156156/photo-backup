package com.photobackup.app.backup

/**
 * ההחלטה מה לעשות בגיבוי (docs/architecture.md → "זרימת הגיבוי היומי"). לוגיקה טהורה – בלי אנדרואיד.
 *
 * - אין חדשים ואין ממתינים → כלום.
 * - ממתינים + חדשים ≥ סף, או שהזיפ היומי הוותיק ביותר בן 30 יום ומעלה → איחוד.
 *   (מקרה מיוחד: אין חדשים ויש רק זיפ יומי אחד – הוא כבר מכיל הכל, אז רק מסמנים אותו כמאוחד, בלי להעלות שוב.)
 * - אחרת, יש חדשים → זיפ יומי.
 */
object BackupPlanner {

    enum class Plan { NOTHING, DAILY, CONSOLIDATE, RELABEL_SINGLE_DAILY }

    data class State(
        /** גודל כל הקבצים בזיפים היומיים שממתינים לאיחוד */
        val pendingBytes: Long,
        /** כמה זיפים יומיים ממתינים */
        val pendingZips: Int,
        /** מתי עלה הזיפ היומי הוותיק ביותר שממתין (שניות), null אם אין */
        val oldestPendingUploadedAt: Long?,
        val newBytes: Long,
        val newFiles: Int,
    )

    fun decide(state: State, nowSeconds: Long, thresholdBytes: Long, maxPendingAgeSeconds: Long): Plan {
        if (state.newFiles == 0 && state.pendingZips == 0) return Plan.NOTHING

        val reachedThreshold = state.pendingBytes + state.newBytes >= thresholdBytes
        val tooOld = state.oldestPendingUploadedAt != null &&
            nowSeconds - state.oldestPendingUploadedAt >= maxPendingAgeSeconds

        if (reachedThreshold || tooOld) {
            if (state.newFiles == 0 && state.pendingZips == 1) return Plan.RELABEL_SINGLE_DAILY
            return Plan.CONSOLIDATE
        }
        return if (state.newFiles > 0) Plan.DAILY else Plan.NOTHING
    }
}
