package io.github.zinohome.selkiesdesk

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.graphics.Bitmap
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.AtomicFile
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject
import org.json.JSONArray

internal class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): AppSettings {
        val shortcuts = mutableMapOf<ShortcutCommand, ShortcutBinding>()
        val savedShortcuts = preferences.getString("shortcuts", null)
        if (savedShortcuts != null) {
            val document = JSONObject(savedShortcuts)
            ShortcutCommand.entries.forEach { command ->
                decodeShortcutBinding(document.optString(command.name))?.let { binding ->
                    shortcuts[command] = binding
                }
            }
        }
        return AppSettings(
            theme = preferences.getString("theme", ThemeMode.SYSTEM.name)
                ?.let { name -> ThemeMode.entries.find { it.name == name } } ?: ThemeMode.SYSTEM,
            language = preferences.getString("language", LanguageMode.SYSTEM.name)
                ?.let { name -> LanguageMode.entries.find { it.name == name } } ?: LanguageMode.SYSTEM,
            updateMode = preferences.getString("updateMode", UpdateMode.AUTO.name)
                ?.let { name -> UpdateMode.entries.find { it.name == name } } ?: UpdateMode.AUTO,
            thumbnails = preferences.getBoolean("thumbnails", true),
            passSystemKeys = preferences.getBoolean("passSystemKeys", false),
            video = VideoSettings(
                apply = preferences.getBoolean("videoApply", true),
                encoder = preferences.getString("videoEncoder", VideoEncoder.H264.name)
                    ?.let { name -> VideoEncoder.entries.find { it.name == name } } ?: VideoEncoder.H264,
                framerate = preferences.getInt("videoFramerate", 45).coerceIn(10, 240),
                rateControl = preferences.getString("videoRateControl", RateControl.CBR.name)
                    ?.let { name -> RateControl.entries.find { it.name == name } } ?: RateControl.CBR,
                bitrateMbps = preferences.getInt("videoBitrate", 15).coerceIn(1, 200)
            ),
            shortcuts = defaultShortcuts() + shortcuts.filterValues { it.isValid() }
        )
    }

    fun save(settings: AppSettings) {
        val shortcutDocument = JSONObject()
        settings.shortcuts.forEach { (command, binding) ->
            shortcutDocument.put(command.name, encodeShortcutBinding(binding))
        }
        preferences.edit {
            putString("theme", settings.theme.name)
            putString("language", settings.language.name)
            putString("updateMode", settings.updateMode.name)
            putBoolean("thumbnails", settings.thumbnails)
            putBoolean("passSystemKeys", settings.passSystemKeys)
            putBoolean("videoApply", settings.video.apply)
            putString("videoEncoder", settings.video.encoder.name)
            putInt("videoFramerate", settings.video.framerate)
            putString("videoRateControl", settings.video.rateControl.name)
            putInt("videoBitrate", settings.video.bitrateMbps)
            putString("shortcuts", shortcutDocument.toString())
        }
    }
}

internal class CertificateTrustStore(context: Context) {
    private val preferences = context.getSharedPreferences("certificates", Context.MODE_PRIVATE)

    fun load(connectionId: String): CertificateTrust? {
        val saved = preferences.getString(connectionId, null) ?: return null
        return runCatching {
            val document = JSONObject(saved)
            CertificateTrust(document.getString("origin"), document.getString("fingerprint"))
        }.getOrNull()
    }

    fun save(connectionId: String, trust: CertificateTrust) {
        preferences.edit {
            putString(connectionId, JSONObject().put("origin", trust.origin).put("fingerprint", trust.fingerprint).toString())
        }
    }

    fun revoke(connectionId: String) {
        preferences.edit { remove(connectionId) }
    }
}

internal object BasicAuthSecrets {
    private const val KEY_ALIAS = "selkies-desk-basic"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun encrypt(connectionId: String, value: String): String {
        val key = loadKey() ?: createKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(connectionId.toByteArray())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(connectionId: String, encoded: String): String {
        val key = checkNotNull(loadKey())
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, payload, 0, IV_BYTES))
        cipher.updateAAD(connectionId.toByteArray())
        return cipher.doFinal(payload, IV_BYTES, payload.size - IV_BYTES).toString(Charsets.UTF_8)
    }

    private fun loadKey(): SecretKey? = KeyStore.getInstance("AndroidKeyStore").run {
        load(null)
        getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun createKey(): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
}

internal class BasicAuthVault(context: Context) {
    private val preferences = context.getSharedPreferences("basicAuth", Context.MODE_PRIVATE)

    fun save(connectionId: String, username: String, password: String) {
        preferences.edit {
            putString("$connectionId.username", BasicAuthSecrets.encrypt(connectionId, username))
            putString("$connectionId.password", BasicAuthSecrets.encrypt(connectionId, password))
        }
    }

    fun load(connectionId: String): Pair<String, String>? {
        val username = preferences.getString("$connectionId.username", null) ?: return null
        val password = preferences.getString("$connectionId.password", null) ?: return null
        return runCatching {
            BasicAuthSecrets.decrypt(connectionId, username) to BasicAuthSecrets.decrypt(connectionId, password)
        }.getOrNull()
    }

    fun clear(connectionId: String) {
        preferences.edit {
            remove("$connectionId.username")
            remove("$connectionId.password")
        }
    }

    fun isSaved(connectionId: String): Boolean =
        preferences.contains("$connectionId.username") && preferences.contains("$connectionId.password")
}

internal class ThumbnailStore(private val context: Context) {
    fun save(connectionId: String, bitmap: Bitmap): Boolean = synchronized(lock) {
        if (!context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("thumbnails", true)) return false
        val file = AtomicFile(File(context.filesDir, thumbnailPath(connectionId)))
        runCatching {
            val output = file.startWrite()
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 72, output)) throw IOException()
                file.finishWrite(output)
            } catch (error: Exception) {
                file.failWrite(output)
                throw error
            }
        }.isSuccess
    }

    fun load(connectionId: String): Bitmap? {
        val file = AtomicFile(File(context.filesDir, thumbnailPath(connectionId)))
        return runCatching {
            file.openRead().use { android.graphics.BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }

    fun delete(connectionId: String) {
        synchronized(lock) { AtomicFile(File(context.filesDir, thumbnailPath(connectionId))).delete() }
    }

    fun clear() {
        synchronized(lock) { File(context.filesDir, "thumbnails").deleteRecursively() }
    }

    private companion object {
        val lock = Any()
    }
}

internal class UpdateManager(private val context: Context) {
    fun latest(currentVersion: String): ReleaseInfo? {
        val releases = JSONArray(readUrl("https://api.github.com/repos/zinohome/Selkies-Desk/releases?per_page=30") {
            it.bufferedReader().use { reader -> reader.readText() }
        })
        var latest: ReleaseInfo? = null
        for (index in 0 until releases.length()) {
            val release = releases.getJSONObject(index)
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) continue
            val list = release.optJSONArray("assets") ?: continue
            val assets = buildMap {
                for (assetIndex in 0 until list.length()) {
                    val asset = list.getJSONObject(assetIndex)
                    val url = asset.optString("browser_download_url")
                    if (url.startsWith("https://github.com/zinohome/Selkies-Desk/releases/download/")) {
                        put(asset.getString("name"), url)
                    }
                }
            }
            val candidate = selectAndroidRelease(release.getString("tag_name"), release.getString("html_url"), assets)
                ?: continue
            if (newerVersion(candidate.version, latest?.version ?: currentVersion)) latest = candidate
        }
        return latest
    }

    fun download(release: ReleaseInfo): File {
        val expected = readUrl(release.checksumUrl) {
            releaseChecksum(it.bufferedReader().use { reader -> reader.readText() }, release)
        } ?: throw IOException("Missing Android APK checksum")
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File.createTempFile("selkies-update-", ".apk", directory)
        try {
            readUrl(release.apkUrl) { input -> target.outputStream().use { output -> input.copyTo(output) } }
            if (sha256(target) != expected || !isSignedUpgrade(target)) throw IOException("APK identity check failed")
            return target
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    @Suppress("DEPRECATION")
    private fun isSignedUpgrade(apk: File): Boolean {
        val manager = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = manager.getPackageInfo(context.packageName, flags)
        val update = manager.getPackageArchiveInfo(apk.path, flags) ?: return false
        if (installed.packageName != update.packageName) return false
        if (Build.VERSION.SDK_INT >= 28) {
            val installedSigners = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
            return installedSigners.isNotEmpty() && installedSigners == update.signingInfo?.apkContentsSigners?.toSet() &&
                update.longVersionCode > installed.longVersionCode
        }
        val installedSigners = installed.signatures?.toSet().orEmpty()
        return installedSigners.isNotEmpty() && installedSigners == update.signatures?.toSet() &&
            update.versionCode > installed.versionCode
    }

    private fun <T> readUrl(address: String, read: (java.io.InputStream) -> T): T {
        val connection = URL(address).openConnection() as javax.net.ssl.HttpsURLConnection
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (connection.responseCode !in 200..299) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
