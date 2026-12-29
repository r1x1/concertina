package io.github.r1x1.concertina

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.OffsetDateTime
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

enum class WindowsShell(val key: String, val label: String) {
    WSL("wsl", "WSL"),
    WSL_ADMIN("wsl-admin", "WSL (Admin)"),
    WINDOWS_POWERSHELL("powershell", "Windows PowerShell"),
    POWERSHELL_ADMIN("powershell-admin", "Windows PowerShell (Admin)"),
    POWERSHELL_7("pwsh", "PowerShell 7"),
    COMMAND_PROMPT("cmd", "Command Prompt"),
    SERVER_DEFAULT("server", "Server default");

    companion object {
        fun decode(value: String?) = entries.firstOrNull { it.key == value } ?: WSL
    }
}

internal const val DEFAULT_WSL_DISTRIBUTION="Debian"
private val distributionName=Regex("""[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}""")

data class ServerProfile(
    val id: String,
    val label: String,
    val endpoint: String,
    val icon: ServerIcon = ServerIcon.GLOBE,
    val windowsShell: WindowsShell = WindowsShell.WSL,
    val wslDistribution: String = DEFAULT_WSL_DISTRIBUTION,
    val enabled: Boolean = true,
) {
    companion object {
        val Empty=ServerProfile("__empty__","No server","")
        fun create(
            label: String, endpoint: String, id: String = UUID.randomUUID().toString(),
            icon: ServerIcon = ServerIcon.GLOBE, windowsShell: WindowsShell = WindowsShell.WSL,
            wslDistribution: String = DEFAULT_WSL_DISTRIBUTION,
            enabled: Boolean = true,
        ): ServerProfile {
            require(distributionName.matches(wslDistribution) && !wslDistribution.endsWith('.')) {"Enter a WSL distribution name, such as Debian or Ubuntu-24.04"}
            val normalized=normalizeEndpoint(endpoint)
            val name=label.trim().ifEmpty {URI(normalized).host.substringBefore('.')}
            require(name.length<=64) {"Use a server name of at most 64 characters"}
            require(name.none {it.isISOControl()}) {"Use a single-line server name"}
            return ServerProfile(id, name, normalized, icon, windowsShell, wslDistribution, enabled)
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
    internal fun requested(servers: List<ServerProfile>, remembered: Set<String>) =
        servers.filter { it.enabled && it.id in remembered }

    fun decode(text: String?,legacyEndpoint: String): List<ServerProfile> {
        fun legacy() = runCatching {listOf(ServerProfile.create("Rex server",legacyEndpoint,"legacy"))}.getOrDefault(emptyList())
        if(text==null) return legacy()
        return runCatching {
            val array=JSONArray(text)
            (0 until array.length()).mapNotNull { index -> runCatching {
                val item=array.getJSONObject(index)
                ServerProfile.create(
                    item.optString("label"), item.getString("endpoint"), item.getString("id"),
                    ServerIcon.decode(item.optString("icon")), WindowsShell.decode(item.optString("windowsShell")),
                    item.optString("wslDistribution",DEFAULT_WSL_DISTRIBUTION),
                    item.optBoolean("enabled", true),
                )
            }.getOrNull() }.distinctBy {it.id}.distinctBy {it.endpoint}
        }.getOrElse {legacy()}
    }
    fun encode(servers: List<ServerProfile>): String = JSONArray(servers.map {
        JSONObject().put("id", it.id).put("label", it.label).put("endpoint", it.endpoint)
            .put("icon", it.icon.key).put("windowsShell", it.windowsShell.key).put("wslDistribution",it.wslDistribution)
            .put("enabled", it.enabled)
    }).toString()
}

data class RexServerInfo(
    val version: String = "",
    val platform: String = "",
    val apiRevision: Long? = null,
    val commit: String = "",
    val builtAt: String = "",
    val negotiatedRevision: Long? = null,
) {
    val windows: Boolean get() = platform.substringBefore('_') == "windows"
    // Rex 45–47 supports hosted panes without returning a host record in views.
    val paneHostsKnown: Boolean get() = negotiatedRevision !in 45L..47L

    val platformLabel: String get() {
        val system = when (val name = platform.substringBefore('_')) {
            "windows" -> "Windows"
            "darwin" -> "macOS"
            "linux" -> "Linux"
            "freebsd" -> "FreeBSD"
            else -> name
        }
        val architecture = when (val name = platform.substringAfter('_', "")) {
            "amd64" -> "x86-64"
            "arm64" -> "ARM64"
            "386" -> "x86"
            else -> name
        }
        return listOf(system, architecture).filter(String::isNotBlank).joinToString(" · ")
    }

    val buildLabel: String get() {
        val date = runCatching { OffsetDateTime.parse(builtAt).toLocalDate().toString() }.getOrNull()
        return listOfNotNull(commit.take(10).takeIf(String::isNotBlank), date).joinToString(" · ")
    }

    companion object {
        fun parse(value: JSONObject): RexServerInfo {
            fun text(key: String) = if (value.isNull(key)) "" else value.optString(key)
            return RexServerInfo(
                version = text("version"),
                platform = text("platform"),
                apiRevision = value.optLong("apiRevision", -1).takeIf { it >= 0 },
                commit = text("commit"),
                builtAt = text("builtAt"),
                negotiatedRevision = value.optLong("negotiatedRevision", -1).takeIf { it >= 7 },
            )
        }
    }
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
    data class Reachable(val info: RexServerInfo): ServerUrlCheck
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

data class ServerStatus(
    val phase: String = "disconnected",
    val error: String = "",
    val info: RexServerInfo = RexServerInfo(),
    val identity: String = "",
    val retryAtMs: Long = 0,
    val uncertainInput: Boolean = false,
) {
    val version: String get() = info.version
    val connected: Boolean get()=phase=="connected"
    val label: String get() = serverStatusLabel(serverDisplayPhase(phase, retryAtMs))
    val maintained: Boolean get()=phase in listOf("connected","connecting","reconnecting","paused","offline")
}

internal fun serverDisplayPhase(phase: String, retryAtMs: Long): String =
    if (phase == "reconnecting" && retryAtMs > 0) "waiting" else phase

internal fun serverStatusLabel(phase: String): String = when (phase) {
    "connected" -> "Connected"
    "connecting" -> "Connecting…"
    "reconnecting" -> "Reconnecting…"
    "waiting" -> "Waiting to retry"
    "offline" -> "Server offline"
    "error" -> "Connection failed"
    "paused" -> "Paused"
    "preview" -> "Preview"
    else -> "Offline"
}

/** Materialize legacy app-wide routing once; all subsequent choices belong to endpoints. */
internal fun migratedServerRoutes(routes: JSONObject,endpoints: List<String>,legacyBuiltIn: Boolean): JSONObject {
    val result=JSONObject(routes.toString())
    endpoints.forEach {endpoint->
        if(result.optString(endpoint) !in listOf("phone","builtin")) result.put(endpoint,if(legacyBuiltIn) "builtin" else "phone")
    }
    return result
}

internal fun AppState.paneWindows(block: String): Boolean {
    val details = windows.firstNotNullOfOrNull { window -> window.blocks.find { it.id == block } }?.details
    return if (details != null && details.host.isNotBlank()) details.windows else serverInfo.windows
}

/** The terminal can be running Linux while Rex itself resolves paths on Windows. */
internal fun AppState.usesWsl(server: ServerProfile,block: String): Boolean {
    if(!paneWindows(block)) return false
    val cwd=directories[block].orEmpty()
    return cwd.startsWith('/') || cwd.startsWith("~") ||
        (cwd.isBlank() && server.windowsShell in listOf(WindowsShell.WSL, WindowsShell.WSL_ADMIN))
}

private val wslDrive=Regex("""^/mnt/([a-zA-Z])/(.+)$""")
internal fun wslFilePath(path: String,distribution: String): String {
    if(!path.startsWith('/') || (path.length>=4 && path[2]==':' && path[3]=='/')) return path
    require(distributionName.matches(distribution) && !distribution.endsWith('.'))
    require(!path.startsWith("//") && '\\' !in path && ':' !in path &&
        path.split('/').none {it==".." || it=="."}) {"This WSL path can’t be opened on Windows."}
    val mount=wslDrive.matchEntire(path)
    if(mount!=null) return mount.groupValues[1].uppercase(Locale.ROOT)+":\\"+mount.groupValues[2].replace('/','\\')
    return "\\\\wsl.localhost\\$distribution"+path.replace('/','\\')
}
