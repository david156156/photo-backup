package com.photobackup.app.backup

import android.content.Context
import android.net.Uri
import com.photobackup.app.Settings
import com.photobackup.app.telegram.TelegramClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/** שגיאה בגיבוי עם הודעה בעברית למשתמש */
class BackupException(message: String) : Exception(message)

/**
 * הגיבוי (docs/architecture.md): קבצים חדשים עולים בזיפ יומי; כשהממתינים מגיעים לסף או לגיל 30 יום –
 * זיפ מאוחד אחד במקומם, והיומיים נמחקים מהערוץ רק אחרי שהמאוחד עלה ונשמר.
 */
class BackupRunner(
    private val context: Context,
    private val settings: Settings,
    private val telegram: TelegramClient,
    private val db: BackupDb,
) {

    enum class Outcome { NOTHING_NEW, DAILY, CONSOLIDATED, RELABELED }

    data class Result(
        val outcome: Outcome,
        val sentFiles: Int,
        val zips: Int,
        /** כמה זיפים יומיים נמחקו מהערוץ */
        val deletedZips: Int,
        val tooBig: List<String>,
        val warnings: List<String>,
    )

    private val builder = ZipBuilder(context.contentResolver)
    private val zipDir = File(context.cacheDir, "zips")
    private val extractDir = File(context.cacheDir, "extracted")

    /** גיבוי אחד בכל פעם (כפתור + בעתיד הרצה אוטומטית) */
    suspend fun backupNow(progress: (String) -> Unit): Result = lock.withLock {
        withContext(Dispatchers.IO) { run(progress) }
    }

    private suspend fun run(progress: (String) -> Unit): Result {
        val chatId = settings.channelId
        if (chatId == 0L) throw BackupException("קודם בחר ערוץ.")
        progress("מתחבר לערוץ…")
        telegram.openChannel(chatId, settings.channelSupergroupId)

        val warnings = ArrayList<String>()
        // זיפים יומיים שאוחדו בפעם הקודמת ולא נמחקו (למשל בגלל ניתוק)
        var deletedZips = deleteObsoleteZips(warnings)

        progress("מחפש תמונות וסרטונים חדשים…")
        val known = db.knownUris()
        val items = MediaScanner(context.contentResolver).cameraItemsSince(settings.backupStartSeconds)
            .filter { it.uri.toString() !in known }

        progress("קורא תאריכי צילום (${items.size} קבצים)…")
        val dates = CaptureDates(context)
        val dated = items.map { it to dates.read(it) }

        // קובץ בודד גדול מהמותר בטלגרם – לא ניתן להעלות. נרשם כדי לא לנסות שוב כל יום
        val (tooBig, fitting) = dated.partition { it.first.size > MAX_PART_BYTES }
        if (tooBig.isNotEmpty()) {
            db.recordTooBig(tooBig.map { (item, captured) ->
                StoredFile(item.uri.toString(), item.displayName, captured, item.size, item.isVideo, BackupDb.FILE_TOO_BIG, 0)
            })
        }
        val tooBigNames = tooBig.map { it.first.displayName }

        // השם הזמני שומר רק את הסיומת; השמות הסופיים נקבעים לפני האריזה
        val newSources = fitting.map { (item, captured) ->
            ZipSource(
                key = item.uri.toString(),
                name = "file." + Naming.extension(item.displayName, item.mimeType),
                captured = captured,
                isVideo = item.isVideo,
                size = item.size,
                uri = item.uri,
            )
        }

        val pendingFiles = db.pendingFiles()
        val pendingZips = db.pendingZips()
        val nowSeconds = System.currentTimeMillis() / 1000
        val plan = BackupPlanner.decide(
            BackupPlanner.State(
                pendingBytes = pendingFiles.sumOf { it.size },
                pendingZips = pendingZips.size,
                oldestPendingUploadedAt = pendingZips.minOfOrNull { it.uploadedAt },
                newBytes = newSources.sumOf { it.size },
                newFiles = newSources.size,
            ),
            nowSeconds,
            settings.consolidateThresholdMb.toLong() * MB,
            MAX_PENDING_AGE_SECONDS,
        )

        return when (plan) {
            BackupPlanner.Plan.NOTHING -> Result(Outcome.NOTHING_NEW, 0, 0, deletedZips, tooBigNames, warnings)

            BackupPlanner.Plan.RELABEL_SINGLE_DAILY -> {
                db.relabelAsConsolidated(pendingZips.single().messageId)
                Result(Outcome.RELABELED, 0, 0, deletedZips, tooBigNames, warnings)
            }

            BackupPlanner.Plan.DAILY -> {
                val (files, zips) = uploadDaily(chatId, newSources, progress)
                Result(Outcome.DAILY, files, zips, deletedZips, tooBigNames, warnings)
            }

            BackupPlanner.Plan.CONSOLIDATE -> {
                val consolidated = consolidate(chatId, pendingFiles, pendingZips, newSources, progress, warnings)
                if (consolidated == null) {
                    // האיחוד נדחה – לפחות מגבים את החדשים בזיפ יומי
                    if (newSources.isEmpty()) {
                        Result(Outcome.NOTHING_NEW, 0, 0, deletedZips, tooBigNames, warnings)
                    } else {
                        val (files, zips) = uploadDaily(chatId, newSources, progress)
                        Result(Outcome.DAILY, files, zips, deletedZips, tooBigNames, warnings)
                    }
                } else {
                    progress("מוחק מהערוץ את הזיפים היומיים שאוחדו…")
                    deletedZips += deleteObsoleteZips(warnings)
                    Result(Outcome.CONSOLIDATED, consolidated.first, consolidated.second, deletedZips, tooBigNames, warnings)
                }
            }
        }
    }

    // ---- זיפ יומי ----

    /** מעלה את הקבצים החדשים בזיפ יומי. כל חלק נשמר במסד הנתונים מיד אחרי שעלה. מחזיר (קבצים, זיפים) */
    private suspend fun uploadDaily(chatId: Long, sources: List<ZipSource>, progress: (String) -> Unit): Pair<Int, Int> {
        var files = 0
        var zips = 0
        uploadParts(chatId, named(sources), BackupDb.KIND_DAILY, progress) { zip, written ->
            db.recordDaily(zip, written.map { it.toStored(BackupDb.FILE_DAILY, zip.messageId) })
            files += written.size
            zips++
        }
        return files to zips
    }

    // ---- איחוד ----

    /**
     * זיפ מאוחד של כל הממתינים + החדשים. מחזיר (קבצים, זיפים), או null אם האיחוד נדחה
     * (לא הצלחנו להשיג קובץ שנמחק מהטלפון מתוך הזיפ היומי שבערוץ).
     */
    private suspend fun consolidate(
        chatId: Long,
        pendingFiles: List<StoredFile>,
        pendingZips: List<StoredZip>,
        newSources: List<ZipSource>,
        progress: (String) -> Unit,
        warnings: MutableList<String>,
    ): Pair<Int, Int>? {
        extractDir.deleteRecursively()
        extractDir.mkdirs()
        val downloads = ArrayList<TelegramClient.Downloaded>()
        try {
            progress("בודק את הקבצים שממתינים לאיחוד…")
            val pendingSources = ArrayList<ZipSource>()
            val missingByZip = LinkedHashMap<Long, MutableList<StoredFile>>()
            for (file in pendingFiles) {
                val uri = Uri.parse(file.uri)
                if (builder.exists(uri)) {
                    pendingSources += file.toSource(uri = uri, extracted = null)
                } else {
                    missingByZip.getOrPut(file.zipMessageId) { ArrayList() } += file
                }
            }

            // קבצים שנמחקו מהטלפון – לוקחים מהזיפ היומי שבערוץ
            for ((zipMessageId, files) in missingByZip) {
                val zipChatId = pendingZips.firstOrNull { it.messageId == zipMessageId }?.chatId ?: chatId
                progress("מוריד מהערוץ ${files.size} קבצים שנמחקו מהטלפון…")
                val downloaded = try {
                    telegram.downloadDocument(zipChatId, zipMessageId)
                } catch (e: Exception) {
                    warnings += "האיחוד נדחה: לא הצלחתי להוריד מהערוץ קבצים שנמחקו מהטלפון. אנסה שוב בגיבוי הבא."
                    return null
                }
                downloads += downloaded
                ZipFile(downloaded.file).use { zip ->
                    for (file in files) {
                        val entry = zip.getEntry(file.name)
                        if (entry == null) {
                            warnings += "האיחוד נדחה: הקובץ ${file.name} לא נמצא בזיפ היומי שבערוץ."
                            return null
                        }
                        val target = File(extractDir, "${zipMessageId}_${file.name}")
                        zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
                        pendingSources += file.toSource(uri = null, extracted = target)
                    }
                }
            }

            val all = named(pendingSources + newSources)
            val uploadedZips = ArrayList<StoredZip>()
            val writtenFiles = ArrayList<StoredFile>()
            uploadParts(chatId, all, BackupDb.KIND_CONSOLIDATED, progress) { zip, written ->
                uploadedZips += zip
                writtenFiles += written.map { it.toStored(BackupDb.FILE_CONSOLIDATED, zip.messageId) }
            }

            // הגנה: קובץ ממתין שלא נכנס לזיפ המאוחד (נמחק ממש עכשיו) – הזיפ היומי שלו לא נמחק
            val writtenKeys = writtenFiles.map { it.uri }.toHashSet()
            val keepZipIds = pendingFiles.filter { it.uri !in writtenKeys }.map { it.zipMessageId }.toHashSet()
            val replaced = pendingZips.map { it.messageId }.filter { it !in keepZipIds }
            if (keepZipIds.isNotEmpty()) {
                warnings += "חלק מהקבצים לא נכנסו לזיפ המאוחד, ולכן ${keepZipIds.size} זיפים יומיים נשארו בערוץ."
            }

            db.recordConsolidated(uploadedZips, writtenFiles, replaced)
            return writtenFiles.size to uploadedZips.size
        } finally {
            downloads.forEach { telegram.deleteDownloaded(it.fileId) }
            extractDir.deleteRecursively()
        }
    }

    /** מוחק מהערוץ זיפים יומיים שכבר אוחדו. מחזיר כמה נמחקו */
    private suspend fun deleteObsoleteZips(warnings: MutableList<String>): Int {
        val obsolete = db.obsoleteZips()
        var deleted = 0
        for ((zipChatId, zips) in obsolete.groupBy { it.chatId }) {
            val ids = zips.map { it.messageId }
            try {
                telegram.deleteMessages(zipChatId, ids)
                db.removeZips(ids)
                deleted += ids.size
            } catch (e: Exception) {
                warnings += "לא הצלחתי למחוק מהערוץ ${ids.size} זיפים יומיים שכבר אוחדו. אנסה שוב בגיבוי הבא."
            }
        }
        return deleted
    }

    // ---- אריזה והעלאה ----

    /**
     * אורז ומעלה בחלקים של עד 1.9GB. אחרי כל חלק שעלה – onUploaded(הזיפ, הקבצים שנכנסו אליו בפועל).
     * sources כבר ממוינים ועם שמות סופיים.
     */
    private suspend fun uploadParts(
        chatId: Long,
        sources: List<ZipSource>,
        kind: String,
        progress: (String) -> Unit,
        onUploaded: (StoredZip, List<ZipSource>) -> Unit,
    ) {
        if (sources.isEmpty()) return
        val parts = Naming.splitBySize(sources, { it.size }, MAX_PART_BYTES)
        val baseName = Naming.zipBaseName(sources.first().captured.toLocalDate(), sources.last().captured.toLocalDate())
        val keepLocation = MediaPermissions.hasLocationAccess(context)
        zipDir.deleteRecursively()
        zipDir.mkdirs()

        for ((index, part) in parts.withIndex()) {
            val zipName = Naming.partName(baseName, index + 1, parts.size)
            val partBytes = part.sumOf { it.size }
            if (zipDir.usableSpace < partBytes + FREE_SPACE_MARGIN) {
                throw BackupException(
                    "אין מספיק מקום פנוי בטלפון כדי לארוז ${megabytes(partBytes)} " +
                        "(צריך עוד ${megabytes(partBytes + FREE_SPACE_MARGIN - zipDir.usableSpace)}).",
                )
            }
            val zipFile = File(zipDir, zipName)
            try {
                progress("אורז $zipName…")
                val written = builder.write(part, zipFile, keepLocation)
                if (written.isEmpty()) continue

                progress("שולח $zipName (${megabytes(zipFile.length())})…")
                val label = if (kind == BackupDb.KIND_DAILY) "📦 יומי" else "🗂 מאוחד"
                val partLabel = if (parts.size > 1) "\nחלק ${index + 1} מתוך ${parts.size}" else ""
                val caption = "$label · $baseName\n" +
                    "${countText(written.count { !it.isVideo }, written.count { it.isVideo })} · ${megabytes(zipFile.length())}$partLabel"
                val message = telegram.sendDocument(chatId, zipFile, caption)
                val zip = StoredZip(message.id, chatId, kind, zipName, System.currentTimeMillis() / 1000, BackupDb.ZIP_ACTIVE)
                onUploaded(zip, written)
            } finally {
                zipFile.delete()
            }
        }
    }

    /** ממיין לפי תאריך צילום ונותן שמות סופיים (התאריך + הסיומת מהשם הקודם) */
    private fun named(sources: List<ZipSource>): List<ZipSource> {
        val sorted = sources.sortedBy { it.captured }
        val names = Naming.fileNames(sorted.map { it.captured to it.name.substringAfterLast('.', "bin") })
        return sorted.zip(names) { source, name -> source.copy(name = name) }
    }

    private fun ZipSource.toStored(state: String, zipMessageId: Long) =
        StoredFile(key, name, captured, size, isVideo, state, zipMessageId)

    private fun StoredFile.toSource(uri: Uri?, extracted: File?) =
        ZipSource(this.uri, name, captured, isVideo, size, uri, extracted)

    private companion object {
        val lock = Mutex()
        const val MB = 1024L * 1024
        // מגבלת טלגרם לחשבון רגיל: 2GB לקובץ. משאירים מרווח
        const val MAX_PART_BYTES = 1_900_000_000L
        const val FREE_SPACE_MARGIN = 50L * MB
        const val MAX_PENDING_AGE_SECONDS = 30L * 86_400
    }
}

fun megabytes(bytes: Long): String = String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))

fun countText(images: Int, videos: Int): String {
    val parts = ArrayList<String>()
    if (images > 0) parts += if (images == 1) "תמונה אחת" else "$images תמונות"
    if (videos > 0) parts += if (videos == 1) "סרטון אחד" else "$videos סרטונים"
    return parts.joinToString(", ")
}
