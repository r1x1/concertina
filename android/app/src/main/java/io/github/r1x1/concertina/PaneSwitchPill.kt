package io.github.r1x1.concertina

import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

internal enum class PaneSwitchPhase { DRAGGING, PENDING, ARRIVED }

internal data class PaneSwitchTrack(
    val slots: Int,
    val active: Int,
    val before: Boolean = false,
    val after: Boolean = false,
    val fraction: Float? = null,
)

internal fun paneSwitchTrack(index: Int, count: Int): PaneSwitchTrack {
    val size = count.coerceAtLeast(1)
    val position = index.coerceIn(0, size - 1)
    if (size <= 7) return PaneSwitchTrack(size, position)
    if (size > 25) return PaneSwitchTrack(0, 0, fraction = position.toFloat() / (size - 1))
    val start = (position - 3).coerceIn(0, size - 7)
    return PaneSwitchTrack(7, position - start, before = start > 0, after = start + 7 < size)
}

private enum class SwitchLevel(val label: String, val icon: ChromeIcon) {
    SESSION("Session", ChromeIcon.SERVER), TAB("Tab", ChromeIcon.TAB), PANE("Pane", ChromeIcon.SPLIT),
}

private data class SwitchCoordinate(val level: SwitchLevel, val name: String, val index: Int, val total: Int) {
    val text: String get() = "${index + 1}/$total"
    val description: String get() = "${level.label} ${index + 1} of $total, $name"
}

private val SwipeNeighbor.switchLevel: SwitchLevel
    get() = when { crossesSession -> SwitchLevel.SESSION; crossesTab || tab.panes.size == 1 -> SwitchLevel.TAB; else -> SwitchLevel.PANE }

private fun SwipeNeighbor.coordinates() = buildList {
    val showSession = session != null && (session.totalSessions > 1 || crossesSession)
    if (session != null && showSession) add(SwitchCoordinate(SwitchLevel.SESSION, session.label, session.index, session.totalSessions))
    if (tab.totalTabs > 1 || showSession || crossesTab || tab.panes.size == 1) add(SwitchCoordinate(SwitchLevel.TAB, tab.label, tab.index, tab.totalTabs))
    if (tab.panes.size > 1) add(SwitchCoordinate(SwitchLevel.PANE, pane.title, paneIndexInTab, tab.panes.size))
}

@Composable internal fun PaneSwitchPill(
    target: SwipeNeighbor,
    phase: PaneSwitchPhase,
    direction: Int = 0,
    armed: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val palette = LocalTerminalPalette.current
    val surface = lerp(colors.surfaceContainer, colors.surfaceContainerHigh, .4f)
    val cyan = Color(palette.ansi[if (palette.dark) 14 else 6])
    val tint = cyan.copy(alpha = .12f).compositeOver(surface)
    // Custom terminal themes can have very little contrast between cyan and a raised surface.
    val accent = if (contrastRatio(cyan, tint) >= 4.5f) cyan else colors.onSurface
    val stacked = LocalDensity.current.fontScale > 1.25f
    val level = target.switchLevel
    val coordinates = target.coordinates()
    val changed = coordinates.firstOrNull { it.level == level } ?: coordinates.last()
    val description = when (phase) {
        PaneSwitchPhase.DRAGGING -> "Switch to"
        PaneSwitchPhase.PENDING -> "Switching to"
        PaneSwitchPhase.ARRIVED -> "Switched to"
    }
    Surface(
        modifier = Modifier.width(if (stacked) 360.dp else 286.dp).semantics(mergeDescendants = true) {
            contentDescription = "$description ${changed.level.label.lowercase(Locale.ROOT)} ${changed.name}"
            stateDescription = (listOf(changed) + coordinates.filter { it.level != changed.level }).joinToString(", ") { it.description }
            if (phase == PaneSwitchPhase.ARRIVED) liveRegion = LiveRegionMode.Polite
        },
        shape = RoundedCornerShape(16.dp), color = surface,
        border = BorderStroke(1.dp, lerp(colors.outline, colors.onSurface, .21f)), shadowElevation = 6.dp,
    ) {
        Column(Modifier.animateContentSize(tween(FeedbackMillis)).padding(5.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            for (tier in coordinates) key(tier.level) {
                SwitchRow(tier, tier == changed, armed, accent, direction, stacked)
            }
        }
    }
}

private fun contrastRatio(first: Color, second: Color): Float {
    val a = first.luminance() + .05f
    val b = second.luminance() + .05f
    return maxOf(a, b) / minOf(a, b)
}

@Composable private fun SwitchRow(
    tier: SwitchCoordinate, active: Boolean, armed: Boolean, accent: Color, direction: Int, stacked: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val targetInk = if (active && armed) accent else colors.onSurfaceVariant
    val ink by animateColorAsState(
        targetInk, tween(FeedbackMillis), label = "Switch accent",
    )
    val highlight by animateColorAsState(
        targetInk.copy(alpha = if (active) .12f else 0f), tween(FeedbackMillis), label = "Switch highlight",
    )
    Row(
        Modifier.fillMaxWidth().background(highlight, RoundedCornerShape(11.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        ChromeSymbol(tier.level.icon, Modifier.size(18.dp), ink)
        if (stacked) {
            Column(Modifier.weight(1f)) {
                SwitchLabel(tier.level, ink, active)
                SwitchName(tier.name, direction, active)
            }
        } else {
            SwitchLabel(tier.level, ink, active, Modifier.width(47.dp * LocalDensity.current.fontScale))
            SwitchName(tier.name, direction, active, Modifier.weight(1f))
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SwitchValue(tier.text, direction) { value -> SwitchCount(value, ink, active) }
            SwitchTrack(tier, ink)
        }
    }
}

@Composable private fun SwitchLabel(level: SwitchLevel, ink: Color, active: Boolean, modifier: Modifier = Modifier) {
    Text(level.label, modifier, color = ink, maxLines = 1,
        style = SettingsType.section.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal))
}

@Composable private fun SwitchName(name: String, direction: Int, active: Boolean, modifier: Modifier = Modifier) {
    SwitchValue(name, direction, modifier) { title ->
        Text(title, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = SettingsType.paneTitle.copy(fontSize = if (active) 16.sp else 15.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium))
    }
}

@Composable private fun SwitchValue(value: String, direction: Int, modifier: Modifier = Modifier,
    content: @Composable (String) -> Unit) {
    val step = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -direction else direction
    AnimatedContent(targetState = value, modifier = modifier, transitionSpec = {
        ((fadeIn(tween(FeedbackMillis)) + slideInHorizontally(tween(FeedbackMillis)) { it / 5 * step }) togetherWith
            (fadeOut(tween(DismissMillis)) + slideOutHorizontally(tween(DismissMillis)) { -it / 5 * step })).using(null)
    }, label = "Switch value") { content(it) }
}

@Composable private fun SwitchCount(value: String, ink: Color, active: Boolean) {
    val colors = MaterialTheme.colorScheme
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val count = buildAnnotatedString {
        if (rtl) append('\u2066')
        withStyle(SpanStyle(color = if (active) ink else colors.onSurface)) { append(value.substringBefore('/')) }
        append('/')
        append(value.substringAfter('/'))
        if (rtl) append('\u2069')
    }
    Text(count, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false,
        style = SettingsType.detail.copy(fontFamily = MonoUi, fontSize = 12.sp, lineHeight = 16.sp,
            fontFeatureSettings = "tnum", letterSpacing = .5.sp))
}

@Composable private fun SwitchTrack(tier: SwitchCoordinate, color: Color) {
    val track = paneSwitchTrack(tier.index, tier.total)
    val inactive = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .34f)
    Crossfade(track, Modifier.size(54.dp, 3.dp), tween(FeedbackMillis), label = "Switch track") { shown ->
        DrawSwitchTrack(shown, color, inactive)
    }
}

@Composable private fun DrawSwitchTrack(track: PaneSwitchTrack, color: Color, inactive: Color) {
    Canvas(Modifier.fillMaxSize()) {
        fun segment(x: Float, width: Float, tint: Color) {
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - x - width else x
            drawRoundRect(tint, Offset(left, 0f), Size(width, size.height), CornerRadius(size.height / 2))
        }
        val fraction = track.fraction
        if (fraction != null) {
            val thumb = 10.dp.toPx().coerceAtMost(size.width)
            segment(0f, size.width, inactive)
            segment((size.width - thumb) * fraction, thumb, color)
        } else {
            val gap = 3.dp.toPx()
            val width = (size.width - gap * (track.slots - 1)) / track.slots
            repeat(track.slots) { slot ->
                val clipped = (slot == 0 && track.before) || (slot == track.slots - 1 && track.after)
                val inset = if (clipped) width * .25f else 0f
                segment(slot * (width + gap) + inset, width - 2 * inset, if (slot == track.active) color else inactive)
            }
        }
    }
}
