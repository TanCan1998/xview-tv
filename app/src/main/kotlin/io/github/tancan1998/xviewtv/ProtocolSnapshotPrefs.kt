package io.github.tancan1998.xviewtv

import android.content.Context
import io.github.tancan1998.xviewtv.core.network.ProtocolSnapshot
import io.github.tancan1998.xviewtv.core.network.ProtocolSnapshotStore
import io.github.tancan1998.xviewtv.core.network.RelaySnapshot
import org.json.JSONArray
import org.json.JSONObject

/**
 * Private app preferences holding only public web protocol metadata (query ids, public bearer,
 * feature switches, toggles, relay descriptors). Session cookies and account data are never stored.
 */
internal class ProtocolSnapshotPrefs(context: Context) : ProtocolSnapshotStore {
    private val prefs = context.applicationContext.getSharedPreferences("protocol_snapshots", Context.MODE_PRIVATE)

    override fun load(): List<ProtocolSnapshot> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let(::snapshot) }
        }.getOrDefault(emptyList())
    }

    override fun save(snapshots: List<ProtocolSnapshot>) {
        val array = JSONArray()
        snapshots.forEach { snapshot ->
            val entry = JSONObject()
                .put("operation", snapshot.operation).put("query", snapshot.query)
                .put("bearer", snapshot.bearer).put("features", snapshot.features)
                .put("toggles", snapshot.toggles).put("savedAt", snapshot.savedAtMs)
            snapshot.relay?.let { relay ->
                val providers = JSONObject()
                relay.providers.forEach { (key, enabled) -> providers.put(key, enabled) }
                entry.put("relay", JSONObject().put("id", relay.id).put("name", relay.name).put("providers", providers))
            }
            array.put(entry)
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    override fun clear() { prefs.edit().remove(KEY).apply() }

    private fun snapshot(value: JSONObject): ProtocolSnapshot? {
        val operation = value.optString("operation").takeIf { it.matches(OPERATION) } ?: return null
        val query = value.optString("query").takeIf { it.matches(QUERY) } ?: return null
        val relay = value.optJSONObject("relay")?.let { raw ->
            val id = raw.optString("id").takeIf { it.matches(QUERY) } ?: return@let null
            val name = raw.optString("name").takeIf { it.matches(OPERATION) } ?: return@let null
            val providers = raw.optJSONObject("providers")?.let { map ->
                map.keys().asSequence().associateWith { map.optBoolean(it) }
            }.orEmpty()
            RelaySnapshot(id, name, providers)
        }
        return ProtocolSnapshot(
            operation = operation,
            query = query,
            bearer = value.optString("bearer"),
            features = value.optString("features", "{}"),
            toggles = value.optString("toggles", "{}"),
            relay = relay,
            savedAtMs = value.optLong("savedAt"),
        )
    }

    private companion object {
        const val KEY = "snapshots"
        val OPERATION = Regex("[A-Za-z]{1,40}")
        val QUERY = Regex("[A-Za-z0-9_-]{1,80}")
    }
}
