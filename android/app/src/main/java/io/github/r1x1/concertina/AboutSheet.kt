package io.github.r1x1.concertina

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

internal data class AppBuildInfo(val version: String,val number: Int,val type: String,val revision: String,val modified: Boolean) {
    val commit: String get()=revision+if(modified) " (local changes)" else ""
    val description: String get()="Concertina $version (build $number)\n$type · $commit"
    companion object {
        val current get()=AppBuildInfo(BuildConfig.VERSION_NAME,BuildConfig.VERSION_CODE,BuildConfig.BUILD_TYPE,BuildConfig.GIT_REVISION,BuildConfig.LOCAL_CHANGES)
        const val repository="https://github.com/r1x1/concertina"
    }
}

@Composable internal fun AboutSheet(onClose: ()->Unit, onNotice: (String)->Unit) {
    val context=LocalContext.current
    val uri=LocalUriHandler.current
    SettingsDrawer("About","Close about",onClose) {
        AboutContent(AppBuildInfo.current,onClose,onCopy={text->
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("Concertina build",text))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onNotice("Build info copied")
        },onOpen={url->
            runCatching {uri.openUri(url)}.onFailure {onNotice("No browser available")}
        },showHeader=false)
    }
}

@Composable internal fun AboutContent(info: AppBuildInfo,onClose: ()->Unit,onCopy: (String)->Unit,
    onOpen: (String)->Unit,showHeader: Boolean=true) {
    Column(Modifier.fillMaxSize()) {
        if(showHeader) {
            Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
                ChromeButton(ChromeIcon.LEFT,"Close about",onClick=onClose)
                Text("About",Modifier.padding(horizontal=8.dp),style=SettingsType.title)
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=36.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.app_name),style=SettingsType.title,textAlign=TextAlign.Center)
                Text(stringResource(R.string.app_subtitle),style=SettingsType.body,textAlign=TextAlign.Center,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${info.version} (build ${info.number})",style=SettingsType.detail,textAlign=TextAlign.Center,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${info.type} · ${info.commit}",style=SettingsType.detail,textAlign=TextAlign.Center,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            AboutAction("Copy build info",icon=ChromeIcon.COPY,onClick={onCopy(info.description)})
            HorizontalDivider(Modifier.padding(start=24.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            AboutAction("Source code",AppBuildInfo.repository.removePrefix("https://"),onClick={onOpen(AppBuildInfo.repository)})
            HorizontalDivider(Modifier.padding(start=24.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            AboutAction("Apache License 2.0",onClick={onOpen("${AppBuildInfo.repository}/blob/main/LICENSE")})
            HorizontalDivider(Modifier.padding(start=24.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            AboutAction("Open-source notices",onClick={onOpen("${AppBuildInfo.repository}/blob/main/THIRD_PARTY_NOTICES.md")})
            HorizontalDivider(Modifier.padding(start=24.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            AboutAction("Report an issue",onClick={onOpen("${AppBuildInfo.repository}/issues/new")})
        }
    }
}

@Composable private fun AboutAction(title: String,subtitle: String="",icon: ChromeIcon=ChromeIcon.RIGHT,onClick: ()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=onClick).padding(horizontal=24.dp,vertical=16.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(title,style=SettingsType.row,fontWeight=FontWeight.Normal)
            if(subtitle.isNotEmpty()) Text(subtitle,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ChromeSymbol(icon,Modifier.size(18.dp),MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
