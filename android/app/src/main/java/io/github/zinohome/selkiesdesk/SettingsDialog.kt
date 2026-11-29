package io.github.zinohome.selkiesdesk

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SettingsDialog(
    settings: AppSettings,
    saveSettings: (AppSettings) -> Unit,
    connections: List<Connection>,
    preferences: SessionPreferences,
    savePreferences: (SessionPreferences) -> Unit,
    dismiss: () -> Unit,
    add: (List<Connection>) -> Unit,
    currentVersion: String,
    initialTab: Int,
    availableUpdate: ReleaseInfo?,
    verifiedUpdate: File?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resolver = context.contentResolver
    val currentConnections by rememberUpdatedState(connections)
    var tab by remember { mutableStateOf(initialTab) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<List<Connection>?>(null) }
    var latest by remember { mutableStateOf(availableUpdate) }
    var downloaded by remember { mutableStateOf(verifiedUpdate) }
    var recordingCommand by remember { mutableStateOf<ShortcutCommand?>(null) }
    val recordFocus = remember { FocusRequester() }
    LaunchedEffect(recordingCommand) {
        if (recordingCommand != null) recordFocus.requestFocus()
    }
    var theme by remember { mutableStateOf(settings.theme) }
    var language by remember { mutableStateOf(settings.language) }
    var passSystemKeys by remember { mutableStateOf(settings.passSystemKeys) }
    var thumbnails by remember { mutableStateOf(settings.thumbnails) }
    var updateMode by remember { mutableStateOf(settings.updateMode) }
    var videoApply by remember { mutableStateOf(settings.video.apply) }
    var videoEncoder by remember { mutableStateOf(settings.video.encoder) }
    var rateControl by remember { mutableStateOf(settings.video.rateControl) }
    var shortcuts by remember { mutableStateOf(settings.shortcuts) }
    var videoFramerate by remember { mutableStateOf(settings.video.framerate.toString()) }
    var videoBitrate by remember { mutableStateOf(settings.video.bitrateMbps.toString()) }
    var retryCount by remember { mutableStateOf(preferences.retryCount.toString()) }
    var autoFocus by remember { mutableStateOf(preferences.autoFocus) }
    var connectTimeout by remember { mutableStateOf(preferences.connectTimeout.toString()) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            message = ""
            try {
                pending = withContext(Dispatchers.IO) {
                    (resolver.openInputStream(uri) ?: throw IOException()).use(ConnectionConfig::read)
                }
            } catch (error: IllegalArgumentException) {
                message = error.message.orEmpty()
            } catch (_: IOException) {
                message = "无法读取连接配置文件。"
            } catch (_: org.json.JSONException) {
                message = "连接配置文件格式无效。"
            } catch (_: SecurityException) {
                message = "系统未授予读取该文件的权限。"
            } finally {
                busy = false
            }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val snapshot = currentConnections
            try {
                withContext(Dispatchers.IO) {
                    (resolver.openOutputStream(uri) ?: throw IOException()).bufferedWriter().use {
                        it.write(ConnectionConfig.write(snapshot))
                    }
                }
                message = "已导出 ${snapshot.size} 条连接。"
            } catch (_: IOException) {
                message = "无法写入连接配置文件。"
            } catch (_: SecurityException) {
                message = "系统未授予写入该文件的权限。"
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("设置") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                    listOf("通用", "会话", "视频", "快捷键", "更新", "连接").forEachIndexed { index, title ->
                        Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
                    }
                }
                when (tab) {
                    0 -> {
                        SettingRadioGroup("外观", ThemeMode.entries, theme) { theme = it }
                        SettingRadioGroup("语言", LanguageMode.entries, language) { language = it }
                        ConnectionOption("把应用快捷键交给远端", passSystemKeys) { passSystemKeys = it }
                    }
                    1 -> {
                        ConnectionOption("显示上次会话缩略图", thumbnails) { thumbnails = it }
                        ConnectionOption("页面加载后进入专注模式", autoFocus) { autoFocus = it }
                        OutlinedTextField(
                            value = retryCount,
                            onValueChange = { retryCount = it.filter(Char::isDigit).take(2) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("自动重连次数（0–20）") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = connectTimeout,
                            onValueChange = { connectTimeout = it.filter(Char::isDigit).take(3) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("连接超时（3–120 秒）") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true
                        )
                    }
                    2 -> {
                        ConnectionOption("连接时应用以下视频设置", videoApply) { videoApply = it }
                        SettingRadioGroup("编码", VideoEncoder.entries, videoEncoder) { videoEncoder = it }
                        SettingRadioGroup("码率控制", RateControl.entries, rateControl) { rateControl = it }
                        OutlinedTextField(
                            value = videoFramerate,
                            onValueChange = { videoFramerate = it.filter(Char::isDigit).take(3) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("帧率（10–240）") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = videoBitrate,
                            onValueChange = { videoBitrate = it.filter(Char::isDigit).take(3) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("码率（1–200 Mbps）") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true
                        )
                    }
                    3 -> {
                        ShortcutCommand.entries.forEach { command ->
                            val binding = shortcuts.getValue(command)
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(command.label, style = MaterialTheme.typography.bodyMedium)
                                    Text(binding.display(), style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(onClick = { recordingCommand = command }) {
                                    Text(if (recordingCommand == command) "录制中…" else "录制")
                                }
                            }
                        }
                        TextButton(onClick = {
                            shortcuts = defaultShortcuts()
                            recordingCommand = null
                            message = ""
                        }) { Text("恢复默认快捷键") }
                        Text(
                            if (recordingCommand == null) "点「录制」后按下新组合键。"
                            else "请按下新组合键，Esc 取消。",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    4 -> {
                        val english = LocalEnglish.current
                        Text(if (english) "Installed version: $currentVersion" else "当前版本：$currentVersion")
                        SettingRadioGroup("更新方式", UpdateMode.entries, updateMode) { updateMode = it }
                        latest?.let { release ->
                            Text(if (english) "New version: ${release.version}" else "最新版本：${release.version}")
                            val notes = Uri.parse(release.notesUrl)
                            if (notes.scheme == "https" && notes.host == "github.com") {
                                TextButton(onClick = {
                                    if (runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, notes)) }.isFailure) {
                                        message = "系统没有可用的浏览器。"
                                    }
                                }) { Text("发布说明") }
                            }
                        }
                        if (downloaded != null) {
                            Text(if (english) "Update APK verified" else "更新包已通过校验")
                        }
                        Button(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    busy = true
                                    message = ""
                                    downloaded = null
                                    latest = null
                                    try {
                                        latest = withContext(Dispatchers.IO) { UpdateManager(context).latest(currentVersion) }
                                        if (latest == null) message = "暂无可用的 Android 更新。"
                                    } catch (error: Exception) {
                                        if (error is kotlinx.coroutines.CancellationException) throw error
                                        message = "暂时无法获取更新信息。"
                                    }
                                    busy = false
                                }
                            }
                        ) { Text("检查更新") }
                        if (latest != null) {
                            Button(
                                enabled = !busy,
                                onClick = {
                                    scope.launch {
                                        busy = true
                                    val release = latest ?: return@launch
                                    try {
                                        downloaded = withContext(Dispatchers.IO) { UpdateManager(context).download(release) }
                                        message = "下载完成，SHA-256 校验通过。"
                                    } catch (error: Exception) {
                                        if (error is kotlinx.coroutines.CancellationException) throw error
                                        message = "无法下载或校验更新包。"
                                        }
                                        busy = false
                                    }
                                }
                            ) { Text("下载更新") }
                        }
                        if (downloaded != null) {
                            Button(onClick = {
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", downloaded!!)
                                val intent = if (context.packageManager.canRequestPackageInstalls()) {
                                    Intent(Intent.ACTION_VIEW)
                                        .setDataAndType(uri, "application/vnd.android.package-archive")
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                } else {
                                    message = "请允许此来源安装应用，返回后再次点安装更新。"
                                    Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${context.packageName}"))
                                }
                                if (runCatching { context.startActivity(intent) }.isFailure) message = "系统安装入口无法打开。"
                            }) { Text("安装更新") }
                        }
                    }
                    else -> {
                        if (pending == null) {
                            Text("导入或导出连接列表。导出文件只包含连接配置，会保留名称、地址、分组和显示选项。")
                            Row {
                                TextButton(enabled = !busy, onClick = { importer.launch(arrayOf("application/json", "text/plain")) }) {
                                    Text("导入连接")
                                }
                                TextButton(enabled = !busy, onClick = { exporter.launch("selkies-desk-connections.json") }) {
                                    Text("导出连接")
                                }
                            }
                        } else {
                            val count = pending?.size ?: 0
                            Text(if (LocalEnglish.current) "Import $count connections?" else "导入 $count 条连接？")
                            TextButton(enabled = !busy, onClick = {
                                val imported = pending ?: return@TextButton
                                add(imported)
                                pending = null
                                message = "已导入 ${imported.size} 条连接。"
                            }) { Text("确认导入") }
                        }
                    }
                }
                if (message.isNotEmpty()) {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val framerate = videoFramerate.toIntOrNull() ?: settings.video.framerate
                val bitrate = videoBitrate.toIntOrNull() ?: settings.video.bitrateMbps
                saveSettings(
                    settings.copy(
                        theme = theme,
                        language = language,
                        passSystemKeys = passSystemKeys,
                        thumbnails = thumbnails,
                        updateMode = updateMode,
                        video = VideoSettings(videoApply, videoEncoder, framerate, rateControl, bitrate).normalized(),
                        shortcuts = shortcuts
                    )
                )
                val retries = retryCount.toIntOrNull() ?: preferences.retryCount
                val timeout = connectTimeout.toIntOrNull() ?: preferences.connectTimeout
                savePreferences(preferences.copy(
                    autoFocus = autoFocus, retryCount = retries.coerceIn(0, 20), connectTimeout = timeout.coerceIn(3, 120)
                ))
                dismiss()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
        modifier = Modifier.onPreviewKeyEvent { event ->
            val command = recordingCommand
            if (command != null && event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                val binding = ShortcutBinding(
                    keyCode = event.nativeKeyEvent.keyCode,
                    ctrl = event.nativeKeyEvent.isCtrlPressed,
                    alt = event.nativeKeyEvent.isAltPressed,
                    shift = event.nativeKeyEvent.isShiftPressed,
                    meta = event.nativeKeyEvent.isMetaPressed
                )
                if (binding.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                    recordingCommand = null
                    message = ""
                } else if (binding.isValid() && shortcuts.any { it.key != command && it.value == binding }) {
                    message = "此组合键已分配给其他操作。"
                } else if (binding.isValid()) {
                    shortcuts = shortcuts + (command to binding)
                    recordingCommand = null
                    message = ""
                }
                true
            } else false
        }.focusRequester(recordFocus).focusable()
    )
}

@Composable
private fun <T> SettingRadioGroup(title: String, options: List<T>, selected: T, onSelect: (T) -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall)
        options.forEach { option ->
            Row(
                Modifier.fillMaxWidth()
                    .selectable(selected = option == selected, role = Role.RadioButton, onClick = { onSelect(option) })
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                RadioButton(selected = option == selected, onClick = null)
                Text(option.toString(), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
