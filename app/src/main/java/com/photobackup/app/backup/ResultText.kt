package com.photobackup.app.backup

/** תיאור תוצאת גיבוי בעברית – למסך ולשורת "הגיבוי האוטומטי האחרון" */
fun BackupRunner.Result.summary(): String {
    val lines = ArrayList<String>()
    val zipsText = if (zips == 1) "זיפ אחד" else "$zips זיפים"
    lines += when (outcome) {
        BackupRunner.Outcome.NOTHING_NEW -> "אין תמונות או סרטונים חדשים."
        BackupRunner.Outcome.DAILY -> "✅ זיפ יומי: $sentFiles קבצים חדשים ב-$zipsText."
        BackupRunner.Outcome.CONSOLIDATED -> "✅ איחוד: $sentFiles קבצים ב-$zipsText מאוחד."
        BackupRunner.Outcome.RELABELED -> "✅ הזיפ היומי היחיד שהמתין סומן כמאוחד (בלי להעלות שוב)."
    }
    if (deletedZips > 0) lines += "🗑 נמחקו מהערוץ $deletedZips זיפים יומיים שאוחדו."
    if (tooBig.isNotEmpty()) lines += "⚠️ גדולים מדי לטלגרם (לא גובו): ${tooBig.joinToString(", ")}"
    lines += warnings.map { "⚠️ $it" }
    return lines.joinToString("\n")
}
