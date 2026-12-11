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

internal enum class WorkspaceView(val label: String, val detail: String) {
    OVERVIEW("Overview", "See sessions, tabs, and pane previews together."),
    SIDEBAR("Sidebar", "Browse a text outline beside your terminal."),
    FOCUS("Focus", "Browse one session at a time with larger pane previews.");

    companion object {
        fun restore(saved: String?) = entries.firstOrNull { it.name == saved } ?: SIDEBAR
    }
}

internal enum class PreferencesPage(val title: String) {
    INDEX("Settings"), DISPLAY("Display"), KEYBOARD("Keyboard");

    val depth get() = if (this == INDEX) 0 else 1
}

@Composable internal fun PreferencesSheet(
    model: RexModel,
    onAppearance: ()->Unit,
    onFont: ()->Unit,
    onToolbar: ()->Unit,
    onControlItems: ()->Unit,
    onFnMacros: ()->Unit,
    onNetwork: ()->Unit,
    onSshKeys: ()->Unit,
    onAlerts: ()->Unit,
    onAbout: ()->Unit,
    onClose: ()->Unit,
    page: PreferencesPage,
    onPage: (PreferencesPage)->Unit,
) {
    SettingsDrawer(page.title,"Close settings",onClose,
        onBack=if(page==PreferencesPage.INDEX) null else ({onPage(PreferencesPage.INDEX)}),
        backDescription="Back to settings",depth=page.depth) {
        when(page) {
            PreferencesPage.INDEX->PreferencesIndex(
                onDisplay={onPage(PreferencesPage.DISPLAY)},onKeyboard={onPage(PreferencesPage.KEYBOARD)},
                onNetwork=onNetwork,onSshKeys=onSshKeys,onAlerts=onAlerts,onAbout=onAbout)
            PreferencesPage.DISPLAY->DisplayPreferences(model,onAppearance,onFont)
            PreferencesPage.KEYBOARD->KeyboardPreferences(model,onToolbar,onControlItems,onFnMacros)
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
    var workspaceDialog by rememberSaveable { mutableStateOf(false) }
    var awakeDialog by rememberSaveable {mutableStateOf(false)}
    val theme=model.theme(LocalTerminalPalette.current.dark)
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            SettingsRow("Appearance","${model.appearance.label} · ${theme.name}",SettingsGlyph.APPEARANCE,onAppearance)
            SettingsDivider()
            SettingsRow("Workspace view", model.workspaceView.label, SettingsGlyph.WORKSPACE, { workspaceDialog = true })
            SettingsDivider()
            SettingsRow("Terminal text size","",SettingsGlyph.FONT,onFont,badge=terminalFontSizeLabel(model.fontSize))
            SettingsDivider()
            SettingsToggleRow("Immersive mode","Hide the Android status bar",model.immersiveStatusBar,
                onChange=model::changeImmersiveStatusBar)
            SettingsDivider(indented=false)
            SettingsNavigationRow("Keep screen awake",model.keepScreenAwake.label) {awakeDialog=true}
            SettingsDivider(indented = false)
            SettingsChoiceRow("New pane direction") {
                PreferenceSegments(PaneSplit.entries, model.newPaneDirection, PaneSplit::label, model::changeNewPaneDirection)
            }
        }
    }
    if (workspaceDialog) AlertDialog(
        onDismissRequest = { workspaceDialog = false },
        title = { Text("Workspace view", style = SettingsType.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                WorkspaceView.entries.forEach { view ->
                    val selected = model.workspaceView == view
                    Row(
                        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) {
                            model.changeWorkspaceView(view)
                            workspaceDialog = false
                        }.heightIn(min = 48.dp).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Column {
                            Text(view.label, style = SettingsType.row)
                            Text(view.detail, style = SettingsType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { workspaceDialog = false }) { Text("Cancel") } },
    )
    if(awakeDialog) AlertDialog(onDismissRequest={awakeDialog=false},title={Text("Keep screen awake",style=SettingsType.title)},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            KeepScreenAwake.entries.forEach {mode->
                Row(Modifier.fillMaxWidth().selectable(mode==model.keepScreenAwake,role=Role.RadioButton,onClick={
                    model.changeKeepScreenAwake(mode);awakeDialog=false
                }).padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    RadioButton(selected=mode==model.keepScreenAwake,onClick=null)
                    Column(Modifier.padding(start=10.dp)) {
                        Text(mode.label,style=SettingsType.row,color=MaterialTheme.colorScheme.onSurface)
                        Text(mode.detail,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    },confirmButton={},dismissButton={TextButton(onClick={awakeDialog=false}) {Text("Cancel")}})
}

@Composable private fun KeyboardPreferences(model: RexModel,onToolbar: ()->Unit,onControlItems: ()->Unit,onFnMacros: ()->Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            SettingsNavigationRow("Keyboard toolbar",onClick=onToolbar)
            SettingsDivider(indented=false)
            SettingsNavigationRow("Ctrl shortcuts",onClick=onControlItems)
            SettingsDivider(indented=false)
            SettingsNavigationRow("Fn macros",onClick=onFnMacros)
            SettingsDivider(indented=false)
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
                SettingsToggleRow("Hide keyboard after sending a prompt",checked=model.hideKeyboardAfterSending,
                    onChange=model::changeHideKeyboardAfterSending)
                SettingsDivider(indented=false)
                SettingsToggleRow("Terminal voice typing", "Turns off private keyboard mode. Your keyboard may learn from terminal input.",
                    model.terminalVoiceTyping, onChange = model::changeTerminalVoiceTyping)
                SettingsDivider(indented=false)
                SettingsChoiceRow("Open Ctrl shortcuts with") {
                    PreferenceSegments(ControlShortcutGesture.entries,model.shortcutGesture,
                        {if(it==ControlShortcutGesture.HOLD) "Hold" else "Double tap"},
                        onSelect=model::changeShortcutGesture)
                }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun <T> PreferenceSegments(options: List<T>,selected: T,label: (T)->String,onSelect: (T)->Unit) {
    val colors=MaterialTheme.colorScheme
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed {index,option->
            val active=option==selected
            SegmentedButton(selected=active,onClick={onSelect(option)},
                shape=SegmentedButtonDefaults.itemShape(index,options.size),
                icon={SegmentedButtonDefaults.Icon(active)},
                colors=SegmentedButtonDefaults.colors(activeContainerColor=colors.primary,
                    activeContentColor=colors.onPrimary)) {
                Text(label(option),style=SettingsType.detail,maxLines=2)
            }
        }
    }
}
