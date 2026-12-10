package com.photobackup.app

import android.app.Application
import com.photobackup.app.backup.BackupDb
import com.photobackup.app.backup.BackupNotifications
import com.photobackup.app.backup.BackupWorker
import com.photobackup.app.telegram.TelegramClient

/** מחזיק מופע יחיד של ההגדרות ושל החיבור לטלגרם, כדי שלא ייווצר חיבור חדש בכל סיבוב מסך */
class App : Application() {
    lateinit var settings: Settings
        private set
    lateinit var telegram: TelegramClient
        private set
    lateinit var backupDb: BackupDb
        private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        // קובע את נקודת ההתחלה של הגיבוי בהפעלה הראשונה (אם עוד לא נקבעה)
        settings.backupStartSeconds
        telegram = TelegramClient(this, settings)
        backupDb = BackupDb(this)
        BackupNotifications.createChannels(this)
        // הגיבוי האוטומטי ב-02:00 (אם כבר מתוזמן – לא משתנה)
        BackupWorker.schedule(this)
    }
}
