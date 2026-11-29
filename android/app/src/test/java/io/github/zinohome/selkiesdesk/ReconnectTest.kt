package io.github.zinohome.selkiesdesk

import android.webkit.WebViewClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectTest {
    @Test
    fun networkRetryUsesDesktopDelaysAndStopsAfterSixAttempts() {
        assertEquals(listOf(2, 4, 8, 16, 30, 30), (1..6).map { retryDelaySeconds(it) })
        assertNull(retryDelaySeconds(0))
        assertNull(retryDelaySeconds(7))
    }

    @Test
    fun configurableRetryLimitUsesThirtySecondsForLaterAttempts() {
        assertNull(retryDelaySeconds(1, maxAttempts = 0))
        assertNull(retryDelaySeconds(3, maxAttempts = 2))
        assertEquals(30, retryDelaySeconds(18, maxAttempts = 20))
    }

    @Test
    fun retriesTransportFailuresWithoutRepeatingAuthOrCertificateFailures() {
        assertTrue(retryableWebError(WebViewClient.ERROR_CONNECT))
        assertTrue(retryableWebError(WebViewClient.ERROR_TIMEOUT))
        assertFalse(retryableWebError(WebViewClient.ERROR_AUTHENTICATION))
        assertFalse(retryableWebError(WebViewClient.ERROR_FAILED_SSL_HANDSHAKE))
        assertFalse(retryableWebError(WebViewClient.ERROR_BAD_URL))
    }
}
