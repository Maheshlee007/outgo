package app.outgo

import kotlinx.coroutines.delay
import android.os.SystemClock
import android.os.PowerManager
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import app.outgo.data.Keys
import app.outgo.ui.Access
import app.outgo.ui.LockScreen
import app.outgo.ui.Notice
import app.outgo.ui.OutgoApp
import app.outgo.ui.Platform
import app.outgo.ui.Route
import app.outgo.ui.Sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : FragmentActivity() {
    private val state get() = app.state

    private var unlocked by mutableStateOf(false)
    private var asking = false
    private var leftAt = 0L

    private var toSave: String? = null
    private var onText: ((String) -> Unit)? = null
    private val askSms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        state.refreshAccess()
        // Refused for good, or held back by Android: only App info can change it now.
        if (got.values.any { !it } && !shouldShowRequestPermissionRationale(Manifest.permission.RECEIVE_SMS)) app.platform.openAppInfo()
        else lifecycleScope.launch { SmsInbox.catchUp(app) }
    }
    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> state.refreshAccess(); if (!ok) app.platform.openAppInfo() }
    private val create = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri -> uri?.let { save(it) } }
    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { load(it) } }

    private var onFolder: ((String, String) -> Unit)? = null
    private val folder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let {
            contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            onFolder?.invoke(it.toString(), it.lastPathSegment.orEmpty())
        }
        onFolder = null
    }
    fun pickFolder(then: (String, String) -> Unit) { onFolder = then; folder.launch(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        app.platform.activity = this
        if (savedInstanceState == null) handle(intent)
        setContent {
            val world by state.world.collectAsState()
            val w = world
            val lock = w?.on(Keys.APP_LOCK) == true
            val dark = when (w?.settings?.get(Keys.THEME)) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
                // Keeps the app's picture out of the recent apps list too.
                if (lock) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            // Turning the lock on while inside must not lock you out on the spot.
            LaunchedEffect(w == null, lock) { if (w != null && !lock) unlocked = true else if (lock && !unlocked) unlock() }
            BackHandler(state.canGoBack && (unlocked || !lock)) { state.back() }
            if (lock && !unlocked) LockScreen(w?.settings?.get(Keys.THEME)) { unlock() } else OutgoApp(state)
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent) {
        when (i.action) {
            PAYMENT -> i.getStringExtra(ID)?.let { state.openPayment(it) }
            INBOX -> state.open(Route.Inbox)
            HOME -> state.tab(Route.Home)
            SETTINGS -> state.open(Route.Settings)
            DUES -> state.tab(Route.Dues)
            ADD -> state.sheet = Sheet.Edit(null)
        }
    }

    override fun onResume() {
        super.onResume()
        state.refreshAccess()
        AlertListener.ensureConnected(this)
        lifecycleScope.launch(Dispatchers.IO) { runCatching { SmsInbox.catchUp(app) } }
        lifecycleScope.launch { delay(9_000); state.refreshAccess(); if (!state.access.alerts || state.access.listening) checkHealth(app) }
        if (state.world.value?.on(Keys.APP_LOCK) == true && leftAt > 0 && System.currentTimeMillis() - leftAt > 30_000) { unlocked = false; unlock() }
        leftAt = 0
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) leftAt = System.currentTimeMillis()
        MonthWidget.refresh(app)
    }
    override fun onDestroy() { if (app.platform.activity === this) app.platform.activity = null; super.onDestroy() }

    private fun unlock() {
        if (asking || unlocked) return
        asking = true
        BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { asking = false; unlocked = true }
            override fun onAuthenticationError(code: Int, message: CharSequence) {
                asking = false
                // The phone's own lock was removed, so there is nothing left to check against.
                if (code == BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL) unlocked = true
            }
        }).authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Open Outgo").setAllowedAuthenticators(LOCKS).build())
    }

    fun requestSms() = askSms.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS))
    fun requestNotify() = if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) else app.platform.openAppInfo()
    fun saveAs(name: String, content: String) { toSave = content; create.launch(name) }
    fun openText(then: (String) -> Unit) { onText = then; pick.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }

    private fun save(uri: Uri) = lifecycleScope.launch {
        val ok = withContext(Dispatchers.IO) { runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(toSave!!.toByteArray()) } }.isSuccess }
        toSave = null
        state.notice = Notice(if (ok) "Saved" else "The file couldn't be saved. Try another folder.")
    }

    private fun load(uri: Uri) = lifecycleScope.launch {
        val text = withContext(Dispatchers.IO) { runCatching { contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }.getOrNull() }
        if (text != null) onText?.invoke(text) else state.notice = Notice("The file couldn't be opened.")
        onText = null
    }

    companion object {
        const val PAYMENT = "app.outgo.PAYMENT"
        const val INBOX = "app.outgo.INBOX"
        const val DUES = "app.outgo.DUES"
        const val HOME = "app.outgo.HOME"
        const val SETTINGS = "app.outgo.SETTINGS"
        const val ADD = "app.outgo.ADD"
        const val ID = "id"
        const val LOCKS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    }
}

class AndroidPlatform(private val app: App) : Platform {
    var activity: MainActivity? = null

    override val canReadAlerts = true
    override fun access() = Access(
        sms = app.may(Manifest.permission.RECEIVE_SMS) && app.may(Manifest.permission.READ_SMS),
        alerts = app.packageName in NotificationManagerCompat.getEnabledListenerPackages(app),
        notify = NotificationManagerCompat.from(app).areNotificationsEnabled(),
        awake = app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName),
        // Android needs a moment to connect after the app starts; that is not a fault yet.
        listening = AlertListener.connected || SystemClock.elapsedRealtime() - started < 8_000,
    )
    private val started = SystemClock.elapsedRealtime()

    override val maker: String = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
    override fun askBattery() = go(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    override fun pickFolder(done: (String, String) -> Unit) { activity?.pickFolder(done) }
    override fun backUpNow(done: (Boolean) -> Unit) { app.scope.launch { val ok = Backups.save(app); withContext(Dispatchers.Main) { done(ok) } } }

    override fun askSms() { if (access().sms) openAppInfo() else activity?.requestSms() }
    override fun askNotify() { if (access().notify) openAppInfo() else activity?.requestNotify() }
    override fun openNotificationAccess() = go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    override fun openAppInfo() = go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null)))
    private fun go(i: Intent) { runCatching { app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

    override fun readOldSms(days: Int, done: (Int) -> Unit) {
        app.scope.launch {
            val n = runCatching { SmsInbox.read(app, System.currentTimeMillis() - days * 86_400_000L, tell = false) }.getOrDefault(0)
            withContext(Dispatchers.Main) { done(n) }
        }
    }

    override fun saveFile(name: String, mime: String, content: String) { activity?.saveAs(name, content) }
    override fun openFile(onText: (String) -> Unit) { activity?.openText(onText) }

    override fun installedApps(): List<Pair<String, String>> {
        val pm = app.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.filter { it.first != app.packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
    }

    override fun canLock() = BiometricManager.from(app).canAuthenticate(MainActivity.LOCKS) == BiometricManager.BIOMETRIC_SUCCESS
    override fun shareText(text: String) = go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    override val version: String get() = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
}
