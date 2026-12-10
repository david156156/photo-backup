package com.photobackup.app.backup

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** שמות הקבצים בתוך הזיפ ושם הזיפ עצמו (docs/architecture.md → "שמות"). לוגיקה טהורה – בלי אנדרואיד */
object Naming {

    private val fileFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.US)
    private val dayFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

    /** סיומת הקובץ באותיות קטנות: מהשם המקורי, ואם אין – לפי סוג הקובץ */
    fun extension(displayName: String, mimeType: String?): String {
        val fromName = displayName.substringAfterLast('.', "").lowercase(Locale.US)
        if (fromName.isNotEmpty() && fromName.length <= 5 && fromName.all { it.isLetterOrDigit() }) return fromName
        return when (mimeType?.lowercase(Locale.US)) {
            "image/jpeg" -> "jpg"
            "image/heic", "image/heif" -> "heic"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/3gpp" -> "3gp"
            "video/quicktime" -> "mov"
            else -> "bin"
        }
    }

    /**
     * שם לכל קובץ לפי תאריך הצילום: 2026-12-10_14-32-05.jpg.
     * כמה קבצים באותה שנייה (ואותה סיומת) → _2, _3… לפי הסדר שהתקבל.
     */
    fun fileNames(items: List<Pair<LocalDateTime, String>>): List<String> {
        val used = HashSet<String>()
        return items.map { (captured, extension) ->
            val base = captured.format(fileFormatter)
            var name = "$base.$extension"
            var counter = 2
            while (!used.add(name)) {
                name = "${base}_$counter.$extension"
                counter++
            }
            name
        }
    }

    /** שם הזיפ (בלי סיומת): יום אחד – "2026-12-10", טווח – "2026-12-01 עד 2026-12-08" */
    fun zipBaseName(first: LocalDate, last: LocalDate): String {
        val (from, to) = if (first <= last) first to last else last to first
        return if (from == to) from.format(dayFormatter) else "${from.format(dayFormatter)} עד ${to.format(dayFormatter)}"
    }

    /** שם קובץ הזיפ, עם "חלק X מתוך Y" כשיש יותר מחלק אחד */
    fun partName(baseName: String, index: Int, count: Int): String =
        if (count <= 1) "$baseName.zip" else "$baseName חלק $index מתוך $count.zip"

    /**
     * מחלק לחלקים לפי סדר, כך שכל חלק עד maxBytes.
     * פריט שגדול לבד מ-maxBytes מקבל חלק משלו (את הסינון של קבצים גדולים מדי עושים לפני כן).
     */
    fun <T> splitBySize(items: List<T>, size: (T) -> Long, maxBytes: Long): List<List<T>> {
        val parts = ArrayList<List<T>>()
        var current = ArrayList<T>()
        var currentSize = 0L
        for (item in items) {
            val itemSize = size(item)
            if (current.isNotEmpty() && currentSize + itemSize > maxBytes) {
                parts += current
                current = ArrayList()
                currentSize = 0L
            }
            current += item
            currentSize += itemSize
        }
        if (current.isNotEmpty()) parts += current
        return parts
    }
}
