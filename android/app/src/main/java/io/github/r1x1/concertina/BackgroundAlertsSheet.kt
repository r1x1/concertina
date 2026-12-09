package io.github.r1x1.concertina

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable internal fun BackgroundAlertsSheet(model: RexModel,onClose: ()->Unit) {
    val context=LocalContext.current
    var denied by remember {mutableStateOf(false)}
    val connected=model.servers.any {model.serverStatuses[it.id]?.maintained==true}
    var allowed by remember {mutableStateOf(BackgroundAlerts.allowed(context))}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {granted->
        allowed=granted && BackgroundAlerts.allowed(context)
        if(allowed && connected) model.setBackgroundAlerts(true)
        denied=!allowed
    }
    val settings=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        allowed=BackgroundAlerts.allowed(context)
        denied=!allowed
    }
    fun change(enabled: Boolean) {
        when {
            !enabled->model.setBackgroundAlerts(false)
            Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED->
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            BackgroundAlerts.allowed(context)->{model.setBackgroundAlerts(true);denied=false}
            else->denied=true
        }
    }
    fun openAndroidSettings() {
        settings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
    }
    SettingsDrawer("Background alerts","Close background alerts",onClose) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().toggleable(model.backgroundAlerts,enabled=connected || model.backgroundAlerts,role=Role.Switch,onValueChange=::change)
                .padding(horizontal=24.dp,vertical=18.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(20.dp)) {
                SettingsIcon(SettingsGlyph.ALERTS)
                Text("Notify about task updates",Modifier.weight(1f),style=SettingsType.row)
                Switch(model.backgroundAlerts,onCheckedChange=null,enabled=connected || model.backgroundAlerts)
            }
            SettingsToggleRow("Codex attention alerts", "Recognize “Action Required” in a Codex terminal title.",
                checked=model.experimentalCodexAttention,onChange=model::changeCodexAttention)
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            Text(if(connected) "A monitoring notification stays visible while background alerts are on."
                else "Connect a server to turn on background alerts.",Modifier.padding(horizontal=24.dp,vertical=14.dp),
                style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=::openAndroidSettings)
                .padding(start=24.dp,end=18.dp,top=16.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(20.dp)) {
                SettingsIcon(SettingsGlyph.COMMAND)
                Text("Android notification settings",Modifier.weight(1f),style=SettingsType.row)
                ChromeSymbol(ChromeIcon.RIGHT,Modifier.size(18.dp),MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(denied || (model.backgroundAlerts && !allowed)) {
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
                Text("Android is blocking notifications for Concertina.",Modifier.padding(horizontal=24.dp,vertical=14.dp),
                    style=SettingsType.detail,color=MaterialTheme.colorScheme.error)
            }
        }
    }
}
