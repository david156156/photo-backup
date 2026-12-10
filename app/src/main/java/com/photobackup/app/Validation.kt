package com.photobackup.app

/** בדיקות קלט מהמשתמש. מחזירות ערך מנוקה, או null אם הקלט לא תקין */
object Validation {

    /** api_id: מספר חיובי */
    fun apiId(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf { it > 0 }

    /** api_hash: 32 תווים הקסדצימליים */
    fun apiHash(raw: String): String? =
        raw.trim().lowercase().takeIf { Regex("^[0-9a-f]{32}$").matches(it) }

    /**
     * מספר טלפון בפורמט בינלאומי. מקבל גם רווחים ומקפים, וגם מספר ישראלי מקומי (05x…)
     * שמומר ל-+9725x…
     */
    fun phoneNumber(raw: String): String? {
        val compact = raw.trim().replace(Regex("[\\s\\-()]"), "")
        val international = when {
            compact.startsWith("+") -> compact
            compact.startsWith("00") -> "+" + compact.drop(2)
            compact.startsWith("05") -> "+972" + compact.drop(1)
            else -> return null
        }
        return international.takeIf { Regex("^\\+\\d{8,15}$").matches(it) }
    }

    /** קוד אימות: 4–8 ספרות (רווחים מוסרים) */
    fun loginCode(raw: String): String? =
        raw.replace(Regex("\\s"), "").takeIf { Regex("^\\d{4,8}$").matches(it) }
}
