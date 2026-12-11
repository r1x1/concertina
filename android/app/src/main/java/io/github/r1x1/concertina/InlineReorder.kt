package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

internal class InlineReorder(
    val drag: ReorderDrag,
    val keys: List<String>,
    private val onMove: (String, String?) -> Boolean,
) {
    var menuKey by mutableStateOf<String?>(null)
    var failed by mutableStateOf(false)
        private set

    fun move(key: String, before: String?): Boolean {
        val moved = onMove(key, before)
        failed = !moved
        return moved
    }

    fun moveOneStep(key: String, step: Int): Boolean {
        val index = keys.indexOf(key)
        val before = if (step < 0) keys[index - 1] else keys.getOrNull(index + 2)
        if (!move(key, before)) return false

        val layout = drag.list.layoutInfo
        val row = layout.visibleItemsInfo.firstOrNull { it.key == key } ?: return true
        val destination = row.index + step
        val neighbor = layout.visibleItemsInfo.firstOrNull { it.index == destination }
        if (step < 0 && (neighbor == null || neighbor.offset < layout.viewportStartOffset)) {
            drag.list.requestScrollToItem(destination)
        } else if (step > 0 && (neighbor == null || neighbor.offset + neighbor.size > layout.viewportEndOffset)) {
            val spaceBelow = (layout.viewportEndOffset - layout.viewportStartOffset - row.size).coerceAtLeast(0)
            drag.list.requestScrollToItem(destination, -spaceBelow)
        }
        return true
    }

    fun <T> displayOrder(items: List<T>, key: (T) -> String): List<T> {
        val order = drag.displayOrder(keys)
        if (order == keys) return items
        val byKey = items.associateBy(key)
        return order.map(byKey::getValue)
    }
}

@Composable internal fun rememberInlineReorder(
    list: LazyListState,
    keys: List<String>,
    onMove: (String, String?) -> Boolean,
): InlineReorder? {
    if (keys.size < 2) return null
    val latestMove by rememberUpdatedState(onMove)
    return remember(list, keys) {
        InlineReorder(ReorderDrag(list, stopAtGroupEdge = true), keys) { key, before -> latestMove(key, before) }
    }
}

@Composable internal fun Modifier.inlineReorderGestures(order: InlineReorder?): Modifier =
    if (order == null) this else reorderGestures(
        order.keys, order.drag, handleOnly = true, handleAtEnd = true,
        onHandleTap = { order.menuKey = it },
        onDrop = { key, before -> order.move(key, before) },
    )

@Composable internal fun LazyItemScope.InlineReorderRow(
    order: InlineReorder?,
    key: String,
    label: String,
    content: @Composable () -> Unit,
) {
    val index = order?.keys?.indexOf(key) ?: -1
    if (order == null || index < 0) {
        content()
        return
    }
    val colors = MaterialTheme.colorScheme
    val canMoveUp = index > 0
    val canMoveDown = index < order.keys.lastIndex
    fun moveUp() = order.moveOneStep(key, -1)
    fun moveDown() = order.moveOneStep(key, 1)
    Row(
        Modifier.fillMaxWidth().then(reorderItem(order.drag, key))
            .then(if (order.drag.id == key) Modifier.background(colors.surfaceContainerHighest) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) { content() }
        Box {
            ReorderHandle(key, colors.onSurfaceVariant, modifier = Modifier
                .clickable(role = Role.Button, onClickLabel = "Show move actions") { order.menuKey = key }
                .semantics {
                    contentDescription = "Reorder $label"
                    stateDescription = "Position ${index + 1} of ${order.keys.size}"
                    customActions = buildList {
                        if (canMoveUp) add(CustomAccessibilityAction("Move up", ::moveUp))
                        if (canMoveDown) add(CustomAccessibilityAction("Move down", ::moveDown))
                    }
                })
            RaisedDropdownMenu(order.menuKey == key, onDismissRequest = { order.menuKey = null }) {
                if (canMoveUp) MenuAction("Move up", ChromeIcon.UP) {
                    order.menuKey = null
                    moveUp()
                }
                if (canMoveDown) MenuAction("Move down", ChromeIcon.DOWN) {
                    order.menuKey = null
                    moveDown()
                }
            }
        }
    }
}
