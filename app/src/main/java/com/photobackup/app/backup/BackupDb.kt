package com.photobackup.app.backup

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDateTime

/** קובץ שגובה (או סומן כגדול מדי) */
data class StoredFile(
    /** מזהה הקובץ בגלריה (content://…) */
    val uri: String,
    /** השם שלו בתוך הזיפ שבו הוא נמצא כרגע */
    val name: String,
    val captured: LocalDateTime,
    val size: Long,
    val isVideo: Boolean,
    val state: String,
    /** ההודעה בערוץ עם הזיפ שמכיל אותו. 0 = אין (גדול מדי) */
    val zipMessageId: Long,
)

/** זיפ שהועלה לערוץ */
data class StoredZip(
    val messageId: Long,
    val chatId: Long,
    val kind: String,
    val fileName: String,
    /** מתי הועלה (שניות מאז 1970) */
    val uploadedAt: Long,
    val state: String,
)

/**
 * הזיכרון של הגיבוי: אילו קבצים כבר עלו ובאיזה זיפ. SQLite המובנה באנדרואיד –
 * כל עדכון בטרנזקציה, כך שטלפון שנכבה באמצע לא משאיר מצב חצוי.
 */
class BackupDb(context: Context) : SQLiteOpenHelper(context, "backup.db", null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE files (
                uri TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                captured TEXT NOT NULL,
                size INTEGER NOT NULL,
                is_video INTEGER NOT NULL,
                state TEXT NOT NULL,
                zip_message_id INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE zips (
                message_id INTEGER PRIMARY KEY,
                chat_id INTEGER NOT NULL,
                kind TEXT NOT NULL,
                file_name TEXT NOT NULL,
                uploaded_at INTEGER NOT NULL,
                state TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX files_state ON files(state)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // גרסה ראשונה – אין עדיין שדרוגים
    }

    // ---- קריאה ----

    /** כל הקבצים שהאפליקציה כבר טיפלה בהם (כדי לא להעלות שוב) */
    fun knownUris(): Set<String> {
        val result = HashSet<String>()
        readableDatabase.rawQuery("SELECT uri FROM files", null).use { c ->
            while (c.moveToNext()) result += c.getString(0)
        }
        return result
    }

    /** קבצים בזיפים יומיים שממתינים לאיחוד */
    fun pendingFiles(): List<StoredFile> = queryFiles("state = ?", arrayOf(FILE_DAILY))

    /** זיפים יומיים פעילים (ממתינים לאיחוד) */
    fun pendingZips(): List<StoredZip> = queryZips("kind = ? AND state = ?", arrayOf(KIND_DAILY, ZIP_ACTIVE))

    /** זיפים שהוחלפו בזיפ מאוחד ועוד לא נמחקו מהערוץ */
    fun obsoleteZips(): List<StoredZip> = queryZips("state = ?", arrayOf(ZIP_OBSOLETE))

    // ---- כתיבה ----

    /** אחרי העלאה מוצלחת של זיפ יומי */
    fun recordDaily(zip: StoredZip, files: List<StoredFile>) = transaction { db ->
        insertZip(db, zip)
        files.forEach { insertFile(db, it) }
    }

    /**
     * אחרי העלאה מוצלחת של כל חלקי הזיפ המאוחד: הקבצים עוברים לזיפ החדש,
     * והזיפים היומיים שהוחלפו מסומנים למחיקה מהערוץ.
     */
    fun recordConsolidated(zips: List<StoredZip>, files: List<StoredFile>, replacedZipIds: List<Long>) = transaction { db ->
        zips.forEach { insertZip(db, it) }
        files.forEach { insertFile(db, it) }
        for (id in replacedZipIds) {
            db.update("zips", ContentValues().apply { put("state", ZIP_OBSOLETE) }, "message_id = ?", arrayOf(id.toString()))
        }
    }

    /** זיפ יומי יחיד שמכיל את כל הממתינים – הופך למאוחד בלי להעלות שוב */
    fun relabelAsConsolidated(zipMessageId: Long) = transaction { db ->
        db.update("zips", ContentValues().apply { put("kind", KIND_CONSOLIDATED) }, "message_id = ?", arrayOf(zipMessageId.toString()))
        db.update(
            "files",
            ContentValues().apply { put("state", FILE_CONSOLIDATED) },
            "zip_message_id = ?",
            arrayOf(zipMessageId.toString()),
        )
    }

    /** קבצים גדולים מדי לטלגרם – נרשמים כדי לא לנסות אותם שוב בכל יום */
    fun recordTooBig(files: List<StoredFile>) = transaction { db -> files.forEach { insertFile(db, it) } }

    /** זיפים שנמחקו מהערוץ */
    fun removeZips(messageIds: List<Long>) = transaction { db ->
        for (id in messageIds) db.delete("zips", "message_id = ?", arrayOf(id.toString()))
    }

    // ---- עזרים ----

    private fun transaction(block: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun insertFile(db: SQLiteDatabase, file: StoredFile) {
        val values = ContentValues().apply {
            put("uri", file.uri)
            put("name", file.name)
            put("captured", file.captured.toString())
            put("size", file.size)
            put("is_video", if (file.isVideo) 1 else 0)
            put("state", file.state)
            put("zip_message_id", file.zipMessageId)
        }
        db.insertWithOnConflict("files", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun insertZip(db: SQLiteDatabase, zip: StoredZip) {
        val values = ContentValues().apply {
            put("message_id", zip.messageId)
            put("chat_id", zip.chatId)
            put("kind", zip.kind)
            put("file_name", zip.fileName)
            put("uploaded_at", zip.uploadedAt)
            put("state", zip.state)
        }
        db.insertWithOnConflict("zips", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun queryFiles(where: String, args: Array<String>): List<StoredFile> {
        val result = ArrayList<StoredFile>()
        readableDatabase.query(
            "files",
            arrayOf("uri", "name", "captured", "size", "is_video", "state", "zip_message_id"),
            where, args, null, null, "captured ASC",
        ).use { c ->
            while (c.moveToNext()) {
                result += StoredFile(
                    uri = c.getString(0),
                    name = c.getString(1),
                    captured = LocalDateTime.parse(c.getString(2)),
                    size = c.getLong(3),
                    isVideo = c.getInt(4) == 1,
                    state = c.getString(5),
                    zipMessageId = c.getLong(6),
                )
            }
        }
        return result
    }

    private fun queryZips(where: String, args: Array<String>): List<StoredZip> {
        val result = ArrayList<StoredZip>()
        readableDatabase.query(
            "zips",
            arrayOf("message_id", "chat_id", "kind", "file_name", "uploaded_at", "state"),
            where, args, null, null, "uploaded_at ASC",
        ).use { c ->
            while (c.moveToNext()) {
                result += StoredZip(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4), c.getString(5))
            }
        }
        return result
    }

    companion object {
        private const val VERSION = 1

        const val FILE_DAILY = "daily"
        const val FILE_CONSOLIDATED = "consolidated"
        const val FILE_TOO_BIG = "too_big"

        const val KIND_DAILY = "daily"
        const val KIND_CONSOLIDATED = "consolidated"

        const val ZIP_ACTIVE = "active"
        const val ZIP_OBSOLETE = "obsolete"
    }
}
