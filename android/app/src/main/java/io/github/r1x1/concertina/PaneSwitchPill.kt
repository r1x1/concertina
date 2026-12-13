package io.github.r1x1.concertina

import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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

private val SwitchPillWidth = 176.dp

@Composable internal fun PaneSwitchPill(
    target: SwipeNeighbor,
    phase: PaneSwitchPhase,
    direction: Int = 0,
    morphDirection: Int = 0,
    armed: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val accent by animateColorAsState(if (armed) colors.primary else colors.onSurfaceVariant, tween(FeedbackMillis), label = "Switch accent")
    val border by animateColorAsState(if (armed) colors.primary.copy(alpha = .72f) else colors.outline.copy(alpha = .62f),
        tween(FeedbackMillis), label = "Switch border")
    val density = LocalDensity.current
    val compact = density.fontScale >= 1.35f || with(density) { LocalWindowInfo.current.containerSize.width.toDp() } < 340.dp
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val level = target.switchLevel
    val coordinates = target.coordinates()
    val changed = coordinates.firstOrNull { it.level == level } ?: coordinates.last()
    val description = when (phase) {
        PaneSwitchPhase.DRAGGING -> "Switch to"
        PaneSwitchPhase.PENDING -> "Switching to"
        PaneSwitchPhase.ARRIVED -> "Switched to"
    }
    val pillWidth = when (level) {
        SwitchLevel.PANE -> SwitchPillWidth
        SwitchLevel.TAB -> if (density.fontScale > 1.3f) 244.dp else SwitchPillWidth
        SwitchLevel.SESSION -> if (density.fontScale > 1.3f) 272.dp else 224.dp
    }
    Surface(
        modifier = Modifier.width(pillWidth).semantics(mergeDescendants = true) {
            contentDescription = "$description ${changed.level.label.lowercase(Locale.ROOT)} ${changed.name}"
            stateDescription = (listOf(changed) + coordinates.filter { it.level != changed.level }).joinToString(", ") { it.description }
            if (phase == PaneSwitchPhase.ARRIVED) liveRegion = LiveRegionMode.Polite
        },
        shape = RoundedCornerShape(14.dp), color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, border), shadowElevation = 6.dp,
    ) {
        if (level != SwitchLevel.PANE) {
            NavigationPillContent(target, changed, accent, morphDirection, rtl)
            return@Surface
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Absolute.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(24.dp).clip(RoundedCornerShape(7.dp)).background(accent.copy(alpha = .16f)),
                    contentAlignment = Alignment.Center) {
                    ProgramIcon(target.pane.program, Modifier.size(14.dp))
                }
                SwitchValue(changed.name, morphDirection, Modifier.weight(1f)) { title ->
                    Text(title, style = SettingsType.paneTitle.copy(fontSize = 14.sp, lineHeight = 19.sp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurface)
                }
                Box(Modifier.size(15.dp), contentAlignment = Alignment.Center) {
                    if (direction != 0) ChromeSymbol(
                        if ((direction > 0) != rtl) ChromeIcon.RIGHT else ChromeIcon.LEFT, Modifier.size(15.dp), accent)
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                for (tier in coordinates) key(tier.level) {
                    val active = tier.level == level
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (compact) ChromeSymbol(tier.level.icon, Modifier.size(12.dp), if (active) accent else colors.onSurfaceVariant)
                        else Text(tier.level.label, Modifier.width(56.dp).padding(start = (tier.level.ordinal * 4).dp),
                            style = SettingsType.detail.copy(fontSize = 12.sp, lineHeight = 16.sp),
                            color = if (active) colors.onSurface else colors.onSurfaceVariant, maxLines = 1)
                        Box(Modifier.weight(1f)) {
                            SwitchTrack(tier, color = if (active) accent else colors.onSurfaceVariant,
                                width = if (compact) 48.dp else 56.dp)
                        }
                        SwitchValue(tier.text, morphDirection) { value -> SwitchCount(value, active, rtl) }
                    }
                }
            }
        }
    }
}

@Composable private fun NavigationPillContent(
    target: SwipeNeighbor,
    changed: SwitchCoordinate,
    accent: Color,
    direction: Int,
    rtl: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val session = changed.level == SwitchLevel.SESSION
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (session) ChromeSymbol(ChromeIcon.SERVER, Modifier.size(18.dp), accent)
            else ProgramIcon(target.pane.program, Modifier.size(17.dp))
            SwitchValue(changed.name, direction, Modifier.weight(1f, fill = false)) { name ->
                Text(name, style = SettingsType.paneTitle.copy(fontSize = if (session) 16.sp else 14.sp, lineHeight = 20.sp),
                    color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (session) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProgramIcon(target.pane.program, Modifier.size(14.dp))
                Text(target.tab.label, style = SettingsType.detail.copy(fontSize = 13.sp),
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val slots = minOf(changed.total, 7)
            SwitchTrack(changed, accent, if (changed.total > 25) 64.dp else (slots * 10 + 2).dp, compactDots = true)
            if (changed.total > 7) SwitchCount(changed.text, true, rtl)
        }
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

@Composable private fun SwitchCount(value: String, active: Boolean, rtl: Boolean) {
    val colors = MaterialTheme.colorScheme
    Text(if (rtl) "\u2066$value\u2069" else value,
        style = SettingsType.detail.copy(fontFamily = MonoUi, fontSize = 12.sp, lineHeight = 16.sp,
            fontFeatureSettings = "tnum", fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
        color = if (active) colors.onSurface else colors.onSurfaceVariant, maxLines = 1, softWrap = false)
}

@Composable private fun SwitchTrack(tier: SwitchCoordinate, color: Color, width: Dp, compactDots: Boolean = false) {
    val track = paneSwitchTrack(tier.index, tier.total)
    val inactive = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .36f)
    Crossfade(track, Modifier.size(width, 4.dp), tween(FeedbackMillis), label = "Switch track") { shown ->
        DrawSwitchTrack(shown, color, inactive, compactDots)
    }
}

@Composable private fun DrawSwitchTrack(track: PaneSwitchTrack, color: Color, inactive: Color, compactDots: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        fun bead(x: Float, width: Float, height: Float, tint: Color) {
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - x - width else x
            drawRoundRect(tint, Offset(left, (size.height - height) / 2), Size(width, height), CornerRadius(height / 2))
        }
        val naturalWidth = if (!compactDots) 56f else if (track.slots == 1) 10f else track.slots * 7f + 5f
        val ratio = size.width / naturalWidth.dp.toPx()
        val fraction = track.fraction
        if (fraction != null) {
            val thumb = 10.dp.toPx().coerceAtMost(size.width)
            bead(0f, size.width, 3.dp.toPx(), inactive)
            bead((size.width - thumb) * fraction, thumb, 4.dp.toPx(), color)
        } else {
            var x = 0f
            repeat(track.slots) { slot ->
                val selected = slot == track.active
                val clipped = (slot == 0 && track.before) || (slot == track.slots - 1 && track.after)
                val widthPx = (when { track.slots == 1 -> 10.dp; selected -> 12.dp; clipped -> 2.5.dp; else -> 4.dp }).toPx() * ratio
                bead(x, widthPx, (if (clipped && !selected) 2.5.dp else 4.dp).toPx(), if (selected) color else inactive)
                x += widthPx + 3.dp.toPx() * ratio
            }
        }
    }
}
