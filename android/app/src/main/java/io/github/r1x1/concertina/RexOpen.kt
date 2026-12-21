package io.github.r1x1.concertina

import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import org.json.JSONObject

internal class RequestedPort(val host: String,val port: Int) {
    init {
        require(host in listOf("localhost","127.0.0.1","::1") && port in 1..65535)
    }
    fun address(number: Int = port) = if (host=="::1") "[$host]:$number" else "$host:$number"

    companion object {
        fun parse(value: JSONObject): RequestedPort {
            val number = value.get("port")
            require(number is Int || number is Long)
            val port = (number as Number).toLong()
            require(port in 1..65535)
            return RequestedPort((value.get("host") as String).lowercase(),port.toInt())
        }
    }
}

/** The control actor, never the URL or current selection, supplies these fields. */
internal class OpenSource(value: JSONObject) {
    private fun JSONObject.text(name: String) = (opt(name) as? String).orEmpty()
    val requester = value.text("requester")
    val name = value.text("name").rexLabel(100)
    val kind = value.text("kind").rexLabel(48)
    val session = value.text("session")
    val block = value.text("block")
    val creator = value.text("creator")
    val host = value.text("host")
    val location = if (session.isBlank()) "" else listOf(
        value.text("sessionLabel").ifBlank { session },
        value.text("windowLabel").ifBlank { value.text("window") },
        value.text("blockLabel").ifBlank { block }
    ).joinToString(" · ") { it.rexLabel(128) }

    init {
        require(requester.isNotBlank() && session.isBlank()==block.isBlank())
        require(session.isBlank() || value.text("window").isNotBlank())
    }

    fun route(catalog: RexCatalog): RexHost =
        if (host.isBlank()) RexHost.Local else catalog.hosts.find { it.id == host } ?: RexHost(host,host)
}

// This object intentionally has no generated toString. An open URL may contain
// a short-lived authorization code or state. Keep it out of diagnostic strings.
internal class RexOpen private constructor(
    val source: OpenSource, val url: String, override val title: String,
    val file: TerminalLinks.FileReference? = null, val local: RequestedPort? = null,
    val callback: RequestedPort? = null,
): RequestContent {
    val needsNetwork get() = file!=null || local!=null || callback!=null
    override val category = when {
        file != null -> "Remote file"
        callback != null -> "Browser sign-in"
        local != null -> "Forwarded link"
        else -> "Web link"
    }

    fun browserUrl(localPort: Int?): String {
        require(file==null)
        if (local==null) return url
        require(localPort!=null && localPort in 1..65535)
        return LoopbackLink(url,local.host,local.port).forwarded(local.address(localPort))
    }

    fun previewMayRunScripts(settings: FileHandling): Boolean {
        val reference = file ?: return false
        val mode = sourceSyntax(title).mode
        return settings.scriptsFor(mode) && !settings.openSource(mode, reference.line)
    }

    fun download(server: ServerProfile,state: AppState): FileDownloadTarget {
        val reference = requireNotNull(file)
        val wsl = reference.path.startsWith('/') && (source.host.isBlank() ||
            state.windows.any { window -> window.blocks.any { it.id==source.block && it.details.host==source.host } }) &&
            state.usesWsl(server,source.block)
        return FileDownloadTarget(server,source.session,source.block,reference.path,wsl,
            reference.line,reference.endLine,source.route(state.catalog))
    }

    companion object {
        fun parse(item: JSONObject): RexOpen {
            require(item.optString("action")=="client.url.open")
            val source = OpenSource(item.getJSONObject("source"))
            val args = item.getJSONObject("args")
            val url = args.get("url") as String
            require(url.length in 1..32768 && safe(url))
            val uri = URI(url)
            val hint = if (args.isNull("forward")) null else RequestedPort.parse(args.getJSONObject("forward"))
            if (uri.scheme.equals("file",true)) {
                require(hint==null && source.session.isNotBlank() && source.creator==ShellCreator)
                require(uri.rawAuthority.orEmpty().lowercase() in listOf("","localhost","wsl.localhost"))
                require(uri.rawFragment==null || uri.rawFragment.matches(Regex("L[0-9]+(-L?[0-9]+)?")))
                require(safe(uri.path) && '\\' !in uri.path && '\uFFFD' !in uri.path &&
                    uri.path.split('/').none { it=="." || it==".." })
                val file = requireNotNull(TerminalLinks.requestedFile(url))
                return RexOpen(source,url,file.path.substringAfterLast('/').substringAfterLast('\\'),file)
            }
            val local = webAddress(uri)
            val callback = callback(uri,hint)
            if (local!=null || callback!=null) require(source.session.isNotBlank())
            val scheme = uri.scheme.lowercase()
            return RexOpen(source,scheme + url.drop(uri.scheme.length),"$scheme://${uri.rawAuthority}",
                local=local,callback=callback)
        }

        private fun safe(value: String) = value.none {
            it.isISOControl() || it.category==CharCategory.FORMAT || it.category==CharCategory.LINE_SEPARATOR ||
                it.category==CharCategory.PARAGRAPH_SEPARATOR
        }

        private fun webAddress(uri: URI): RequestedPort? {
            require(uri.scheme?.lowercase() in listOf("http","https") && uri.rawUserInfo==null)
            val host = requireNotNull(uri.host).removeSurrounding("[","]").lowercase()
            val authority = (if (':' in host) "[$host]" else host) + if (uri.port==-1) "" else ":${uri.port}"
            require(uri.rawAuthority.equals(authority,true) && '%' !in host && !host.endsWith("."))
            val port = if (uri.port!=-1) uri.port else if (uri.scheme.equals("https",true)) 443 else 80
            require(port in 1..65535)
            if (host in listOf("localhost","127.0.0.1","::1")) return RequestedPort(host,port)
            // A browser may interpret shorthand, octal, integer, mapped IPv6
            // or wildcard spellings as phone-local. Never dispatch these.
            require(!host.endsWith(".localhost"))
            if (':' in host) {
                require(host.all { it in "0123456789abcdef:" })
                val literal = InetAddress.getByName(host)
                require(!literal.isLoopbackAddress && !literal.isAnyLocalAddress && literal.address.size==16)
            } else if (host.substringAfterLast('.').matches(Regex("(?:[0-9]+|0x[0-9a-f]*)"))) {
                val parts = host.split('.')
                require(parts.size==4 && parts.all { part ->
                    val n = part.toIntOrNull()
                    n!=null && n in 0..255 && n.toString()==part
                })
                require(parts.first()!="127" && parts.first()!="0")
            }
            return null
        }

        private fun callback(uri: URI,hint: RequestedPort?): RequestedPort? {
            val redirects = uri.rawQuery.orEmpty().split('&').filter {
                URLDecoder.decode(it.substringBefore('='),"UTF-8")=="redirect_uri"
            }
            if (redirects.isEmpty()) return hint
            require(redirects.size==1)
            val redirect = URI(URLDecoder.decode(redirects.single().substringAfter('=',""),"UTF-8"))
            val loopback = if (redirect.scheme?.lowercase() in listOf("http","https")) webAddress(redirect) else null
            if (hint!=null) require(loopback?.host==hint.host && loopback.port==hint.port)
            // Older rex-open versions send only the OAuth redirect_uri. Give
            // these callbacks the same explicit approval and exact reservation.
            return loopback
        }
    }
}
