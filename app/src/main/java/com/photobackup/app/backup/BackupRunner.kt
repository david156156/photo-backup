package com.photobackup.app.backup

import android.content.Context
import com.photobackup.app.Settings
import com.photobackup.app.telegram.TelegramClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** שגיאה בגיבוי עם הודעה בעברית למשתמש */
class BackupException(message: String) : Exception(message)

/**
 * "גבה עכשיו" – שלב 2: כל מה שצולם מאז נקודת ההתחלה, בזיפ אחד (או כמה חלקים), לערוץ.
 * הלוגיקה של זיפ יומי/מאוחד ושמירת מצב – בשלב 3.
 */
class BackupRunner(
    private val context: Context,
    private val settings: Settings,
    private val telegram: TelegramClient,
) {

    data class Result(val sentFiles: Int, val zips: Int, val tooBig: List<String>, val missing: Int)

    suspend fun backupNow(progress: (String) -> Unit): Result = withContext(Dispatchers.IO) {
        val chatId = settings.channelId
        if (chatId == 0L) throw BackupException("קודם בחר ערוץ.")
        progress("מתחבר לערוץ…")
        telegram.openChannel(chatId, settings.channelSupergroupId)

        progress("מחפש תמונות וסרטונים חדשים…")
        val items = MediaScanner(context.contentResolver).cameraItemsSince(settings.backupStartSeconds)
        if (items.isEmpty()) return@withContext Result(0, 0, emptyList(), 0)

        progress("קורא תאריכי צילום (${items.size} קבצים)…")
        val dates = CaptureDates(context)
        val dated = items.map { it to dates.read(it) }.sortedBy { it.second }

        // קובץ בודד גדול מהמותר בטלגרם – לא ניתן להעלות
        val (tooBig, fitting) = dated.partition { it.first.size > MAX_PART_BYTES }
        if (fitting.isEmpty()) return@withContext Result(0, 0, tooBig.map { it.first.displayName }, 0)

        val names = Naming.fileNames(fitting.map { (item, captured) -> captured to Naming.extension(item.displayName, item.mimeType) })
        val sources = fitting.zip(names) { (item, captured), name -> ZipSource(name, item, captured) }
        val parts = Naming.splitBySize(sources, { it.item.size }, MAX_PART_BYTES)
        val baseName = Naming.zipBaseName(sources.first().captured.toLocalDate(), sources.last().captured.toLocalDate())

        val zipDir = File(context.cacheDir, "zips")
        // שאריות מגיבוי שנקטע באמצע
        zipDir.deleteRecursively()
        zipDir.mkdirs()

        val keepLocation = MediaPermissions.hasLocationAccess(context)
        val builder = ZipBuilder(context.contentResolver)
        var sentFiles = 0
        var missing = 0
        var zips = 0
        for ((index, part) in parts.withIndex()) {
            val zipName = Naming.partName(baseName, index + 1, parts.size)
            val partBytes = part.sumOf { it.item.size }
            if (zipDir.usableSpace < partBytes + FREE_SPACE_MARGIN) {
                throw BackupException("אין מספיק מקום פנוי בטלפון כדי לארוז ${megabytes(partBytes)} (צריך עוד ${megabytes(partBytes + FREE_SPACE_MARGIN - zipDir.usableSpace)}).")
            }
            val zipFile = File(zipDir, zipName)
            try {
                progress("אורז $zipName…")
                val written = builder.write(part, zipFile, keepLocation)
                missing += written.missing
                if (written.files == 0) continue

                progress("שולח $zipName (${megabytes(zipFile.length())})…")
                val partLabel = if (parts.size > 1) "\nחלק ${index + 1} מתוך ${parts.size}" else ""
                val caption = "📦 $baseName\n${countText(written.images, written.videos)} · ${megabytes(zipFile.length())}$partLabel"
                telegram.sendDocument(chatId, zipFile, caption)
                sentFiles += written.files
                zips++
            } finally {
                zipFile.delete()
            }
        }
        Result(sentFiles, zips, tooBig.map { it.first.displayName }, missing)
    }

    private companion object {
        // מגבלת טלגרם לחשבון רגיל: 2GB לקובץ. משאירים מרווח
        const val MAX_PART_BYTES = 1_900_000_000L
        const val FREE_SPACE_MARGIN = 50L * 1024 * 1024
    }
}

fun megabytes(bytes: Long): String = String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))

fun countText(images: Int, videos: Int): String {
    val parts = ArrayList<String>()
    if (images > 0) parts += if (images == 1) "תמונה אחת" else "$images תמונות"
    if (videos > 0) parts += if (videos == 1) "סרטון אחד" else "$videos סרטונים"
    return parts.joinToString(", ")
}
