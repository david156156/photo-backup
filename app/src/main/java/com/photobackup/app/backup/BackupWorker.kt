package com.photobackup.app.backup

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.photobackup.app.App
import com.photobackup.app.telegram.telegramErrorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * הגיבוי האוטומטי – פעם ב-24 שעות, בסביבות 02:00 (docs/architecture.md → "שלב 4").
 * רץ כ-foreground (עם התראה), כי בלי זה אנדרואיד עוצר עבודת רקע אחרי 10 דקות.
 */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as App
        startForeground("מתחיל גיבוי…")

        // בעיות שרק המשתמש יכול לתקן – לא מנסים שוב עד הלילה הבא
        val problem = precheck(app)
        if (problem != null) {
            record(app, problem, ok = false)
            BackupNotifications.problem(applicationContext, problem)
            return Result.success()
        }

        return try {
            val result = BackupRunner(applicationContext, app.settings, app.telegram, app.backupDb).backupNow { step ->
                BackupNotifications.updateProgress(applicationContext, step)
            }
            record(app, result.summary(), ok = result.warnings.isEmpty())
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val text = (e as? BackupException)?.message ?: telegramErrorText(e)
            record(app, text, ok = false)
            // תקלה זמנית (רשת, טלגרם) – WorkManager ינסה שוב בעוד חצי שעה, שעה… עד MAX_ATTEMPTS
            if (runAttemptCount + 1 < MAX_ATTEMPTS) {
                Result.retry()
            } else {
                BackupNotifications.problem(applicationContext, text)
                Result.success()
            }
        }
    }

    private suspend fun startForeground(text: String) {
        val notification = BackupNotifications.progress(applicationContext, text)
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(BackupNotifications.PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(BackupNotifications.PROGRESS_ID, notification)
        }
        try {
            setForeground(info)
        } catch (e: Exception) {
            // אנדרואיד 12+ חוסם לפעמים הפעלה מהרקע (אם האפליקציה לא ב"ללא הגבלות" של הסוללה).
            // ממשיכים בלי – גיבוי קטן יספיק תוך 10 דקות
        }
    }

    /** מחזיר הודעת בעיה, או null אם אפשר לגבות */
    private suspend fun precheck(app: App): String? {
        if (app.settings.channelId == 0L) return "לא נבחר ערוץ גיבוי. פתח את האפליקציה ובחר ערוץ."
        if (!MediaPermissions.hasFullAccess(applicationContext)) {
            return "אין לאפליקציה גישה לכל התמונות והסרטונים. פתח את האפליקציה ולחץ \"גבה עכשיו\" כדי לאשר."
        }
        // TDLib עולה יחד עם האפליקציה – מחכים שיגיע למצב "מחובר" או למצב שדורש את המשתמש
        val state = withTimeoutOrNull(AUTH_TIMEOUT_MS) {
            app.telegram.authState.first { isSettled(it, hasCredentials = app.settings.apiCredentials() != null) }
        }
        if (state !is TdApi.AuthorizationStateReady) {
            return "האפליקציה לא מחוברת לטלגרם. פתח אותה והתחבר מחדש."
        }
        return null
    }

    /** מצב שלא ישתנה בלי המשתמש: מחובר, או מחכה לקוד/טלפון/סיסמה, או אין api_id בכלל */
    private fun isSettled(state: TdApi.AuthorizationState?, hasCredentials: Boolean): Boolean = when (state) {
        null -> false
        is TdApi.AuthorizationStateWaitTdlibParameters -> !hasCredentials
        is TdApi.AuthorizationStateLoggingOut,
        is TdApi.AuthorizationStateClosing,
        is TdApi.AuthorizationStateClosed -> false
        else -> true
    }

    private fun record(app: App, text: String, ok: Boolean) {
        app.settings.lastAutoAt = System.currentTimeMillis()
        app.settings.lastAutoText = text
        app.settings.lastAutoOk = ok
    }

    companion object {
        private const val WORK_NAME = "daily-backup"
        private const val MAX_ATTEMPTS = 4
        private const val AUTH_TIMEOUT_MS = 60_000L

        /**
         * מתזמן את הגיבוי היומי, אם עוד לא מתוזמן (KEEP – לא מאפס את התזמון בכל פתיחה של האפליקציה).
         * ההרצה הראשונה ב-02:00 הקרוב, ומשם כל 24 שעות. אנדרואיד עשוי לאחר בכמה דקות עד שעה (חיסכון בסוללה).
         */
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<BackupWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(DailySchedule.delayUntilNext(LocalDateTime.now(), DailySchedule.BACKUP_TIME))
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** לבדיקה: מריץ את אותו גיבוי אוטומטי בעוד דקה, בלי לשנות את התזמון של 02:00 */
        fun runTestSoon(context: Context) {
            val request = OneTimeWorkRequestBuilder<BackupWorker>()
                .setInitialDelay(1, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(TEST_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }

        private const val TEST_WORK_NAME = "test-backup"

        /** מתי ההרצה הבאה (מילישניות), או null אם לא ידוע. חוסם – לקרוא מחוט רקע */
        fun nextRunAt(context: Context): Long? {
            val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(WORK_NAME).get()
            return infos.firstOrNull { it.state == WorkInfo.State.ENQUEUED }?.nextScheduleTimeMillis
                ?.takeIf { it > 0 && it != Long.MAX_VALUE }
        }
    }
}
