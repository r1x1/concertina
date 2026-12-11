package io.github.r1x1.concertina

import android.net.Uri
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import kotlin.math.abs

@Composable internal fun FocusedPane(
    client: RexConnection, state: AppState, block: String, fontSize: Float, controlled: Boolean,
    acceptInput: Boolean, imeEnterSubmits: Boolean, onImage: (Uri,()->Unit)->Boolean, onPaste: ()->Boolean,
    onLink: (String)->Unit, onView: (TerminalView?)->Unit, onSwipe: (Int)->Unit, panes: List<String> = emptyList(),
    onNotice: (String)->Unit = {},
    tabs: List<SwipeTab> = emptyList(),
    onOpenPane: ((String) -> Boolean)? = null,
    terminalVoiceTyping: Boolean = false,
) {
    val layout by client.displayLayout.collectAsState()
    val palette = LocalTerminalPalette.current
    val colors = MaterialTheme.colorScheme
    val awake = LocalKeepScreenAwake.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val haptics = LocalHapticFeedback.current
    var mounted by remember(client) { mutableStateOf<TerminalView?>(null) }
    val latestOnView by rememberUpdatedState(onView)
    val session = client.navigationRequest.session ?: state.selectedSession
    val scope = rememberCoroutineScope()
    val swipe = remember(client, session, acceptInput) { PaneSwipe(scope) }
    var arrivedTab by remember(client, session) { mutableStateOf<SwipeNeighbor?>(null) }
    var width by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val paneThreshold = with(density) { 48.dp.toPx() }
    val tabThreshold = with(density) { 76.dp.toPx() }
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
    fun resolveNeighbor(step: Int): SwipeNeighbor? = resolveSwipeNeighbor(effectiveTabs, block, step)
    val canSwipe = acceptInput && width > 0 && (resolveNeighbor(1) != null || resolveNeighbor(-1) != null)
    fun cached(id: String): TerminalScreen? =
        (if (session == state.selectedSession) client.paneFrames[id] else null)
            ?: client.paneFrames[catalogThumbnailKey(session, id)]
    val showingNeighbor = block == swipe.neighbor
    val swiping = swipe.neighbor.isNotEmpty() && (showingNeighbor || block == swipe.origin)
    val crossTab = swiping && swipe.crossesTab
    LaunchedEffect(arrivedTab, crossTab) {
        if (!crossTab && arrivedTab != null) {
            delay(650)
            arrivedTab = null
        }
    }
    val progress = if (crossTab && width > 0) (abs(swipe.offset) / width.toFloat()).coerceIn(0f, 1f) else 0f
    val lift = if (crossTab) tabPullbackLift(swipe.offset, width.toFloat()) else 0f
    val cardScale = 1f - 0.10f * lift
    val cardRadius = (18f * lift).dp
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
        val committed = if (onOpenPane != null) {
            onOpenPane(target.pane.id)
        } else {
            onSwipe(step)
            true
        }
        if (!committed) {
            swipe.settle(0f)
            return
        }
        val activeThreshold = if (target.crossesTab) tabThreshold else paneThreshold
        swipe.drag(block, currentTab, target, startDistance, width, activeThreshold)
        swipe.settle(
            end = -step * width.toFloat(),
            frame = frame,
            durationMillis = if (target.crossesTab) TabNavigationMillis else NavigationMillis,
        )
        if (target.crossesTab) arrivedTab = target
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
            val otherIsNeighbor = !showingNeighbor
            Box(cardModifier(isNeighbor = otherIsNeighbor)) {
                val snapshot = if (showingNeighbor) swipe.departingFrame ?: cached(other) else cached(other)
                if (snapshot != null) {
                    FocusedPanePreview(snapshot, fontSize, state.programs[other]?.supportsHiddenCursorInput == true)
                } else if (crossTab && otherIsNeighbor) {
                    val incomingPane = swipe.target?.pane
                    CrossTabCardPlaceholder(
                        program = incomingPane?.program ?: state.programs[other] ?: ProgramIdentity.Terminal,
                        title = incomingPane?.title.orEmpty(),
                    )
                } else {
                    PaneIdentityPreview(state, other)
                }
                if (crossTab) {
                    TabCardChromeOverlay(
                        isIncoming = otherIsNeighbor,
                        direction = swipe.direction,
                        armed = swipe.armed,
                        lift = lift,
                        outgoingTab = swipe.originTab,
                    )
                }
            }
        }
        Box(cardModifier(isNeighbor = showingNeighbor)) {
            key(client, session, block) {
                val target = client.keyTarget()
                val frame = client.screenForLayout(layout)
                if (frame != null && !client.navigationRequest.pending) {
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
                            view.onInput = { input -> if (acceptInput && client.keyTarget() == target) client.type(input) }
                            view.onMouseClick = client::click
                            view.mouseTarget = client::keyTarget
                            view.onActivate = { keyboard -> if (acceptInput) client.takeControl(keyboard) }
                            view.onWheel = client::wheel
                            view.onScroll = client::scroll
                            view.onPaneSwipe = { step ->
                                val chosen = resolveNeighbor(step)
                                if (chosen != null) {
                                    arrivedTab = null
                                    if (width > 0) {
                                        val activeThreshold = if (chosen.crossesTab) tabThreshold else paneThreshold
                                        commitNeighbor(chosen, step, -step * activeThreshold, view.screen)
                                    } else if (onOpenPane != null) {
                                        if (onOpenPane(chosen.pane.id) && chosen.crossesTab) arrivedTab = chosen
                                    } else {
                                        onSwipe(step)
                                        if (chosen.crossesTab) arrivedTab = chosen
                                    }
                                }
                            }
                            view.onPaneDrag = if (!canSwipe) null else { distance, active ->
                                if (active) {
                                    arrivedTab = null
                                    val candidate = resolveNeighbor(if (distance < 0) 1 else -1)
                                    if (candidate != null) {
                                        val activeThreshold = if (candidate.crossesTab) tabThreshold else paneThreshold
                                        val thresholdCrossed = swipe.drag(
                                            block = block,
                                            sourceTab = currentTab,
                                            adjacent = candidate,
                                            distance = distance,
                                            width = width,
                                            threshold = activeThreshold,
                                        )
                                        if (thresholdCrossed) {
                                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                        }
                                    } else if (swipe.neighbor.isNotEmpty()) {
                                        swipe.cancel()
                                    }
                                } else if (swipe.neighbor.isNotEmpty()) {
                                    swipe.settle(0f)
                                }
                            }
                            view.onPaneDragEnd = if (!canSwipe) null else { distance, velocity ->
                                val candidate = resolveNeighbor(if (distance < 0) 1 else -1)
                                if (candidate == null) {
                                    swipe.settle(0f)
                                } else {
                                    val activeThreshold = if (candidate.crossesTab) tabThreshold else paneThreshold
                                    val step = paneSwipeStep(distance, velocity, activeThreshold)
                                    val chosen = if (step == 0) null else resolveNeighbor(step)
                                    if (chosen == null) swipe.settle(0f)
                                    else commitNeighbor(chosen, step, distance, view.screen)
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
                    val snapshot = cached(block)
                    if (snapshot != null) {
                        FocusedPanePreview(snapshot, fontSize, state.programs[block]?.supportsHiddenCursorInput == true)
                    } else if (crossTab && showingNeighbor) {
                        CrossTabCardPlaceholder(
                            program = state.programs[block] ?: ProgramIdentity.Terminal,
                            title = swipe.target?.pane?.title.orEmpty(),
                        )
                    } else {
                        PaneIdentityPreview(state, block)
                    }
                }
                if (crossTab) {
                    TabCardChromeOverlay(
                        isIncoming = showingNeighbor,
                        direction = swipe.direction,
                        armed = swipe.armed,
                        lift = lift,
                        outgoingTab = swipe.originTab,
                    )
                }
                AnimatedVisibility(
                    visible = layout.below && !crossTab,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
                    enter = fadeIn(tween(FeedbackMillis)),
                    exit = fadeOut(tween(DismissMillis)),
                ) {
                    val pillShape = RoundedCornerShape(14.dp)
                    Surface(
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
        // Unified morphing Tab Transition Pill (seamlessly appears on drag, morphs on commit/tab changes, and floats out).
        TabTransitionOverlay(
            crossTab = crossTab,
            committing = swipe.committing,
            dragOffset = swipe.offset,
            tabThreshold = tabThreshold,
            swipeTarget = swipe.target,
            swipeDirection = swipe.direction,
            swipeArmed = swipe.armed,
            arrivedTab = arrivedTab,
        )
    }
}

@Composable private fun BoxScope.TabTransitionOverlay(
    crossTab: Boolean,
    committing: Boolean,
    dragOffset: Float,
    tabThreshold: Float,
    swipeTarget: SwipeNeighbor?,
    swipeDirection: Int,
    swipeArmed: Boolean,
    arrivedTab: SwipeNeighbor?,
) {
    val activeTarget = if (crossTab) swipeTarget else arrivedTab
    var retained by remember { mutableStateOf<SwipeNeighbor?>(null) }
    var lastDirection by remember { mutableIntStateOf(0) }
    var latchedVisible by remember { mutableStateOf(false) }
    if (activeTarget != null) {
        SideEffect {
            retained = activeTarget
            if (crossTab && swipeDirection != 0) lastDirection = swipeDirection
        }
    }
    val displayed = activeTarget ?: retained ?: return
    val isDraggingUncommitted = crossTab && !committing && swipeTarget != null
    val dragReveal = (abs(dragOffset) / (tabThreshold * 0.65f).coerceAtLeast(1f)).coerceIn(0f, 1f)
    val visibility = remember { Animatable(0f) }

    LaunchedEffect(isDraggingUncommitted, activeTarget != null) {
        if (!isDraggingUncommitted) {
            latchedVisible = activeTarget != null
        } else if (visibility.value > 0.5f) {
            // Keep pill steadily visible when starting a follow-up cross-tab drag while already shown.
            latchedVisible = true
        }
    }

    val liveReveal = if (isDraggingUncommitted && !latchedVisible) dragReveal else null
    LaunchedEffect(liveReveal, activeTarget != null) {
        when {
            liveReveal != null -> visibility.snapTo(liveReveal)
            activeTarget != null -> visibility.animateTo(1f, tween(160, easing = FastOutSlowInEasing))
            else -> {
                visibility.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
                latchedVisible = false
                retained = null
            }
        }
    }

    val v = visibility.value
    if (v <= 0.001f && activeTarget == null) return

    val showingArrowDirection = if (crossTab && !committing) swipeDirection else 0
    val isArmed = if (crossTab && !committing) swipeArmed else true

    Box(
        Modifier
            .align(Alignment.TopCenter)
            .padding(top = 12.dp, start = 16.dp, end = 16.dp)
            .graphicsLayer {
                alpha = v
                val scale = 0.94f + 0.06f * v
                scaleX = scale
                scaleY = scale
                translationY = (-10.dp.toPx()) * (1f - v)
            },
    ) {
        TabTransitionPill(
            target = displayed,
            direction = showingArrowDirection,
            morphDirection = lastDirection,
            armed = isArmed,
        )
    }
}

@Composable private fun BoxScope.TabCardChromeOverlay(
    isIncoming: Boolean,
    direction: Int,
    armed: Boolean,
    lift: Float,
    outgoingTab: SwipeTab?,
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
    } else if (!isIncoming && outgoingTab != null) {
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
            ChromeSymbol(ChromeIcon.TAB, Modifier.size(13.dp), colors.onSurfaceVariant)
            Text(
                outgoingTab.label,
                style = SettingsType.detail.copy(fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable private fun TabTransitionPill(
    target: SwipeNeighbor,
    direction: Int,
    morphDirection: Int,
    armed: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val borderColor by animateColorAsState(
        targetValue = if (armed) colors.primary.copy(alpha = 0.72f) else colors.outline.copy(alpha = 0.62f),
        animationSpec = tween(FeedbackMillis),
        label = "TabPillBorder",
    )
    val badgeBg by animateColorAsState(
        targetValue = if (armed) colors.primary.copy(alpha = 0.16f) else colors.surfaceVariant,
        animationSpec = tween(FeedbackMillis),
        label = "TabPillBadgeBg",
    )
    val accentTint by animateColorAsState(
        targetValue = if (armed) colors.primary else colors.onSurfaceVariant,
        animationSpec = tween(FeedbackMillis),
        label = "TabPillTint",
    )
    val tab = target.tab
    Surface(
        shape = shape,
        color = colors.surfaceContainerHigh.copy(alpha = 0.95f),
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 6.dp,
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = if (direction == 0) {
                "Switched to tab ${tab.label}"
            } else {
                "Switch to tab ${tab.label}"
            }
        },
    ) {
        Row(
            Modifier
                .animateContentSize(tween(200, easing = FastOutSlowInEasing))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = direction < 0,
                enter = fadeIn(tween(150)) + expandHorizontally(tween(180, easing = FastOutSlowInEasing), expandFrom = Alignment.Start),
                exit = fadeOut(tween(130)) + shrinkHorizontally(tween(180, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Start),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChromeSymbol(ChromeIcon.LEFT, Modifier.size(15.dp), accentTint)
                    Spacer(Modifier.width(6.dp))
                }
            }
            Box(
                Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                ChromeSymbol(ChromeIcon.TAB, Modifier.size(14.dp), accentTint)
            }
            Spacer(Modifier.width(8.dp))
            AnimatedContent(
                targetState = target,
                contentKey = { it.tab.id },
                transitionSpec = {
                    val dir = if (morphDirection < 0) -1 else 1
                    (fadeIn(tween(160)) + slideInHorizontally(tween(180, easing = FastOutSlowInEasing)) { (it / 4) * dir }) togetherWith
                        (fadeOut(tween(110)) + slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { -(it / 4) * dir })
                },
                label = "TabPillLabel",
            ) { shown ->
                val shownTab = shown.tab
                Column(verticalArrangement = Arrangement.Center) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            shownTab.label,
                            style = SettingsType.paneTitle.copy(
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${shownTab.index + 1}/${shownTab.totalTabs}",
                            fontFamily = MonoUi,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (shownTab.panes.size > 1) {
                        Row(
                            Modifier.padding(top = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val visibleDots = shownTab.panes.size.coerceAtMost(7)
                            val activeDot = if (shownTab.panes.size <= 7) {
                                shown.paneIndexInTab
                            } else if (shown.paneIndexInTab == 0) 0 else visibleDots - 1
                            repeat(visibleDots) { dotIndex ->
                                val isLanding = dotIndex == activeDot
                                val dotWidth: Dp by animateDpAsState(
                                    targetValue = if (isLanding) 12.dp else 5.dp,
                                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                                    label = "TabDotWidth",
                                )
                                val dotColor by animateColorAsState(
                                    targetValue = if (isLanding) accentTint else colors.onSurfaceVariant.copy(alpha = 0.34f),
                                    animationSpec = tween(180),
                                    label = "TabDotColor",
                                )
                                Box(
                                    Modifier
                                        .width(dotWidth)
                                        .height(4.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                            }
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = direction > 0,
                enter = fadeIn(tween(150)) + expandHorizontally(tween(180, easing = FastOutSlowInEasing), expandFrom = Alignment.End),
                exit = fadeOut(tween(130)) + shrinkHorizontally(tween(180, easing = FastOutSlowInEasing), shrinkTowards = Alignment.End),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(6.dp))
                    ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(15.dp), accentTint)
                }
            }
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
