package io.github.r1x1.concertina

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun PaneMapPreview(
    program: ProgramIdentity, title: String, screen: TerminalScreen?, active: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val ink = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant
    val palette = LocalTerminalPalette.current
    Column(Modifier.fillMaxSize().clearAndSetSemantics {}.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProgramIcon(program, Modifier.size(16.dp), ink)
            Text(title, Modifier.weight(1f), color = ink, fontFamily = PaneSans, fontSize = 14.sp,
                lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (active) CalmStatusDot(scheme.primary, pulsing = false, size = 6.dp)
        }
        if (screen == null) return@Column
        // Draw runs of cells from the latest frame, without rendering miniature text or images.
        Canvas(Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp)) {
            val step = 6.dp.toPx()
            val rows = minOf(screen.rows, (size.height / step).toInt())
            val unit = size.width / screen.columns
            for (row in 0 until rows) {
                val cells = screen.lines[row * screen.rows / rows]
                var start = 0
                var end = 0
                var color = 0
                fun drawRun() {
                    if (end <= start) return
                    val tint = if (color == palette.foreground) ink.copy(alpha = .64f) else Color(color)
                    val y = (row + .5f) * step
                    drawLine(tint, Offset(start * unit, y), Offset(end * unit, y), 2.5.dp.toPx(),
                        StrokeCap.Round, alpha = if (active) .9f else .6f)
                }
                for (cell in cells) {
                    if (cell.width == 0 || cell.text.isBlank()) continue
                    val next = palette.foreground(cell)
                    if (cell.x != end || next != color) {
                        drawRun()
                        start = cell.x
                        color = next
                    }
                    end = cell.x + cell.width
                }
                drawRun()
            }
        }
    }
}
