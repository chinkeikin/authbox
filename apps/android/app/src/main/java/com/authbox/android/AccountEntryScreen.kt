package com.authbox.android

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed

private enum class EntryPage { Welcome, Waiting, Setup, Unlock }

@Composable
internal fun AccountEntryScreen(
    model: AuthBoxViewModel, state: ScreenState, google: GoogleUiState, origin: String, username: String,
    onIdentity: (String, String) -> Unit, pendingImageCount: Int, openGoogle: (Uri) -> Boolean,
    openFiles: () -> Unit, openSettings: () -> Unit, openHistory: () -> Unit,
    quickAvailable: Boolean, quickUnlock: () -> Unit, enableQuick: (Boolean) -> Unit
) {
    var server by remember { mutableStateOf(false) }
    val page = when {
        google.identity != null -> EntryPage.Setup
        google.loginPending -> EntryPage.Waiting
        state.revision != null || state.role != null -> EntryPage.Unlock
        else -> EntryPage.Welcome
    }
    val enabled = !state.busy
    val signIn = { model.signIn(origin, openGoogle) }
    BackHandler(enabled = page == EntryPage.Waiting || page == EntryPage.Setup) { if (enabled) model.cancelGoogle() }
    val scroll = key(page) { rememberScrollState() }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Column(Modifier.fillMaxWidth().heightIn(min = maxHeight).verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Spacer(Modifier.height(if (page == EntryPage.Welcome) 56.dp else 28.dp))
                when (page) {
                    EntryPage.Welcome -> EntryHero("AuthBox", "你的两步验证码，只有你能解开")
                    EntryPage.Waiting -> EntryHero("等待 Google 授权", "在浏览器中选择账号，完成后会自动回到这里。")
                    EntryPage.Setup -> EntryHero("设置主密码", "主密码用来加密你的验证码。换新手机时输入一次即可，忘记后无法找回。",
                        google.identity?.email)
                    EntryPage.Unlock -> EntryHero(if (state.revision != null) "欢迎回来" else "输入主密码",
                        if (state.revision != null) "解锁后即可查看验证码。" else "首次在这台设备使用，输入主密码取回你的验证码。",
                        google.email.ifEmpty { null })
                }
                Spacer(Modifier.height(10.dp))
                if (pendingImageCount > 0) EntryNotice("已选择 ${pendingImageCount} 张二维码图片，将在解锁后导入。")
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.message !in setOf("", "操作完成", "正在处理…", "请配置服务地址并登录")) EntryNotice(state.message)
                key(page) {
                    when (page) {
                        EntryPage.Welcome -> {
                            val ready = remember(origin) { runCatching { ApiClient(origin) }.isSuccess }
                            if (!ready) EntryNotice("还没有配置服务器，请先在「服务器设置」中填写。")
                            GoogleButton("使用 Google 登录", signIn, enabled && ready)
                            TextButton(openFiles, enabled = enabled) { Text("从备份文件恢复") }
                        }
                        EntryPage.Waiting -> {
                            LaunchedEffect(google.returned) { if (google.returned) model.continueSignIn(onIdentity) }
                            Button({ model.continueSignIn(onIdentity) }, Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled = enabled) { Text("我已完成授权") }
                            TextButton(model::cancelGoogle, enabled = enabled) { Text("取消") }
                        }
                        EntryPage.Setup -> SetupControls(enabled, { model.createAccount(it, onIdentity) }, model::cancelGoogle)
                        EntryPage.Unlock -> UnlockControls(state, quickAvailable, quickUnlock, enableQuick,
                            unlock = { secret, purpose -> model.unlock(origin, username, secret, purpose) },
                            download = { secret, purpose -> model.download(origin, username, secret, purpose) })
                    }
                }
                if (page == EntryPage.Unlock) {
                    if (state.pending) {
                        EntryNotice("本机有待上传的修改。")
                        TextButton({ model.upload(origin, username) }, enabled = enabled && state.role == "manager" && !state.hasReview) { Text("重试上传") }
                    }
                    if (state.role == null) {
                        EntryNotice("登录已过期，验证码仍可离线使用。重新登录后恢复同步。")
                        GoogleButton("重新登录 Google", signIn, enabled, primary = false)
                    }
                }
            }
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (page == EntryPage.Welcome) TextButton({ server = true }, enabled = enabled) {
                    Text("服务器设置", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
                if (page == EntryPage.Unlock) EntryMore(state, enabled, openSettings, openHistory, openFiles, signIn,
                    { model.logout(origin, username) })
            }
        }
    }
    if (server) ServerDialog(origin, { server = false }) { server = false; onIdentity(it, "") }
}

@Composable
private fun EntryHero(title: String, detail: String, email: String? = null) {
    val colors = MaterialTheme.colorScheme
    if (email == null) AuthBrand(size = 76.dp) else Surface(shape = CircleShape, color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
        Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
            Text(email.take(1).uppercase(), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.headlineLarge)
        }
    }
    Spacer(Modifier.height(4.dp))
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    if (email != null) Text(email, style = MaterialTheme.typography.titleSmall, color = colors.primary, textAlign = TextAlign.Center)
    Text(detail, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
}

@Composable
private fun EntryNotice(message: String) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(message, Modifier.padding(14.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun GoogleButton(label: String, onClick: () -> Unit, enabled: Boolean, primary: Boolean = true) {
    val content: @Composable RowScope.() -> Unit = {
        Surface(shape = CircleShape, color = Color.White) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                Text("G", Modifier.clearAndSetSemantics {}, color = Color(0xFF4285F4), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
    val modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
    if (primary) Button(onClick, modifier, enabled = enabled, content = content)
    else OutlinedButton(onClick, modifier, enabled = enabled, content = content)
}

@Composable
private fun SetupControls(enabled: Boolean, create: (String) -> Unit, cancel: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    CloseOnBackground { password = ""; repeat = "" }
    EntrySecret(password, { password = it }, "主密码", enabled, byteRange = 8..1024)
    EntrySecret(repeat, { repeat = it }, "再输入一次", enabled, mismatch = repeat.isNotEmpty() && repeat != password)
    Button({
        val input = password
        password = ""; repeat = ""
        create(input)
    }, Modifier.fillMaxWidth().heightIn(min = 54.dp),
        enabled = enabled && password.toByteArray(Charsets.UTF_8).size in 8..1024 && password == repeat) { Text("创建并开始使用") }
    TextButton(cancel, enabled = enabled) { Text("换一个 Google 账号") }
}

@Composable
private fun UnlockControls(state: ScreenState, quickAvailable: Boolean, quickUnlock: () -> Unit, enableQuick: (Boolean) -> Unit,
                           unlock: (String, String) -> Unit, download: (String, String) -> Unit) {
    var recovery by remember { mutableStateOf(false) }
    var secret by remember { mutableStateOf("") }
    var quick by remember { mutableStateOf(true) }
    CloseOnBackground { secret = "" }
    val cached = state.revision != null
    val allowDownload = state.role != null && !state.pending && !state.hasReview
    val enabled = !state.busy && secret.isNotEmpty()
    val offerQuick = quickAvailable && !state.quickEnabled
    fun submit(action: (String, String) -> Unit) {
        val input = secret
        secret = ""
        enableQuick(offerQuick && quick)
        action(input, if (recovery) "recovery" else "password")
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val prompt by rememberUpdatedState(quickUnlock)
    LaunchedEffect(state.quickEnabled) { if (state.quickEnabled) { lifecycle.withResumed { }; prompt() } }
    if (state.quickEnabled) {
        Button(quickUnlock, Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled = !state.busy) {
            AuthGlyph(AppGlyph.Shield, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("使用指纹或锁屏解锁")
        }
        Text("或输入主密码", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    EntrySecret(secret, { secret = it }, if (recovery) "紧急恢复码" else "主密码", !state.busy)
    val action: @Composable RowScope.() -> Unit = { Text(if (cached) "解锁" else "取回并解锁") }
    val modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
    if (state.quickEnabled) FilledTonalButton({ submit(if (cached) unlock else download) }, modifier, enabled = enabled && (cached || allowDownload), content = action)
    else Button({ submit(if (cached) unlock else download) }, modifier, enabled = enabled && (cached || allowDownload), content = action)
    if (offerQuick) AuthCheckRow(quick, { quick = it }, "以后用指纹或锁屏解锁", enabled = !state.busy)
    if (cached && allowDownload && secret.isNotEmpty()) TextButton({ submit(download) }, enabled = enabled) { Text("从云端重新取回并解锁") }
    TextButton({ recovery = !recovery; secret = "" }, enabled = !state.busy) {
        Text(if (recovery) "改用主密码" else "忘记主密码？使用紧急恢复码")
    }
}

@Composable
private fun EntrySecret(input: String, change: (String) -> Unit, label: String, enabled: Boolean, mismatch: Boolean = false, byteRange: IntRange? = null) {
    var visible by remember(label) { mutableStateOf(false) }
    val lengthError = byteRange != null && input.isNotEmpty() && input.toByteArray(Charsets.UTF_8).size !in byteRange
    CloseOnBackground { visible = false }
    OutlinedTextField(input, change, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
        label = { Text(label) }, shape = MaterialTheme.shapes.medium, leadingIcon = { AuthGlyph(AppGlyph.Key) },
        trailingIcon = {
            IconToggleButton(visible, { visible = it }, enabled = enabled) {
                AuthGlyph(AppGlyph.Eye, tint = if (visible) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    description = if (visible) "隐藏${label}" else "显示${label}")
            }
        },
        isError = mismatch || lengthError, supportingText = when {
            mismatch -> {{ Text("两次输入的不一致") }}
            byteRange != null -> {{ Text("至少 ${byteRange.first} 个字符，建议用一句只有你知道的话") }}
            else -> null
        },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done))
}

@Composable
private fun EntryMore(state: ScreenState, enabled: Boolean, openSettings: () -> Unit, openHistory: () -> Unit,
                      openFiles: () -> Unit, switchAccount: () -> Unit, logout: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton({ expanded = true }, enabled = enabled) {
            Text("更多选项", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text("设置") }, leadingIcon = { AuthGlyph(AppGlyph.Settings) }, onClick = { expanded = false; openSettings() })
            DropdownMenuItem(text = { Text("备份文件") }, leadingIcon = { AuthGlyph(AppGlyph.Folder) }, onClick = { expanded = false; openFiles() })
            if (state.role == "manager") DropdownMenuItem(text = { Text("冲突与历史") }, leadingIcon = { AuthGlyph(AppGlyph.History) },
                onClick = { expanded = false; openHistory() })
            HorizontalDivider()
            DropdownMenuItem(text = { Text("换一个 Google 账号") }, leadingIcon = { AuthGlyph(AppGlyph.User) }, onClick = { expanded = false; switchAccount() })
            if (state.role != null) DropdownMenuItem(text = { Text("退出登录") }, onClick = { expanded = false; logout() })
        }
    }
}

@Composable
private fun ServerDialog(origin: String, dismiss: () -> Unit, save: (String) -> Unit) {
    var address by remember { mutableStateOf(origin) }
    val service = address.trim().trimEnd('/')
    val valid = remember(service) { runCatching { ApiClient(service) }.isSuccess }
    AlertDialog(onDismissRequest = dismiss, title = { Text("服务器设置") },
        text = {
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), singleLine = true, shape = MaterialTheme.shapes.medium,
                label = { Text("服务地址") }, placeholder = { Text("https://authbox.example.com") },
                isError = address.isNotBlank() && !valid,
                supportingText = { Text("一般不需要修改。只有连接自己部署的服务时才填写。") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done))
        },
        confirmButton = { TextButton({ save(service) }, enabled = valid) { Text("保存") } },
        dismissButton = { TextButton(dismiss) { Text("取消") } })
}

@Composable
internal fun EmergencyCodeScreen(code: String, copy: () -> Unit, done: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    BackHandler(onBack = done)
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Spacer(Modifier.height(28.dp))
            Surface(shape = CircleShape, color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
                Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) { AuthGlyph(AppGlyph.Shield, Modifier.size(36.dp)) }
            }
            Text("保存紧急恢复码", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text("忘记主密码时，用它解开你的验证码。请抄在纸上或存到手机以外的地方。它只显示这一次，之后可以在设置里重新生成。",
                style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLowest) {
                SelectionContainer {
                    Text(code, Modifier.padding(20.dp).testTag("emergency-code"), fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.titleMedium, lineHeight = 28.sp)
                }
            }
            OutlinedButton(copy, Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                AuthGlyph(AppGlyph.Copy, Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text("复制")
            }
            Button(done, Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text("我已保存，开始使用") }
            TextButton(done) { Text("稍后再说") }
        }
    }
}
