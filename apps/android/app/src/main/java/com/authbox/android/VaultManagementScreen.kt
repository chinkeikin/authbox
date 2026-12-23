package com.authbox.android

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONObject

internal enum class ImportPanel { Methods, Preview }

@Composable internal fun VaultManagementScreen(state: ScreenState, onLock: () -> Unit, onSync: () -> Unit,
    edit: ((MutableList<VaultEntity>) -> Unit) -> Unit, onSettings: (() -> Unit)? = null, settingsLabel: String = "账号与设备",
    onReview: (() -> Unit)? = null, onInteraction: ((Boolean) -> Unit)? = null,
    importContent: (@Composable (ImportPanel?, () -> Unit, () -> Unit) -> Unit)? = null) {
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var group by remember { mutableStateOf<String?>(null) }
    var tag by remember { mutableStateOf<String?>(null) }
    var favorites by remember { mutableStateOf(false) }
    var trash by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var accountEditor by remember { mutableStateOf<VaultEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    var categories by remember { mutableStateOf(false) }
    var bulk by remember { mutableStateOf(false) }
    var trashTargets by remember { mutableStateOf(emptySet<String>()) }
    val confirmTrash = trashTargets.isNotEmpty()
    var purgeTargets by remember { mutableStateOf(emptySet<String>()) }
    var menu by remember { mutableStateOf(false) }
    var syncStatus by remember { mutableStateOf(false) }
    var importPanel by remember { mutableStateOf<ImportPanel?>(null) }
    val interacting = adding || accountEditor != null || categories || bulk || confirmTrash || purgeTargets.isNotEmpty() || selecting || importPanel != null
    LaunchedEffect(state.importPreview.received, state.importPreview.complete) {
        if (importContent != null && state.importPreview.complete && state.importPreview.rows.isNotEmpty() && importPanel == null) {
            onInteraction?.invoke(true); importPanel = ImportPanel.Preview
        }
    }
    DisposableEffect(interacting) {
        onInteraction?.invoke(interacting)
        onDispose { onInteraction?.invoke(false) }
    }
    val groups = remember(state.entities) {
        state.entities.filter { it.type == "group" }.sortedWith(compareBy({ it.payload.getLong("order") }, { it.id }))
    }
    val tags = remember(state.entities) { state.entities.filter { it.type == "tag" }.sortedBy { it.payload.getString("name") } }
    val groupNames = remember(groups) { groups.associate { it.id to it.payload.getString("name") } }
    val groupOrder = remember(groups) { groups.mapIndexed { index, entry -> entry.id to index }.toMap() }
    val tagNames = remember(tags) { tags.associate { it.id to it.payload.getString("name") } }
    val storedAccounts = remember(state.entities) { state.entities.filter { it.type == "account" } }
    val accounts = remember(storedAccounts, groupNames, groupOrder, tagNames, query, group, tag, favorites, trash) {
        storedAccounts.filter { entry ->
            val p = entry.payload
            val tagIds = VaultEditor.tags(p)
            val search = listOf(p.getString("issuer"), p.getString("name"), p.getString("account"), p.getString("notes"),
                groupNames[p.optString("groupId")] ?: "未分组", tagIds.mapNotNull { tagNames[it] }.joinToString(" ")).joinToString(" ")
            (p.isNull("deletedAt") != trash) && (!favorites || p.getBoolean("favorite")) &&
                (group == null || (group == "" && p.isNull("groupId")) || p.optString("groupId") == group) &&
                (tag == null || tag in tagIds) && search.contains(query.trim(), true)
        }.sortedWith(compareBy({ groupOrder[it.payload.optString("groupId")] ?: -1 }, { it.payload.getLong("order") }, { it.id }))
    }
    val rows = remember(state.rows) { state.rows.associateBy { it.id } }
    val time = produceState(System.currentTimeMillis() / 1000L) {
        while (true) {
            delay(1000L - System.currentTimeMillis() % 1000L)
            value = System.currentTimeMillis() / 1000L
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(query, group, tag, favorites, trash) { listState.scrollToItem(0) }
    val canManage = state.role == "manager" || state.role == "offline"
    val editable = canManage && state.canEdit && !state.busy
    val showAdd = canManage && !selecting && !trash
    val countRowVisible by remember(listState) { derivedStateOf {
        listState.layoutInfo.visibleItemsInfo.any { it.key == "count" }
    } }
    val openAdd: () -> Unit = {
        onInteraction?.invoke(true)
        if (importContent == null) adding = true else importPanel = ImportPanel.Methods
    }
    val clearSelection = { selecting = false; selected = emptySet<String>() }
    val switchTrash = {
        trash = !trash
        group = null; tag = null; query = ""; searching = false; favorites = false
        clearSelection()
    }
    LaunchedEffect(groups, tags) {
        if (!group.isNullOrEmpty() && group !in groupNames) group = null
        if (tag != null && tag !in tagNames) tag = null
    }
    LaunchedEffect(accounts) { selected = selected.intersect(accounts.map { it.id }.toSet()) }
    BackHandler(enabled = selecting || trash) { if (selecting) clearSelection() else switchTrash() }
    val compact = LocalConfiguration.current.screenHeightDp < 430
    val narrowHeader = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 250f
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (!narrowHeader) AuthBrand(size = 40.dp)
                val attention = state.role != "offline" && (state.autoSync.needsAttention || state.hasReview || state.conflict)
                val statusModifier = if (attention) Modifier.clickable(role = Role.Button, onClickLabel = "查看同步状态") {
                    if ((state.hasReview || state.conflict) && onReview != null) onReview() else syncStatus = true
                } else Modifier
                Column(Modifier.weight(1f).then(statusModifier).padding(horizontal = 10.dp)) {
                    Text(if (trash) "回收站" else "验证码", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(when {
                        attention -> "同步待处理"
                        state.role == "offline" -> "本机离线副本"
                        state.role == "reader" -> "只读保险库"
                        else -> "我的保险库"
                    }, style = MaterialTheme.typography.labelMedium, color = if (attention) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton({ searching = !searching; if (!searching) query = "" }) { AuthGlyph(AppGlyph.Search, description = if (searching) "关闭搜索" else "搜索") }
                if (onSettings != null) IconButton(onSettings) { AuthGlyph(AppGlyph.Settings, description = settingsLabel) }
                Box {
                    IconButton({ menu = true }) { AuthGlyph(AppGlyph.More, description = "保险库菜单") }
                    DropdownMenu(menu, { menu = false }) {
                        if (showAdd && !countRowVisible) DropdownMenuItem(text = { Text("添加账号") }, leadingIcon = { AuthGlyph(AppGlyph.Add) },
                            enabled = editable, onClick = { menu = false; openAdd() })
                        if (canManage) {
                            DropdownMenuItem(text = { Text("分组与标签") }, leadingIcon = { AuthGlyph(AppGlyph.Folder) },
                                enabled = editable, onClick = { menu = false; onInteraction?.invoke(true); categories = true })
                            DropdownMenuItem(text = { Text("批量选择") }, leadingIcon = { AuthGlyph(AppGlyph.Check) },
                                enabled = editable && accounts.isNotEmpty(), onClick = { menu = false; onInteraction?.invoke(true); selecting = true })
                        }
                        DropdownMenuItem(text = { Text(if (trash) "返回验证码" else "回收站") }, leadingIcon = { AuthGlyph(AppGlyph.History) },
                            onClick = { menu = false; switchTrash() })
                        if (state.role != "offline") DropdownMenuItem(text = { Text("同步状态") }, leadingIcon = { AuthGlyph(AppGlyph.Sync) },
                            onClick = { menu = false; syncStatus = true })
                        if (onReview != null && state.role == "manager") DropdownMenuItem(text = { Text("冲突与历史") },
                            leadingIcon = { AuthGlyph(AppGlyph.History) }, enabled = !state.busy, onClick = { menu = false; onReview() })
                        DropdownMenuItem(text = { Text("锁定") }, leadingIcon = { AuthGlyph(AppGlyph.Lock) }, onClick = { menu = false; onLock() })
                    }
                }
            }
            val filters: @Composable () -> Unit = {
                VaultFilters(searching, query, { query = it }, group, groupNames, { group = it }, tag, tagNames, { tag = it }, favorites, { favorites = !favorites })
            }
            if (!compact) filters()
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(Modifier.fillMaxSize().testTag("accounts"), state = listState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (compact) item(key = "filters") { filters() }
                    if (state.pending || state.hasReview || state.conflict) item(key = "sync") {
                        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                                Text(if (state.conflict || state.hasReview) "有同步冲突待处理" else "修改已加密保存在本机，等待同步",
                                    style = MaterialTheme.typography.bodyMedium)
                                if (onReview != null && (state.conflict || state.hasReview))
                                    TextButton(onReview, enabled = !state.busy) { Text("查看差异") }
                                else if (state.role == "manager") TextButton(onSync, enabled = !state.busy) { Text("同步修改") }
                            }
                        }
                    }
                    if (state.autoSync.needsAttention && !state.hasReview && !state.conflict) item(key = "attention") {
                        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AuthGlyph(AppGlyph.Sync, Modifier.size(18.dp))
                                Text(state.autoSync.message, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (!state.busy && state.message.isNotBlank() && state.message != "操作完成") item(key = "message") {
                        Text(state.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (importContent != null && state.importPreview.rows.isNotEmpty()) item(key = "import") {
                        ImportSummary(state.importPreview) { onInteraction?.invoke(true); importPanel = ImportPanel.Preview }
                    }
                    item(key = "count") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (selecting) "已选择 " + selected.size + " 个" else accounts.size.toString() + " 个账号",
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            if (selecting) {
                                TextButton(clearSelection) { Text("取消选择") }
                                FilledTonalButton({ bulk = true }, enabled = editable && selected.isNotEmpty()) { Text("批量管理") }
                            } else if (trash) {
                                val trashed = storedAccounts.filter { !it.payload.isNull("deletedAt") }.map { it.id }.toSet()
                                if (canManage && trashed.isNotEmpty()) TextButton({ onInteraction?.invoke(true); purgeTargets = trashed }, enabled = editable,
                                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("清空回收站") }
                                TextButton({ switchTrash() }) { Text("返回验证码") }
                            }
                            else if (showAdd) Button(openAdd, modifier = Modifier.testTag("add-account"), enabled = editable, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                                AuthGlyph(AppGlyph.Add, Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("添加账号")
                            }
                        }
                    }
                    if (accounts.isEmpty()) item(key = "empty") {
                        val filtered = query.isNotBlank() || favorites || group != null || tag != null
                        Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                AuthGlyph(if (filtered) AppGlyph.Search else AppGlyph.Vault, Modifier.padding(15.dp).size(28.dp))
                            }
                            Text(if (filtered) "没有匹配的账号" else if (trash) "回收站为空" else "还没有验证码", style = MaterialTheme.typography.titleMedium)
                            if (filtered) TextButton({ query = ""; group = null; tag = null; favorites = false }) { Text("清除筛选") }
                        }
                    }
                    items(accounts, key = { it.id }) { entry ->
                        val p = entry.payload
                        VaultCodeCard(entry, rows[entry.id], time, groupNames[p.optString("groupId")] ?: "未分组",
                            VaultEditor.tags(p).mapNotNull { tagNames[it] }, trash, canManage, editable, selecting, entry.id in selected,
                            onSelect = { selected = if (entry.id in selected) selected - entry.id else selected + entry.id },
                            onEdit = { onInteraction?.invoke(true); accountEditor = entry },
                            onFavorite = { edit { VaultEditor.bulk(it, setOf(entry.id), favorite = !p.getBoolean("favorite")) } },
                            onMove = { offset -> edit { VaultEditor.move(it, entry.id, offset) } },
                            onTrash = { onInteraction?.invoke(true); trashTargets = setOf(entry.id) },
                            onRestore = { edit { VaultEditor.bulk(it, setOf(entry.id), trash = false) } },
                            onPurge = { onInteraction?.invoke(true); purgeTargets = setOf(entry.id) })
                    }
                }

            }
        }
    }
    if (canManage) importContent?.invoke(importPanel, { importPanel = null }, { importPanel = null; onInteraction?.invoke(true); adding = true })
    if (syncStatus) AlertDialog(onDismissRequest = { syncStatus = false }, title = { Text("同步状态") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("云端版本 " + (state.revision?.toString() ?: "—"))
            Text(state.autoSync.message)
        } }, confirmButton = { TextButton({ syncStatus = false }) { Text("完成") } })
    if (adding || accountEditor != null) AccountDialog(accountEditor, groups, tags, onDismiss = { adding = false; accountEditor = null }) { id, payload, confirmed ->
        edit { VaultEditor.saveAccount(it, id, payload, confirmed) }; adding = false; accountEditor = null
    }
    if (categories) CategoryDialog(groups, tags, edit) { categories = false }
    if (bulk) BulkDialog(groups, tags, trash, { bulk = false }, { groupId, move, tagsToSet, favorite, remove ->
        if (remove) { bulk = false; trashTargets = selected }
        else { val targets = selected; val restore = trash; edit { VaultEditor.bulk(it, targets, groupId, move, tagsToSet, favorite, if (restore) false else null) }; bulk = false; clearSelection() }
    })
    if (purgeTargets.isNotEmpty()) AlertDialog(onDismissRequest = { purgeTargets = emptySet() }, title = { Text("永久删除？") },
        text = { Text("将永久删除回收站中的 ${purgeTargets.size} 个账号，无法从回收站恢复。请确认对应网站已不再使用这些验证码，或已另有登录方式。") },
        confirmButton = { TextButton({ val targets = purgeTargets; edit { VaultEditor.purge(it, targets) }; purgeTargets = emptySet() }, enabled = editable,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("确认永久删除") } },
        dismissButton = { TextButton({ purgeTargets = emptySet() }) { Text("取消") } })
    if (confirmTrash) AlertDialog(onDismissRequest = { trashTargets = emptySet() }, title = { Text("移入回收站？") },
        text = { Text("已选 ${trashTargets.size} 个账号，可从回收站恢复。") },
        confirmButton = { TextButton({ val targets = trashTargets; edit { VaultEditor.bulk(it, targets, trash = true) }; clearSelection(); trashTargets = emptySet() }, enabled = editable) { Text("确认移入") } },
        dismissButton = { TextButton({ trashTargets = emptySet() }) { Text("取消") } })
}

@Composable private fun VaultFilters(searching: Boolean, query: String, onQuery: (String) -> Unit,
    group: String?, groups: Map<String, String>, onGroup: (String?) -> Unit,
    tag: String?, tags: Map<String, String>, onTag: (String?) -> Unit, favorites: Boolean, onFavorites: () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    var tagMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val focus = remember { FocusRequester() }
        if (searching) LaunchedEffect(Unit) { focus.requestFocus() }
        if (searching) OutlinedTextField(query, onQuery, modifier = Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
            label = { Text("搜索账号或分组") }, leadingIcon = { AuthGlyph(AppGlyph.Search) },
            trailingIcon = if (query.isEmpty()) null else {
                { IconButton({ onQuery("") }) { AuthGlyph(AppGlyph.Close, description = "清除搜索") } }
            }, shape = MaterialTheme.shapes.large,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (tags.isNotEmpty()) Box {
                IconToggleButton(checked = tag != null, onCheckedChange = { tagMenu = true }) {
                    AuthGlyph(AppGlyph.Tag, description = if (tag == null) "按标签筛选" else "当前标签 " + tags[tag].orEmpty())
                }
                DropdownMenu(tagMenu, { tagMenu = false }) {
                    DropdownMenuItem(text = { Text("全部标签") }, onClick = { onTag(null); tagMenu = false })
                    tags.forEach { (id, label) ->
                        DropdownMenuItem(text = { Text(label) }, trailingIcon = if (tag == id) { { AuthGlyph(AppGlyph.Check) } } else null,
                            onClick = { onTag(id); tagMenu = false })
                    }
                }
            }
            androidx.compose.foundation.lazy.LazyRow(Modifier.weight(1f).testTag("group-filters"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { FilterChip(group == null, { onGroup(null) }, label = { Text("全部分组") }) }
                item { FilterChip(favorites, onFavorites, label = { Text("收藏") }, leadingIcon = { AuthGlyph(AppGlyph.Star, Modifier.size(16.dp)) }) }
                items(groups.keys.toList(), key = { it }) { id ->
                    FilterChip(group == id, { onGroup(if (group == id) null else id) }, label = { Text(groups.getValue(id), maxLines = 1,
                        modifier = Modifier.widthIn(max = 180.dp), overflow = TextOverflow.Ellipsis) })
                }
                item { FilterChip(group == "", { onGroup(if (group == "") null else "") }, label = { Text("未分组") }) }
            }
        }
        tags[tag]?.let { label -> InputChip(true, { onTag(null) }, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { AuthGlyph(AppGlyph.Close, Modifier.size(16.dp), description = "清除标签筛选") }) }
    }
}

@Composable private fun VaultCodeCard(entry: VaultEntity, row: AccountRow?, clock: State<Long>, group: String, tags: List<String>, trash: Boolean,
    canManage: Boolean, editable: Boolean, selecting: Boolean, selected: Boolean, onSelect: () -> Unit, onEdit: () -> Unit,
    onFavorite: () -> Unit, onMove: (Int) -> Unit, onTrash: () -> Unit, onRestore: () -> Unit, onPurge: () -> Unit) {
    val p = entry.payload
    val context = LocalContext.current
    val name = p.getString("name").ifBlank { p.getString("issuer") }.ifBlank { p.getString("account") }
    val account = p.getString("account")
    val issuer = p.getString("issuer").ifBlank { name }
    val favorite = p.getBoolean("favorite")
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().testTag("account-" + entry.id), shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerLowest, border = if (selected) BorderStroke(1.5.dp, colors.primary) else null) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            val avatarWidth = if (selecting && canManage) 48.dp else 42.dp
            val menuWidth = if (canManage && !selecting && !trash) 58.dp else 0.dp
            val favoriteWidth = if (favorite) 26.dp else 0.dp
            val titleWidth = maxWidth - avatarWidth - 10.dp - menuWidth - favoriteWidth
            val separateAccount = titleWidth < 140.dp * LocalDensity.current.fontScale
            val headerName = if (separateAccount && name == account) p.getString("issuer").takeUnless { it == account }.orEmpty() else name
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (selecting && canManage) Checkbox(selected, { onSelect() }, enabled = editable)
                    else {
                        val (background, foreground) = when (Math.floorMod(issuer.hashCode(), 3)) {
                            0 -> colors.primaryContainer to colors.onPrimaryContainer
                            1 -> colors.secondaryContainer to colors.onSecondaryContainer
                            else -> colors.tertiaryContainer to colors.onTertiaryContainer
                        }
                        Surface(shape = CircleShape, color = background, contentColor = foreground) {
                            Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                                Text(issuer.takeIf { it.isNotEmpty() }?.let { String(Character.toChars(it.codePointAt(0))).uppercase() }.orEmpty(),
                                    Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        if (headerName.isNotBlank()) Text(headerName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (!separateAccount && account.isNotBlank() && name != account) Text(account, style = MaterialTheme.typography.bodySmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                    }
                    if (favorite) AuthGlyph(AppGlyph.Star, Modifier.size(16.dp), tint = colors.primary, description = "已收藏")
                    if (canManage && !selecting && !trash) Box {
                        IconButton({ menu = true }, enabled = editable) { AuthGlyph(AppGlyph.More, description = "账号操作") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("编辑") }, leadingIcon = { AuthGlyph(AppGlyph.Edit) }, onClick = { menu = false; onEdit() })
                            DropdownMenuItem(text = { Text(if (favorite) "取消收藏" else "收藏") }, leadingIcon = { AuthGlyph(AppGlyph.Star) },
                                onClick = { menu = false; onFavorite() })
                            DropdownMenuItem(text = { Text("上移") }, onClick = { menu = false; onMove(-1) })
                            DropdownMenuItem(text = { Text("下移") }, onClick = { menu = false; onMove(1) })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("移入回收站", color = colors.error) }, onClick = { menu = false; onTrash() })
                        }
                    }
                }
                if (separateAccount && account.isNotBlank()) {
                    Text(account, Modifier.fillMaxWidth(), style = if (headerName.isBlank()) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
                        color = if (headerName.isBlank()) colors.onSurface else colors.onSurfaceVariant)
                }
                if (!trash && row != null) VaultCodeValue(row, clock.value) {
                    if ((context as MainActivity).copyCode(row)) Toast.makeText(context, "验证码已复制", Toast.LENGTH_SHORT).show()
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AuthGlyph(AppGlyph.Folder, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                    Text((listOf(group) + tags.map { "#" + it }).joinToString("   "), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (trash && canManage && !selecting) {
                        TextButton(onPurge, enabled = editable, colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) { Text("永久删除") }
                        TextButton(onRestore, enabled = editable) { Text("恢复账号") }
                    }
                }
            }
        }
    }
}

@Composable private fun VaultCodeValue(row: AccountRow, second: Long, onCopy: () -> Unit) {
    val current = row.currentAt(second)
    val seconds = if (current) row.periodSeconds - second % row.periodSeconds else 0L
    val displayed = if (current) row.code.chunked(row.code.length / 2).joinToString(" ") else "—"
    val colors = MaterialTheme.colorScheme
    val timerColor = if (seconds <= 5) colors.error else colors.primary
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val codeStyle = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val sample = remember(row.code.length) { "8".repeat(row.code.length).chunked(row.code.length / 2).joinToString(" ") }
        val (stacked, typeSize) = remember(width, sample, row.periodSeconds, codeStyle, density, measurer) {
            val timerWidth = maxOf(with(density) { 38.dp.roundToPx() }, measurer.measure(row.periodSeconds.toString(),
                style = codeStyle.copy(fontSize = 12.sp), softWrap = false).size.width + with(density) { 14.dp.roundToPx() })
            val copyWidth = with(density) { 27.dp.roundToPx() }
            val natural = measurer.measure(sample, style = codeStyle, softWrap = false).size.width
            val stack = natural + copyWidth + timerWidth + with(density) { 8.dp.roundToPx() } > width
            val available = width - copyWidth - if (stack) 0 else timerWidth + with(density) { 8.dp.roundToPx() }
            val size = listOf(codeStyle.fontSize, 26.sp, 24.sp, 22.sp, 20.sp, 18.sp).firstOrNull {
                measurer.measure(sample, style = codeStyle.copy(fontSize = it), softWrap = false).size.width <= available
            } ?: 18.sp
            stack to size
        }
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f).testTag("copy-code-" + row.id).clickable(enabled = current, role = Role.Button,
                    onClickLabel = "复制验证码", onClick = onCopy).heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(displayed, Modifier.weight(1f, fill = false), style = codeStyle.copy(fontSize = typeSize), color = colors.onSurface)
                    AuthGlyph(AppGlyph.Copy, Modifier.size(17.dp), tint = colors.onSurfaceVariant)
                }
                if (!stacked) Box(Modifier.sizeIn(minWidth = 38.dp, minHeight = 38.dp)
                    .clearAndSetSemantics { contentDescription = seconds.toString() + " 秒后刷新" }, contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(progress = { seconds.toFloat() / row.periodSeconds }, modifier = Modifier.matchParentSize(),
                        strokeWidth = 2.5.dp, color = timerColor, trackColor = colors.surfaceVariant)
                    Text(seconds.toString(), Modifier.padding(7.dp), style = MaterialTheme.typography.labelMedium, color = timerColor)
                }
            }
            if (stacked) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(progress = { seconds.toFloat() / row.periodSeconds }, Modifier.weight(1f),
                    color = timerColor, trackColor = colors.surfaceVariant)
                Text(seconds.toString() + " 秒后刷新", style = MaterialTheme.typography.labelMedium, color = timerColor)
            }
        }
    }
}

@Composable internal fun Choice(label: String, options: List<Pair<String?, String>>, selected: String?, onSelect: (String?) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$label：" + (options.find { it.first == selected }?.second ?: "—"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                AuthGlyph(AppGlyph.Forward, Modifier.size(16.dp).rotate(90f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { onSelect(id); expanded = false },
                trailingIcon = if (id == selected) { { AuthGlyph(AppGlyph.Check, Modifier.size(18.dp)) } } else null) }
        }
    }
}



@Composable private fun AccountDialog(entry: VaultEntity?, groups: List<VaultEntity>, tags: List<VaultEntity>, onDismiss: () -> Unit,
    onSave: (String?, JSONObject, Boolean) -> Unit) {
    val p = entry?.payload
    var issuer by remember { mutableStateOf(p?.getString("issuer") ?: "") }
    var name by remember { mutableStateOf(p?.getString("name") ?: "") }
    var account by remember { mutableStateOf(p?.getString("account") ?: "") }
    var secret by remember { mutableStateOf(p?.getString("secret") ?: "") }
    var algorithm by remember { mutableStateOf(p?.getString("algorithm") ?: "SHA1") }
    var digits by remember { mutableStateOf(p?.getInt("digits")?.toString() ?: "6") }
    var period by remember { mutableStateOf(p?.getInt("period")?.toString() ?: "30") }
    var notes by remember { mutableStateOf(p?.getString("notes") ?: "") }
    var group by remember { mutableStateOf(if (p == null || p.isNull("groupId")) null else p.getString("groupId")) }
    var selectedTags by remember { mutableStateOf(p?.let { VaultEditor.tags(it).toSet() } ?: emptySet()) }
    var favorite by remember { mutableStateOf(p?.getBoolean("favorite") ?: false) }
    var confirm by remember(secret, algorithm, digits, period) { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val save = {
        try {
            val next = VaultEditor.account(issuer, name, account, secret, algorithm, digits.toInt(), period.toInt(), group,
                selectedTags.sorted(), favorite, notes, p?.getLong("order") ?: 0)
            val probe = (groups + tags).map { it.copy(payload = it.payload.copy()) }.toMutableList()
            VaultEditor.saveAccount(probe, null, next)
            VaultCrypto.validateEntities(probe)
            require(entry == null || confirm || listOf("secret", "algorithm", "digits", "period").none { p!!.get(it) != next.get(it) })
            onSave(entry?.id, next, confirm)
        } catch (_: Exception) { error = "请检查名称、密钥、位数、周期及密钥变更确认" }
    }
    AuthFullScreenDialog(onDismiss) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
                    AuthPageHeader(if (entry == null) "添加账号" else "编辑账号", "取消", onDismiss)
                }
                Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    AuthSection("账号信息") {
                        OutlinedTextField(issuer, { issuer = it }, Modifier.fillMaxWidth(), label = { Text("平台") }, singleLine = true)
                        OutlinedTextField(account, { account = it }, Modifier.fillMaxWidth(), label = { Text("验证账号") }, singleLine = true)
                        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("自定义名称") }, singleLine = true)
                        OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), label = { Text("Base32 密钥") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = { IconButton({ reveal = !reveal }) {
                                AuthGlyph(AppGlyph.Eye, Modifier.size(20.dp), description = if (reveal) "隐藏密钥" else "显示密钥",
                                    tint = if (reveal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            } })
                        Text("密钥由平台在开启两步验证时提供，一般是一串字母和数字。", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AuthSection("整理账号") {
                        Choice("所属分组", listOf(null to "未分组") + groups.map { it.id to it.payload.getString("name") }, group, { group = it })
                        if (tags.isNotEmpty()) {
                            Text("标签", style = MaterialTheme.typography.labelMedium)
                            tags.forEach { tag ->
                                AuthCheckRow(tag.id in selectedTags, { checked -> selectedTags = if (checked) selectedTags + tag.id else selectedTags - tag.id }, tag.payload.getString("name"))
                            }
                        }
                        AuthCheckRow(favorite, { favorite = it }, "收藏此账号")
                        OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("备注") })
                    }
                    AuthSection("高级") {
                        TextButton({ advanced = !advanced }) { Text(if (advanced) "收起验证码参数" else "验证码参数 · " + algorithm + " · " + digits + " 位 · " + period + " 秒") }
                        if (advanced) {
                            Choice("算法", listOf("SHA1", "SHA256", "SHA512").map { it to it }, algorithm, { algorithm = requireNotNull(it) })
                            OutlinedTextField(digits, { digits = it }, Modifier.fillMaxWidth(), label = { Text("位数（6 或 8）") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                            OutlinedTextField(period, { period = it }, Modifier.fillMaxWidth(), label = { Text("周期（秒）") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        }
                        if (p != null && (secret != p.getString("secret") || algorithm != p.getString("algorithm") || digits != p.getInt("digits").toString() || period != p.getInt("period").toString())) {
                            AuthCheckRow(confirm, { confirm = it }, "确认更换密钥或算法参数")
                        }
                    }
                }
                Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (error.isNotEmpty()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Button(save, Modifier.fillMaxWidth()) { Text("保存到本机") }
                }
            }
        }
    }
}

@Composable private fun CategoryDialog(groups: List<VaultEntity>, tags: List<VaultEntity>, edit: ((MutableList<VaultEntity>) -> Unit) -> Unit, dismiss: () -> Unit) {
    var type by remember { mutableStateOf("group") }
    var id by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<VaultEntity?>(null) }
    var error by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var actionId by remember { mutableStateOf<String?>(null) }
    val entries = if (type == "group") groups else tags
    AlertDialog(onDismissRequest = dismiss, title = { Text("分组与标签") }, text = {
        Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice("类型", listOf("group" to "分组", "tag" to "标签"), type, {
                type = requireNotNull(it); id = null; name = ""; error = ""
            })
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(if (id == null) "新名称" else "重命名") }, singleLine = true)
            if (id != null) TextButton({ id = null; name = ""; error = "" }) { Text("改为新建") }
            if (error.isNotEmpty()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (entries.isNotEmpty()) HorizontalDivider()
            entries.forEachIndexed { index, entry ->
                val label = entry.payload.getString("name")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "重命名") {
                        id = entry.id; name = label; error = ""; scope.launch { scroll.animateScrollTo(0) }
                    }.heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        AuthGlyph(if (type == "group") AppGlyph.Folder else AppGlyph.Tag, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Box {
                        IconButton({ actionId = entry.id }) { AuthGlyph(AppGlyph.More, description = "分类操作") }
                        DropdownMenu(actionId == entry.id, { actionId = null }) {
                            if (type == "group") {
                                DropdownMenuItem(text = { Text("上移") }, enabled = index > 0,
                                    onClick = { actionId = null; edit { VaultEditor.move(it, entry.id, -1) } })
                                DropdownMenuItem(text = { Text("下移") }, enabled = index < entries.lastIndex,
                                    onClick = { actionId = null; edit { VaultEditor.move(it, entry.id, 1) } })
                            }
                            DropdownMenuItem(text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                                onClick = { actionId = null; deleting = entry })
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton({
        if (name.isBlank() || name.toByteArray().size > 256 || name.any { it < ' ' || it == '\u007f' }) error = "名称不能为空、包含控制字符或超过 256 字节"
        else { val identity = id; val kind = type; val label = name; edit { VaultEditor.saveCategory(it, kind, identity, label) }; id = null; name = ""; error = "" }
    }) { Text("保存名称") } }, dismissButton = { TextButton(dismiss) { Text("完成") } })
    deleting?.let { entry -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除${if (entry.type == "group") "分组" else "标签"}？") },
        text = { Text(if (entry.type == "group") "其账号将移入未分组，不删除账号。" else "只移除标签和关联，不删除账号。") },
        confirmButton = { TextButton({ edit { VaultEditor.deleteCategory(it, entry.id) }; deleting = null; id = null; name = "" }) { Text("确认删除") } },
        dismissButton = { TextButton({ deleting = null }) { Text("取消") } }) }
}

@Composable private fun BulkDialog(groups: List<VaultEntity>, tags: List<VaultEntity>, trash: Boolean, dismiss: () -> Unit,
    save: (String?, Boolean, List<String>?, Boolean?, Boolean) -> Unit) {
    var group by remember { mutableStateOf<String?>(null) }
    var move by remember { mutableStateOf(false) }
    var changeTags by remember { mutableStateOf(false) }
    var selectedTags by remember { mutableStateOf(setOf<String>()) }
    var favorite by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("批量管理") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        if (!trash) {
            AuthCheckRow(move, { move = it }, "移动分组")
            if (move) Choice("目标分组", listOf(null to "未分组") + groups.map { it.id to it.payload.getString("name") }, group, { group = it })
            AuthCheckRow(changeTags, { changeTags = it }, "替换标签")
            if (changeTags) {
                Text("未选标签时会清除所选账号的标签。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                tags.forEach { entry -> AuthCheckRow(entry.id in selectedTags, { checked ->
                    selectedTags = if (checked) selectedTags + entry.id else selectedTags - entry.id
                }, entry.payload.getString("name")) }
            }
            Choice("收藏设置", listOf(null to "保持原样", "yes" to "收藏", "no" to "取消收藏"), favorite, { favorite = it })
            TextButton({ save(null, false, null, null, true) }) { Text("移入回收站") }
        } else Text("将选中的账号从回收站恢复。")
    } }, confirmButton = { TextButton({ save(group, move, if (changeTags) selectedTags.sorted() else null, favorite?.let { it == "yes" }, false) }) { Text(if (trash) "恢复所选账号" else "应用修改") } },
        dismissButton = { TextButton(dismiss) { Text("取消") } })
}
