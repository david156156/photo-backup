package com.photobackup.app

import android.content.Context

/**
 * הגדרות שנשמרות בטלפון, באחסון הפרטי של האפליקציה (allowBackup=false במניפסט).
 * api_id/api_hash לא סודיים כמו החיבור עצמו (שנשמר בתיקיית TDLib), ולכן נשמרים כאן כרגיל.
 */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    data class ApiCredentials(val apiId: Int, val apiHash: String)

    fun apiCredentials(): ApiCredentials? {
        val apiId = prefs.getInt(KEY_API_ID, 0)
        val apiHash = prefs.getString(KEY_API_HASH, null)
        return if (apiId > 0 && !apiHash.isNullOrBlank()) ApiCredentials(apiId, apiHash) else null
    }

    fun saveApiCredentials(credentials: ApiCredentials) {
        prefs.edit()
            .putInt(KEY_API_ID, credentials.apiId)
            .putString(KEY_API_HASH, credentials.apiHash)
            .apply()
    }

    fun clearApiCredentials() {
        prefs.edit().remove(KEY_API_ID).remove(KEY_API_HASH).apply()
    }

    /** הערוץ שאליו מגבים. 0 = עוד לא נבחר */
    var channelId: Long
        get() = prefs.getLong(KEY_CHANNEL_ID, 0L)
        set(value) = prefs.edit().putLong(KEY_CHANNEL_ID, value).apply()

    /** מזהה ה-supergroup של הערוץ – מאפשר לטעון את הערוץ גם כש-TDLib עוד לא מכיר אותו. 0 = לא ידוע */
    var channelSupergroupId: Long
        get() = prefs.getLong(KEY_CHANNEL_SUPERGROUP_ID, 0L)
        set(value) = prefs.edit().putLong(KEY_CHANNEL_SUPERGROUP_ID, value).apply()

    var channelTitle: String
        get() = prefs.getString(KEY_CHANNEL_TITLE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CHANNEL_TITLE, value).apply()

    /**
     * מאיזה רגע מגבים (שניות מאז 1970): נקבע בפעם הראשונה שהאפליקציה רצה עם הגיבוי,
     * ומה שנוסף לגלריה לפני כן לא מגובה (החלטת המשתמש, docs/architecture.md)
     */
    val backupStartSeconds: Long
        get() {
            val saved = prefs.getLong(KEY_BACKUP_START, 0L)
            if (saved > 0L) return saved
            val now = System.currentTimeMillis() / 1000
            prefs.edit().putLong(KEY_BACKUP_START, now).apply()
            return now
        }

    /** מאיזה גודל (MB) הזיפים היומיים מתאחדים לזיפ אחד (docs/architecture.md). ברירת מחדל 100 */
    var consolidateThresholdMb: Int
        get() = prefs.getInt(KEY_THRESHOLD_MB, DEFAULT_THRESHOLD_MB)
        set(value) = prefs.edit().putInt(KEY_THRESHOLD_MB, value).apply()

    // ---- הגיבוי האוטומטי האחרון (לתצוגה במסך) ----

    /** מתי רץ (מילישניות), 0 = עוד לא רץ */
    var lastAutoAt: Long
        get() = prefs.getLong(KEY_LAST_AUTO_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_AUTO_AT, value).apply()

    var lastAutoText: String
        get() = prefs.getString(KEY_LAST_AUTO_TEXT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_AUTO_TEXT, value).apply()

    var lastAutoOk: Boolean
        get() = prefs.getBoolean(KEY_LAST_AUTO_OK, true)
        set(value) = prefs.edit().putBoolean(KEY_LAST_AUTO_OK, value).apply()

    companion object {
        const val DEFAULT_THRESHOLD_MB = 100
        private const val KEY_LAST_AUTO_AT = "lastAutoAt"
        private const val KEY_LAST_AUTO_TEXT = "lastAutoText"
        private const val KEY_LAST_AUTO_OK = "lastAutoOk"
        private const val KEY_THRESHOLD_MB = "consolidateThresholdMb"
        private const val KEY_BACKUP_START = "backupStartSeconds"
        private const val KEY_API_ID = "apiId"
        private const val KEY_API_HASH = "apiHash"
        private const val KEY_CHANNEL_ID = "channelId"
        private const val KEY_CHANNEL_TITLE = "channelTitle"
        private const val KEY_CHANNEL_SUPERGROUP_ID = "channelSupergroupId"
    }
}
