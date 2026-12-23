package com.authbox.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable internal fun KeyRotationPanel(state: ScreenState, prepare: (String, String, String) -> Unit,
    confirm: (String, Boolean) -> Unit, cancel: () -> Unit, copy: ((String) -> Unit)? = null) {
    var dialog by remember { mutableStateOf(false) }
    val candidate = state.rotation
    val key = state.recovery.singleOrNull()?.takeIf { it.startsWith("ABR1-") }
    val enabled = state.unlocked && state.role == "manager" && !state.busy
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (candidate == null) {
            Text("重新加密整份保险库", style = MaterialTheme.typography.titleMedium)
            SecurityBody("准备新的主密码，并将新的紧急恢复码保存到手机以外。其他设备需要重新登录并申请管理权限，本机需要重新启用系统解锁。")
            HorizontalDivider()
            SecurityBody("轮换前的快照保存在本机，可在「冲突与历史」导出。旧备份仍需旧密码或旧紧急恢复码解密。其他设备已取得的验证码密钥仍然有效。")
            if (!enabled || state.pending || state.hasReview || state.conflict) SecurityBody("请先使用管理设备解锁保险库、同步修改并处理冲突。")
            OutlinedButton({ dialog = true }, enabled = enabled && !state.pending && !state.hasReview && !state.conflict) { Text("轮换主密钥") }
        } else {
            Text("第 ${candidate.generation} 代密钥", style = MaterialTheme.typography.titleMedium)
            if (candidate.submitted) {
                Text("轮换已提交，结果尚未确认。请保留新旧密码和紧急恢复码，重试只确认同一次轮换。")
                Button({ confirm(candidate.id, true) }, enabled = enabled) { Text("重试确认轮换") }
            } else {
                if (key == null) Text("紧急恢复码已隐藏。请取消未提交候选，再重新生成并保存恢复材料。")
                TextButton(cancel, enabled = enabled) { Text("取消未提交轮换") }
            }
        }
    }
    if (candidate != null && !candidate.submitted && key != null) AlertDialog(onDismissRequest = {}, title = { Text("保存新的紧急恢复码") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SecurityBody("请把它保存到手机以外，再确认轮换。确认后其他设备需要重新授权。")
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Text(key, Modifier.padding(12.dp).testTag("rotation-recovery-key"), fontFamily = FontFamily.Monospace)
            }
            if (copy != null) OutlinedButton({ copy(key) }, Modifier.fillMaxWidth()) { Text("复制") }
        }
    }, confirmButton = { Button({ confirm(candidate.id, true) }, enabled = enabled && !state.conflict) { Text("我已保存，确认轮换") } },
        dismissButton = { TextButton(cancel, enabled = enabled) { Text("取消轮换") } })
    if (dialog) RotationDialog(state.busy, { dialog = false }) { secret, purpose, password ->
        dialog = false; prepare(secret, purpose, password)
    }
}

@Composable private fun RotationDialog(busy: Boolean, close: () -> Unit, confirm: (String, String, String) -> Unit) {
    var current by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    CloseOnBackground { current = ""; password = ""; repeated = ""; close() }
    AlertDialog(onDismissRequest = close, title = { Text("准备主密钥轮换") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("先验证当前解密材料，再生成新的紧急恢复码。保存并确认后才更新云端。新主密码必须与当前不同。")
            AuthCheckRow(recovery, { recovery = it; current = "" }, "使用当前紧急恢复码")
            RotationSecret(current, { current = it }, if (recovery) "当前紧急恢复码" else "当前主密码")
            RotationSecret(password, { password = it }, "轮换后的主密码")
            RotationSecret(repeated, { repeated = it }, "再次输入轮换后的密码")
        }
    }, confirmButton = { TextButton({
        val secret = current; val next = password; current = ""; password = ""; repeated = ""
        confirm(secret, if (recovery) "recovery" else "password", next)
    }, enabled = !busy && current.isNotEmpty() && password.toByteArray(Charsets.UTF_8).size in 8..1024 && password == repeated && (recovery || current != password)) { Text("生成新恢复码") } },
        dismissButton = { TextButton(close) { Text("取消") } })
}

@Composable private fun RotationSecret(value: String, change: (String) -> Unit, label: String) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}
