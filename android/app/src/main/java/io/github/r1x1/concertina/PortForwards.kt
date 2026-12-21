package io.github.r1x1.concertina

import android.content.*
import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class DetectedPort(val host: String, val port: Int, val process: String) {
    val target get() = forwardTarget(host, port)
}

data class PortDiscovery(val state: String, val items: List<DetectedPort> = emptyList()) {
    companion object {
        internal fun parse(value: JSONObject): PortDiscovery {
            val items = value.optJSONArray("items").objects { it as? JSONObject }.mapNotNull { item ->
                val host = item?.optString("host").orEmpty()
                val port = item?.optInt("port") ?: return@mapNotNull null
                if (host.isBlank() || port !in 1..65535) return@mapNotNull null
                DetectedPort(host, port, if (item.isNull("process")) "" else item.optString("process"))
            }
            return PortDiscovery(value.optString("state"), items)
        }
    }
}

private fun forwardTarget(host: String, port: Int) = if (':' in host) "[$host]:$port" else "$host:$port"

internal class ForwardUnavailable(message: String): IllegalStateException(message)

internal enum class ForwardLifetime(val wire: String, val label: String, val limit: String) {
    SAVED("saved","",""),
    BROWSER("browser","Temporary browser link","Closes after 30 minutes"),
    CALLBACK("callback","Sign-in callback","Closes after the reply or 5 minutes"),
}

internal data class PortForward(
    val id: String,val server: String,val host: String,val port: Int,
    val phase: String="connecting",val address: String="",val error: String="",
    val serverId: String="",val endpoint: String="",val session: String="",val localPort: Int=0,val generation: Long=0,val scheme: String="http",
    val route: RexHost = RexHost.Local,
    val lifetime: ForwardLifetime = ForwardLifetime.SAVED,
) {
    val temporary get() = lifetime != ForwardLifetime.SAVED
    val location get() = route.location(server)
    fun matches(profile: ServerProfile, origin: RexHost, host: String, port: Int) =
        serverId == profile.id && endpoint == profile.endpoint && route.id == origin.id &&
            this.host == host && this.port == port

    fun saved(): JSONObject {
        check(!temporary)
        return JSONObject().put("id",id).put("server",server).put("server_id",serverId)
        .put("endpoint",endpoint).put("session",session).put("host",host).put("port",port)
        .put("local_port",localPort).put("scheme",scheme).put("route",route.id).put("route_label",route.label)
    }

    companion object {
        fun restore(v: JSONObject): PortForward {
            val route = if (v.has("route")) {
                val id = v.getString("route")
                RexHost(id, v.optString("route_label").rexLabel().ifBlank { id })
            } else RexHost.Local
            return PortForward(v.getString("id"),v.getString("server"),v.getString("host"),v.getInt("port"),"stopped",
                serverId=v.getString("server_id"),endpoint=ServerProfile.normalizeEndpoint(v.getString("endpoint")),
                session=v.getString("session"),localPort=v.optInt("local_port"),
                scheme=v.optString("scheme","http").takeIf {it in listOf("http","https")} ?: "http",route=route)
        }
    }
    val url get()="$scheme://$address"
    val target get()=forwardTarget(host, port)
    val running get()=phase in listOf("connecting","active","reconnecting")
    val boundPort get()=address.substringAfterLast(':').toIntOrNull() ?: localPort
}
internal data class ForwardServer(
    val profile: ServerProfile, val session: String, val connected: Boolean,
    val route: RexHost = RexHost.Local, val hosts: List<RexHost> = emptyList(),
) {
    fun resolve(id: String) = if (id.isEmpty()) RexHost.Local else hosts.find { it.id == id }
}
internal data class ForwardConflict(val id: String,val owner: String?)
internal data class ForwardLinkNotice(
    val id: String,val title: String,val url: String="",val error: String="",val autoOpen: Boolean=false
)

internal fun connectedForwardServer(servers: List<ForwardServer>,serverId: String,endpoint: String): ForwardServer? =
    servers.firstOrNull {
        it.profile.enabled && it.profile.id==serverId && it.profile.endpoint==endpoint && it.connected && it.session.isNotBlank()
    }

internal object PortForwards {
    val items=mutableStateListOf<PortForward>()
    // Temporary listeners have no preference entry, restart path, conflict
    // policy or pending URL. The foreground service receives only the ID.
    private val temporary=mutableStateListOf<PortForward>()
    private val pending=mutableMapOf<String,CompletableDeferred<PortForward>>()
    val all get() = temporary + items
    fun current(id: String?) = temporary.find {it.id==id} ?: items.find {it.id==id}
    var notice by mutableStateOf<String?>(null)
    var conflict by mutableStateOf<ForwardConflict?>(null)
    var linkNotice by mutableStateOf<ForwardLinkNotice?>(null)
    var approval by mutableStateOf<PortForward?>(null)
        private set
    private val pendingLinks=mutableMapOf<String,LoopbackLink>()
    private lateinit var app: Context
    private val preferences get()=app.getSharedPreferences("forwards",Context.MODE_PRIVATE)
    var policy by mutableStateOf(PortConflictPolicy.ASK);private set
    fun initialize(context: Context) {
        app=context.applicationContext
        policy=PortConflictPolicy.decode(preferences.getString("conflict_policy",null))
        runCatching {
            val saved=JSONArray(preferences.getString("saved","[]"))
            repeat(minOf(saved.length(),64)) {index->runCatching {
                val v=saved.getJSONObject(index)
                val item = PortForward.restore(v)
                require(item.port in 1..65535 && item.localPort in 0..65535 && item.host.isNotBlank())
                if(items.none {it.id==item.id}) items.add(item)
            }}
        }
    }
    fun changePolicy(value: PortConflictPolicy) {policy=value;preferences.edit().putString("conflict_policy",value.name).apply()}
    fun persist() {
        preferences.edit().putString("saved", JSONArray(items.map { it.saved() }).toString()).apply()
    }
    fun update(value: PortForward) {
        val list=if(value.temporary) temporary else items
        val at=list.indexOfFirst {it.id==value.id}
        if(at>=0) list[at]=value
    }

    suspend fun reserve(server: ServerProfile,session: String,route: RexHost,host: String,port: Int,
        lifetime: ForwardLifetime): PortForward {
        require(lifetime!=ForwardLifetime.SAVED && session.isNotBlank() && port in 1..65535)
        require(host in listOf("127.0.0.1","localhost","::1"))
        if (all.count {it.running}>=64) throw ForwardUnavailable("All phone forward slots are in use.")
        val id=UUID.randomUUID().toString()
        val localPort=if(lifetime==ForwardLifetime.CALLBACK) port else 0
        val item=PortForward(id,server.label,host,port,serverId=server.id,endpoint=server.endpoint,
            session=session,localPort=localPort,generation=1,route=route,lifetime=lifetime)
        val result=CompletableDeferred<PortForward>()
        pending[id]=result
        temporary.add(item)
        var reserved=false
        try {
            app.startForegroundService(Intent(app,PortForwardService::class.java).setAction(PortForwardService.ADD).putExtra("id",id))
            val ready=result.await()
            check(current(id)==ready && ready.phase=="active" && ready.boundPort>0 &&
                (localPort==0 || ready.boundPort==localPort)) {"The temporary forward stopped."}
            reserved=true
            return ready
        } finally {
            pending.remove(id)
            if(!reserved && current(id)!=null) stop(app,id)
        }
    }

    fun finishTemporary(item: PortForward, error: String?=null) {
        if(!item.temporary || !temporary.removeAll {it.id==item.id}) return
        val result=pending.remove(item.id)
        if(result!=null) result.completeExceptionally(ForwardUnavailable(error ?: "The temporary forward stopped."))
        else if(error!=null) notice=error
    }
    fun start(server: ServerProfile,session: String,host: String,port: Int,localPort: Int,route: RexHost=RexHost.Local): String {
        val existing=items.firstOrNull { it.matches(server, route, host, port) }
        if(existing?.running==true) return existing.id
        val item=PortForward(existing?.id ?: UUID.randomUUID().toString(),server.label,host,port,"stopped",
            serverId=server.id,endpoint=server.endpoint,session=session,localPort=localPort,generation=existing?.generation ?: 0,scheme=existing?.scheme ?: "http",route=route)
        if(existing==null) {if(items.size>=64) {notice="Remove a saved forward before adding another.";return ""};items.add(item)} else update(item)
        persist();requestStart(item.id)
        return item.id
    }
    fun openLink(server: ServerProfile,session: String,link: LoopbackLink,route: RexHost=RexHost.Local) {
        dismissLinkNotice()
        val existing=items.firstOrNull { it.matches(server, route, link.host, link.port) }
        val id=existing?.id ?: UUID.randomUUID().toString()
        if(existing==null) {
            if(items.size>=64) {linkNotice=ForwardLinkNotice("limit","Port forwarding",error="Remove a saved forward before adding another.");return}
            items.add(PortForward(id,server.label,link.host,link.port,"stopped",serverId=server.id,endpoint=server.endpoint,session=session,localPort=link.port,route=route,scheme=java.net.URI(link.original).scheme.lowercase()));persist()
        } else {update(existing.copy(route=route,session=if(existing.running) existing.session else session,scheme=java.net.URI(link.original).scheme.lowercase()));persist()}
        if(existing?.running!=true && conflict?.id!=id) requestStart(id)
        pendingLinks[id]=link
        linkNotice=ForwardLinkNotice(id,"${route.location(server.label)} · ${link.port}")
        if(existing?.phase=="active") ready(existing)
    }
    fun requestStart(id: String) {
        val item=items.firstOrNull {it.id==id && !it.running} ?: return
        if(approval==item) return
        cancelApproval()
        approval=item
    }
    fun cancelApproval() {
        val id=approval?.id ?: return
        approval=null
        pendingLinks.remove(id)
        if(linkNotice?.id==id) linkNotice=null
    }
    fun approve(context: Context) {
        val item=approval ?: return
        approval=null
        if(items.firstOrNull {it.id==item.id}==item) startApproved(context,item.id)
    }
    private fun startApproved(context: Context,id: String,port: Int?=null,bypassConflict: Boolean=false) {
        val saved=items.firstOrNull {it.id==id} ?: return
        if(saved.running) return
        val item=saved.copy(localPort=port ?: saved.localPort)
        update(item)
        val owner=items.firstOrNull {it.id!=id && it.running && item.localPort>0 && it.boundPort==item.localPort}
        if(owner!=null && !bypassConflict) {
            when(policy) {
                PortConflictPolicy.ASK->{conflict=ForwardConflict(id,owner.id);return}
                PortConflictPolicy.AUTO->{startApproved(context,id,0,true);return}
                PortConflictPolicy.REPLACE->{stop(context,owner.id);startApproved(context,id,item.localPort,true);return}
            }
        }
        update(item.copy(phase="connecting",address="",error="",generation=item.generation+1));persist()
        try {context.startForegroundService(Intent(context,PortForwardService::class.java).setAction(PortForwardService.ADD).putExtra("id",id))}
        catch(e: Exception) {val failure=item.copy(phase="failed",error=e.message ?: "Could not start forward",generation=item.generation+1);update(failure);notice=failure.error;failed(failure)}
    }
    fun portBusy(context: Context,id: String) {
        val item=items.firstOrNull {it.id==id} ?: return
        update(item.copy(phase="stopped",address="",error="Phone port ${item.localPort} is in use."))
        val owner=items.firstOrNull {it.id!=id && it.running && it.boundPort==item.localPort}
        if(policy==PortConflictPolicy.AUTO) startApproved(context,id,0,true)
        else if(policy==PortConflictPolicy.REPLACE && owner!=null) {stop(context,owner.id);startApproved(context,id,bypassConflict=true)}
        else conflict=ForwardConflict(id,owner?.id)
    }
    fun dismissLinkNotice() {linkNotice?.let {pendingLinks.remove(it.id)};linkNotice=null}
    fun cancelConflict() {conflict?.let {pendingLinks.remove(it.id);if(linkNotice?.id==it.id) linkNotice=null};conflict=null}
    fun resolve(context: Context,replace: Boolean) {
        val choice=conflict ?: return;conflict=null
        if(!replace) {startApproved(context,choice.id,0,true);return}
        val target=items.firstOrNull {it.id==choice.id} ?: return
        val owner=items.firstOrNull {it.id==choice.owner && it.running && it.boundPort==target.localPort}
        if(owner!=null) stop(context,owner.id)
        startApproved(context,target.id)
    }
    fun markStopped(id: String): PortForward? {
        val current=current(id)
        if(current?.temporary==true) {
            finishTemporary(current)
            return current
        }
        if(approval?.id==id) cancelApproval()
        if(conflict?.id==id) cancelConflict()
        pendingLinks.remove(id)
        current?.let {update(it.copy(phase="stopped",address="",error="",generation=it.generation+1))}
        if(linkNotice?.id==id) linkNotice=null
        persist();return current
    }
    fun stop(context: Context,id: String) {
        val current=markStopped(id)
        context.startService(Intent(context,PortForwardService::class.java).setAction(PortForwardService.CLOSE).putExtra("id",id).putExtra("generation",current?.generation ?: Long.MAX_VALUE))
    }
    fun remove(context: Context,id: String) {stop(context,id);items.removeAll {it.id==id};persist()}
    fun stopServer(context: Context, serverId: String) {
        all.filter { it.serverId == serverId }.forEach { item ->
            if (item.running) stop(context, item.id)
            else if (approval?.id == item.id || conflict?.id == item.id) markStopped(item.id)
        }
    }
    fun forgetServer(context: Context,serverId: String) {all.filter {it.serverId==serverId}.map {it.id}.forEach {remove(context,it)}}
    fun ready(item: PortForward) {
        if(item.temporary) {pending[item.id]?.complete(item);return}
        val link=pendingLinks.remove(item.id) ?: return
        linkNotice=ForwardLinkNotice(item.id,"${item.location} · ${item.port} → ${item.boundPort}",
            link.forwarded(item.address),autoOpen=true)
    }
    fun failed(item: PortForward) {
        if(pendingLinks.remove(item.id)!=null) {
            linkNotice=ForwardLinkNotice(item.id,item.location,error=item.error)
            if(notice==item.error) notice=null
        }
    }
    fun openBrowser(context: Context,url: String, onError: (String) -> Unit = { notice = it }): Boolean = runCatching {
        require(TerminalLinks.webUrl(url)!=null)
        context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));true
    }.getOrElse {onError("No browser is available to open this link.");false}
}
