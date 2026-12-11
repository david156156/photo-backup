package com.photobackup.app

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.photobackup.app.backup.BackupException
import com.photobackup.app.backup.BackupNotifications
import com.photobackup.app.backup.BackupRunner
import com.photobackup.app.backup.BackupWorker
import com.photobackup.app.backup.MediaPermissions
import com.photobackup.app.backup.summary
import com.photobackup.app.telegram.Channel
import com.photobackup.app.telegram.ChannelLinks
import com.photobackup.app.telegram.TelegramException
import com.photobackup.app.telegram.telegramErrorText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/**
 * מסך הניסוי (שלב 1ב): התחברות לחשבון טלגרם, בחירת ערוץ ושליחת קובץ ניסיון.
 * המסך נבנה מקוד (בלי XML) – מסך אחד פשוט שמשתנה לפי מצב ההתחברות.
 */
class MainActivity : ComponentActivity() {

    private val app get() = application as App

    private lateinit var content: LinearLayout
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            val padding = dp(20)
            setPadding(padding, padding, padding, padding)
        }
        column.addView(TextView(this).apply {
            text = "גיבוי תמונות"
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
        })
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        statusText = TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(16), 0, 0)
        }
        column.addView(content)
        column.addView(statusText)

        val scroll = ScrollView(this).apply { addView(column) }
        applySystemInsets(scroll)
        setContentView(scroll)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { app.telegram.authState.collect { render(it) } }
                launch {
                    app.telegram.startupError.collect { message ->
                        if (message != null) showStatus(telegramErrorText(TelegramException(400, message)), isError = true)
                    }
                }
            }
        }
    }

    // ---- מסכים לפי מצב ההתחברות ----

    private fun render(state: TdApi.AuthorizationState?) {
        content.removeAllViews()
        when (state) {
            null -> addText("מתחבר לטלגרם…")
            is TdApi.AuthorizationStateWaitTdlibParameters ->
                if (app.settings.apiCredentials() == null) renderApiCredentialsForm() else addText("מפעיל את טלגרם…")
            is TdApi.AuthorizationStateWaitPhoneNumber -> renderPhoneForm()
            is TdApi.AuthorizationStateWaitCode -> renderCodeForm()
            is TdApi.AuthorizationStateWaitPassword -> renderPasswordForm(state.passwordHint)
            is TdApi.AuthorizationStateReady -> renderReady()
            is TdApi.AuthorizationStateLoggingOut,
            is TdApi.AuthorizationStateClosing,
            is TdApi.AuthorizationStateClosed -> addText("מתנתק…")
            else -> addText("מצב התחברות לא מוכר: ${state.javaClass.simpleName}")
        }
    }

    private fun renderApiCredentialsForm() {
        addText("שלב 1 מתוך 3: הפרטים מ-my.telegram.org → API development tools.")
        val apiIdInput = addInput("api_id", InputType.TYPE_CLASS_NUMBER)
        val apiHashInput = addInput("api_hash", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        addButton("המשך") {
            val apiId = Validation.apiId(apiIdInput.text.toString())
            val apiHash = Validation.apiHash(apiHashInput.text.toString())
            if (apiId == null || apiHash == null) {
                showStatus("api_id צריך להיות מספר, ו-api_hash – 32 תווים (ספרות ואותיות a-f).", isError = true)
                return@addButton
            }
            showStatus("")
            app.telegram.submitApiCredentials(Settings.ApiCredentials(apiId, apiHash))
        }
    }

    private fun renderPhoneForm() {
        addText("שלב 2 מתוך 3: מספר הטלפון של חשבון הטלגרם.")
        val phoneInput = addInput("למשל 050-1234567", InputType.TYPE_CLASS_PHONE)
        addButton("שלח לי קוד") {
            val phone = Validation.phoneNumber(phoneInput.text.toString())
            if (phone == null) {
                showStatus("מספר הטלפון לא תקין.", isError = true)
                return@addButton
            }
            showStatus("שולח…")
            app.telegram.submitPhoneNumber(phone)
            showStatus("")
        }
    }

    private fun renderCodeForm() {
        addText("שלב 3 מתוך 3: הקוד שקיבלת (בדרך כלל בהודעה מטלגרם עצמו, באפליקציה).")
        val codeInput = addInput("קוד", InputType.TYPE_CLASS_NUMBER)
        addButton("התחבר") {
            val code = Validation.loginCode(codeInput.text.toString())
            if (code == null) {
                showStatus("הקוד צריך להיות 4–8 ספרות.", isError = true)
                return@addButton
            }
            showStatus("בודק…")
            app.telegram.submitCode(code)
            showStatus("")
        }
    }

    private fun renderPasswordForm(hint: String) {
        addText("לחשבון יש אימות דו-שלבי. הזן את הסיסמה" + if (hint.isNotBlank()) " (רמז: $hint)." else ".")
        val passwordInput = addInput("סיסמה", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        addButton("התחבר") {
            val password = passwordInput.text.toString()
            if (password.isEmpty()) {
                showStatus("הזן סיסמה.", isError = true)
                return@addButton
            }
            showStatus("בודק…")
            app.telegram.submitPassword(password)
            showStatus("")
        }
    }

    /** האם אזור "הגדרות" פתוח (נשמר רק כל עוד המסך פתוח) */
    private var settingsOpen = false

    private fun renderReady() {
        val who = addText("✅ מחובר לטלגרם.")
        lifecycleScope.launch {
            try {
                val me = app.telegram.me()
                val name = listOf(me.firstName, me.lastName).filter { it.isNotBlank() }.joinToString(" ")
                who.text = "✅ מחובר בתור $name"
            } catch (e: Exception) {
                // השם רק לתצוגה – לא נורא אם לא נטען
            }
        }
        addText(channelLabel())

        val needsChannel = app.settings.channelId == 0L
        if (needsChannel) {
            // בלי ערוץ אין מה לגבות – בחירת הערוץ היא הדבר הראשון במסך
            addText("כדי להתחיל, בחר את ערוץ הגיבוי.")
            renderChannelPicker()
        } else {
            renderBackupStatus()
            renderBackupNowButton()
            renderSetupWarnings()
        }

        addButton(if (settingsOpen) "הגדרות ▴" else "הגדרות ▾") {
            settingsOpen = !settingsOpen
            render(app.telegram.authState.value)
        }
        if (settingsOpen) renderSettings(needsChannel)
    }

    // ---- המסך הראשי ----

    private fun renderBackupStatus() {
        addText("גיבוי אוטומטי: כל לילה בסביבות 02:00.")
        val nextText = addText("הבא: בודק…")
        lifecycleScope.launch {
            val next = withContext(Dispatchers.IO) {
                try {
                    BackupWorker.nextRunAt(applicationContext)
                } catch (e: Exception) {
                    null
                }
            }
            nextText.text = "הבא: " + (next?.let { formatTime(it) } ?: "לא ידוע")
        }

        val lastAt = app.settings.lastAutoAt
        if (lastAt > 0) {
            val ok = app.settings.lastAutoOk
            val icon = if (ok) "" else "⚠️ "
            addText("${icon}האחרון (${formatTime(lastAt)}):\n${app.settings.lastAutoText}").apply {
                if (!ok) setTextColor(Color.rgb(176, 0, 32))
            }
        } else {
            addText("האחרון: עוד לא רץ גיבוי אוטומטי.")
        }
    }

    private fun renderBackupNowButton() {
        addButton("גבה עכשיו") {
            if (app.settings.channelId == 0L) {
                showStatus("קודם בחר ערוץ.", isError = true)
                return@addButton
            }
            if (!ensureMediaPermissions()) return@addButton
            val result = BackupRunner(applicationContext, app.settings, app.telegram, app.backupDb).backupNow { step ->
                runOnUiThread { showStatus(step) }
            }
            showStatus(backupResultText(result), isError = result.tooBig.isNotEmpty() || result.warnings.isNotEmpty())
        }
    }

    /** מוצג במסך הראשי רק כשחסרה הגדרה שבלעדיה הגיבוי בלילה עלול לא לרוץ או לא להתריע */
    private fun renderSetupWarnings() {
        if (!isIgnoringBatteryOptimizations()) {
            addButton("⚠️ כדי שהגיבוי ירוץ בלילה: סוללה ללא הגבלות") { openBatterySettings() }
        }
        if (!BackupNotifications.canNotify(this)) {
            addButton("⚠️ לאפשר התראות (כדי לדעת כשמשהו לא עובד)") { requestNotificationPermission() }
        }
    }

    // ---- הגדרות ----

    private fun renderSettings(needsChannel: Boolean) {
        if (!needsChannel) {
            addSectionTitle("ערוץ הגיבוי")
            renderChannelPicker()
            addButton("שלח קובץ ניסיון לערוץ") { sendTestFile() }
        }

        addSectionTitle("איחוד")
        addText("כשהזיפים היומיים מגיעים יחד לגודל הזה (MB), הם מתאחדים לזיפ אחד. רגיל: ${Settings.DEFAULT_THRESHOLD_MB}.")
        val thresholdInput = addInput("MB", InputType.TYPE_CLASS_NUMBER).apply {
            setText(app.settings.consolidateThresholdMb.toString())
        }
        addButton("שמור סף") {
            val value = thresholdInput.text.toString().trim().toIntOrNull()
            if (value == null || value !in 1..1800) {
                showStatus("הסף צריך להיות מספר בין 1 ל-1800.", isError = true)
                return@addButton
            }
            app.settings.consolidateThresholdMb = value
            showStatus("נשמר: איחוד מ-${value}MB.")
        }

        addSectionTitle("שיאומי וגיבוי בלילה")
        addButton(if (isIgnoringBatteryOptimizations()) "✅ סוללה: ללא הגבלות" else "סוללה: ללא הגבלות") {
            openBatterySettings()
        }
        addButton("הפעלה אוטומטית (Autostart)") { openAutostartSettings() }
        if (!BackupNotifications.canNotify(this)) {
            addButton("לאפשר התראות") { requestNotificationPermission() }
        }
        addButton("בדיקה: הרץ גיבוי אוטומטי בעוד דקה") {
            BackupWorker.runTestSoon(applicationContext)
            showStatus("נקבע. סגור את האפליקציה (החלק אותה מהרשימה) ובעוד דקה-שתיים אמורה להופיע התראה \"מגבה תמונות\". אחר כך פתח שוב ובדוק את \"האחרון\".")
        }

        addSectionTitle("חשבון")
        addText("מגבה כל מה שצולם במצלמה מאז ${backupStartText()}.")
        addButton("התנתק מטלגרם") {
            AlertDialog.Builder(this)
                .setMessage("להתנתק מחשבון הטלגרם באפליקציה הזו? הגיבוי האוטומטי יפסיק עד שתתחבר שוב.")
                .setPositiveButton("התנתק") { _, _ ->
                    lifecycleScope.launch {
                        try {
                            app.telegram.logOut()
                        } catch (e: Exception) {
                            showStatus(telegramErrorText(e), isError = true)
                        }
                    }
                }
                .setNegativeButton("ביטול", null)
                .show()
        }
    }

    /** חיפוש ערוץ (שם / קישור) או טעינת כל הערוצים, ובחירה. אחרי בחירה המסך נבנה מחדש */
    private fun renderChannelPicker() {
        val channelList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun showChannelChoices(channels: List<Channel>) {
            channelList.removeAllViews()
            showStatus("בחר ערוץ:")
            for (channel in channels) {
                channelList.addView(Button(this).apply {
                    text = channel.title
                    isAllCaps = false
                    setOnClickListener {
                        app.settings.channelId = channel.id
                        app.settings.channelTitle = channel.title
                        app.settings.channelSupergroupId = channel.supergroupId
                        showStatus("נבחר: ${channel.title}")
                        render(app.telegram.authState.value)
                    }
                })
            }
        }

        addText("חיפוש ערוץ – שם הערוץ, או קישור אליו (בערוץ: פרטי הערוץ → קישור הזמנה):")
        val searchInput = addInput("שם הערוץ או קישור t.me/…", InputType.TYPE_CLASS_TEXT)
        addButton("חפש") {
            val query = ChannelLinks.parse(searchInput.text.toString())
            if (query == null) {
                showStatus("כתוב שם של ערוץ או הדבק קישור.", isError = true)
                return@addButton
            }
            showStatus("מחפש…")
            val result = app.telegram.findChannels(query)
            channelList.removeAllViews()
            when {
                result.channels.isNotEmpty() -> showChannelChoices(result.channels)
                result.foundWithoutRights -> showStatus("נמצא ערוץ, אבל אין לך בו הרשאה לפרסם.", isError = true)
                result.foundNotChannel -> showStatus("נמצאה שיחה בשם הזה, אבל היא לא ערוץ (אולי קבוצה?).", isError = true)
                else -> showStatus("לא נמצא ערוץ. נסה להדביק את קישור ההזמנה של הערוץ.", isError = true)
            }
        }

        addButton("או: טען את כל הערוצים שלי") {
            showStatus("טוען ערוצים…")
            val channels = app.telegram.adminChannels()
            if (channels.isEmpty()) {
                channelList.removeAllViews()
                showStatus("לא נמצאו ערוצים שאתה מנהל בהם (נבדקו ${app.telegram.knownChatCount} שיחות).", isError = true)
                return@addButton
            }
            showChannelChoices(channels)
            showStatus("בחר ערוץ (נבדקו ${app.telegram.knownChatCount} שיחות):")
        }
        content.addView(channelList)
    }

    private suspend fun sendTestFile() {
        val chatId = app.settings.channelId
        if (chatId == 0L) {
            showStatus("קודם בחר ערוץ.", isError = true)
            return
        }
        showStatus("שולח…")
        app.telegram.openChannel(chatId, app.settings.channelSupergroupId)
        val file = createTestFile()
        try {
            app.telegram.sendDocument(chatId, file, "🧪 קובץ ניסיון מאפליקציית גיבוי התמונות")
            showStatus("✅ נשלח בהצלחה לערוץ \"${app.settings.channelTitle}\"!")
        } finally {
            file.delete()
        }
    }

    // ---- הרשאות וגיבוי ----

    private var permissionResult: CompletableDeferred<Unit>? = null
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            permissionResult?.complete(Unit)
        }

    /** מבקש גישה לתמונות ולסרטונים אם צריך. false = אין גישה מלאה (ההסבר כבר מוצג) */
    private suspend fun ensureMediaPermissions(): Boolean {
        if (!MediaPermissions.hasFullAccess(this) || !MediaPermissions.hasLocationAccess(this)) {
            val waiting = CompletableDeferred<Unit>()
            permissionResult = waiting
            permissionLauncher.launch(MediaPermissions.toRequest())
            waiting.await()
        }
        if (MediaPermissions.hasFullAccess(this)) return true
        val message = if (MediaPermissions.hasOnlySelectedAccess(this)) {
            "בחרת \"תמונות נבחרות\". כדי לגבות הכל צריך \"אפשר הכל\": הגדרות → הרשאות → תמונות וסרטונים."
        } else {
            "בלי גישה לתמונות ולסרטונים אי אפשר לגבות. אפשר לאשר בהגדרות האפליקציה → הרשאות."
        }
        showStatus(message, isError = true)
        AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton("פתח הגדרות") { _, _ ->
                startActivity(
                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                )
            }
            .setNegativeButton("ביטול", null)
            .show()
        return false
    }

    private fun backupStartText(): String {
        val start = Instant.ofEpochSecond(app.settings.backupStartSeconds).atZone(ZoneId.systemDefault())
        return DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.US).format(start)
    }

    private fun backupResultText(result: BackupRunner.Result): String {
        val location = if (MediaPermissions.hasLocationAccess(this)) "" else "\n⚠️ אין הרשאה למיקום שבתמונות – הן גובו בלי מיקום."
        return result.summary() + location
    }

    // ---- הגדרות מערכת (סוללה, Autostart, התראות) ----

    private fun isIgnoringBatteryOptimizations(): Boolean =
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            render(app.telegram.authState.value)
        }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openBatterySettings() {
        if (isIgnoringBatteryOptimizations()) {
            // כבר מאושר – פותחים את הגדרות האפליקציה לבדיקה
            openAppSettings()
            return
        }
        try {
            startActivity(
                Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
            )
        } catch (e: Exception) {
            openAppSettings()
        }
    }

    /**
     * מסך ה-Autostart של שיאומי (MIUI/HyperOS). זה רכיב של שיאומי שאינו חלק מאנדרואיד הרשמי –
     * אם הוא לא קיים בגרסה שלך, נפתחות הגדרות האפליקציה הרגילות.
     */
    private fun openAutostartSettings() {
        val xiaomi = Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        )
        try {
            startActivity(xiaomi)
        } catch (e: Exception) {
            showStatus("לא מצאתי את מסך ה-Autostart – פתחתי את הגדרות האפליקציה. חפש שם \"הפעלה אוטומטית\".")
            openAppSettings()
        }
    }

    private fun openAppSettings() {
        startActivity(
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
        )
    }

    private fun formatTime(millis: Long): String =
        DateTimeFormatter.ofPattern("dd.MM HH:mm", Locale.US).format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

    private fun channelLabel(): String {
        val title = app.settings.channelTitle
        return if (app.settings.channelId != 0L && title.isNotBlank()) "ערוץ הגיבוי: $title" else "ערוץ הגיבוי: עוד לא נבחר"
    }

    private fun createTestFile(): File {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val file = File(cacheDir, "test_$stamp.txt")
        file.writeText("קובץ ניסיון מאפליקציית גיבוי התמונות\n$stamp\n")
        return file
    }

    // ---- עזרי תצוגה ----

    private fun addText(text: String): TextView {
        val view = TextView(this).apply {
            this.text = text
            textSize = 16f
            setPadding(0, dp(12), 0, dp(4))
        }
        content.addView(view)
        return view
    }

    private fun addSectionTitle(title: String) {
        content.addView(TextView(this).apply {
            text = title
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(24), 0, 0)
        })
    }

    private fun addInput(hint: String, inputType: Int): EditText {
        val view = EditText(this).apply {
            this.hint = hint
            this.inputType = inputType
            // מספרים וקודים נכתבים משמאל לימין
            textDirection = View.TEXT_DIRECTION_LTR
        }
        content.addView(view)
        return view
    }

    /** כפתור שמריץ פעולה ברקע: מנוטרל בזמן הריצה, ושגיאה מוצגת בעברית */
    private fun addButton(label: String, action: suspend () -> Unit): Button {
        val button = Button(this).apply {
            text = label
            isAllCaps = false
        }
        button.setOnClickListener {
            button.isEnabled = false
            lifecycleScope.launch {
                try {
                    action()
                } catch (e: BackupException) {
                    showStatus(e.message ?: "הגיבוי נכשל.", isError = true)
                } catch (e: Exception) {
                    showStatus(telegramErrorText(e), isError = true)
                } finally {
                    button.isEnabled = true
                }
            }
        }
        content.addView(button)
        return button
    }

    private fun showStatus(text: String, isError: Boolean = false) {
        statusText.text = text
        statusText.setTextColor(if (isError) Color.rgb(176, 0, 32) else Color.rgb(33, 33, 33))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** באנדרואיד 15+ האפליקציה מצוירת מתחת לשורת המצב ולמקלדת – מוסיפים ריווח בהתאם */
    private fun applySystemInsets(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
    }
}
