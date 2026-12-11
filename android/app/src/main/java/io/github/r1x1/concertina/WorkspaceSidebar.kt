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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun TextStyle.forWorkspaceSidebar(sidebar: Boolean = true): TextStyle =
    if (sidebar) copy(fontSize = (fontSize.value - 1).sp, lineHeight = (lineHeight.value - 1).sp) else this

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

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun WorkspaceMetadataRow(
    sidebar: Boolean,
    spacing: Dp,
    content: @Composable RowScope.() -> Unit,
) {
    if (sidebar) Row(horizontalArrangement = Arrangement.spacedBy(spacing), content = content)
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        content()
    }
}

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
                )
                if (directory.isNotBlank() || statusText.isNotBlank() || placementText.isNotBlank() || status.unread > 0) {
                    Row(
                        Modifier.fillMaxWidth(),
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
