package com.photobackup.app.backup

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * קובץ שייכנס לזיפ.
 * המקור: הגלריה (uri), או קובץ שחולץ מזיפ יומי שבערוץ (extracted) – כשהקובץ כבר נמחק מהטלפון.
 */
data class ZipSource(
    /** מזהה הקובץ בגלריה – המפתח במסד הנתונים */
    val key: String,
    /** השם בתוך הזיפ */
    val name: String,
    val captured: LocalDateTime,
    val isVideo: Boolean,
    val size: Long,
    val uri: Uri?,
    val extracted: File? = null,
)

/** יוצר זיפ שטוח, בלי דחיסה ובלי לטעון קבצים לזיכרון */
class ZipBuilder(private val resolver: ContentResolver) {

    /**
     * כותב את הקבצים ל-target ומחזיר את אלה שנכתבו בפועל.
     * קובץ שנמחק מהגלריה בינתיים – מדלגים עליו (הוא לא ברשימה שחוזרת).
     * keepLocation: לקרוא את הקובץ המקורי עם מיקום הצילום (דורש הרשאת ACCESS_MEDIA_LOCATION).
     */
    fun write(sources: List<ZipSource>, target: File, keepLocation: Boolean): List<ZipSource> {
        val written = ArrayList<ZipSource>()
        val zone = ZoneId.systemDefault()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(target), BUFFER)).use { zip ->
            // תמונות וסרטונים כבר דחוסים – דחיסה נוספת רק מאטה
            zip.setLevel(Deflater.NO_COMPRESSION)
            for (source in sources) {
                val input = open(source, keepLocation) ?: continue
                input.use {
                    val entry = ZipEntry(source.name)
                    entry.time = source.captured.atZone(zone).toInstant().toEpochMilli()
                    zip.putNextEntry(entry)
                    it.copyTo(zip, BUFFER)
                    zip.closeEntry()
                }
                written += source
            }
        }
        return written
    }

    /** האם הקובץ עדיין קיים בגלריה */
    fun exists(uri: Uri): Boolean = try {
        resolver.openInputStream(uri)?.close()
        true
    } catch (e: FileNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }

    private fun open(source: ZipSource, keepLocation: Boolean): InputStream? {
        source.extracted?.let { return if (it.exists()) FileInputStream(it) else null }
        val uri = source.uri ?: return null
        if (keepLocation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return resolver.openInputStream(MediaStore.setRequireOriginal(uri))
            } catch (e: FileNotFoundException) {
                return null
            } catch (e: SecurityException) {
                // אין הרשאה לקובץ המקורי – ממשיכים בלי מיקום
            } catch (e: UnsupportedOperationException) {
                // כנ"ל
            }
        }
        return try {
            resolver.openInputStream(uri)
        } catch (e: FileNotFoundException) {
            null
        }
    }

    private companion object {
        const val BUFFER = 1 shl 16
    }
}
