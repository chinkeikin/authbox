package com.authbox.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

private enum class ReviewPage(val title: String) { Compare("版本比较"), History("云端历史"), Copies("本机副本") }

private fun reviewTime(millis: Long): String = java.text.DateFormat
    .getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
    .format(java.util.Date(millis))

@Composable private fun DifferenceCard(difference: ReviewDifference, history: Boolean) {
    val type = when (difference.type) { "account" -> "账号"; "group" -> "分组"; "tag" -> "标签"; "settings" -> "设置"; else -> difference.type }
    AuthSection(type) {
        Text(difference.changed, style = MaterialTheme.typography.titleMedium)
        Text(difference.id, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
        Text(if (history) "历史内容" else "本地内容", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        SecurityBody(difference.source ?: "不存在")
        Text("云端内容", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        SecurityBody(difference.remote ?: "不存在")
    }
}

@Composable internal fun SyncReviewScreen(state: ScreenState, fileMessage: String, back: () -> Unit, history: (Long?) -> Unit,
    prepare: (String, String, Long?, String?, String) -> Unit, confirm: (String, Boolean, Boolean) -> Unit,
    cancel: () -> Unit, upload: () -> Unit, export: (String) -> Unit, delete: (String, Boolean) -> Unit) {
    var preparing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Long?>(null) }
    var choice by remember { mutableStateOf<Boolean?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    val enabled = state.role == "manager" && state.unlocked && !state.busy
    var page by remember { mutableStateOf(ReviewPage.Compare) }
    LaunchedEffect(state.review?.id) { if (state.review != null) page = ReviewPage.Compare }
    BackHandler { if (!state.busy) back() }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
            AuthPageHeader("冲突与历史", "返回账号") { if (!state.busy) back() }
        }
        TabRow(selectedTabIndex = page.ordinal, modifier = Modifier.widthIn(max = 680.dp)) {
            ReviewPage.entries.forEach { target ->
                Tab(selected = page == target, onClick = { page = target }, text = { Text(target.title) })
            }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        key(page) {
            LazyColumn(Modifier.weight(1f).widthIn(max = 680.dp).fillMaxWidth().testTag("sync-review"),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (!state.unlocked) item { SecurityStatus("比较内容已锁定。返回账号并离线解锁后可重新读取，本机仍保留加密副本。") }
                if (state.message.isNotBlank() && state.message != "请配置服务地址并登录") item { SecurityStatus(state.message) }
                if (fileMessage.contains("导出")) item { SecurityStatus(fileMessage) }
                when (page) {
                    ReviewPage.Compare -> {
                        item {
                            AuthSection("同步状态") {
                                Text(state.revision?.let { "已确认云端版本 $it" } ?: "尚未下载云端版本", style = MaterialTheme.typography.titleLarge)
                                SecurityBody(when {
                                    state.hasReview -> "已有待处理的比较，确认或取消后可继续修改和同步。"
                                    state.conflict -> "本地和云端都有修改。比较两份内容后，选择要保留的版本。"
                                    state.pending -> "本地有待同步的修改，可先比较再提交。"
                                    else -> "当前没有待处理的修改。"
                                })
                                if (state.pending) OutlinedButton({ selected = null; preparing = true }, enabled = enabled) { Text("比较本地与云端") }
                                if (state.hasReview) TextButton(cancel, enabled = enabled) { Text("取消比较并保留双方副本") }
                                if (state.pending && !state.hasReview) Button(upload, enabled = enabled) { Text("提交已确认内容") }
                            }
                        }
                        state.review?.let { view ->
                            item {
                                AuthSection(if (view.kind == "history") "历史恢复预览" else "冲突双方预览") {
                                    Text("${view.differences.size} 条差异", style = MaterialTheme.typography.titleLarge)
                                    Text("${if (view.kind == "history") "历史" else "本地"} v${view.sourceRevision} · ${view.sourceCount} 项　/　云端 v${view.remoteRevision} · ${view.remoteCount} 项",
                                        style = MaterialTheme.typography.bodyMedium)
                                    SecurityBody("按整份保险库选择。确认前会检查云端版本，并将比较所用的内容加密保存在本机。")
                                    SecurityBody(if (view.wrapsChanged) "两份内容的密钥封装不同。恢复后沿用最新云端密码和紧急恢复码，本地尚未同步的封装变更需重新设置。"
                                        else "恢复后沿用最新云端密码和紧急恢复码。")
                                    Button({ choice = true }, enabled = enabled) { Text(if (view.kind == "history") "恢复为新版本" else "保留本地业务内容") }
                                    if (view.kind == "conflict") OutlinedButton({ choice = false }, enabled = enabled) { Text("采用最新云端") }
                                    SecurityBody("保留本地或恢复历史后，点「提交已确认内容」才会更新云端。采用云端会立即结束本地待上传请求。")
                                }
                            }
                            items(view.differences, key = { "diff-${it.id}" }) { DifferenceCard(it, view.kind == "history") }
                        }
                    }
                    ReviewPage.History -> {
                        item {
                            AuthSection("历史版本") {
                                SecurityBody("可将某次保存的内容恢复为一个新版本。先读取列表，再选择要预览的版本。")
                                OutlinedButton({ history(null) }, enabled = enabled) { Text("读取云端历史") }
                            }
                        }
                        state.history?.let { historyPage ->
                            items(historyPage.entries, key = { "history-${it.revision}" }) { entry ->
                                AuthSection("版本 ${entry.revision}") {
                                    SecurityBody("${reviewTime(entry.createdAt)} · ${android.text.format.Formatter.formatShortFileSize(context, entry.bytes)}")
                                    if (entry.revision == historyPage.revision) Text("当前云端版本", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                    else OutlinedButton({ selected = entry.revision; preparing = true }, enabled = enabled && !state.pending && entry.revision < historyPage.revision) { Text("预览历史 ${entry.revision}") }
                                }
                            }
                            historyPage.nextBefore?.let { before -> item { TextButton({ history(before) }, enabled = enabled) { Text("读取更早历史") } } }
                        }
                    }
                    ReviewPage.Copies -> {
                        item {
                            AuthSection("本机加密副本") {
                                Text(if (state.savedVersions.isEmpty()) "尚无保留副本" else "已保留 ${state.savedVersions.size} 份", style = MaterialTheme.typography.titleLarge)
                                SecurityBody("最多保存 16 份，共 16 MiB。空间满时暂停保存。导出后，可在「备份与保险库」用原副本的密码或紧急恢复码打开。")
                            }
                        }
                        items(state.savedVersions, key = { "saved-${it.id}" }) { item ->
                            AuthSection("版本 ${item.revision}") {
                                Text(item.reason, style = MaterialTheme.typography.titleMedium)
                                SecurityBody(runCatching { reviewTime(java.time.Instant.parse(item.createdAt).toEpochMilli()) }.getOrDefault(item.createdAt))
                                OutlinedButton({ export(item.id) }, enabled = enabled) { Text("导出保留副本 ${item.revision}") }
                                TextButton({ deleting = item.id }, enabled = enabled,
                                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("删除保留副本 ${item.revision}") }
                            }
                        }
                    }
                }
            }
        }
    }
    if (preparing) ReviewSecretDialog(selected, { preparing = false }) { secret, purpose, old, oldPurpose ->
        preparing = false; prepare(secret, purpose, selected, old, oldPurpose)
    }
    choice?.let { keep ->
        val view = state.review
        if (view != null) ReviewConfirmDialog("确认整份内容取舍", "${if (keep) "将选中的${if (view.kind == "history") "历史" else "本地"}业务内容作为新的待同步版本" else "采用当前云端内容并结束本地待上传请求"}。未选内容仍在本机加密保留；这会影响整份账号、分组、标签和回收站。", { choice = null }) {
            choice = null; confirm(view.id, keep, true)
        }
    }
    deleting?.let { id -> ReviewConfirmDialog("删除本机保留副本", "请先导出并另存这份加密副本，确认删除后本机不再保留它。", { deleting = null }) {
        deleting = null; delete(id, true)
    } }
}

@Composable private fun ReviewConfirmDialog(title: String, message: String, close: () -> Unit, confirm: () -> Unit) {
    var checked by remember { mutableStateOf(false) }
    CloseOnBackground { checked = false; close() }
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column { Text(message); AuthCheckRow(checked, { checked = it }, "已核对并确认", Modifier.testTag("review-confirm")) }
    }, confirmButton = { TextButton(confirm, enabled = checked) { Text("确认执行") } }, dismissButton = { TextButton(close) { Text("取消") } })
}

@Composable private fun ReviewSecretDialog(revision: Long?, close: () -> Unit, confirm: (String, String, String?, String) -> Unit) {
    var secret by remember { mutableStateOf("") }; var recovery by remember { mutableStateOf(false) }
    var old by remember { mutableStateOf("") }; var oldRecovery by remember { mutableStateOf(false) }
    CloseOnBackground { secret = ""; old = ""; close() }
    AlertDialog(onDismissRequest = close, title = { Text(if (revision == null) "读取冲突双方" else "读取历史 $revision") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("输入最新云端保险库的密码或紧急恢复码，本机候选已由当前解锁认证。")
            AuthCheckRow(recovery, { recovery = it; secret = "" }, "云端使用紧急恢复码")
            ReviewSecret(secret, { secret = it }, "最新云端密码或紧急恢复码")
            if (revision != null) {
                Text("同一主密钥的历史可直接认证；如果历史使用旧主密钥，补充旧密码或紧急恢复码。留空时认证失败会保留当前内容。")
                AuthCheckRow(oldRecovery, { oldRecovery = it; old = "" }, "旧历史使用紧急恢复码")
                ReviewSecret(old, { old = it }, "旧历史凭据（可选）")
            }
        }
    }, confirmButton = { TextButton({ val value = secret; val previous = old; secret = ""; old = ""; confirm(value, if (recovery) "recovery" else "password", previous.takeIf { it.isNotEmpty() }, if (oldRecovery) "recovery" else "password") },
        enabled = secret.isNotEmpty()) { Text("解密并比较") } }, dismissButton = { TextButton(close) { Text("取消") } })
}

@Composable private fun ReviewSecret(value: String, change: (String) -> Unit, label: String) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}
