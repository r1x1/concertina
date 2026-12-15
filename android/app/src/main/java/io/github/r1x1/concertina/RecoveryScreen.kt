package io.github.r1x1.concertina

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import java.util.Date

internal data class RecoveryColors(
    val bar: Color,
    val canvas: Color,
    val surface: Color,
    val key: Color,
    val line: Color,
    val text: Color,
    val quiet: Color,
    val action: Color,
    val onAction: Color,
    val tint: Color,
    val onTint: Color,
    val sky: Color,
)

internal fun recoveryColors(scheme: ColorScheme) = RecoveryColors(
    bar = scheme.surfaceContainer,
    canvas = scheme.background,
    surface = scheme.surfaceContainer,
    key = scheme.surfaceContainerHigh,
    line = scheme.outlineVariant,
    text = scheme.onSurface,
    quiet = scheme.onSurfaceVariant,
    action = scheme.primary,
    onAction = scheme.onPrimary,
    tint = scheme.primaryContainer,
    onTint = scheme.onPrimaryContainer,
    sky = scheme.primary,
)

@Composable private fun recoveryColors(): RecoveryColors {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme) { recoveryColors(scheme) }
}

@Composable private fun RecoveryInputBadge(ended: Boolean) {
    val colors = recoveryColors()
    Row(Modifier.background(colors.tint, RoundedCornerShape(32.dp))
        .padding(horizontal=10.dp, vertical=5.dp),
        horizontalArrangement=Arrangement.spacedBy(5.dp), verticalAlignment=Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.lucide_lock_keyhole), null, Modifier.size(14.dp), colors.onTint)
        Text(if (ended) "Input off" else "Input paused",
            color=colors.onTint, fontFamily=PaneSans, fontWeight=FontWeight.SemiBold, fontSize=13.sp, lineHeight=16.sp)
    }
}

@Composable private fun RecoveryHeader(pane: RecoveryPane, onWorkspace: () -> Unit) {
    val colors = recoveryColors()
    BoxWithConstraints(Modifier.fillMaxWidth().background(colors.bar)) {
        val compact = maxWidth <= 360.dp || LocalDensity.current.fontScale > 1.3f
        Row(Modifier.fillMaxWidth().heightIn(min=60.dp).padding(start=6.dp,end=14.dp,top=5.dp,bottom=5.dp),
            verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            IconButton(onClick=onWorkspace) {
                Icon(painterResource(R.drawable.lucide_layout_grid), "Workspace browser", Modifier.size(21.dp), colors.text)
            }
            if (!compact) {
                val shape = RoundedCornerShape(9.dp)
                Box(Modifier.size(30.dp).background(colors.key,shape).border(1.dp,colors.line,shape),
                    contentAlignment=Alignment.Center) {
                    Icon(painterResource(R.drawable.lucide_terminal), null, Modifier.size(17.dp), colors.text)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(if (pane.blank) "Shell" else pane.title.ifBlank { "Shell" }, color=colors.text,
                    fontSize=16.sp, lineHeight=20.sp, fontWeight=FontWeight.SemiBold, maxLines=1, overflow=TextOverflow.Ellipsis)
                val context = when {
                    pane.kind == RecoveryKind.NEW_SESSION -> pane.server
                    !pane.blank && pane.directory.isNotBlank() -> formatCompactPath(pane.directory)
                    else -> listOf(pane.server, pane.session).filter(String::isNotBlank).joinToString(" · ")
                }
                Text(context, fontFamily=PaneMono, color=colors.quiet, fontSize=12.sp,
                    lineHeight=17.sp, maxLines=1, overflow=TextOverflow.Ellipsis)
            }
            RecoveryInputBadge(ended = pane.kind == RecoveryKind.ENDED)
        }
    }
    HorizontalDivider(thickness=.5.dp, color=colors.line)
}

@Composable private fun LastUpdate(time: Long, color: Color) {
    if (time <= 0L) return
    val context = LocalContext.current
    val stamp = remember(time, context) { DateFormat.getTimeFormat(context).format(Date(time)) }
    Row(Modifier.padding(horizontal=17.dp,vertical=12.dp), verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        Icon(painterResource(R.drawable.lucide_clock), null, Modifier.size(15.dp), color)
        Text("Last update  $stamp", fontSize=13.sp, lineHeight=18.sp, color=color)
    }
}

@Composable private fun RecoveryAction(
    label: String, @DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier, primary: Boolean = false,
) {
    val colors = recoveryColors()
    Button(onClick=onClick,modifier=modifier.heightIn(min=48.dp),contentPadding=PaddingValues(8.dp),
        colors=ButtonDefaults.buttonColors(containerColor=if (primary) colors.action else colors.key,
            contentColor=if (primary) colors.onAction else colors.text)) {
        Icon(painterResource(icon), null, Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontFamily=PaneSans, fontSize=15.sp, lineHeight=20.sp, fontWeight=FontWeight.SemiBold)
    }
}

@Composable private fun RecoveryActions(
    pane: RecoveryPane, canRetry: Boolean, onWorkspace: () -> Unit, onRetry: () -> Unit, onNewSession: () -> Unit,
) {
    val stacked = LocalDensity.current.fontScale > 1.3f
    @Composable fun items(modifier: Modifier) {
        RecoveryAction("Workspace", R.drawable.lucide_layout_grid, onWorkspace, modifier)
        if (pane.kind == RecoveryKind.ENDED) {
            RecoveryAction("New session", R.drawable.lucide_square_plus, onNewSession, modifier, true)
        } else if (canRetry) {
            RecoveryAction(if (pane.uncertain) "Reconnect" else "Retry now",
                R.drawable.lucide_refresh_cw, onRetry, modifier, true)
        }
    }
    if (stacked) Column(verticalArrangement=Arrangement.spacedBy(8.dp)) { items(Modifier.fillMaxWidth()) }
    else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) { items(Modifier.weight(1f)) }
}

@Composable private fun RecoveryPanel(
    pane: RecoveryPane, empty: Boolean, compact: Boolean, short: Boolean, modifier: Modifier,
    onWorkspace: () -> Unit, onRetry: () -> Unit, onNewSession: () -> Unit,
) {
    val colors = recoveryColors()
    val background = if (empty) colors.canvas else colors.surface
    val offline = pane.kind == RecoveryKind.OFFLINE
    val ended = pane.kind == RecoveryKind.ENDED
    val failed = pane.kind == RecoveryKind.ERROR
    val remaining by produceState(retrySeconds(pane.retryAt, System.currentTimeMillis()), pane.retryAt) {
        do {
            val now = System.currentTimeMillis()
            value = retrySeconds(pane.retryAt,now)
            if (value > 0) delay(((pane.retryAt-now-1)%1000)+1)
        } while (value > 0)
    }
    val seconds = if (pane.retryAt > 0) remaining else 0
    val canRetry = !offline && (failed || seconds > 0)
    val seeking = !offline && !ended && !canRetry
    val panel = if (empty) Modifier.background(background) else {
        val shape = RoundedCornerShape(topStart=27.dp,topEnd=27.dp)
        Modifier.background(colors.line,shape).padding(top=1.dp).background(background,shape)
    }
    Column(modifier.then(panel).verticalScroll(rememberScrollState())
        .padding(horizontal=18.dp,vertical=if (compact) 12.dp else 18.dp),
        horizontalAlignment=Alignment.CenterHorizontally) {
        if (empty) Spacer(Modifier.weight(1f))
        if (!short || empty) {
            RecoverySignal(colors.sky,background,offline || ended || failed,seeking,compact)
            Spacer(Modifier.height(if (empty) 16.dp else 3.dp))
        }
        Text(pane.heading, modifier=Modifier.semantics { heading(); liveRegion=LiveRegionMode.Polite },
            color=colors.text, fontSize=22.sp, lineHeight=27.sp, fontWeight=FontWeight.SemiBold,
            textAlign=TextAlign.Center)
        if (pane.uncertain) {
            Text("Your last input may have reached ${pane.server}. It won’t be resent.",
                Modifier.widthIn(max=288.dp).padding(top=6.dp), color=colors.quiet,
                fontSize=16.sp,lineHeight=22.sp,textAlign=TextAlign.Center)
        }
        val description = pane.description(seconds)
        val countdown = if (canRetry && !failed && seconds > 0) description.indexOf("$seconds ") else -1
        Text(buildAnnotatedString {
            if (countdown < 0) append(description) else {
                append(description.take(countdown))
                withStyle(SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold)) {
                    append(description.substring(countdown, description.lastIndex))
                }
                append('.')
            }
        }, Modifier.widthIn(max = 288.dp).padding(top = if (pane.uncertain) 9.dp else 6.dp),
            color = colors.quiet, fontSize = if (pane.uncertain) 15.sp else 16.sp,
            lineHeight = 22.sp, textAlign = TextAlign.Center)
        if (ended && pane.error.isNotBlank()) {
            Text(pane.error, Modifier.widthIn(max = 288.dp).padding(top = 8.dp), color = colors.text,
                fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
        }
        if (empty) Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(if (compact) 16.dp else 22.dp))
        RecoveryActions(pane,canRetry,onWorkspace,onRetry,onNewSession)
        if (canRetry) LocalNetworkPermissionAction(onGranted=onRetry)
    }
}

// Scope this to one server, session and pane. Time in the background must not
// exhaust the short restore window before the user sees the terminal again.
@Composable internal fun rememberRestoringFrame(
    recovery: RecoveryKind?, frozen: TerminalScreen?, ready: Boolean,
    controlled: Boolean, layout: TerminalDisplayLayout,
): TerminalScreen? {
    var pending by remember { mutableStateOf<TerminalScreen?>(null) }
    val frame = if (recovery != null) frozen else pending
    val timeout = restorePreviewMillis(recovery, frame, ready, controlled, layout)
    if (recovery != null) {
        val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        val started = lifecycle.isAtLeast(Lifecycle.State.STARTED)
        var expanded by remember(started) { mutableStateOf(false) }
        val brief = timeout > 0 && !expanded
        // Keep the panel open across retries once the user has seen it.
        if (!brief) SideEffect { expanded = true }
        else if (started) LaunchedEffect(Unit) {
            delay(timeout)
            expanded = true
        }
        val preview = frame.takeIf { brief }
        SideEffect { pending = preview }
        return preview
    }

    // The live view claims the phone grid behind the preview. Bound the wait
    // in case the pane stays read-only or the phone changed orientation.
    if (frame == null) return null
    if (timeout == 0L) {
        SideEffect { pending = null }
        return null
    }
    LaunchedEffect(Unit) {
        delay(timeout)
        pending = null
    }
    return frame
}

@Composable internal fun Modifier.restoreShade(restoring: Boolean): Modifier {
    val shade by animateFloatAsState(if (restoring) .16f else 0f, tween(FeedbackMillis), label = "Restore shade")
    return drawWithContent {
        drawContent()
        if (shade > 0f) drawRect(Color.Black, alpha = shade)
    }
}

/** Never mount an input-capable TerminalView, shortcuts, or pane gestures over the frozen frame. */
@Composable internal fun RecoveryScreen(
    pane: RecoveryPane, frame: TerminalScreen?, fontSize: Float,
    onWorkspace: () -> Unit, onRetry: () -> Unit, onNewSession: () -> Unit,
) {
    val palette = LocalTerminalPalette.current
    val terminal = Color(palette.background)
    val empty = pane.blank || frame == null
    ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(fontFamily=PaneSans,letterSpacing=0.sp)) {
        Column(Modifier.fillMaxSize().background(terminal)) {
            RecoveryHeader(pane,onWorkspace)
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val short = maxHeight < 460.dp
                val compact = maxHeight < 610.dp
                Column(Modifier.fillMaxSize()) {
                    if (frame != null && !empty) {
                        val frozen = remember(frame) { frame.copy(cursorX=null,cursorY=null,cursorBlinking=false) }
                        Box(Modifier.fillMaxWidth().weight(1f).alpha(if (palette.dark) .73f else .79f)
                            .drawWithCache {
                                val fade = Brush.verticalGradient(listOf(terminal.copy(alpha=0f),terminal),
                                    startY=(size.height-52.dp.toPx()).coerceAtLeast(0f),endY=size.height.coerceAtLeast(1f))
                                onDrawWithContent { drawContent(); drawRect(fade) }
                            }.clearAndSetSemantics {}) {
                            FocusedPanePreview(frozen,fontSize,false)
                        }
                        LastUpdate(pane.lastUpdate,Color(palette.foreground).copy(alpha=.77f))
                    }
                    RecoveryPanel(pane,empty,compact,short,
                        if (empty) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
                        onWorkspace,onRetry,onNewSession)
                }
            }
        }
    }
}

@Composable internal fun UnconfirmedInputNotice(onDismiss: () -> Unit) {
    val accent = noticeToneColor(NoticeTone.WARNING)
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        NoticeSurface(Modifier.widthIn(max = 360.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            NoticeLayout(
                accent = accent,
                icon = { Icon(painterResource(R.drawable.lucide_circle_question_mark), null, Modifier.size(19.dp), accent) },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Last input unconfirmed", style = NoticeType.title)
                        Text("Check the terminal before sending it again.", style = NoticeType.detail,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ChromeButton(ChromeIcon.CLOSE, "Dismiss", onClick = onDismiss)
                }
            }
        }
    }
}
