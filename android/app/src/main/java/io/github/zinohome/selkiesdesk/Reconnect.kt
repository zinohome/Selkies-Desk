package io.github.zinohome.selkiesdesk

import android.webkit.WebViewClient

private val retryDelaysSeconds = listOf(2, 4, 8, 16)

data class SessionPreferences(
    val autoFocus: Boolean = false,
    val retryCount: Int = 6,
    val connectTimeout: Int = 20
)

fun retryDelaySeconds(attempt: Int, maxAttempts: Int = 6): Int? =
    if (attempt in 1..maxAttempts) retryDelaysSeconds.getOrNull(attempt - 1) ?: 30 else null

fun retryableWebError(code: Int): Boolean = when (code) {
    WebViewClient.ERROR_HOST_LOOKUP,
    WebViewClient.ERROR_CONNECT,
    WebViewClient.ERROR_IO,
    WebViewClient.ERROR_TIMEOUT -> true
    else -> false
}
