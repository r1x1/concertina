package io.github.r1x1.concertina

import androidx.compose.foundation.background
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
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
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
    return remember(list, keys) { InlineReorder(ReorderDrag(list), keys) { key, before -> latestMove(key, before) } }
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
    fun moveUp() = order.move(key, order.keys[index - 1])
    fun moveDown() = order.move(key, order.keys.getOrNull(index + 2))
    Row(
        Modifier.fillMaxWidth().then(reorderItem(order.drag, key))
            .then(if (order.drag.id == key) Modifier.background(colors.surfaceContainerHighest) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) { content() }
        Box {
            ReorderHandle(key, colors.onSurfaceVariant, modifier = Modifier.semantics {
                contentDescription = "Reorder $label"
                stateDescription = "Position ${index + 1} of ${order.keys.size}"
                role = Role.Button
                onClick(label = "Show move actions") { order.menuKey = key; true }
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
