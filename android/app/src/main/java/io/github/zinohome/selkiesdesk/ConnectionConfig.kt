package io.github.zinohome.selkiesdesk

import java.io.InputStream
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal const val CONNECTION_LIMIT = 200
private const val CONFIG_SIZE_LIMIT = 1024 * 1024

internal object ConnectionConfig {
    fun read(input: InputStream): List<Connection> {
        val payload = ByteArray(CONFIG_SIZE_LIMIT + 1)
        var size = 0
        while (size < payload.size) {
            val count = input.read(payload, size, payload.size - size)
            if (count < 0) break
            size += count
        }
        require(size <= CONFIG_SIZE_LIMIT) { "连接配置不能超过 1 MB。" }
        val document = JSONObject(String(payload, 0, size, Charsets.UTF_8))
        require(document.get("version") == 1) { "不支持这个连接配置版本。" }
        val entries = document.getJSONArray("connections")
        require(entries.length() <= CONNECTION_LIMIT) { "连接配置最多包含 $CONNECTION_LIMIT 条连接。" }
        return (0 until entries.length()).map { index ->
            val entry = entries.getJSONObject(index)
            val name = entry.getString("name").trim()
            val address = normalizeAddress(entry.getString("url"))
            val kind = ConnectionKind.entries.firstOrNull { it.id == entry.optString("kind", "selkies") }
            val group = entry.optString("group").trim()
            val notes = entry.optString("notes")
            val username = entry.optString("username").trim()
            require(name.length in 1..80 && address != null && kind != null &&
                group.length <= 60 && notes.length <= 1000 && username.length <= 200
            ) { "第 ${index + 1} 条连接包含无效名称、地址或选项。" }
            Connection(
                UUID.randomUUID().toString(), name, address, kind,
                openFullscreen = entry.optBoolean("fullscreen"),
                details = ConnectionDetails(group, notes, username)
            )
        }
    }

    fun add(existing: List<Connection>, imported: List<Connection>): List<Connection> {
        require(existing.size + imported.size <= CONNECTION_LIMIT) { "合计最多保存 $CONNECTION_LIMIT 条连接。" }
        val names = existing.mapTo(mutableSetOf(), Connection::name)
        return existing + imported.map { connection ->
            var name = connection.name
            var index = 2
            while (!names.add(name)) name = "${connection.name.take(64)}（导入 ${index++}）"
            connection.copy(name = name)
        }
    }

    fun write(connections: List<Connection>): String {
        val entries = JSONArray()
        for (connection in connections) {
            entries.put(
                JSONObject()
                    .put("id", connection.id)
                    .put("kind", connection.kind.id)
                    .put("name", connection.name)
                    .put("url", connection.address)
                    .put("group", connection.details.group)
                    .put("notes", connection.details.notes)
                    .put("username", connection.details.username)
                    .put("fullscreen", connection.openFullscreen)
                    .put("autoConnect", connection.details.autoConnect)
            )
        }
        return JSONObject().put("version", 1).put("connections", entries).toString(2)
    }
}
