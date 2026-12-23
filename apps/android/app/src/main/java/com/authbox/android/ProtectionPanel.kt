package com.authbox.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable internal fun ProtectionPanel() {
    val context = LocalContext.current.applicationContext
    val settings = remember { ProtectionSettings(context) }
    var background by remember { mutableStateOf(settings.backgroundSeconds) }
    var idle by remember { mutableStateOf(settings.idleSeconds) }
    var clipboard by remember { mutableStateOf(settings.clipboardSeconds) }
    Column {
        ProtectionChoice("后台锁定", background, listOf(0 to "立即", 15 to "15 秒", 30 to "30 秒", 60 to "60 秒", -1 to "关闭")) { background = it; settings.backgroundSeconds = it }
        HorizontalDivider()
        ProtectionChoice("闲置锁定", idle, listOf(60 to "1 分钟", 300 to "5 分钟", 900 to "15 分钟", -1 to "关闭")) { idle = it; settings.idleSeconds = it }
        HorizontalDivider()
        ProtectionChoice("验证码剪贴板清理", clipboard, listOf(15 to "15 秒", 30 to "30 秒", 60 to "60 秒", -1 to "关闭")) { clipboard = it; settings.clipboardSeconds = it }
        Spacer(Modifier.height(12.dp))
        SecurityBody("切到后台会立即隐藏明文，普通保险库按所选时长锁定。熄屏和敏感操作始终立即锁定。选择关闭后，对应的自动锁定或清理不再执行。")
        Spacer(Modifier.height(8.dp))
        SecurityBody("若系统限制后台访问剪贴板，返回应用时会核对并清理先前复制的验证码。")
    }
}

@Composable private fun ProtectionChoice(label: String, selected: Int, options: List<Pair<Int, String>>, change: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { expanded = true },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(options.single { it.first == selected }.second, style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary)
            AuthGlyph(AppGlyph.Forward, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { (value, text) ->
                DropdownMenuItem({ Text(text) }, { change(value); expanded = false },
                    trailingIcon = if (selected == value) ({ AuthGlyph(AppGlyph.Check, Modifier.size(18.dp)) }) else null)
            }
        }
    }
}
