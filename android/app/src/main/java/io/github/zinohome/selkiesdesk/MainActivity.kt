package io.github.zinohome.selkiesdesk

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.Window
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val settingsStore by lazy { SettingsStore(this) }
    private var currentSettings by mutableStateOf(defaultAppSettings())
    private var shortcutActions: (ShortcutCommand) -> Boolean = { false }
    private val handledKeys = mutableSetOf<Int>()
    private var returnRequest by mutableIntStateOf(0)

    private fun handleShortcut(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP) return handledKeys.remove(event.keyCode)
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (event.keyCode in handledKeys) return true
        val command = matchShortcut(event, currentSettings.copy(passSystemKeys = false)) ?: return false
        if (shortcutActions(command)) {
            handledKeys.add(event.keyCode)
            return true
        }
        return false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == RETURN_TO_SESSION) returnRequest++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val callback = window.callback
        window.callback = object : Window.Callback by callback {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                handleShortcut(event) || callback.dispatchKeyEvent(event)
        }
        val store = ConnectionStore(this)
        store.cleanProfiles()
        currentSettings = settingsStore.load()
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        setContent {
            val english = when (currentSettings.language) {
                LanguageMode.SYSTEM -> LocalConfiguration.current.locales[0].language != "zh"
                LanguageMode.ZH -> false
                LanguageMode.EN -> true
            }
            val dark = when (currentSettings.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            SideEffect {
                insets.isAppearanceLightStatusBars = !dark
                insets.isAppearanceLightNavigationBars = !dark
            }
            CompositionLocalProvider(LocalEnglish provides english) {
                DeskTheme(theme = currentSettings.theme) {
                    Surface(Modifier.fillMaxSize()) {
                        Desk(
                            store,
                            settings = currentSettings,
                            saveSettings = {
                                currentSettings = it
                                settingsStore.save(it)
                                if (!it.thumbnails) ThumbnailStore(this).clear()
                            },
                            returnRequest = returnRequest,
                            setShortcutActions = { shortcutActions = it },
                            setImmersive = { fullscreen ->
                                if (fullscreen) insets.hide(WindowInsetsCompat.Type.systemBars())
                                else insets.show(WindowInsetsCompat.Type.systemBars())
                            }
                        )
                    }
                }
            }
        }
    }
}

internal fun useTwoPanes(widthDp: Float, heightDp: Int): Boolean = widthDp >= 720 && heightDp >= 480

@Composable
private fun Desk(
    store: ConnectionStore,
    settings: AppSettings,
    saveSettings: (AppSettings) -> Unit,
    returnRequest: Int,
    setShortcutActions: ((ShortcutCommand) -> Boolean) -> Unit,
    setImmersive: (Boolean) -> Unit
) {
    var connections by remember { mutableStateOf(store.load()) }
    var rememberedTabs by remember { mutableStateOf(store.loadTabs()) }
    var openTabs by rememberSaveable { mutableStateOf<List<String>>(arrayListOf()) }
    val statuses = remember { mutableStateMapOf<String, SessionStatus>() }
    val thumbnailVersions = remember { mutableStateMapOf<String, Int>() }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var browsingConnections by rememberSaveable { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var focused by rememberSaveable { mutableStateOf(false) }
    var showSidebar by rememberSaveable { mutableStateOf(true) }
    var showToolbar by rememberSaveable { mutableStateOf(true) }
    var launched by rememberSaveable { mutableStateOf(false) }
    var preferences by remember { mutableStateOf(store.loadSessionPreferences()) }
    var collapsedGroups by remember { mutableStateOf(store.loadCollapsedGroups()) }
    var enterFullscreenAfterLoad by rememberSaveable { mutableStateOf(false) }
    var enterFocusAfterLoad by rememberSaveable { mutableStateOf(false) }
    var reconnectRequest by rememberSaveable { mutableIntStateOf(0) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var configOpen by rememberSaveable { mutableStateOf(false) }
    var settingsTab by rememberSaveable { mutableIntStateOf(0) }
    var switcherOpen by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var ballPosition by remember { mutableStateOf(store.loadBall()) }
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val active = connections.find { it.id == selected }
    val displayed = active.takeUnless { browsingConnections }
    val immersive = fullscreen && displayed != null
    val modal = editing != null || deleting != null || configOpen || switcherOpen
    val systemSession = active ?: connections.find { it.id == openTabs.lastOrNull() }
    val savedTabs = rememberedTabs.filter { id -> connections.any { it.id == id && it.kind == ConnectionKind.MAGPIE } }
    val restorable = savedTabs.filterNot(openTabs::contains)

    fun saveTabs(tabs: List<String>) {
        rememberedTabs = normalizeMagpieTabs(tabs)
        store.saveTabs(rememberedTabs)
    }

    fun select(id: String?, enterFullscreen: Boolean = false, enterFocus: Boolean = false) {
        browsingConnections = false
        if (id == selected) return
        if (active?.kind == ConnectionKind.SELKIES) statuses.remove(active.id)
        selected = id
        fullscreen = false
        focused = false
        enterFullscreenAfterLoad = enterFullscreen
        enterFocusAfterLoad = enterFocus
    }

    fun close(id: String) {
        val next = nextMagpieTab(openTabs, id)
        openTabs = ArrayList(openTabs.filterNot { it == id })
        saveTabs(savedTabs.filterNot { it == id })
        if (id == selected) select(next)
        statuses.remove(id)
    }

    fun open(connection: Connection) {
        focus.clearFocus()
        if (connection.kind == ConnectionKind.MAGPIE && connection.id !in openTabs) {
            if (openTabs.size >= MAGPIE_TAB_LIMIT) {
                Toast.makeText(context, "最多打开 $MAGPIE_TAB_LIMIT 个 Magpie 标签", Toast.LENGTH_SHORT).show()
                return
            }
            openTabs = ArrayList(openTabs + connection.id)
            saveTabs(openTabs + savedTabs)
        }
        val loadingNewPage = statuses[connection.id] != SessionStatus.LOADED
        select(connection.id, connection.openFullscreen && loadingNewPage, preferences.autoFocus && loadingNewPage)
    }

    fun toggleFullscreen() {
        enterFullscreenAfterLoad = false
        enterFocusAfterLoad = false
        fullscreen = !fullscreen
    }

    val enableSessionNotification = sessionNotification(
        systemSession, deskString(statuses[systemSession?.id]?.label ?: SessionStatus.LOADING.label)
    ) { systemSession?.let { close(it.id) } }
    LaunchedEffect(returnRequest) {
        if (returnRequest > 0) systemSession?.let(::open)
    }
    var availableUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
    var verifiedUpdate by remember { mutableStateOf<java.io.File?>(null) }
    var showUpdate by remember { mutableStateOf(false) }
    LaunchedEffect(settings.updateMode) {
        availableUpdate = null
        verifiedUpdate = null
        showUpdate = false
        if (settings.updateMode != UpdateMode.OFF) {
            val manager = UpdateManager(context)
            val release = withContext(Dispatchers.IO) { runCatching { manager.latest(BuildConfig.VERSION_NAME) }.getOrNull() }
            if (release != null) {
                if (settings.updateMode == UpdateMode.AUTO) {
                    verifiedUpdate = withContext(Dispatchers.IO) { runCatching { manager.download(release) }.getOrNull() }
                }
                availableUpdate = release
                showUpdate = true
            }
        }
    }
    if (showUpdate && active == null && !modal) {
        AlertDialog(
            onDismissRequest = { showUpdate = false },
            title = { Text("有新版可用") },
            text = { Text("Selkies Desk ${availableUpdate?.version}") },
            confirmButton = {
                TextButton(onClick = {
                    showUpdate = false
                    settingsTab = 4
                    configOpen = true
                }) { Text("查看更新") }
            },
            dismissButton = { TextButton(onClick = { showUpdate = false }) { Text("稍后") } }
        )
    }

    LaunchedEffect(Unit) {
        if (!launched) {
            launched = true
            connections.firstOrNull { it.details.autoConnect }?.let(::open)
        }
    }
    BackHandler(enabled = active != null && !modal) {
        when {
            browsingConnections -> {
                focus.clearFocus()
                browsingConnections = false
            }
            fullscreen -> fullscreen = false
            focused || !showToolbar -> {
                focused = false
                showToolbar = true
            }
            active?.kind == ConnectionKind.SELKIES -> browsingConnections = true
            else -> select(null)
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().then(if (immersive) Modifier else Modifier.safeDrawingPadding())
    ) {
        val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp().value }
        val wide = useTwoPanes(maxWidth.value, height.toInt())
        SideEffect {
            setImmersive(immersive)
            setShortcutActions { command ->
                if (modal || (displayed != null && settings.passSystemKeys)) {
                    false
                } else {
                    when (command) {
                        ShortcutCommand.NEW -> { editing = ""; true }
                        ShortcutCommand.SWITCHER -> { switcherOpen = true; true }
                        ShortcutCommand.SETTINGS -> { settingsTab = 0; configOpen = true; true }
                        ShortcutCommand.RECONNECT -> {
                            if (displayed == null) false else {
                                reconnectRequest++
                                true
                            }
                        }
                        ShortcutCommand.SIDEBAR -> {
                            if (!wide) false else {
                                showSidebar = !showSidebar
                                true
                            }
                        }
                        ShortcutCommand.TOOLBAR -> {
                            if (displayed == null) false else {
                                showToolbar = !showToolbar
                                true
                            }
                        }
                        ShortcutCommand.FOCUS -> {
                            if (displayed == null) false else {
                                focused = !focused
                                true
                            }
                        }
                        ShortcutCommand.FULLSCREEN -> {
                            if (displayed == null) false else {
                                toggleFullscreen()
                                true
                            }
                        }
                    }
                }
            }
        }
        val sidebarVisible = !immersive && (displayed == null || wide && showSidebar && !focused)
        val sidebar: @Composable (Modifier) -> Unit = { sidebarModifier ->
            ConnectionList(
                connections = connections,
                active = active,
                statuses = statuses,
                thumbnails = settings.thumbnails,
                thumbnailVersions = thumbnailVersions,
                search = search,
                changeSearch = { search = it },
                collapsedGroups = collapsedGroups,
                toggleGroup = { group ->
                    collapsedGroups = if (group in collapsedGroups) collapsedGroups - group else collapsedGroups + group
                    store.saveCollapsedGroups(collapsedGroups)
                },
                open = ::open,
                create = { editing = "" },
                settings = { settingsTab = 0; configOpen = true },
                edit = { editing = it.id },
                resumeSession = if (browsingConnections && active != null) {{ open(active) }} else null,
                restoreTabs = if (restorable.isEmpty()) null else {{
                    openTabs = ArrayList(normalizeMagpieTabs(openTabs + restorable))
                    select(openTabs.lastOrNull())
                }},
                openTabs = if (active?.kind == ConnectionKind.MAGPIE) 0 else openTabs.size,
                showTabs = { select(openTabs.lastOrNull()) },
                modifier = sidebarModifier
            )
        }
        Row(Modifier.fillMaxSize()) {
            if (sidebarVisible && wide) {
                sidebar(Modifier.width(320.dp))
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            val tabs = openTabs.mapNotNull { id -> connections.find { it.id == id } }
            val sessions = if (active?.kind == ConnectionKind.SELKIES) tabs + active else tabs
            Column(
                Modifier.weight(1f).fillMaxSize()
            ) {
                if (displayed?.kind == ConnectionKind.MAGPIE && !immersive && !focused && showToolbar) {
                    MagpieTabStrip(tabs, displayed.id, statuses, ::open, ::close) { select(null) }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (displayed == null && wide) {
                        val hint = if (connections.isEmpty()) "添加 Selkies 或 Magpie 连接后即可打开桌面。" else "从连接列表选择要打开的桌面。"
                        EmptyPane("远程桌面", hint)
                    }
                    for (session in sessions) {
                        key(session.id, session.kind, session.address, session.encryptedQuery) {
                            val address = remember { runCatching { store.openAddress(session) }.getOrNull() }
                            val visible = displayed?.id == session.id
                            RemoteDesktop(
                                connection = session,
                                address = address,
                                settings = settings,
                                visible = visible,
                                interactive = visible && !modal,
                                fullscreen = visible && immersive,
                                toolbarVisible = visible && !immersive && !focused && showToolbar,
                                collapsedToolbar = visible && !immersive && !focused && !showToolbar,
                                wide = wide,
                                preferences = preferences,
                                reconnectRequest = reconnectRequest,
                                ballPosition = ballPosition,
                                moveBall = { position ->
                                    ballPosition = position
                                    store.saveBall(position)
                                },
                                openConnections = {
                                    when {
                                        wide -> showSidebar = !showSidebar
                                        session.kind == ConnectionKind.SELKIES -> browsingConnections = true
                                        else -> select(null)
                                    }
                                },
                                openEditor = { editing = session.id },
                                quickSwitch = { switcherOpen = true },
                                enableSessionNotification = enableSessionNotification,
                                toggleFocus = { focused = !focused },
                                toggleToolbar = {
                                    if (focused) focused = false
                                    else showToolbar = !showToolbar
                                },
                                toggleFullscreen = ::toggleFullscreen,
                                onStatus = { statuses[session.id] = it },
                                onThumbnailSaved = { thumbnailVersions[session.id] = (thumbnailVersions[session.id] ?: 0) + 1 },
                                onPageReady = {
                                    if (selected == session.id) {
                                        if (enterFullscreenAfterLoad) fullscreen = true
                                        else if (enterFocusAfterLoad) focused = true
                                        enterFullscreenAfterLoad = false
                                        enterFocusAfterLoad = false
                                    }
                                },
                                close = { close(session.id) },
                                cleanProfile = store::cleanProfiles,
                                modifier = Modifier.matchParentSize().layout { measurable, constraints ->
                                    val child = measurable.measure(constraints)
                                    layout(child.width, child.height) {
                                        if (visible) child.placeRelative(0, 0)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
        if (sidebarVisible && !wide) sidebar(Modifier.fillMaxSize())
    }

    editing?.let { id ->
        val existing = connections.find { it.id == id }
        EditConnection(
            existing = existing,
            dismiss = { editing = null },
            delete = {
                deleting = existing?.id
                editing = null
            },
            resetSession = { if (existing != null) close(existing.id) },
            save = { name, address, kind, keepQuery, openFullscreen, details ->
                runCatching {
                    require(existing != null || connections.size < CONNECTION_LIMIT)
                    val entry = store.edit(existing, name, address, kind, keepQuery, openFullscreen, details)
                    if (existing != null && (existing.kind != entry.kind || existing.address != entry.address)) {
                        store.forgetProfile(existing)
                        BasicAuthVault(context).clear(existing.id)
                        CertificateTrustStore(context).revoke(existing.id)
                        ThumbnailStore(context).delete(existing.id)
                        thumbnailVersions.remove(existing.id)
                    }
                    if (existing != null && (existing.kind != entry.kind || existing.address != entry.address ||
                            existing.encryptedQuery != entry.encryptedQuery || existing.details.username != entry.details.username)
                    ) close(existing.id)
                    val updated = connections.map {
                        when {
                            it.id == entry.id -> entry
                            details.autoConnect && it.details.autoConnect -> it.copy(details = it.details.copy(autoConnect = false))
                            else -> it
                        }
                    }
                    connections = if (existing == null) updated + entry else updated
                    store.write(connections)
                    if (existing == null) search = ""
                    editing = null
                }.isSuccess
            }
        )
    }
    deleting?.let { id ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除连接？") },
            text = { Text(connections.find { it.id == id }?.name.orEmpty()) },
            confirmButton = {
                TextButton(onClick = {
                    val removed = connections.find { it.id == id }
                    if (removed != null) store.forgetProfile(removed)
                    BasicAuthVault(context).clear(id)
                    CertificateTrustStore(context).revoke(id)
                    ThumbnailStore(context).delete(id)
                    thumbnailVersions.remove(id)
                    close(id)
                    connections = connections.filterNot { it.id == id }
                    store.write(connections)
                    store.cleanProfiles()
                    deleting = null
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } }
        )
    }
    if (configOpen) {
        SettingsDialog(
            settings = settings,
            saveSettings = saveSettings,
            connections = connections,
            preferences = preferences,
            savePreferences = {
                store.saveSessionPreferences(it)
                preferences = it
            },
            dismiss = { configOpen = false },
            add = { imported ->
                val updated = ConnectionConfig.add(connections, imported)
                store.write(updated)
                connections = updated
                search = ""
            },
            currentVersion = BuildConfig.VERSION_NAME,
            initialTab = settingsTab,
            availableUpdate = availableUpdate,
            verifiedUpdate = verifiedUpdate
        )
    }
    if (switcherOpen) {
        QuickSwitchDialog(connections, dismiss = { switcherOpen = false }, select = {
            switcherOpen = false
            open(it)
        })
    }
}

@Composable
private fun QuickSwitchDialog(connections: List<Connection>, dismiss: () -> Unit, select: (Connection) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    val results = connections.filter { it.matches(search) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("快速切换") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    search, { search = it }, Modifier.fillMaxWidth(), label = { Text("按名称、地址或分组搜索") },
                    singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { results.firstOrNull()?.let(select) })
                )
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(results, key = { it.id }) { connection ->
                        TextButton(onClick = { select(connection) }) {
                            Text(connection.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } }
    )
}

@Composable
private fun MagpieTabStrip(
    tabs: List<Connection>,
    activeId: String,
    statuses: Map<String, SessionStatus>,
    select: (Connection) -> Unit,
    close: (String) -> Unit,
    openConnections: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    val selected = tabs.firstOrNull { it.id == activeId }
    Row(
        Modifier.fillMaxWidth().background(colors.surface).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = openConnections) {
            Icon(painterResource(R.drawable.ic_add), "从连接列表打开 Magpie 标签")
        }
        Row(
            Modifier.weight(1f).horizontalScroll(scroll).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            tabs.forEach { tab ->
                val current = tab == selected
                val bringIntoView = remember(tab.id) { BringIntoViewRequester() }
                LaunchedEffect(current, bringIntoView) {
                    if (current) bringIntoView.bringIntoView()
                }
                Surface(
                    modifier = Modifier.bringIntoViewRequester(bringIntoView),
                    shape = MaterialTheme.shapes.medium,
                    color = if (current) colors.primaryContainer else colors.surfaceContainer
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            selected = current, onClick = { select(tab) },
                            shape = MaterialTheme.shapes.medium, color = Color.Transparent,
                            modifier = Modifier.semantics {
                                contentDescription = "切换到 ${tab.name}，${statuses[tab.id]?.label ?: "正在连接"}"
                            }
                        ) {
                            Row(
                                Modifier.heightIn(min = 48.dp).padding(start = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusDot(statuses[tab.id] ?: SessionStatus.LOADING)
                                Text(tab.name, Modifier.widthIn(max = 120.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, translate = false)
                            }
                        }
                        IconButton(onClick = { close(tab.id) }) {
                            Icon(painterResource(R.drawable.ic_close), "关闭标签 ${tab.name}", Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusDot(status: SessionStatus) {
    val colors = MaterialTheme.colorScheme
    val color = when (status) {
        SessionStatus.LOADED -> colors.primary
        SessionStatus.FAILED -> colors.error
        else -> colors.tertiary
    }
    Spacer(Modifier.size(8.dp).background(color, androidx.compose.foundation.shape.CircleShape))
}

@Composable
private fun ConnectionList(
    connections: List<Connection>,
    active: Connection?,
    statuses: Map<String, SessionStatus>,
    thumbnails: Boolean,
    thumbnailVersions: Map<String, Int>,
    search: String,
    changeSearch: (String) -> Unit,
    collapsedGroups: Set<String>,
    toggleGroup: (String) -> Unit,
    open: (Connection) -> Unit,
    create: () -> Unit,
    settings: () -> Unit,
    edit: (Connection) -> Unit,
    resumeSession: (() -> Unit)?,
    restoreTabs: (() -> Unit)?,
    openTabs: Int,
    showTabs: () -> Unit,
    modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    val visibleConnections = connections.filter { it.matches(search) }
    val groups = visibleConnections.groupBy { it.details.group }
    val showGroupHeaders = connections.map { it.details.group }.distinct().size > 1
    val focus = LocalFocusManager.current
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Row(
                    Modifier.padding(top = 18.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(painterResource(R.drawable.desk_icon), null, Modifier.size(32.dp))
                    Text("Selkies Desk", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = settings) {
                        Icon(painterResource(R.drawable.ic_more), deskString("连接配置"))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "连接", Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold
                    )
                    Button(
                        onClick = create, modifier = Modifier.heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("新建连接")
                    }
                }
            }
            if (connections.isNotEmpty()) {
                item {
                    if (resumeSession != null) {
                        TextButton(onClick = resumeSession, modifier = Modifier.fillMaxWidth()) {
                            Text("返回当前会话")
                        }
                    }
                    if (restoreTabs != null || openTabs > 0) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (restoreTabs != null) TextButton(onClick = restoreTabs) { Text("恢复 Magpie 标签") }
                            if (openTabs > 0) TextButton(onClick = showTabs) {
                                Text(if (LocalEnglish.current) "Open tabs ($openTabs)" else "打开的标签 ($openTabs)")
                            }
                        }
                    }
                    OutlinedTextField(
                        value = search, onValueChange = changeSearch, label = { Text("搜索连接") },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        shape = MaterialTheme.shapes.medium, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        trailingIcon = if (search.isEmpty()) null else {
                            { TextButton(onClick = { changeSearch("") }) { Text("清除") } }
                        }
                    )
                }
            }
            if (visibleConnections.isEmpty()) {
                item {
                    Surface(color = colors.background, shape = MaterialTheme.shapes.large) {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 38.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (connections.isEmpty()) {
                                EmptyPane("还没有连接", "添加 Selkies 或 Magpie 服务。")
                            } else {
                                EmptyPane("没有匹配的连接", "试试连接名称、地址或类型。")
                            }
                        }
                    }
                }
            }
            groups.forEach { (group, groupConnections) ->
                val collapsed = search.isBlank() && showGroupHeaders && group in collapsedGroups
                if (showGroupHeaders) item(key = "group:$group") {
                    val name = group.ifEmpty { "未分组" }
                    val groupActive = groupConnections.any { it.id == active?.id }
                    TextButton(onClick = { toggleGroup(group) }, enabled = search.isBlank()) {
                        if (collapsed && groupActive) {
                            StatusDot(statuses[active?.id] ?: SessionStatus.LOADING)
                            Spacer(Modifier.width(8.dp))
                        }
                        val arrow = if (collapsed) "▸" else "▾"
                        Text("$arrow $name (${groupConnections.size})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!collapsed) items(groupConnections, key = { it.id }) { connection ->
                    ConnectionRow(
                        connection = connection,
                        selected = connection.id == active?.id,
                        status = statuses[connection.id],
                        thumbnails = thumbnails,
                        thumbnailVersion = thumbnailVersions[connection.id] ?: 0,
                        open = { open(connection) },
                        edit = { edit(connection) }
                    )
                }
            }
            item { Spacer(Modifier.size(12.dp)) }
        }
    }
}

@Composable
private fun ConnectionRow(
    connection: Connection,
    selected: Boolean,
    status: SessionStatus?,
    thumbnails: Boolean,
    thumbnailVersion: Int,
    open: () -> Unit,
    edit: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val thumbnail by produceState<android.graphics.Bitmap?>(null, connection.id, thumbnails, thumbnailVersion) {
        value = if (thumbnails) withContext(Dispatchers.IO) { ThumbnailStore(context).load(connection.id) } else null
    }
    val foreground = if (selected) colors.onPrimaryContainer else colors.onSurface
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) colors.primaryContainer else colors.surfaceContainer,
        contentColor = foreground
    ) {
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                selected = selected, onClick = open, modifier = Modifier.weight(1f),
                shape = MaterialTheme.shapes.medium, color = Color.Transparent, contentColor = foreground
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = if (selected) colors.surface else colors.surfaceVariant,
                        contentColor = colors.primary, shape = MaterialTheme.shapes.small
                    ) {
                        val preview = thumbnail.takeIf { thumbnails }
                        if (preview != null) {
                            Image(
                                bitmap = preview.asImageBitmap(),
                                contentDescription = "${connection.name} 的上次会话",
                                modifier = Modifier.size(40.dp).padding(2.dp),
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop
                            )
                        } else {
                            Icon(painterResource(R.drawable.ic_monitor), null, Modifier.size(40.dp).padding(10.dp))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            connection.name, maxLines = 1, overflow = TextOverflow.Ellipsis, translate = false,
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "${connection.kind.label} · ${connection.address}",
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                        )
                        if (connection.details.notes.isNotBlank()) {
                            Text(
                                connection.details.notes, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                            )
                        }
                        if (status != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusDot(status)
                                Text(status.label, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            IconButton(onClick = edit) {
                Icon(painterResource(R.drawable.ic_edit), "编辑 ${connection.name}", tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun EmptyPane(title: String, hint: String) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            modifier = Modifier.padding(bottom = 4.dp),
            color = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
            shape = MaterialTheme.shapes.large
        ) {
            Icon(painterResource(R.drawable.ic_monitor), null, Modifier.size(60.dp).padding(16.dp))
        }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(hint, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun EditConnection(
    existing: Connection?,
    dismiss: () -> Unit,
    delete: () -> Unit,
    resetSession: () -> Unit,
    save: (String, String, ConnectionKind, Boolean, Boolean, ConnectionDetails) -> Boolean
) {
    val context = LocalContext.current
    val authVault = remember { BasicAuthVault(context) }
    val trustStore = remember { CertificateTrustStore(context) }
    var hasSavedPassword by remember(existing?.id) { mutableStateOf(existing?.let { authVault.isSaved(it.id) } == true) }
    var hasTrustedCertificate by remember(existing?.id) { mutableStateOf(existing?.let { trustStore.load(it.id) != null } == true) }
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var address by remember { mutableStateOf(existing?.address.orEmpty()) }
    var kind by rememberSaveable { mutableStateOf(existing?.kind ?: ConnectionKind.SELKIES) }
    var keepQuery by rememberSaveable { mutableStateOf(true) }
    var openFullscreen by rememberSaveable { mutableStateOf(existing?.openFullscreen ?: false) }
    var group by rememberSaveable { mutableStateOf(existing?.details?.group.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(existing?.details?.notes.orEmpty()) }
    var username by rememberSaveable { mutableStateOf(existing?.details?.username.orEmpty()) }
    var autoConnect by rememberSaveable { mutableStateOf(existing?.details?.autoConnect ?: false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var invalid by rememberSaveable { mutableStateOf(false) }
    var storageError by rememberSaveable { mutableStateOf(false) }
    val isMagpie = kind == ConnectionKind.MAGPIE
    val addressLabel = if (isMagpie) "Magpie 地址" else "Selkies 地址"
    val preservesStoredKey = isMagpie && existing?.encryptedQuery != null &&
        normalizeAddress(address, allowKey = true) == existing.address
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (existing == null) "新建连接" else "编辑连接") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ConnectionKind.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = option == kind,
                            onClick = {
                                kind = option
                                invalid = false
                                storageError = false
                            },
                            shape = SegmentedButtonDefaults.itemShape(index, ConnectionKind.entries.size)
                        ) { Text(option.label) }
                    }
                }
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(80) }, label = { Text("连接名称") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = {
                        address = it
                        invalid = false
                        storageError = false
                    },
                    label = { Text(addressLabel) }, singleLine = true, isError = invalid || storageError,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    supportingText = {
                        when {
                            storageError -> Text("无法保存连接。请检查连接数量和访问密钥。")
                            invalid && isMagpie -> Text("请输入有效的 HTTP(S) 地址，可带一个非空的 k 参数。")
                            invalid -> Text("请输入有效的网址，用户名和密码请在连接后填写。")
                            isMagpie && address.trimStart().startsWith("http://", ignoreCase = true) ->
                                Text("HTTP 会明文传输访问密钥，请仅在可信网络使用。")
                            address.trimStart().startsWith("http://", ignoreCase = true) -> Text("HTTP 不加密，请仅在可信网络使用。")
                            isMagpie -> Text("默认使用 HTTPS，可粘贴带 k 参数的链接。")
                            else -> Text("默认使用 HTTPS")
                        }
                    }
                )
                if (preservesStoredKey) {
                    ConnectionOption("保留已保存的访问密钥", keepQuery) { keepQuery = it }
                }
                ConnectionOption("连接后进入全屏", openFullscreen) { openFullscreen = it }
                TextButton(onClick = { showDetails = !showDetails }) {
                    Text(if (showDetails) "收起连接选项" else "更多连接选项")
                }
                if (showDetails) {
                    OutlinedTextField(group, { group = it.take(60) }, Modifier.fillMaxWidth(),
                        label = { Text("分组") }, singleLine = true)
                    OutlinedTextField(username, { username = it.take(200) }, Modifier.fillMaxWidth(),
                        label = { Text("默认用户名") }, singleLine = true)
                    OutlinedTextField(notes, { notes = it.take(1000) }, Modifier.fillMaxWidth(),
                        label = { Text("备注") }, maxLines = 3)
                    ConnectionOption("启动应用时自动连接", autoConnect) { autoConnect = it }
                }
                if (existing != null) TextButton(onClick = delete) {
                    Text("删除连接", color = MaterialTheme.colorScheme.error)
                }
                if (hasSavedPassword) {
                    TextButton(onClick = {
                        existing?.let { authVault.clear(it.id) }
                        resetSession()
                        hasSavedPassword = false
                    }) { Text("清除已保存密码") }
                }
                if (hasTrustedCertificate) {
                    TextButton(onClick = {
                        existing?.let { trustStore.revoke(it.id) }
                        resetSession()
                        hasTrustedCertificate = false
                    }) { Text("撤销证书信任") }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val normalized = normalizeAddress(address, allowKey = isMagpie)
                if (normalized == null) {
                    invalid = true
                } else {
                    storageError = !save(
                        name.trim(), normalized, kind, keepQuery, openFullscreen,
                        ConnectionDetails(group.trim(), notes, username.trim(), autoConnect)
                    )
                }
            }) { Text("保存连接") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } }
    )
}

@Composable
internal fun ConnectionOption(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
