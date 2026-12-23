package com.authbox.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

private enum class BackupArea(val label: String, val glyph: AppGlyph) {
    Account("同步账号", AppGlyph.Cloud), File("文件恢复", AppGlyph.File), Local("离线副本", AppGlyph.Vault)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun BackupScreen(account: ScreenState, state: BackupState, model: AuthBoxViewModel, backups: BackupViewModel,
    origin: String, username: String, back: () -> Unit, pick: () -> Unit, openLocal: () -> Unit, openRegistration: () -> Unit) {
    var chosen by remember { mutableStateOf<BackupArea?>(null) }
    val area = chosen ?: when {
        account.unlocked -> BackupArea.Account
        state.stored != null -> BackupArea.Local
        else -> BackupArea.File
    }
    LaunchedEffect(account.busy, state.busy) {
        if (chosen == null && !account.busy && !state.busy) chosen = area
    }
    var decrypt by remember { mutableStateOf<String?>(null) }
    var replace by remember(state.selected, state.preview) { mutableStateOf(false) }
    val activity = LocalContext.current as MainActivity
    val copy: (String) -> Unit = {
        activity.copySensitive(it)
        android.widget.Toast.makeText(activity, "已复制，稍后会自动清除剪贴板", android.widget.Toast.LENGTH_SHORT).show()
    }
    val idle = !account.busy && !state.busy
    androidx.activity.compose.BackHandler(onBack = back)
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.height(2.dp))
            AuthPageHeader("备份与保险库", "返回账号", back)
            SecondaryTabRow(selectedTabIndex = area.ordinal, containerColor = Color.Transparent) {
                BackupArea.entries.forEach { tab ->
                    Tab(selected = area == tab, onClick = { chosen = tab }, text = { Text(tab.label) })
                }
            }
            if (!idle) LinearProgressIndicator(Modifier.fillMaxWidth())
            key(area) {
                LazyColumn(Modifier.weight(1f).testTag("backup"), contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val fileMessage = state.message.takeUnless { it in setOf("", "操作完成", "请选择 AuthBox 加密备份文件", "正在处理…") }
                    val accountMessage = account.message.takeUnless { it in setOf("", "操作完成", "请配置服务地址并登录", "正在处理…") }
                    if (fileMessage != null) item { BackupNote(fileMessage) }
                    if (area == BackupArea.Account && accountMessage != null && fileMessage != accountMessage) item { BackupNote(accountMessage) }
                    when (area) {
                        BackupArea.Account -> {
                            item {
                                BackupOverview(area, "同步账号的保险库", if (account.unlocked) username else "解锁后可导出当前账号的加密快照")
                            }
                            item {
                                AuthSection("导出备份") {
                                    Text(if (account.pending) "文件会包含本机待上传的修改。" else "保存完整的加密快照，之后可用主密码或紧急恢复码在其他设备打开。")
                                    Button({ model.prepareBackupExport(origin, username) }, enabled = account.unlocked && account.role == "manager" && idle,
                                        modifier = Modifier.fillMaxWidth()) { Text("导出账号加密备份") }
                                }
                            }
                            item {
                                AuthSection("密码与紧急恢复码") {
                                    VaultWrapControls(account.canEdit && account.unlocked && idle,
                                        { model.rewrap(origin, username, it, "password") }, { model.prepareVaultRecoveryKey(origin, username) },
                                        account.recovery.singleOrNull()?.takeIf { it.startsWith("ABR1-") }, { model.confirmVaultRecoveryKey(origin, username, it) },
                                        model::dismissRecovery, copy)
                                    BackupHint("在已解锁的管理设备上可更换密码或密钥。更换后需同步到云端。")
                                }
                            }
                        }
                        BackupArea.File -> {
                            item { BackupOverview(area, "从文件恢复", "将 AuthBox 加密备份保存为本机离线副本") }
                            item {
                                AuthSection("选择备份文件") {
                                    BackupHint("解密后可先核对账号、分组和标签的数量，再决定是否保存。")
                                    OutlinedButton({ replace = false; pick() }, enabled = idle, modifier = Modifier.fillMaxWidth()) {
                                        Text("选择加密备份文件")
                                    }
                                }
                            }
                            state.selected?.let { file -> item {
                                AuthSection("文件信息") {
                                    Text("版本 ${file.revision} · ${file.entities} 个加密实体", style = MaterialTheme.typography.titleMedium)
                                    BackupHint("保险库 ID  ${file.vaultId}")
                                    Button({ replace = false; decrypt = "preview" }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("解密并预览文件") }
                                }
                            } }
                            state.preview?.let { preview -> item {
                                AuthSection("确认恢复内容") {
                                    Text("账号 ${preview.accounts} · 分组 ${preview.groups} · 标签 ${preview.tags}")
                                    if (state.stored != null) AuthCheckRow(replace, { replace = it }, "确认替换已有离线副本，已自行保存旧副本")
                                    Button({ backups.confirm(replace) }, enabled = !state.busy && (state.stored == null || replace),
                                        modifier = Modifier.fillMaxWidth()) { Text("确认保存离线副本") }
                                }
                            } }
                            if (state.stored != null && state.preview == null) item {
                                AuthMenuRow("打开本机离线副本", AppGlyph.Vault, { chosen = BackupArea.Local })
                            }
                        }
                        BackupArea.Local -> {
                            item { BackupOverview(area, "本机离线保险库",
                                state.stored?.let { "本机版本 ${it.revision}" } ?: "尚未导入离线副本") }
                            val stored = state.stored
                            if (stored == null) item {
                                AuthMenuRow("从文件恢复", AppGlyph.Download, { chosen = BackupArea.File }, "选择已有的 AuthBox 加密备份")
                            } else {
                                item { AuthSection("打开离线副本") {
                                    BackupHint("保险库 ID  ${stored.vaultId}")
                                    if (!state.local.unlocked) {
                                        Button({ decrypt = "unlock" }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("解锁离线副本") }
                                        if (state.local.quickEnabled) OutlinedButton({ activity.requestQuick(true, false) }, enabled = !state.busy,
                                            modifier = Modifier.fillMaxWidth()) { Text("系统解锁离线副本") }
                                    } else {
                                        Button(openLocal, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("查看离线账号") }
                                        AuthMenuRow("锁定离线副本", AppGlyph.Lock, backups::lock, enabled = !state.busy)
                                    }
                                } }
                                item { AuthSection("同步与导出") {
                                    AuthMenuRow("接入新账号同步", AppGlyph.Cloud, openRegistration, enabled = idle)
                                    if (state.local.unlocked) AuthMenuRow("导出离线加密备份", AppGlyph.Upload, backups::prepareExport, enabled = !state.busy)
                                    BackupHint("离线修改保存在这台设备上。修改后可重新导出备份。")
                                } }
                                if (state.local.unlocked || state.local.quickEnabled) item {
                                    AuthSection("本机解锁与恢复") {
                                        if (state.local.unlocked && !state.local.quickEnabled)
                                            AuthMenuRow("启用离线副本系统解锁", AppGlyph.Shield, { activity.requestQuick(true, true) }, enabled = !state.busy)
                                        if (state.local.quickEnabled)
                                            AuthMenuRow("关闭离线副本系统解锁", AppGlyph.Shield, backups::disableQuick, enabled = !state.busy)
                                        if (state.local.unlocked) VaultWrapControls(!state.busy, { backups.rewrap(it, "password") },
                                            backups::generateRecoveryKey, state.recoveryKey, backups::confirmRecoveryKey, backups::dismissRecoveryKey, copy)
                                        BackupHint("旧备份需使用导出时的密码或紧急恢复码。")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    decrypt?.let { target ->
        BackupSecretDialog(if (target == "preview") "解密备份文件" else "解锁离线副本", { decrypt = null }) { secret, purpose ->
            decrypt = null
            if (target == "preview") backups.preview(secret, purpose) else backups.unlock(secret, purpose)
        }
    }
}

@Composable private fun BackupOverview(area: BackupArea, title: String, detail: String) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            AuthGlyph(area.glyph, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(detail, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable private fun BackupHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun BackupNote(text: String) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Text(text, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable private fun VaultWrapControls(enabled: Boolean, password: (String) -> Unit, generate: () -> Unit, key: String?, confirm: (Boolean) -> Unit,
    cancel: () -> Unit, copy: (String) -> Unit) {
    var changing by remember { mutableStateOf(false) }
    AuthMenuRow("更换主密码", AppGlyph.Key, { changing = true }, enabled = enabled)
    AuthMenuRow("生成新紧急恢复码", AppGlyph.Recovery, generate, enabled = enabled)
    if (key != null) AlertDialog(onDismissRequest = {}, title = { Text("保存新的紧急恢复码") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("请把它保存到手机以外。启用后以新码为准，旧备份仍需用旧码解密。")
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Text(key, Modifier.padding(12.dp).testTag("new-recovery-key"), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            }
            OutlinedButton({ copy(key) }, Modifier.fillMaxWidth()) { Text("复制") }
        }
    }, confirmButton = { Button({ confirm(true) }, enabled = enabled) { Text("我已保存，启用新恢复码") } },
        dismissButton = { TextButton(cancel, enabled = enabled) { Text("取消") } })
    if (changing) {
        var next by remember { mutableStateOf("") }
        var repeated by remember { mutableStateOf("") }
        CloseOnBackground { next = ""; repeated = ""; changing = false }
        AlertDialog(onDismissRequest = { changing = false }, title = { Text("更换主密码") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("已解锁的保险库可设置新密码，不改变平台登录密码。旧备份仍可用旧密码解密，请保留对应关系。")
                VaultSecretField(next, { next = it }, "新主密码")
                VaultSecretField(repeated, { repeated = it }, "再次输入新主密码")
            }
        }, confirmButton = { TextButton({ val secret = next; next = ""; repeated = ""; changing = false; password(secret) },
            enabled = enabled && next.toByteArray(Charsets.UTF_8).size in 8..1024 && next == repeated) { Text("确认更换主密码") } },
            dismissButton = { TextButton({ changing = false }) { Text("取消") } })
    }
}

@Composable private fun VaultSecretField(value: String, change: (String) -> Unit, label: String) {
    OutlinedTextField(value, change, modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}

@Composable private fun BackupSecretDialog(title: String, close: () -> Unit, confirm: (String, String) -> Unit) {
    var secret by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf(false) }
    CloseOnBackground { secret = ""; close() }
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AuthCheckRow(recovery, { recovery = it; secret = "" }, "使用紧急恢复码")
            VaultSecretField(secret, { secret = it }, if (recovery) "紧急恢复码" else "备份的主密码")
        }
    }, confirmButton = { TextButton({ val value = secret; secret = ""; confirm(value, if (recovery) "recovery" else "password") }, enabled = secret.isNotEmpty()) { Text("解密") } },
        dismissButton = { TextButton(close) { Text("取消") } })
}
