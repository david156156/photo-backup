package com.photobackup.app.telegram

/** מתרגם שגיאה של טלגרם להודעה בעברית. שגיאה לא מוכרת – מוצגת עם הטקסט המקורי */
fun telegramErrorText(error: Throwable): String {
    if (error !is TelegramException) return "שגיאה: ${error.message ?: error.javaClass.simpleName}"
    val text = error.message ?: ""
    val upper = text.uppercase()
    val retryAfter = Regex("""retry after (\d+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
    return when {
        retryAfter != null || upper.contains("FLOOD_WAIT") ->
            "טלגרם ביקש להמתין${retryAfter?.let { " $it שניות" } ?: ""} לפני ניסיון נוסף."
        upper.contains("API_ID_INVALID") || upper.contains("API_ID_PUBLISHED_FLOOD") ->
            "ה-api_id או ה-api_hash לא נכונים. העתק אותם שוב מ-my.telegram.org."
        upper.contains("PHONE_NUMBER_INVALID") -> "מספר הטלפון לא תקין. כתוב אותו עם קידומת מדינה, למשל +972501234567."
        upper.contains("PHONE_NUMBER_BANNED") -> "המספר הזה חסום בטלגרם."
        upper.contains("PHONE_CODE_INVALID") -> "הקוד שגוי. בדוק שוב בהודעה מטלגרם."
        upper.contains("PHONE_CODE_EXPIRED") -> "פג תוקף הקוד. התחל מחדש."
        upper.contains("PASSWORD_HASH_INVALID") -> "הסיסמה שגויה."
        upper.contains("CHANNEL_NOT_LOADED") || upper.contains("CHAT NOT FOUND") ->
            "טלגרם לא מצא את הערוץ. חפש ובחר אותו שוב (למעלה), ונסה שוב."
        upper.contains("NOT_A_MEMBER") -> "אתה לא חבר בערוץ של הקישור הזה."
        upper.contains("INVITE_HASH") -> "קישור ההזמנה לא תקין או שפג תוקפו."
        upper.contains("USERNAME_NOT_OCCUPIED") || upper.contains("USERNAME_INVALID") ->
            "לא נמצא ערוץ עם שם המשתמש הזה."
        upper.contains("CHAT_WRITE_FORBIDDEN") || upper.contains("CHAT_ADMIN_REQUIRED") ->
            "אין לך הרשאה לפרסם בערוץ הזה."
        upper.contains("FILE_PARTS_INVALID") || upper.contains("FILE_TOO_BIG") || upper.contains("TOO BIG") ->
            "הקובץ גדול מדי לטלגרם."
        upper.contains("NETWORK") || upper.contains("CONNECTION") ->
            "אין חיבור לטלגרם. בדוק את האינטרנט."
        else -> "טלגרם החזיר שגיאה: $text"
    }
}
