package io.github.r1x1.concertina

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal enum class PreferencesPage { INDEX, DISPLAY, KEYBOARD }

@Composable internal fun PreferencesSheet(
    model: RexModel,
    onAppearance: ()->Unit,
    onFont: ()->Unit,
    onToolbar: ()->Unit,
    onControlItems: ()->Unit,
    onNeovim: ()->Unit,
    onNetwork: ()->Unit,
    onSshKeys: ()->Unit,
    onAlerts: ()->Unit,
    onAbout: ()->Unit,
    onClose: ()->Unit,
    page: PreferencesPage=PreferencesPage.INDEX,
    onPage: (PreferencesPage)->Unit={},
) {
    var localPage by rememberSaveable {mutableStateOf(page)}
    LaunchedEffect(page) {localPage=page}
    fun navigate(next: PreferencesPage) {localPage=next;onPage(next)}
    val title=when(localPage) {
        PreferencesPage.INDEX->"Preferences"
        PreferencesPage.DISPLAY->"Display"
        PreferencesPage.KEYBOARD->"Keyboard"
    }
    SettingsDrawer(title,"Close preferences",onClose,
        onBack=if(localPage==PreferencesPage.INDEX) null else ({navigate(PreferencesPage.INDEX)}),
        backDescription="Back to preferences") {
        when(localPage) {
            PreferencesPage.INDEX->PreferencesIndex(
                onDisplay={navigate(PreferencesPage.DISPLAY)},onKeyboard={navigate(PreferencesPage.KEYBOARD)},
                onNetwork=onNetwork,onSshKeys=onSshKeys,onAlerts=onAlerts,onAbout=onAbout)
            PreferencesPage.DISPLAY->DisplayPreferences(model,onAppearance,onFont)
            PreferencesPage.KEYBOARD->KeyboardPreferences(model,onToolbar,onControlItems,onNeovim)
        }
    }
}

@Composable private fun PreferencesIndex(onDisplay: ()->Unit,onKeyboard: ()->Unit,onNetwork: ()->Unit,
    onSshKeys: ()->Unit,onAlerts: ()->Unit,onAbout: ()->Unit) {
    val entries=listOf(
        Triple("Display",SettingsGlyph.DISPLAY,onDisplay),
        Triple("Keyboard",SettingsGlyph.KEYBOARD,onKeyboard),
        Triple("Network",SettingsGlyph.NETWORK,onNetwork),
        Triple("SSH keys",SettingsGlyph.KEY,onSshKeys),
        Triple("Background alerts",SettingsGlyph.ALERTS,onAlerts),
        Triple("About",SettingsGlyph.ABOUT,onAbout),
    )
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(entries,key={_,entry->entry.first}) {index,(title,glyph,onClick)->
            SettingsRow(title,"",glyph,onClick)
            if(index<entries.lastIndex) SettingsDivider()
        }
    }
}

@Composable private fun DisplayPreferences(model: RexModel,onAppearance: ()->Unit,onFont: ()->Unit) {
    var awakeDialog by rememberSaveable {mutableStateOf(false)}
    val theme=model.theme(LocalTerminalPalette.current.dark)
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            SettingsRow("Appearance","",SettingsGlyph.APPEARANCE,onAppearance,badge=theme.name)
            SettingsDivider()
            SettingsRow("Font size","",SettingsGlyph.FONT,onFont,badge=terminalFontSizeLabel(model.fontSize))
            SettingsDivider()
            SettingsToggleRow("Immersive mode","Hide the Android status bar",model.immersiveStatusBar,
                onChange=model::changeImmersiveStatusBar)
            SettingsDivider(indented=false)
            SettingsNavigationRow("Keep screen awake",model.keepScreenAwake.label) {awakeDialog=true}
        }
    }
    if(awakeDialog) AlertDialog(onDismissRequest={awakeDialog=false},title={Text("Keep screen awake",style=SettingsType.title)},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            KeepScreenAwake.entries.forEach {mode->
                Row(Modifier.fillMaxWidth().selectable(mode==model.keepScreenAwake,role=Role.RadioButton,onClick={
                    model.changeKeepScreenAwake(mode);awakeDialog=false
                }).padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    RadioButton(selected=mode==model.keepScreenAwake,onClick=null)
                    Column(Modifier.padding(start=10.dp)) {
                        Text(mode.label,style=SettingsType.row)
                        Text(mode.detail,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    },confirmButton={},dismissButton={TextButton(onClick={awakeDialog=false}) {Text("Cancel")}})
}

@Composable private fun KeyboardPreferences(model: RexModel,onToolbar: ()->Unit,onControlItems: ()->Unit,onNeovim: ()->Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            SettingsNavigationRow("Keyboard toolbar","Choose and arrange the accessory row",onToolbar)
            SettingsDivider(indented=false)
            SettingsNavigationRow("Ctrl shortcuts","Manage control-key sequences",onControlItems)
            SettingsDivider(indented=false)
            SettingsNavigationRow("Neovim shortcuts","Manage commands and key sequences",onNeovim)
        }
        item {
                if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S) {
                    SettingsToggleRow("Use system colors","Match the Android keyboard while it is open",
                        model.toolbarSystemColors,onChange=model::changeToolbarSystemColors)
                    SettingsDivider(indented=false)
                }
                SettingsToggleRow("Arrow joystick","Hold and slide for directional input",
                    model.arrowJoystickEnabled,onChange=model::changeArrowJoystick)
                SettingsDivider(indented=false)
                SettingsToggleRow("Android Enter sends","Send Enter instead of inserting a line break",
                    model.enterSubmits,onChange=model::changeEnterSubmits)
                SettingsDivider(indented=false)
                SettingsToggleRow("Adaptive toolbar Enter","Show Send or Newline when the Android Enter key does the other action",
                    model.separateSendAndNewline,onChange=model::changeSeparateSendAndNewline)
                SettingsDivider(indented=false)
                SettingsToggleRow("Hide keyboard after sending","Close the keyboard after a prompt is sent",
                    model.hideKeyboardAfterSending,onChange=model::changeHideKeyboardAfterSending)
                SettingsDivider(indented=false)
                SettingsChoiceRow("Open Ctrl shortcuts with") {
                    PreferenceSegments(ControlShortcutGesture.entries,model.shortcutGesture,
                        {if(it==ControlShortcutGesture.HOLD) "Hold" else "Double tap"},showCheck=true,
                        onSelect=model::changeShortcutGesture)
                }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun <T> PreferenceSegments(options: List<T>,selected: T,label: (T)->String,
    showCheck: Boolean=false,onSelect: (T)->Unit) {
    val colors=MaterialTheme.colorScheme
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed {index,option->
            val active=option==selected
            SegmentedButton(selected=active,onClick={onSelect(option)},
                shape=SegmentedButtonDefaults.itemShape(index,options.size),
                icon={if(showCheck) SegmentedButtonDefaults.Icon(active)},
                colors=SegmentedButtonDefaults.colors(activeContainerColor=colors.primary,
                    activeContentColor=colors.onPrimary)) {
                Text(label(option),style=SettingsType.detail,maxLines=2)
            }
        }
    }
}
