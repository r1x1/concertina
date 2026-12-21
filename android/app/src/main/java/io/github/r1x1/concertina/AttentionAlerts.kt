package io.github.r1x1.concertina

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import org.json.JSONObject
import java.util.UUID

/** Consume foreground updates and baseline old completions without replaying them. */
internal class AttentionLedger(saved: String?=null) {
    private val stamps=linkedMapOf<String,String>()
    private val baselinedServers=mutableSetOf<String>()
    private val observedThisRun=mutableSetOf<String>()
    init {runCatching {JSONObject(saved ?: "{}").let {o->o.keys().forEach {key->stamps[key]=o.getString(key)}}}}
    fun key(server: ServerProfile,record: ActivityRecord)=listOf(server.id,server.endpoint,record.key).joinToString("") {"${it.length}:$it"}
    fun observe(server: ServerProfile,records: List<ActivityRecord>,background: Boolean,complete: Boolean=true,seen: (ActivityRecord)->Boolean): List<ActivityRecord> {
        val alerts=mutableListOf<ActivityRecord>()
        val source=listOf(server.id,server.endpoint).joinToString("") {"${it.length}:$it"}
        records.forEach {record->
            val version=record.attentionVersion.ifBlank {listOf(record.state.wire,record.kind,record.updated,record.message).joinToString("\u0000")}
            val stamp=when {record.state==ActivityState.DONE->"done:$version";record.notifiable->"attention:$version";else->"state:${record.state.wire}"}
            val key=key(server,record)
            if(stamps[key]!=stamp) {
                stamps.remove(key);stamps[key]=stamp
                val freshCompletion=record.state!=ActivityState.DONE || source in baselinedServers || key in observedThisRun
                if(record.notifiable && freshCompletion && background && !seen(record)) alerts+=record
            }
            observedThisRun+=key
        }
        if(complete) baselinedServers+=source
        while(stamps.size>2048) {val oldest=stamps.keys.first();stamps.remove(oldest);observedThisRun.remove(oldest)}
        return alerts
    }
    fun encode()=JSONObject(stamps.toMap()).toString()
}

internal data class AlertDestination(val serverId: String,val endpoint: String,val session: String,val block: String,val attentionKey: String,val attentionVersion: String) {
    fun matches(record: ActivityRecord) = record.session == session && record.block == block &&
        attentionKey.isNotBlank() && attentionKey == record.attentionKey && attentionVersion == record.attentionVersion
    fun json()=JSONObject().put("server",serverId).put("endpoint",endpoint).put("session",session).put("block",block).put("key",attentionKey).put("version",attentionVersion)
    companion object {
        fun parse(o: JSONObject)=AlertDestination(o.getString("server"),o.getString("endpoint"),o.getString("session"),o.getString("block"),o.optString("key"),o.optString("version"))
    }
}

/** An exported launcher accepts only opaque, one-use tokens issued by this app. */
internal class AlertDestinations(private val preferences: SharedPreferences) {
    private companion object {
        const val SCHEME = "concertina-alert"
        const val LEGACY_SCHEME = "rexlink-alert"
    }
    private fun entries()=runCatching {JSONObject(preferences.getString("alert_destinations","{}")!!)}.getOrDefault(JSONObject())
    fun issue(target: AlertDestination): Uri {
        val entries=entries();while(entries.length()>=128) entries.remove(entries.keys().next())
        val token=UUID.randomUUID().toString();entries.put(token,target.json())
        preferences.edit().putString("alert_destinations",entries.toString()).apply()
        return Uri.Builder().scheme(SCHEME).authority("open").appendPath(token).build()
    }
    fun consume(uri: Uri?): AlertDestination? {
        if(uri==null || (uri.scheme!=SCHEME && uri.scheme!=LEGACY_SCHEME) || uri.authority!="open" || uri.pathSegments.size!=1) return null
        val entries=entries();val target=entries.optJSONObject(uri.lastPathSegment ?: return null) ?: return null
        entries.remove(uri.lastPathSegment);preferences.edit().putString("alert_destinations",entries.toString()).apply()
        return runCatching {AlertDestination.parse(target)}.getOrNull()
    }
}

internal object BackgroundAlerts {
    const val ENABLED="background_alerts"
    const val GROUP_TASK_ALERTS="task_alerts"
    const val GROUP_SERVICES="background_services"
    const val MONITOR_CHANNEL="background_monitor"
    const val ATTENTION_CHANNEL="attention"
    const val COMPLETION_CHANNEL="attention_done"
    const val TASK_NOTIFICATION_GROUP="concertina.tasks"
    const val ACTION_OPEN_MONITOR="io.github.r1x1.concertina.OPEN_MONITOR"
    const val ACTION_OPEN_ALERT_SETTINGS="io.github.r1x1.concertina.OPEN_ALERT_SETTINGS"
    const val ACTION_OPEN_FORWARDS="io.github.r1x1.concertina.OPEN_FORWARDS"
    data class Feed(
        val endpoint: String, val records: List<ActivityRecord>, val complete: Boolean,
        val phase: String = "connected", val retryAtMs: Long = 0, val retryCount: Int = 0,
        val retryNow: (() -> Unit)? = null,
    ) {
        fun recovery(now: Long): JSONObject? = if (phase == "reconnecting" || phase == "offline") {
            JSONObject().put("phase",phase).put("retryCount",retryCount).put("delayMs",(retryAtMs-now).coerceAtLeast(0))
        } else null
    }
    val workspaceFeeds=kotlinx.coroutines.flow.MutableStateFlow<Map<String,Feed>>(emptyMap())
    val foreground=kotlinx.coroutines.flow.MutableStateFlow(false)
    fun preferences(context: Context)=context.getSharedPreferences("rex",0)
    fun ensureChannels(context: Context) {
        val manager=context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannelGroups(listOf(
            NotificationChannelGroup(GROUP_TASK_ALERTS,"Task alerts"),
            NotificationChannelGroup(GROUP_SERVICES,"Background services"),
        ))
        manager.createNotificationChannel(NotificationChannel(MONITOR_CHANNEL,"Background monitoring",NotificationManager.IMPORTANCE_LOW).apply {
            group=GROUP_SERVICES
            description="Live server and task status while background alerts are on"
            setShowBadge(false);setSound(null,null)
        })
        manager.createNotificationChannel(NotificationChannel(ATTENTION_CHANNEL,"Needs attention & failures",NotificationManager.IMPORTANCE_HIGH).apply {
            group=GROUP_TASK_ALERTS
            description="Approvals, questions, sign-in prompts, and failed tasks"
        })
        manager.createNotificationChannel(NotificationChannel(COMPLETION_CHANNEL,"Task completions",NotificationManager.IMPORTANCE_DEFAULT).apply {
            group=GROUP_TASK_ALERTS
            description="Finished tasks and completed background runs"
        })
    }
    fun channelAllowed(context: Context,channelId: String): Boolean {
        val manager=context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() && (manager.getNotificationChannel(channelId)?.importance ?: 1)!=NotificationManager.IMPORTANCE_NONE
    }
    fun allowed(context: Context): Boolean {
        val manager=context.getSystemService(NotificationManager::class.java)
        if(!manager.areNotificationsEnabled()) return false
        val urgent=(manager.getNotificationChannel(ATTENTION_CHANNEL)?.importance ?: 1)!=NotificationManager.IMPORTANCE_NONE
        val done=(manager.getNotificationChannel(COMPLETION_CHANNEL)?.importance ?: 1)!=NotificationManager.IMPORTANCE_NONE
        return urgent || done
    }
    fun markSeen(preferences: SharedPreferences,endpoint: String,attentionKey: String,attentionVersion: String) {
        if(endpoint.isBlank() || attentionKey.isBlank() || attentionVersion.isBlank()) return
        val prefKey="activity_seen:$endpoint"
        val current=runCatching {JSONObject(preferences.getString(prefKey,"{}").orEmpty())}.getOrDefault(JSONObject())
        if(current.optString(attentionKey)==attentionVersion) return
        current.put(attentionKey,attentionVersion)
        if(current.length()>2048) {
            val keys=current.keys().asSequence().toList()
            keys.take(current.length()-2048).forEach {current.remove(it)}
        }
        preferences.edit {putString(prefKey,current.toString())}
    }
    fun servers(preferences: SharedPreferences): List<ServerProfile> {
        val desired=preferences.getStringSet("connected_servers",emptySet()).orEmpty()
        val servers=SavedServers.decode(preferences.getString("servers",null),preferences.getString("endpoint","").orEmpty())
        return SavedServers.requested(servers, desired)
    }
    /** Called only from visible UI, never from a receiver or a background restart. */
    fun reconcile(context: Context) {
        val prefs=preferences(context)
        if(prefs.getBoolean(ENABLED,false) && allowed(context) && servers(prefs).isNotEmpty()) {
            context.startForegroundService(Intent(context,BackgroundMonitorService::class.java))
        } else context.stopService(Intent(context,BackgroundMonitorService::class.java))
    }
}
