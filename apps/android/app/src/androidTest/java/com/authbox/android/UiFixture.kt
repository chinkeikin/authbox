package com.authbox.android

import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.lifecycle.ViewModelProvider
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import android.view.WindowManager

internal class UiFixture(private val compose: ComposeTestRule, withVault: Boolean = true) : AutoCloseable {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext
    val input = JSONObject(instrumentation.context.assets.open("protocol.json").bufferedReader().use { it.readText() })
    val origin = "https://ui.example.invalid"
    val username = "ui_mgmt_" + UUID.randomUUID().toString().take(8)
    private val namespace = accountNamespace(origin, username)
    private val preferences = context.getSharedPreferences("endpoint", 0)
    private val previousOrigin = preferences.getString("origin", null)
    private val previousUsername = preferences.getString("username", null)
    private val syncPreferences = context.getSharedPreferences("sync", 0)
    private val previousAutoSync = if (syncPreferences.contains("enabled")) syncPreferences.getBoolean("enabled", true) else null
    private val protectionPreferences = context.getSharedPreferences("protection", 0)
    private val previousProtection = protectionPreferences.all.toMap()
    private val current = AtomicReference<MainActivity>()
    private val monitor = ActivityLifecycleMonitorRegistry.getInstance()
    private val callback = ActivityLifecycleCallback { activity, stage -> if (activity is MainActivity && stage != Stage.DESTROYED) {
        current.set(activity)
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } }
    init {
        val box = KeystoreBox(context, namespace)
        AccountRepository(context, ApiClient(origin), username).dispose()
        if (withVault) {
            val state = parseObject(decodeUtf8(requireNotNull(box.read("state"))))
            state.put("backup", input.getString("backup")).put("refreshUncertain", true)
                .put("auth", obj("user" to obj("id" to UUID.randomUUID().toString(), "username" to username),
                    "device" to obj("id" to state.getString("identityId"), "role" to "manager"),
                    "session" to obj("accessToken" to "synthetic-not-used")))
            box.write("state", canonical(state).toByteArray())
        }
        preferences.edit().putString("origin", origin).putString("username", username).commit()
        syncPreferences.edit().putBoolean("enabled", false).commit()
        protectionPreferences.edit().clear().commit()
        instrumentation.runOnMainSync { monitor.addLifecycleCallback(callback) }
        instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }
    fun openAddMenu() {
        compose.onNodeWithTag("accounts").performScrollToNode(hasTestTag("add-account"))
        compose.onNodeWithTag("add-account").performClick()
    }

    fun unlock() {
        compose.waitUntil(15000) { resumed() && !state().busy && state().deviceId != null }
        compose.onNodeWithText("主密码").performScrollTo().performTextInput(input.getString("password"))
        compose.onNodeWithText("解锁").performScrollTo().performClick()
        try { compose.waitUntil(15000) { compose.onAllNodesWithTag("accounts").fetchSemanticsNodes().isNotEmpty() } }
        catch (error: Exception) { throw AssertionError("Unlock readiness: busy=${state().busy}, unlocked=${state().unlocked}, resumed=${resumed()}", error) }
    }
    fun openFiles() {
        waitText("更多选项")
        compose.onNodeWithText("更多选项").performScrollTo().performClick()
        compose.onNodeWithText("备份文件").performClick()
    }
    fun waitText(text: String) = compose.waitUntil(10000) { compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    fun state(): ScreenState {
        var state: ScreenState? = null
        instrumentation.runOnMainSync { state = ViewModelProvider(current.get())[AuthBoxViewModel::class.java].state.value }
        return requireNotNull(state)
    }
    fun backupState(): BackupState {
        var state: BackupState? = null
        instrumentation.runOnMainSync { state = ViewModelProvider(current.get())[BackupViewModel::class.java].state.value }
        return requireNotNull(state)
    }
    fun model(action: (AuthBoxViewModel) -> Unit) {
        instrumentation.runOnMainSync { action(ViewModelProvider(current.get())[AuthBoxViewModel::class.java]) }
    }
    fun activity(action: (MainActivity) -> Unit) { instrumentation.runOnMainSync { action(current.get()) } }
    fun attachRepository(api: ApiClient, configure: (JSONObject) -> Unit) {
        compose.waitUntil(10000) { !state().busy && state().deviceId != null }
        val box = KeystoreBox(context, namespace)
        val saved = parseObject(decodeUtf8(requireNotNull(box.read("state"))))
        configure(saved); box.write("state", canonical(saved).toByteArray())
        val repository = AccountRepository(context, api, username)
        instrumentation.runOnMainSync {
            val model = ViewModelProvider(current.get())[AuthBoxViewModel::class.java]
            val field = AuthBoxViewModel::class.java.getDeclaredField("repository").apply { isAccessible = true }
            (field.get(model) as? AccountRepository)?.dispose(); field.set(model, repository)
            model.unlock(origin, username, input.getString("password"))
        }
        compose.waitUntil(15000) { !state().busy && state().unlocked }
    }
    fun resumed(): Boolean {
        var resumed = false
        instrumentation.runOnMainSync { resumed = monitor.getActivitiesInStage(Stage.RESUMED).contains(current.get()) }
        return resumed
    }
    fun shell(command: String) { ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() } }
    override fun close() {
        instrumentation.runOnMainSync { current.get()?.finish(); monitor.removeLifecycleCallback(callback) }
        preferences.edit().putString("origin", previousOrigin).putString("username", previousUsername).commit()
        if (previousAutoSync == null) syncPreferences.edit().remove("enabled").commit()
        else syncPreferences.edit().putBoolean("enabled", previousAutoSync).commit()
        protectionPreferences.edit().clear().apply { previousProtection.forEach { (name, value) -> if (value is Int) putInt(name, value) } }.commit()
        File(context.noBackupFilesDir, namespace).deleteRecursively()
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        for (suffix in listOf("storage", "device", "unlock")) if (keys.containsAlias("$namespace.$suffix")) keys.deleteEntry("$namespace.$suffix")
    }
}
