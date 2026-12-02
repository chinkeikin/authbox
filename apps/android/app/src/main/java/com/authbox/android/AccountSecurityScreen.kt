package com.authbox.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private fun validLoginPassword(value: String) = value.toByteArray(Charsets.UTF_8).size in 8..256

@Composable internal fun CloseOnBackground(close: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(close)
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) latest() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

@Composable private fun SecretField(value: String, change: (String) -> Unit, label: String) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}

private enum class SecurityPage(val title: String) {
    Overview("账号与设备"), Protection("本机保护"), Devices("设备授权"), Password("密码与恢复码"),
    Google("Google 快捷登录"), Sync("同步设置"), Rotation("保险库主密钥")
}

private fun roleLabel(role: String?): String = when (role) {
    "manager" -> "管理设备"
    "reader" -> "只读设备"
    else -> "尚未登录"
}

@Composable private fun DeviceId(id: String) {
    Text(id, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
}

@Composable internal fun SecurityBody(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable internal fun SecurityStatus(message: String) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Text(message, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable internal fun AccountSecurityScreen(state: ScreenState, back: () -> Unit, refresh: () -> Unit,
    update: (String, Boolean) -> Unit, changePassword: (String, String) -> Unit,
    generate: () -> Unit, rotate: (Boolean) -> Unit, onBackup: (() -> Unit)? = null,
    autoSync: ((Boolean) -> Unit)? = null, retrySync: (() -> Unit)? = null,
    enableQuick: (() -> Unit)? = null, disableQuick: (() -> Unit)? = null,
    prepareRotation: ((String, String, String) -> Unit)? = null, confirmRotation: ((String, Boolean) -> Unit)? = null,
    cancelRotation: (() -> Unit)? = null, googleControls: (@Composable () -> Unit)? = null) {
    var password by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Pair<DeviceInfo, Boolean>?>(null) }
    var saved by remember { mutableStateOf(false) }
    LaunchedEffect(state.recovery) { saved = false }
    val manager = state.role == "manager" && !state.busy
    var page by remember { mutableStateOf(SecurityPage.Overview) }
    val navigateBack: () -> Unit = { if (page == SecurityPage.Overview) back() else page = SecurityPage.Overview }
    BackHandler(onBack = navigateBack)
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
            AuthPageHeader(page.title, if (page == SecurityPage.Overview) "返回保险库" else "返回账号与设备", navigateBack)
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        key(page) {
            LazyColumn(Modifier.widthIn(max = 680.dp).fillMaxWidth().weight(1f).testTag("security"),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (state.message.isNotBlank() && state.message != "请配置服务地址并登录" &&
                    (page != SecurityPage.Overview || state.message != "操作完成")) {
                    item { SecurityStatus(state.message) }
                }
                when (page) {
                    SecurityPage.Overview -> {
                        item {
                            AuthSection("账号安全") {
                                Column {
                                    AuthMenuRow(SecurityPage.Devices.title, AppGlyph.Devices, { page = SecurityPage.Devices }, roleLabel(state.role))
                                    HorizontalDivider()
                                    AuthMenuRow(SecurityPage.Password.title, AppGlyph.Key, { page = SecurityPage.Password }, "登录密码、一次性账号恢复码", state.role == "manager")
                                    if (state.role == "manager" && googleControls != null) {
                                        HorizontalDivider()
                                        AuthMenuRow(SecurityPage.Google.title, AppGlyph.User, { page = SecurityPage.Google })
                                    }
                                }
                            }
                        }
                        item {
                            AuthSection("本机与保险库") {
                                Column {
                                    AuthMenuRow(SecurityPage.Protection.title, AppGlyph.Shield, { page = SecurityPage.Protection }, "自动锁定、剪贴板与系统解锁")
                                    if (autoSync != null) {
                                        HorizontalDivider()
                                        AuthMenuRow(SecurityPage.Sync.title, AppGlyph.Sync, { page = SecurityPage.Sync }, if (state.autoSync.enabled) "已开启" else "已暂停")
                                    }
                                    if (onBackup != null) {
                                        HorizontalDivider()
                                        AuthMenuRow("备份与保险库", AppGlyph.Download, onBackup)
                                    }
                                }
                            }
                        }
                        if (prepareRotation != null && confirmRotation != null && cancelRotation != null) item {
                            AuthSection("高级安全") {
                                AuthMenuRow(SecurityPage.Rotation.title, AppGlyph.Key, { page = SecurityPage.Rotation },
                                    if (state.rotation == null) "更换主密钥并重新授权设备" else "有待处理的轮换", state.role == "manager")
                            }
                        }
                    }
                    SecurityPage.Protection -> {
                        item { AuthSection("锁定与复制") { ProtectionPanel() } }
                        if (enableQuick != null && disableQuick != null) item {
                            AuthSection("系统便捷解锁") {
                                SecurityBody(if (state.quickEnabled) "已启用。每次解锁仍需通过系统身份认证。"
                                    else "先用保险库密码或恢复密钥解锁，再启用本机的指纹或锁屏认证。需要 Android 11 或以上。")
                                OutlinedButton(enableQuick, enabled = !state.busy && state.unlocked) { Text(if (state.quickEnabled) "重新启用系统解锁" else "启用系统解锁") }
                                if (state.quickEnabled) TextButton(disableQuick, enabled = !state.busy) { Text("关闭本机系统解锁") }
                            }
                        }
                    }
                    SecurityPage.Sync -> if (autoSync != null) item {
                        AuthSection("前台同步") {
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("auto-sync-enabled")
                                .toggleable(state.autoSync.enabled, role = Role.Switch, onValueChange = autoSync),
                                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("自动同步", style = MaterialTheme.typography.titleMedium)
                                    Text(state.autoSync.message, Modifier.testTag("auto-sync-status"), style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(state.autoSync.enabled, onCheckedChange = null)
                            }
                            HorizontalDivider()
                            SecurityBody("在保险库前台解锁后自动检查。编辑、导入和版本比较期间暂停，网络恢复后再同步。")
                            state.autoSync.lastSuccessAt?.let { SecurityBody("上次检查成功　${java.text.DateFormat.getTimeInstance().format(java.util.Date(it))}") }
                            if (retrySync != null) OutlinedButton(retrySync, enabled = !state.busy && state.unlocked && state.autoSync.enabled && !state.conflict && !state.hasReview) { Text("立即检查并同步") }
                        }
                    }
                    SecurityPage.Devices -> {
                        item {
                            AuthSection("当前设备") {
                                Text(roleLabel(state.role), style = MaterialTheme.typography.titleMedium)
                                state.deviceId?.let { DeviceId(it) }
                                SecurityBody("审批时请在两台手机上逐字核对设备 ID。新设备获批后，使用已有设备身份重新登录。")
                                OutlinedButton(refresh, enabled = manager) { Text("刷新设备列表") }
                            }
                        }
                        items(state.devices, key = { it.id }) { device ->
                            AuthSection(device.name) {
                                DeviceId(device.id)
                                Text(if (device.revoked) "已撤销" else if (device.role == "manager") "管理设备" else if (device.hasKey) "只读 · 可申请管理" else "只读 · 不支持管理审批",
                                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                if (manager && !device.revoked) {
                                    if (device.role == "reader" && device.hasKey) OutlinedButton({ target = device to true }) { Text("批准管理") }
                                    TextButton({ target = device to false }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("撤销设备") }
                                }
                            }
                        }
                        item { SecurityBody("撤销后该设备将无法联网访问。已下载的密文和已取得的密钥仍保留在对方设备上。") }
                    }
                    SecurityPage.Password -> {
                        item {
                            AuthSection("平台登录密码") {
                                SecurityBody("修改后其他会话需重新登录。保险库仍使用原密码解锁。")
                                OutlinedButton({ password = true }, enabled = manager) { Text("修改平台登录密码") }
                            }
                        }
                        item {
                            AuthSection("一次性账号恢复码") {
                                SecurityBody("用于重设登录密码并撤销旧设备。确认启用新码后，旧码立即作废。解密保险库还需要保险库密码或恢复密钥。")
                                OutlinedButton(generate, enabled = manager) { Text("生成新账号恢复码") }
                            }
                        }
                        if (state.recovery.size == 8 && state.recovery.all { it.startsWith("ABAC1-") }) item {
                            AuthSection("离线保存恢复码") {
                                SecurityBody("每个码可用一次。离开应用后，这批恢复码会隐藏。")
                                state.recovery.forEach { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium) }
                                AuthCheckRow(saved, { saved = it }, "已离线保存新账号恢复码")
                                Button({ rotate(saved) }, enabled = manager && saved) { Text("确认作废旧码并启用新码") }
                            }
                        }
                    }
                    SecurityPage.Google -> if (state.role == "manager" && googleControls != null) item {
                        AuthSection("绑定管理") { googleControls() }
                    }
                    SecurityPage.Rotation -> if (prepareRotation != null && confirmRotation != null && cancelRotation != null) item {
                        AuthSection(if (state.rotation == null) "轮换主密钥前" else "当前轮换") {
                            KeyRotationPanel(state, prepareRotation, confirmRotation, cancelRotation)
                        }
                    }
                }
            }
        }
    }
    if (password) PasswordChangeDialog(state.busy, { password = false }) { old, next -> password = false; changePassword(old, next) }
    target?.let { (device, approve) ->
        CloseOnBackground { target = null }
        AlertDialog(onDismissRequest = { target = null }, title = { Text(if (approve) "确认批准管理设备" else "确认撤销设备") },
            text = { Text("${device.name}\n${device.id}\n" + if (approve) "请确认已与目标手机核对 ID。此操作允许该设备修改保险库，原只读会话会被注销。"
                else if (device.id == state.deviceId) "这是当前设备。撤销后将注销本机管理会话，但不会删除本地缓存。"
                else "目标设备将不能继续联网同步；离线已取得的密钥无法远程擦除。") },
            confirmButton = { TextButton({ target = null; update(device.id, approve) }, enabled = manager) { Text("确认操作") } },
            dismissButton = { TextButton({ target = null }) { Text("取消") } })
    }
}

@Composable internal fun GoogleBindingPanel(state: GoogleUiState, enabled: Boolean, refresh: () -> Unit,
    start: (String) -> Unit, check: () -> Unit, confirm: () -> Unit, unbind: (String) -> Unit, cancel: () -> Unit) {
    var passwordAction by remember { mutableStateOf<String?>(null) }
    val binding = state.binding
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            state.bindingPending -> {
                val email = state.confirmedEmail
                if (email == null) {
                    OutlinedButton(check, enabled = enabled) { Text("检查 Google 授权结果") }
                } else {
                    Text("将 $email 绑定到当前 AuthBox 账号")
                    Button(confirm, enabled = enabled) { Text("确认绑定 Google 账号") }
                }
                TextButton(cancel, enabled = enabled) { Text("取消绑定") }
            }
            binding?.email != null -> {
                Text("已绑定 ${binding.email}")
                OutlinedButton({ passwordAction = "解绑 Google 账号" }, enabled = enabled) { Text("解绑 Google 账号") }
            }
            binding?.enabled == true -> OutlinedButton({ passwordAction = "绑定 Google 账号" }, enabled = enabled) { Text("绑定 Google 账号") }
            binding != null -> Text("当前服务未启用 Google 登录")
            else -> OutlinedButton(refresh, enabled = enabled) { Text("检查 Google 绑定状态") }
        }
    }
    passwordAction?.let { action ->
        var secret by remember { mutableStateOf("") }
        CloseOnBackground { passwordAction = null }
        AlertDialog(onDismissRequest = { passwordAction = null }, title = { Text(action) },
            text = {
                Column {
                    if (action == "解绑 Google 账号") Text("解绑会撤销通过 Google 登录的会话。")
                    SecretField(secret, { secret = it }, "当前平台登录密码")
                }
            }, confirmButton = {
                TextButton({
                    val current = secret
                    secret = ""
                    passwordAction = null
                    if (action == "解绑 Google 账号") unbind(current) else start(current)
                }, enabled = enabled && validLoginPassword(secret)) { Text("继续") }
            }, dismissButton = { TextButton({ passwordAction = null }) { Text("取消") } })
    }
}

@Composable private fun PasswordChangeDialog(busy: Boolean, close: () -> Unit, confirm: (String, String) -> Unit) {
    var old by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    CloseOnBackground { old = ""; next = ""; repeated = ""; close() }
    AlertDialog(onDismissRequest = close, title = { Text("修改平台登录密码") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SecretField(old, { old = it }, "当前平台密码")
            SecretField(next, { next = it }, "新平台密码")
            SecretField(repeated, { repeated = it }, "再次输入新平台密码")
            Text("新密码为 8–256 字节，两次输入必须一致。操作成功后其他会话被注销；网络中断时请保留新旧密码。")
        }
    }, confirmButton = { TextButton({ val current = old; val value = next; old = ""; next = ""; repeated = ""; confirm(current, value) },
        enabled = !busy && validLoginPassword(old) && validLoginPassword(next) && next == repeated) { Text("确认修改密码") } },
        dismissButton = { TextButton(close) { Text("取消") } })
}

@Composable internal fun AccountRecoveryDialog(busy: Boolean, close: () -> Unit, confirm: (String, String, Boolean) -> Unit) {
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var agreed by remember { mutableStateOf(false) }
    CloseOnBackground { code = ""; password = ""; repeated = ""; agreed = false; close() }
    AlertDialog(onDismissRequest = close, title = { Text("用账号恢复码恢复") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("使用已填写的服务地址和平台账号。此操作消耗一个恢复码，重设平台密码，撤销全部旧设备和会话，并授权本机为管理设备。仍需保险库密码或恢复密钥才能解密数据。")
            SecretField(code, { code = it }, "账号恢复码 ABAC1")
            SecretField(password, { password = it }, "恢复后的平台密码")
            SecretField(repeated, { repeated = it }, "再次输入恢复后的平台密码")
            AuthCheckRow(agreed, { agreed = it }, "确认撤销全部旧设备和会话")
        }
    }, confirmButton = { TextButton({ val material = code.trim(); val next = password; code = ""; password = ""; repeated = ""; confirm(material, next, agreed) },
        enabled = !busy && agreed && code.trim().matches(Regex("ABAC1-[A-Za-z0-9_-]{22}")) && validLoginPassword(password) && password == repeated) { Text("确认恢复账号") } },
        dismissButton = { TextButton(close) { Text("取消") } })
}
