package com.photobackup.app.telegram

/** מה המשתמש הקליד בשדה החיפוש: קישור הזמנה, שם משתמש של ערוץ ציבורי, או שם לחיפוש */
sealed interface ChannelQuery {
    /** קישור הזמנה לערוץ פרטי, בצורה ש-TDLib מקבל: https://t.me/+HASH */
    data class InviteLink(val url: String) : ChannelQuery

    /** ערוץ ציבורי: @name או t.me/name */
    data class Username(val username: String) : ChannelQuery

    /** כל טקסט אחר – חיפוש לפי שם הערוץ */
    data class Title(val text: String) : ChannelQuery
}

object ChannelLinks {
    private val inviteLink = Regex("""^(?:https?://)?(?:t\.me|telegram\.me)/(?:\+|joinchat/)([\w-]+)/?$""", RegexOption.IGNORE_CASE)
    private val tgInvite = Regex("""^tg://join\?invite=([\w-]+)$""", RegexOption.IGNORE_CASE)
    private val usernameLink = Regex("""^(?:https?://)?(?:t\.me|telegram\.me)/([A-Za-z][A-Za-z0-9_]{3,31})/?$""", RegexOption.IGNORE_CASE)
    private val atUsername = Regex("""^@([A-Za-z][A-Za-z0-9_]{3,31})$""")

    /** מפענח את הטקסט. null = טקסט ריק */
    fun parse(raw: String): ChannelQuery? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val hash = inviteLink.find(text)?.groupValues?.get(1) ?: tgInvite.find(text)?.groupValues?.get(1)
        if (hash != null) return ChannelQuery.InviteLink("https://t.me/+$hash")
        val username = usernameLink.find(text)?.groupValues?.get(1) ?: atUsername.find(text)?.groupValues?.get(1)
        if (username != null) return ChannelQuery.Username(username)
        return ChannelQuery.Title(text)
    }
}
