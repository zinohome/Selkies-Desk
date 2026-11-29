package io.github.zinohome.selkiesdesk

enum class VideoEncoder(val id: String, val label: String) {
    H264("h264enc", "H.264"),
    H265("h265enc", "H.265 (HEVC)"),
    AV1("av1enc", "AV1"),
    VP9("vp9enc", "VP9"),
    VP8("vp8enc", "VP8"),
    JPEG("jpeg", "JPEG");

    override fun toString() = label
}

enum class RateControl(val id: String) {
    CBR("cbr"),
    CRF("crf")
}

data class VideoSettings(
    val apply: Boolean = true,
    val encoder: VideoEncoder = VideoEncoder.H264,
    val framerate: Int = 45,
    val rateControl: RateControl = RateControl.CBR,
    val bitrateMbps: Int = 15
) {
    fun normalized(): VideoSettings = copy(
        framerate = framerate.coerceIn(10, 240),
        bitrateMbps = bitrateMbps.coerceIn(1, 200)
    )
}

fun videoStorage(prefix: String, settings: VideoSettings): Map<String, String> {
    if (!settings.apply) return emptyMap()
    return mapOf(
        "${prefix}_encoder" to settings.encoder.id,
        "${prefix}_framerate" to settings.framerate.toString(),
        "${prefix}_rate_control_mode" to settings.rateControl.id,
        "${prefix}_rate_control_mode_explicit_choice" to "true",
        "${prefix}_video_bitrate" to (settings.bitrateMbps * 1000).toString()
    )
}

data class ShortcutBinding(
    val keyCode: Int,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false,
    val meta: Boolean = false
) {
    fun isValid(): Boolean {
        val modifier = keyCode in 57..60 || keyCode in 113..119
        return keyCode > 0 && keyCode != 111 && !modifier && (ctrl || alt || meta || keyCode in 131..142)
    }
}

data class CertificateTrust(
    val origin: String,
    val fingerprint: String
)

enum class CertificateTrustDecision {
    TRUSTED,
    CHANGED,
    UNTRUSTED
}

fun certificateTrustDecision(
    stored: CertificateTrust?,
    presented: CertificateTrust
): CertificateTrustDecision = when {
    stored == null -> CertificateTrustDecision.UNTRUSTED
    stored.origin != presented.origin -> CertificateTrustDecision.UNTRUSTED
    stored.fingerprint == presented.fingerprint -> CertificateTrustDecision.TRUSTED
    else -> CertificateTrustDecision.CHANGED
}

data class ReleaseInfo(
    val version: String,
    val apkName: String,
    val apkUrl: String,
    val checksumUrl: String,
    val notesUrl: String
)

internal fun selectAndroidRelease(tag: String, notes: String, assets: Map<String, String>): ReleaseInfo? {
    val version = tag.removePrefix("v").removePrefix("android-").removePrefix("v")
    if (!Regex("[0-9]+\\.[0-9]+\\.[0-9]+").matches(version)) return null
    val apk = assets.entries.singleOrNull {
        it.key.matches(Regex("Selkies-Desk-Android-${Regex.escape(version)}(?:-QA)?\\.apk", RegexOption.IGNORE_CASE))
    } ?: return null
    val checksum = assets["${apk.key}.sha256"] ?: assets.entries.firstOrNull {
        it.key.equals("SHA256SUMS.txt", ignoreCase = true) || it.key.equals("SHA256SUMS", ignoreCase = true)
    }?.value ?: return null
    return ReleaseInfo(version, apk.key, apk.value, checksum, notes)
}

internal fun newerVersion(candidate: String, current: String): Boolean {
    val left = candidate.split('.').map { it.toIntOrNull() ?: return false }
    val right = current.split('.').map { it.toIntOrNull() ?: return false }
    if (left.size != 3 || right.size != 3) return false
    for ((next, installed) in left.zip(right)) {
        if (next != installed) return next > installed
    }
    return false
}

internal fun releaseChecksum(contents: String, release: ReleaseInfo): String? {
    val pattern = Regex("([a-fA-F0-9]{64})(?:\\s+\\*?(.+))?")
    return contents.lineSequence().mapNotNull { line ->
        val match = pattern.matchEntire(line.trim()) ?: return@mapNotNull null
        val name = match.groupValues[2].removePrefix("./")
        val standalone = release.checksumUrl.endsWith("/${release.apkName}.sha256")
        match.groupValues[1].lowercase().takeIf { name == release.apkName || (standalone && name.isEmpty()) }
    }.singleOrNull()
}

fun thumbnailPath(connectionId: String): String = "thumbnails/$connectionId.jpg"
