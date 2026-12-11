package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable internal fun AppearanceSheet(appearance: Appearance,themes: List<AppTheme>,light: AppTheme,dark: AppTheme,
    onAppearance: (Appearance)->Unit,onTheme: (String)->Unit,onClose: ()->Unit) {
    val activeDark = LocalTerminalPalette.current.dark
    val active = if (activeDark) dark else light
    val activeMode = if (activeDark) "Dark" else "Light"

    SettingsDrawer("Appearance", "Close appearance", onClose) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SettingsChoiceRow("Mode") {
                PreferenceSegments(Appearance.entries, appearance, Appearance::label, onAppearance)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text("$activeMode palette", Modifier.semantics { heading() }, style = SettingsType.row)
                Text("In use · ${active.name}", style = SettingsType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PaletteChoices(themes, active, activeMode, onTheme)
        }
    }
}

@Composable private fun PaletteChoices(themes: List<AppTheme>, selected: AppTheme, mode: String, onTheme: (String) -> Unit) {
    val options = remember(themes, selected.dark) { themes.filter { it.dark == selected.dark } }
    Column(Modifier.selectableGroup()) {
        options.forEachIndexed { index, theme ->
            val checked = theme.id == selected.id
            Row(
                Modifier.fillMaxWidth()
                    .background(if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .55f) else Color.Transparent)
                    .selectable(checked, role = Role.RadioButton, onClick = { onTheme(theme.id) })
                    .semantics { contentDescription = "${theme.name}, $mode palette" }
                    .heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ThemeSwatch(theme)
                Text(theme.name, Modifier.weight(1f), style = SettingsType.row,
                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal)
                if (checked) ChromeSymbol(ChromeIcon.CHECK, Modifier.size(18.dp), MaterialTheme.colorScheme.primary)
            }
            if (index < options.lastIndex) HorizontalDivider(Modifier.padding(start = 108.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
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
