package io.github.r1x1.concertina

import androidx.activity.compose.BackHandler

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt

@Composable internal fun NeovimShortcutButton(items: List<NeovimShortcut>,target: String,enabled: Boolean,onChoose: (NeovimShortcut,String)->Unit,onCustomize: ()->Unit,modifier: Modifier=Modifier,
    position: Offset=Offset(0f,1f),onPosition: (Offset)->Unit={},bottomInset: Dp=10.dp,layout: NeovimShortcutLayout=NeovimShortcutLayout.GRID,effect: NeovimShortcutEffect=NeovimShortcutEffect.EXPAND,hapticsEnabled: Boolean=true) {
    if(layout==NeovimShortcutLayout.CIRCULAR) {
        NeovimRadialShortcutButton(items,target,enabled,onChoose,modifier,position,onPosition,bottomInset,effect,hapticsEnabled)
        return
    }
    var open by remember(target) {mutableStateOf(false)}
    BackHandler(open) {}
    var dragged by remember {mutableStateOf<Offset?>(null)}
    val latestPosition by rememberUpdatedState(position)
    val savePosition by rememberUpdatedState(onPosition)
    LaunchedEffect(enabled,target) {if(!enabled) open=false;dragged=null}
    BoxWithConstraints(modifier.fillMaxSize()) {
        val density=LocalDensity.current
        val edge=with(density) {12.dp.toPx()}
        val maxX=with(density) {(maxWidth-24.dp-48.dp).coerceAtLeast(0.dp).toPx()}
        val maxY=with(density) {(maxHeight-12.dp-bottomInset-48.dp).coerceAtLeast(0.dp).toPx()}
        val popupWidth=(maxWidth-24.dp).coerceIn(140.dp,216.dp)

        LaunchedEffect(position,maxX,maxY) {dragged=null}
        fun resting()=Offset(latestPosition.x*maxX,latestPosition.y*maxY)
        fun displayed(at: Offset): Offset {
            val x=edge+at.x.coerceIn(0f,maxX);val y=edge+at.y.coerceIn(0f,maxY)
            return Offset(x,y)
        }
        Box(Modifier.offset {
            val shown=displayed(dragged ?: resting())
            IntOffset(shown.x.roundToInt(),shown.y.roundToInt())
        }.size(48.dp).pointerInput(enabled,target,maxX,maxY) {
            if(enabled) detectDragGestures(
                onDragStart={dragged=resting()},
                onDrag={change,delta->change.consume();val at=(dragged ?: resting())+delta;dragged=Offset(at.x.coerceIn(0f,maxX),at.y.coerceIn(0f,maxY))},
                onDragCancel={dragged=null},
                onDragEnd={dragged?.let {savePosition(Offset(if(maxX>0) it.x/maxX else 0f,if(maxY>0) it.y/maxY else 1f))}})
        }) {
        Box(Modifier.fillMaxSize().semantics {contentDescription="Neovim shortcuts"}
            .clickable(enabled=enabled,role=Role.Button) {open=!open},contentAlignment=Alignment.Center) {
            NeovimShortcutButtonFace(open,enabled,close=open)
        }
        if(open && enabled) {
            NeovimShortcutPopup(items,{onChoose(it,target)},{open=false;onCustomize()},{open=false},
                width=popupWidth)
        }
        }
    }
}

/** Small visible floating button; its parent retains the full 48 dp touch/drag target. */
@Composable internal fun NeovimShortcutButtonFace(active: Boolean,enabled: Boolean,modifier: Modifier=Modifier,close: Boolean=false) {
    Box(modifier.size(40.dp).alpha(if(active) 1f else .5f).clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .border(1.dp,MaterialTheme.colorScheme.outline, CircleShape),contentAlignment=Alignment.Center) {
        ChromeSymbol(if(close) ChromeIcon.CLOSE else ChromeIcon.MORE,Modifier.size(18.dp),
            if(enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha=.38f))
    }
}

/** Six cells at a time, using the same compact treatment as the Ctrl shortcut grid. */
@Composable private fun NeovimShortcutPopup(items: List<NeovimShortcut>,onChoose: (NeovimShortcut)->Unit,onCustomize: ()->Unit,onDismiss: ()->Unit,width: Dp) {
    val provider=rememberSpeechBubblePositioner()
    var group by remember(items) {mutableStateOf("")}
    var rootPage by remember(items) {mutableIntStateOf(0)}
    val root=remember(items) {NeovimShortcuts.entries(items)}
    val hasGroups=root.any {it is NeovimShortcutEntry.Group}
    val slotCount=remember(items) {maxOf(root.size,items.groupBy {it.group}.filterKeys {it.isNotEmpty()}.values.maxOfOrNull {it.size} ?: 0)}
    val rows=((minOf(slotCount,6)+1)/2).coerceAtLeast(1)
    Popup(popupPositionProvider=provider,onDismissRequest={},properties=PopupProperties(focusable=false,dismissOnClickOutside=false,dismissOnBackPress=false)) {
        key(group) {
        val entries=NeovimShortcuts.entries(items,group)
        val pages=(entries.size+5)/6
        // Start in the middle of repeated logical pages so either swipe direction wraps.
        val repeatBase=if(pages>1) Int.MAX_VALUE/2-(Int.MAX_VALUE/2)%pages else 0
        val initialPage=if(group.isEmpty()) rootPage.coerceAtMost((pages-1).coerceAtLeast(0)) else 0
        val pager=rememberPagerState(initialPage=repeatBase+initialPage,pageCount={if(pages>1) Int.MAX_VALUE else 1})
        SpeechBubble(provider,Modifier.width(width).semantics {contentDescription="Neovim shortcut menu";stateDescription=if(group.isEmpty()) "Shortcuts" else "Group $group"}) {
        Column(Modifier.padding(5.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            if(hasGroups) Row(Modifier.fillMaxWidth().height(48.dp),verticalAlignment=Alignment.CenterVertically) {
                if(group.isNotEmpty()) ChromeButton(ChromeIcon.LEFT,"Back to all shortcuts") {group=""}
                Text(group.ifEmpty {"Shortcuts"},Modifier.weight(1f).padding(horizontal=8.dp),fontSize=14.sp,fontWeight=FontWeight.Medium,
                    maxLines=1,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            VerticalPager(pager,Modifier.fillMaxWidth().height((rows*48+(rows-1)*2).dp)
                .semantics {contentDescription="Neovim shortcut pages"},userScrollEnabled=pages>1) {page->
                Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    repeat(rows) {row->
                        Row(Modifier.fillMaxWidth().height(48.dp),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
                            repeat(2) {column->
                                val item=entries.getOrNull((page%pages.coerceAtLeast(1))*6+row*2+column)
                                if(item==null) Spacer(Modifier.weight(1f).fillMaxHeight())
                                else Box(Modifier.weight(1f).fillMaxHeight()
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(1.dp,MaterialTheme.colorScheme.outline,RoundedCornerShape(8.dp))
                                    .then(if(item is NeovimShortcutEntry.Group) Modifier.semantics {contentDescription="Shortcut group ${item.label}"} else Modifier)
                                    .clickable(role=Role.Button) {when(item) {
                                        is NeovimShortcutEntry.Action->onChoose(item.shortcut)
                                        is NeovimShortcutEntry.Group->{rootPage=pager.currentPage%pages.coerceAtLeast(1);group=item.label}
                                    }},contentAlignment=Alignment.Center) {
                                    Text(item.label,Modifier.padding(horizontal=4.dp),fontFamily=MonoUi,fontSize=13.sp,lineHeight=16.sp,fontWeight=FontWeight.Bold,
                                        maxLines=2,overflow=TextOverflow.Ellipsis,textAlign=TextAlign.Center,color=MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(48.dp),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(11.dp)).clickable(role=Role.Button,onClick=onCustomize),contentAlignment=Alignment.CenterStart) {
                    Text("Customize shortcuts",Modifier.padding(horizontal=8.dp),fontSize=14.sp,color=MaterialTheme.colorScheme.primary)
                }
                if(pages>1) Text("${pager.currentPage%pages+1}/$pages",Modifier.padding(horizontal=8.dp),fontFamily=MonoUi,fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                ChromeButton(ChromeIcon.CLOSE,"Close Neovim shortcuts",onClick=onDismiss)
            }
        }
        }
        }
    }
}

@Composable internal fun NeovimMenuOptions(layout: NeovimShortcutLayout,onLayout: (NeovimShortcutLayout)->Unit,
    effect: NeovimShortcutEffect,onEffect: (NeovimShortcutEffect)->Unit,hapticsEnabled: Boolean,onHaptics: (Boolean)->Unit) {
    Column(Modifier.fillMaxWidth()) {
        SettingsChoiceRow("Layout") {
            PreferenceSegments(NeovimShortcutLayout.entries,layout,
                {if(it==NeovimShortcutLayout.GRID) "Grid" else "Circular"},onSelect=onLayout)
        }
        SettingsDivider(indented=false)
        Text("PREVIEW",Modifier.padding(start=24.dp,end=24.dp,top=22.dp,bottom=10.dp),
            style=SettingsType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
        NeovimMenuPreview(layout)
        if(layout==NeovimShortcutLayout.CIRCULAR) {
            SettingsChoiceRow("Opening effect") {
                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    NeovimShortcutEffect.entries.forEach {choice->
                        FilterChip(selected=effect==choice,onClick={onEffect(choice)},
                            label={Text(choice.label,style=SettingsType.detail)})
                    }
                }
            }
            SettingsDivider(indented=false)
            SettingsToggleRow("Vibration feedback","Vibrate when the selected action changes",
                hapticsEnabled,onChange=onHaptics)
        }
    }
}

@Composable private fun NeovimMenuPreview(layout: NeovimShortcutLayout) {
    val border=MaterialTheme.colorScheme.outline
    Surface(Modifier.fillMaxWidth().height(180.dp).padding(horizontal=24.dp),shape=RoundedCornerShape(10.dp),
        color=MaterialTheme.colorScheme.surfaceContainerLow,border=androidx.compose.foundation.BorderStroke(1.dp,border)) {
        Box(Modifier.fillMaxSize().padding(20.dp)) {
            Text("fn main() {\n    app.run();\n}",fontFamily=MonoUi,fontSize=14.sp,lineHeight=20.sp,
                color=MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.55f))
            if(layout==NeovimShortcutLayout.GRID) {
                Column(Modifier.align(Alignment.Center),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf(listOf("Save","Buffers","Find"),listOf("Split","Close","Quit")).forEach {row->
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            row.forEach {label->Surface(shape=RoundedCornerShape(7.dp),color=MaterialTheme.colorScheme.surface,
                                border=androidx.compose.foundation.BorderStroke(1.dp,border)) {
                                Text(label,Modifier.padding(horizontal=12.dp,vertical=8.dp),style=SettingsType.detail)
                            }}
                        }
                    }
                }
            } else {
                Box(Modifier.align(Alignment.Center).size(140.dp)) {
                    listOf("Buffers" to Alignment.TopCenter,"Save" to Alignment.CenterStart,
                        "Find" to Alignment.CenterEnd,"Close" to Alignment.BottomCenter).forEach {(label,alignment)->
                        Surface(Modifier.align(alignment),shape=CircleShape,color=MaterialTheme.colorScheme.surface,
                            border=androidx.compose.foundation.BorderStroke(1.dp,border)) {
                            Box(Modifier.size(60.dp),contentAlignment=Alignment.Center) {Text(label,style=SettingsType.detail)}
                        }
                    }
                }
            }
        }
    }
}
