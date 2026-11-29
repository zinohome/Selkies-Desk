package io.github.zinohome.selkiesdesk

import android.content.Context
import androidx.core.content.edit
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class ConnectionKind(val id: String, val label: String, val opensInTab: Boolean) {
    SELKIES("selkies", "Selkies", opensInTab = false),
    MAGPIE("magpie", "Magpie", opensInTab = true),
    MULTICA("multica", "Multica", opensInTab = true)
}

data class ConnectionDetails(
    val group: String = "",
    val notes: String = "",
    val username: String = "",
    val autoConnect: Boolean = false
)

data class Connection(
    val id: String,
    val name: String,
    val address: String,
    val kind: ConnectionKind,
    val encryptedQuery: String? = null,
    val openFullscreen: Boolean = false,
    val details: ConnectionDetails = ConnectionDetails()
) {
    fun matches(query: String): Boolean {
        val term = query.trim()
        return name.contains(term, ignoreCase = true) ||
            address.contains(term, ignoreCase = true) || kind.label.contains(term, ignoreCase = true) ||
            details.group.contains(term, ignoreCase = true)
    }
}

private fun parseWebAddress(value: String): URI? {
    val address = try {
        URI(value)
    } catch (_: URISyntaxException) {
        return null
    }
    if (address.scheme?.lowercase() !in listOf("http", "https") ||
        address.host == null || address.rawUserInfo != null ||
        address.port !in -1..65535 || address.port == 0
    ) return null
    return address
}

fun normalizeAddress(input: String, allowKey: Boolean = false): String? {
    val value = input.trim()
    if (value.isEmpty() || value.length > 2048) return null
    val address = parseWebAddress(if ("://" in value) value else "https://$value") ?: return null
    if (address.rawFragment != null) return null
    val query = address.rawQuery
    if (query != null && (!allowKey || (query.isNotEmpty() && !isMagpieQuery(query)))) return null
    return address.toASCIIString()
}

private fun isMagpieQuery(query: String): Boolean {
    val parameter = query.split('&').filter(String::isNotEmpty).singleOrNull() ?: return false
    val name = URLDecoder.decode(parameter.substringBefore('='), "UTF-8")
    val value = URLDecoder.decode(parameter.substringAfter('=', ""), "UTF-8")
    return name == "k" && value.length in 1..512
}

fun sameOrigin(first: String, second: String): Boolean {
    val candidate = parseWebAddress(first) ?: return false
    val configured = parseWebAddress(second) ?: return false
    return candidate.scheme.equals(configured.scheme, ignoreCase = true) &&
        candidate.host.equals(configured.host, ignoreCase = true) &&
        effectivePort(candidate) == effectivePort(configured)
}

private fun effectivePort(address: URI): Int =
    if (address.port != -1) address.port else if (address.scheme.equals("https", true)) 443 else 80

class ConnectionStore(context: Context) {
    private val preferences = context.getSharedPreferences("connections", Context.MODE_PRIVATE)

    fun loadTabs(): List<String> {
        val tabs = try {
            JSONArray(preferences.getString("magpieTabs", "[]"))
        } catch (_: JSONException) {
            return emptyList()
        }
        return normalizeWebTabs((0 until tabs.length()).map { tabs.optString(it) })
    }

    fun saveTabs(tabs: List<String>) {
        preferences.edit { putString("magpieTabs", JSONArray(normalizeWebTabs(tabs)).toString()) }
    }

    fun loadBall(): Pair<Float, Float> =
        preferences.getFloat("ballX", 1f) to preferences.getFloat("ballY", 0.25f)

    fun saveBall(position: Pair<Float, Float>) {
        preferences.edit {
            putFloat("ballX", position.first)
            putFloat("ballY", position.second)
        }
    }

    fun loadCollapsedGroups(): Set<String> = preferences.getStringSet("collapsedGroups", emptySet()).orEmpty().toSet()

    fun saveCollapsedGroups(groups: Set<String>) {
        preferences.edit { putStringSet("collapsedGroups", groups) }
    }

    fun loadSessionPreferences(): SessionPreferences = SessionPreferences(
        autoFocus = preferences.getBoolean("autoFocus", false),
        retryCount = preferences.getInt("retryCount", 6).coerceIn(0, 20),
        connectTimeout = preferences.getInt("connectTimeout", 20).coerceIn(3, 120)
    )

    fun saveSessionPreferences(session: SessionPreferences) {
        preferences.edit {
            putBoolean("autoFocus", session.autoFocus)
            putInt("retryCount", session.retryCount)
            putInt("connectTimeout", session.connectTimeout)
        }
    }

    fun forgetProfile(connection: Connection) {
        val pending = preferences.getStringSet("deletedProfiles", emptySet()).orEmpty()
        preferences.edit { putStringSet("deletedProfiles", pending + webViewProfileName(connection)) }
    }

    fun cleanProfiles() {
        val pending = preferences.getStringSet("deletedProfiles", emptySet()).orEmpty()
        if (pending.isEmpty() || !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        val profiles = ProfileStore.getInstance()
        val remaining = pending.filterTo(mutableSetOf()) { profile ->
            !runCatching { profiles.deleteProfile(profile) }.isSuccess
        }
        if (remaining != pending) preferences.edit { putStringSet("deletedProfiles", remaining) }
    }

    fun load(): List<Connection> {
        val saved = try {
            JSONArray(preferences.getString("entries", "[]"))
        } catch (_: JSONException) {
            return emptyList()
        }
        return (0 until saved.length()).mapNotNull { index ->
            val entry = saved.optJSONObject(index) ?: return@mapNotNull null
            val id = entry.optString("id")
            val name = entry.optString("name")
            val address = normalizeAddress(entry.optString("address"))
            val kind = ConnectionKind.entries.find { it.id == entry.optString("kind", "selkies") }
            if (id.isEmpty() || name.isEmpty() || address == null || kind == null) return@mapNotNull null
            Connection(
                id, name, address, kind,
                entry.optString("encryptedQuery").ifEmpty { null },
                entry.optBoolean("openFullscreen"),
                ConnectionDetails(
                    entry.optString("group"), entry.optString("notes"), entry.optString("username"),
                    entry.optBoolean("autoConnect")
                )
            )
        }
    }

    fun write(connections: List<Connection>) {
        val saved = JSONArray()
        for (connection in connections) {
            saved.put(
                JSONObject()
                    .put("id", connection.id)
                    .put("name", connection.name)
                    .put("address", connection.address)
                    .put("kind", connection.kind.id)
                    .put("encryptedQuery", connection.encryptedQuery)
                    .put("openFullscreen", connection.openFullscreen)
                    .put("group", connection.details.group)
                    .put("notes", connection.details.notes)
                    .put("username", connection.details.username)
                    .put("autoConnect", connection.details.autoConnect)
            )
        }
        preferences.edit { putString("entries", saved.toString()) }
    }

    fun edit(
        existing: Connection?,
        name: String,
        normalizedAddress: String,
        kind: ConnectionKind,
        keepQuery: Boolean,
        openFullscreen: Boolean,
        details: ConnectionDetails
    ): Connection {
        val id = existing?.id ?: UUID.randomUUID().toString()
        val address = normalizedAddress.substringBefore('?')
        val query = normalizedAddress.substringAfter('?', "")
        val encryptedQuery = when {
            query.isNotEmpty() -> MagpieSecrets.encrypt(id, query)
            keepQuery && existing?.kind == kind && existing.address == address -> existing.encryptedQuery
            else -> null
        }
        return Connection(id, name, address, kind, encryptedQuery, openFullscreen, details)
    }

    fun openAddress(connection: Connection): String {
        val encrypted = connection.encryptedQuery ?: return connection.address
        return "${connection.address}?${MagpieSecrets.decrypt(connection.id, encrypted)}"
    }
}
