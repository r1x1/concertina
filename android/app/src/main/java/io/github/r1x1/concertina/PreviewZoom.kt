package io.github.r1x1.concertina

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A single transform in viewport pixels. Read it in the layer, never in the layout of the image. */
@Stable
internal class PreviewZoom(
    private val scope: CoroutineScope,
    private val decay: DecayAnimationSpec<Float>,
    width: Int, height: Int, private val sourceWidth: Int, private val sourceHeight: Int,
) {
    var width by mutableIntStateOf(width)
        private set
    var height by mutableIntStateOf(height)
        private set
    private val fit get()=min(width.toFloat()/sourceWidth,height.toFloat()/sourceHeight)
    private val fittedWidth get()=sourceWidth*fit
    private val fittedHeight get()=sourceHeight*fit
    private val center get()=Offset(width/2f,height/2f)
    val limit get()=(2f/fit).coerceIn(3f,32f)
    val doubleTapScale get()=max(2.5f,max(width/fittedWidth,height/fittedHeight)).coerceAtMost(limit)
    var scale by mutableFloatStateOf(1f)
        private set
    var x by mutableFloatStateOf(0f)
        private set
    var y by mutableFloatStateOf(0f)
        private set
    var pull by mutableFloatStateOf(0f)
        private set
    val zoomed get()=scale>1.01f
    val pullFraction get()=(abs(pull)/height).coerceAtMost(1f)
    private var motion: Job?=null
    private var inertia=false
    val flinging get()=inertia && motion?.isActive==true

    fun stop() {
        motion?.cancel()
        motion=null
        inertia=false
    }

    // Hiding the PDF controls changes the viewport. Preserve the document point in the
    // middle and its pixel scale when zoomed, and continue to fit a whole page otherwise.
    fun resize(w: Int,h: Int) {
        if(width==w && height==h) return
        stop()
        val pixels=fit*scale
        width=w
        height=h
        scale=if(zoomed) (pixels/fit).coerceIn(1f,limit) else 1f
        val ratio=fit*scale/pixels
        x=(x*ratio).coerceIn(-horizontal(scale),horizontal(scale))
        y=(y*ratio).coerceIn(-vertical(scale),vertical(scale))
        pull=0f
    }

    private fun horizontal(s: Float)=max(0f,(fittedWidth*s-width)*.5f)
    private fun vertical(s: Float)=max(0f,(fittedHeight*s-height)*.5f)

    fun canPan(delta: Offset): Boolean {
        if(!zoomed) return false
        if(abs(delta.y)>=abs(delta.x)) return true
        return x*delta.x.sign < horizontal(scale)-.5f
    }

    // Use the previous centroid: applying the new centroid and the pan would move the focus twice.
    fun transform(focus: Offset,delta: Offset,multiplier: Float) {
        val next=(scale*multiplier).coerceIn(1f,limit)
        val pivot=focus-center
        val shift=Offset(x,y)+delta+(pivot-Offset(x,y))*(1-next/scale)
        x=shift.x.coerceIn(-horizontal(next),horizontal(next))
        y=shift.y.coerceIn(-vertical(next),vertical(next))
        scale=next
    }

    fun toggle(at: Offset=center)=zoomTo(if(zoomed) 1f else doubleTapScale,at)

    fun zoomTo(value: Float,at: Offset=center) {
        val next=value.coerceIn(1f,limit)
        val start=Offset(x,y)
        animateTo(next,start+(at-center-start)*(1-next/scale))
    }

    // Bring a result into view without resetting the reader's chosen text size.
    fun reveal(fractionX: Float,fractionY: Float) {
        if(!zoomed) return
        val end=Offset((.5f-fractionX)*fittedWidth*scale,(.5f-fractionY)*fittedHeight*scale)
        if(abs(end.x-x)>width*.36f || abs(end.y-y)>height*.36f) animateTo(scale,end)
    }

    private fun animateTo(next: Float,end: Offset) {
        stop()
        val start=Offset(x,y)
        val startScale=scale
        val toX=end.x.coerceIn(-horizontal(next),horizontal(next))
        val toY=end.y.coerceIn(-vertical(next),vertical(next))
        motion=scope.launch {
            // One clock keeps the point under the finger still for the whole motion.
            animate(0f,1f,animationSpec=touch) {t,_->
                scale=lerp(startScale,next,t)
                x=lerp(start.x,toX,t)
                y=lerp(start.y,toY,t)
            }
        }
    }

    fun fling(velocity: Velocity) {
        if(!zoomed || velocity==Velocity.Zero) return
        stop()
        inertia=true
        motion=scope.launch {
            // Hitting a side should not stop the other axis.
            launch {glide(x,velocity.x,horizontal(scale)) {x=it}}
            launch {glide(y,velocity.y,vertical(scale)) {y=it}}
        }
    }

    private suspend fun glide(start: Float,speed: Float,bound: Float,move: (Float)->Unit) {
        if(abs(speed)<50 || bound<=0) return
        AnimationState(start,speed).animateDecay(decay) {
            move(value.coerceIn(-bound,bound))
            if(abs(value)>bound) cancelAnimation()
        }
    }

    fun pullBy(dy: Float) {pull+=dy}

    fun settlePull(speed: Float,dismiss: (()->Unit)?) {
        stop()
        val leave=dismiss!=null && shouldDismiss(pull,speed,height)
        val destination=if(leave) height*pull.sign else 0f
        motion=scope.launch {
            animate(pull,destination,speed,animationSpec=touch) {position,_->pull=position}
            if(leave) dismiss?.invoke()
        }
    }

    companion object {
        private val touch=spring<Float>(stiffness=800f,visibilityThreshold=.0005f)
        fun shouldDismiss(pull: Float,speed: Float,height: Int): Boolean {
            val projected=(pull+speed*.13f)*pull.sign
            return abs(pull)>.025f*height && projected>.2f*height
        }
    }
}

internal fun Modifier.zoomLayer(zoom: PreviewZoom)=graphicsLayer {
    scaleX=zoom.scale*(1f-zoom.pullFraction*.25f)
    scaleY=scaleX
    translationX=zoom.x
    translationY=zoom.y+zoom.pull
}

internal fun Modifier.previewGestures(zoom: PreviewZoom,onDismiss: (()->Unit)?=null,onTap: ()->Unit)=
    pointerInput(zoom) {
        val tracker=VelocityTracker()
        val doublingDistance=100.dp.toPx()
        awaitEachGesture {
            val down=awaitFirstDown(requireUnconsumed=false)
            if(!trackPress(down,zoom,tracker,null,onDismiss)) return@awaitEachGesture
            val up=currentEvent.changes.first()
            val second=withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
                awaitFirstDown(requireUnconsumed=false)
            }
            when {
                second==null -> onTap()
                second.uptimeMillis-up.uptimeMillis<viewConfiguration.doubleTapMinTimeMillis ||
                    (second.position-up.position).getDistance()>viewConfiguration.touchSlop*10 -> {
                    onTap()
                    if(trackPress(second,zoom,tracker,null,onDismiss)) onTap()
                }
                trackPress(second,zoom,tracker,doublingDistance,onDismiss) -> zoom.toggle(second.position)
            }
        }
    }

/** Return true for a tap. A pinch or a drag owned by the pager cannot become a tap on release. */
private suspend fun AwaitPointerEventScope.trackPress(
    down: PointerInputChange,zoom: PreviewZoom,tracker: VelocityTracker,quickZoomDistance: Float?,dismiss: (()->Unit)?,
): Boolean {
    val braking=zoom.flinging
    zoom.stop()
    tracker.resetTracking()
    tracker.addPosition(down.uptimeMillis,down.position)
    var distance=Offset.Zero
    var scale=1f
    var dragging=false
    var pulling=zoom.pull!=0f
    var pinched=false
    var panned=false
    var fingers=1
    var quick=quickZoomDistance
    val slop=viewConfiguration.touchSlop
    var lost=false
    do {
        val event=awaitPointerEvent()
        if(event.changes.any {it.isConsumed}) {lost=true;break}
        val pressed=event.changes.count {it.pressed}
        if(pressed==0) break
        val delta=event.calculatePan()
        val factor=event.calculateZoom()
        if(pressed>1) {
            pinched=true
            quick=null
            if(pulling) {zoom.pullBy(-zoom.pull);pulling=false}
        }
        if(!dragging) {
            distance+=delta
            scale*=factor
            val spread=abs(scale-1f)*event.calculateCentroidSize(useCurrent=false)
            if(distance.getDistance()>slop || spread>slop) {
                dragging=true
                val vertical=abs(distance.y)>abs(distance.x)
                if(!vertical) quick=null
                pulling=pulling || (vertical && !pinched && quick==null && dismiss!=null && !zoom.zoomed)
            }
        }
        val claim=pressed>1 || dragging && (pulling || quick!=null || zoom.canPan(delta))
        if(claim) {
            if(dragging && (delta!=Offset.Zero || factor!=1f)) {
                when {
                    pulling -> zoom.pullBy(delta.y)
                    quick!=null -> zoom.transform(down.position,Offset.Zero,2f.pow(delta.y/quick))
                    else -> {
                        zoom.transform(event.calculateCentroid(useCurrent=false),delta,factor)
                        panned=true
                    }
                }
            }
            event.changes.forEach {if(it.positionChanged()) it.consume()}
        } else if(awaitPointerEvent(PointerEventPass.Final).changes.any {it.isConsumed}) {
            lost=true
            break
        }
        if(fingers!=pressed) {
            tracker.resetTracking()
            fingers=pressed
        }
        tracker.addPosition(event.changes.first().uptimeMillis,event.calculateCentroid())
    } while(true)
    val up=currentEvent.changes.first()
    // No move events arrive while a finger rests. Don't reuse stale velocity on release.
    val held=up.uptimeMillis-up.previousUptimeMillis>60
    val velocity=if(lost || fingers!=1 || held) Velocity.Zero else tracker.calculateVelocity()
    if(pulling) zoom.settlePull(velocity.y,if(lost || !dragging) null else dismiss)
    else if(panned) zoom.fling(velocity)
    return !braking && !down.isConsumed && !lost && !dragging && !pinched && !pulling && up.id==down.id &&
        (up.position-down.position).getDistance()<=slop
}
