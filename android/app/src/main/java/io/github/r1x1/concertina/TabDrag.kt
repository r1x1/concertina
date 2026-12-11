package io.github.r1x1.concertina

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation

/** Intercept held moves/up before a child tab's clickable consumes the release. */
internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectTabDrag(
    start: (androidx.compose.ui.geometry.Offset)->Boolean,
    move: (androidx.compose.ui.geometry.Offset)->Unit,
    end: ()->Unit,
    cancel: ()->Unit,
) {
    awaitEachGesture {
        try {
            val down=awaitFirstDown(requireUnconsumed=false)
            val held=awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if(!start(held.position)) return@awaitEachGesture
            held.consume()
            while(true) {
                val event=awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                val change=event.changes.firstOrNull {it.id==held.id}
                if(change==null || change.isConsumed || event.changes.any {it.id!=held.id && it.pressed}) {cancel();break}
                val delta=change.position-change.previousPosition
                change.consume()
                if(delta!=androidx.compose.ui.geometry.Offset.Zero) move(delta)
                if(!change.pressed) {end();break}
            }
        } catch(error: kotlinx.coroutines.CancellationException) {cancel();throw error}
    }
}
