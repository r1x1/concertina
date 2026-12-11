package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

@Composable internal fun KeyboardToolbarSheet(keys: List<ToolbarKey>,onSave: (List<ToolbarKey>)->Unit,onClose: ()->Unit) {
    var encoded by rememberSaveable {mutableStateOf(ToolbarLayout.encode(keys))}
    val draft=ToolbarLayout.decode(encoded)
    val latestDraft by rememberUpdatedState(draft)
    var selected by rememberSaveable {mutableIntStateOf(0)}
    var dragged by remember {mutableStateOf<ToolbarKey?>(null)}
    var fromToolbar by remember {mutableStateOf(false)}
    var pointer by remember {mutableStateOf(Offset.Zero)}
    var origin by remember {mutableStateOf(Offset.Zero)}
    var toolbarBounds by remember {mutableStateOf(Rect.Zero)}
    var paletteBounds by remember {mutableStateOf(Rect.Zero)}
    val slotBounds=remember {mutableMapOf<ToolbarKey,Rect>()}
    val availableBounds=remember {mutableMapOf<ToolbarKey,Rect>()}
    val selectedKey = draft.getOrNull(selected)
    val full = draft.size == ToolbarLayout.MAX_KEYS
    val revealSlot = remember { BringIntoViewRequester() }
    val density=LocalDensity.current
    val rtl=LocalLayoutDirection.current==LayoutDirection.Rtl
    fun update(value: List<ToolbarKey>) {encoded=ToolbarLayout.encode(value);selected=selected.coerceIn(0,(value.size-1).coerceAtLeast(0))}
    fun targetIndex(): Int {
        val slots=latestDraft.mapIndexedNotNull {index,key->slotBounds[key]?.takeUnless {it.isEmpty}?.let {index to it}}
        val last=slots.lastOrNull()
        if(dragged !in latestDraft && latestDraft.size<ToolbarLayout.MAX_KEYS && last!=null && last.first==latestDraft.lastIndex &&
            (if(rtl) pointer.x<last.second.center.x else pointer.x>last.second.center.x)) return latestDraft.size
        return slots.minByOrNull {(_,bounds)->kotlin.math.abs(pointer.x-bounds.center.x)}?.first ?: 0
    }
    val overToolbar=dragged!=null && toolbarBounds.contains(pointer)
    val overPalette=dragged!=null && paletteBounds.contains(pointer)
    SettingsDrawer("Keyboard toolbar","Close keyboard toolbar",onClose) {
        Box(Modifier.fillMaxSize().onGloballyPositioned {origin=it.boundsInRoot().topLeft}
            .pointerInput(Unit) {
                detectTabDrag(start={position->
                    val root=position+origin
                    val current=latestDraft
                    val used=current.firstOrNull {slotBounds[it]?.contains(root)==true}
                    val available=if(paletteBounds.contains(root)) ToolbarKey.entries.firstOrNull {it !in current && availableBounds[it]?.contains(root)==true} else null
                    val item=used ?: available
                    if(item==null) false else {dragged=item;fromToolbar=used!=null;pointer=root;true}
                },move={delta->pointer+=delta},end={
                    val item=dragged
                    if(item!=null) {
                        val current=latestDraft
                        if(toolbarBounds.contains(pointer)) {
                            val target=targetIndex()
                            val result=ToolbarLayout.drop(current,item,target)
                            update(result);selected=result.indexOf(item).coerceAtLeast(0)
                        } else if(fromToolbar && paletteBounds.contains(pointer)) update(current-item)
                    }
                    dragged=null
                },cancel={dragged=null})
            }) {
            Column(Modifier.fillMaxSize()) {
                val colors=MaterialTheme.colorScheme
                Row(Modifier.fillMaxWidth().padding(start=24.dp,end=16.dp,top=8.dp).heightIn(min=48.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text("PREVIEW",Modifier.weight(1f).semantics {heading()},style=SettingsType.section,color=colors.onSurfaceVariant)
                    if(dragged==null && draft.isNotEmpty()) TextButton(onClick={update(draft.filterIndexed {index,_->index!=selected})},contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)) {
                        Text("Remove selected",style=SettingsType.detail)
                    }
                }
                Row(Modifier.background(colors.surfaceContainer).toolbarRow(),
                    horizontalArrangement=Arrangement.spacedBy(ToolbarActionGap),verticalAlignment=Alignment.CenterVertically) {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()
                        .onGloballyPositioned {toolbarBounds=it.boundsInRoot()}
                        .semantics {contentDescription="Your toolbar drop area"}) {
                        LaunchedEffect(selectedKey) {
                            if (selectedKey != null) revealSlot.bringIntoView()
                        }
                        val plan=ToolbarRailLayout.plan(draft,maxWidth.value,density.fontScale)
                        val scroll=rememberScrollState()
                        if(draft.isEmpty()) Box(Modifier.fillMaxSize().clip(DockKeyShape)
                            .border(1.dp,colors.outline,DockKeyShape),contentAlignment=Alignment.Center) {
                            Text("Add a key below",style=SettingsType.detail,color=colors.onSurfaceVariant)
                        } else Row(Modifier.fillMaxSize().then(if(plan.scrollable) Modifier.horizontalScroll(scroll) else Modifier),
                            horizontalArrangement=Arrangement.spacedBy(plan.gapDp.dp)) {
                            draft.forEachIndexed {index,item->key(item.id) {
                                DisposableEffect(item) {onDispose {slotBounds.remove(item)}}
                                val highlighted=if(dragged!=null) overToolbar && targetIndex()==index else index==selected
                                val palette=rememberDockKeyPalette(active=highlighted,readable=true)
                                val width=if(plan.scrollable) Modifier.width(ToolbarRailLayout.scrollKeyWidthDp(item,density.fontScale).dp)
                                    else Modifier.weight(1f)
                                Box(width.fillMaxHeight().then(if (index == selected) Modifier.bringIntoViewRequester(revealSlot) else Modifier).onGloballyPositioned {slotBounds[item]=it.boundsInRoot()}
                                    .clip(DockKeyShape).background(palette.container).border(1.dp,palette.border,DockKeyShape)
                                    .graphicsLayer {alpha=if(dragged==item) .3f else 1f}
                                    .clickable(role=Role.Tab) {selected=index}
                                    .semantics {
                                        contentDescription="Toolbar slot ${index+1}: ${item.label}";this.selected=index==selected
                                        customActions=buildList {
                                            if(index>0) add(CustomAccessibilityAction("Move left") {update(ToolbarLayout.move(draft,index,-1));selected=index-1;true})
                                            if(index<draft.lastIndex) add(CustomAccessibilityAction("Move right") {update(ToolbarLayout.move(draft,index,1));selected=index+1;true})
                                            add(CustomAccessibilityAction("Remove from toolbar") {update(draft-item);true})
                                        }
                                    },contentAlignment=Alignment.Center) {
                                    CompositionLocalProvider(LocalContentColor provides palette.content) {ToolbarButtonFace(item)}
                                    if(item==ToolbarKey.CONTROL || item==ToolbarKey.ARROWS) DockKeyHintDot(false,palette.content)
                                }
                            }}
                        }
                        if (plan.scrollable) ToolbarRailFades(scroll)
                    }
                    val fixed=colors.idleToolbarActionPalette()
                    Box(Modifier.toolbarActionKey(fixed).clearAndSetSemantics {contentDescription="Fn, fixed toolbar control"},
                        contentAlignment=Alignment.Center) {DockKeyLabel("Fn",fixed.content)}
                    Box(Modifier.toolbarActionKey(fixed).clearAndSetSemantics {contentDescription="Keyboard, fixed toolbar control"},
                        contentAlignment=Alignment.Center) {ChromeSymbol(ChromeIcon.KEYBOARD,Modifier.size(20.dp),fixed.content)}
                }
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
                val choosingLabel = when {
                    fromToolbar && dragged != null -> "Drop here to remove"
                    full && selectedKey != null -> "Replace ${selectedKey.label}"
                    else -> "Add a key"
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(choosingLabel, Modifier.semantics { heading() }, style = SettingsType.row,
                        color = if (overPalette && fromToolbar) colors.error else colors.onSurface)
                    if (dragged == null) Text("Tap a toolbar key to select it. Hold and drag to reorder.",
                        style = SettingsType.detail, color = colors.onSurfaceVariant)
                }
                val minimumCellWidth = 86.dp * density.fontScale.coerceAtLeast(1f)
                val tileVerticalPadding = 4.dp
                val textMeasurer = rememberTextMeasurer()
                val keyStyle = LocalTextStyle.current.merge(DockKeyLabelStyle)
                val minimumCellHeight = remember(textMeasurer, density, keyStyle) {
                    with(density) {
                        val keyLine = textMeasurer.measure("Ag", style = keyStyle, maxLines = 1).size.height
                        val detailLine = textMeasurer.measure("Ag", style = SettingsType.detail, maxLines = 1).size.height
                        val keyHeight = maxOf(19.dp.roundToPx(), keyLine)
                        maxOf(58.dp, (keyHeight + detailLine).toDp() + tileVerticalPadding * 2)
                    }
                }
                LazyVerticalGrid(columns=GridCells.Adaptive(minimumCellWidth),modifier=Modifier.fillMaxWidth().weight(1f)
                    .onGloballyPositioned {paletteBounds=it.boundsInRoot()}
                    .semantics {contentDescription="Available toolbar buttons"},contentPadding=PaddingValues(8.dp),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    items(ToolbarKey.entries.filter {it !in draft},key={it.id}) {item->
                        DisposableEffect(item) {onDispose {availableBounds.remove(item)}}
                        Column(Modifier.heightIn(min = minimumCellHeight).onGloballyPositioned {availableBounds[item]=it.boundsInRoot()}
                            .clip(RoundedCornerShape(9.dp)).border(1.dp,MaterialTheme.colorScheme.outline,RoundedCornerShape(9.dp))
                            .graphicsLayer {alpha=if(dragged==item) .3f else 1f}
                            .clickable(role=Role.Button, onClickLabel = if (full && selectedKey != null)
                                "Replace ${selectedKey.label} with ${item.label}" else "Add ${item.label}") {
                                val result=if(draft.size<ToolbarLayout.MAX_KEYS) draft+item else ToolbarLayout.assign(draft,selected,item)
                                update(result);selected=result.indexOf(item).coerceAtLeast(0)
                            }.semantics {
                                contentDescription = "Available button: ${item.label}"
                            }.padding(horizontal = 2.dp, vertical = tileVerticalPadding),
                            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                            if(item.showsIcon && item.icon!=null) {
                                ChromeSymbol(item.icon,Modifier.size(19.dp),MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(item.label,style=SettingsType.detail,maxLines=2,overflow=TextOverflow.Ellipsis)
                            } else if(item.keyCap!=item.label) {
                                DockKeyLabel(item.keyCap,MaterialTheme.colorScheme.onSurface)
                                Text(item.label,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                            } else {
                                DockKeyLabel(item.label,MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
                Row(Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=14.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                    OutlinedButton(onClick={update(ToolbarLayout.defaults)}, enabled=draft!=ToolbarLayout.defaults) {Text("Reset defaults",style=SettingsType.detail)}
                    Button(onClick={onSave(draft);onClose()}) {Text("Save",style=SettingsType.row)}
                }
            }
            dragged?.let {item->
                Box(Modifier.size(44.dp).graphicsLayer {
                    translationX=pointer.x-origin.x-with(density) {22.dp.toPx()}
                    translationY=pointer.y-origin.y-with(density) {22.dp.toPx()}
                    shadowElevation=with(density) {6.dp.toPx()};shape=RoundedCornerShape(11.dp);clip=true
                }.zIndex(10f).background(MaterialTheme.colorScheme.primaryContainer),contentAlignment=Alignment.Center) {ToolbarButtonFace(item)}
            }
        }
    }
}

@Composable private fun ToolbarButtonFace(item: ToolbarKey) {
    if(item.showsIcon && item.icon!=null) ChromeSymbol(item.icon,Modifier.size(19.dp),LocalContentColor.current)
    else DockKeyLabel(item.keyCap,LocalContentColor.current)
}
