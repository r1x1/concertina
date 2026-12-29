package io.github.r1x1.concertina

import org.json.JSONArray
import org.json.JSONObject

data class RexHost(val id: String, val label: String) {
    fun location(server: String): String = if (id.isEmpty()) server else "$server · ${label.ifBlank { id }}"

    companion object {
        val Local = RexHost("", "")
    }
}
data class RexOption(
    val name: String,
    val type: String,
    val description: String = "",
    val required: Boolean = false,
    val choices: List<String> = emptyList(),
) {
    fun parse(text: String): Any? {
        if (text.isEmpty()) {
            require(!required)
            return null
        }
        require(choices.isEmpty() || text in choices)
        return when (type) {
            "boolean" -> text.toBooleanStrict()
            "integer" -> text.toLong()
            "number" -> text.toDouble().also { require(it.isFinite()) }
            "object" -> JSONObject(text)
            "array" -> JSONArray(text)
            else -> text
        }
    }
}

data class RexFlavor(
    val id: String,
    val title: String,
    val fields: List<RexOption> = emptyList(),
    val description: String = "",
    val unavailable: String = "",
) {
    fun options(values: Map<String,String>): JSONObject {
        require(unavailable.isBlank())
        return JSONObject().apply {
            for (field in fields) field.parse(values[field.name].orEmpty())?.let { put(field.name, it) }
        }
    }
}

data class RexPaneAction(
    val id: Long, val creator: String, val title: String, val description: String,
    val method: String, val restart: String = "",
)

data class RexPlugin(val name: String, val updatePending: Boolean) {
    val description get() = if (updatePending) "$name · Update pending" else name
}

data class RexCatalog(
    val generation: Long = 0,
    val hosts: List<RexHost> = emptyList(),
    val flavors: List<RexFlavor> = emptyList(),
    val actions: List<RexPaneAction> = emptyList(),
    val loadError: Boolean = false,
    val pluginsByCreator: Map<String, RexPlugin> = emptyMap(),
) {
    // Files handles browsing. Existing browser panes can still render in shared sessions.
    private fun extraPaneType(flavor: RexFlavor) = flavor.id != ShellFlavor && flavor.id != FileBrowserFlavor

    val customizable get() = hosts.isNotEmpty() || flavors.any(::extraPaneType) || loadError
    val choices get() = listOf(flavors.find { it.id == ShellFlavor } ?: RexFlavor(ShellFlavor, "Shell")) +
        flavors.filter(::extraPaneType)

    fun forBlock(block: BlockDetails) = actions.filter {
        it.creator == block.creator && if (it.restart.isNotBlank()) block.host.isBlank() else block.renderable
    }

    companion object {
        fun parse(root: JSONObject?): RexCatalog {
            if (root == null) return RexCatalog()
            fun JSONObject.entries(key: String) = optJSONArray(key).objects { it as? JSONObject }.filterNotNull()
            fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key).rexLabel(512)
            val hosts = root.entries("hosts").map {
                RexHost(it.getString("id"), it.text("label").ifBlank { it.getString("id") })
            }
            val flavors = root.entries("flavors").map { item ->
                val id = item.getString("flavor")
                val fields = item.entries("fields").map { field ->
                    val type = field.optJSONArray("type")?.objects { it.toString() }?.firstOrNull { it != "null" }
                        ?: field.text("type")
                    val choices = field.optJSONArray("enum").objects { it.toString() }
                    RexOption(field.getString("name"), type, field.text("description"), field.optBoolean("required"),
                        if (type == "boolean") listOf("true", "false") else choices)
                }
                val unavailable = item.optJSONObject("availability")?.let {
                    it.text("message").ifBlank { it.text("reason").replace('_', ' ') }.ifBlank { "Unavailable" }
                }.orEmpty()
                RexFlavor(id, item.text("title").ifBlank { id }, fields, item.text("description"), unavailable)
            }
            val actions = root.entries("actions").map {
                RexPaneAction(it.getLong("id"), it.getString("creator"), it.text("title"),
                    it.text("description"), it.text("method"))
            }.toMutableList()
            val plugins = mutableMapOf<String, RexPlugin>()
            for (plugin in root.entries("plugins")) {
                val name = plugin.text("name").takeIf(String::isNotBlank) ?: continue
                val status = RexPlugin(name, plugin.optBoolean("updatePending"))
                for (creator in plugin.optJSONArray("creators").objects { it.toString() }) {
                    plugins[creator] = status
                    if (root.optBoolean("canRestart")) {
                        val update = if (status.updatePending) " The new version will start." else ""
                        actions += RexPaneAction(-1, creator, "Restart $name",
                            "This restarts the plugin for everyone on the server. Its panes will pause briefly.$update",
                            "server.plugin_restart", name)
                    }
                }
            }
            return RexCatalog(root.optLong("generation"), hosts, flavors, actions,
                root.optBoolean("hostError") || root.optBoolean("creatorError"), plugins)
        }
    }
}

internal data class BlockLaunch(
    val connectionEpoch: Long, val host: String, val flavor: String, val options: JSONObject = JSONObject(),
) {
    fun json() = JSONObject().put("connectionEpoch", connectionEpoch).put("host", host)
        .put("flavor", flavor).put("options", options)
}

internal fun AppState.newTabWindowsShell(server: ServerProfile): WindowsShell? {
    val windows = if (serverInfo.paneHostsKnown) paneWindows(selectedBlock) else serverInfo.windows
    return server.windowsShell.takeIf { windows }
}

// A default shell inherits its host and directory. Rex 45–47 omits the host,
// so target the session server explicitly and leave the working directory unset.
internal fun AppState.newTabLaunch(): BlockLaunch? =
    if (serverInfo.paneHostsKnown) null else BlockLaunch(connectionEpoch, RexHost.Local.id, ShellFlavor)
