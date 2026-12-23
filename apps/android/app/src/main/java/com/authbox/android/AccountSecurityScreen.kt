package com.authbox.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable internal fun CloseOnBackground(close: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(close)
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) latest() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

private enum class SecurityPage(val title: String) {
    Overview("账号与设备"), Protection("本机保护"), Devices("设备授权"),
    Sync("同步设置"), Rotation("保险库主密钥"), Backup("NAS 自动备份")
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
    update: (String, Boolean) -> Unit,
    onBackup: (() -> Unit)? = null,
    autoSync: ((Boolean) -> Unit)? = null, retrySync: (() -> Unit)? = null,
    enableQuick: (() -> Unit)? = null, disableQuick: (() -> Unit)? = null,
    prepareRotation: ((String, String, String) -> Unit)? = null, confirmRotation: ((String, Boolean) -> Unit)? = null,
    cancelRotation: (() -> Unit)? = null, email: String? = null,
    copy: ((String) -> Unit)? = null, loadBackup: (() -> Unit)? = null, issueBackup: (() -> Unit)? = null,
    revokeBackup: ((String) -> Unit)? = null, dismissSecret: (() -> Unit)? = null) {
    var target by remember { mutableStateOf<Pair<DeviceInfo, Boolean>?>(null) }
    var reader by remember { mutableStateOf<BackupReaderInfo?>(null) }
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
                            AuthSection("账号") {
                                Column {
                                    if (email != null) {
                                        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 4.dp, vertical = 6.dp).testTag("google-account"),
                                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                                                Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) { AuthGlyph(AppGlyph.User, Modifier.size(20.dp)) }
                                            }
                                            Column(Modifier.weight(1f)) {
                                                Text(email, style = MaterialTheme.typography.titleSmall)
                                                Text("当前登录的 Google 账号", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        HorizontalDivider()
                                    }
                                    AuthMenuRow(SecurityPage.Devices.title, AppGlyph.Devices, { page = SecurityPage.Devices }, roleLabel(state.role))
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
                                    if (loadBackup != null && issueBackup != null && revokeBackup != null) {
                                        HorizontalDivider()
                                        AuthMenuRow(SecurityPage.Backup.title, AppGlyph.Cloud, { page = SecurityPage.Backup; loadBackup() },
                                            "家用主机定时下载加密备份", state.role == "manager" && !state.busy)
                                    }
                                }
                            }
                        }
                        if (prepareRotation != null && confirmRotation != null && cancelRotation != null) item {
                            AuthSection("高级") {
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
                                    else "先用主密码或紧急恢复码解锁，再启用本机的指纹或锁屏认证。需要 Android 11 或以上。")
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
                    SecurityPage.Backup -> if (issueBackup != null) {
                        item {
                            AuthSection("备份凭据") {
                                SecurityBody("生成一个只读凭据，填到家里的主机上。它只能下载加密后的备份，不能修改数据，也无法解开内容。")
                                Button(issueBackup, enabled = manager, modifier = Modifier.fillMaxWidth()) { Text("生成备份凭据") }
                            }
                        }
                        items(state.backupReaders, key = { it.id }) { entry ->
                            AuthSection(entry.name) {
                                DeviceId(entry.id)
                                Text(if (entry.revoked) "已撤销" else "创建于 ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(entry.createdAt))}",
                                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                if (manager && !entry.revoked) TextButton({ reader = entry },
                                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("撤销凭据") }
                            }
                        }
                        item { SecurityBody("撤销后对应主机立即无法下载新备份，已下载的文件仍保留在主机上。") }
                    }
                    SecurityPage.Rotation -> if (prepareRotation != null && confirmRotation != null && cancelRotation != null) item {
                        AuthSection(if (state.rotation == null) "轮换主密钥前" else "当前轮换") {
                            KeyRotationPanel(state, prepareRotation, confirmRotation, cancelRotation, copy)
                        }
                    }
                }
            }
        }
    }
    target?.let { (device, approve) ->
        CloseOnBackground { target = null }
        AlertDialog(onDismissRequest = { target = null }, title = { Text(if (approve) "确认批准管理设备" else "确认撤销设备") },
            text = { Text("${device.name}\n${device.id}\n" + if (approve) "请确认已与目标手机核对 ID。此操作允许该设备修改保险库，原只读会话会被注销。"
                else if (device.id == state.deviceId) "这是当前设备。撤销后将注销本机管理会话，但不会删除本地缓存。"
                else "目标设备将不能继续联网同步；离线已取得的密钥无法远程擦除。") },
            confirmButton = { TextButton({ target = null; update(device.id, approve) }, enabled = manager) { Text("确认操作") } },
            dismissButton = { TextButton({ target = null }) { Text("取消") } })
    }
    reader?.let { entry ->
        CloseOnBackground { reader = null }
        AlertDialog(onDismissRequest = { reader = null }, title = { Text("撤销备份凭据？") },
            text = { Text("${entry.name}\n${entry.id}\n撤销后这台主机不能再下载备份，需要重新生成凭据才能恢复。") },
            confirmButton = { TextButton({ reader = null; revokeBackup?.invoke(entry.id) }, enabled = manager) { Text("确认撤销") } },
            dismissButton = { TextButton({ reader = null }) { Text("取消") } })
    }
    val secret = state.recovery.singleOrNull()?.takeIf { it.startsWith("ab1b.") }
    if (secret != null && dismissSecret != null) AlertDialog(onDismissRequest = {}, title = { Text("保存备份凭据") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SecurityBody("只显示这一次。请复制后填到家用主机，不要发给别人。")
            Text(secret, Modifier.testTag("backup-token"), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
        } },
        confirmButton = { TextButton(dismissSecret) { Text("已保存") } },
        dismissButton = { if (copy != null) TextButton({ copy(secret) }) { Text("复制") } })
}
