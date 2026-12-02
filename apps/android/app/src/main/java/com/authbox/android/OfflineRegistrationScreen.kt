package com.authbox.android

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable internal fun OfflineRegistrationScreen(state: ScreenState, source: BackupInfo, initialOrigin: String, initialUser: String,
    target: Uri?, chooseTarget: () -> Unit, back: () -> Unit, openAccount: () -> Unit,
    prepare: (String, String, String, String, String, Uri) -> Unit, register: (String, String, String, String, Boolean) -> Unit) {
    var origin by remember { mutableStateOf(initialOrigin) }
    var user by remember { mutableStateOf(initialUser) }
    var sourceSecret by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var login by remember { mutableStateOf("") }
    var loginRepeated by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var confirmed by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var showKit by remember(state.registrationMaterialId) { mutableStateOf(false) }
    var candidateVaultId by remember { mutableStateOf<String?>(null) }
    val info = state.registration
    val ready = state.registrationMaterialId != null && state.registrationMaterialId == info?.vaultId && state.recovery.isNotEmpty()
    val registered = candidateVaultId != null && state.role == "manager" && state.revision == 1L && info == null
    CloseOnBackground { sourceSecret = ""; password = ""; repeated = ""; login = ""; loginRepeated = ""; invite = ""; saved = false; confirmed = false; showKit = false }
    LaunchedEffect(state.recovery) { saved = false }
    LaunchedEffect(state.registrationMaterialId) {
        if (ready && info?.sourceVaultId == source.vaultId && info.sourceRevision == source.revision) candidateVaultId = info.vaultId
    }
    androidx.activity.compose.BackHandler(enabled = !state.busy, onBack = back)
    androidx.activity.compose.BackHandler(enabled = state.busy) { }
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.height(2.dp))
            AuthPageHeader("离线副本接入新账号", "返回备份") { if (!state.busy) back() }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f).testTag("registration"), contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.message !in setOf("", "请配置服务地址并登录", "操作完成", "正在处理…")) item {
                    Text(state.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (registered) item {
                    AuthSection("同步账号已创建") {
                        Text("新保险库已保存为版本 1。用新保险库密码下载并解锁后，请另存一份加密备份。")
                        Button(openAccount, Modifier.fillMaxWidth()) { Text("返回新账号并解锁") }
                    }
                } else if (!ready) {
                    item { AuthSection("保存恢复材料") {
                        Text("源副本 · 版本 ${source.revision}", style = MaterialTheme.typography.titleSmall)
                        Text("新账号将获得独立的保险库、主密钥和恢复材料，沿用原有的账号、分组和验证码。历史版本保留在原账号。",
                            style = MaterialTheme.typography.bodyMedium)
                        Text("恢复材料包是明文文件，请保存到手机以外的安全位置。保险库备份需要另行导出。", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(chooseTarget, Modifier.fillMaxWidth(), enabled = !state.busy) { Text("选择恢复材料包保存位置") }
                        if (target != null) Text("已选择保存位置", color = MaterialTheme.colorScheme.primary)
                    } }
                    item { AuthSection("新同步账号") {
                        OutlinedTextField(origin, { origin = it }, Modifier.fillMaxWidth(), label = { Text("新账号服务地址") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), singleLine = true, enabled = !state.busy)
                        OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("新平台账号") }, singleLine = true, enabled = !state.busy)
                    } }
                    item { AuthSection("打开源副本") {
                        AuthCheckRow(recovery, { recovery = it; sourceSecret = "" }, "源副本使用 ABR1", Modifier.testTag("source-recovery"), enabled = !state.busy)
                        RegistrationSecret(sourceSecret, { sourceSecret = it }, "源副本密码或恢复密钥", !state.busy)
                    } }
                    item { AuthSection("设置新保险库密码") {
                        RegistrationSecret(password, { password = it }, "新同步保险库密码", !state.busy)
                        RegistrationSecret(repeated, { repeated = it }, "再次输入新同步保险库密码", !state.busy)
                        AuthCheckRow(confirmed, { confirmed = it }, "确认创建独立副本，原账号和离线副本保持独立", Modifier.testTag("copy-confirm"), enabled = !state.busy)
                        Button({
                            val secret = sourceSecret
                            val next = password
                            sourceSecret = ""; password = ""; repeated = ""; saved = false; candidateVaultId = null
                            prepare(origin, user, secret, if (recovery) "recovery" else "password", next, requireNotNull(target))
                        }, Modifier.fillMaxWidth(), enabled = !state.busy && target != null && confirmed && sourceSecret.isNotEmpty() &&
                            password.toByteArray(Charsets.UTF_8).size in 8..1024 && password == repeated && user.isNotBlank() && origin.isNotBlank()) { Text("生成新账号保险库与恢复包") }
                    } }
                } else {
                    item { AuthSection("核对恢复材料") {
                        Text("新保险库 · ${info?.entities ?: 0} 个实体")
                        Text("ABAC1 恢复平台访问，ABR1 解密对应备份。请妥善保管这两种材料。", style = MaterialTheme.typography.bodyMedium)
                        TextButton({ showKit = !showKit }) { Text(if (showKit) "收起恢复材料" else "查看恢复材料") }
                        if (showKit) state.recovery.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        AuthCheckRow(saved, { saved = it }, "已核对并在手机以外保存完整新恢复包", Modifier.testTag("kit-saved"), enabled = !state.busy)
                    } }
                    item { AuthSection("完成账号注册") {
                        RegistrationSecret(login, { login = it }, "新账号登录密码", !state.busy)
                        RegistrationSecret(loginRepeated, { loginRepeated = it }, "再次输入新账号登录密码", !state.busy)
                        RegistrationSecret(invite, { invite = it }, "新账号注册邀请码", !state.busy)
                        Button({
                            val secret = login
                            val code = invite
                            login = ""; loginRepeated = ""; invite = ""; register(origin, user, secret, code, saved)
                        }, Modifier.fillMaxWidth(), enabled = !state.busy && saved && login.toByteArray(Charsets.UTF_8).size in 8..256 &&
                            login == loginRepeated && invite.isNotEmpty()) { Text("确认注册新同步账号") }
                    } }
                }
            }
        }
    }
}

@Composable private fun RegistrationSecret(value: String, change: (String) -> Unit, label: String, enabled: Boolean) {
    OutlinedTextField(value, change, modifier = Modifier.fillMaxWidth(), label = { Text(label) }, enabled = enabled, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}
