package io.github.r1x1.concertina

import android.net.Uri
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlin.math.abs

private data class PaneArrival(val target: SwipeNeighbor, val session: String, val requestId: Long)

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun TrackTerminalImeResize(view: TerminalView?, enabled: Boolean, onStart: () -> Unit = {}) {
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val imeSource = WindowInsets.imeAnimationSource
    val imeTarget = WindowInsets.imeAnimationTarget
    val navigationBars = WindowInsets.navigationBars
    LaunchedEffect(view, enabled, density, ime, imeSource, imeTarget, navigationBars) {
        if (view == null || !enabled) return@LaunchedEffect
        var destination: Int? = null
        try {
            snapshotFlow {
                val navigation = navigationBars.getBottom(density)
                Triple(
                    maxOf(navigation, imeSource.getBottom(density)),
                    maxOf(navigation, ime.getBottom(density)),
                    maxOf(navigation, imeTarget.getBottom(density)),
                )
            }.collect { (source, current, target) ->
                if (source != target && current != target && destination != target) {
                    destination = target
                    if (view.beginImeResize(heightChange = current - target)) onStart()
                }
                if (destination != null && (source == target || current == target)) {
                    destination = null
                    view.finishImeResize()
                }
            }
        } finally {
            view.cancelImeResize()
        }
    }
}

@Composable internal fun FocusedPane(
    client: RexConnection, state: AppState, block: String, fontSize: Float, controlled: Boolean,
    acceptInput: Boolean, imeEnterSubmits: Boolean, onImage: (Uri,()->Unit)->Boolean, onPaste: ()->Boolean,
    onLink: (String)->Unit, onView: (TerminalView?)->Unit, onSwipe: (Int)->Unit,
    onNotice: (String)->Unit = {},
    tabs: List<SwipeTab> = emptyList(),
    onOpenPane: ((String) -> Boolean)? = null,
    terminalVoiceTyping: Boolean = false,
    swipeSession: SwipeSession? = null,
    adjacentSession: (Int) -> SwipeNeighbor? = { null },
    onOpenSwipe: ((SwipeNeighbor) -> Boolean)? = null,
    swipeThumbnail: (String, String) -> TerminalScreen? = { _, _ -> null },
    pickerSelection: SwipePickerSelection? = null,
    swipeIndicatorTop: Dp = 0.dp,
    onSaveFile: (String)->Unit = {},
    motion: PaneSwipe? = null,
    transition: TerminalTransition? = null,
    pendingTab: SwipePane? = null,
    onTextEntry: (() -> Unit)? = null,
) {
    val composing = onTextEntry != null
    val layout by client.displayLayout.collectAsState()
    val palette = LocalTerminalPalette.current
    val colors = MaterialTheme.colorScheme
    val awake = LocalKeepScreenAwake.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val haptics = LocalHapticFeedback.current
    var mounted by remember(client) { mutableStateOf<TerminalView?>(null) }
    val latestOnView by rememberUpdatedState(onView)
    val navigation = client.navigationRequest
    val session = navigation.session ?: state.selectedSession
    var openPicture by remember(client,session,block) {mutableStateOf<TerminalImage?>(null)}
    openPicture?.let {picture->TerminalPictureViewer(picture) {openPicture=null}}
    val scope = rememberCoroutineScope()
    val swipe = motion ?: remember(client, acceptInput, state.connectionEpoch) { PaneSwipe(scope) }
    var pendingArrival by remember(client, acceptInput, state.connectionEpoch) { mutableStateOf<PaneArrival?>(null) }
    var arrived by remember(client, acceptInput, state.connectionEpoch) { mutableStateOf<SwipeNeighbor?>(null) }
    var pickerSerial by remember(client, acceptInput, state.connectionEpoch) { mutableStateOf(pickerSelection?.serial) }
    DisposableEffect(swipe) { onDispose { swipe.cancel() } }
    var width by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    TrackTerminalImeResize(mounted, controlled && acceptInput, client::cancelResizeForIme)
    val tabThreshold = with(density) { 56.dp.toPx() }
    val edgeLimit = with(density) { 28.dp.toPx() }
    val sessionThreshold = with(density) { 108.dp.toPx() }
    val currentTab = remember(tabs, block) {
        tabs.firstOrNull { tab -> tab.panes.any { it.id == block } }
    }
    fun resolveNeighbor(step: Int): SwipeNeighbor? {
        if (currentTab == null || step == 0) return null
        return resolveSwipeNeighbor(tabs, block, step) { client.rememberedPane(session, it) }
            ?.copy(session = swipeSession)
            ?: adjacentSession(step)?.takeIf { it.crossesSession && it.session?.id?.let { id -> id != session } == true }
    }
    fun threshold(target: SwipeNeighbor) = if (target.crossesSession) sessionThreshold else tabThreshold
    val canSwipe = acceptInput && width > 0 && currentTab != null
    fun cached(targetSession: String, id: String, scopedOnly: Boolean = false): TerminalScreen? =
        swipePreviewFrame(client.paneFrames, targetSession, id, state.selectedSession, scopedOnly)
            ?: swipeThumbnail(targetSession, id)
    val swipeTarget = swipe.target
    val destinationSession = swipeTarget?.session?.id ?: swipe.originSession
    val showingNeighbor = session == destinationSession && block == swipe.neighbor
    val showingOrigin = session == swipe.originSession && block == swipe.origin
    val swiping = swipeTarget != null && (showingNeighbor || showingOrigin)
    val sessionChange = swiping && swipeTarget?.crossesSession == true
    val pendingPane = pendingArrival?.takeIf { it.session == session && it.target.pane.id == block }?.target
    // The session animation can finish before the server sends its tab list.
    var awaitingSession by remember(client, session, state.connectionEpoch) { mutableStateOf(false) }
    LaunchedEffect(transition, currentTab?.id) {
        if (transition?.change?.move == TerminalMove.SESSION) awaitingSession = true
        if (transition == null && !awaitingSession) return@LaunchedEffect
        val location = swipeLocation(tabs, block, swipeSession) ?: return@LaunchedEffect
        val target = location.copy(crossesTab = true, crossesSession = awaitingSession && swipeSession != null)
        awaitingSession = false
        pendingArrival = PaneArrival(target, session, navigation.id)
    }
    LaunchedEffect(pickerSelection?.serial) {
        if (pickerSelection != null && pickerSelection.serial != pickerSerial) {
            pickerSerial = pickerSelection.serial
            swipe.cancel()
            arrived = null
            pendingArrival = PaneArrival(pickerSelection.target, pickerSelection.target.session?.id ?: session, navigation.id)
        }
    }
    LaunchedEffect(pendingArrival, navigation, session, block, state.selectedSession, currentTab) {
        val requested = pendingArrival ?: return@LaunchedEffect
        if (navigation.pending && navigation.id == requested.requestId) return@LaunchedEffect
        if (!navigation.pending && session == requested.session && block == requested.target.pane.id &&
            (!requested.target.crossesSession || state.selectedSession == requested.session)) {
            val location = swipeLocation(tabs, block, swipeSession ?: requested.target.session)
            arrived = location?.copy(crossesTab = requested.target.crossesTab, crossesSession = requested.target.crossesSession)
                ?: requested.target
        } else if (!navigation.pending && requested.target.crossesBoundary && state.connected &&
            (navigation.id == 0L || navigation.id == requested.requestId)) {
            // The server rejected a switch during the landing. Reverse the current slide.
            // After landing, the ordinary tab/session transition handles the restored selection.
            if (swipe.committing && showingOrigin) swipe.settle(0f)
            if (state.error.isBlank()) onNotice("The destination changed. Try again.")
        }
        pendingArrival = null
    }
    LaunchedEffect(arrived) {
        val shown = arrived ?: return@LaunchedEffect
        delay(when { shown.crossesSession -> 750L; shown.crossesTab -> 400L; else -> 550L })
        arrived = null
    }
    fun commitNeighbor(target: SwipeNeighbor, step: Int, startDistance: Float, frame: TerminalScreen?, velocity: Float = 0f) {
        val committed = when {
            onOpenSwipe != null -> onOpenSwipe(target)
            target.crossesSession -> false
            onOpenPane != null -> onOpenPane(target.pane.id)
            else -> { onSwipe(step); true }
        }
        if (!committed) {
            swipe.settle(0f)
            if (client.state.value.error.isBlank()) onNotice("The destination changed. Try again.")
            return
        }
        if (!target.crossesSession && !swipe.armed) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        if (width > 0) {
            swipe.drag(block, currentTab, target, startDistance, width, threshold(target), session)
            swipe.settle(end = -step * width.toFloat(), frame = frame, velocity = velocity)
        }
        pendingArrival = PaneArrival(target, target.session?.id ?: session, client.navigationRequest.id)
    }

    val frame = client.screenForLayout(layout)
    val live = frame != null && !navigation.pending && session == state.selectedSession
    val dragPane = { distance: Float, active: Boolean ->
        if (active) {
            arrived = null
            val candidate = resolveNeighbor(if (distance < 0) 1 else -1)
            if (candidate != null) {
                val thresholdCrossed = swipe.drag(
                    block = block,
                    sourceTab = currentTab,
                    adjacent = candidate,
                    distance = distance,
                    width = width,
                    threshold = threshold(candidate),
                    sourceSession = session,
                )
                if (thresholdCrossed) {
                    if (!candidate.crossesSession) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    else haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                }
            } else {
                swipe.pullEdge(distance, width, edgeLimit)
            }
        } else if (!swipe.committing && (swipe.offset != 0f || swipe.target != null)) {
            swipe.settle(0f)
        }
    }
    val releasePane = { distance: Float, velocity: Float ->
        val direction = if (distance < 0) 1 else -1
        val presented = swipe.target.takeIf { swipe.originSession == session && swipe.origin == block }
        val resolved = resolveNeighbor(direction)
        val candidate = releasedSwipeNeighbor(presented, swipe.direction, swipe.armed, resolved, direction)
        if (candidate == null) {
            swipe.settle(0f)
            if (presented == null && resolved == null &&
                paneSwipeStep(distance, velocity, sessionThreshold, deliberate = true) != 0 &&
                client.refreshMissingSwipeDestination(session, direction)) {
                onNotice("Loading session tabs. Swipe again in a moment.")
            }
        } else {
            val step = paneSwipeStep(distance, velocity, threshold(candidate), deliberate = candidate.crossesSession)
            if (step == 0) swipe.settle(0f, velocity = velocity)
            else commitNeighbor(candidate, step, distance, if (live) mounted?.screen else cached(session, block), velocity)
        }
    }

    val backdrop = when {
        sessionChange -> Color(palette.background).copy(alpha = .75f).compositeOver(Color.Black)
        swiping -> colors.surfaceContainerHigh
        else -> Color(palette.background)
    }
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { width = it.width }
            .paneSurfaceSwipes(swipe, session, block, canSwipe, dragPane, releasePane)
            .background(backdrop)
            .clipToBounds(),
    ) {
        if (swiping) {
            val other = if (showingNeighbor) swipe.origin else swipe.neighbor
            val otherSession = if (showingNeighbor) swipe.originSession else destinationSession
            val otherPane = if (showingNeighbor) swipe.originTab?.panes?.firstOrNull { it.id == other } else swipeTarget?.pane
            val otherIsNeighbor = !showingNeighbor
            Box(Modifier.swipeCard(swipe, swiping, isNeighbor = otherIsNeighbor)) {
                val scopedOnly = swipeTarget?.crossesSession == true
                val snapshot = swipe.departingFrame.takeIf { showingNeighbor } ?: cached(otherSession, other, scopedOnly)
                if (snapshot != null) {
                    FocusedPanePreview(snapshot, fontSize, otherPane?.program?.supportsHiddenCursorInput == true)
                } else {
                    val otherTab = if (showingNeighbor) swipe.originTab else swipeTarget?.tab
                    CrossTabCardPlaceholder(otherPane?.program ?: ProgramIdentity.Terminal, otherTab?.label.orEmpty())
                }
            }
        }
        if (transition?.change?.move == TerminalMove.OPEN) DepartingTerminal(transition, fontSize)
        Box(Modifier.swipeCard(swipe, swiping, isNeighbor = showingNeighbor).then(transition?.enter() ?: Modifier)) {
            key(client, session, block) {
                val target = client.keyTarget()
                if (live) {
                    AndroidView(
                        factory = { TerminalView(it) },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = { view ->
                            view.interactive = false
                            view.controlled = false
                            client.unbindTerminalView(view)
                            if (mounted === view) { mounted = null; latestOnView(null) }
                        },
                        update = { view ->
                            if (mounted !== view) { mounted = view; latestOnView(view) }
                            view.setFocusedAppearance(fontSize, palette)
                            view.onDimensions = client::resize
                            view.onImeDimensions = client::resizeAfterIme
                            view.resizePullsScrollback = !state.paneWindows(state.selectedBlock)
                            view.keepAwakeMode = awake
                            view.interactive = acceptInput
                            view.terminalVoiceTyping = terminalVoiceTyping
                            view.controlled = controlled && acceptInput
                            view.imeEnterSubmits = imeEnterSubmits
                            view.imageInputTarget = client::imageInputTarget
                            view.onKeyboard = { onTextEntry?.invoke(); onTextEntry != null }
                            view.find = state.find
                            view.onImage = onImage
                            view.onPaste = onPaste
                            view.onNotice = onNotice
                            view.onOpenLink = onLink
                            view.onOpenPicture = {openPicture=it}
                            view.onSaveFile = onSaveFile
                            view.onInput = { input ->
                                if (acceptInput && client.keyTarget() == target) {
                                    view.dismissImeSnapshot()
                                    client.type(input)
                                }
                            }
                            view.onMouseClick = client::click
                            view.mouseTarget = client::keyTarget
                            view.onActivate = { keyboard -> if (acceptInput) client.takeControl(keyboard) }
                            view.onWheel = client::wheel
                            view.onScroll = client::scroll
                            view.onPaneSwipe = { step ->
                                val chosen = resolveNeighbor(step)
                                if (chosen != null && !chosen.crossesSession) {
                                    arrived = null
                                    commitNeighbor(chosen, step, -step * threshold(chosen), view.screen)
                                }
                            }
                            view.onPaneDrag = if (canSwipe || swiping) dragPane else null
                            view.onPaneDragEnd = if (canSwipe || swiping) releasePane else null
                            if (!client.bindTerminalView(block, view, acceptInput)) view.screen = frame
                        },
                    )
                    LaunchedEffect(mounted, controlled, acceptInput, windowFocused, composing, client.keyboardRequest) {
                        val view = mounted ?: return@LaunchedEffect
                        if (controlled && acceptInput && windowFocused && !composing) {
                            view.requestFocus()
                            if (client.keyboardRequest == block) { view.keyboard(); client.keyboardShown() }
                        }
                    }
                }
                // Only the inert preview fades out. The live view mounts once and owns all input.
                val incoming = swipeTarget.takeIf { showingNeighbor } ?: pendingPane
                val pageChange = remember {
                    incoming?.crossesBoundary == true || transition != null || pendingTab != null || awaitingSession
                }
                AnimatedVisibility(
                    visible = !live, enter = EnterTransition.None,
                    exit = if (pageChange) fadeOut(tween(DismissMillis)) else ExitTransition.None,
                ) {
                    val preview = remember {
                        cached(session, block, scopedOnly = incoming?.crossesSession == true)
                    }
                    val fallback = remember {
                        incoming?.pane ?: pendingTab ?: currentTab?.panes?.firstOrNull { it.id == block }
                    }
                    val label = remember { incoming?.tab?.label ?: currentTab?.label ?: fallback?.title ?: swipeSession?.label }
                    when {
                        preview != null -> {
                            val program = fallback?.program ?: state.programs[block].takeIf { session == state.selectedSession }
                            FocusedPanePreview(preview, fontSize, program?.supportsHiddenCursorInput == true)
                        }
                        pageChange -> CrossTabCardPlaceholder(fallback?.program ?: ProgramIdentity.Terminal, label.orEmpty())
                        session == state.selectedSession -> PaneIdentityPreview(state, block)
                        else -> PanePreviewPlaceholder(ProgramIdentity.Loading, minimized = false)
                    }
                }
                AnimatedVisibility(
                    visible = layout.below && !swiping,
                    modifier = Modifier.align(Alignment.BottomEnd),
                    enter = fadeIn(tween(FeedbackMillis)),
                    exit = fadeOut(tween(DismissMillis)),
                ) {
                    val pillShape = RoundedCornerShape(14.dp)
                    Surface(
                        modifier = Modifier.padding(10.dp),
                        shape = pillShape,
                        color = colors.surfaceContainerHigh.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
                        shadowElevation = 4.dp,
                    ) {
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(pillShape)
                                .clickable(role = Role.Button, onClick = client::scrollToBottom)
                                .semantics { contentDescription = "Scroll to latest" },
                            contentAlignment = Alignment.Center,
                        ) {
                            ChromeSymbol(ChromeIcon.CHEVRONS_DOWN, Modifier.size(19.dp), colors.onSurface)
                        }
                    }
                }
            }
        }
        if (transition?.change?.move == TerminalMove.CLOSE) DepartingTerminal(transition, fontSize)
        val dragging = swiping && !swipe.committing
        // The session card resists more strongly, but its cue should be readable before arming.
        val revealDistance = if (sessionChange) sessionThreshold * .40f else tabThreshold * .65f
        key(swipe) {
            PaneSwitchOverlay(
                target = if (dragging) swipeTarget else pendingArrival?.target
                    ?: arrived?.takeIf { it.pane.id == block && (it.session == null || it.session.id == session) },
                phase = when {
                    dragging -> PaneSwitchPhase.DRAGGING
                    pendingArrival != null -> PaneSwitchPhase.PENDING
                    else -> PaneSwitchPhase.ARRIVED
                },
                direction = swipe.direction,
                armed = !dragging || swipe.armed,
                reveal = { (abs(swipe.offset) / revealDistance).coerceIn(0f, 1f) },
                topInset = swipeIndicatorTop,
            )
        }
    }
}

// A live terminal owns touches it accepts. The stationary surface handles everything
// left uncovered by a slide or fading preview, even if a live frame arrives mid-drag.
@Composable private fun Modifier.paneSurfaceSwipes(
    swipe: PaneSwipe, session: String, block: String, enabled: Boolean,
    onDrag: (Float, Boolean) -> Unit, onRelease: (Float, Float) -> Unit,
): Modifier {
    val canSwipe by rememberUpdatedState(enabled)
    val drag by rememberUpdatedState(onDrag)
    val release by rememberUpdatedState(onRelease)
    return pointerInput(swipe, session, block) {
        val gesture = PaneGesture(viewConfiguration.touchSlop, 48.dp.toPx())
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
            if (down.isConsumed || !canSwipe || down.type != PointerType.Touch) return@awaitEachGesture
            gesture.begin(down.position.x, down.position.y)
            val velocity = VelocityTracker()
            velocity.addPosition(down.uptimeMillis, down.position)
            var dragging = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                    if (!canSwipe || change.isConsumed || change.id != down.id) break
                    val delta = change.position - down.position
                    velocity.addPosition(change.uptimeMillis, change.position)
                    if (!change.pressed) {
                        if (dragging && gesture.horizontalAt(change.position.x, change.position.y)) {
                            change.consume()
                            dragging = false
                            release(delta.x, velocity.calculateVelocity().x)
                        }
                        break
                    }
                    gesture.move(change.position.x, change.position.y)
                    if (gesture.scrolling) break
                    if (gesture.dragging) {
                        change.consume()
                        dragging = true
                        drag(delta.x, true)
                    }
                }
            } finally {
                if (dragging) drag(0f, false)
            }
        }
    }
}

// Read drag position inside the layer so moving a page never remeasures the terminal.
internal fun Modifier.swipeCard(swipe: PaneSwipe, swiping: Boolean, isNeighbor: Boolean): Modifier = fillMaxSize().graphicsLayer {
    val sessionChange = swiping && swipe.target?.crossesSession == true
    val progress = swipe.progress
    val gap = if (sessionChange) 0f else 8.dp.toPx()
    val signedTravel = swipe.direction * (size.width + gap)
    translationX = when {
        swiping -> signedTravel * ((if (isNeighbor) 1f else 0f) - progress)
        swipe.target == null -> swipe.offset
        else -> 0f
    }
    val lift = if (sessionChange) sessionLift(progress) else 0f
    scaleX = 1f - .12f * lift
    scaleY = scaleX
    alpha = if (isNeighbor) 1f else 1f - .28f * lift
    shape = if (sessionChange) RoundedCornerShape((24f * lift).dp) else androidx.compose.ui.graphics.RectangleShape
    clip = true
}

@Composable internal fun CrossTabCardPlaceholder(program: ProgramIdentity, title: String) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        PanePreviewPlaceholder(program = program, minimized = false)
        if (title.isNotBlank()) {
            Text(
                title,
                Modifier
                    .align(Alignment.Center)
                    .padding(top = 74.dp, start = 24.dp, end = 24.dp),
                style = SettingsType.detail.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun TerminalView.setFocusedAppearance(fontSize: Float, palette: TerminalPalette) {
    setTerminalPaddingDp(6, 2, 3)
    textSp = fontSize
    this.palette = palette
}

@Composable internal fun FocusedPanePreview(frame: TerminalScreen, fontSize: Float, hiddenCursorInput: Boolean) {
    val palette = LocalTerminalPalette.current
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            TerminalView(context).apply {
                interactive = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        },
        update = { view ->
            view.setFocusedAppearance(fontSize, palette)
            view.allowHiddenCursorInput = hiddenCursorInput
            view.screen = frame
        },
    )
}

@Composable private fun PaneIdentityPreview(state: AppState, block: String) {
    Box(Modifier.fillMaxSize().background(Color(LocalTerminalPalette.current.background)), contentAlignment = Alignment.Center) {
        ProgramIcon(state.programs[block] ?: ProgramIdentity.Terminal, Modifier.size(32.dp))
    }
}
