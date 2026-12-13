package io.github.r1x1.concertina

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

private val paneMapInset=3.dp
private val paneMapTarget=24.dp

internal fun PanePlacement.isSelectableInPaneMap(mapWidth: Dp,mapHeight: Dp): Boolean =
    (mapWidth-paneMapInset*2)*width-paneMapInset>=paneMapTarget &&
        (mapHeight-paneMapInset*2)*height-paneMapInset>=paneMapTarget

@Composable internal fun PaneLayoutMap(window: WindowItem,selected: String,programs: Map<String,ProgramIdentity>,titles: Map<String,String>,enabled: Boolean,
    mapHeight: Dp=88.dp, previews: Map<String,TerminalScreen>? = null, onSelect: (String)->Unit) {
    val scheme=MaterialTheme.colorScheme
    var showFloating by remember(window.id) {mutableStateOf(true)}
    val floatingCount=window.layout.count {it.floating}
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        if(floatingCount>0) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
            TextButton(onClick={showFloating=!showFloating},contentPadding=PaddingValues(horizontal=6.dp),
                modifier=Modifier.height(32.dp).semantics {contentDescription=if(showFloating) "Hide floating panes" else "Show floating panes"}) {
                Text(if(showFloating) "Hide floating ($floatingCount)" else "Show floating ($floatingCount)",style=SettingsType.detail)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(mapHeight).clip(RoundedCornerShape(12.dp))
            .background(scheme.surfaceVariant.copy(alpha=.45f)).border(1.dp,scheme.outlineVariant,RoundedCornerShape(12.dp))
            .pointerInput(enabled) {
                // A held drag in the map must not turn into a pane-opening tap on release.
                if(enabled) detectTabDrag(start={true},move={},end={},cancel={})
            }
            .selectableGroup().semantics {contentDescription="Pane layout"}.padding(paneMapInset)) {
            val visible = window.layout.filter { showFloating || !it.floating }
            visible.forEach {placement->
                val block=window.blocks.firstOrNull {it.id==placement.id}
                if(block!=null) key(placement.id) {
                val program=programs[block.id] ?: ProgramIdentity.Loading
                val title=program.paneTitle(block.label,titles[block.id].orEmpty())
                val active=placement.id==selected
                val width=(maxWidth*placement.width-paneMapInset).coerceAtLeast(.5.dp)
                val height=(maxHeight*placement.height-paneMapInset).coerceAtLeast(.5.dp)
                val usable=width>=paneMapTarget && height>=paneMapTarget
                val selectedBorder = active && previews == null
                val strokeColor=if(selectedBorder) scheme.primary else if(placement.floating) scheme.onSurfaceVariant else scheme.outlineVariant
                val fill by animateColorAsState(if (active) scheme.primaryContainer else scheme.surface,
                    tween(FeedbackMillis), label = "Pane highlight")
                val shape=RoundedCornerShape(if (previews == null) 6.dp else 10.dp)
                Box(Modifier.offset(maxWidth*placement.x+1.5.dp,maxHeight*placement.y+1.5.dp).size(width,height)
                    .zIndex(if (placement.floating) 1f else 0f)
                    .clip(shape).background(fill.copy(alpha=if(placement.floating) .78f else 1f))
                    .paneBorder(placement.floating, if (selectedBorder) 2.dp else 1.dp, strokeColor, shape)
                    .selectable(active,enabled=enabled && usable,role=Role.RadioButton,onClick={onSelect(placement.id)})
                    .semantics(mergeDescendants=true) {contentDescription="Layout pane $title";stateDescription=listOfNotNull(if(active) "Selected" else null,if(placement.floating) "Floating" else null).joinToString(" · ")},
                    contentAlignment=Alignment.Center) {
                    val iconWidth=minOf(26.dp,width-6.dp,(height-6.dp)*61f/48f)
                    if (previews != null && width >= 74.dp && height >= 36.dp) {
                        PaneMapPreview(program, title, previews[block.id], active)
                    } else if(iconWidth>=12.dp) ProgramIcon(program,Modifier.size(iconWidth).clearAndSetSemantics {})
                }
            }}
            if (previews != null) visible.firstOrNull { it.id == selected }?.let { PaneSelectionOutline(it) }
        }
    }
}

/** Only the outline travels. The pane previews and their touch targets stay in place. */
@Composable private fun BoxWithConstraintsScope.PaneSelectionOutline(pane: PanePlacement) {
    val bounds by animateRectAsState(
        Rect(Offset(pane.x, pane.y), Size(pane.width, pane.height)),
        tween(FeedbackMillis), label = "Pane selection",
    )
    Box(Modifier.offset(maxWidth * bounds.left + paneMapInset / 2, maxHeight * bounds.top + paneMapInset / 2)
        .size((maxWidth * bounds.width - paneMapInset).coerceAtLeast(.5.dp),
            (maxHeight * bounds.height - paneMapInset).coerceAtLeast(.5.dp))
        .zIndex(if (pane.floating) 1f else 0f)
        .paneBorder(pane.floating, 2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)))
}

private fun Modifier.paneBorder(floating: Boolean, width: Dp, color: Color, shape: RoundedCornerShape): Modifier =
    if (!floating) border(width, color, shape) else drawBehind {
        val stroke = width.toPx()
        drawRoundRect(color, Offset(stroke / 2, stroke / 2),
            Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f)),
            CornerRadius(6.dp.toPx()),
            style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
    }
