package com.photobackup.app.backup

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/** תמונה או סרטון מהגלריה */
data class MediaItem(
    val uri: Uri,
    val displayName: String,
    val mimeType: String?,
    val size: Long,
    val isVideo: Boolean,
    /** תאריך הצילום לפי הגלריה (מילישניות), 0 אם אין */
    val dateTakenMillis: Long,
    /** תאריך שינוי הקובץ (שניות) – גיבוי אחרון לתאריך */
    val dateModifiedSeconds: Long,
)

/** מוצא בגלריה (MediaStore) תמונות וסרטונים מתיקיית המצלמה */
class MediaScanner(private val resolver: ContentResolver) {

    /** כל הקבצים ב-DCIM/Camera שנוספו לגלריה מאז sinceSeconds (שניות מאז 1970) */
    fun cameraItemsSince(sinceSeconds: Long): List<MediaItem> =
        query(collection(isVideo = false), isVideo = false, sinceSeconds) +
            query(collection(isVideo = true), isVideo = true, sinceSeconds)

    private fun collection(isVideo: Boolean): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // VOLUME_EXTERNAL = כל האחסונים (גם כרטיס זיכרון)
            if (isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

    private fun query(collection: Uri, isVideo: Boolean, sinceSeconds: Long): List<MediaItem> {
        // באנדרואיד 10+ יש RELATIVE_PATH ("DCIM/Camera/"); לפני כן – הנתיב המלא בעמודה DATA
        val usesRelativePath = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        @Suppress("DEPRECATION")
        val pathColumn = if (usesRelativePath) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
        val pathPattern = if (usesRelativePath) "DCIM/Camera/%" else "%/DCIM/Camera/%"

        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            COLUMN_DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
        val selection = "${MediaStore.MediaColumns.DATE_ADDED} >= ? AND $pathColumn LIKE ?"
        val args = arrayOf(sinceSeconds.toString(), pathPattern)
        val order = "${MediaStore.MediaColumns.DATE_ADDED} ASC"

        val items = ArrayList<MediaItem>()
        resolver.query(collection, projection, selection, args, order)?.use { cursor ->
            val id = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val name = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mime = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val size = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val taken = cursor.getColumnIndexOrThrow(COLUMN_DATE_TAKEN)
            val modified = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            while (cursor.moveToNext()) {
                val fileSize = if (cursor.isNull(size)) 0L else cursor.getLong(size)
                // קובץ ריק (למשל צילום שעוד נשמר) – מדלגים, ייכנס בפעם הבאה
                if (fileSize <= 0L) continue
                items += MediaItem(
                    uri = ContentUris.withAppendedId(collection, cursor.getLong(id)),
                    displayName = cursor.getString(name) ?: "",
                    mimeType = cursor.getString(mime),
                    size = fileSize,
                    isVideo = isVideo,
                    dateTakenMillis = if (cursor.isNull(taken)) 0L else cursor.getLong(taken),
                    dateModifiedSeconds = if (cursor.isNull(modified)) 0L else cursor.getLong(modified),
                )
            }
        }
        return items
    }

    private companion object {
        // אותו שם עמודה בתמונות ובסרטונים, בכל הגרסאות ("datetaken")
        const val COLUMN_DATE_TAKEN = MediaStore.Images.ImageColumns.DATE_TAKEN
    }
}
