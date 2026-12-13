package io.github.r1x1.concertina

import android.view.WindowManager.LayoutParams
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

private val arrowIcons=mapOf("left" to ChromeIcon.LEFT,"down" to ChromeIcon.DOWN,"up" to ChromeIcon.UP,"right" to ChromeIcon.RIGHT)

/** Claims the whole press/slide gesture; a neutral center pauses repeat without releasing. */
@Composable internal fun ArrowJoystickDockKey(enabled: Boolean,modifier: Modifier,onKey: (String)->Unit,readable: Boolean=enabled,inputKey: String="",keyboardVisible: Boolean=true,useJoystick: Boolean=true,onPrompt: ((Int)->Unit)?=null) {
    var active by remember(inputKey) {mutableStateOf(false)}
    var popupOpen by remember(inputKey) {mutableStateOf(false)}
    val available=enabled || onPrompt!=null
    LaunchedEffect(available,useJoystick) {popupOpen=false}
    var direction by remember(inputKey) {mutableStateOf<String?>(null)}
    var displacement by remember(inputKey) {mutableStateOf(Offset.Zero)}
    val latest by rememberUpdatedState(onKey)
    val haptics=LocalHapticFeedback.current
    val configuration=LocalViewConfiguration.current
    val deadZone=maxOf(with(LocalDensity.current) {(if(keyboardVisible) 14.dp else 10.dp).toPx()},configuration.touchSlop)
    var screenAnchor by remember { mutableStateOf(Rect.Zero) }
    val provider=remember {object: PopupPositionProvider {
        override fun calculatePosition(anchorBounds: IntRect,windowSize: IntSize,layoutDirection: LayoutDirection,popupContentSize: IntSize)=
            IntOffset(anchorBounds.center.x-popupContentSize.width/2,anchorBounds.center.y-popupContentSize.height/2)
    }}
    val isSelected = active || popupOpen
    val keyPalette = rememberDockKeyPalette(active = isSelected, readable = readable)
    Box(modifier.fillMaxHeight().systemGestureExclusion().onGloballyPositioned {
        screenAnchor = Rect(it.localToScreen(Offset.Zero), it.size.toSize())
    }.clip(DockKeyShape)
        .background(keyPalette.container).border(1.dp, keyPalette.border, DockKeyShape)
        .semantics {
            contentDescription="Arrow keys";role=Role.Button;selected=isSelected
            stateDescription=if(popupOpen) "Arrow popup expanded" else if(active) direction?.let {"${it.replaceFirstChar(Char::uppercaseChar)} arrow"} ?: "Neutral" else if(useJoystick && enabled) "Hold and slide or double tap for arrows" else "Tap for arrows"
            if(available) {
                onClick(label="Toggle arrow popup") {popupOpen=!popupOpen;true}
                customActions=(if(enabled) arrowIcons.keys.toList() else emptyList()).map {key->CustomAccessibilityAction("${key.replaceFirstChar(Char::uppercaseChar)} arrow") {latest(key);true}}
            } else disabled()
        }.pointerInput(enabled,available,inputKey,deadZone,useJoystick) {
            if(!available) return@pointerInput
            coroutineScope {
                var lastTap: Long?=null
                awaitEachGesture {
                    // Consuming in Initial prevents ancestor swipe/back handlers taking the drag.
                    val down=awaitFirstDown(pass=PointerEventPass.Initial);down.consume()
                    val send=latest // Freeze the original pane's guarded callback for this gesture.
                    val closingPopup=popupOpen
                    val doubleTap=lastTap?.let {down.uptimeMillis-it in configuration.doubleTapMinTimeMillis..configuration.doubleTapTimeoutMillis}==true
                    lastTap=null
                    active=true;direction=null;displacement=Offset.Zero
                    var repeating: Job?=null
                    var steering=false
                    val center=Offset(size.width/2f,size.height/2f)
                    try {
                        while(true) {
                            val change=awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull {it.id==down.id} ?: break
                            if(change.isConsumed) break
                            change.consume()
                            if(!change.pressed) {
                                if(!steering && change.position.x in 0f..size.width.toFloat() && change.position.y in 0f..size.height.toFloat()) {
                                    if(closingPopup) popupOpen=false
                                    else if(!useJoystick || !enabled) popupOpen=true
                                    else if(change.uptimeMillis-down.uptimeMillis<configuration.longPressTimeoutMillis) {
                                        if(doubleTap) popupOpen=!popupOpen else lastTap=change.uptimeMillis
                                    }
                                }
                                break
                            }
                            // Use the same center as the visible overlay. An off-center
                            // press stays neutral until the finger deliberately moves.
                            if(!steering && (change.position-down.position).getDistance()<configuration.touchSlop) continue
                            steering=true
                            if(!useJoystick || !enabled) continue
                            popupOpen=false
                            val delta=change.position-center
                            displacement=delta
                            val next=joystickDirection(delta,deadZone,direction)
                            if(next!=direction) {
                                repeating?.cancel();direction=next
                                if(next!=null) {
                                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    send(next)
                                    repeating=launch {
                                        delay(500)
                                        while(isActive) {send(next);delay(160)}
                                    }
                                }
                            }
                        }
                    } finally {repeating?.cancel();direction=null;displacement=Offset.Zero;active=false}
                }
            }
        },contentAlignment=Alignment.Center) {
        ChromeSymbol(ChromeIcon.ARROWS,Modifier.size(19.dp),keyPalette.content)
        DockKeyHintDot(isSelected,keyPalette.content)
        val steering = active && enabled && useJoystick && !popupOpen
        val face = rememberPopupOpacity(steering, inputKey)
        if (face != null && !popupOpen) Popup(popupPositionProvider = provider, properties = PopupProperties(
            flags = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            dismissOnClickOutside = false, dismissOnBackPress = false, excludeFromSystemGesture = false,
        )) {
            val semantics = if (steering) Modifier else Modifier.clearAndSetSemantics {}
            Box(semantics.graphicsLayerWithOutsets(8.dp) {
                alpha = face.value
                scaleX = .9f + .1f * alpha
                scaleY = scaleX
            }) {
                ArrowJoystickFace(direction,displacement,if(keyboardVisible) 128.dp else 112.dp,if(keyboardVisible) 14.dp else 12.dp)
            }
        }
        val showPad = popupOpen && available
        val pad = rememberPopupOpacity(showPad, inputKey)
        if (pad != null && !steering) ContextMenuPopup(
            visible = showPad, opacity = pad,
            onDismissRequest = { popupOpen = false },
            modifier = Modifier.width(212.dp).semantics { contentDescription = "Arrow key popup" },
            triggerBounds = screenAnchor,
        ) {
            ArrowPopupContent(enabled && showPad, latest, readable, inputKey, onPrompt)
        }
    }
}

@Composable internal fun ArrowPopupContent(
    enabled: Boolean,
    onKey: (String) -> Unit,
    readable: Boolean,
    inputKey: String,
    onPrompt: ((Int) -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(8.dp)) {
        ArrowKeyPad(enabled,Modifier.fillMaxWidth().height(98.dp),onKey,readable,inputKey)
        if(onPrompt!=null) {
            HorizontalDivider(Modifier.padding(vertical=6.dp),color=colors.outline.copy(alpha=.35f))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                val chipShape=RoundedCornerShape(9.dp)
                listOf(-1 to "Prev command",1 to "Next command").forEach {(step,label)->
                    Box(Modifier.weight(1f).height(32.dp).clip(chipShape)
                        .background(colors.surfaceVariant.copy(alpha=.82f))
                        .border(1.dp,colors.outline.copy(alpha=.45f),chipShape)
                        .clickable(role=Role.Button) {onPrompt(step)},contentAlignment=Alignment.Center) {
                        Text(label,fontSize=11.sp,fontWeight=FontWeight.Medium,color=colors.onSurface)
                    }
                }
            }
        }
    }
}

private fun joystickDirection(delta: Offset,deadZone: Float,previous: String?): String? {
    if(delta.getDistance()<deadZone) return null
    val x=abs(delta.x);val y=abs(delta.y)
    // A little hysteresis avoids alternating directions near a diagonal.
    if((previous=="left" || previous=="right") && x>=y*.85f) return if(delta.x<0) "left" else "right"
    if((previous=="up" || previous=="down") && y>=x*.85f) return if(delta.y<0) "up" else "down"
    return if(x>y) {if(delta.x<0) "left" else "right"} else {if(delta.y<0) "up" else "down"}
}

@Composable private fun ArrowJoystickFace(direction: String?,displacement: Offset,diameter: Dp,neutralRadius: Dp) {
    val scheme=MaterialTheme.colorScheme
    val accent=scheme.primary
    Box(Modifier.size(diameter).shadow(4.dp, CircleShape, clip = false).semantics {
        contentDescription = "Arrow joystick"
        stateDescription = direction ?: "Neutral"
    }) {
        Canvas(Modifier.fillMaxSize()) {
            val r=size.minDimension/2
            val rimStroke=2.5.dp.toPx()
            drawCircle(scheme.surfaceContainerHigh,r)
            direction?.let {
                val angle=when(it) {"right"->0f;"down"->90f;"left"->180f;else->270f}
                drawArc(accent.copy(alpha=.24f),startAngle=angle-45f,sweepAngle=90f,useCenter=true)
                val inset=rimStroke/2f+1.dp.toPx()
                drawArc(
                    accent,
                    startAngle=angle-42f,
                    sweepAngle=84f,
                    useCenter=false,
                    topLeft=Offset(inset,inset),
                    size=Size(size.width-inset*2,size.height-inset*2),
                    style=Stroke(rimStroke,cap=StrokeCap.Round),
                )
            }
            drawCircle(scheme.outline.copy(alpha=.7f),r-1.dp.toPx(),style=Stroke(1.dp.toPx()))
            // Subtle cardinal markers so directional zones read instantly.
            val tickRadius=r*0.80f
            val tickLen=5.dp.toPx()
            val tickStroke=2.4.dp.toPx()
            listOf("up" to Offset(0f,-1f),"down" to Offset(0f,1f),"left" to Offset(-1f,0f),"right" to Offset(1f,0f)).forEach {(dir,vec)->
                val activeDir=direction==dir
                val tip=center+vec*tickRadius
                val perp=Offset(-vec.y,vec.x)
                val base=tip-vec*tickLen
                val color=if(activeDir) accent else scheme.onSurfaceVariant.copy(alpha=.78f)
                drawLine(color,base+perp*tickLen,tip,tickStroke,StrokeCap.Round)
                drawLine(color,base-perp*tickLen,tip,tickStroke,StrokeCap.Round)
            }
            val wellRadius=minOf(neutralRadius.toPx(),r*.36f)
            drawCircle(scheme.surfaceContainerLowest,wellRadius)
            drawCircle(scheme.outline.copy(alpha=.45f),wellRadius,style=Stroke(1.dp.toPx()))
            val distance=displacement.getDistance()
            val knob=if(distance>0) displacement*(minOf(r*.18f,distance*.2f)/distance) else Offset.Zero
            val puckRadius=minOf(4.5.dp.toPx(),r*.13f)
            drawCircle(if(direction!=null) accent else scheme.onSurfaceVariant,puckRadius,center+knob)
        }

    }
}
