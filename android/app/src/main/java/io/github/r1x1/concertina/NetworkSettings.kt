package io.github.r1x1.concertina

import android.app.Application
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.net.NetworkInterface
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

open class ConcertinaApplication: Application() {
    override fun onCreate() {super.onCreate(); PortForwards.initialize(this); NetworkSettings.initialize(this)}
}

/** Keys are encrypted individually with an app-only, non-exportable Android Keystore key. */
internal object NetworkSettings {
    private lateinit var context: Application
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val mutex=Mutex()
    val status=MutableStateFlow(JSONObject())
    val tailState=MutableStateFlow(JSONObject())
    private val stateChanges=kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    fun tailStateChanged() {stateChanges.trySend(Unit)}
    private val promptStatus=MutableStateFlow(JSONObject())
    private val deferredHosts=MutableStateFlow<Map<String,DeferredHostKey>>(emptyMap())
    val prompts=combine(promptStatus, deferredHosts, ::sshPrompts)
    private val promptChanges=kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private val applied=MutableStateFlow<JSONObject?>(null)
    fun promptsChanged() { promptChanges.trySend(Unit) }
    suspend fun observeConnectionChanges(onChange: ((String)->Boolean)->Unit) {
        var previous=applied.value
        applied.collect { next->
            val old=previous
            previous=next
            if(old!=null && next!=null && old!==next) onChange { endpoint->
                endpointSettings(old,endpoint)!=endpointSettings(next,endpoint)
            }
        }
    }
    val revision=MutableStateFlow(0L)
    val sshKeys=MutableStateFlow<List<SshKeyInfo>>(emptyList())
    private val serverChecks=Dispatchers.IO.limitedParallelism(2)
    val sshKeyBindings=MutableStateFlow<Map<String,String>>(emptyMap())
    private val preferences get()=context.getSharedPreferences("network",Context.MODE_PRIVATE)
    val builtIn get()=preferences.getBoolean("built_in",false)
    fun route(endpoint: String)=ServerNetworkRoute.decode(JSONObject(preferences.getString("routes","{}")!!).optString(endpoint))
    val tailscaleEnabled get()=!preferences.getBoolean("tailscale_suspended",false) && (builtIn || preferences.getBoolean("tailscale_prepared",false) || JSONObject(preferences.getString("routes",null) ?: "{}").let {routes->routes.keys().asSequence().any {routes.optString(it)=="builtin"}})
    val controlUrl get()=preferences.getString("control_url","").orEmpty()
    /** The built-in Tailscale device name; blank means the default, concertina-android. */
    val hostname get()=preferences.getString("tailscale_hostname","").orEmpty()
    @Synchronized
    internal fun vaultKey(): SecretKey {
        val alias="concertina-ssh"
        val store=KeyStore.getInstance("AndroidKeyStore").apply {load(null)}
        (store.getKey(alias,null) as? SecretKey)?.let {return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun encrypt(text: String): String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply {init(Cipher.ENCRYPT_MODE,vaultKey())}
        return Base64.encodeToString(cipher.iv+cipher.doFinal(text.toByteArray()),Base64.NO_WRAP)
    }
    private fun decrypt(text: String): String {
        val bytes=Base64.decode(text,Base64.NO_WRAP)
        return String(Cipher.getInstance("AES/GCM/NoPadding").apply {init(Cipher.DECRYPT_MODE,vaultKey(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))}.doFinal(bytes.copyOfRange(12,bytes.size)))
    }
    private fun keyLibrary()=SshKeyLibrary(preferences.getString("ssh_library",null))
    fun connectionKey(endpoint: String): String {
        val library=keyLibrary()
        return library.selected(endpoint)?.let { decrypt(library.secret(it)) }.orEmpty()
    }
    fun selectedKey(endpoint: String)=keyLibrary().selected(endpoint)
    suspend fun checkServer(endpoint: String,route: ServerNetworkRoute,keyId: String?): ServerUrlCheck =
        withContext(serverChecks) {
            val response=try {
                val key=keyId?.takeIf { endpoint.startsWith("ssh://") }?.let {decrypt(keyLibrary().secret(it))}.orEmpty()
                suspendCancellableCoroutine<JSONObject> { reply ->
                    val id=NativeBridge.createProbe()
                    reply.invokeOnCancellation {NativeBridge.cancelProbe(id)}
                    try {
                        if(reply.isActive) reply.resumeWith(Result.success(JSONObject(NativeBridge.probeServer(id,endpoint,route==ServerNetworkRoute.BUILTIN,key))))
                    } finally {NativeBridge.cancelProbe(id)}
                }
            } catch(error: Exception) {
                if(error is CancellationException) throw error
                return@withContext ServerUrlCheck.Error("Connection check failed")
            }
            val failure=response.optString("error")
            if(failure.isBlank()) ServerUrlCheck.Reachable(RexServerInfo.parse(response))
            else ServerUrlCheck.Error(serverCheckFailure(failure))
        }

    fun remoteClipboardAllowed(endpoint: String)=preferences.getBoolean("clipboard:$endpoint",false)
    fun allowRemoteClipboard(endpoint: String,allowed: Boolean) {
        preferences.edit().putBoolean("clipboard:$endpoint",allowed).apply()
    }
    fun hasKey(endpoint: String)=selectedKey(endpoint)!=null
    fun keyEndpoints(id: String)=keyLibrary().endpoints(id)
    private fun saveLibrary(library: SshKeyLibrary) {
        check(preferences.edit().putString("ssh_library",library.encode()).commit()) {"Could not save SSH keys"}
        sshKeys.value=library.list();sshKeyBindings.value=library.assigned()
    }
    private fun migrateKeys() {
        if(!preferences.contains("ssh_library")) {
            val library=SshKeyLibrary.migrate(JSONObject(preferences.getString("keys","{}")!!))
            check(preferences.edit().putString("ssh_library",library.encode()).remove("keys").commit()) {"Could not migrate SSH keys"}
        }
        val library=keyLibrary();sshKeys.value=library.list();sshKeyBindings.value=library.assigned()
    }
    private fun command(type: String,body: JSONObject=JSONObject()): JSONObject = JSONObject(NativeBridge.networkCommand(body.put("type",type).toString()))
    fun initialize(application: Context) {
        context=application.applicationContext as Application
        if(!preferences.getBoolean("per_server_routes",false)) {
            val app=context.getSharedPreferences("rex",Context.MODE_PRIVATE)
            val endpoints=SavedServers.decode(app.getString("servers",null),app.getString("endpoint","").orEmpty()).map {it.endpoint}
            val routes=migratedServerRoutes(JSONObject(preferences.getString("routes","{}")!!),endpoints,builtIn)
            preferences.edit().putString("routes",routes.toString()).putBoolean("tailscale_prepared",tailscaleEnabled)
                .putBoolean("built_in",false).putBoolean("per_server_routes",true).commit()
        }
        migrateKeys()
        // Install configuration before any terminal or monitoring service can connect.
        val manager=context.getSystemService(android.net.ConnectivityManager::class.java)
        val current=manager.activeNetwork
        interfaces(current?.let(manager::getLinkProperties))
        configure()
        scope.launch {
            for(signal in stateChanges) mutex.withLock {
                tailState.value=command("tail_state")
                if(status.subscriptionCount.value>0) status.value=command("status")
            }
        }
        scope.launch {
            for(signal in promptChanges) mutex.withLock { promptStatus.value=command("prompts") }
        }
        scope.launch {
            status.subscriptionCount.map {it>0}.distinctUntilChanged().collectLatest {observed->
                if(observed) while(isActive) {
                    runCatching {refreshStatus()}
                    delay(10_000)
                }
            }
        }
        val changes=kotlinx.coroutines.channels.Channel<android.net.LinkProperties?>(kotlinx.coroutines.channels.Channel.CONFLATED)
        scope.launch {for(properties in changes) interfaces(properties)}
        runCatching {manager.registerDefaultNetworkCallback(object: android.net.ConnectivityManager.NetworkCallback() {
            private var active=current
            override fun onAvailable(network: android.net.Network) {active=network}
            override fun onLost(network: android.net.Network) {
                if(active==network) {active=null;changes.trySend(null)}
            }
            override fun onLinkPropertiesChanged(network: android.net.Network,properties: android.net.LinkProperties) {
                if(active==network) changes.trySend(properties)
            }
        })}
    }
    private fun interfaces(properties: android.net.LinkProperties?) {
        val list=JSONArray()
        runCatching {NetworkInterface.getNetworkInterfaces()?.toList()?.forEach {item->
            var flags=0
            if(item.isUp) flags=flags or 1
            if(item.interfaceAddresses.any {it.broadcast!=null}) flags=flags or 2
            if(item.isLoopback) flags=flags or 4
            if(item.isPointToPoint) flags=flags or 8
            if(item.supportsMulticast()) flags=flags or 16
            list.put(JSONObject().put("name",item.name).put("index",item.index).put("mtu",item.mtu).put("flags",flags)
                .put("addresses",JSONArray(item.interfaceAddresses.map {"${it.address.hostAddress?.substringBefore('%')}/${it.networkPrefixLength}"})))
        }}
        val gateway=properties?.routes?.firstOrNull {it.isDefaultRoute && it.gateway is java.net.Inet4Address}?.gateway?.hostAddress
        command("interfaces",JSONObject().put("interfaces",list)
            .put("default_interface",properties?.interfaceName.orEmpty()).put("gateway",gateway.orEmpty()))
    }
    private fun configure(): String? {
        val config=JSONObject().put("built_in",builtIn).put("control_url",controlUrl).put("hostname",hostname).put("directory",context.filesDir.resolve("tailscale").absolutePath)
            .put("built_in_suspended",preferences.getBoolean("tailscale_suspended",false)).put("built_in_enabled",tailscaleEnabled).put("routes",JSONObject(preferences.getString("routes","{}")!!))
            .put("trusted",JSONObject(preferences.getString("trusted","{}")!!)).put("bindings",JSONObject(sshKeyBindings.value))
        val error=command("configure",JSONObject().put("config",config)).optString("error").takeIf {it.isNotEmpty()}
        if(error==null) {applied.value=config;revision.value=revision.value+1;tailStateChanged()}
        return error
    }
    suspend fun save(enabled: Boolean,url: String): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val trimmed=url.trim().trimEnd('/')
        if(trimmed.isNotEmpty()) {
            val uri=runCatching {java.net.URI(trimmed)}.getOrNull()
            if(uri==null || uri.scheme != "https" || uri.host.isNullOrEmpty() || uri.userInfo!=null || uri.query!=null || uri.fragment!=null) return@withLock "Enter a complete control server HTTPS URL"
        }
        preferences.edit().putBoolean("built_in",enabled).apply {if(enabled) putBoolean("tailscale_suspended",false)}.putString("control_url",trimmed).commit()
        configure()
    }}
    suspend fun saveRoute(endpoint: String,route: ServerNetworkRoute): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val routes=JSONObject(preferences.getString("routes","{}")!!)
        if(ServerNetworkRoute.decode(routes.optString(endpoint))==route) return@withLock null
        routes.put(endpoint,route.key)
        preferences.edit().putString("routes",routes.toString()).commit()
        configure()
    }}
    suspend fun prepareBuiltIn(url: String,name: String=hostname): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val trimmed=url.trim().trimEnd('/')
        if(trimmed.isNotEmpty()) {
            val uri=runCatching {java.net.URI(trimmed)}.getOrNull()
            if(uri==null || uri.scheme != "https" || uri.host.isNullOrEmpty() || uri.userInfo!=null || uri.query!=null || uri.fragment!=null) return@withLock "Enter a complete control server HTTPS URL"
        }
        val device=TailscaleHostname.normalize(name) ?: return@withLock TailscaleHostname.ERROR
        val previousUrl=controlUrl
        val previousName=hostname
        val prepared=preferences.getBoolean("tailscale_prepared",false)
        val suspended=preferences.getBoolean("tailscale_suspended",false)
        if(prepared && !suspended && previousUrl==trimmed && previousName==device) return@withLock null
        fun store(preparedValue: Boolean,suspendedValue: Boolean,control: String,deviceName: String) =
            preferences.edit().putBoolean("tailscale_prepared",preparedValue).putBoolean("tailscale_suspended",suspendedValue)
                .putString("control_url",control).putString("tailscale_hostname",deviceName).commit()
        if(!store(true,false,trimmed,device)) return@withLock "Could not save network settings"
        var applied=false
        try {configure().also {applied=it==null}}
        finally {if(!applied) store(prepared,suspended,previousUrl,previousName)}
    }}
    suspend fun cancelLogin(): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val response=command("cancel_login")
        val error=response.optString("error").takeIf {it.isNotBlank()}
        if(error==null) {
            preferences.edit().putBoolean("tailscale_suspended",true).putBoolean("tailscale_prepared",false).commit()
            // Do not reconfigure or bump the revision: phone-network SSH/Rex
            // connections must remain untouched by cancelling an enrollment.
        }
        tailStateChanged()
        error
    }}
    suspend fun refreshStatus()=withContext(Dispatchers.IO) {mutex.withLock {status.value=command("status")}}
    suspend fun addKey(name: String,text: String,passphrase: String): SshKeyImportResult = withContext(Dispatchers.IO) {mutex.withLock {
        if(name.trim().isEmpty() || name.trim().length>80) return@withLock SshKeyImportResult(error="Enter a key name of up to 80 characters")
        if(text.toByteArray().size>131072) return@withLock SshKeyImportResult(error="SSH key is too large")
        val response=command("import_key",JSONObject().put("key",text).put("passphrase",passphrase))
        if(response.has("error")) return@withLock SshKeyImportResult(error=response.getString("error"))
        val library=keyLibrary()
        val id=library.add(name,response.getString("fingerprint"),response.getString("kind"),encrypt(response.getString("key")))
        saveLibrary(library) // An unassigned key must not restart any connections.
        SshKeyImportResult(id=id)
    }}
    suspend fun assignKey(endpoint: String,id: String?): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val library=keyLibrary()
        if(library.selected(endpoint)==id) return@withLock null
        library.assign(endpoint,id);saveLibrary(library);configure()
    }}
    suspend fun renameKey(id: String,name: String): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val library=keyLibrary();library.rename(id,name);saveLibrary(library);null
    }}
    suspend fun deleteKey(id: String): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val library=keyLibrary();val used=library.endpoints(id).isNotEmpty()
        library.remove(id);saveLibrary(library);if(used) configure() else null
    }}
    suspend fun importKey(endpoint: String,text: String,passphrase: String): String? {
        val result=addKey("${runCatching {java.net.URI(endpoint).host}.getOrNull() ?: "Imported"} key",text,passphrase)
        return result.error ?: assignKey(endpoint,result.id)
    }
    suspend fun removeKey(endpoint: String)=assignKey(endpoint,null)
    suspend fun trust(host: String,fingerprint: String)=withContext(Dispatchers.IO) {mutex.withLock {
        val trusted=JSONObject(preferences.getString("trusted","{}")!!).put(host,fingerprint)
        preferences.edit().putString("trusted",trusted.toString()).commit()
        val error=configure()
        tailStateChanged()
        error
    }}
    fun reviewHost(endpoint: String) {
        val host = sshHostIdentity(endpoint) ?: return
        deferredHosts.update { it - host }
    }
    suspend fun dismissHost(host: String,fingerprint: String,previous: String,promptId: Long): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val response=command("dismiss_host",JSONObject().put("host",host).put("fingerprint",fingerprint).put("prompt_id",promptId))
        val error=response.optString("error").takeIf {it.isNotBlank()}
        if (error == null) {
            deferredHosts.update { it + (host to DeferredHostKey(fingerprint, previous)) }
        }
        tailStateChanged()
        error
    }}
    fun forget(endpoint: String,remaining: List<String>) {scope.launch {mutex.withLock {
        val library=keyLibrary();if(endpoint !in remaining) library.assign(endpoint,null)
        val trusted=JSONObject(preferences.getString("trusted","{}")!!)
        sshHostIdentity(endpoint)?.let {host->if(remaining.none {sshHostIdentity(it)==host}) trusted.remove(host)}
        val routes=JSONObject(preferences.getString("routes","{}")!!)
        if(endpoint !in remaining) routes.remove(endpoint)
        saveLibrary(library)
        preferences.edit().apply { if(endpoint !in remaining) remove("clipboard:$endpoint") }.putString("trusted",trusted.toString()).putString("routes",routes.toString()).commit();configure()
    }}}
    suspend fun login(): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val error=command("login").optString("error").takeIf {it.isNotEmpty()}
        tailState.value=command("tail_state")
        error
    }}
}

internal fun sshHostIdentity(endpoint: String): String? = runCatching {
    val uri = java.net.URI(endpoint)
    val host = uri.host?.lowercase()?.removeSurrounding("[", "]") ?: return null
    if (uri.scheme != "ssh") null else "${if (':' in host) "[$host]" else host}:${if (uri.port < 0) 22 else uri.port}"
}.getOrNull()

internal fun endpointSettings(config: JSONObject,endpoint: String): List<Any> {
    val uri=runCatching { java.net.URI(endpoint) }.getOrNull()
    val key=if(uri?.path=="/") endpoint.removeSuffix("/") else endpoint
    val builtIn=when(config.optJSONObject("routes")?.optString(key)) {
        "builtin"->true
        "phone"->false
        else->config.optBoolean("built_in")
    }
    return buildList {
        add(builtIn)
        if(builtIn) {
            add(config.optBoolean("built_in_suspended"));add(config.optBoolean("built_in_enabled"))
            add(config.optString("control_url"))
        }
        if(uri?.scheme=="ssh") {
            val host=uri.host.orEmpty().lowercase()
            add(config.optJSONObject("trusted")?.optString("$host:${if(uri.port<0) 22 else uri.port}").orEmpty())
            add(config.optJSONObject("bindings")?.optString(key).orEmpty())
        }
    }
}

/** Validation for the built-in Tailscale device name: one DNS label, as Tailscale machine names are. */
internal object TailscaleHostname {
    const val DEFAULT="concertina-android"
    const val ERROR="Use letters, digits and hyphens for the device name (up to 63, not starting or ending with a hyphen)."
    private val label=Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
    /** The name to store: blank for the default, lower-cased otherwise; null if Tailscale would not accept it. */
    fun normalize(raw: String): String? {
        val name=raw.trim().lowercase()
        if(name.isEmpty()) return ""
        return name.takeIf {label.matches(it)}
    }
}

