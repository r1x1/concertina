package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun WorkspaceActions(
    title: String,
    server: String,
    pane: Boolean,
    controlled: Boolean,
    ready: Boolean,
    dimensions: Pair<Int, Int>?,
    onControl: () -> Unit,
    onPaste: () -> Boolean,
    onImage: () -> Unit,
    onFile: () -> Unit,
    onCopy: () -> Unit,
    onServers: () -> Unit,
    onPreferences: () -> Unit,
    onForwards: () -> Unit,
    onBrowser: (() -> Unit)?,
    onDismiss: () -> Unit,
    onClosePane: (() -> Unit)?,
    programResume: ProgramResumeStatus?,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainer,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.outline) },
    ) {
        SheetNoticeHost()
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        title,
                        style = SettingsType.title.copy(fontSize = 18.sp, lineHeight = 24.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val context = listOfNotNull(
                        server.takeIf { it.isNotBlank() },
                        dimensions?.takeIf { pane }?.let { (cols, rows) -> "$cols × $rows" },
                    ).joinToString(" · ")
                    if (context.isNotBlank()) {
                        Text(
                            context,
                            style = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 18.sp),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceContainerHigh)
                        .border(1.dp, colors.outline.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onPreferences)
                        .semantics { contentDescription = "Preferences" },
                    contentAlignment = Alignment.Center,
                ) {
                    ChromeSymbol(ChromeIcon.SETTINGS, Modifier.size(19.dp), colors.onSurface)
                }
            }
            if (pane) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SheetQuickTile(ChromeIcon.PASTE, "Paste", "Paste", controlled, Modifier.weight(1f)) {
                        onDismiss(); onPaste()
                    }
                    SheetQuickTile(ChromeIcon.IMAGE, "Image", "Attach image", controlled, Modifier.weight(1f)) {
                        onDismiss(); onImage()
                    }
                    SheetQuickTile(ChromeIcon.FILE, "File", "Attach file", controlled, Modifier.weight(1f)) {
                        onDismiss(); onFile()
                    }
                    SheetQuickTile(ChromeIcon.COPY, "Copy", "Copy viewport", true, Modifier.weight(1f)) {
                        onCopy(); onDismiss()
                    }
                }
                HorizontalDivider(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = colors.outline.copy(alpha = 0.4f),
                )
                SheetActionRow(
                    label = if (controlled) "Release control" else "Take control",
                    icon = ChromeIcon.POINTER,
                    enabled = ready,
                ) {
                    onDismiss(); onControl()
                }
                if (programResume != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceContainerHigh.copy(alpha = 0.7f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            programResume.summary(),
                            style = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 18.sp),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            } else {
                HorizontalDivider(
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    color = colors.outline.copy(alpha = 0.4f),
                )
            }
            if (onBrowser != null) {
                SheetActionRow("Workspace browser", ChromeIcon.GRID, onClick = onBrowser)
            }
            SheetActionRow("Servers", ChromeIcon.SERVER, onClick = onServers)
            SheetActionRow("Port forwarding", ChromeIcon.RIGHT, onClick = onForwards)
            if (pane && onClosePane != null) {
                HorizontalDivider(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = colors.outline.copy(alpha = 0.4f),
                )
                SheetActionRow("Close pane", ChromeIcon.CLOSE, enabled = ready, destructive = true) {
                    onDismiss(); onClosePane()
                }
            }
        }
    }
}

@Composable private fun SheetQuickTile(
    icon: ChromeIcon,
    label: String,
    description: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val contentAlpha = if (enabled) 1f else 0.36f
    Column(
        modifier
            .height(64.dp)
            .clip(shape)
            .background(colors.surfaceContainerHigh.copy(alpha = if (enabled) 0.9f else 0.45f))
            .border(1.dp, colors.outline.copy(alpha = if (enabled) 0.45f else 0.25f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ChromeSymbol(icon, Modifier.size(19.dp), colors.onSurface.copy(alpha = contentAlpha))
        Text(
            label,
            style = SettingsType.detail.copy(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
            color = colors.onSurface.copy(alpha = contentAlpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable private fun SheetActionRow(
    label: String,
    icon: ChromeIcon,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tint = (if (destructive) colors.error else colors.onSurface).copy(alpha = if (enabled) 1f else 0.38f)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ChromeSymbol(icon, Modifier.size(20.dp), if (destructive) tint else tint.copy(alpha = if (enabled) 0.8f else 0.38f))
        Text(label, style = SettingsType.row, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun ProgramResumeStatus.summary(): String {
    val description = when (state) {
        "ready" -> "Ready to resume"
        "blocked" -> when (reason) {
            "no_rule" -> "No matching resume rule"
            "dir_not_allowed" -> "Working directory is outside the resume rule"
            "flag_not_listed", "flag_value", "flags_differ" -> "Launch flags differ from the resume rule"
            "program_differs" -> "The resume rule specifies a different program"
            "wrapped" -> "Program started through a wrapper"
            "launch_unreadable" -> "Rex couldn’t read the launch arguments"
            "config_incomplete" -> "Rex couldn’t load its configuration"
            else -> "Rex declined the resume command"
        }
        "none" -> "No resume record"
        "notSelected" -> "No program selected to resume"
        else -> "Resume status unavailable"
    }
    return listOf(program, description).filter(String::isNotBlank).joinToString(" · ")
}
