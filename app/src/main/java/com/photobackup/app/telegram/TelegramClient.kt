package com.photobackup.app.telegram

import android.content.Context
import android.os.Build
import com.photobackup.app.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** שגיאה שטלגרם החזיר (קוד + טקסט באנגלית, למשל PHONE_CODE_INVALID) */
class TelegramException(val code: Int, message: String) : Exception(message)

data class Channel(val id: Long, val title: String, val supergroupId: Long)

/**
 * עטיפה ל-TDLib: החיבור לחשבון האישי, שליחת בקשות כ-suspend, ושליחת קבצים לערוץ.
 * פרטים: docs/telegram.md
 */
class TelegramClient(context: Context, private val settings: Settings) {

    private val databaseDirectory = File(context.filesDir, "tdlib").absolutePath
    private val filesDirectory = File(context.filesDir, "tdlib-files").absolutePath

    private val _authState = MutableStateFlow<TdApi.AuthorizationState?>(null)

    /** מצב ההתחברות הנוכחי לפי TDLib. null = עוד לא התקבל */
    val authState: StateFlow<TdApi.AuthorizationState?> = _authState

    private val _startupError = MutableStateFlow<String?>(null)

    /** שגיאה בהפעלת TDLib עם ה-api_id/api_hash השמורים (למשל ערכים שגויים) */
    val startupError: StateFlow<String?> = _startupError

    // הודעות שנשלחו ומחכות לאישור מהשרת: מזהה ההודעה הזמני → תוצאה
    private val pendingMessages = ConcurrentHashMap<Long, CompletableDeferred<TdApi.Message>>()

    // כל השיחות ש-TDLib מכיר: מזהה → כותרת וסוג. מתעדכן מהעדכונים (UpdateNewChat / UpdateChatTitle),
    // כי GetChats לפי התיעוד של TDLib הוא "לצורכי מידע בלבד" ולא כולל בהכרח שיחות חדשות (נבדק בטלפון 10.12.2026)
    private val knownChats = ConcurrentHashMap<Long, KnownChat>()

    private data class KnownChat(val title: String, val type: TdApi.ChatType)

    // הגישה ללקוח דרך מנעול: העדכון הראשון יכול להגיע מחוט של TDLib עוד לפני שהשמה של הלקוח הסתיימה
    private val clientLock = Any()
    private lateinit var client: Client

    init {
        // מצמצם את הלוג הפנימי של TDLib לשגיאות בלבד. הפקודה הזו מותרת להרצה סינכרונית
        try {
            Client.execute(TdApi.SetLogVerbosityLevel(1))
        } catch (e: Exception) {
            // לא קריטי – רק כמות הלוג
        }
        createClient()
    }

    private fun createClient() {
        synchronized(clientLock) {
            client = Client.create({ onUpdate(it) }, null, null)
        }
    }

    private fun currentClient(): Client = synchronized(clientLock) { client }

    // ---- עדכונים מ-TDLib (מגיעים בחוט של TDLib, לפי הסדר) ----

    private fun onUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> onAuthorizationState(update.authorizationState)
            is TdApi.UpdateNewChat -> knownChats[update.chat.id] = KnownChat(update.chat.title, update.chat.type)
            is TdApi.UpdateChatTitle ->
                knownChats.computeIfPresent(update.chatId) { _, chat -> chat.copy(title = update.title) }
            is TdApi.UpdateMessageSendSucceeded ->
                pendingMessages.remove(update.oldMessageId)?.complete(update.message)
            is TdApi.UpdateMessageSendFailed ->
                pendingMessages.remove(update.oldMessageId)
                    ?.completeExceptionally(TelegramException(update.error.code, update.error.message))
        }
    }

    private fun onAuthorizationState(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val credentials = settings.apiCredentials()
                if (credentials != null) sendParameters(credentials)
            }
            // אחרי התנתקות הלקוח נסגר ואי אפשר להשתמש בו יותר – יוצרים חדש
            is TdApi.AuthorizationStateClosed -> createClient()
        }
        _authState.value = state
    }

    private fun sendParameters(credentials: Settings.ApiCredentials) {
        val parameters = TdApi.SetTdlibParameters(
            false, // useTestDc
            databaseDirectory,
            filesDirectory,
            ByteArray(0), // databaseEncryptionKey – התיקייה ממילא באחסון הפרטי של האפליקציה
            true, // useFileDatabase
            true, // useChatInfoDatabase
            false, // useMessageDatabase – לא צריך היסטוריית הודעות
            false, // useSecretChats
            credentials.apiId,
            credentials.apiHash,
            "he",
            Build.MODEL ?: "Android",
            Build.VERSION.RELEASE ?: "",
            "0.1",
        )
        currentClient().send(parameters) { result ->
            if (result is TdApi.Error) {
                // ערכים שגויים – מוחקים אותם כדי שהמסך יבקש להזין מחדש
                settings.clearApiCredentials()
                _startupError.value = result.message
                // מפעילים מחדש את הרינדור של אותו מצב
                _authState.value = null
                _authState.value = TdApi.AuthorizationStateWaitTdlibParameters()
            } else {
                _startupError.value = null
            }
        }
    }

    // ---- בקשות ----

    /** שולח בקשה ל-TDLib ומחכה לתשובה. שגיאה מטלגרם נזרקת כ-TelegramException */
    suspend fun <T : TdApi.Object> send(function: TdApi.Function<T>): T =
        suspendCancellableCoroutine { continuation ->
            currentClient().send(function) { result ->
                if (result is TdApi.Error) {
                    continuation.resumeWithException(TelegramException(result.code, result.message))
                } else {
                    @Suppress("UNCHECKED_CAST")
                    continuation.resume(result as T)
                }
            }
        }

    // ---- התחברות ----

    /** שומר את api_id/api_hash ומפעיל את TDLib איתם */
    fun submitApiCredentials(credentials: Settings.ApiCredentials) {
        settings.saveApiCredentials(credentials)
        _startupError.value = null
        sendParameters(credentials)
    }

    suspend fun submitPhoneNumber(phoneNumber: String) {
        send(TdApi.SetAuthenticationPhoneNumber(phoneNumber, null))
    }

    suspend fun submitCode(code: String) {
        send(TdApi.CheckAuthenticationCode(code))
    }

    suspend fun submitPassword(password: String) {
        send(TdApi.CheckAuthenticationPassword(password))
    }

    suspend fun logOut() {
        send(TdApi.LogOut())
    }

    suspend fun me(): TdApi.User = send(TdApi.GetMe())

    // ---- ערוצים ----

    /** כל הערוצים (כולל בארכיון) שאני יוצר או מנהל בהם עם הרשאה לפרסם */
    suspend fun adminChannels(): List<Channel> {
        // מוודא ש-TDLib טען מהשרת את כל השיחות; כל שיחה שנטענת מגיעה כ-UpdateNewChat ל-knownChats
        for (list in listOf(TdApi.ChatListMain(), TdApi.ChatListArchive())) loadAllChats(list)

        val result = ArrayList<Channel>()
        for ((chatId, chat) in knownChats.entries.toList()) {
            val type = chat.type as? TdApi.ChatTypeSupergroup ?: continue
            if (!type.isChannel) continue
            // ערוץ שנמחק או שאין אליו גישה – מדלגים עליו, לא מפילים את כל הרשימה
            val supergroup = try {
                send(TdApi.GetSupergroup(type.supergroupId))
            } catch (e: TelegramException) {
                continue
            }
            if (canPost(supergroup.status)) result += Channel(chatId, chat.title, type.supergroupId)
        }
        return result.sortedBy { it.title }
    }

    /** טוען את רשימת השיחות מהשרת. טלגרם מחזיר 404 כשכבר נטען הכל */
    private suspend fun loadAllChats(list: TdApi.ChatList) {
        repeat(MAX_LOAD_ROUNDS) {
            try {
                send(TdApi.LoadChats(list, MAX_CHATS))
            } catch (e: TelegramException) {
                if (e.code == 404) return
                throw e
            }
        }
    }

    /** כמה שיחות TDLib מכיר כרגע (לאבחון כשערוץ לא נמצא) */
    val knownChatCount: Int get() = knownChats.size

    /** תוצאת חיפוש: ערוצים מתאימים, וגם מה נמצא ולא התאים – כדי להסביר למשתמש למה */
    data class SearchResult(val channels: List<Channel>, val foundNotChannel: Boolean, val foundWithoutRights: Boolean)

    /** מחפש ערוץ לפי שם, קישור הזמנה (t.me/+…) או שם משתמש (@name / t.me/name) */
    suspend fun findChannels(query: ChannelQuery): SearchResult {
        val chatIds = LinkedHashSet<Long>()
        when (query) {
            is ChannelQuery.InviteLink -> {
                val info = send(TdApi.CheckChatInviteLink(query.url))
                // 0 = אני לא חבר בערוץ
                if (info.chatId == 0L) throw TelegramException(400, "NOT_A_MEMBER")
                chatIds += info.chatId
            }
            is ChannelQuery.Username -> chatIds += send(TdApi.SearchPublicChat(query.username)).id
            is ChannelQuery.Title -> {
                // חיפוש בשרת (גם שיחות שעוד לא נטענו לטלפון) וגם בשיחות המוכרות
                chatIds += send(TdApi.SearchChatsOnServer(query.text, null, SEARCH_LIMIT)).chatIds.toList()
                chatIds += send(TdApi.SearchChats(query.text, null, SEARCH_LIMIT)).chatIds.toList()
            }
        }

        val channels = ArrayList<Channel>()
        var foundNotChannel = false
        var foundWithoutRights = false
        for (chatId in chatIds) {
            val chat = send(TdApi.GetChat(chatId))
            val type = chat.type as? TdApi.ChatTypeSupergroup
            if (type == null || !type.isChannel) {
                foundNotChannel = true
                continue
            }
            val supergroup = send(TdApi.GetSupergroup(type.supergroupId))
            if (canPost(supergroup.status)) channels += Channel(chat.id, chat.title, type.supergroupId) else foundWithoutRights = true
        }
        return SearchResult(channels, foundNotChannel, foundWithoutRights)
    }

    private fun canPost(status: TdApi.ChatMemberStatus): Boolean = when (status) {
        is TdApi.ChatMemberStatusCreator -> true
        is TdApi.ChatMemberStatusAdministrator -> status.rights.canPostMessages
        else -> false
    }

    // ---- מחיקה והורדה (לאיחוד זיפים) ----

    /** מוחק הודעות מהערוץ (לכל המשתמשים) */
    suspend fun deleteMessages(chatId: Long, messageIds: List<Long>) {
        if (messageIds.isEmpty()) return
        send(TdApi.DeleteMessages(chatId, messageIds.toLongArray(), true))
    }

    /** קובץ שהורד מטלגרם: המזהה שלו ב-TDLib (כדי למחוק אחר כך) והמיקום בטלפון */
    data class Downloaded(val fileId: Int, val file: File)

    /** מוריד את הקובץ שמצורף להודעה בערוץ, ומחכה עד שההורדה הסתיימה */
    suspend fun downloadDocument(chatId: Long, messageId: Long): Downloaded {
        val message = send(TdApi.GetMessage(chatId, messageId))
        val content = message.content as? TdApi.MessageDocument
            ?: throw TelegramException(404, "NOT_A_DOCUMENT")
        val file = send(TdApi.DownloadFile(content.document.document.id, 32, 0, 0, true))
        if (!file.local.isDownloadingCompleted || file.local.path.isNullOrEmpty()) {
            throw TelegramException(500, "DOWNLOAD_FAILED")
        }
        return Downloaded(file.id, File(file.local.path))
    }

    /** מוחק מהטלפון קובץ ש-TDLib הוריד */
    suspend fun deleteDownloaded(fileId: Int) {
        try {
            send(TdApi.DeleteFile(fileId))
        } catch (e: TelegramException) {
            // לא קריטי – רק מקום בטלפון
        }
    }

    // ---- שליחת קבצים ----

    /**
     * מוודא ש-TDLib טען את הערוץ לזיכרון לפני שליחה. בלי זה, אחרי הפעלה מחדש של האפליקציה
     * SendMessage מחזיר "Chat not found" (נבדק בטלפון 10.12.2026).
     * GetChat – מהמטמון המקומי; ואם אין שם – CreateSupergroupChat לפי מזהה ה-supergroup.
     */
    suspend fun openChannel(chatId: Long, supergroupId: Long) {
        try {
            send(TdApi.GetChat(chatId))
            return
        } catch (e: TelegramException) {
            if (supergroupId == 0L) throw TelegramException(e.code, "CHANNEL_NOT_LOADED")
        }
        val chat = send(TdApi.CreateSupergroupChat(supergroupId, false))
        if (chat.id != chatId) throw TelegramException(400, "CHANNEL_NOT_LOADED")
    }

    /**
     * שולח קובץ כמסמך (בלי דחיסה) ומחכה עד שההעלאה לשרת הסתיימה.
     * TDLib מחזיר מיד הודעה זמנית, וההצלחה/כישלון מגיעים אחר כך כעדכון.
     */
    suspend fun sendDocument(chatId: Long, file: File, caption: String): TdApi.Message {
        val content = TdApi.InputMessageDocument(
            TdApi.InputDocument(TdApi.InputFileLocal(file.absolutePath), null, true),
            TdApi.FormattedText(caption, emptyArray<TdApi.TextEntity>()),
        )
        val request = TdApi.SendMessage(chatId, null, null, null, null, content)
        val done = CompletableDeferred<TdApi.Message>()

        val temporary = suspendCancellableCoroutine<TdApi.Message> { continuation ->
            currentClient().send(request) { result ->
                if (result is TdApi.Error) {
                    continuation.resumeWithException(TelegramException(result.code, result.message))
                } else {
                    val message = result as TdApi.Message
                    // נרשמים כאן, בחוט של TDLib, לפני שעדכון ההצלחה יכול להגיע
                    pendingMessages[message.id] = done
                    continuation.resume(message)
                }
            }
        }
        try {
            return done.await()
        } finally {
            pendingMessages.remove(temporary.id)
        }
    }

    private companion object {
        const val MAX_CHATS = 500
        const val MAX_LOAD_ROUNDS = 20
        const val SEARCH_LIMIT = 50
    }
}
