package io.github.zinohome.selkiesdesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureModelsTest {
    @Test
    fun videoSettingsAreClampedAndSerializedForSelkiesStorage() {
        val settings = VideoSettings(
            apply = true,
            encoder = VideoEncoder.H264,
            framerate = 250,
            rateControl = RateControl.CBR,
            bitrateMbps = 201
        ).normalized()

        assertEquals(240, settings.framerate)
        assertEquals(200, settings.bitrateMbps)
        val storage = videoStorage("https___desk.example_desktop_", settings)
        assertEquals(
            mapOf(
                "https___desk.example_desktop__encoder" to "h264enc",
                "https___desk.example_desktop__framerate" to "240",
                "https___desk.example_desktop__rate_control_mode" to "cbr",
                "https___desk.example_desktop__rate_control_mode_explicit_choice" to "true",
                "https___desk.example_desktop__video_bitrate" to "200000"
            ),
            storage
        )
    }

    @Test
    fun shortcutBindingsRequireAModifierOrFunctionKey() {
        assertTrue(ShortcutBinding(keyCode = 44, ctrl = true, alt = true).isValid())
        assertTrue(ShortcutBinding(keyCode = 131, ctrl = false, alt = false).isValid())
        assertFalse(ShortcutBinding(keyCode = 113, ctrl = true).isValid())
        assertTrue(ShortcutBinding(keyCode = 44, meta = true).isValid())
        assertFalse(ShortcutBinding(keyCode = 44, ctrl = false, alt = false).isValid())
    }

    @Test
    fun shortcutBindingsRoundTripThroughTheirEncodedForm() {
        val binding = ShortcutBinding(keyCode = 44, ctrl = true, alt = true, shift = true, meta = true)

        assertEquals(binding, decodeShortcutBinding(encodeShortcutBinding(binding)))
        assertEquals("Ctrl+Alt+Shift+Meta+P", binding.display())
    }

    @Test
    fun defaultSettingsUseDesktopCompatibleValues() {
        val settings = defaultAppSettings()

        assertTrue(settings.video.apply)
        assertEquals(ThemeMode.SYSTEM, settings.theme)
        assertEquals(LanguageMode.SYSTEM, settings.language)
        assertEquals(UpdateMode.AUTO, settings.updateMode)
        assertTrue(settings.thumbnails)
        assertFalse(settings.passSystemKeys)
        assertEquals(8, settings.shortcuts.size)
    }

    @Test
    fun certificateTrustDetectsUntrustedAndChangedFingerprints() {
        val stored = CertificateTrust("https://desk.example", "AA")
        val presented = CertificateTrust("https://desk.example", "AA")

        assertEquals(CertificateTrustDecision.TRUSTED, certificateTrustDecision(stored, presented))
        assertEquals(
            CertificateTrustDecision.CHANGED,
            certificateTrustDecision(stored, presented.copy(fingerprint = "BB"))
        )
        assertEquals(
            CertificateTrustDecision.UNTRUSTED,
            certificateTrustDecision(null, presented)
        )
    }

    @Test
    fun releaseSelectionRequiresNamedAndroidApkAndMatchingChecksum() {
        val release = requireNotNull(selectAndroidRelease(
            "android-v0.4.10", "https://example.com/release", mapOf(
                "Selkies-Desk-Android-0.4.10.apk" to "https://example.com/app.apk",
                "SHA256SUMS.txt" to "https://example.com/sums.txt"
            )
        ))
        val hash = "a".repeat(64)
        assertEquals("0.4.10", release.version)
        assertEquals("https://example.com/app.apk", release.apkUrl)
        assertEquals(hash, releaseChecksum("$hash *./${release.apkName}", release))
        assertNull(releaseChecksum("$hash other.apk", release))
        assertNull(releaseChecksum(hash, release))
        assertTrue(newerVersion(release.version, "0.4.9"))
        assertFalse(newerVersion(release.version, "0.4.10"))
    }

    @Test
    fun thumbnailPathIsStablePerConnection() {
        assertEquals("thumbnails/abc.jpg", thumbnailPath("abc"))
    }
}
