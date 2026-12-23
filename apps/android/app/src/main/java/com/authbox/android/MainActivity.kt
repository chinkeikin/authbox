package com.authbox.android

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.lifecycle.withResumed
import androidx.activity.result.contract.ActivityResultContracts
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.KeyguardManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    private val model: AuthBoxViewModel by viewModels()
    private val backups: BackupViewModel by viewModels()
    private lateinit var clipboard: SensitiveClipboard
    private lateinit var protection: ProtectionSettings
    private lateinit var unlockPrompt: LocalUnlockPrompt
    private var lastInteraction = SystemClock.elapsedRealtime()
    private var sensitiveScreen = false
    internal fun setSensitiveScreen(value: Boolean) { sensitiveScreen = value }
    private var systemPrompt = false
    internal fun expectSystemPrompt(value: Boolean = true) { systemPrompt = value }
    internal fun promptGrace(): Long {
        val expected = systemPrompt; systemPrompt = false
        return if (!expected || unlockPrompt.running || !getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked) 0 else 300_000L
    }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { if (intent?.action == Intent.ACTION_SCREEN_OFF) { unlockPrompt.cancel(); model.lock(); backups.lock() } }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        clipboard = SensitiveClipboard(this)
        protection = ProtectionSettings(this)
        unlockPrompt = LocalUnlockPrompt(this)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        setContent { AuthBoxTheme { Surface(Modifier.fillMaxSize()) { AuthBoxScreen(model, backups) } } }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val data = intent.data
        if (intent.action == Intent.ACTION_VIEW && data?.scheme == "authbox" && data.host == "google" && data.path == "/return") model.googleReturned()
    }
    internal fun backgroundGrace(): Long = if (sensitiveScreen || unlockPrompt.running || isChangingConfigurations || !getSystemService(PowerManager::class.java).isInteractive ||
        getSystemService(KeyguardManager::class.java).isKeyguardLocked) 0 else protection.backgroundSeconds.let { if (it < 0) Long.MAX_VALUE / 2 else it * 1000L }
    internal fun quickAvailable(): Boolean = unlockPrompt.available()
    internal fun copySensitive(value: String) { clipboard.copy(value) }
    internal fun copyCode(row: AccountRow): Boolean {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !window.decorView.hasWindowFocus()) return false
        if (idleExpired()) { model.lock(); backups.lock(); return false }
        val account = model.state.value; val local = backups.state.value.local
        if (!row.currentAt(System.currentTimeMillis() / 1000L)) return false
        if (!(account.unlocked && row in account.rows) && !(local.unlocked && row in local.rows)) return false
        clipboard.copy(row.code); return true
    }
    internal fun requestQuick(offline: Boolean, enable: Boolean, origin: String = "", username: String = "") {
        if (!unlockPrompt.available()) {
            android.widget.Toast.makeText(this, if (Build.VERSION.SDK_INT < 30) "系统便捷解锁需要 Android 11 以上，请使用主密码"
                else "系统锁屏认证未配置或不可用，请使用主密码", android.widget.Toast.LENGTH_LONG).show(); return
        }
        val ready: (QuickUnlockRequest) -> Unit = { request -> unlockPrompt.show(request) { cipher, done ->
            lastInteraction = SystemClock.elapsedRealtime()
            if (offline) backups.completeQuick(request, cipher, done) else model.completeQuick(origin, username, request, cipher, done)
        } }
        if (offline) backups.prepareQuick(enable, ready) else model.prepareQuick(origin, username, enable, ready)
    }
    internal fun protectionTick() {
        clipboard.clearIfDue()
        if (idleExpired()) {
            val current = model.state.value; val local = backups.state.value
            if (current.unlocked || current.recovery.isNotEmpty() || local.local.unlocked || local.preview != null || local.recoveryKey != null) {
                model.lock(); backups.lock()
            }
        }
    }
    private fun idleExpired(): Boolean = protection.idleSeconds.let { it >= 0 && SystemClock.elapsedRealtime() - lastInteraction >= it * 1000L }
    internal fun checkResumeLock() {
        if (idleExpired() || !getSystemService(PowerManager::class.java).isInteractive || getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            model.lock(); backups.lock()
        }
    }
    override fun onUserInteraction() {
        super.onUserInteraction()
        if (::protection.isInitialized && idleExpired()) { model.lock(); backups.lock() }
        lastInteraction = SystemClock.elapsedRealtime()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (::clipboard.isInitialized) clipboard.focus(hasFocus) }
    override fun onPostResume() { super.onPostResume(); if (::unlockPrompt.isInitialized) unlockPrompt.resume() }
    override fun onUserLeaveHint() { super.onUserLeaveHint(); if (::unlockPrompt.isInitialized) unlockPrompt.cancel() }
    override fun onDestroy() {
        if (::unlockPrompt.isInitialized) unlockPrompt.cancel()
        model.lock(); backups.lock()
        if (::clipboard.isInitialized) { clipboard.close(); unregisterReceiver(screenOff) }
        super.onDestroy()
    }
}

@Composable private fun AuthBoxScreen(model: AuthBoxViewModel, backups: BackupViewModel) {
    val state by model.state.collectAsState()
    val google by model.google.collectAsState()
    val backupState by backups.state.collectAsState()
    var origin by remember { mutableStateOf(model.initialOrigin) }
    var username by remember { mutableStateOf(model.initialUsername) }
    var settings by remember { mutableStateOf(false) }
    var quickAfterUnlock by remember { mutableStateOf(false) }
    var files by remember { mutableStateOf(false) }
    var local by remember { mutableStateOf(false) }
    var offlineRegistration by remember { mutableStateOf(false) }
    var syncReview by remember { mutableStateOf(false) }
    var kitTarget by remember { mutableStateOf<Uri?>(null) }
    val recoveryDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { kitTarget = it }
    val chooseRecoveryTarget = { recoveryDocument.launch("authbox-${System.currentTimeMillis()}.authbox-recovery") }
    var exportPayload by remember { mutableStateOf<String?>(null) }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) backups.selectFile(uri) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.authbox.backup+json")) { uri ->
        val payload = exportPayload; exportPayload = null
        if (uri != null && payload != null) backups.writeExport(uri, payload)
        else backups.exportNotCompleted(uri == null)
    }
    var pendingImages by remember { mutableStateOf(emptyList<Uri>()) }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { selected -> model.setImportInteraction(false); pendingImages = selected }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = LocalContext.current as MainActivity
    val openGoogle: (Uri) -> Boolean = { uri ->
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)); true }.getOrDefault(false)
    }
    SideEffect {
        model.setSyncScreenAllowed(!settings && !files && !syncReview && google.identity == null && state.recovery.isEmpty())
        activity.setSensitiveScreen(settings || syncReview || google.identity != null || state.recovery.isNotEmpty() || (files && !local))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                val grace = activity.backgroundGrace(); val prompt = activity.promptGrace()
                if (prompt > 0) model.onHidden(prompt, true) else model.onHidden(grace)
                backups.onHidden(grace)
            } else if (event == Lifecycle.Event.ON_RESUME) { activity.expectSystemPrompt(false); activity.checkResumeLock(); model.onVisible(); backups.onVisible() }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) { while (true) { delay(1000L - System.currentTimeMillis() % 1000L); activity.protectionTick(); model.tick(); backups.tick() } }
    LaunchedEffect(state.unlocked, pendingImages) {
        if (state.unlocked && pendingImages.isNotEmpty()) {
            val selected = pendingImages; pendingImages = emptyList()
            lifecycle.withResumed { }
            model.importImages(origin, username, selected)
        }
    }
    LaunchedEffect(state.unlocked) {
        if (state.unlocked && quickAfterUnlock) {
            quickAfterUnlock = false
            if (!state.quickEnabled) activity.requestQuick(false, true, origin, username)
        }
    }
    LaunchedEffect(state.preparedExport, backupState.preparedExport) {
        val payload = state.preparedExport ?: backupState.preparedExport
        if (payload != null && exportPayload == null) {
            exportPayload = payload
            model.clearBackupExport(); backups.clearExport()
            backups.exportStarted()
            val header = VaultCrypto.inspect(payload)
            export.launch("authbox-${header.getString("vaultId")}-r${header.getLong("revision")}-${System.currentTimeMillis()}.authbox-backup")
        }
    }
    if (syncReview) {
        SyncReviewScreen(state, backupState.message, { syncReview = false }, { model.loadHistory(origin, username, it) },
            { secret, purpose, revision, old, oldPurpose -> model.prepareReview(origin, username, secret, purpose, revision, old, oldPurpose) },
            { id, source, confirmed -> model.confirmReview(origin, username, id, source, confirmed) },
            { model.cancelReview(origin, username) }, { model.upload(origin, username) }, { model.exportSavedVersion(origin, username, it) },
            { id, confirmed -> model.deleteSavedVersion(origin, username, id, confirmed) })
        return
    }
    if (files) {
        if (offlineRegistration && backupState.stored != null) {
            OfflineRegistrationScreen(state, requireNotNull(backupState.stored), origin, username, kitTarget, chooseRecoveryTarget,
                { model.lock(); offlineRegistration = false }, { model.lock(); files = false; offlineRegistration = false; local = false },
                { nextOrigin, nextUser, secret, purpose, nextPassword, target ->
                    origin = nextOrigin; username = nextUser
                    model.prepareFromOffline(nextOrigin, nextUser, backups::registrationBackup, secret, purpose, nextPassword, target)
                }, model::register)
        } else if (local && backupState.local.unlocked) {
            VaultManagementScreen(backupState.local, backups::lock, {}, backups::edit, { local = false }, "备份与保险库", onInteraction = backups::setInteraction)
        } else BackupScreen(state, backupState, model, backups, origin, username,
            { backups.lock(); files = false; local = false }, { document.launch(arrayOf("*/*")) }, { model.lock(); local = true },
            { kitTarget = null; offlineRegistration = true; model.lock() })
        return
    }
    if (settings) {
        AccountSecurityScreen(state, { settings = false }, { model.loadDevices(origin, username) },
            { id, approve -> model.updateDevice(origin, username, id, approve) },
            { settings = false; files = true }, model::setAutoSync, model::retryAutoSync,
            { activity.requestQuick(false, true, origin, username) }, { model.disableQuick(origin, username) },
            { secret, purpose, password -> model.prepareRotation(origin, username, secret, purpose, password) },
            { id, saved -> model.confirmRotation(origin, username, id, saved) }, { model.cancelRotation(origin, username) },
            email = google.email.ifEmpty { null }, copy = {
                activity.copySensitive(it)
                android.widget.Toast.makeText(activity, "已复制，稍后会自动清除剪贴板", android.widget.Toast.LENGTH_SHORT).show()
            })
        return
    }
    val emergency = state.recovery.singleOrNull()?.takeIf { it.startsWith("ABR1-") }
    if (state.unlocked && emergency != null && state.rotation == null) {
        EmergencyCodeScreen(emergency, {
            activity.copySensitive(emergency)
            android.widget.Toast.makeText(activity, "已复制，稍后会自动清除剪贴板", android.widget.Toast.LENGTH_SHORT).show()
        }, model::dismissRecovery)
        return
    }
    if (state.unlocked) {
        VaultManagementScreen(state, model::lock, { model.upload(origin, username) }, { operation -> model.edit(origin, username, operation) }, { settings = true }, onReview = { syncReview = true }, onInteraction = model::setSyncInteraction) { panel, dismissPanel, addManually ->
            ImportControls(state, panel, dismissPanel, addManually, { model.importQr(origin, username, it) }, { activity.expectSystemPrompt(); images.launch("image/*") },
                { keep, skip -> model.confirmImport(origin, username, keep, skip) }, model::cancelImport, model::setImportInteraction)
        }
        return
    }
    AccountEntryScreen(
        model = model, state = state, google = google, origin = origin, username = username,
        onIdentity = { address, user -> origin = address; username = user },
        pendingImageCount = pendingImages.size,
        openGoogle = openGoogle, openFiles = { files = true }, openSettings = { settings = true },
        openHistory = { syncReview = true }, quickAvailable = remember { activity.quickAvailable() },
        quickUnlock = { activity.requestQuick(false, false, origin, username) }, enableQuick = { quickAfterUnlock = it }
    )
}
