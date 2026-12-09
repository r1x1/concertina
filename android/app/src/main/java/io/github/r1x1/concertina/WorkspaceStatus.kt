package io.github.r1x1.concertina

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

internal val TerminalPalette.workingColor: Color get() = Color(ansi[4])

@Composable internal fun workspaceStatusColor(state: ActivityState?, progress: TerminalProgress? = null): Color {
    val scheme = MaterialTheme.colorScheme
    val palette = LocalTerminalPalette.current
    return when {
        progress?.state == "error" || state == ActivityState.ERROR -> scheme.error
        progress?.state == "pause" || state == ActivityState.BLOCKED -> Color(palette.ansi[3])
        state == ActivityState.DONE -> Color(palette.ansi[2])
        state == ActivityState.WORKING -> palette.workingColor
        else -> scheme.onSurfaceVariant
    }
}

@Composable internal fun workspaceConnectedColor(): Color = Color(LocalTerminalPalette.current.ansi[2])

/**
 * Calm breathing status dot for working/active states without noisy racing progress bars.
 * Keeps a stable bounding box whether pulsing or steady so adjacent labels never jump.
 */
@Composable internal fun CalmStatusDot(
    color: Color,
    pulsing: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 7.dp,
) {
    val container = size + 6.dp
    if (pulsing) {
        val transition = rememberInfiniteTransition(label = "CalmStatusDot")
        val breath by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "CalmStatusBreath",
        )
        Canvas(modifier.size(container)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val coreRadius = size.toPx() / 2f
            val maxHalo = this.size.minDimension / 2f
            val haloRadius = coreRadius + (maxHalo - coreRadius) * (0.35f + breath * 0.65f)
            drawCircle(color.copy(alpha = 0.04f + breath * 0.16f), radius = haloRadius, center = center)
            drawCircle(color.copy(alpha = 0.78f + breath * 0.22f), radius = coreRadius, center = center)
        }
    } else {
        Canvas(modifier.size(container)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            drawCircle(color, radius = size.toPx() / 2f, center = center)
        }
    }
}

/** Subtle rounded hairline for real determinate percentages (0..100%). */
@Composable internal fun DeterminateHairlineProgress(
    progress: Int,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val fraction by animateFloatAsState(
        targetValue = progress.coerceIn(0, 100) / 100f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "DeterminateProgress",
    )
    Canvas(modifier.fillMaxWidth().height(2.dp)) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(color.copy(alpha = 0.18f), cornerRadius = radius)
        val filled = (size.width * fraction).coerceAtLeast(size.height)
        if (fraction > 0f) {
            drawRoundRect(color, size = Size(filled, size.height), cornerRadius = radius)
        }
    }
}

/**
 * Debounced soft sheen for navigation/creation operations.
 * Fast transitions finish before the 180ms grace period and never flicker.
 */
@Composable internal fun CalmActivityHairline(active: Boolean, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (active) {
            delay(180)
            visible = true
        } else {
            visible = false
        }
    }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(FeedbackMillis)),
        exit = fadeOut(tween(DismissMillis)),
    ) {
        val color = MaterialTheme.colorScheme.primary
        val transition = rememberInfiniteTransition(label = "CalmActivityHairline")
        val sweep by transition.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.35f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1700, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "CalmActivitySweep",
        )
        Canvas(Modifier.fillMaxWidth().height(2.dp)) {
            drawRect(color.copy(alpha = 0.12f))
            val band = size.width * 0.42f
            val center = size.width * sweep
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, color.copy(alpha = 0.52f), Color.Transparent),
                    startX = center - band / 2f,
                    endX = center + band / 2f,
                ),
            )
        }
    }
}

/** Debounced gentle rotation on the refresh button so instant cached refreshes stay still. */
@Composable internal fun CalmRefreshingIcon(
    refreshing: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    var spinning by remember { mutableStateOf(false) }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            delay(220)
            spinning = true
        } else {
            spinning = false
        }
    }
    val rotation = if (spinning) {
        val transition = rememberInfiniteTransition(label = "CalmRefreshIcon")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "CalmRefreshRotation",
        ).value
    } else 0f
    ChromeSymbol(ChromeIcon.REFRESH, modifier.rotate(rotation), color)
}

/** Calm ghosted terminal viewport + program emblem while a pane snapshot is pending or minimized. */
@Composable internal fun PanePreviewPlaceholder(
    program: ProgramIdentity,
    minimized: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTerminalPalette.current
    val ink = Color(palette.foreground)
    val lineAlpha = if (minimized) 0.055f else 0.08f
    Box(modifier.fillMaxSize().background(Color(palette.background))) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.fillMaxWidth(0.46f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(ink.copy(alpha = lineAlpha)))
            Box(Modifier.fillMaxWidth(0.76f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(ink.copy(alpha = lineAlpha * 0.82f)))
            Box(Modifier.fillMaxWidth(0.58f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(ink.copy(alpha = lineAlpha * 0.68f)))
            Box(Modifier.fillMaxWidth(0.32f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(ink.copy(alpha = lineAlpha * 0.55f)))
        }
        Column(
            Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.88f))
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                ProgramIcon(program, Modifier.size(20.dp))
            }
            if (minimized) {
                Text(
                    "Minimized",
                    style = SettingsType.detail.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Static placeholder cards rendered inside an inactive session while its catalog loads. */
@Composable internal fun SkeletonPaneStrip(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "Loading panes…",
                style = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = colors.onSurfaceVariant,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp).alpha(0.68f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(2) {
                val shape = RoundedCornerShape(14.dp)
                Column(
                    Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(colors.surface)
                        .border(1.dp, colors.outline.copy(alpha = 0.48f), shape),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .background(colors.surfaceVariant.copy(alpha = 0.55f))
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(colors.onSurfaceVariant.copy(alpha = 0.18f)))
                        Box(Modifier.width(68.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(colors.onSurfaceVariant.copy(alpha = 0.16f)))
                    }
                    Spacer(Modifier.fillMaxWidth().height(86.dp).background(colors.surfaceContainerLowest.copy(alpha = 0.45f)))
                    Box(
                        Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Box(Modifier.width(88.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(colors.onSurfaceVariant.copy(alpha = 0.14f)))
                    }
                }
            }
        }
    }
}
