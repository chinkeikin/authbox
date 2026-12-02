package com.authbox.android

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.google.zxing.BarcodeFormat
import com.google.zxing.ResultPoint
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.journeyapps.barcodescanner.CameraPreview
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ImportControls(state: ScreenState, panel: ImportPanel?, onDismissPanel: () -> Unit, onAdd: () -> Unit,
    onQr: (String) -> Unit, onImages: () -> Unit, onConfirm: (Boolean, Boolean) -> Unit, onCancel: () -> Unit, interaction: ((Boolean) -> Unit)? = null) {
    var manual by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var camera by remember { mutableStateOf(false) }
    val preview = state.importPreview
    DisposableEffect(manual, camera) {
        interaction?.invoke(manual || camera)
        onDispose { interaction?.invoke(false) }
    }
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        interaction?.invoke(false)
        Toast.makeText(context, if (granted) "相机权限已允许，请解锁后再次扫码" else "未允许相机，可选择图片或手动输入", Toast.LENGTH_LONG).show()
    }
    if (panel == ImportPanel.Methods) ModalBottomSheet(onDismissRequest = onDismissPanel,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("添加账号", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 4.dp))
            val enabled = state.canEdit && !state.busy
            ImportMethod(AppGlyph.Scan, "相机扫码", "扫描服务提供的二维码", enabled) {
                interaction?.invoke(true); onDismissPanel()
                if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera = true
                else permission.launch(Manifest.permission.CAMERA)
            }
            ImportMethod(AppGlyph.Image, "二维码图片", "从相册选择一张或多张图片", enabled) {
                interaction?.invoke(true); onDismissPanel(); onImages()
            }
            ImportMethod(AppGlyph.Copy, "粘贴二维码", "输入 otpauth 或迁移链接", enabled) {
                interaction?.invoke(true); onDismissPanel(); manual = true
            }
            ImportMethod(AppGlyph.Key, "手动输入密钥", "使用平台提供的 Base32 密钥", enabled, onAdd)
        }
    }
    if (manual) AlertDialog(onDismissRequest = { manual = false; text = "" }, title = { Text("粘贴二维码内容") },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("otpauth 或迁移 URI") }, maxLines = 5,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation()) },
        confirmButton = { Button({ onQr(text); text = ""; manual = false }, enabled = text.isNotBlank() && !state.busy) { Text("加入导入预览") } },
        dismissButton = { TextButton({ text = ""; manual = false }) { Text("取消") } })
    if (camera) CameraDialog({ value -> onQr(value); camera = false }, { camera = false })
    if (panel == ImportPanel.Preview && preview.rows.isNotEmpty()) {
        var keep by remember(preview) { mutableStateOf(false) }
        var skip by remember(preview) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = onDismissPanel, title = { Text("确认导入") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("已收集 " + preview.received + "/" + preview.expected + " 张，重复项默认跳过（含回收站）。",
                    style = MaterialTheme.typography.bodyMedium)
                preview.rows.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(row.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(if (row.payload == null) row.reason else if (row.duplicate) "重复" else "可导入", style = MaterialTheme.typography.labelMedium,
                            color = if (row.payload == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    }
                    HorizontalDivider()
                }
                AuthCheckRow(keep, { keep = it }, "重复项也保留为独立账号")
                if (preview.rows.any { it.payload == null }) AuthCheckRow(skip, { skip = it }, "已知不支持条目，将跳过")
                TextButton({ onCancel(); onDismissPanel() }, enabled = !state.busy) { Text("取消当前导入") }
            }
        }, confirmButton = { Button({ onConfirm(keep, skip); onDismissPanel() }, enabled = preview.complete && state.canEdit && !state.busy &&
            (preview.rows.all { it.payload != null } || skip) && preview.rows.any { it.payload != null && (!it.duplicate || keep) }) { Text("确认保存导入") } },
            dismissButton = { TextButton(onDismissPanel) { Text("返回继续扫描") } })
    }
}

@Composable internal fun ImportSummary(preview: ImportPreview, onOpen: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AuthGlyph(AppGlyph.Scan, Modifier.size(20.dp))
                Text("待导入 " + preview.rows.size + " 个账号", style = MaterialTheme.typography.titleMedium)
            }
            Text(if (preview.complete) "批次完整，确认后保存到本机" else "批次尚未收齐，请继续扫描剩余二维码", style = MaterialTheme.typography.bodyMedium)
            TextButton(onOpen) { Text("查看并确认导入") }
        }
    }
}

@Composable private fun ImportMethod(icon: AppGlyph, title: String, detail: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
                AuthGlyph(icon, Modifier.padding(10.dp).size(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AuthGlyph(AppGlyph.Forward, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun CameraDialog(onQr: (String) -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var status by remember { mutableStateOf("正在打开相机…") }
    val view = remember {
        DecoratedBarcodeView(context).apply {
            setDecoderFactory(DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE)))
            setStatusText("")
            barcodeView.addStateListener(object : CameraPreview.StateListener {
                override fun previewStarted() { status = "相机已就绪，请对准二维码" }
                override fun previewStopped() {}
                override fun previewSized() {}
                override fun cameraClosed() {}
                override fun cameraError(error: Exception) { status = "相机不可用，可选择本地图片导入" }
            })
            decodeSingle(object : BarcodeCallback {
                override fun barcodeResult(result: BarcodeResult) { onQr(result.text) }
                override fun possibleResultPoints(resultPoints: MutableList<ResultPoint>?) {}
            })
        }
    }
    DisposableEffect(view, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) view.pause() else if (event == Lifecycle.Event.ON_RESUME) view.resume() }
        lifecycle.addObserver(observer); view.resume()
        onDispose { lifecycle.removeObserver(observer); view.pause() }
    }
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("扫描二维码", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    TextButton(dismiss) { Text("关闭相机") }
                }
                AndroidView(factory = { view }, modifier = Modifier.weight(1f).fillMaxWidth().clip(MaterialTheme.shapes.large))
                Text(status, style = MaterialTheme.typography.titleMedium)
                Text("二维码在本机识别。锁定保险库会取消尚未确认的导入。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
