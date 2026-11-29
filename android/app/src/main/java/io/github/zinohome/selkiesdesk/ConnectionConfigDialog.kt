package io.github.zinohome.selkiesdesk

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ConnectionConfigDialog(
    connections: List<Connection>,
    preferences: SessionPreferences,
    savePreferences: (SessionPreferences) -> Unit,
    dismiss: () -> Unit,
    add: (List<Connection>) -> Unit
) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val currentConnections by rememberUpdatedState(connections)
    var pending by remember { mutableStateOf<List<Connection>?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var sessionOptions by remember { mutableStateOf(false) }
    var autoFocus by remember(preferences) { mutableStateOf(preferences.autoFocus) }
    var retryCount by remember(preferences) { mutableStateOf(preferences.retryCount.toString()) }
    var connectTimeout by remember(preferences) { mutableStateOf(preferences.connectTimeout.toString()) }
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
    val preview = pending
    AlertDialog(
        onDismissRequest = dismiss,
        title = {
            Text(when {
                preview != null -> "导入 ${preview.size} 条连接？"
                sessionOptions -> "会话设置"
                else -> "连接配置"
            })
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when {
                    preview != null -> Text("导入会创建新的连接并保留现有连接。导入的连接默认关闭启动时自动连接。")
                    sessionOptions -> {
                        ConnectionOption("页面加载后进入专注模式", autoFocus) { autoFocus = it }
                        OutlinedTextField(retryCount, { retryCount = it.filter(Char::isDigit).take(2) }, Modifier.fillMaxWidth(),
                            label = { Text("自动重连次数（0–20）") }, supportingText = { Text("0 表示关闭自动重连") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                        OutlinedTextField(connectTimeout, { connectTimeout = it.filter(Char::isDigit).take(3) }, Modifier.fillMaxWidth(),
                            label = { Text("连接超时（3–120 秒）") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    }
                    else -> Text("导入或导出连接列表。导出文件只包含连接配置，会保留名称、地址、分组和显示选项。")
                }
                if (message.isNotEmpty()) {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
                if (preview == null && !sessionOptions) {
                    TextButton(enabled = !busy, onClick = { importer.launch(arrayOf("application/json", "text/plain")) }) {
                        Text("导入连接")
                    }
                    TextButton(enabled = !busy, onClick = { exporter.launch("selkies-desk-connections.json") }) {
                        Text("导出连接")
                    }
                    TextButton(enabled = !busy, onClick = {
                        message = ""
                        sessionOptions = true
                    }) { Text("会话设置") }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (sessionOptions) {
                    val retries = retryCount.toIntOrNull()
                    val timeout = connectTimeout.toIntOrNull()
                    if (retries != null && retries in 0..20 && timeout != null && timeout in 3..120) {
                        savePreferences(SessionPreferences(autoFocus, retries, timeout))
                        message = "已保存会话设置。"
                        sessionOptions = false
                    } else message = "请输入有效的重连次数和超时。"
                } else if (preview == null) dismiss()
                else try {
                    add(preview)
                    pending = null
                    message = "已导入 ${preview.size} 条连接。"
                } catch (error: IllegalArgumentException) {
                    message = error.message.orEmpty()
                }
            }) { Text(if (sessionOptions) "保存设置" else if (preview == null) "完成" else "确认导入") }
        },
        dismissButton = if (preview == null && !sessionOptions) null else {
            {
                TextButton(onClick = {
                    pending = null
                    sessionOptions = false
                    autoFocus = preferences.autoFocus
                    retryCount = preferences.retryCount.toString()
                    connectTimeout = preferences.connectTimeout.toString()
                }) { Text("取消") }
            }
        }
    )
}
