package io.github.r1x1.concertina

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.net.toUri
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

/** Owns the tunnel handles independently of the terminal view while the browser is open. */
class PortForwardService: Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private data class Worker(val handle: Long,val job: Job,val generation: Long)
    private val waits=Dispatchers.IO.limitedParallelism(64)
    private val workers=mutableMapOf<String,Worker>()
    private val notifications by lazy {getSystemService(NotificationManager::class.java)}
    private var lastSpec: PortForwardNotificationSpec?=null
    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannelGroup(NotificationChannelGroup(BackgroundAlerts.GROUP_SERVICES,"Background services"))
        notifications.createNotificationChannel(NotificationChannel(CHANNEL,"Port forwarding",NotificationManager.IMPORTANCE_LOW).apply {
            group=BackgroundAlerts.GROUP_SERVICES
            description="Active local phone ports forwarded to remote Rex servers"
            setShowBadge(false);setSound(null,null)
        })
    }
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        if(intent?.action==STOP) {PortForwards.all.filter {it.running}.forEach {PortForwards.markStopped(it.id)};stopSelf();return START_NOT_STICKY}
        if(intent?.action==COPY_URL) {
            val id=intent.getStringExtra("id")
            val url=PortForwards.items.firstOrNull {it.id==id && it.phase=="active" && it.address.isNotBlank()}?.url
            if(url!=null && TerminalLinks.webUrl(url)!=null) {
                runCatching {
                    getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Forwarded URL",url))
                }
            }
            if(workers.isEmpty() && PortForwards.all.none {it.phase=="connecting"}) stopSelf()
            return START_NOT_STICKY
        }
        if(intent?.action==CLOSE) {
            val id=intent.getStringExtra("id")
            val generation=intent.getLongExtra("generation",Long.MAX_VALUE)
            workers[id]?.takeIf {it.generation<=generation}?.let {workers.remove(id);it.job.cancel();NativeBridge.forwardDestroy(it.handle)}
            PortForwards.persist()
            if(workers.isEmpty() && PortForwards.all.none {it.phase=="connecting"}) stopSelf() else ongoing()
            return START_NOT_STICKY
        }
        if(intent?.action!=ADD) {stopSelf();return START_NOT_STICKY}
        try {
            val pendingId=intent.getStringExtra("id")
            val initialSpec=currentSpec(pendingId)
            lastSpec=initialSpec
            val notification=notification(initialSpec)
            if(Build.VERSION.SDK_INT>=34) startForeground(NOTIFICATION,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(NOTIFICATION,notification)
            val id=requireNotNull(pendingId)
            val item=PortForwards.current(id)
            if(item==null || item.phase!="connecting") {if(workers.isEmpty()) stopSelf();return START_NOT_STICKY}
            workers[id]?.let {
                if(it.generation==item.generation) return START_NOT_STICKY
                workers.remove(id);it.job.cancel();NativeBridge.forwardDestroy(it.handle)
            }
            val request=JSONObject().put("id","$id-${UUID.randomUUID().toString().replace("-", "").take(16)}").put("endpoint",item.endpoint)
                .put("session",item.session).put("route",item.route.id).put("host",item.host).put("port",item.port).put("local_port",item.localPort).put("lifetime",item.lifetime.wire)
            val handle=NativeBridge.forwardCreate(request.toString())
            check(handle!=0L) {"Could not start forward"}
            val job=scope.launch {
                var revision=0L
                while(isActive) {
                    val state=withContext(waits) {JSONObject(NativeBridge.forwardAwait(handle,revision))}
                    revision=state.optLong("revision")
                    val current=PortForwards.current(id) ?: break
                    if(current.generation!=item.generation) break
                    val next=current.copy(phase=state.optString("phase","failed"),address=state.optString("address"),error=state.optString("error"))
                    if(item.temporary && next.phase !in listOf("connecting","active")) {
                        workers.remove(id)
                        NativeBridge.forwardDestroy(handle)
                        val error=when {
                            next.phase=="completed" -> null
                            next.phase=="expired" && item.lifetime==ForwardLifetime.CALLBACK -> "The sign-in callback timed out."
                            next.phase=="expired" -> null
                            state.optBoolean("port_unavailable") -> "Phone port ${item.localPort} is unavailable. Close the app using it and try again."
                            else -> "Couldn’t keep the temporary forward to ${item.location} open."
                        }
                        PortForwards.finishTemporary(item,error)
                        if(workers.isEmpty() && PortForwards.all.none {it.phase=="connecting"}) stopSelf() else ongoing()
                        break
                    }
                    if(next!=current) {PortForwards.update(next);ongoing()}
                    if(next.phase=="active") {
                        if(!next.temporary && next.localPort!=next.boundPort) {PortForwards.update(next.copy(localPort=next.boundPort));PortForwards.persist()};PortForwards.ready(next)
                    }
                    if(next.phase=="failed") {
                        workers.remove(id);NativeBridge.forwardDestroy(handle)
                        if(state.optBoolean("port_unavailable") && current.localPort>0) PortForwards.portBusy(this@PortForwardService,id)
                        else PortForwards.failed(next)
                        if(workers.isEmpty() && PortForwards.all.none {it.phase=="connecting"}) stopSelf()
                        else ongoing()
                        break
                    }
                }
            }
            workers[id]=Worker(handle,job,item.generation)
            ongoing()
        } catch(e: Exception) {
            val item=PortForwards.current(intent.getStringExtra("id"))
            if(item?.temporary==true) PortForwards.finishTemporary(item,"Couldn’t start temporary port forwarding.")
            else {
                PortForwards.notice=e.message ?: "Could not start port forwarding"
                item?.let {
                    val failed=it.copy(phase="failed",error=PortForwards.notice.orEmpty())
                    PortForwards.update(failed);PortForwards.failed(failed)
                }
            }
            if(workers.isEmpty()) stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun currentSpec(pendingId: String?=null): PortForwardNotificationSpec {
        val ids=workers.keys.toMutableSet().apply {if(pendingId!=null) add(pendingId)}
        val running=PortForwards.all.filter {it.running && (it.id in ids || it.phase=="connecting")}
        return PortForwardNotificationSpec.from(running)
    }
    private fun notification(spec: PortForwardNotificationSpec): Notification {
        val manage=PendingIntent.getActivity(this,0,
            Intent(this,MainActivity::class.java).setAction(BackgroundAlerts.ACTION_OPEN_FORWARDS)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,1,Intent(this,PortForwardService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder=Notification.Builder(this,CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(spec.accentColor)
            .setSubText(spec.subText)
            .setContentTitle(spec.title)
            .setContentText(spec.collapsedText)
            .setContentIntent(manage)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
        if(Build.VERSION.SDK_INT>=36 && spec.shortChip!=null) {
            builder.setShortCriticalText(spec.shortChip)
        }
        if(spec.lines.isNotEmpty()) {
            val style=Notification.InboxStyle().setBigContentTitle(spec.title).setSummaryText(spec.summaryText)
            spec.lines.forEach {style.addLine(it)}
            builder.setStyle(style)
        }
        val active=spec.singleActive
        if(active!=null && TerminalLinks.webUrl(active.url)!=null) {
            val openBrowser=PendingIntent.getActivity(this,2,
                Intent(Intent.ACTION_VIEW,active.url.toUri())
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val copyUrl=PendingIntent.getService(this,3,
                Intent(this,PortForwardService::class.java).setAction(COPY_URL).putExtra("id",active.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(null,"Open",openBrowser).build())
            builder.addAction(Notification.Action.Builder(null,"Copy URL",copyUrl).build())
        } else {
            builder.addAction(Notification.Action.Builder(null,"Manage",manage).build())
        }
        builder.addAction(Notification.Action.Builder(null,spec.stopLabel,stop).build())
        return builder.build()
    }
    private fun ongoing() {
        val spec=currentSpec()
        if(spec!=lastSpec) {lastSpec=spec;notifications.notify(NOTIFICATION,notification(spec))}
    }
    override fun onTaskRemoved(rootIntent: Intent?) {PortForwards.all.filter {it.running}.forEach {PortForwards.markStopped(it.id)};stopSelf()}
    override fun onDestroy() {
        val owned=workers.toMap()
        owned.values.forEach {it.job.cancel();NativeBridge.forwardDestroy(it.handle)}
        workers.clear()
        PortForwards.all.filter {it.running && owned[it.id]?.generation==it.generation}.forEach {
            if(it.temporary) PortForwards.finishTemporary(it,"The temporary forward stopped.")
            else {PortForwards.update(it.copy(phase="stopped",address=""));PortForwards.failed(it.copy(error="Forward stopped."))}
        }
        PortForwards.persist();scope.cancel();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder?=null
    companion object {
        const val ADD="io.github.r1x1.concertina.forward.ADD"
        const val CLOSE="io.github.r1x1.concertina.forward.CLOSE"
        const val STOP="io.github.r1x1.concertina.forward.STOP"
        const val COPY_URL="io.github.r1x1.concertina.forward.COPY_URL"
        private const val CHANNEL="port_forwards"
        private const val NOTIFICATION=4401
    }
}
