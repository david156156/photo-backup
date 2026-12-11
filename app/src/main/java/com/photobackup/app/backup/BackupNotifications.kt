package com.photobackup.app.backup

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.photobackup.app.MainActivity
import com.photobackup.app.R

/** התראות: "מגבה…" בזמן גיבוי אוטומטי, והתראה כשהגיבוי האוטומטי צריך משהו מהמשתמש */
object BackupNotifications {

    const val PROGRESS_ID = 1
    private const val PROBLEM_ID = 2
    private const val CHANNEL_PROGRESS = "backup_progress"
    private const val CHANNEL_PROBLEMS = "backup_problems"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "גיבוי פעיל", NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROBLEMS, "בעיות בגיבוי", NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    fun progress(context: Context, text: String): Notification =
        Notification.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("מגבה תמונות לטלגרם")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp(context))
            .build()

    fun updateProgress(context: Context, text: String) {
        if (!canNotify(context)) return
        context.getSystemService(NotificationManager::class.java)?.notify(PROGRESS_ID, progress(context, text))
    }

    /** הגיבוי האוטומטי נכשל בגלל משהו שרק המשתמש יכול לתקן (התחברות, הרשאה, ערוץ) */
    fun problem(context: Context, text: String) {
        if (!canNotify(context)) return
        val notification = Notification.Builder(context, CHANNEL_PROBLEMS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("הגיבוי האוטומטי לא רץ")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(PROBLEM_ID, notification)
    }

    /** באנדרואיד 13+ צריך הרשאה להציג התראות */
    fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
