package io.github.zinohome.selkiesdesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSessionsTest {
    @Test
    fun storesAtMostTwelveUniqueWebTabs() {
        val ids = (1..13).map { "web-$it" }
        val tabs = normalizeWebTabs(listOf("", ids.first()) + ids)

        assertEquals(12, tabs.size)
        assertEquals(ids.take(12), tabs)
    }

    @Test
    fun closesActiveTabAndSelectsTheNextRemainingTab() {
        val tabs = listOf("one", "two", "three")
        assertEquals("two", nextWebTab(tabs, "one"))
        assertEquals("three", nextWebTab(tabs, "two"))
        assertEquals("two", nextWebTab(tabs, "three"))
        assertNull(nextWebTab(tabs, "missing"))
    }

    @Test
    fun eachConnectionGetsItsOwnStableWebViewProfileName() {
        val connection = Connection("a b/中", "name", "https://example", ConnectionKind.MAGPIE)

        val profile = webViewProfileName(connection)
        assertEquals(profile, webViewProfileName(connection.copy(name = "renamed")))
        assertTrue(profile != webViewProfileName(connection.copy(id = "a-b-")))
        assertTrue(profile != webViewProfileName(connection.copy(kind = ConnectionKind.SELKIES)))
        assertTrue(profile != webViewProfileName(connection.copy(kind = ConnectionKind.MULTICA)))
        assertTrue(profile.matches(Regex("[A-Za-z0-9._-]+")))
    }

    @Test
    fun floatingBallStaysInsideTheViewportAndRemembersItsEdge() {
        val position = clampFloatingBall(
            x = -20f,
            y = 2500f,
            viewportWidth = 1080f,
            viewportHeight = 2400f
        )

        assertEquals(28f, position.first)
        assertEquals(2372f, position.second)
    }

    @Test
    fun floatingBallFitsWhenTheViewportIsSmallerThanTheControl() {
        assertEquals(10f to 15f, clampFloatingBall(100f, -10f, 20f, 30f))
    }
}
