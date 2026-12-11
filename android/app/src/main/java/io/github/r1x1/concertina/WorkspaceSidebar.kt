package io.github.r1x1.concertina

import android.view.MotionEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal fun TextStyle.forWorkspaceSidebar(): TextStyle =
    copy(fontSize = (fontSize.value - 1).sp, lineHeight = (lineHeight.value - 1).sp)

internal fun workspacePaneCountLabel(count: Int): String = if (count == 1) "1 pane" else "$count panes"

@Composable internal fun WorkspaceRowDetails(count: String?, status: SessionRowStatus) {
    val hasStatus = status.label.isNotBlank() || status.busy
    if (count == null && !hasStatus) return

    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val detail = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 17.sp).forWorkspaceSidebar()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (count != null) {
            Text(count, style = detail, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (hasStatus) {
            val statusColor = workspaceStatusColor(status.state, status.terminalProgress)
            val highlighted = status.state == ActivityState.BLOCKED || status.state == ActivityState.ERROR || status.unread > 0
            Row(
                Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                CalmStatusDot(statusColor, pulsing = status.busy && status.progress == null, size = 6.dp)
                Text(
                    status.label.ifBlank { "Working" },
                    style = detail.copy(fontWeight = if (highlighted) FontWeight.Medium else FontWeight.Normal),
                    color = if (highlighted || status.state == ActivityState.WORKING) statusColor else muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal class WorkspaceMenuPress {
    private var downPosition: Offset? = null
    private var coordinates: LayoutCoordinates? = null
    var anchor by mutableStateOf<Offset?>(null)
        private set

    fun capture() {
        anchor = downPosition ?: coordinates?.takeIf { it.isAttached }?.let {
            it.localToScreen(Offset(it.size.width / 2f, it.size.height / 2f))
        }
        downPosition = null
    }

    fun clearAnchor() {
        anchor = null
    }

    fun observe(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> downPosition = Offset(event.rawX, event.rawY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> downPosition = null
        }
    }

    fun position(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
    }
}

internal fun Modifier.observeWorkspaceMenuPress(press: WorkspaceMenuPress?): Modifier =
    if (press == null) this else onGloballyPositioned(press::position).motionEventSpy(press::observe)

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun WorkspacePaneRow(
    title: String,
    program: ProgramIdentity,
    status: PaneTileStatus,
    directory: String,
    current: Boolean,
    placement: PanePlacement?,
    enabled: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val statusColor = workspaceStatusColor(status.state, status.terminalProgress)
    val statusText = status.label.ifBlank {
        when {
            status.busy -> "Working"
            status.state != ActivityState.IDLE -> status.state?.label.orEmpty()
            else -> ""
        }
    }
    val placementText = when {
        placement?.minimized == true -> "Minimized"
        placement?.floating == true -> "Floating"
        else -> ""
    }
    val foreground = if (current) colors.onPrimaryContainer else colors.onSurface
    val muted = if (current) foreground.copy(alpha = 0.86f) else colors.onSurfaceVariant
    val detail = SettingsType.detail.copy(fontSize = 12.sp, lineHeight = 16.sp).forWorkspaceSidebar()
    var titleEndInset by remember { mutableIntStateOf(0) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(if (current) colors.primaryContainer else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .combinedClickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = "Open $title",
                    onLongClickLabel = "Pane actions".takeIf { onLongClick != null },
                    onLongClick = onLongClick,
                    onClick = onOpen,
                )
                .semantics { selected = current }
                .heightIn(min = 48.dp)
                .padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProgramIcon(program, Modifier.size(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = SettingsType.row.copy(fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal).forWorkspaceSidebar(),
                    color = foreground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { layout ->
                        titleEndInset = if (layout.isLineEllipsized(0)) {
                            val inset = if (layout.layoutInput.layoutDirection == LayoutDirection.Ltr) {
                                layout.size.width - layout.getLineRight(0)
                            } else layout.getLineLeft(0)
                            inset.roundToInt().coerceAtLeast(0)
                        } else 0
                    },
                )
                if (directory.isNotBlank() || statusText.isNotBlank() || placementText.isNotBlank() || status.unread > 0) {
                    Row(
                        Modifier.fillMaxWidth().layout { measurable, constraints ->
                            // An ellipsis can leave unused space at the end of the title's text box.
                            val inset = titleEndInset.coerceAtMost(constraints.maxWidth)
                            val details = measurable.measure(constraints.offset(horizontal = -inset))
                            layout(details.width + inset, details.height) { details.placeRelative(0, 0) }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (directory.isNotBlank()) {
                            Text(
                                directory,
                                Modifier.weight(1f),
                                style = detail.copy(fontFamily = MonoUi),
                                color = muted,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                        } else Spacer(Modifier.weight(1f))
                        if (placementText.isNotBlank()) Text(placementText, style = detail, color = muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (status.unread > 0) Text("${status.unread} unread", style = detail, color = colors.error,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (statusText.isNotBlank()) Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CalmStatusDot(statusColor, pulsing = status.busy && status.progress == null, size = 6.dp)
                            Text(statusText, style = detail, color = statusColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        actions?.invoke()
    }
}
