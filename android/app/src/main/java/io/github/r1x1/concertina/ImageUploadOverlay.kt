package io.github.r1x1.concertina

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt

internal fun formatTransferBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / kb)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / mb)
        else -> String.format(Locale.US, "%.2f GB", bytes / gb)
    }
}

internal fun formatTransferProgress(transferred: Long, total: Long): String {
    if (total <= 0L) return if (transferred > 0L) formatTransferBytes(transferred) else ""
    val clamped = transferred.coerceIn(0L, total)
    return "${formatTransferBytes(clamped)} / ${formatTransferBytes(total)}"
}

@Composable internal fun ImageUploadOverlay(
    status: ImageUploadStatus,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    retryable: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val failed = status.phase == ImagePhase.FAILED
    val success = status.phase == ImagePhase.SUCCESS
    val multipleFiles = status.totalFiles > 1
    val uploading = status.phase == ImagePhase.UPLOADING && status.progress > 0f
    val ringColor by animateColorAsState(
        when {
            failed -> scheme.error
            success -> workspaceConnectedColor()
            else -> scheme.primary
        },
        tween(150),
        label = "Upload ring color",
    )
    val titleColor by animateColorAsState(
        if (failed) scheme.error else scheme.onSurface, tween(150), label = "Upload text color",
    )
    val title = when (status.phase) {
        ImagePhase.PREPARING -> "Preparing file"
        ImagePhase.UPLOADING -> if (multipleFiles) "Uploading · ${status.fileNumber} of ${status.totalFiles}" else "Uploading file"
        ImagePhase.FINISHING -> "Finishing upload"
        ImagePhase.SUCCESS -> if (multipleFiles) "${status.totalFiles} files uploaded" else "File uploaded"
        ImagePhase.FAILED -> "Upload failed"
    }
    val cancel: (@Composable () -> Unit)? = if (success || failed) null else {
        {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Cancel file upload" },
            ) { Text("Cancel") }
        }
    }
    val failureActions: (@Composable () -> Unit)? = if (!failed) null else {
        {
            val remaining = status.fileNumber < status.totalFiles
            val dismissLabel = if (remaining) "Cancel remaining uploads" else "Dismiss"
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = 48.dp).semantics {
                    contentDescription = if (remaining) dismissLabel else "Dismiss upload error"
                },
            ) { Text(dismissLabel) }
            if (retryable) {
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Retry") }
            }
        }
    }
    TransferNotice(
        title = title,
        fileName = status.fileName,
        progress = status.progress.takeIf { uploading },
        accent = ringColor,
        modifier = modifier.semantics { paneTitle = "File upload" }
            .animateContentSize(tween(if (failed) FeedbackMillis else 0), alignment = Alignment.BottomEnd),
        cancel = cancel,
        failureActions = failureActions,
        success = success,
        titleColor = titleColor,
    ) {
        val sizeDetail = when {
            status.bytesTotal <= 0L -> ""
            status.phase == ImagePhase.UPLOADING -> formatTransferProgress(status.bytesSent, status.bytesTotal)
            else -> formatTransferBytes(status.bytesTotal)
        }
        val destination = listOf(status.target.label, sizeDetail).filter { it.isNotBlank() }.joinToString(" · ")
        Text(destination, style = SettingsType.detail, color = scheme.onSurfaceVariant)
        if (multipleFiles && !success && status.phase != ImagePhase.UPLOADING) {
            Text("File ${status.fileNumber} of ${status.totalFiles}", style = SettingsType.detail,
                color = scheme.onSurfaceVariant)
        }
        if (failed && status.error.isNotBlank()) {
            Text(
                status.error, Modifier.padding(top = 4.dp),
                style = SettingsType.detail, color = scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable internal fun TransferNotice(
    title: String,
    fileName: String,
    progress: Float?,
    accent: Color,
    modifier: Modifier = Modifier,
    cancel: (@Composable () -> Unit)? = null,
    failureActions: (@Composable () -> Unit)? = null,
    success: Boolean = false,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    details: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val wrapCancel = cancel != null && with(LocalDensity.current) {
            val titleWidth = measurer.measure(title, SettingsType.paneTitle, softWrap = false).size.width
            val percentWidth = if (progress != null) measurer.measure("100%", SettingsType.section).size.width + 8.dp.roundToPx() else 0
            val cancelWidth = maxOf(58.dp.roundToPx(),
                measurer.measure("Cancel", MaterialTheme.typography.labelLarge).size.width + 24.dp.roundToPx())
            NoticeInlineInsets.roundToPx() + titleWidth + percentWidth + cancelWidth > constraints.maxWidth
        }
        NoticeLayout(
            accent = accent,
            icon = {
                if (failureActions != null) ChromeSymbol(ChromeIcon.FILE, Modifier.size(16.dp), accent)
                else TransferProgressRing(progress ?: if (success) 1f else 0f,
                    indeterminate = progress == null && !success, color = accent, success = success)
            },
            inlineAction = if (wrapCancel) null else cancel,
            actions = if (wrapCancel) cancel else failureActions,
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedContent(
                    title, transitionSpec = { transferTextTransition() },
                    label = "Transfer label",
                ) { label ->
                    Text(label, style = SettingsType.paneTitle, color = titleColor)
                }
                if (progress != null) TransferPercentage((progress.coerceIn(0f, 1f) * 100).roundToInt())
            }
            if (fileName.isNotBlank()) {
                Text(fileName, style = SettingsType.detail.copy(fontFamily = MonoUi),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            details()
        }
    }
}

private fun transferTextTransition() =
    fadeIn(tween(FeedbackMillis)) togetherWith fadeOut(tween(DismissMillis))

@Composable internal fun TransferProgressRing(progress: Float, indeterminate: Boolean, color: Color, success: Boolean) {
    val sweep by animateFloatAsState(progress.coerceIn(0f, 1f) * 360f, tween(240), label = "Transfer ring progress")
    val ringWidth by animateFloatAsState(if (success) 1.1f else 2f, tween(180), label = "Transfer ring weight")
    val check by animateFloatAsState(if (success) 1f else 0f, tween(180), label = "Transfer check")
    val rotation = if (indeterminate) rememberInfiniteTransition(label = "Transfer activity").animateFloat(
        0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "Transfer ring rotation",
    ) else rememberUpdatedState(0f)
    Canvas(Modifier.size(14.dp).semantics {
        progressBarRangeInfo = if (indeterminate) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f)
    }) {
        val stroke = ringWidth.dp.toPx(); val inset = stroke / 2
        val origin = androidx.compose.ui.geometry.Offset(inset, inset)
        val extent = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
        drawArc(color.copy(alpha = .14f), 0f, 360f, false, origin, extent, style = Stroke(stroke, cap = StrokeCap.Round))
        drawArc(color, -90f + rotation.value, if (indeterminate) 260f else sweep.coerceAtLeast(2f), false, origin, extent,
            style = Stroke(stroke, cap = StrokeCap.Round))
        if (check > 0f) {
            val u = size.minDimension / 18f
            val mark = androidx.compose.ui.graphics.Path().apply { moveTo(5f * u, 9f * u); lineTo(8f * u, 12f * u); lineTo(13f * u, 6.5f * u) }
            drawPath(mark, color.copy(alpha = check), style = Stroke(1.2f * u, cap = StrokeCap.Round))
        }
    }
}

@Composable internal fun TransferPercentage(percent: Int) {
    // A figure space has the width of a tabular numeral, including at larger font scales.
    val digits = percent.toString().padStart(3, '\u2007')
    Text("$digits%", Modifier.clearAndSetSemantics { contentDescription = "$percent%" },
        style = SettingsType.section.copy(fontFeatureSettings = "tnum"), maxLines = 1)
}
