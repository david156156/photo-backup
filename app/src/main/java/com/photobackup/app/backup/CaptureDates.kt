package com.photobackup.app.backup

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * תאריך הצילום של קובץ, לפי הסדר (docs/architecture.md):
 * EXIF (תמונות) / מטא-דאטה (סרטונים) → DATE_TAKEN של הגלריה → תאריך שינוי הקובץ → עכשיו.
 */
class CaptureDates(private val context: Context) {

    fun read(item: MediaItem): LocalDateTime {
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val fromFile = if (item.isVideo) videoDate(item, zone, now) else exifDate(item, now)
        return fromFile
            ?: CaptureDateParsing.fromEpochMillis(item.dateTakenMillis, zone, now)
            ?: CaptureDateParsing.fromEpochMillis(item.dateModifiedSeconds * 1000, zone, now)
            ?: now
    }

    private fun exifDate(item: MediaItem, now: LocalDateTime): LocalDateTime? = try {
        context.contentResolver.openInputStream(item.uri)?.use { input ->
            val exif = ExifInterface(input)
            CaptureDateParsing.parseExif(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), now)
                ?: CaptureDateParsing.parseExif(exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED), now)
        }
    } catch (e: Exception) {
        // קובץ שנמחק או פגום – עוברים לתאריך הבא
        null
    }

    private fun videoDate(item: MediaItem, zone: ZoneId, now: LocalDateTime): LocalDateTime? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, item.uri)
            CaptureDateParsing.parseVideo(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE), zone, now)
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // לא קריטי
            }
        }
    }
}
