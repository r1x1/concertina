package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun AppearanceSheet(appearance: Appearance,themes: List<AppTheme>,light: AppTheme,dark: AppTheme,
    onAppearance: (Appearance)->Unit,onTheme: (String)->Unit,onClose: ()->Unit) {
    var editing by rememberSaveable {mutableStateOf<Boolean?>(null)}
    SettingsDrawer(if(editing==null) "Appearance" else if(editing==true) "Dark theme" else "Light theme",
        "Close appearance",onClose,onBack=if(editing!=null) ({editing=null}) else null,
        backDescription="Back to appearance",depth=if(editing==null) 0 else 1) {
        Column(Modifier.fillMaxSize().then(if(editing==null) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(bottom=12.dp)) {
            if(editing==null) {
                FlowRow(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp).selectableGroup(),
                    horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Appearance.entries.forEach {mode->
                        FilterChip(selected=appearance==mode,onClick={onAppearance(mode)},label={Text(when(mode) {
                            Appearance.SYSTEM->"System";Appearance.DARK->"Dark";Appearance.LIGHT->"Light"
                        })})
                    }
                }
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
                for((label,preset) in listOf("Light theme" to light,"Dark theme" to dark)) {
                    Row(Modifier.fillMaxWidth().clickable {editing=preset.dark}
                        .padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        ThemeSwatch(preset)
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                            Text(label,style=SettingsType.row)
                            Text(preset.name,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        ChromeSymbol(ChromeIcon.RIGHT,Modifier.size(16.dp),MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                val selected=if(editing==true) dark else light
                val options=remember(themes,editing) {themes.filter {it.dark==editing}}
                LazyColumn(Modifier.fillMaxWidth().weight(1f,fill=false).selectableGroup(),
                    contentPadding=PaddingValues(vertical=8.dp)) {
                    items(options,key={it.id}) {theme->
                        val active=theme.id==selected.id
                        Row(Modifier.fillMaxWidth()
                            .background(if(active) MaterialTheme.colorScheme.primaryContainer.copy(alpha=.55f) else Color.Transparent)
                            .semantics(mergeDescendants=true) {contentDescription="Theme ${theme.name}";this.selected=active;role=Role.RadioButton}
                            .selectable(active,role=Role.RadioButton,onClick={onTheme(theme.id);editing=null})
                            .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            ThemeSwatch(theme)
                            Text(theme.name,Modifier.weight(1f),fontSize=16.sp,
                                fontWeight=if(active) FontWeight.SemiBold else FontWeight.Normal)
                            if(active) ChromeSymbol(ChromeIcon.CHECK,Modifier.size(18.dp),MaterialTheme.colorScheme.primary)
                        }
                        HorizontalDivider(Modifier.padding(start=100.dp),
                            color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.45f))
                    }
                }
            }
        }
    }
}

@Composable private fun ThemeSwatch(theme: AppTheme) {
    val colors=theme.resolveColors()
    val palette=colors.terminal
    Column(Modifier.size(72.dp,46.dp).clip(RoundedCornerShape(8.dp)).background(Color(palette.background))
        .border(1.dp,colors.scheme.outlineVariant,RoundedCornerShape(8.dp))
        .padding(horizontal=7.dp,vertical=5.dp),verticalArrangement=Arrangement.SpaceBetween) {
        Text("$ Aa",fontFamily=MonoUi,fontSize=12.sp,color=Color(palette.foreground),lineHeight=13.sp)
        Row(horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            for(i in 1..6) Box(Modifier.size(7.dp,3.dp).background(Color(palette.ansi[i]),RoundedCornerShape(1.dp)))
        }
    }
}

@Composable internal fun FontSizeDialog(size: Float,onSize: (Float)->Unit,
    onClose: ()->Unit) {
    val sizeLabel=terminalFontSizeLabel(size)
    val palette=LocalTerminalPalette.current
    SettingsDrawer("Terminal text size","Close terminal text size",onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=16.dp).padding(top=8.dp,bottom=12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.SpaceBetween) {
                IconButton(onClick={onSize(size-TerminalFontSizeStep)},enabled=size>TerminalFontSizes.start,
                    modifier=Modifier.semantics {contentDescription="Decrease font size"}) {Text("−",fontSize=24.sp)}
                Text(sizeLabel,fontFamily=MonoUi,fontSize=16.sp)
                IconButton(onClick={onSize(size+TerminalFontSizeStep)},enabled=size<TerminalFontSizes.endInclusive,
                    modifier=Modifier.semantics {contentDescription="Increase font size"}) {Text("+",fontSize=24.sp)}
            }
            Slider(value=size,onValueChange={onSize((it/TerminalFontSizeStep).roundToInt()*TerminalFontSizeStep)},
                valueRange=TerminalFontSizes,
                steps=((TerminalFontSizes.endInclusive-TerminalFontSizes.start)/TerminalFontSizeStep).toInt()-1,
                modifier=Modifier.semantics {contentDescription="Font size"})
            Column(Modifier.fillMaxWidth().heightIn(min=104.dp).clip(RoundedCornerShape(8.dp))
                .background(Color(palette.background))
                .border(1.dp,MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(8.dp)).padding(12.dp)) {
                Text("$ task test",fontFamily=MonoUi,fontSize=size.sp,lineHeight=(size*1.35f).sp,color=Color(palette.foreground))
                Text("9 tests passed",fontFamily=MonoUi,fontSize=size.sp,lineHeight=(size*1.35f).sp,color=Color(palette.ansi[2]))
            }
        }
    }
}

internal fun terminalFontSizeLabel(size: Float)=if(size%1f==0f) "${size.toInt()} sp" else "$size sp"
