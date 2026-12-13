package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.TextButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

internal val controlShortcuts=ControlShortcutConfig.defaults.map {it.keys}
internal enum class ControlShortcutGesture { HOLD, DOUBLE_TAP }
private const val CONTROL_SHORTCUT_COLUMNS=3
private const val CONTROL_SHORTCUT_PAGE_SIZE=12

@Composable internal fun ControlDockKey(enabled: Boolean,active: Boolean,readable: Boolean,modifier: Modifier,
    onToggle: ()->Unit,onShortcut: (String)->Unit,gesture: ControlShortcutGesture=ControlShortcutGesture.HOLD,
    shortcuts: List<ControlShortcut> = ControlShortcutConfig.defaults,inputKey: String="",
    onPress: () -> Unit = {}, onRelease: (Boolean) -> Unit = { if (!it) onToggle() }, used: Boolean = false,
) {
    val pages=((shortcuts.size+CONTROL_SHORTCUT_PAGE_SIZE-1)/CONTROL_SHORTCUT_PAGE_SIZE).coerceAtLeast(1)
    val pager=rememberPagerState(pageCount={pages})
    val rows=((shortcuts.size.coerceAtMost(CONTROL_SHORTCUT_PAGE_SIZE)+CONTROL_SHORTCUT_COLUMNS-1)/CONTROL_SHORTCUT_COLUMNS).coerceAtLeast(1)
    val gridHeight=(rows*44+(rows-1)*4).dp
    val pageControlsHeight=if(pages>1) 32.dp else 0.dp
    var visible by remember(inputKey) {mutableStateOf(false)}
    var pressed by remember {mutableStateOf(false)}
    var highlighted by remember {mutableIntStateOf(-1)}
    var chosen by remember(inputKey) { mutableIntStateOf(-1) }
    if (visible) SideEffect { chosen = -1 }
    var anchor by remember {mutableStateOf(Rect.Zero)}
    var screenAnchor by remember {mutableStateOf(Rect.Zero)}
    var popup by remember {mutableStateOf(IntRect.Zero)}
    val provider=rememberSpeechBubblePositioner {popup=it}
    val scope=rememberCoroutineScope()
    val toggle by rememberUpdatedState(onToggle)
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val chordUsed by rememberUpdatedState(used)
    val send by rememberUpdatedState(onShortcut)
    val latched by rememberUpdatedState(active)
    val density=LocalDensity.current
    val layoutDirection=LocalLayoutDirection.current
    val padding=with(density) {8.dp.toPx()}
    val gap=with(density) {4.dp.toPx()}
    val configuration=LocalViewConfiguration.current
    val haptics=LocalHapticFeedback.current
    fun dismiss() {visible=false;highlighted=-1}
    LaunchedEffect(used) { if (used) dismiss() }
    fun closeFromTrigger() {dismiss();if(latched) toggle()}
    LaunchedEffect(enabled,gesture,shortcuts,inputKey) {dismiss();pressed=false;pager.scrollToPage(0)}
    fun choose(index: Int) {
        if (enabled && visible) shortcuts.getOrNull(index)?.let {
            chosen = index
            send(it.keys)
        }
        dismiss()
    }
    fun shortcutIndex(page: Int, row: Int, column: Int): Int {
        val rowFromCtrl = if (provider.above) rows - 1 - row else row
        return page * CONTROL_SHORTCUT_PAGE_SIZE + rowFromCtrl * CONTROL_SHORTCUT_COLUMNS + column
    }
    fun hit(x: Float,y: Float): Int {
        val controls=with(density) {pageControlsHeight.toPx()}
        val px=x-popup.left-padding
        val py=y-popup.top-padding-(if(provider.above) controls else 0f)
        val w=(popup.width-2*padding-(CONTROL_SHORTCUT_COLUMNS-1)*gap)/CONTROL_SHORTCUT_COLUMNS
        val h=(popup.height-controls-2*padding-(rows-1)*gap)/rows
        if(w<=0 || h<=0 || px<0 || py<0) return -1
        val col=(px/(w+gap)).toInt();val row=(py/(h+gap)).toInt()
        val column=if(layoutDirection==LayoutDirection.Rtl) CONTROL_SHORTCUT_COLUMNS-1-col else col
        val index=shortcutIndex(pager.currentPage,row,column)
        return if(col in 0 until CONTROL_SHORTCUT_COLUMNS && row in 0 until rows && index in shortcuts.indices && px-col*(w+gap)<w && py-row*(h+gap)<h) index else -1
    }
    val selected=active || pressed || visible
    val keyPalette=rememberDockKeyPalette(active=selected,readable=readable)
    Box(modifier.fillMaxHeight().onGloballyPositioned {
        anchor=it.boundsInWindow()
        screenAnchor=Rect(it.localToScreen(Offset.Zero),androidx.compose.ui.geometry.Size(it.size.width.toFloat(),it.size.height.toFloat()))
    }
        .clip(DockKeyShape).background(keyPalette.container).border(1.dp,keyPalette.border,DockKeyShape)
        .semantics {
            contentDescription="Control";this.selected=active;role=Role.Button
            if(enabled) {onClick {if(visible) closeFromTrigger() else toggle();true};onLongClick(label="Control shortcuts") {visible=true;true}} else disabled()
        }.pointerInput(enabled,gesture,shortcuts,inputKey,layoutDirection) {
            if(!enabled) return@pointerInput
            var lastTap: Long?=null
            awaitEachGesture {
                val down=awaitFirstDown();down.consume();pressed=true
                // Trigger taps bypass outside dismissal, so the release can close and clear Ctrl.
                val closingPopup=visible
                val doubleTap=gesture==ControlShortcutGesture.DOUBLE_TAP && lastTap?.let {
                    down.uptimeMillis-it in configuration.doubleTapMinTimeMillis..configuration.doubleTapTimeoutMillis
                }==true
                lastTap=null
                var opened=false;var released=false;var moved=false
                if (!closingPopup) press()
                val timer = if (!closingPopup && gesture == ControlShortcutGesture.HOLD) scope.launch {
                    delay(configuration.longPressTimeoutMillis)
                    if (!chordUsed) {
                        opened = true
                        visible = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                } else null
                var tap = false
                try {
                    while(true) {
                        val change=awaitPointerEvent().changes.firstOrNull {it.id==down.id} ?: break
                        if(change.isConsumed) break
                        if(abs(change.position.x-down.position.x)>configuration.touchSlop || abs(change.position.y-down.position.y)>configuration.touchSlop) {moved=true;if(!opened) timer?.cancel()}
                        if(moved && !opened && !closingPopup) break
                        change.consume()
                        if(opened && visible) highlighted=hit(change.position.x+anchor.left,change.position.y+anchor.top)
                        if(!change.pressed) {
                            released=true;timer?.cancel()
                            if(closingPopup) {closeFromTrigger();lastTap=null}
                            else if (chordUsed) dismiss()
                            else if(opened) {if(visible && highlighted>=0) choose(highlighted)}
                            else if(!moved && change.position.x in 0f..size.width.toFloat() && change.position.y in 0f..size.height.toFloat()) {
                                tap = true
                                if(doubleTap && change.uptimeMillis-down.uptimeMillis<configuration.longPressTimeoutMillis) {
                                    visible=true;haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                } else {
                                    if(gesture==ControlShortcutGesture.DOUBLE_TAP && change.uptimeMillis-down.uptimeMillis<configuration.longPressTimeoutMillis) lastTap=change.uptimeMillis
                                }
                            }
                            break
                        }
                    }
                } finally {
                    timer?.cancel()
                    pressed = false
                    if (!closingPopup) release(!tap)
                    if (!released || opened) dismiss()
                }
            }
        },contentAlignment=Alignment.Center) {
        DockKeyLabel("Ctrl",keyPalette.content,emphasized=selected)
        DockKeyHintDot(selected,keyPalette.content)
        val opacity = rememberPopupOpacity(visible, inputKey)
        if (opacity != null) ContextMenuPopup(
            visible = visible, opacity = opacity,
            onDismissRequest = ::dismiss,
            modifier = Modifier.width(244.dp).semantics { contentDescription = "Control shortcuts" },
            positioner = provider,
            triggerBounds = screenAnchor,
        ) {
            val colors=MaterialTheme.colorScheme
            val gridAlignment=if(provider.above) Alignment.BottomCenter else Alignment.TopCenter
            val controlsAlignment=if(provider.above) Alignment.TopCenter else Alignment.BottomCenter
            Box(Modifier.padding(8.dp).height(gridHeight+pageControlsHeight)) {
                VerticalPager(pager,Modifier.align(gridAlignment).height(gridHeight).fillMaxWidth(),userScrollEnabled=pages>1) {page->
                    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        repeat(rows) {row->
                            Row(Modifier.fillMaxWidth().height(44.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                                repeat(CONTROL_SHORTCUT_COLUMNS) {col->
                                    val index=shortcutIndex(page,row,col)
                                    val item=shortcuts.getOrNull(index)
                                    val current = (if (visible) highlighted else chosen) == index
                                    if(item==null) Spacer(Modifier.weight(1f).fillMaxHeight())
                                    else {
                                        val tileShape=RoundedCornerShape(10.dp)
                                        Box(Modifier.weight(1f).fillMaxHeight().clip(tileShape)
                                            .background(if(current) colors.primary else colors.surfaceVariant.copy(alpha=.82f))
                                            .border(1.dp,if(current) colors.primary else colors.outline.copy(alpha=.45f),tileShape)
                                            .semantics {contentDescription=item.description;this.selected=current}
                                            .clickable(enabled=enabled && visible,role=Role.Button) {choose(index)},contentAlignment=Alignment.Center) {
                                            Text(item.label,Modifier.padding(horizontal=4.dp),fontFamily=MonoUi,fontSize=if(item.label.length>5) 11.sp else 12.5.sp,fontWeight=FontWeight.SemiBold,
                                                maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                color=if(current) colors.onPrimary else colors.onSurface)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if(pages>1) Row(Modifier.align(controlsAlignment).fillMaxWidth().height(28.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton(onClick={highlighted=-1;scope.launch {pager.animateScrollToPage(pager.currentPage-1)}},enabled=pager.currentPage>0,contentPadding=PaddingValues(0.dp),modifier=Modifier.height(28.dp).semantics {contentDescription="Previous Ctrl shortcuts page"}) {
                        ChromeSymbol(ChromeIcon.UP,Modifier.size(15.dp),colors.onSurface.copy(alpha=if(pager.currentPage>0) .85f else .32f))
                    }
                    Text("${pager.currentPage+1}/$pages",fontFamily=MonoUi,fontSize=11.sp,fontWeight=FontWeight.Medium,color=colors.onSurfaceVariant)
                    TextButton(onClick={highlighted=-1;scope.launch {pager.animateScrollToPage(pager.currentPage+1)}},enabled=pager.currentPage<pages-1,contentPadding=PaddingValues(0.dp),modifier=Modifier.height(28.dp).semantics {contentDescription="Next Ctrl shortcuts page"}) {
                        ChromeSymbol(ChromeIcon.DOWN,Modifier.size(15.dp),colors.onSurface.copy(alpha=if(pager.currentPage<pages-1) .85f else .32f))
                    }
                }
            }
        }
    }
}
