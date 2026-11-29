package io.github.zinohome.selkiesdesk

import java.security.MessageDigest

const val MAGPIE_TAB_LIMIT = 12
internal const val FLOATING_BALL_SIZE = 56

fun normalizeMagpieTabs(ids: List<String>): List<String> =
    ids.filter(String::isNotBlank).distinct().take(MAGPIE_TAB_LIMIT)

fun nextMagpieTab(tabs: List<String>, closing: String): String? {
    val index = tabs.indexOf(closing)
    if (index < 0) return null
    return tabs.getOrNull(index + 1) ?: tabs.getOrNull(index - 1)
}

fun webViewProfileName(connection: Connection): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(connection.id.toByteArray())
    return "${connection.kind.id}-${hash.joinToString("") { "%02x".format(it) }}"
}

fun clampFloatingBall(
    x: Float, y: Float, viewportWidth: Float, viewportHeight: Float,
    diameter: Float = FLOATING_BALL_SIZE.toFloat()
): Pair<Float, Float> {
    val insetX = minOf(diameter / 2, viewportWidth / 2)
    val insetY = minOf(diameter / 2, viewportHeight / 2)
    return x.coerceIn(insetX, viewportWidth - insetX) to y.coerceIn(insetY, viewportHeight - insetY)
}
