package io.github.r1x1.concertina

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private fun signalPath(data: String) = PathParser().parsePathString(data).toPath()

/** The prototype artwork uses a 360 × 98 view box. Only the signal rings move. */
private object Landscape {
    val hills = listOf(
        signalPath("M0 60q20 1 43-4t59 6c31-1 35-11 58-9s35 12 61 8 33-17 71-12 27 8 68 1v51H0Z") to .48f,
        signalPath("M0 82c29-5 74-21 97-20s36 11 55 9q32-9 66-1c42 10 58-7 89-10s35 4 53 6v45H0Z") to .62f,
        signalPath("M0 79c34 2 50-5 81-6 33-2 39 8 61 0 27-11 47-11 71-2 21 8 27 15 60 8s55-20 87-15v48H0Z") to .77f,
    )
    val stars = signalPath("M96 30h6m-3-3v6m134-15h4m-2-2v4m41 19h6m-3-3v6m-235-6h4m-2-2v4")
    val dots = listOf(77 to 47,121 to 18,145 to 35,210 to 22,221 to 43,247 to 35,
        311 to 24,268 to 16,70 to 26,113 to 41,202 to 8,159 to 9)
    val fir = signalPath("M0 0v-18l-4 10h2l-4 6h12L2-8h2L0-18")
    val trees = listOf(Triple(53,74,.64f),Triple(60,74,1f),Triple(67,75,.69f),Triple(74,74,.5f),
        Triple(116,77,.46f),Triple(121,77,.71f),Triple(126,77,.5f),Triple(254,82,.6f),
        Triple(261,81,.9f),Triple(268,80,1.11f),Triple(277,78,.76f),Triple(304,71,.73f),
        Triple(313,69,1.2f),Triple(321,69,.67f))
    val tower = signalPath("M169 65l11-35 11 35m-17-15 14 10m-16 0 14-10m-12 0h12")
}

@Composable internal fun RecoverySignal(
    sky: Color, background: Color, offline: Boolean, seeking: Boolean, compact: Boolean,
) {
    val wave = if (seeking) {
        rememberInfiniteTransition(label = "Connecting").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing)),
            label = "Signal",
        )
    } else null
    val gradient = remember(sky) {
        Brush.verticalGradient(listOf(sky.copy(alpha=.24f), sky.copy(alpha=0f)), startY=53f, endY=98f)
    }
    val transparent = background.copy(alpha=0f)
    val line = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    Canvas(Modifier.widthIn(max = if (compact) 256.dp else 360.dp).fillMaxWidth().aspectRatio(360f/98f)
        .semantics { if (seeking) progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        scale(size.width/360f, pivot=Offset.Zero) {
            clipRect(0f, 0f, 360f, 98f) {
                scale(2.25f, 1f, pivot=Offset(180f,42f)) {
                    drawCircle(Brush.radialGradient(listOf(sky.copy(alpha=.11f),sky.copy(alpha=0f)),
                        center=Offset(180f,42f),radius=52f),52f,Offset(180f,42f))
                }
                drawPath(Landscape.stars, sky, alpha=.63f, style=Stroke(1f))
                Landscape.dots.forEach { (x,y) -> drawCircle(sky,.9f,Offset(x.toFloat(),y.toFloat()),alpha=.63f) }
                Landscape.hills.forEach { (path, alpha) ->
                    drawPath(path,gradient,alpha)
                    drawPath(path,sky,alpha,Stroke(1.1f))
                }
                Landscape.trees.forEach { (x,y,factor) ->
                    translate(x.toFloat(),y.toFloat()) {
                        scale(factor,pivot=Offset.Zero) { drawPath(Landscape.fir,sky,alpha=.65f) }
                    }
                }
                drawPath(Landscape.tower,sky,style=line)
                drawCircle(sky,3.1f,Offset(180f,30f))
                if (!offline) repeat(3) { i ->
                    val r=10f+i*7f
                    val opacity=wave?.let {
                        val t=(it.value+1f-i*.073f)%1f
                        .17f+.78f*FastOutSlowInEasing.transform(minOf(t/.4f,(.85f-t)/.45f).coerceIn(0f,1f))
                    } ?: (1f-i*.23f)
                    for (angle in listOf(-44f,136f)) {
                        drawArc(sky,angle,88f,false,Offset(180f-r,30f-r),Size(2*r,2*r),alpha=opacity,style=line)
                    }
                }
                drawRect(Brush.horizontalGradient(0f to background,.2f to transparent,.8f to transparent,1f to background,endX=360f),size=Size(360f,98f))
                drawRect(Brush.verticalGradient(listOf(transparent,background),startY=79f,endY=98f),size=Size(360f,98f))
            }
        }
    }
}
