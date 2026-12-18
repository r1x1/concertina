package io.github.r1x1.concertina

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONObject

/** Metadata-only native handles: no selected pane, terminal stream, control, or rendering. */
class BackgroundMonitorService: Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val preferences by lazy {BackgroundAlerts.preferences(this)}
    private val notifications by lazy {getSystemService(NotificationManager::class.java)}
    private val ledger by lazy {AttentionLedger(preferences.getString("attention_ledger",null))}
    private val destinations by lazy {AlertDestinations(preferences)}
    private class Monitor(var profile: ServerProfile) {var job: Job?=null;@Volatile var handle=0L;var feed: BackgroundAlerts.Feed?=null;var phase="connecting";var records: List<ActivityRecord> = emptyList();var complete=false}
    private val monitors=mutableMapOf<String,Monitor>()
    private val posted=linkedMapOf<String,Pair<ServerProfile,ActivityRecord>>()
    private var running=false
    private var networkOnline=true
    private var lastOngoingSpec: MonitorStatusSpec?=null
    private var summaryPosted=false
    private val listener=SharedPreferences.OnSharedPreferenceChangeListener {_,key->scope.launch {
        if(key in setOf(BackgroundAlerts.ENABLED,"servers","connected_servers")) refresh()
        else if(key?.startsWith("activity_seen:")==true) cancelSeen()
        else if(key==CodexAttentionPolicy.ENABLED) monitors.values.forEach {accept(it,it.records,it.complete)}
    }}
    private val screenReceiver=object:BroadcastReceiver() {override fun onReceive(context: Context,intent: Intent) {if(!background()) clearAlerts();refresh()}}
    private val network by lazy {NetworkMonitor(this) {change->scope.launch {
        networkOnline=change.available
        monitors.values.forEach {monitor->if(monitor.handle!=0L) NativeBridge.command(monitor.handle,JSONObject().put("type","network").put("online",change.available).put("force",change.reroute).toString())}
        updateOngoing()
    }}}
    override fun onCreate() {
        super.onCreate()
        scope.launch {NetworkSettings.observeConnectionChanges {changed->monitors.values.filter {changed(it.profile.endpoint)}.forEach {monitor->if(monitor.handle!=0L) NativeBridge.command(monitor.handle,"{\"type\":\"retry\"}")}}}
        BackgroundAlerts.ensureChannels(this)
        preferences.registerOnSharedPreferenceChangeListener(listener)
        val filter=IntentFilter().apply {addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_USER_PRESENT)}
        if(Build.VERSION.SDK_INT>=33) registerReceiver(screenReceiver,filter,RECEIVER_NOT_EXPORTED) else registerReceiver(screenReceiver,filter)
        scope.launch {BackgroundAlerts.workspaceFeeds.collect {refresh()} }
        scope.launch {BackgroundAlerts.foreground.collectLatest {if(!background()) clearAlerts();refresh()}}
    }
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        when(intent?.action) {
            STOP -> {
                preferences.edit().putBoolean(BackgroundAlerts.ENABLED,false).apply();stopSelf();return START_NOT_STICKY
            }
            MARK_SEEN -> {
                val key=intent.getStringExtra(EXTRA_KEY)
                if(key!=null) markPostedSeen(key)
                if(!running) stopSelf()
                return START_NOT_STICKY
            }
            MARK_ALL_SEEN -> {
                posted.keys.toList().forEach(::markPostedSeen)
                if(!running) stopSelf()
                return START_NOT_STICKY
            }
            COPY_TEXT -> {
                val key=intent.getStringExtra(EXTRA_KEY)
                val message=key?.let {posted[it]?.second?.message?.trim()}?.takeIf {it.isNotBlank()}
                if(message!=null) {
                    runCatching {
                        getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Concertina task update",message))
                    }
                }
                if(!running) stopSelf()
                return START_NOT_STICKY
            }
            RETRY_ALL -> {
                monitors.values.filter {monitorCanRetry(it.phase)}.forEach {monitor->
                    if (monitor.handle != 0L) NativeBridge.command(monitor.handle,"{\"type\":\"retry\",\"scheduled\":true}")
                    else monitor.feed?.retryNow?.invoke()
                }
                if(!running) stopSelf()
                return START_NOT_STICKY
            }
        }
        if(!preferences.getBoolean(BackgroundAlerts.ENABLED,false) || !BackgroundAlerts.allowed(this) || BackgroundAlerts.servers(preferences).isEmpty()) {
            stopSelf();return START_NOT_STICKY
        }
        if(!running) {
            val initialSpec=MonitorStatusSpec.from(emptyList(),networkOnline)
            lastOngoingSpec=initialSpec
            val notification=ongoing(initialSpec)
            if(Build.VERSION.SDK_INT>=34) startForeground(ONGOING_ID,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(ONGOING_ID,notification)
            running=true;network.start()
        }
        refresh();return START_NOT_STICKY
    }
    private fun markPostedSeen(key: String) {
        val target=posted[key]
        if(target!=null) {
            BackgroundAlerts.markSeen(preferences,target.first.endpoint,target.second.attentionKey,target.second.attentionVersion)
        }
        cancel(key)
    }
    private fun refresh() {
        if(!running) return
        val profiles=BackgroundAlerts.servers(preferences)
        if(!preferences.getBoolean(BackgroundAlerts.ENABLED,false) || !BackgroundAlerts.allowed(this) || profiles.isEmpty()) {stopSelf();return}
        monitors.keys.toList().forEach {id->
            val monitor=monitors.getValue(id)
            if(profiles.none {it.id==id && it.endpoint==monitor.profile.endpoint}) {
                monitors.remove(id);stopPassive(monitor);cancelServer(monitor.profile)
            }
        }
        profiles.forEach {profile->
            val monitor=monitors.getOrPut(profile.id) {Monitor(profile)}
            monitor.profile=profile
            val feed=BackgroundAlerts.workspaceFeeds.value[profile.id]?.takeIf {it.endpoint==profile.endpoint && !background()}
            if(feed!=null) {
                stopPassive(monitor)
                if(feed.phase=="connected" && monitor.feed!=feed) accept(monitor,feed.records,feed.complete)
                monitor.feed=feed
                monitor.phase=serverDisplayPhase(feed.phase,feed.retryAtMs)
            } else if(monitor.job==null) {
                val recovery=monitor.feed?.recovery(System.currentTimeMillis())
                monitor.feed=null
                if(recovery==null) monitor.phase="connecting"
                startPassive(monitor,recovery)
            }
        }
        updateOngoing()
    }
    private fun stopPassive(monitor: Monitor) {
        monitor.job?.cancel();monitor.job=null
        if(monitor.handle!=0L) {NativeBridge.destroy(monitor.handle);monitor.handle=0}
    }
    private fun startPassive(monitor: Monitor, recovery: JSONObject?) {
        val profile=monitor.profile
        monitor.job=scope.launch(Dispatchers.IO) {
            var initialRecovery=recovery
            while(isActive) {
                var handle=0L
                try {
                    handle=NativeBridge.create();check(handle!=0L)
                    NativeBridge.command(handle,"{\"type\":\"monitor\"}")
                    withContext(Dispatchers.Main.immediate) {
                        monitor.handle=handle
                        NativeBridge.command(handle,JSONObject().put("type","connect").put("server",profile.endpoint)
                            .put("online",networkOnline).put("recovery",initialRecovery).toString())
                    }
                    initialRecovery=null
                    var revision=0L
                    while(isActive) {
                        val next=NativeBridge.awaitUpdate(handle,revision,0)
                        check(next>=0) {"Monitor closed"}
                        if(next<=revision) continue
                        val raw=NativeBridge.poll(handle,revision);if(raw.isBlank()) continue
                        val value=JSONObject(raw);revision=value.getLong("revision")
                        val array=value.optJSONArray("activity")
                        val records=if(array==null) null else (0 until array.length()).mapNotNull {ActivityRecord.parse(array.getJSONObject(it))}
                        withContext(Dispatchers.Main.immediate) {
                            if(monitors[profile.id]===monitor) {
                                monitor.phase=serverDisplayPhase(value.optString("phase"),value.optLong("retryAtMs"))
                                if(monitor.phase=="connected" && records!=null && !value.optBoolean("activityLoading")) accept(monitor,records,!value.optBoolean("activityPartial") && value.optString("activityError").isBlank())
                                updateOngoing()
                            }
                        }
                    }
                } catch(cancelled: CancellationException) {throw cancelled}
                catch(_: Exception) {
                    withContext(Dispatchers.Main.immediate) {if(monitors[profile.id]===monitor) {monitor.phase="reconnecting";updateOngoing()}}
                } finally {
                    if(handle!=0L) {
                        NativeBridge.destroy(handle)
                        withContext(NonCancellable+Dispatchers.Main.immediate) {if(monitor.handle==handle) monitor.handle=0}
                    }
                }
                delay(5000)
            }
        }
    }
    private fun background()=!BackgroundAlerts.foreground.value || !getSystemService(PowerManager::class.java).isInteractive || getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private fun seen(profile: ServerProfile,record: ActivityRecord): Boolean = record.attentionKey.isNotBlank() && runCatching {
        JSONObject(preferences.getString("activity_seen:${profile.endpoint}","{}")!!).optString(record.attentionKey)==record.attentionVersion
    }.getOrDefault(false)
    private fun accept(monitor: Monitor,raw: List<ActivityRecord>,complete: Boolean) {
        monitor.records=raw;monitor.complete=complete
        val records=CodexAttentionPolicy.apply(preferences,monitor.profile.endpoint,raw,background())
        val before=ledger.encode()
        val alerts=ledger.observe(monitor.profile,records,background(),complete=complete) {seen(monitor.profile,it)}
        val after=ledger.encode();if(before!=after) preferences.edit().putString("attention_ledger",after).apply()
        // Reconnection/partial results must not dismiss an outstanding request.
        posted.toMap().forEach {(key,target)->if(target.first.id==monitor.profile.id && target.first.endpoint==monitor.profile.endpoint) {
            val current=records.firstOrNull {it.key==target.second.key}
            // A finished report may disappear immediately; keep its notification until seen.
            if(seen(monitor.profile,target.second) || (target.second.state!=ActivityState.DONE &&
                ((current==null && complete) || (current!=null && (!current.notifiable || seen(monitor.profile,current)))))) cancel(key)
        }}
        if(!background()) {clearAlerts();updateOngoing();return}
        alerts.forEach {post(monitor.profile,it)}
        updateOngoing()
    }
    private fun requestCodeFor(key: String,slot: Int): Int = ((key.hashCode() and 0x0FFFFFFF) * 8) + slot
    private fun markSeenPendingIntent(key: String,slot: Int): PendingIntent = PendingIntent.getService(
        this,
        requestCodeFor(key,slot),
        Intent(this,BackgroundMonitorService::class.java).setAction(MARK_SEEN).putExtra(EXTRA_KEY,key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    private fun copyPendingIntent(key: String): PendingIntent = PendingIntent.getService(
        this,
        requestCodeFor(key,2),
        Intent(this,BackgroundMonitorService::class.java).setAction(COPY_TEXT).putExtra(EXTRA_KEY,key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    private fun post(profile: ServerProfile,record: ActivityRecord) {
        val spec=TaskAlertSpec.from(profile,record)
        if(!BackgroundAlerts.channelAllowed(this,spec.channelId)) return
        val key=ledger.key(profile,record)
        if(posted[key]?.second?.attentionVersion==record.attentionVersion && record.attentionVersion.isNotBlank()) return
        if(key !in posted && posted.size>=32) cancel(posted.keys.first())
        val uri=destinations.issue(AlertDestination(profile.id,profile.endpoint,record.session,record.block,record.attentionKey,record.attentionVersion))
        val open=PendingIntent.getActivity(this,requestCodeFor(key,0),Intent(this,MainActivity::class.java).setData(uri).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val public=Notification.Builder(this,spec.channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(spec.accentColor)
            .setSubText(spec.publicSubText)
            .setContentTitle(spec.publicTitle)
            .setContentText(spec.publicText)
            .build()
        val builder=Notification.Builder(this,spec.channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(spec.accentColor)
            .setLargeIcon(NotificationIcons.renderProgramBadge(this,record.program,spec.accentColor))
            .setSubText(spec.subText)
            .setContentTitle(spec.title)
            .setContentText(spec.collapsedText)
            .setStyle(Notification.BigTextStyle().setBigContentTitle(spec.title).bigText(spec.bigText))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(spec.category)
            .setGroup(BackgroundAlerts.TASK_NOTIFICATION_GROUP)
            .setSortKey(spec.sortKey)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .addAction(Notification.Action.Builder(null,"Open terminal",open).build())
        spec.whenMillis?.let {builder.setWhen(it).setShowWhen(true)}
        spec.copyActionLabel?.let {label->
            builder.addAction(Notification.Action.Builder(null,label,copyPendingIntent(key)).build())
        }
        builder.addAction(Notification.Action.Builder(null,"Mark seen",markSeenPendingIntent(key,1)).build())
        if(spec.markSeenOnSwipe) {
            builder.setDeleteIntent(markSeenPendingIntent(key,3))
        }
        notifications.notify(key,ATTENTION_ID,builder.build())
        posted[key]=profile to record
        updateGroupSummary()
    }
    private fun updateGroupSummary() {
        val summary=TaskGroupSummarySpec.from(posted.values.toList())
        if(summary==null) {
            if(summaryPosted) {notifications.cancel(GROUP_SUMMARY_ID);summaryPosted=false}
            return
        }
        val openWorkspace=PendingIntent.getActivity(this,10,Intent(this,MainActivity::class.java).setAction(BackgroundAlerts.ACTION_OPEN_MONITOR).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val markAll=PendingIntent.getService(this,11,Intent(this,BackgroundMonitorService::class.java).setAction(MARK_ALL_SEEN),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val style=Notification.InboxStyle().setBigContentTitle(summary.title).setSummaryText(summary.subText)
        summary.lines.forEach {style.addLine(it)}
        val public=Notification.Builder(this,summary.channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(summary.accentColor)
            .setSubText(summary.subText)
            .setContentTitle(summary.publicTitle)
            .setContentText(summary.publicText)
            .build()
        val notification=Notification.Builder(this,summary.channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(summary.accentColor)
            .setSubText(summary.subText)
            .setContentTitle(summary.title)
            .setContentText(summary.collapsedText)
            .setStyle(style)
            .setGroup(BackgroundAlerts.TASK_NOTIFICATION_GROUP)
            .setGroupSummary(true)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setContentIntent(openWorkspace)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .addAction(Notification.Action.Builder(null,"Open workspace",openWorkspace).build())
            .addAction(Notification.Action.Builder(null,"Mark all seen",markAll).build())
            .build()
        notifications.notify(GROUP_SUMMARY_ID,notification)
        summaryPosted=true
    }
    private fun cancel(key: String) {notifications.cancel(key,ATTENTION_ID);posted.remove(key);updateGroupSummary()}
    private fun clearAlerts() {
        posted.keys.toList().forEach {notifications.cancel(it,ATTENTION_ID)}
        posted.clear()
        if(summaryPosted) {notifications.cancel(GROUP_SUMMARY_ID);summaryPosted=false}
    }
    private fun cancelServer(profile: ServerProfile) {posted.filterValues {it.first.id==profile.id}.keys.toList().forEach(::cancel)}
    private fun cancelSeen() {posted.toMap().forEach {(key,target)->if(seen(target.first,target.second)) cancel(key)}}
    private fun updateOngoing() {
        if(!running) return
        val snapshots=monitors.values.map {monitor->
            val records=CodexAttentionPolicy.apply(preferences,monitor.profile.endpoint,monitor.records,false)
            MonitorServerSnapshot(monitor.profile.label,monitor.phase,records)
        }
        val spec=MonitorStatusSpec.from(snapshots,networkOnline)
        if(lastOngoingSpec!=spec) {lastOngoingSpec=spec;notifications.notify(ONGOING_ID,ongoing(spec))}
    }
    private fun ongoing(spec: MonitorStatusSpec): Notification {
        val open=PendingIntent.getActivity(this,1,Intent(this,MainActivity::class.java).setAction(BackgroundAlerts.ACTION_OPEN_MONITOR).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val settings=PendingIntent.getActivity(this,3,Intent(this,MainActivity::class.java).setAction(BackgroundAlerts.ACTION_OPEN_ALERT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop=PendingIntent.getService(this,2,Intent(this,BackgroundMonitorService::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder=Notification.Builder(this,BackgroundAlerts.MONITOR_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(spec.accentColor)
            .setSubText(spec.subText)
            .setContentTitle(spec.title)
            .setContentText(spec.collapsedText)
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
        if(Build.VERSION.SDK_INT>=36 && spec.shortChip!=null) {
            builder.setShortCriticalText(spec.shortChip)
        }
        if(spec.progress!=null) {
            builder.setProgress(100,spec.progress,false)
        }
        if(spec.lines.isNotEmpty()) {
            val style=Notification.InboxStyle().setBigContentTitle(spec.title)
            spec.summaryText?.let {style.setSummaryText(it)}
            spec.lines.forEach {style.addLine(it)}
            builder.setStyle(style)
        }
        if(spec.showRetry) {
            val retry=PendingIntent.getService(this,4,Intent(this,BackgroundMonitorService::class.java).setAction(RETRY_ALL),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(Notification.Action.Builder(null,"Retry now",retry).build())
        } else if(spec.showWorkspaceAction) {
            builder.addAction(Notification.Action.Builder(null,"Workspace",open).build())
            builder.addAction(Notification.Action.Builder(null,"Settings",settings).build())
        } else {
            builder.addAction(Notification.Action.Builder(null,"Settings",settings).build())
        }
        builder.addAction(Notification.Action.Builder(null,"Stop",stop).build())
        return builder.build()
    }
    override fun onTaskRemoved(rootIntent: Intent?) {stopSelf()}
    override fun onDestroy() {
        running=false;preferences.unregisterOnSharedPreferenceChangeListener(listener);unregisterReceiver(screenReceiver);network.stop()
        monitors.values.forEach(::stopPassive);monitors.clear();scope.cancel();clearAlerts();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder?=null
    companion object {
        const val STOP="io.github.r1x1.concertina.STOP_MONITOR"
        const val MARK_SEEN="io.github.r1x1.concertina.MARK_ALERT_SEEN"
        const val MARK_ALL_SEEN="io.github.r1x1.concertina.MARK_ALL_ALERTS_SEEN"
        const val COPY_TEXT="io.github.r1x1.concertina.COPY_ALERT_TEXT"
        const val RETRY_ALL="io.github.r1x1.concertina.RETRY_MONITORS"
        const val EXTRA_KEY="key"
        const val ONGOING_ID=7100
        const val ATTENTION_ID=7101
        const val GROUP_SUMMARY_ID=7102
    }
}
