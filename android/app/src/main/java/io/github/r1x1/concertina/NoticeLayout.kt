package io.github.r1x1.concertina

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal object NoticeType {
    // The bundled variable font defaults to weight 200.
    private val body = FontFamily(
        Font(R.font.source_sans_3, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(430))),
    )
    val title = TextStyle(fontFamily = PaneSans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp)
    val detail = TextStyle(fontFamily = body, fontSize = 14.sp, lineHeight = 18.sp)
    val mono = TextStyle(fontFamily = PaneMono, fontSize = 13.sp, lineHeight = 18.sp)
    val action = title.copy(fontSize = 15.sp)
}

@Composable internal fun NoticeSurface(
    modifier: Modifier,
    countdown: (() -> Float)? = null,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .72f)),
        shadowElevation = 5.dp,
    ) {
        if (countdown == null) content() else Column {
            content()
            Canvas(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).height(2.dp)) {
                val radius = CornerRadius(size.height / 2f)
                drawRoundRect(colors.outlineVariant.copy(alpha = .55f), cornerRadius = radius)
                drawRoundRect(colors.primary.copy(alpha = .8f),
                    size = Size(size.width * countdown().coerceIn(0f, 1f), size.height), cornerRadius = radius)
            }
        }
    }
}

/** Keep the hit area at least 48 dp tall even when the visible button is smaller. */
@Composable internal fun NoticeAction(
    label: String,
    primary: Boolean = false,
    enabled: Boolean = true,
    description: String? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val fill = when {
        !primary -> Color.Transparent
        enabled -> colors.primary
        else -> colors.onSurface.copy(alpha = .12f)
    }
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp).semantics { if (description != null) contentDescription = description },
        shape = shape,
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(label, Modifier.background(fill, shape).padding(horizontal = if (primary) 12.dp else 8.dp, vertical = 8.dp),
            style = NoticeType.action, color = if (enabled && primary) colors.onPrimary else LocalContentColor.current)
    }
}

@Composable internal fun NoticeLayout(
    accent: Color,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val wide = LocalNoticeFillsWidth.current || !compact
    val frame = if (wide) modifier.fillMaxWidth() else modifier
    Layout(
        modifier = frame.padding(horizontal = 14.dp, vertical = 10.dp),
        content = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Center beside short messages, and stay near the heading for longer ones.
                val maxOffset = with(LocalDensity.current) { 13.dp.roundToPx() }
                val badgeAlignment = Alignment.Vertical { size, space -> minOf((space - size) / 2, maxOffset) }
                Box(Modifier.align(badgeAlignment).size(34.dp).background(accent.copy(alpha = .13f), CircleShape),
                    contentAlignment = Alignment.Center) { icon() }
                Column(Modifier.align(Alignment.CenterVertically), verticalArrangement = Arrangement.spacedBy(2.dp),
                    content = content)
            }
            if (actions != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) { actions() }
            }
        },
    ) { children, constraints ->
        // Measure at natural width first so actions never squeeze or truncate the message.
        val available = constraints.copy(minWidth = 0, minHeight = 0)
        val message = children.first().measure(available)
        val buttons = children.getOrNull(1)?.measure(available)
        val gap = 8.dp.roundToPx()
        val rowWidth = message.width + (buttons?.let { it.width + gap } ?: 0)
        val width = constraints.constrainWidth(rowWidth)
        val stacked = rowWidth > width
        val height = when {
            buttons == null -> message.height
            stacked -> message.height + gap + buttons.height
            else -> maxOf(message.height, buttons.height)
        }
        layout(width, constraints.constrainHeight(height)) {
            message.placeRelative(0, if (stacked) 0 else (height - message.height) / 2)
            if (buttons != null) {
                buttons.placeRelative(width - buttons.width,
                    if (stacked) height - buttons.height else (height - buttons.height) / 2)
            }
        }
    }
}
