package com.authbox.android

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private enum class EntryPage { Login, Unlock, Register }

@Composable
internal fun AccountEntryScreen(
    model: AuthBoxViewModel, state: ScreenState, google: GoogleUiState, origin: String, username: String,
    onIdentity: (String, String) -> Unit, registration: Boolean, onRegistration: (Boolean) -> Unit,
    kitTarget: Uri?, chooseRecoveryTarget: () -> Unit, pendingImageCount: Int, openGoogle: (Uri) -> Boolean,
    openFiles: () -> Unit, openSettings: () -> Unit, openHistory: () -> Unit, openRecovery: (String, String) -> Unit,
    quickUnlock: () -> Unit
) {
    var selectedPage by remember { mutableStateOf<EntryPage?>(null) }
    var address by remember(origin) { mutableStateOf(origin) }
    var user by remember(username) { mutableStateOf(username) }
    val cached = state.revision != null
    val defaultPage = if (cached || state.role != null) EntryPage.Unlock else EntryPage.Login
    val page = when {
        registration -> EntryPage.Register
        google.loginPending -> EntryPage.Login
        else -> selectedPage ?: defaultPage
    }
    val service = address.trim().trimEnd('/')
    val account = user.trim()
    val validAddress = remember(service) { runCatching { ApiClient(service) }.isSuccess }
    val validAccount = remember(account) { account.matches(Regex("[a-z][a-z0-9_]{2,31}")) }
    val identityReady = validAddress && validAccount
    val enabled = !state.busy
    val manualUnlock = page == EntryPage.Unlock && selectedPage == EntryPage.Unlock && defaultPage == EntryPage.Login
    val rememberIdentity = { onIdentity(service, account) }
    val goHome = {
        if (google.loginPending) model.cancelGoogle()
        if (registration) { model.lock(); onRegistration(false) }
        selectedPage = null
        address = origin
        user = username
    }
    BackHandler(enabled = registration || selectedPage != null || google.loginPending) { if (enabled) goHome() }
    LaunchedEffect(registration, state.role) {
        if (registration && state.role != null) { selectedPage = null; onRegistration(false) }
    }
    val scroll = key(page, state.registrationMaterialId != null) { rememberScrollState() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(scroll),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AuthBrand(size = 34.dp)
                Spacer(Modifier.width(10.dp))
                Text("AuthBox", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (!registration) {
                    TextButton(openFiles, enabled = enabled) {
                        AuthGlyph(AppGlyph.Folder, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("备份与保险库")
                    }
                } else TextButton(goHome, enabled = enabled) { Text("返回登录") }
            }
            EntryHeading(
                when (page) {
                    EntryPage.Login -> "登录账号"
                    EntryPage.Unlock -> "解锁保险库"
                    EntryPage.Register -> "创建账号"
                },
                when (page) {
                    EntryPage.Login -> "连接你的 AuthBox 服务，登录后即可同步验证码。"
                    EntryPage.Unlock -> if (manualUnlock) "输入曾在此设备使用的账号和服务地址。" else
                        if (cached) "解锁后即可查看这台设备上的验证码。" else "首次使用此设备，先下载加密保险库。"
                    EntryPage.Register -> if (state.registrationMaterialId == null) "先为新保险库设置密码并保存恢复材料。" else "恢复材料已写入。设置平台登录密码后即可注册。"
                },
                when (page) {
                    EntryPage.Login -> AppGlyph.User
                    EntryPage.Unlock -> AppGlyph.Lock
                    EntryPage.Register -> AppGlyph.Key
                }
            )
            if (pendingImageCount > 0) EntryNotice("已选择 ${pendingImageCount} 张二维码图片，将在解锁后导入。")
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.message !in setOf("", "操作完成", "正在处理…", "请配置服务地址并登录")) EntryNotice(state.message)
            key(page) {
                when (page) {
                    EntryPage.Login -> {
                        EntryIdentityFields(address, { address = it }, user, { user = it }, enabled && !google.loginPending, validAddress, validAccount)
                        LoginControls(model, state, google, service, account, identityReady,
                            (cached || state.role != null) && service == origin && account == username, openGoogle, rememberIdentity,
                            onSignedIn = { selectedPage = null })
                        if (!google.loginPending) {
                            if (state.role == null) {
                                OutlinedButton({ onRegistration(true) }, Modifier.fillMaxWidth(), enabled = enabled) { Text("新建平台账号") }
                            }
                            TextButton({
                                if (defaultPage == EntryPage.Unlock) goHome() else selectedPage = EntryPage.Unlock
                            }, enabled = enabled) { Text("打开本机保险库") }
                        }
                    }
                    EntryPage.Unlock -> {
                        if (manualUnlock) EntryIdentityFields(address, { address = it }, user, { user = it }, enabled, validAddress, validAccount)
                        else EntryAccount(user, service, state.role, state.revision)
                        UnlockControls(state, identityReady, quickUnlock,
                            unlock = { secret, purpose ->
                                rememberIdentity()
                                model.unlock(service, account, secret, purpose)
                            },
                            download = { secret, purpose ->
                                rememberIdentity()
                                model.download(service, account, secret, purpose)
                            })
                        if (state.pending) {
                            EntryNotice("本机有待上传的修改。")
                            TextButton({ model.upload(origin, username) }, enabled = enabled && state.role == "manager" && !state.hasReview) { Text("重试上传") }
                        }
                        TextButton({ selectedPage = EntryPage.Login }, enabled = enabled) {
                            AuthGlyph(AppGlyph.User, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (state.role == null) "登录平台账号" else "重新登录或切换账号")
                        }
                    }
                    EntryPage.Register -> {
                        val ready = state.registrationMaterialId != null && state.recovery.isNotEmpty()
                        if (!ready) EntryIdentityFields(address, { address = it }, user, { user = it }, enabled, validAddress, validAccount)
                        RegistrationControls(state, kitTarget != null, identityReady, chooseRecoveryTarget,
                            prepare = { secret -> rememberIdentity(); model.prepare(service, account, secret, kitTarget) },
                            register = { secret, invite, saved -> model.register(service, account, secret, invite, saved) })
                    }
                }
            }
            if (!registration) {
                AuthSection("账号选项") {
                    AuthMenuRow("用账号恢复码恢复", AppGlyph.Recovery, { openRecovery(service, account) },
                        detail = if (identityReady) null else "先填写服务地址和平台账号", enabled = enabled && identityReady)
                    AuthMenuRow("账号与设备", AppGlyph.Settings, openSettings, enabled = enabled)
                    if (state.role == "manager") AuthMenuRow("冲突与历史", AppGlyph.History, openHistory, enabled = enabled)
                }
                if (state.role != null) EntrySessionMenu(enabled, { model.refresh(origin, username) }, { model.logout(origin, username) })
            }
        }
    }
}

@Composable
private fun EntryHeading(title: String, detail: String, glyph: AppGlyph) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.primaryContainer, contentColor = colors.onPrimaryContainer, shape = MaterialTheme.shapes.extraLarge) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(detail, style = MaterialTheme.typography.bodyMedium)
            }
            Surface(shape = MaterialTheme.shapes.large, color = colors.surface.copy(alpha = .65f)) {
                Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                    AuthGlyph(glyph, Modifier.size(28.dp), tint = colors.primary)
                }
            }
        }
    }
}

@Composable
private fun EntryAccount(user: String, service: String, role: String?, revision: Long?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AuthGlyph(AppGlyph.User, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Column {
            Text("${user} · ${service.removePrefix("https://")}", style = MaterialTheme.typography.titleMedium)
            val permission = when (role) { "manager" -> "管理设备"; "reader" -> "只读设备（可由管理设备授权）"; else -> "本机离线副本" }
            Text(if (revision == null) permission else "$permission · 本机版本 $revision",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EntryNotice(message: String) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(message, Modifier.padding(14.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun EntryIdentityFields(address: String, setAddress: (String) -> Unit, user: String, setUser: (String) -> Unit,
                                enabled: Boolean, validAddress: Boolean, validAccount: Boolean) {
    val badAddress = address.isNotBlank() && !validAddress
    val badAccount = user.isNotBlank() && !validAccount
    OutlinedTextField(address, setAddress, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
        shape = MaterialTheme.shapes.medium, label = { Text("服务地址") },
        placeholder = { Text("https://authbox.example.com") },
        isError = badAddress, supportingText = if (badAddress) {{ Text("输入 HTTPS 域名，例如 https://authbox.example.com") }} else null,
        leadingIcon = { AuthGlyph(AppGlyph.Cloud) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next))
    OutlinedTextField(user, setUser, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
        shape = MaterialTheme.shapes.medium, label = { Text("平台账号") }, leadingIcon = { AuthGlyph(AppGlyph.User) },
        isError = badAccount, supportingText = if (badAccount) {{ Text("使用 3–32 位小写字母、数字或下划线，以字母开头") }} else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next))
}

@Composable
private fun LoginControls(model: AuthBoxViewModel, state: ScreenState, google: GoogleUiState, service: String, user: String,
                          identityReady: Boolean, knownDevice: Boolean, openGoogle: (Uri) -> Boolean, onIdentity: () -> Unit, onSignedIn: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var existing by remember(service, user, knownDevice) { mutableStateOf(knownDevice) }
    var googleEnabled by remember(service) { mutableStateOf(false) }
    CloseOnBackground { password = "" }
    LaunchedEffect(service) {
        if (service.startsWith("https://")) { delay(350); googleEnabled = model.googleEnabled(service) }
    }
    if (google.loginPending) {
        Button({ model.checkGoogle(service, user, false, onSignedIn) }, Modifier.fillMaxWidth(), enabled = !state.busy) { Text("检查 Google 授权结果") }
        TextButton(model::cancelGoogle, enabled = !state.busy) { Text("取消 Google 登录") }
        return
    }
    EntrySecret(password, { password = it }, "登录密码", !state.busy)
    AuthCheckRow(existing, { existing = it }, "使用本机已有设备身份重新登录", enabled = !state.busy)
    Button({
        val secret = password
        password = ""
        onIdentity()
        model.login(service, user, secret, existing, onSignedIn)
    }, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = !state.busy && identityReady && password.isNotEmpty()) { Text("登录") }
    if (googleEnabled) OutlinedButton({
        onIdentity()
        model.startGoogle(service, user, existing, launch = openGoogle)
    }, Modifier.fillMaxWidth(), enabled = !state.busy && identityReady) { Text("使用 Google 登录") }
}

@Composable
private fun UnlockControls(state: ScreenState, identityReady: Boolean, quickUnlock: () -> Unit,
                           unlock: (String, String) -> Unit, download: (String, String) -> Unit) {
    var recovery by remember { mutableStateOf(false) }
    var secret by remember { mutableStateOf("") }
    CloseOnBackground { secret = "" }
    val cached = state.revision != null || state.role == null
    val allowDownload = state.role != null && !state.pending && !state.hasReview
    val enabled = !state.busy && identityReady && secret.isNotEmpty()
    fun submit(action: (String, String) -> Unit) {
        val input = secret
        secret = ""
        action(input, if (recovery) "recovery" else "password")
    }
    EntrySecret(secret, { secret = it }, if (recovery) "保险库恢复密钥 ABR1" else "保险库密码（可离线解锁）", !state.busy)
    Button({ submit(if (cached) unlock else download) }, Modifier.fillMaxWidth().heightIn(min = 50.dp),
        enabled = enabled && (cached || allowDownload)) { Text(if (cached) "离线解锁" else "下载并解锁") }
    if (state.quickEnabled) OutlinedButton(quickUnlock, Modifier.fillMaxWidth(), enabled = !state.busy) { Text("系统解锁本机保险库") }
    if (cached && state.role != null) OutlinedButton({ submit(download) }, Modifier.fillMaxWidth(),
        enabled = enabled && allowDownload) { Text("下载并解锁") }
    TextButton({ recovery = !recovery; secret = "" }, enabled = !state.busy) {
        AuthGlyph(AppGlyph.Key, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (recovery) "改用保险库密码" else "使用保险库恢复密钥 ABR1")
    }
}

@Composable
private fun RegistrationControls(state: ScreenState, hasTarget: Boolean, identityReady: Boolean, chooseTarget: () -> Unit,
                                prepare: (String) -> Unit, register: (String, String, Boolean) -> Unit) {
    val ready = state.registrationMaterialId != null && state.recovery.isNotEmpty()
    var password by remember(ready) { mutableStateOf("") }
    var repeat by remember(ready) { mutableStateOf("") }
    var invite by remember(ready) { mutableStateOf("") }
    var saved by remember(state.registrationMaterialId) { mutableStateOf(false) }
    var revealKit by remember(state.registrationMaterialId) { mutableStateOf(false) }
    CloseOnBackground { password = ""; repeat = ""; invite = ""; saved = false; revealKit = false }
    if (!ready) {
        Text("恢复材料包是明文文件，请保存到手机以外的安全位置。恢复保险库还需要另存加密备份。", style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(chooseTarget, Modifier.fillMaxWidth(), enabled = !state.busy) {
            AuthGlyph(if (hasTarget) AppGlyph.Check else AppGlyph.Folder, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (hasTarget) "已选择保存位置 · 更改" else "选择恢复材料包保存位置")
        }
        EntrySecret(password, { password = it }, "保险库密码（可离线解锁）", !state.busy, byteRange = 8..1024)
        EntrySecret(repeat, { repeat = it }, "再次输入保险库密码", !state.busy, mismatch = repeat.isNotEmpty() && repeat != password)
        Button({
            val input = password
            password = ""; repeat = ""
            prepare(input)
        }, Modifier.fillMaxWidth(), enabled = !state.busy && hasTarget && identityReady &&
            password.toByteArray(Charsets.UTF_8).size in 8..1024 && password == repeat) { Text("生成保险库与恢复材料") }
    } else {
        AuthCheckRow(saved, { saved = it }, "已离线保存当前全部恢复材料", Modifier.testTag("registration-saved"), enabled = !state.busy)
        TextButton({ revealKit = !revealKit }) { Text(if (revealKit) "收起恢复材料" else "核对恢复材料") }
        if (revealKit) AuthSection("恢复材料") {
            state.recovery.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        EntrySecret(password, { password = it }, "登录密码", !state.busy, byteRange = 8..256)
        EntrySecret(repeat, { repeat = it }, "再次输入登录密码", !state.busy, mismatch = repeat.isNotEmpty() && repeat != password)
        EntrySecret(invite, { invite = it }, "注册邀请码", !state.busy)
        Button({
            val input = password; val code = invite
            password = ""; repeat = ""; invite = ""
            register(input, code, saved)
        }, Modifier.fillMaxWidth(), enabled = !state.busy && saved && password.toByteArray(Charsets.UTF_8).size in 8..256 &&
            password == repeat && invite.isNotBlank()) { Text("确认注册") }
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
            mismatch -> {{ Text("两次输入的密码不同") }}
            byteRange != null -> {{ Text("密码长度为 ${byteRange.first}–${byteRange.last} 字节") }}
            else -> null
        },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done))
}

@Composable
private fun EntrySessionMenu(enabled: Boolean, refresh: () -> Unit, logout: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton({ expanded = true }, enabled = enabled) { Text("登录会话") }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text("刷新登录") }, onClick = { expanded = false; refresh() })
            DropdownMenuItem(text = { Text("退出登录") }, onClick = { expanded = false; logout() })
        }
    }
}
