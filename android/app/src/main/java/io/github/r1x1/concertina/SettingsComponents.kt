package io.github.r1x1.concertina

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object SettingsType {
    val title=TextStyle(fontSize=20.sp,lineHeight=26.sp,fontWeight=FontWeight.SemiBold)
    val paneTitle=TextStyle(fontSize=16.sp,lineHeight=22.sp,fontWeight=FontWeight.Medium)
    val paneDetail=TextStyle(fontSize=14.sp,lineHeight=20.sp)
    val row=TextStyle(fontSize=16.sp,lineHeight=22.sp,fontWeight=FontWeight.Normal)
    val body=TextStyle(fontSize=16.sp,lineHeight=23.sp)
    val detail=TextStyle(fontSize=14.sp,lineHeight=20.sp)
    val section=TextStyle(fontSize=13.sp,lineHeight=18.sp,fontWeight=FontWeight.SemiBold)
}

@Composable internal fun SettingsDivider(indented: Boolean=true) {
    HorizontalDivider(Modifier.padding(start=if(indented) 72.dp else 24.dp),
        color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
}

internal enum class SettingsGlyph { DISPLAY,WORKSPACE,KEYBOARD,APPEARANCE,FONT,ALERTS,ABOUT,NETWORK,KEY }

@Composable internal fun SettingsRow(title: String,subtitle: String,glyph: SettingsGlyph,onClick: ()->Unit,badge: String?=null) {
    Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=onClick)
        .padding(start=24.dp,end=18.dp,top=16.dp,bottom=16.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(20.dp)) {
        SettingsIcon(glyph)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(title,style=SettingsType.row,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(subtitle.isNotBlank()) Text(subtitle,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines=3,overflow=TextOverflow.Ellipsis)
        }
        badge?.let {Text(it,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        SettingsChevron()
    }
}

@Composable internal fun SettingsNavigationRow(title: String,subtitle: String="",onClick: ()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=onClick)
        .padding(horizontal=24.dp,vertical=16.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(title,style=SettingsType.row)
            if(subtitle.isNotBlank()) Text(subtitle,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsChevron()
    }
}

@Composable internal fun SettingsToggleRow(title: String,subtitle: String="",checked: Boolean,enabled: Boolean=true,
    subtitleColor: Color=MaterialTheme.colorScheme.onSurfaceVariant,onChange: (Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked,enabled=enabled,role=Role.Switch,onValueChange=onChange)
        .padding(horizontal=24.dp,vertical=15.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(title,style=SettingsType.row,color=if(enabled) LocalContentColor.current else MaterialTheme.colorScheme.onSurface.copy(alpha=.38f))
            if(subtitle.isNotBlank()) Text(subtitle,style=SettingsType.detail,color=subtitleColor)
        }
        val secondary = MaterialTheme.colorScheme.onSurfaceVariant
        Switch(checked = checked, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(
                uncheckedThumbColor = secondary.copy(alpha = .85f),
                uncheckedBorderColor = secondary.copy(alpha = .65f),
                disabledUncheckedThumbColor = secondary.copy(alpha = .38f),
            ))
    }
}

@Composable internal fun SettingsChoiceRow(title: String,subtitle: String="",content: @Composable ()->Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=15.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(title,style=SettingsType.row)
        if(subtitle.isNotBlank()) Text(subtitle,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable private fun SettingsChevron() {
    Icon(painterResource(R.drawable.lucide_chevron_right),contentDescription=null,Modifier.size(20.dp),
        tint=MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable internal fun SettingsIcon(glyph: SettingsGlyph) {
    val resource=when(glyph) {
        SettingsGlyph.DISPLAY->R.drawable.lucide_monitor
        SettingsGlyph.WORKSPACE->R.drawable.lucide_layout_grid
        SettingsGlyph.KEYBOARD->R.drawable.lucide_keyboard
        SettingsGlyph.APPEARANCE->R.drawable.lucide_palette
        SettingsGlyph.FONT->R.drawable.lucide_type
        SettingsGlyph.ALERTS->R.drawable.lucide_bell
        SettingsGlyph.ABOUT->R.drawable.lucide_circle_info
        SettingsGlyph.NETWORK->R.drawable.lucide_globe
        SettingsGlyph.KEY->R.drawable.lucide_key_round
    }
    Icon(painterResource(resource),contentDescription=null,Modifier.size(28.dp),
        tint=MaterialTheme.colorScheme.onSurfaceVariant)
}
