package com.photobackup.app.backup

import android.content.ContentResolver
import android.os.Build
import android.provider.MediaStore
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** קובץ שייכנס לזיפ: השם בתוך הזיפ + הקובץ בגלריה */
data class ZipSource(val name: String, val item: MediaItem, val captured: LocalDateTime)

/** יוצר זיפ שטוח מקבצי הגלריה, בלי דחיסה ובלי לטעון קבצים לזיכרון */
class ZipBuilder(private val resolver: ContentResolver) {

    data class Written(val images: Int, val videos: Int, val missing: Int) {
        val files: Int get() = images + videos
    }

    /**
     * כותב את הקבצים ל-target. קובץ שנמחק מהגלריה בינתיים – מדלגים עליו ונספר ב-missing.
     * keepLocation: לקרוא את הקובץ המקורי עם מיקום הצילום (דורש הרשאת ACCESS_MEDIA_LOCATION).
     */
    fun write(sources: List<ZipSource>, target: File, keepLocation: Boolean): Written {
        var images = 0
        var videos = 0
        var missing = 0
        val zone = ZoneId.systemDefault()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(target), BUFFER)).use { zip ->
            // תמונות וסרטונים כבר דחוסים – דחיסה נוספת רק מאטה
            zip.setLevel(Deflater.NO_COMPRESSION)
            for (source in sources) {
                val input = open(source.item, keepLocation)
                if (input == null) {
                    missing++
                    continue
                }
                input.use {
                    val entry = ZipEntry(source.name)
                    entry.time = source.captured.atZone(zone).toInstant().toEpochMilli()
                    zip.putNextEntry(entry)
                    it.copyTo(zip, BUFFER)
                    zip.closeEntry()
                }
                if (source.item.isVideo) videos++ else images++
            }
        }
        return Written(images, videos, missing)
    }

    private fun open(item: MediaItem, keepLocation: Boolean): InputStream? {
        if (keepLocation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return resolver.openInputStream(MediaStore.setRequireOriginal(item.uri))
            } catch (e: FileNotFoundException) {
                return null
            } catch (e: SecurityException) {
                // אין הרשאה לקובץ המקורי – ממשיכים בלי מיקום
            } catch (e: UnsupportedOperationException) {
                // כנ"ל
            }
        }
        return try {
            resolver.openInputStream(item.uri)
        } catch (e: FileNotFoundException) {
            null
        }
    }

    private companion object {
        const val BUFFER = 1 shl 16
    }
}
