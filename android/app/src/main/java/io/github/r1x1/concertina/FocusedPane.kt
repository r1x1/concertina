package io.github.r1x1.concertina

import android.net.Uri
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
    onLink: (String)->Unit, onView: (TerminalView?)->Unit, onSwipe: (Int)->Unit, panes: List<String> = emptyList(),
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
) {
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
    val swipe = remember(client, acceptInput, state.connectionEpoch) { PaneSwipe(scope) }
    var pendingArrival by remember(client, acceptInput, state.connectionEpoch) { mutableStateOf<PaneArrival?>(null) }
    var arrived by remember(client, acceptInput, state.connectionEpoch) { mutableStateOf<SwipeNeighbor?>(null) }
    var pickerSerial by remember(client, acceptInput, state.connectionEpoch) { mutableStateOf(pickerSelection?.serial) }
    DisposableEffect(swipe) { onDispose { swipe.cancel() } }
    var width by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    TrackTerminalImeResize(mounted, controlled && acceptInput, client::cancelResizeForIme)
    val paneThreshold = with(density) { 48.dp.toPx() }
    val tabThreshold = with(density) { 76.dp.toPx() }
    val sessionThreshold = with(density) { 108.dp.toPx() }
    val effectiveTabs = remember(tabs, panes, state.programs, state.titles) {
        if (tabs.isNotEmpty()) tabs
        else if (panes.isEmpty()) emptyList()
        else listOf(
            SwipeTab(
                id = "current",
                label = "Tab 1",
                index = 0,
                totalTabs = 1,
                panes = panes.map { id ->
                    val program = state.programs[id] ?: ProgramIdentity.Terminal
                    SwipePane(id, program.paneTitle("", state.titles[id].orEmpty()), program)
                },
            ),
        )
    }
    val currentTab = remember(effectiveTabs, block) {
        effectiveTabs.firstOrNull { tab -> tab.panes.any { it.id == block } }
    }
    fun resolveNeighbor(step: Int): SwipeNeighbor? {
        if (currentTab == null || step == 0 || client.navigationRequest.pending) return null
        return resolveSwipeNeighbor(effectiveTabs, block, step)?.copy(session = swipeSession)
            ?: adjacentSession(step)?.takeIf { it.crossesSession && it.session?.id?.let { id -> id != session } == true }
    }
    fun threshold(target: SwipeNeighbor): Float = when {
        target.crossesSession -> sessionThreshold
        target.crossesTab -> tabThreshold
        else -> paneThreshold
    }
    val canSwipe = acceptInput && width > 0 && (resolveNeighbor(1) != null || resolveNeighbor(-1) != null)
    fun cached(targetSession: String, id: String, scopedOnly: Boolean = false): TerminalScreen? =
        swipePreviewFrame(client.paneFrames, targetSession, id, state.selectedSession, scopedOnly)
            ?: swipeThumbnail(targetSession, id)
    val swipeTarget = swipe.target
    val destinationSession = swipeTarget?.session?.id ?: swipe.originSession
    val showingNeighbor = session == destinationSession && block == swipe.neighbor
    val showingOrigin = session == swipe.originSession && block == swipe.origin
    val swiping = swipeTarget != null && (showingNeighbor || showingOrigin)
    val crossTab = swiping && swipe.crossesBoundary
    val pendingPane = pendingArrival?.takeIf { it.session == session && it.target.pane.id == block }?.target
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
            val location = swipeLocation(effectiveTabs, block, swipeSession ?: requested.target.session)
            arrived = location?.copy(crossesTab = requested.target.crossesTab, crossesSession = requested.target.crossesSession)
                ?: requested.target
        }
        pendingArrival = null
    }
    LaunchedEffect(arrived) {
        val shown = arrived ?: return@LaunchedEffect
        delay(when { shown.crossesSession -> 750L; shown.crossesTab -> 650L; else -> 550L })
        arrived = null
    }
    val progress = if (crossTab && width > 0) (abs(swipe.offset) / width.toFloat()).coerceIn(0f, 1f) else 0f
    val lift = if (crossTab) tabPullbackLift(swipe.offset, width.toFloat()) else 0f
    val cardScale = 1f - (if (swipeTarget?.crossesSession == true) .14f else .10f) * lift
    val cardRadius = ((if (swipeTarget?.crossesSession == true) 22f else 18f) * lift).dp
    val outgoingAlpha = if (crossTab) 1f - 0.24f * progress else 1f
    val incomingBorderColor by animateColorAsState(
        targetValue = if (swipe.armed) colors.primary else colors.outline.copy(alpha = 0.65f),
        animationSpec = tween(FeedbackMillis),
        label = "TabCardBorder",
    )

    fun translation(isNeighbor: Boolean): Float {
        val adjacent = if (swipe.offset < 0) width else -width
        return if (isNeighbor) swipe.offset + adjacent else swipe.offset
    }

    fun cardModifier(isNeighbor: Boolean): Modifier {
        val tx = if (swiping) translation(isNeighbor) else 0f
        if (!crossTab) {
            return Modifier.fillMaxSize().graphicsLayer { translationX = tx }
        }
        val radius = cardRadius
        val shape = RoundedCornerShape(radius)
        val borderColor = if (isNeighbor) incomingBorderColor else colors.outline.copy(alpha = 0.55f)
        val borderWidth = if (isNeighbor && swipe.armed) 1.5.dp else 1.dp
        return Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationX = tx
                scaleX = cardScale
                scaleY = cardScale
                alpha = if (isNeighbor) 1f else outgoingAlpha
                this.shape = shape
                clip = true
            }
            .border(borderWidth, borderColor.copy(alpha = borderColor.alpha * lift.coerceIn(0f, 1f)), shape)
    }

    fun commitNeighbor(target: SwipeNeighbor, step: Int, startDistance: Float, frame: TerminalScreen?) {
        val committed = when {
            onOpenSwipe != null -> onOpenSwipe(target)
            target.crossesSession -> false
            onOpenPane != null -> onOpenPane(target.pane.id)
            else -> { onSwipe(step); true }
        }
        if (!committed) {
            swipe.settle(0f)
            return
        }
        if (width > 0) {
            swipe.drag(block, currentTab, target, startDistance, width, threshold(target), session, swipeSession?.label.orEmpty())
            swipe.settle(end = -step * width.toFloat(), frame = frame)
        }
        pendingArrival = PaneArrival(target, target.session?.id ?: session, client.navigationRequest.id)
    }

    val backdrop = if (crossTab) colors.surfaceContainerLowest else Color(palette.background)
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { width = it.width }
            .background(backdrop)
            .clipToBounds(),
    ) {
        if (swiping) {
            val other = if (showingNeighbor) swipe.origin else swipe.neighbor
            val otherSession = if (showingNeighbor) swipe.originSession else destinationSession
            val otherPane = if (showingNeighbor) swipe.originTab?.panes?.firstOrNull { it.id == other } else swipeTarget?.pane
            val otherIsNeighbor = !showingNeighbor
            Box(cardModifier(isNeighbor = otherIsNeighbor)) {
                val scopedOnly = swipeTarget?.crossesSession == true
                val snapshot = swipe.departingFrame.takeIf { showingNeighbor } ?: cached(otherSession, other, scopedOnly)
                if (snapshot != null) {
                    FocusedPanePreview(snapshot, fontSize, otherPane?.program?.supportsHiddenCursorInput == true)
                } else if (crossTab) {
                    CrossTabCardPlaceholder(otherPane?.program ?: ProgramIdentity.Terminal, otherPane?.title.orEmpty())
                } else {
                    PaneIdentityPreview(state, other)
                }
                if (crossTab) {
                    TabCardChromeOverlay(
                        isIncoming = otherIsNeighbor,
                        direction = swipe.direction,
                        armed = swipe.armed,
                        lift = lift,
                        outgoingLabel = if (scopedOnly) swipe.originSessionLabel else swipe.originTab?.label.orEmpty(),
                        sessionChange = scopedOnly,
                    )
                }
            }
        }
        Box(cardModifier(isNeighbor = showingNeighbor)) {
            key(client, session, block) {
                val target = client.keyTarget()
                val frame = client.screenForLayout(layout)
                if (frame != null && !client.navigationRequest.pending && session == state.selectedSession) {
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
                            view.keepAwakeMode = awake
                            view.interactive = acceptInput
                            view.terminalVoiceTyping = terminalVoiceTyping
                            view.controlled = controlled && acceptInput
                            view.imeEnterSubmits = imeEnterSubmits
                            view.imageInputTarget = client::imageInputTarget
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
                            view.onPaneDrag = if (!canSwipe && !swiping) null else { distance, active ->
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
                                            sourceSessionLabel = swipeSession?.label.orEmpty(),
                                        )
                                        if (thresholdCrossed) {
                                            if (!candidate.crossesSession) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                            else if (swipe.armed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                        }
                                    } else if (swipe.neighbor.isNotEmpty()) {
                                        swipe.cancel()
                                    }
                                } else if (swipe.neighbor.isNotEmpty()) {
                                    swipe.settle(0f)
                                }
                            }
                            view.onPaneDragEnd = if (!canSwipe && !swiping) null else { distance, velocity ->
                                val direction = if (distance < 0) 1 else -1
                                val presented = swipe.target.takeIf { swipe.originSession == session && swipe.origin == block }
                                val candidate = releasedSwipeNeighbor(presented, swipe.direction, swipe.armed,
                                    resolveNeighbor(direction), direction)
                                if (candidate == null) {
                                    swipe.settle(0f)
                                } else {
                                    val step = paneSwipeStep(distance, velocity, threshold(candidate), deliberate = candidate.crossesSession)
                                    if (step == 0) swipe.settle(0f)
                                    else commitNeighbor(candidate, step, distance, view.screen)
                                }
                            }
                            if (!client.bindTerminalView(block, view, acceptInput)) view.screen = frame
                        },
                    )
                    LaunchedEffect(mounted, controlled, acceptInput, windowFocused, client.keyboardRequest) {
                        val view = mounted ?: return@LaunchedEffect
                        if (controlled && acceptInput && windowFocused) {
                            view.requestFocus()
                            if (client.keyboardRequest == block) { view.keyboard(); client.keyboardShown() }
                        }
                    }
                } else {
                    val incoming = swipeTarget.takeIf { showingNeighbor } ?: pendingPane
                    val snapshot = cached(session, block, scopedOnly = incoming?.crossesSession == true)
                    if (snapshot != null) {
                        val program = incoming?.pane?.program ?: state.programs[block].takeIf { session == state.selectedSession }
                        FocusedPanePreview(snapshot, fontSize, program?.supportsHiddenCursorInput == true)
                    } else if (incoming?.crossesBoundary == true) {
                        CrossTabCardPlaceholder(incoming.pane.program, incoming.pane.title)
                    } else if (session == state.selectedSession) {
                        PaneIdentityPreview(state, block)
                    } else {
                        PanePreviewPlaceholder(ProgramIdentity.Loading, minimized = false)
                    }
                }
                if (crossTab) {
                    TabCardChromeOverlay(
                        isIncoming = showingNeighbor,
                        direction = swipe.direction,
                        armed = swipe.armed,
                        lift = lift,
                        outgoingLabel = if (swipeTarget?.crossesSession == true) swipe.originSessionLabel else swipe.originTab?.label.orEmpty(),
                        sessionChange = swipeTarget?.crossesSession == true,
                    )
                }
                AnimatedVisibility(
                    visible = layout.below && !crossTab,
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
        val dragging = swiping && !swipe.committing
        val reveal = if (swipeTarget != null && dragging) {
            val start = if (swipeTarget.crossesBoundary) 0f else with(density) { 12.dp.toPx() }
            // The session card resists more strongly, but its cue should be readable before arming.
            val revealDistance = threshold(swipeTarget) * if (swipeTarget.crossesSession) .40f else .65f
            ((abs(swipe.offset) - start) / revealDistance.coerceAtLeast(1f)).coerceIn(0f, 1f)
        } else 1f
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
                armed = if (dragging) if (crossTab) swipe.armed else abs(swipe.offset) >= paneThreshold else true,
                reveal = reveal,
                topInset = swipeIndicatorTop,
            )
        }
    }
}

@Composable private fun BoxScope.TabCardChromeOverlay(
    isIncoming: Boolean,
    direction: Int,
    armed: Boolean,
    lift: Float,
    outgoingLabel: String,
    sessionChange: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    if (isIncoming && direction != 0) {
        // Vertical accent strip along the approaching edge of the incoming tab card.
        val edgeAlign = if (direction > 0) Alignment.CenterStart else Alignment.CenterEnd
        val edgeColor by animateColorAsState(
            targetValue = if (armed) colors.primary else colors.outline,
            animationSpec = tween(FeedbackMillis),
            label = "IncomingTabEdge",
        )
        Box(
            Modifier
                .align(edgeAlign)
                .fillMaxHeight()
                .width(3.dp)
                .graphicsLayer { alpha = (lift * 1.4f).coerceIn(0f, 1f) }
                .background(edgeColor),
        )
    } else if (!isIncoming && outgoingLabel.isNotBlank()) {
        // Quiet outgoing tab chip tucked near the departing card's top-start corner.
        val chipAlpha = (lift * 1.3f).coerceIn(0f, 0.85f)
        val chipShape = RoundedCornerShape(9.dp)
        Row(
            Modifier
                .align(Alignment.TopStart)
                .padding(12.dp)
                .graphicsLayer { alpha = chipAlpha }
                .clip(chipShape)
                .background(colors.surfaceContainerHigh.copy(alpha = 0.88f))
                .border(0.8.dp, colors.outline.copy(alpha = 0.45f), chipShape)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            ChromeSymbol(if (sessionChange) ChromeIcon.SERVER else ChromeIcon.TAB, Modifier.size(13.dp), colors.onSurfaceVariant)
            Text(
                outgoingLabel,
                style = SettingsType.detail.copy(fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable private fun CrossTabCardPlaceholder(program: ProgramIdentity, title: String) {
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

private fun TerminalView.setFocusedAppearance(fontSize: Float, palette: TerminalPalette) {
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
