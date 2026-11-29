package io.github.zinohome.selkiesdesk

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.URLUtil
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import org.json.JSONObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

private data class SessionFailure(val message: String, val retryable: Boolean = false)

private data class CertificatePrompt(
    val origin: String,
    val fingerprint: String,
    val details: String,
    val changed: Boolean,
    val accept: () -> Unit,
    val cancel: () -> Unit
)

private data class RemoteDownload(
    val url: String,
    val cookies: String?,
    val userAgent: String?,
    val authorization: String?,
    val inWebView: Boolean
)
private data class MediaPrompt(val request: PermissionRequest, val permissions: Map<String, String>)

enum class SessionStatus(val label: String) {
    LOADING("正在连接"),
    LOADED("页面已加载"),
    AUTHENTICATING("等待登录"),
    VERIFYING_CERTIFICATE("等待确认服务器证书"),
    RETRYING("等待重连"),
    FAILED("连接中断")
}

@Composable
fun RemoteDesktop(
    connection: Connection,
    address: String?,
    settings: AppSettings,
    visible: Boolean,
    interactive: Boolean,
    fullscreen: Boolean,
    toolbarVisible: Boolean,
    collapsedToolbar: Boolean,
    wide: Boolean,
    preferences: SessionPreferences,
    reconnectRequest: Int,
    ballPosition: Pair<Float, Float>,
    moveBall: (Pair<Float, Float>) -> Unit,
    openConnections: () -> Unit,
    openEditor: () -> Unit,
    quickSwitch: () -> Unit,
    enableSessionNotification: () -> Unit,
    toggleFocus: () -> Unit,
    toggleToolbar: () -> Unit,
    toggleFullscreen: () -> Unit,
    onStatus: (SessionStatus) -> Unit,
    onThumbnailSaved: () -> Unit,
    onPageReady: () -> Unit,
    close: () -> Unit,
    cleanProfile: () -> Unit,
    modifier: Modifier
) {
    val supportsProfiles = remember { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }
    val isMagpie = connection.kind == ConnectionKind.MAGPIE
    val isSelkies = connection.kind == ConnectionKind.SELKIES
    val isolatedAddress = address.takeIf { supportsProfiles || !connection.kind.opensInTab }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var browserAvailable by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(isolatedAddress != null) }
    val interactiveNow by rememberUpdatedState(interactive)
    val settingsNow by rememberUpdatedState(settings)
    val pageReady by rememberUpdatedState(onPageReady)
    val statusChanged by rememberUpdatedState(onStatus)
    val thumbnailSaved by rememberUpdatedState(onThumbnailSaved)
    val context = androidx.compose.ui.platform.LocalContext.current
    val englishNow by rememberUpdatedState(LocalEnglish.current)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val thumbnailStore = remember { ThumbnailStore(context) }
    val basicAuthVault = remember { BasicAuthVault(context) }
    val trustStore = remember { CertificateTrustStore(context) }
    val clipboardManager = remember { context.getSystemService(ClipboardManager::class.java) }
    var failure by remember {
        mutableStateOf(when {
            connection.kind.opensInTab && !supportsProfiles ->
                SessionFailure("当前系统 WebView 不支持独立登录。请更新 Android System WebView 后重新打开应用。")
            address == null -> SessionFailure("无法读取访问密钥。请编辑连接并重新保存 Magpie 地址。")
            else -> null
        })
    }
    var auth by remember { mutableStateOf<HttpAuthHandler?>(null) }
    var attemptedBasic by remember { mutableStateOf(false) }
    var passwordToSave by remember { mutableStateOf<Pair<String, String>?>(null) }
    var triedCredentials by remember { mutableStateOf<Pair<String, String>?>(null) }
    var activeCredentials by remember { mutableStateOf<Pair<String, String>?>(null) }
    var retries by remember { mutableIntStateOf(0) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    var handledReconnect by remember { mutableIntStateOf(reconnectRequest) }
    var pendingFile by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    var certificatePrompt by remember { mutableStateOf<CertificatePrompt?>(null) }
    var rememberPassword by remember { mutableStateOf(false) }
    var remoteClipboard by remember { mutableStateOf<String?>(null) }
    var pendingDownload by remember { mutableStateOf<RemoteDownload?>(null) }
    var webDownload by remember { mutableStateOf<WebDownload?>(null) }
    var mediaPrompt by remember { mutableStateOf<MediaPrompt?>(null) }
    var pendingMedia by remember { mutableStateOf<MediaPrompt?>(null) }
    val approvedMedia = remember { mutableSetOf<String>() }
    var externalAddress by remember { mutableStateOf<String?>(null) }
    var pointerReply by remember { mutableStateOf<androidx.webkit.JavaScriptReplyProxy?>(null) }
    var since by remember { mutableStateOf<Long?>(null) }
    var elapsed by remember { mutableStateOf("") }
    val upload = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        pendingFile?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        pendingFile = null
    }
    fun notify(message: String) = Toast.makeText(context, deskString(message, englishNow), Toast.LENGTH_SHORT).show()
    val mediaPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        pendingMedia?.let { prompt ->
            val grants = prompt.permissions.filterValues {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }.keys
            if (interactiveNow && grants.isNotEmpty()) {
                approvedMedia += grants
                prompt.request.grant(grants.toTypedArray())
            } else prompt.request.deny()
        }
        pendingMedia = null
    }
    val saveDownload = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val request = pendingDownload
        pendingDownload = null
        val destination = result.data?.data
        if (request != null && destination != null && result.resultCode == android.app.Activity.RESULT_OK) {
            scope.launch {
                val saved = if (request.inWebView) {
                    val view = browser ?: return@launch
                    val transfer = WebDownload(view)
                    webDownload = transfer
                    try {
                        transfer.save(context.contentResolver, destination, request.url)
                        true
                    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                        false
                    } catch (error: Exception) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        false
                    } finally {
                        webDownload = null
                    }
                } else withContext(Dispatchers.IO) {
                    runCatching {
                        val download = URI(request.url).toURL().openConnection() as HttpURLConnection
                        try {
                            download.instanceFollowRedirects = false
                            download.connectTimeout = 10000
                            download.readTimeout = 15000
                            request.cookies?.let { download.setRequestProperty("Cookie", it) }
                            request.userAgent?.let { download.setRequestProperty("User-Agent", it) }
                            request.authorization?.let { download.setRequestProperty("Authorization", it) }
                            if (download.responseCode !in 200..299) throw IOException("HTTP ${download.responseCode}")
                            val target = context.contentResolver.openOutputStream(destination) ?: throw IOException()
                            target.use { output -> download.inputStream.use { it.copyTo(output) } }
                        } finally {
                            download.disconnect()
                        }
                    }.isSuccess
                }
                if (!saved) withContext(Dispatchers.IO) {
                    runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, destination) }
                }
                notify(if (saved) "已保存远端文件。" else "无法保存远端文件。")
            }
        } else if (request != null) {
            notify("已取消文件下载。")
        }
    }

    fun showFailure(message: String, retryable: Boolean = false) {
        loading = false
        failure = SessionFailure(message, retryable)
    }

    fun certificateFingerprint(error: SslError): String? {
        val encoded = SslCertificate.saveState(error.certificate)?.getByteArray("x509-certificate") ?: return null
        return certificateFingerprint(encoded)
    }

    val configuredOrigin = remember(connection.address) {
        URI(connection.address).let { "${it.scheme.lowercase()}://${it.rawAuthority.lowercase()}" }
    }
    val supportsDocumentScripts = remember {
        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }
    var videoScript by remember { mutableStateOf<androidx.webkit.ScriptHandler?>(null) }

    fun configureVideoSettings(view: WebView) {
        if (!supportsDocumentScripts || !isSelkies) return
        videoScript?.remove()
        videoScript = null
        val values = videoStorage("selkies", settingsNow.video)
        if (values.isEmpty()) return
        val assignments = values.entries.joinToString("\n") { (key, value) ->
            "localStorage.setItem(prefix + ${JSONObject.quote(key.removePrefix("selkies"))}, ${JSONObject.quote(value)});"
        }
        val script = """
            if (window === top) try {
                const prefix = (location.origin + location.pathname).replace(/[^a-zA-Z0-9._-]/g, '_');
                $assignments
                for (const key of ['encoder', 'framerate', 'rate_control_mode', 'video_bitrate'])
                    localStorage.removeItem(prefix + '_' + key + '_pick');
            } catch (_) {}
        """.trimIndent()
        videoScript = WebViewCompat.addDocumentStartJavaScript(view, script, setOf(configuredOrigin))
    }

    LaunchedEffect(browser, interactive, loading, failure, settings.thumbnails) {
        val view = browser ?: return@LaunchedEffect
        if (!settings.thumbnails || !interactive || loading || failure != null) return@LaunchedEffect
        delay(4000)
        while (isActive) {
            if (view.hasWindowFocus()) {
                val bitmap = captureThumbnail(view, (context as? android.app.Activity)?.window)
                if (bitmap != null) try {
                    if (withContext(Dispatchers.IO) { thumbnailStore.save(connection.id, bitmap) }) thumbnailSaved()
                } finally {
                    bitmap.recycle()
                }
            }
            delay(30_000)
        }
    }

    fun syncClipboardFromRemote() {
        val text = remoteClipboard
        if (text == null) {
            notify("远端剪贴板没有可复制的文本。")
            return
        }
        clipboardManager?.setPrimaryClip(ClipData.newPlainText("Selkies Desk", text))
        notify("已从远端复制到本机剪贴板。")
    }

    fun syncClipboardToRemote(view: WebView) {
        val text = clipboardManager?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (text.isEmpty()) {
            notify("本机剪贴板没有可发送的文本。")
            return
        }
        view.evaluateJavascript("typeof window.selkiesDeskPaste === 'function' && window.selkiesDeskPaste(${JSONObject.quote(text)})") {
            notify(if (it == "true") "本机剪贴板已交给远端页面。" else "当前网页无法接收剪贴板文本。")
        }
    }

    fun downloadFile(view: WebView, url: String, userAgent: String?, disposition: String?, mime: String?) {
        if (!interactiveNow || pendingDownload != null || webDownload != null) return
        val blob = url.startsWith("blob:")
        if (!sameOrigin(url.removePrefix("blob:"), connection.address)) {
            notify("此链接无法通过当前会话下载。")
            return
        }
        val useWebView = blob || trustStore.load(connection.id) != null
        if (useWebView && (!supportsDocumentScripts || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))) {
            notify("当前 WebView 无法保存此文件。")
            return
        }
        val cookies = if (supportsProfiles) WebViewCompat.getProfile(view).cookieManager else CookieManager.getInstance()
        val type = mime?.substringBefore(';')?.takeIf { '/' in it } ?: "application/octet-stream"
        val authorization = activeCredentials?.let { (username, password) ->
            "Basic " + android.util.Base64.encodeToString("$username:$password".toByteArray(), android.util.Base64.NO_WRAP)
        }
        pendingDownload = RemoteDownload(url, if (useWebView) null else cookies.getCookie(url), userAgent, authorization, useWebView)
        fun chooseDestination(suggestedName: String?) {
            if (!interactiveNow) {
                pendingDownload = null
                return
            }
            val filename = suggestedName?.substringAfterLast('/')?.substringAfterLast('\\')?.take(180)
                ?.takeIf { it.isNotBlank() && it != "." && it != ".." }
                ?: URLUtil.guessFileName(url, disposition, type)
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type)
                .putExtra(Intent.EXTRA_TITLE, filename)
            if (runCatching { saveDownload.launch(intent) }.isFailure) {
                pendingDownload = null
                notify("系统没有可用的文件保存入口。")
            }
        }
        if (blob) {
            view.evaluateJavascript("window.selkiesDeskDownloadName?.(${JSONObject.quote(url)})") { value ->
                val filename = runCatching { org.json.JSONTokener(value).nextValue() as? String }.getOrNull()
                chooseDestination(filename)
            }
        } else {
            chooseDestination(null)
        }
    }

    fun loadAddress() {
        val target = isolatedAddress ?: return
        auth?.cancel()
        auth = null
        attemptedBasic = false
        passwordToSave = null
        activeCredentials = null
        triedCredentials = null
        certificatePrompt?.cancel?.invoke()
        certificatePrompt = null
        remoteClipboard = null
        failure = null
        loading = true
        loadAttempt++
        browserAvailable = true
        browser?.let { view ->
            view.clearSslPreferences()
            configureVideoSettings(view)
            val uri = URI(target)
            if (!uri.scheme.equals("https", ignoreCase = true)) {
                view.loadUrl(target)
                return
            }
            val attempt = loadAttempt
            val expected = trustStore.load(connection.id)?.takeIf { it.origin == configuredOrigin }
            scope.launch {
                val probe = withContext(Dispatchers.IO) {
                    runCatching { probeServerCertificate(uri, expected) }.getOrNull()
                }
                if (loadAttempt != attempt || browser !== view || !loading) return@launch
                val certificate = probe?.presented
                when {
                    probe?.accepted == true -> view.loadUrl(target)
                    certificate != null && supportsProfiles -> {
                        loading = false
                        certificatePrompt = CertificatePrompt(
                            configuredOrigin, certificate.fingerprint, certificate.details,
                            changed = expected != null && expected.fingerprint != certificate.fingerprint,
                            accept = { loadAddress() },
                            cancel = {}
                        )
                    }
                    else -> showFailure("无法验证服务器证书。", retryable = certificate == null)
                }
            }
        }
    }

    val reconnect: () -> Unit = {
        retries = 0
        loadAddress()
    }
    LaunchedEffect(reconnectRequest) {
        if (reconnectRequest != handledReconnect && interactive) reconnect()
        handledReconnect = reconnectRequest
    }
    LaunchedEffect(loading, loadAttempt, preferences.connectTimeout) {
        if (loading) {
            delay(preferences.connectTimeout * 1000L)
            showFailure("连接超时。请检查服务器和网络。", retryable = true)
            browser?.stopLoading()
        }
    }
    val retryDelay = if (failure?.retryable == true) retryDelaySeconds(retries + 1, preferences.retryCount) else null
    val status = when {
        auth != null -> SessionStatus.AUTHENTICATING
        certificatePrompt != null -> SessionStatus.VERIFYING_CERTIFICATE
        retryDelay != null -> SessionStatus.RETRYING
        failure != null -> SessionStatus.FAILED
        loading -> SessionStatus.LOADING
        else -> SessionStatus.LOADED
    }
    LaunchedEffect(status) { statusChanged(status) }
    LaunchedEffect(browser, interactive, status) {
        if (isSelkies && interactive && status == SessionStatus.LOADED) {
            browser?.requestFocus()
        }
    }
    LaunchedEffect(status) {
        if (status == SessionStatus.LOADED) {
            since = since ?: SystemClock.elapsedRealtime()
        } else {
            since = null
        }
    }
    LaunchedEffect(since) {
        while (since != null) {
            elapsed = formatElapsedTime(SystemClock.elapsedRealtime() - since!!)
            delay(1000)
        }
        elapsed = ""
    }
    LaunchedEffect(retryDelay, retries) {
        if (retryDelay != null) {
            delay(retryDelay * 1000L)
            retries++
            loadAddress()
        }
    }

    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().background(colors.background)) {
        if (toolbarVisible) {
            SessionToolbar(
                name = connection.name,
                status = deskString(status.label),
                elapsed = elapsed,
                openConnections = openConnections,
                openEditor = openEditor,
                quickSwitch = quickSwitch,
                enableSessionNotification = enableSessionNotification,
                syncClipboardFromRemote = ::syncClipboardFromRemote,
                syncClipboardToRemote = { browser?.let(::syncClipboardToRemote) },
                toggleFocus = toggleFocus,
                toggleToolbar = toggleToolbar,
                reconnectEnabled = isolatedAddress != null,
                reconnect = reconnect,
                toggleFullscreen = toggleFullscreen,
                close = close
            )
            HorizontalDivider(color = colors.outlineVariant)
        } else if (collapsedToolbar) {
            Surface(color = colors.surface) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(connection.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, translate = false)
                    Text(status.label, style = MaterialTheme.typography.labelSmall)
                    IconButton(onClick = toggleToolbar) {
                        Icon(painterResource(R.drawable.ic_more), deskString("展开会话工具栏"))
                    }
                }
            }
        }
        failure?.let { issue ->
            Surface(color = colors.errorContainer, contentColor = colors.onErrorContainer) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(issue.message, style = MaterialTheme.typography.bodyMedium)
                    if (retryDelay != null) {
                        Text(
                            if (LocalEnglish.current) "Retrying in ${retryDelay}s · Attempt ${retries + 1}" else "${retryDelay} 秒后重连 · 第 ${retries + 1} 次",
                            style = MaterialTheme.typography.bodySmall
                        )
                        TextButton(onClick = { failure = issue.copy(retryable = false) }) { Text("停止自动重连") }
                    }
                }
            }
        }
        val viewport = if (wide && !fullscreen) {
            Modifier.padding(12.dp).clip(MaterialTheme.shapes.medium)
        } else {
            Modifier
        }
        Box(Modifier.weight(1f).fillMaxWidth().then(viewport)) {
            if (isolatedAddress != null && browserAvailable) AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                            WebViewCompat.setProfile(this, webViewProfileName(connection))
                        }
                        this.settings.javaScriptEnabled = true
                        this.settings.domStorageEnabled = true
                        this.settings.allowFileAccess = false
                        this.settings.allowContentAccess = false
                        this.settings.mediaPlaybackRequiresUserGesture = false
                        this.settings.setSupportMultipleWindows(true)
                        if (isSelkies) {
                            isFocusableInTouchMode = true
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                                WebViewCompat.addDocumentStartJavaScript(
                                    this, SELKIES_WEBVIEW_SCRIPT, setOf(configuredOrigin)
                                )
                            }
                        }
                        if (supportsDocumentScripts && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                            WebViewCompat.addWebMessageListener(this, "SelkiesDeskClipboard", setOf(configuredOrigin)) { _, message, origin, main, _ ->
                                if (main && interactiveNow && sameOrigin(origin.toString(), connection.address)) {
                                    remoteClipboard = message.data?.take(256 * 1024)
                                }
                            }
                            WebViewCompat.addDocumentStartJavaScript(this, CLIPBOARD_SCRIPT, setOf(configuredOrigin))
                            WebViewCompat.addWebMessageListener(this, "SelkiesDeskPointer", setOf(configuredOrigin)) { _, _, origin, main, reply ->
                                if (main && interactiveNow && sameOrigin(origin.toString(), connection.address)) {
                                    pointerReply = reply
                                } else reply.postMessage("deny")
                            }
                            WebViewCompat.addDocumentStartJavaScript(this, POINTER_SCRIPT, setOf(configuredOrigin))
                            WebViewCompat.addWebMessageListener(this, WebDownload.BRIDGE, setOf(configuredOrigin)) { source, message, origin, main, reply ->
                                if (main && sameOrigin(origin.toString(), connection.address)) webDownload?.receive(source, message.data, reply)
                            }
                            WebViewCompat.addDocumentStartJavaScript(this, WebDownload.SCRIPT, setOf(configuredOrigin))
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame || sameOrigin(request.url.toString(), connection.address)) {
                                    return false
                                }
                                if (interactiveNow && request.hasGesture() && validExternalAddress(request.url.toString())) {
                                    externalAddress = request.url.toString()
                                } else if (loading) {
                                    showFailure("已阻止跳转到其他站点。")
                                }
                                return true
                            }

                            override fun onPageCommitVisible(view: WebView, url: String) {
                                if (failure == null && auth == null && sameOrigin(url, connection.address)) {
                                    retries = 0
                                    activeCredentials = triedCredentials
                                    passwordToSave?.let { (username, password) ->
                                        if (runCatching { basicAuthVault.save(connection.id, username, password) }.isFailure) {
                                            notify("登录成功，但无法加密保存密码。")
                                        }
                                    }
                                    passwordToSave = null
                                    pageReady()
                                }
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                if (failure == null && auth == null && sameOrigin(url, connection.address)) {
                                    loading = true
                                }
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                loading = false
                                if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                                    WebViewCompat.getProfile(view).cookieManager.flush()
                                }
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame && failure == null) {
                                    showFailure(
                                        "连接失败。请检查地址和网络，然后重连。",
                                        retryableWebError(error.errorCode)
                                    )
                                }
                            }

                            override fun onReceivedHttpError(
                                view: WebView, request: WebResourceRequest, response: WebResourceResponse
                            ) {
                                if (request.isForMainFrame) {
                                    showFailure(if (englishNow && isMagpie) {
                                        "HTTP ${response.statusCode}. Check the Magpie address and access key, then reconnect."
                                    } else if (englishNow) {
                                        "The server returned HTTP ${response.statusCode}."
                                    } else if (isMagpie) {
                                        "服务器返回 HTTP ${response.statusCode}。请检查 Magpie 地址和访问密钥后重连。"
                                    } else {
                                        "服务器返回 HTTP ${response.statusCode}。"
                                    })
                                }
                            }

                            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                                val fingerprint = certificateFingerprint(error)
                                if (sameOrigin(error.url, connection.address) && supportsProfiles && fingerprint != null) {
                                    val stored = trustStore.load(connection.id)
                                    val presented = CertificateTrust(configuredOrigin, fingerprint)
                                    when (certificateTrustDecision(stored, presented)) {
                                        CertificateTrustDecision.TRUSTED -> handler.proceed()
                                        else -> {
                                            loading = false
                                            certificatePrompt?.cancel?.invoke()
                                            certificatePrompt = CertificatePrompt(
                                                configuredOrigin, fingerprint, error.certificate.toString(),
                                                stored?.origin == configuredOrigin,
                                                accept = {
                                                    loading = true
                                                    loadAttempt++
                                                    handler.proceed()
                                                },
                                                cancel = { handler.cancel() }
                                            )
                                        }
                                    }
                                } else {
                                    handler.cancel()
                                    if (sameOrigin(error.url, connection.address)) showFailure("无法验证服务器证书。")
                                }
                            }

                            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                browser = null
                                browserAvailable = false
                                auth?.cancel()
                                auth = null
                                showFailure("远程页面已停止。请重连以恢复会话。")
                                return true
                            }

                            override fun onReceivedHttpAuthRequest(
                                view: WebView, handler: HttpAuthHandler, host: String, realm: String
                            ) {
                                if (!host.equals(URI(connection.address).host, ignoreCase = true) ||
                                    view.url?.let { !sameOrigin(it, connection.address) } == true
                                ) {
                                    handler.cancel()
                                    return
                                }
                                auth?.cancel()
                                val saved = if (attemptedBasic) null else basicAuthVault.load(connection.id)
                                passwordToSave = null
                                if (saved != null) {
                                    attemptedBasic = true
                                    triedCredentials = saved
                                    handler.proceed(saved.first, saved.second)
                                    return
                                }
                                triedCredentials = null
                                activeCredentials = null
                                auth = handler
                                loading = false
                            }
                        }
                        setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                            downloadFile(this, url, userAgent, contentDisposition, mimeType)
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onPermissionRequest(request: PermissionRequest) {
                                val allowed = request.resources.mapNotNull { resource ->
                                    val permission = when (resource) {
                                        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> android.Manifest.permission.CAMERA
                                        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> android.Manifest.permission.RECORD_AUDIO
                                        else -> return@mapNotNull null
                                    }
                                    resource to permission
                                }.toMap()
                                if (!interactiveNow || !sameOrigin(request.origin.toString(), connection.address) ||
                                    allowed.isEmpty() || pendingMedia != null || mediaPrompt != null
                                ) {
                                    request.deny()
                                } else if (allowed.all { (resource, permission) ->
                                    resource in approvedMedia &&
                                        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
                                }) {
                                    request.grant(allowed.keys.toTypedArray())
                                } else {
                                    mediaPrompt = MediaPrompt(request, allowed)
                                }
                            }

                            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                                if (mediaPrompt?.request === request) mediaPrompt = null
                                if (pendingMedia?.request === request) pendingMedia = null
                            }

                            override fun onCreateWindow(view: WebView, dialog: Boolean, userGesture: Boolean, result: android.os.Message): Boolean {
                                if (!interactiveNow || !userGesture) return false
                                val child = WebView(context)
                                child.webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(popup: WebView, request: WebResourceRequest): Boolean {
                                        val target = request.url.toString()
                                        if (request.isForMainFrame && interactiveNow && validExternalAddress(target)) {
                                            externalAddress = target
                                        }
                                        popup.post { popup.destroy() }
                                        return true
                                    }
                                }
                                (result.obj as WebView.WebViewTransport).webView = child
                                result.sendToTarget()
                                return true
                            }

                            override fun onShowFileChooser(
                                view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams
                            ): Boolean {
                                if (!interactiveNow) {
                                    callback.onReceiveValue(null)
                                    return true
                                }
                                pendingFile?.onReceiveValue(null)
                                pendingFile = callback
                                try {
                                    upload.launch(params.createIntent())
                                } catch (_: ActivityNotFoundException) {
                                    pendingFile?.onReceiveValue(null)
                                    pendingFile = null
                                    notify("系统没有可用的文件选择器。")
                                }
                                return true
                            }
                        }
                        browser = this
                        loadAddress()
                    }
                },
                modifier = Modifier.fillMaxSize(),
                update = { view ->
                    val shown = visible && failure == null && certificatePrompt == null
                    view.visibility = if (shown) View.VISIBLE else View.INVISIBLE
                    if (!interactive && view.hasFocus()) view.clearFocus()
                    view.importantForAccessibility = if (interactive && shown) {
                        View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    } else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                },
                onRelease = { view ->
                    auth?.cancel()
                    certificatePrompt?.cancel?.invoke()
                    mediaPrompt?.request?.deny()
                    pendingMedia?.request?.deny()
                    view.clearSslPreferences()
                    pendingFile?.onReceiveValue(null)
                    pendingFile = null
                    view.destroy()
                    cleanProfile()
                }
            )
            if (loading) {
                LinearProgressIndicator(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                    color = colors.primary, trackColor = colors.primaryContainer
                )
            }
            if (interactive && !toolbarVisible) {
                FloatingSessionControls(
                    fullscreen = fullscreen,
                    position = ballPosition,
                    savePosition = moveBall,
                    reconnectEnabled = isolatedAddress != null,
                    reconnect = reconnect,
                    toggleFullscreen = toggleFullscreen,
                    showControls = toggleToolbar,
                    close = close
                )
            }
        }
    }
    auth?.takeIf { interactive }?.let { request ->
        LoginDialog(
            address = connection.address,
            kind = connection.kind,
            defaultUsername = connection.details.username,
            rememberPassword = rememberPassword,
            setRememberPassword = { rememberPassword = it },
            cancel = {
                auth = null
                showFailure("已取消登录。可以重连后重新登录。")
                request.cancel()
            },
            login = { username, password ->
                auth = null
                failure = null
                loading = true
                loadAttempt++
                attemptedBasic = true
                triedCredentials = username to password
                passwordToSave = if (rememberPassword) username to password else null
                if (!rememberPassword) {
                    basicAuthVault.clear(connection.id)
                }
                request.proceed(username, password)
            }
        )
    }
    certificatePrompt?.takeIf { interactive }?.let { prompt ->
        AlertDialog(
            onDismissRequest = {
                certificatePrompt = null
                prompt.cancel()
                showFailure("已拒绝服务器证书。")
            },
            title = { Text(if (prompt.changed) "服务器证书已变更" else "信任服务器证书？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (LocalEnglish.current) "Origin: ${prompt.origin}" else "来源：${prompt.origin}")
                    Text(if (LocalEnglish.current) "Fingerprint: ${prompt.fingerprint}" else "指纹：${prompt.fingerprint}")
                    Text(
                        prompt.details,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text("仅在确认服务器可信后继续。")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    trustStore.save(connection.id, CertificateTrust(prompt.origin, prompt.fingerprint))
                    certificatePrompt = null
                    prompt.accept()
                }) { Text("信任") }
            },
            dismissButton = {
                TextButton(onClick = {
                    certificatePrompt = null
                    prompt.cancel()
                    showFailure("已拒绝服务器证书。")
                }) { Text("拒绝") }
            }
        )
    }
    mediaPrompt?.takeIf { interactive }?.let { prompt ->
        val english = LocalEnglish.current
        val resources = prompt.permissions.values.map {
            deskString(if (it == android.Manifest.permission.CAMERA) "摄像头" else "麦克风", english)
        }.joinToString(if (english) " and " else "、")
        fun denyMedia() {
            mediaPrompt = null
            prompt.request.deny()
        }
        AlertDialog(
            onDismissRequest = ::denyMedia,
            title = { Text(if (english) "Allow this remote session to use the $resources?" else "允许远端使用$resources？") },
            text = { Text(configuredOrigin) },
            confirmButton = {
                TextButton(onClick = {
                    mediaPrompt = null
                    pendingMedia = prompt
                    mediaPermissions.launch(prompt.permissions.values.toTypedArray())
                }) { Text("允许本次会话") }
            },
            dismissButton = { TextButton(onClick = ::denyMedia) { Text("拒绝") } }
        )
    }
    pointerReply?.takeIf { interactive }?.let { reply ->
        fun answer(value: String) {
            pointerReply = null
            runCatching { reply.postMessage(value) }
        }
        AlertDialog(
            onDismissRequest = { answer("deny") },
            title = { Text("允许远端锁定鼠标指针？") },
            text = { Text("$configuredOrigin\n${deskString("允许后，请在远端页面再点一次。")}") },
            confirmButton = { TextButton(onClick = { answer("allow") }) { Text("允许本次会话") } },
            dismissButton = { TextButton(onClick = { answer("deny") }) { Text("拒绝") } }
        )
    }
    externalAddress?.takeIf { interactive }?.let { target ->
        AlertDialog(
            onDismissRequest = { externalAddress = null },
            title = { Text("用系统浏览器打开？") },
            text = { Text(target, maxLines = 4, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(onClick = {
                    externalAddress = null
                    if (runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }.isFailure) {
                        notify("系统没有可用的浏览器。")
                    }
                }) { Text("打开浏览器") }
            },
            dismissButton = { TextButton(onClick = { externalAddress = null }) { Text("取消") } }
        )
    }
}

private val SELKIES_WEBVIEW_SCRIPT = """
    if (window === top) {
        document.addEventListener('DOMContentLoaded', () => {
            const style = document.createElement('style');
            style.textContent = `
                body:has(#overlayInput) aside.sidebar { bottom: 0; height: auto; }
                @media (pointer: coarse) {
                    body:has(#overlayInput) .toggle-handle::after {
                        content: ''; position: absolute; inset: 0 -29px 0 0;
                    }
                }
            `;
            document.head.append(style);
        }, {once: true});
        document.addEventListener('click', event => {
            if (!event.isTrusted || !event.target.closest?.('[data-virtual-keyboard-button]')) return;
            const field = document.getElementById('keyboard-input-assist');
            if (!(field instanceof HTMLInputElement) || !document.getElementById('overlayInput')) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            field.removeAttribute('virtualkeyboardpolicy');
            field.removeAttribute('aria-hidden');
            if (document.activeElement !== field) {
                field.addEventListener('blur', () => field.setAttribute('aria-hidden', 'true'), {once: true});
            }
            field.focus({preventScroll: true});
        }, true);
        document.addEventListener('pointerdown', event => {
            const field = document.activeElement;
            if (event.target.id === 'overlayInput' && field?.id === 'keyboard-input-assist') field.blur();
        }, true);
    }
""".trimIndent()

private fun validExternalAddress(url: String): Boolean = runCatching {
    val address = URI(url)
    address.scheme?.lowercase() in setOf("http", "https") && address.host != null && address.rawUserInfo == null
}.getOrDefault(false)

private suspend fun captureThumbnail(view: WebView, window: android.view.Window?): Bitmap? {
    if (view.width < 2 || view.height < 2 || !view.isAttachedToWindow) return null
    val scale = (320f / maxOf(view.width, view.height)).coerceAtMost(1f)
    val bitmap = Bitmap.createBitmap(
        (view.width * scale).toInt().coerceAtLeast(1), (view.height * scale).toInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888
    )
    if (window != null) {
        val origin = IntArray(2).also(view::getLocationInWindow)
        val area = Rect(origin[0], origin[1], origin[0] + view.width, origin[1] + view.height)
        val copied = suspendCancellableCoroutine { continuation ->
            try {
                PixelCopy.request(window, area, bitmap, { result ->
                    if (continuation.isActive) continuation.resume(result == PixelCopy.SUCCESS)
                    else bitmap.recycle()
                }, Handler(Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                if (continuation.isActive) continuation.resume(false)
                else bitmap.recycle()
            }
        }
        if (copied) return bitmap
    }
    Canvas(bitmap).apply {
        scale(scale, scale)
        view.draw(this)
    }
    return bitmap
}

private val CLIPBOARD_SCRIPT = """
    if (window === top) {
        let incoming;
        const clipboard = navigator.clipboard || {};
        const write = clipboard.writeText?.bind(clipboard);
        const read = clipboard.readText?.bind(clipboard);
        clipboard.writeText = async value => {
            SelkiesDeskClipboard.postMessage(String(value));
            if (write) await write(value).catch(() => {});
        };
        clipboard.readText = async () => incoming ?? (read ? read() : '');
        if (!navigator.clipboard) Object.defineProperty(navigator, 'clipboard', { value: clipboard });
        window.selkiesDeskPaste = value => {
            incoming = value;
            const data = new DataTransfer();
            data.setData('text/plain', value);
            (document.activeElement || document).dispatchEvent(
                new ClipboardEvent('paste', { clipboardData: data, bubbles: true, cancelable: true })
            );
            return true;
        };
    }
""".trimIndent()

private val POINTER_SCRIPT = """
    if (window === top && Element.prototype.requestPointerLock) {
        let allowed = false;
        let asking = false;
        const request = Element.prototype.requestPointerLock;
        SelkiesDeskPointer.onmessage = event => {
            asking = false;
            allowed = event.data === 'allow';
        };
        Element.prototype.requestPointerLock = function (...args) {
            if (allowed) return request.apply(this, args);
            if (!asking) {
                asking = true;
                SelkiesDeskPointer.postMessage('request');
            }
            return Promise.reject(new DOMException('Pointer lock needs session approval', 'NotAllowedError'));
        };
    }
""".trimIndent()

@Composable
private fun SessionToolbar(
    name: String,
    status: String,
    elapsed: String,
    openConnections: () -> Unit,
    openEditor: () -> Unit,
    quickSwitch: () -> Unit,
    enableSessionNotification: () -> Unit,
    syncClipboardFromRemote: () -> Unit,
    syncClipboardToRemote: () -> Unit,
    toggleFocus: () -> Unit,
    toggleToolbar: () -> Unit,
    reconnectEnabled: Boolean,
    reconnect: () -> Unit,
    toggleFullscreen: () -> Unit,
    close: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var options by remember { mutableStateOf(false) }
    Surface(color = colors.surface) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = openConnections) {
                Icon(painterResource(R.drawable.ic_connections), deskString("连接列表"))
            }
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Text(
                    name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, translate = false
                )
                Text(
                    if (elapsed.isEmpty()) status else "$status · $elapsed",
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant
                )
            }
            IconButton(onClick = reconnect, enabled = reconnectEnabled) {
                Icon(painterResource(R.drawable.ic_refresh), deskString("重连"), tint = colors.onSurfaceVariant)
            }
            IconButton(onClick = toggleFullscreen) {
                Icon(painterResource(R.drawable.ic_fullscreen), deskString("全屏"), tint = colors.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { options = true }) {
                    Icon(painterResource(R.drawable.ic_more), deskString("会话选项"))
                }
                androidx.compose.material3.DropdownMenu(expanded = options, onDismissRequest = { options = false }) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text("快速切换") }, onClick = {
                        options = false
                        quickSwitch()
                    })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("编辑连接") }, onClick = {
                        options = false
                        openEditor()
                    })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("远端剪贴板 → 本机") }, onClick = {
                        options = false
                        syncClipboardFromRemote()
                    })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("本机剪贴板 → 远端") }, onClick = {
                        options = false
                        syncClipboardToRemote()
                    })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("在通知栏显示会话") }, onClick = {
                        options = false
                        enableSessionNotification()
                    })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("专注模式") }, onClick = {
                        options = false
                        toggleFocus()
                    })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("隐藏工具栏") }, onClick = {
                        options = false
                        toggleToolbar()
                    })
                }
            }
            IconButton(
                onClick = close,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = colors.errorContainer, contentColor = colors.onErrorContainer
                )
            ) {
                Icon(painterResource(R.drawable.ic_disconnect), deskString("断开"))
            }
        }
    }
}

@Composable
private fun LoginDialog(
    address: String,
    kind: ConnectionKind,
    defaultUsername: String,
    rememberPassword: Boolean,
    setRememberPassword: (Boolean) -> Unit,
    cancel: () -> Unit,
    login: (String, String) -> Unit
) {
    var username by remember(defaultUsername) { mutableStateOf(defaultUsername) }
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(if (kind.opensInTab) "登录 ${kind.label}" else "登录远程桌面") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    address, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (address.startsWith("http://", true)) {
                    Text("当前使用 HTTP，登录信息不会加密。", color = MaterialTheme.colorScheme.error)
                }
                OutlinedTextField(
                    value = username, onValueChange = { username = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("用户名") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (username.isNotBlank()) login(username, password)
                    })
                )
                ConnectionOption("记住密码（Android Keystore 加密）", rememberPassword, setRememberPassword)
            }
        },
        confirmButton = { TextButton(enabled = username.isNotBlank(), onClick = { login(username, password) }) { Text("登录") } },
        dismissButton = { TextButton(onClick = cancel) { Text("取消") } }
    )
}

private fun formatElapsedTime(durationMillis: Long): String {
    val totalSeconds = durationMillis / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
    } else {
        "%02d:%02d".format(Locale.US, minutes, seconds)
    }
}
