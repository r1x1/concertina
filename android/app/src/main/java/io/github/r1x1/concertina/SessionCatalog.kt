package io.github.r1x1.concertina

import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray

/** IDs are local to a server. Only actual session IDs are sent over the wire. */
internal data class SessionTarget(val server: ServerProfile, val session: SessionItem, val detail: SessionDetail? = null) {
    val key: String get() = sessionKey(server.id, session.id)
}

internal fun sessionKey(serverId: String, sessionId: String): String = "${serverId.length}:$serverId$sessionId"

/**
 * Keeps existing sessions in their previously observed relative order even if a server
 * returns session.list in recency or map-iteration order. Newly created sessions append at the end.
 */
internal fun stabilizeSessionOrder(
    saved: List<String>,
    incoming: List<SessionItem>,
): Pair<List<SessionItem>, List<String>> {
    if (incoming.isEmpty()) return emptyList<SessionItem>() to emptyList()
    val byId = LinkedHashMap<String, SessionItem>(incoming.size)
    for (item in incoming) byId.putIfAbsent(item.id, item)
    val ordered = ArrayList<SessionItem>(byId.size)
    val placed = HashSet<String>(byId.size)
    for (id in saved) {
        val item = byId[id] ?: continue
        if (placed.add(id)) ordered.add(item)
    }
    for ((id, item) in byId) {
        if (placed.add(id)) ordered.add(item)
    }
    return ordered to ordered.map { it.id }
}

internal class SavedSessionOrder(private val preferences: SharedPreferences, endpoint: String) {
    private val key = "session_order:$endpoint"
    private var order: List<String> = decode(preferences.getString(key, null))

    fun stabilize(incoming: List<SessionItem>, connected: Boolean): List<SessionItem> {
        if (!connected && incoming.isEmpty()) return incoming
        val (ordered, nextOrder) = stabilizeSessionOrder(order, incoming)
        save(nextOrder)
        return if (ordered == incoming) incoming else ordered
    }

    fun move(sessions: List<SessionItem>, id: String, before: String?): List<SessionItem>? {
        val ids = moveTabBefore(sessions.map { it.id }, id, before) ?: return null
        save(ids)
        return stabilizeSessionOrder(ids, sessions).first
    }

    private fun save(ids: List<String>) {
        val bounded = ids.take(MAX_SESSIONS)
        if (bounded != order) {
            order = bounded
            if (key != "session_order:") {
                preferences.edit { putString(key, encode(bounded)) }
            }
        }
    }

    companion object {
        private const val MAX_SESSIONS = 512

        internal fun encode(ids: List<String>): String = JSONArray(ids).toString()

        internal fun decode(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                buildList(minOf(array.length(), MAX_SESSIONS)) {
                    val seen = HashSet<String>()
                    for (index in 0 until minOf(array.length(), MAX_SESSIONS)) {
                        val id = array.optString(index)
                        if (id.isNotBlank() && seen.add(id)) add(id)
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

internal object SessionCatalog {
    fun collect(servers: List<ServerProfile>, states: Map<String, AppState>): List<SessionTarget> = servers.flatMap { server ->
        val state = states[server.id]
        if (state?.connected != true) emptyList() else state.sessions.map { session ->
            val detail = if (session.id == state.selectedSession)
                SessionDetail("this device", state.windows.size, state.windows.sumOf { it.blocks.size })
            else state.sessionDetails[session.id]
            SessionTarget(server, session, detail)
        }
    }
}
