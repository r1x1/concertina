package io.github.r1x1.concertina

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable internal fun ForwardLinkUi(modifier: Modifier=Modifier) {
    val context=LocalContext.current
    PortForwards.approval?.let { item ->
        AlertDialog(onDismissRequest=PortForwards::cancelApproval,
            title={Text("Open phone port${item.localPort.takeIf {it>0}?.let {" $it"}.orEmpty()}?")},
            text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Forward to ${item.target} on ${item.server}.")
                Text("Only apps on this phone can reach the listener. The remote service still controls authentication.",
                    style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }},
            confirmButton={TextButton(onClick={PortForwards.approve(context)}) {Text("Open port")}},
            dismissButton={TextButton(onClick=PortForwards::cancelApproval) {Text("Cancel")}})
    }
    val message=PortForwards.linkNotice
    if (message != null) FloatingNotice(message,
        timeout = if (message.url.isBlank() && message.error.isBlank()) null else 10_000L,
        onDismiss = PortForwards::dismissLinkNotice) {
        val current = PortForwards.linkNotice?.id == message.id
        val ready=message.url.isNotBlank() && message.error.isBlank()
        val record=PortForwards.items.firstOrNull {it.id==message.id}
        val ink=MaterialTheme.colorScheme.onSurface
        val label=when {
            message.error.isNotBlank()->"Forwarding failed"
            ready->"Forwarding ${record?.target ?: message.url.substringAfter("://").substringBefore('/')}"
            PortForwards.conflict?.id==message.id->"Choose a phone port"
            else->"Starting forward…"
        }
        Box(modifier.widthIn(max=320.dp).semantics { contentDescription="Port forwarding" }) {
            Column {
                Row(Modifier.padding(start=8.dp,end=2.dp).heightIn(min=32.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    if(!ready && message.error.isBlank() && PortForwards.conflict==null)
                        OperationSpinner(size = 14.dp, indeterminateSemantics = true)
                    else ChromeSymbol(ChromeIcon.RIGHT,Modifier.size(14.dp),color=MaterialTheme.colorScheme.primary)
                    Text(label,Modifier.weight(1f,fill=false).clip(RoundedCornerShape(4.dp))
                        .clickable(enabled=current && ready,role=Role.Button,onClick={PortForwards.openBrowser(context,message.url)})
                        .semantics {contentDescription=if(ready) "Open forwarded link" else "Forwarding status"},
                        style=UploadPillText,color=ink,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(ready) IconButton(enabled=current,onClick={
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Forwarded link",message.url))
                    },modifier=Modifier.size(32.dp).semantics {contentDescription="Copy forwarded link"}) {
                        ChromeSymbol(ChromeIcon.COPY,Modifier.size(13.dp),color=MaterialTheme.colorScheme.primary)
                    }
                    IconButton(enabled=current,onClick={PortForwards.dismissLinkNotice()},modifier=Modifier.size(32.dp).semantics {contentDescription="Dismiss forwarding notice"}) {
                        ChromeSymbol(ChromeIcon.CLOSE,Modifier.size(13.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if(message.error.isNotBlank()) Text(message.error,Modifier.padding(start=8.dp,end=8.dp,bottom=8.dp),style=SettingsType.detail,color=ink.copy(alpha=.75f))
            }
        }
    }
    val conflict=PortForwards.conflict
    val target=PortForwards.items.firstOrNull {it.id==conflict?.id}
    if(conflict!=null && target!=null) {
        val owner=PortForwards.items.firstOrNull {it.id==conflict.owner}
        AlertDialog(onDismissRequest=PortForwards::cancelConflict,
            title={Text("Phone port ${target.localPort} is unavailable",style=SettingsType.title)},
            text={Text(if(owner!=null) "${owner.server} is forwarding ${owner.target} on this port."
                else "This port is reserved or in use by another app.",style=SettingsType.body)},
            confirmButton={Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.End,
                verticalArrangement=Arrangement.spacedBy(4.dp)) {
                TextButton(onClick={PortForwards.resolve(context,false)},modifier=Modifier.heightIn(min=48.dp)) {
                    Text("Choose another port")
                }
                if(owner!=null) TextButton(onClick={PortForwards.resolve(context,true)},modifier=Modifier.heightIn(min=48.dp)) {
                    Text("Stop forward and reuse port",color=MaterialTheme.colorScheme.error)
                }
                TextButton(onClick=PortForwards::cancelConflict,modifier=Modifier.heightIn(min=48.dp)) {
                    Text("Cancel")
                }
            }})
    }
}
