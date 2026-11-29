package io.github.zinohome.selkiesdesk

import android.view.KeyEvent

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色");

    override fun toString() = label
}

enum class LanguageMode(val label: String) {
    SYSTEM("跟随系统"),
    ZH("简体中文"),
    EN("English");

    override fun toString() = label
}

enum class UpdateMode(val label: String) {
    AUTO("自动下载"),
    NOTIFY("仅提醒"),
    OFF("关闭自动检查");

    override fun toString() = label
}

enum class ShortcutCommand(val label: String) {
    NEW("新建连接"),
    SWITCHER("快速切换"),
    SETTINGS("设置"),
    RECONNECT("重连"),
    SIDEBAR("侧栏"),
    TOOLBAR("工具栏"),
    FOCUS("专注模式"),
    FULLSCREEN("全屏")
}

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val language: LanguageMode = LanguageMode.SYSTEM,
    val updateMode: UpdateMode = UpdateMode.AUTO,
    val thumbnails: Boolean = true,
    val passSystemKeys: Boolean = false,
    val video: VideoSettings = VideoSettings(),
    val shortcuts: Map<ShortcutCommand, ShortcutBinding> = defaultShortcuts()
)

fun defaultAppSettings(): AppSettings = AppSettings()

fun matchShortcut(event: KeyEvent, settings: AppSettings): ShortcutCommand? {
    if (settings.passSystemKeys) return null
    return settings.shortcuts.entries.firstOrNull { (_, binding) ->
        binding.keyCode == event.keyCode &&
            binding.ctrl == event.isCtrlPressed &&
            binding.alt == event.isAltPressed &&
            binding.shift == event.isShiftPressed &&
            binding.meta == event.isMetaPressed
    }?.key
}

fun defaultShortcuts(): Map<ShortcutCommand, ShortcutBinding> = mapOf(
    ShortcutCommand.NEW to ShortcutBinding(KeyEvent.KEYCODE_N, ctrl = true, alt = true),
    ShortcutCommand.SWITCHER to ShortcutBinding(KeyEvent.KEYCODE_K, ctrl = true, alt = true),
    ShortcutCommand.SETTINGS to ShortcutBinding(KeyEvent.KEYCODE_COMMA, ctrl = true, alt = true),
    ShortcutCommand.RECONNECT to ShortcutBinding(KeyEvent.KEYCODE_R, ctrl = true, alt = true),
    ShortcutCommand.SIDEBAR to ShortcutBinding(KeyEvent.KEYCODE_B, ctrl = true, alt = true),
    ShortcutCommand.TOOLBAR to ShortcutBinding(KeyEvent.KEYCODE_H, ctrl = true, alt = true),
    ShortcutCommand.FOCUS to ShortcutBinding(KeyEvent.KEYCODE_ENTER, ctrl = true, alt = true),
    ShortcutCommand.FULLSCREEN to ShortcutBinding(KeyEvent.KEYCODE_F11)
)

fun encodeShortcutBinding(binding: ShortcutBinding): String =
    listOf(
        if (binding.ctrl) "ctrl" else null,
        if (binding.alt) "alt" else null,
        if (binding.shift) "shift" else null,
        if (binding.meta) "meta" else null,
        binding.keyCode.toString()
    ).filterNotNull().joinToString("+")

fun decodeShortcutBinding(value: String): ShortcutBinding? {
    val parts = value.split('+')
    if (parts.isEmpty()) return null
    val keyCode = parts.last().toIntOrNull() ?: return null
    val modifiers = parts.dropLast(1).toSet()
    if (modifiers.any { it !in setOf("ctrl", "alt", "shift", "meta") }) return null
    return ShortcutBinding(
        keyCode = keyCode,
        ctrl = "ctrl" in modifiers,
        alt = "alt" in modifiers,
        shift = "shift" in modifiers,
        meta = "meta" in modifiers
    )
}

fun ShortcutBinding.display(): String {
    val parts = mutableListOf<String>()
    if (ctrl) parts += "Ctrl"
    if (alt) parts += "Alt"
    if (shift) parts += "Shift"
    if (meta) parts += "Meta"
    parts += when (keyCode) {
        in 29..54 -> ('A' + (keyCode - 29)).toString()
        in 7..16 -> ('0' + (keyCode - 7)).toString()
        in 131..142 -> "F${keyCode - 130}"
        KeyEvent.KEYCODE_ENTER -> "Enter"
        KeyEvent.KEYCODE_COMMA -> ","
        else -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
    }
    return parts.joinToString("+")
}
