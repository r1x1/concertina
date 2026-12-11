package io.github.r1x1.concertina

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

@Composable internal fun ControlShortcutsSheet(items: List<ControlShortcut>,onSave: (String)->String?,onClose: ()->Unit) {
    val latest by rememberUpdatedState(items)
    val persist by rememberUpdatedState(onSave)
    var editing by rememberSaveable {mutableStateOf<Int?>(null)}
    var addedIndex by rememberSaveable {mutableStateOf<Int?>(null)}
    var confirmation by remember {mutableStateOf<ShortcutConfirmation?>(null)}
    var error by remember {mutableStateOf<String?>(null)}
    fun save(value: List<ControlShortcut>) = persist(ControlShortcutConfig.editorText(value))
    fun update(value: List<ControlShortcut>) {error=save(value)}
    val list=rememberLazyListState()
    val drag=remember {TabDrag()}
    val index=editing
    if(index!=null) {
        key(index) {ControlShortcutRecorder(items.getOrNull(index),onCancel={editing=null},onDone={item->
            val next=items.toMutableList().apply {if(index in indices) set(index,item) else add(item)}
            val failure=save(next)
            if(failure==null) {
                if(index !in items.indices) addedIndex=index
                error=null
                editing=null
            }
            failure
        })}
        return
    }
    LaunchedEffect(addedIndex) {
        addedIndex?.let {list.scrollToItem(it);addedIndex=null}
    }
    val slop=LocalViewConfiguration.current.touchSlop
    val display=if(drag.id!=null) drag.order.mapNotNull {label->items.firstOrNull {it.label==label}} else items
    LaunchedEffect(drag.id,drag.pointer) {
        if(drag.id!=null) {
            while(true) {
                val start=list.layoutInfo.viewportStartOffset;val end=list.layoutInfo.viewportEndOffset
                val amount=when {drag.pointer<start+40->-12f;drag.pointer>end-40->12f;else->0f}
                if(amount==0f || list.scrollBy(amount)==0f) break
                drag.cross(amount,list);delay(16)
            }
        }
    }
    SettingsDrawer("Ctrl shortcuts","Close Ctrl shortcut settings",onClose,headerActions={
        ChromeButton(ChromeIcon.ADD,"Add Ctrl shortcut") {editing=items.size}
    }) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(state=list,modifier=Modifier.fillMaxWidth().weight(1f)
                .semantics {contentDescription="Ctrl shortcut list"}
                .pointerInput(Unit) {detectTabDrag(start={drag.start(latest.map {it.label},list,it.y)},move={drag.move(it.y,slop,list)},end={
                    if(drag.changed()) update(drag.order.mapNotNull {label->latest.firstOrNull {it.label==label}})
                    drag.cancel()
                },cancel=drag::cancel)}) {
                items(display,key={it.label}) {item->
                    val at=items.indexOf(item)
                    if(at>0) HorizontalDivider(Modifier.padding(start=88.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
                    Row(Modifier.fillMaxWidth().then(if (drag.id == item.label) Modifier else Modifier.animateItem(fadeInSpec = null, placementSpec = tween(FeedbackMillis), fadeOutSpec = null)).graphicsLayer {translationY=drag.translation(item.label,list)}.zIndex(if(drag.id==item.label) 1f else 0f)
                        .clickable(role=Role.Button) {editing=at}
                        .semantics {
                            contentDescription="Edit Ctrl shortcut ${item.label}"
                            customActions=buildList {
                                if(at>0) add(CustomAccessibilityAction("Move up") {update(items.toMutableList().apply {add(at-1,removeAt(at))});true})
                                if(at<items.lastIndex) add(CustomAccessibilityAction("Move down") {update(items.toMutableList().apply {add(at+1,removeAt(at))});true})
                            }
                        }.padding(start=24.dp,end=8.dp,top=14.dp,bottom=14.dp),verticalAlignment=Alignment.CenterVertically) {
                        ChromeSymbol(ChromeIcon.MOVE,Modifier.size(24.dp),MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(24.dp))
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                            Text(item.label,style=SettingsType.row,maxLines=1,overflow=TextOverflow.Ellipsis)
                            ControlKeyChips(ControlKeyRecorder.decode(item.keys))
                        }
                        ChromeButton(ChromeIcon.CLOSE,"Remove Ctrl shortcut ${item.label}",enabled=items.size>1) {
                            confirmation=ShortcutConfirmation.Remove(item)
                        }
                    }
                }
            }
            error?.let {Text(it,Modifier.padding(horizontal=24.dp,vertical=8.dp),style=SettingsType.detail,color=MaterialTheme.colorScheme.error)}
            Text("The first shortcuts sit closest to Ctrl. Drag to reorder or tap to edit.",Modifier.padding(horizontal=24.dp,vertical=10.dp),
                style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick={confirmation=ShortcutConfirmation.Reset},enabled=items!=ControlShortcutConfig.defaults,
                modifier=Modifier.padding(horizontal=12.dp,vertical=4.dp)) {
                Text("Reset defaults",style=SettingsType.detail)
            }
        }
    }
    confirmation?.let {action->
        val label=if(action is ShortcutConfirmation.Remove) "Remove" else "Reset"
        AlertDialog(onDismissRequest={confirmation=null},
            title={Text(if(action is ShortcutConfirmation.Remove) "Remove Ctrl shortcut?" else "Reset Ctrl shortcuts?",style=SettingsType.title)},
            text={Text(when(action) {
                is ShortcutConfirmation.Remove->"Remove “${action.item.label}” from your Ctrl shortcuts?"
                ShortcutConfirmation.Reset->"This replaces your shortcuts and their order with the defaults."
            },style=SettingsType.body)},
            confirmButton={TextButton(onClick={
                update(when(action) {
                    is ShortcutConfirmation.Remove->items-action.item
                    ShortcutConfirmation.Reset->ControlShortcutConfig.defaults
                })
                confirmation=null
            }) {Text(label,color=MaterialTheme.colorScheme.error)}},
            dismissButton={TextButton(onClick={confirmation=null}) {Text("Cancel")}})
    }
}

private sealed interface ShortcutConfirmation {
    data class Remove(val item: ControlShortcut): ShortcutConfirmation
    data object Reset: ShortcutConfirmation
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ControlKeyChips(keys: List<RecordedControlKey>) {
    FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        keys.forEachIndexed {index,key->
            if(index>0) Text("→",style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text(key.chip(index),Modifier.clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha=.09f)).padding(horizontal=6.dp,vertical=2.dp),
                style=SettingsType.detail,color=MaterialTheme.colorScheme.primary)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ControlShortcutRecorder(item: ControlShortcut?,onCancel: ()->Unit,onDone: (ControlShortcut)->String?) {
    var name by rememberSaveable {mutableStateOf(item?.label?.takeIf {it!=ControlShortcutConfig.label(item.keys)}.orEmpty())}
    var sequence by rememberSaveable {mutableStateOf(item?.keys.orEmpty())}
    val keys=ControlKeyRecorder.decode(sequence)
    var nextControl by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf<String?>(null)}
    val focus=remember {FocusRequester()}
    val keyboard=LocalSoftwareKeyboardController.current
    fun record(token: String,ctrl: Boolean=nextControl,shift: Boolean=false) {
        val next=ControlKeyRecorder.decode(sequence)+RecordedControlKey(token,ctrl,shift)
        val encoded=ControlKeyRecorder.encode(next)
        runCatching {ControlShortcutConfig.decode(encoded)}.onSuccess {sequence=encoded;nextControl=false;error=null}.onFailure {error=it.message}
    }
    fun finish() {
        runCatching {ControlKeyRecorder.item(name,keys)}
            .onSuccess {entry->error=onDone(entry);if(error==null) keyboard?.hide()}
            .onFailure {error=it.message}
    }
    SettingsDrawer(if(item==null) "Add Ctrl shortcut" else "Edit Ctrl shortcut","Cancel Ctrl shortcut recording",
        {keyboard?.hide();onCancel()},depth=1) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=20.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                val colors=MaterialTheme.colorScheme
                Surface(Modifier.fillMaxWidth().semantics {isTraversalGroup=true},shape=RoundedCornerShape(12.dp),
                    color=colors.surfaceContainer,border=BorderStroke(1.dp,colors.outlineVariant)) {
                    Column(Modifier.padding(start=12.dp,end=12.dp,top=10.dp,bottom=2.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text("Recorded sequence",Modifier.semantics {heading()},style=SettingsType.section)
                        if(keys.isEmpty()) Text("No keys recorded",style=SettingsType.detail,color=colors.onSurfaceVariant)
                        else ControlKeyChips(keys)
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick={sequence=ControlKeyRecorder.encode(keys.dropLast(1));error=null},enabled=keys.isNotEmpty(),
                                modifier=Modifier.semantics {contentDescription="Undo last key"}) {Text("Undo",style=SettingsType.detail)}
                            TextButton(onClick={sequence="";error=null},enabled=keys.isNotEmpty(),
                                modifier=Modifier.semantics {contentDescription="Clear recorded keys"}) {Text("Clear",style=SettingsType.detail)}
                        }
                    }
                }
                OutlinedTextField("",onValueChange={text->text.forEach {record(ControlKeyRecorder.token(it),shift=it.isUpperCase())}},
                    modifier=Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent {event->
                        val native=event.nativeKeyEvent
                        if(native.action!=KeyEvent.ACTION_DOWN) false else {
                            val token=when(native.keyCode) {
                                KeyEvent.KEYCODE_SPACE->"Space";KeyEvent.KEYCODE_TAB->"Tab";KeyEvent.KEYCODE_ESCAPE->"Esc";KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER->"Enter"
                                KeyEvent.KEYCODE_DEL->"Backspace";KeyEvent.KEYCODE_FORWARD_DEL->"Delete"
                                KeyEvent.KEYCODE_DPAD_UP->"Up";KeyEvent.KEYCODE_DPAD_DOWN->"Down";KeyEvent.KEYCODE_DPAD_LEFT->"Left";KeyEvent.KEYCODE_DPAD_RIGHT->"Right"
                                KeyEvent.KEYCODE_MOVE_HOME->"Home";KeyEvent.KEYCODE_MOVE_END->"End";KeyEvent.KEYCODE_PAGE_UP->"PageUp";KeyEvent.KEYCODE_PAGE_DOWN->"PageDown"
                                in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12->"F${native.keyCode-KeyEvent.KEYCODE_F1+1}"
                                else->native.getUnicodeChar(native.metaState and KeyEvent.META_CTRL_MASK.inv()).takeIf {it>0}?.toChar()?.let(ControlKeyRecorder::token)
                            }
                            if(token==null) false else {record(token,native.isCtrlPressed || nextControl,native.isShiftPressed);true}
                        }
                    },label={Text("Press keys")},placeholder={Text("Tap here, then type your keys")},
                    supportingText={Text("The first key always includes Ctrl.",style=SettingsType.detail)},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false,imeAction=ImeAction.Done),
                    keyboardActions=KeyboardActions(onDone={record("Enter")}))
                FilterChip(nextControl,{nextControl=!nextControl},label={Text("Ctrl for next key",style=SettingsType.detail)})
                ShortcutKeyGrid {record(it)}
                OutlinedTextField(name,{name=it;error=null},Modifier.fillMaxWidth(),label={Text("Name")},singleLine=true)
                error?.let {Text(it,style=SettingsType.detail,color=colors.error)}
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            Box(Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=14.dp)) {
                Button(onClick=::finish,enabled=keys.isNotEmpty(),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {Text("Save")}
            }
        }
    }
}

private val ShortcutKeyGroups=listOf(
    listOf("Space","Tab","Esc","Enter"),
    listOf("Up","Down","Left","Right"),
    listOf("Backspace","Delete"),
)

@Composable private fun ShortcutKeyGrid(onKey: (String)->Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns=if(maxWidth >= (272 * LocalDensity.current.fontScale).dp) 4 else 2
        Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
            ShortcutKeyGroups.forEach {group->
                group.chunked(columns).forEach {row->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        row.forEach {key->
                            OutlinedButton(onClick={onKey(key)}, modifier=Modifier.weight(1f).heightIn(min=48.dp),
                                shape=RoundedCornerShape(12.dp),contentPadding=PaddingValues(horizontal=6.dp,vertical=6.dp)) {
                                Text(key,style=SettingsType.detail)
                            }
                        }
                    }
                }
            }
        }
    }
}
