package io.github.r1x1.concertina

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

@Composable internal fun LocalNetworkPermissionAction(modifier: Modifier=Modifier,onGranted: ()->Unit={}) {
    if(Build.VERSION.SDK_INT<37) return
    val context=LocalContext.current
    val permission=Manifest.permission.ACCESS_LOCAL_NETWORK
    fun allowed()=context.checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED
    var granted by remember {mutableStateOf(allowed())}
    if(granted) return
    var denied by rememberSaveable {mutableStateOf(false)}
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {result->
        granted=result
        denied=!result
        if(result) onGranted()
    }
    val settings=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        granted=allowed()
        if(granted) onGranted()
    }
    TextButton(modifier=modifier,onClick={
        if(denied) settings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",context.packageName,null)))
        else request.launch(permission)
    }) {Text(if(denied) "Open app permissions" else "Allow local network access")}
}
