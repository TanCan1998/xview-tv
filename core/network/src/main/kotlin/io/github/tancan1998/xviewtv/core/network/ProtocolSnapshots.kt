package io.github.tancan1998.xviewtv.core.network

/**
 * Public web protocol metadata cached between cold starts: query ids, the public web bearer,
 * feature switches, field toggles and relay descriptors. Session cookies and account data are
 * deliberately absent from this contract.
 */
data class RelaySnapshot(val id: String, val name: String, val providers: Map<String, Boolean>)
data class ProtocolSnapshot(
    val operation: String,
    val query: String,
    val bearer: String,
    val features: String,
    val toggles: String,
    val relay: RelaySnapshot?,
    val savedAtMs: Long,
)

/** Pure JVM contract; the app layer backs it with a private preferences file. */
interface ProtocolSnapshotStore {
    fun load(): List<ProtocolSnapshot>
    fun save(snapshots: List<ProtocolSnapshot>)
    fun clear()
}
