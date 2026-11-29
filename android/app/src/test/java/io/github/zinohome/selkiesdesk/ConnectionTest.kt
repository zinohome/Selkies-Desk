package io.github.zinohome.selkiesdesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionTest {
    @Test
    fun missingSchemeDefaultsToHttpsAndPreservesPath() {
        assertEquals("https://desk.example:8443/client", normalizeAddress(" desk.example:8443/client "))
    }

    @Test
    fun permitsAnExplicitLocalHttpAddress() {
        assertEquals("http://192.168.1.8:3000/", normalizeAddress("http://192.168.1.8:3000/"))
    }

    @Test
    fun rejectsUnsupportedSchemesEmbeddedCredentialsAndInvalidPorts() {
        for (address in listOf("file:///private", "https://user:secret@desk.example", "https://desk.example:65536")) {
            assertNull(address, normalizeAddress(address))
        }
    }

    @Test
    fun navigationIsScopedToTheConfiguredOrigin() {
        assertTrue(sameOrigin("https://DESK.example:443/session", "https://desk.example/"))
        assertFalse(sameOrigin("http://desk.example/session", "https://desk.example/"))
        assertFalse(sameOrigin("https://desk.example:8443/session", "https://desk.example/"))
        assertFalse(sameOrigin("https://other.example/session", "https://desk.example/"))
    }

    @Test
    fun magpieAcceptsPlainAddressesAndOneNonEmptyKey() {
        assertEquals("http://magpie.local:3430/", normalizeAddress("http://magpie.local:3430/", allowKey = true))
        assertEquals("https://magpie.example/control?k=ab%2Bc", normalizeAddress("magpie.example/control?k=ab%2Bc", allowKey = true))
        assertEquals("https://magpie.example/?%6b=value", normalizeAddress("magpie.example/?%6b=value", allowKey = true))
        assertNull(normalizeAddress("https://magpie.example/?k=value"))
    }

    @Test
    fun magpieRejectsDuplicateKeysOtherParametersAndFragments() {
        val invalid = listOf("k=", "other=value", "k=one&k=two", "k=one&next=two", "k=one#here", "k=${"a".repeat(513)}")
        for (query in invalid) {
            assertNull(query, normalizeAddress("https://magpie.example/?$query", allowKey = true))
        }
    }

    @Test
    fun searchMatchesNamesHostsAndConnectionTypesIgnoringCase() {
        val connection = Connection("test", "工作桌面", "https://office.example", ConnectionKind.MAGPIE)
        for (query in listOf("", "  工作  ", "OFFICE", "magpie")) {
            assertTrue(query, connection.matches(query))
        }
        assertFalse(connection.matches("Selkies"))
    }

    @Test
    fun aLandscapePhoneStaysSinglePaneWhileARoomyTabletUsesTwoPanes() {
        assertFalse(useTwoPanes(widthDp = 910f, heightDp = 411))
        assertFalse(useTwoPanes(widthDp = 700f, heightDp = 800))
        assertTrue(useTwoPanes(widthDp = 1240f, heightDp = 775))
    }
}
