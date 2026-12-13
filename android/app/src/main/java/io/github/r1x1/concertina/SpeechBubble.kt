package io.github.r1x1.concertina

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.PopupPositionProvider

internal val bubbleGap=8.dp
private val bubbleTail=8.dp
// Draw the full outline on Android 9, where native elevation only shadows convex paths.
private val bubbleShadow = Shadow(radius = 6.dp, color = Color.Black.copy(alpha = .24f), offset = DpOffset(0.dp, 2.dp))

/** One outline keeps the pointer, border and shadow joined without a seam. */
private class SpeechBubbleShape(val tip: Float,val above: Boolean): Shape {
    override fun createOutline(size: Size,layoutDirection: LayoutDirection,density: Density): Outline {
        val tail=with(density) {bubbleTail.toPx()}.coerceAtMost(size.height/2)
        val top=if(above) 0f else tail
        val bottom=if(above) size.height-tail else size.height
        val r=minOf(with(density) {18.dp.toPx()},size.width/2,(bottom-top)/2)
        val half=with(density) {9.dp.toPx()}.coerceAtMost((size.width-2*r)/2)
        val x=tip.coerceIn(r+half,size.width-r-half)
        return Outline.Generic(Path().apply {
            moveTo(r,top)
            if(!above) {lineTo(x-half,top);lineTo(x,0f);lineTo(x+half,top)}
            lineTo(size.width-r,top);quadraticTo(size.width,top,size.width,top+r)
            lineTo(size.width,bottom-r);quadraticTo(size.width,bottom,size.width-r,bottom)
            if(above) {lineTo(x+half,bottom);lineTo(x,size.height);lineTo(x-half,bottom)}
            lineTo(r,bottom);quadraticTo(0f,bottom,0f,bottom-r)
            lineTo(0f,top+r);quadraticTo(0f,top,r,top);close()
        })
    }
}

internal class SpeechBubblePositioner(private val edge: Int,private val tail: Int,private val onBodyBounds: (IntRect)->Unit): PopupPositionProvider {
    var tip by mutableFloatStateOf(0f);private set
    var above by mutableStateOf(true);private set
    var availableHeight by mutableStateOf<Int?>(null);private set
    override fun calculatePosition(anchorBounds: IntRect,windowSize: IntSize,layoutDirection: LayoutDirection,popupContentSize: IntSize): IntOffset {
        val x=(anchorBounds.center.x-popupContentSize.width/2).coerceIn(edge,maxOf(edge,windowSize.width-popupContentSize.width-edge))
        val spaceAbove = anchorBounds.top - edge * 2
        val spaceBelow = windowSize.height - anchorBounds.bottom - edge * 2
        availableHeight = maxOf(spaceAbove, spaceBelow, tail)
        above = popupContentSize.height <= spaceAbove ||
            (popupContentSize.height > spaceBelow && spaceAbove > spaceBelow)
        val y=(if(above) anchorBounds.top-popupContentSize.height-edge else anchorBounds.bottom+edge)
            .coerceIn(edge,maxOf(edge,windowSize.height-popupContentSize.height-edge))
        tip=(anchorBounds.center.x-x).toFloat()
        // Ctrl's slide-to-select geometry must exclude the decorative pointer.
        onBodyBounds(IntRect(x,y+if(above) 0 else tail,x+popupContentSize.width,y+popupContentSize.height-if(above) tail else 0))
        return IntOffset(x,y)
    }
}

@Composable internal fun rememberSpeechBubblePositioner(onBodyBounds: (IntRect)->Unit={}): SpeechBubblePositioner {
    val latestBounds by rememberUpdatedState(onBodyBounds)
    val density=LocalDensity.current
    val edge=with(density) {bubbleGap.roundToPx()}
    val tail=with(density) {bubbleTail.roundToPx()}
    return remember(edge,tail) {SpeechBubblePositioner(edge,tail) {latestBounds(it)}}
}

/** Keep a popup mounted only for its fade. Changing the input target drops it immediately. */
@Composable internal fun rememberPopupOpacity(visible: Boolean, target: String = ""): State<Float>? {
    val opacity = remember(target) { Animatable(0f) }
    val showing by remember(opacity) { derivedStateOf { opacity.value > 0f } }
    if (!visible && !showing) return null
    LaunchedEffect(opacity, visible) {
        opacity.animateTo(if (visible) 1f else 0f, tween(if (visible) FeedbackMillis else DismissMillis))
    }
    return opacity.asState()
}

@Composable internal fun SpeechBubble(
    positioner: SpeechBubblePositioner,
    modifier: Modifier = Modifier,
    opacity: State<Float> = checkNotNull(rememberPopupOpacity(true)),
    leaving: Boolean = false,
    content: @Composable () -> Unit,
) {
    val shape = remember(positioner.tip, positioner.above) { SpeechBubbleShape(positioner.tip, positioner.above) }
    Box(
        modifier
            .graphicsLayerWithOutsets(8.dp) {
                alpha = opacity.value
                // Keep slide-to-select geometry exact while the keys are interactive.
                if (leaving) {
                    val inset = 8.dp.toPx()
                    val tip = (positioner.tip + inset) / size.width.coerceAtLeast(1f)
                    transformOrigin = TransformOrigin(tip, if (positioner.above) 1f else 0f)
                    scaleX = .96f + .04f * alpha
                    scaleY = scaleX
                }
            }
            .dropShadow(shape, bubbleShadow)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Box(
            Modifier.padding(
                top = if (positioner.above) 0.dp else bubbleTail,
                bottom = if (positioner.above) bubbleTail else 0.dp,
            ),
        ) { content() }
        Box(Modifier.matchParentSize().border(1.dp, MaterialTheme.colorScheme.outline, shape))
    }
}
