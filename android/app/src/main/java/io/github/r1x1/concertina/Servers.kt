package io.github.r1x1.concertina

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.UUID

enum class ServerIcon(val key: String,val label: String) {
    GLOBE("globe","Globe"),SERVER("server","Server"),CLOUD("cloud","Cloud"),MACBOOK("macbook","MacBook"),
    MAC_MINI("mac-mini","Mac mini"),MAC_STUDIO("mac-studio","Mac Studio"),DESKTOP("desktop","Desktop");
    companion object {fun decode(value: String?)=entries.firstOrNull {it.key==value} ?: GLOBE}
}

internal enum class ServerNetworkRoute(val key: String,val label: String) {
    PHONE("phone","Phone network / VPN"),BUILTIN("builtin","Built-in Tailscale");
    companion object {fun decode(value: String?)=entries.firstOrNull {it.key==value} ?: PHONE}
}

data class ServerProfile(val id: String,val label: String,val endpoint: String,val icon: ServerIcon=ServerIcon.GLOBE) {
    companion object {
        val Empty=ServerProfile("__empty__","No server","")
        fun create(label: String,endpoint: String,id: String=UUID.randomUUID().toString(),icon: ServerIcon=ServerIcon.GLOBE): ServerProfile {
            val normalized=normalizeEndpoint(endpoint)
            val name=label.trim().ifEmpty {URI(normalized).host.substringBefore('.')}
            require(name.length<=64) {"Use a server name of at most 64 characters"}
            require(name.none {it.isISOControl()}) {"Use a single-line server name"}
            return ServerProfile(id,name,normalized,icon)
        }
        fun normalizeEndpoint(value: String): String {
            val uri=runCatching {URI(value.trim())}.getOrElse {throw IllegalArgumentException("Enter a complete server URL")}
            val scheme=uri.scheme?.lowercase(Locale.ROOT)
            require(scheme in listOf("https","http","wss","ws","ssh") && !uri.host.isNullOrBlank()) {"Enter an HTTP(S), WS(S), or ssh://user@host URL"}
            require((if(scheme=="ssh") !uri.rawUserInfo.isNullOrEmpty() && !uri.rawUserInfo.contains(":") else uri.rawUserInfo==null) && uri.rawQuery==null && uri.rawFragment==null) {"Use the server URL without credentials, query or fragment"}
            require(scheme=="ssh" || uri.path.isNullOrEmpty() || uri.path=="/") {"Use the server's root URL"}
            require(scheme !in listOf("http","ws") || uri.host in listOf("127.0.0.1","[::1]")) {
                "Use HTTPS, WSS or SSH for a remote server"
            }
            val port=if((scheme in listOf("https","wss") && uri.port==443) || (scheme in listOf("http","ws") && uri.port==80)) -1 else uri.port
            require(port in -1..65535 && port!=0) {"Enter a valid server port"}
            return URI(scheme,if(scheme=="ssh") uri.userInfo else null,uri.host.lowercase(Locale.ROOT),port,if(scheme=="ssh") uri.path.takeUnless {it=="/"} else null,null,null).toASCIIString()
        }
    }
}

object SavedServers {
    fun decode(text: String?,legacyEndpoint: String): List<ServerProfile> {
        fun legacy() = runCatching {listOf(ServerProfile.create("Rex server",legacyEndpoint,"legacy"))}.getOrDefault(emptyList())
        if(text==null) return legacy()
        return runCatching {
            val array=JSONArray(text)
            (0 until array.length()).mapNotNull { index -> runCatching {
                val item=array.getJSONObject(index)
                ServerProfile.create(item.optString("label"),item.getString("endpoint"),item.getString("id"),ServerIcon.decode(item.optString("icon")))
            }.getOrNull() }.distinctBy {it.id}.distinctBy {it.endpoint}
        }.getOrElse {legacy()}
    }
    fun encode(servers: List<ServerProfile>): String = JSONArray(servers.map {JSONObject().put("id",it.id).put("label",it.label).put("endpoint",it.endpoint).put("icon",it.icon.key)}).toString()
}

internal data class ServerUrlChangeImpact(
    val removesForwards: Boolean = false,
    val cancelsUpload: Boolean = false,
    val cancelsDownload: Boolean = false,
) {
    val requiresConfirmation: Boolean get() = removesForwards || cancelsUpload || cancelsDownload

    val description: String get() {
        val effects = buildList {
            if (removesForwards) add("removes saved port forwards")
            when {
                cancelsUpload && cancelsDownload -> add("cancels the current upload and download")
                cancelsUpload -> add("cancels the current upload")
                cancelsDownload -> add("cancels the current download")
            }
        }
        return if (effects.isEmpty()) "Changing the URL resets this server's expanded sections in Workspace."
        else "Changing the URL ${effects.joinToString(" and ")}."
    }
}

internal sealed interface ServerUrlCheck {
    data object Editing: ServerUrlCheck
    data object Checking: ServerUrlCheck
    data class Reachable(val version: String): ServerUrlCheck
    data class Error(val reason: String): ServerUrlCheck
}

internal fun serverCheckFailure(error: String): String {
    val message=error.lowercase(java.util.Locale.ROOT)
    return when {
        "verify this ssh host" in message -> "Verify the SSH host when connecting"
        "rex is not running" in message -> "Rex is not running on the SSH host"
        "unable to authenticate" in message -> "SSH authentication failed"
        "connection refused" in message -> "Connection refused"
        "timeout" in message || "timed out" in message || "deadline exceeded" in message -> "Timeout"
        "certificate" in message -> "TLS certificate check failed"
        "no such host" in message || "name resolution" in message -> "Host not found"
        "http error: 401" in message || "http error: 403" in message -> "Access denied"
        "did not negotiate" in message || "http error: 404" in message -> "Rex endpoint not found"
        else -> "Connection failed"
    }
}

data class ServerStatus(val phase: String="disconnected",val error: String="",val version: String="") {
    val connected: Boolean get()=phase=="connected"
    val label: String get() = when (phase) {
        "connected" -> "Connected"
        "connecting" -> "Connecting…"
        "reconnecting" -> "Reconnecting…"
        "error" -> "Connection failed"
        "paused" -> "Paused"
        "preview" -> "Preview"
        else -> "Offline"
    }
    val maintained: Boolean get()=phase in listOf("connected","connecting","reconnecting","paused")
}

/** Materialize legacy app-wide routing once; all subsequent choices belong to endpoints. */
internal fun migratedServerRoutes(routes: JSONObject,endpoints: List<String>,legacyBuiltIn: Boolean): JSONObject {
    val result=JSONObject(routes.toString())
    endpoints.forEach {endpoint->
        if(result.optString(endpoint) !in listOf("phone","builtin")) result.put(endpoint,if(legacyBuiltIn) "builtin" else "phone")
    }
    return result
}
