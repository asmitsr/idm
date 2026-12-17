package ai.antigem.ui.components

import ai.antigem.data.audio.ChatReadAloud
import ai.antigem.data.audio.ReadAloudState
import ai.antigem.i18n.L
import ai.antigem.theme.ClaudeTerracotta
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.VerticalAlignCenter
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/** Compact speed pill (e.g. "1x") opening a dropdown of preset playback speeds (0.5x – 2x). */
@Composable
fun ReadAloudSpeedChip(
    speed: Float,
    onSelectSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val label = ChatReadAloud.formatSpeed(speed)
    val a11yDesc = "${L.components.readAloud.playbackSpeed}, $label"

    Box(modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = ClaudeTerracotta.copy(alpha = 0.12f),
            border = BorderStroke(0.5.dp, ClaudeTerracotta.copy(alpha = 0.35f)),
            modifier = Modifier
                .a11yMinTouchTarget(LocalTalkBackOn.current)
                .clip(RoundedCornerShape(10.dp))
                .semantics { contentDescription = a11yDesc }
                .clickable(role = Role.Button) { expanded = true }
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = ClaudeTerracotta,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            ChatReadAloud.SPEEDS.forEach { preset ->
                val selected = preset == speed
                DropdownMenuItem(
                    text = {
                        Text(
                            text = ChatReadAloud.formatSpeed(preset),
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) ClaudeTerracotta else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = ClaudeTerracotta,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelectSpeed(preset)
                    }
                )
            }
        }
    }
}

/**
 * Inline Read Aloud controls placed in an assistant message footer:
 * - Idle: a single Play icon matching Copy / Retry.
 * - Active on this message: Pause/Resume toggle + Stop + Speed dropdown pill.
 */
@Composable
fun MessageReadAloudControls(
    messageId: String,
    content: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by ChatReadAloud.state.collectAsState()
    val isThisMessage = state.targetId == messageId && state.isActive

    if (!isThisMessage) {
        IconButton(
            onClick = { ChatReadAloud.playMessage(context, messageId, content) },
            modifier = modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.PlayArrow,
                contentDescription = L.components.readAloud.readAloud,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                modifier = Modifier.size(17.dp)
            )
        }
    } else {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(14.dp),
            color = ClaudeTerracotta.copy(alpha = 0.08f),
            border = BorderStroke(0.8.dp, ClaudeTerracotta.copy(alpha = 0.28f))
        ) {
            Row(
                modifier = Modifier.padding(start = 2.dp, end = 5.dp, top = 1.dp, bottom = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = {
                        when {
                            state.isLoading -> ChatReadAloud.stop()
                            state.isPlaying -> ChatReadAloud.pause()
                            else -> ChatReadAloud.resume(context)
                        }
                    },
                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(26.dp)
                ) {
                    if (state.isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.8.dp,
                            color = ClaudeTerracotta
                        )
                    } else {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = if (state.isPlaying) L.common.pause else L.components.readAloud.resume,
                            tint = ClaudeTerracotta,
                            modifier = Modifier.size(if (state.isPlaying) 16.dp else 17.dp)
                        )
                    }
                }

                IconButton(
                    onClick = { ChatReadAloud.stop() },
                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Stop,
                        contentDescription = L.common.stop,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                        modifier = Modifier.size(16.dp)
                    )
                }

                ReadAloudSpeedChip(
                    speed = state.speed,
                    onSelectSpeed = { ChatReadAloud.setSpeed(context, it) }
                )
            }
        }
    }
}

/**
 * Slim mini-bar above the chat composer shown whenever Read Aloud is active (both full replies and
 * selected text), so Pause / Stop / Speed stay one tap away even after scrolling or clearing selection.
 * Tapping the preview text opens the full-screen [ReadAloudReaderOverlay] with real-time highlighting.
 */
@Composable
fun ChatReadAloudBar(
    visible: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by ChatReadAloud.state.collectAsState()
    var showReader by remember { mutableStateOf(false) }

    LaunchedEffect(state.isActive) {
        if (!state.isActive) showReader = false
    }

    if (showReader && state.isActive) {
        ReadAloudReaderOverlay(
            state = state,
            onDismiss = { showReader = false }
        )
    }

    AnimatedVisibility(
        visible = visible && state.isActive,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 3.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, ClaudeTerracotta.copy(alpha = 0.32f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            role = Role.Button,
                            onClickLabel = L.components.readAloud.openReader
                        ) { showReader = true }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = ClaudeTerracotta
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = null,
                            tint = if (state.isPaused) MaterialTheme.colorScheme.onSurfaceVariant else ClaudeTerracotta,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    val fallbackLabel = if (state.isSelection) L.components.readAloud.readingSelection else L.components.readAloud.readingReply
                    val line = state.preview.ifBlank { fallbackLabel }
                    val shownText = if (state.isPaused) "${L.common.paused} · $line" else line
                    Text(
                        text = shownText,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    Spacer(modifier = Modifier.width(2.dp))

                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowUp,
                        contentDescription = L.components.readAloud.openReader,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(16.dp)
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                ReadAloudSpeedChip(
                    speed = state.speed,
                    onSelectSpeed = { ChatReadAloud.setSpeed(context, it) }
                )

                Spacer(modifier = Modifier.width(2.dp))

                IconButton(
                    onClick = {
                        when {
                            state.isLoading -> ChatReadAloud.stop()
                            state.isPlaying -> ChatReadAloud.pause()
                            else -> ChatReadAloud.resume(context)
                        }
                    },
                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(30.dp)
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = if (state.isPlaying) L.common.pause else L.components.readAloud.resume,
                        tint = ClaudeTerracotta,
                        modifier = Modifier.size(if (state.isPlaying) 18.dp else 19.dp)
                    )
                }

                IconButton(
                    onClick = { ChatReadAloud.stop() },
                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Stop,
                        contentDescription = L.common.stop,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Full-screen Read Aloud reader covering the chat:
 * - Shows every spoken sentence (preserving paragraphs) with real-time sentence + word highlighting.
 * - Tap any sentence to jump and replay from there.
 * - Auto-scrolls smoothly when enabled, pauses automatically if you manually scroll away (showing a
 *   "Back to current" pill), and includes an explicit Auto-scroll ON/OFF toggle button.
 * - Collapsing (Back or top-left chevron) keeps playback running; Stop ends playback and closes.
 */
@Composable
private fun ReadAloudReaderOverlay(
    state: ReadAloudState,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val segments = state.segments
    val activeIndex = state.segmentIndex.coerceIn(0, (segments.size - 1).coerceAtLeast(0))
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = if (segments.isNotEmpty()) (activeIndex - 1).coerceAtLeast(0) else 0
    )

    var autoScrollEnabled by remember { mutableStateOf(true) }
    var userDetached by remember { mutableStateOf(false) }
    var isProgrammaticScroll by remember { mutableStateOf(false) }
    var didInitialScroll by remember { mutableStateOf(false) }
    val isUserDragging by listState.interactionSource.collectIsDraggedAsState()

    // -1 = active sentence is above the viewport, 1 = below, 0 = visible
    val offscreenDirection by remember(listState, activeIndex, segments.size) {
        derivedStateOf {
            if (segments.isEmpty()) return@derivedStateOf 0
            val visible = listState.layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) 0
            else when {
                activeIndex < visible.first().index -> -1
                activeIndex > visible.last().index -> 1
                else -> 0
            }
        }
    }

    suspend fun scrollToSegment(index: Int, animate: Boolean) {
        if (segments.isEmpty()) return
        val clamped = index.coerceIn(0, segments.lastIndex)
        val layout = listState.layoutInfo
        val viewportH = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(0)
        val topOffset = -(viewportH / 4)
        isProgrammaticScroll = true
        try {
            if (animate) listState.animateScrollToItem(clamped, topOffset)
            else listState.scrollToItem(clamped, topOffset)
        } finally {
            isProgrammaticScroll = false
        }
    }

    // Jump straight to the active sentence once segments are ready when the overlay opens.
    LaunchedEffect(segments.isNotEmpty()) {
        if (segments.isNotEmpty() && !didInitialScroll) {
            didInitialScroll = true
            scrollToSegment(activeIndex, animate = false)
        }
    }

    // Detect manual scrolling away (touch drag or mouse wheel) and auto-reattach if scrolled back into view.
    LaunchedEffect(isUserDragging, listState.isScrollInProgress, offscreenDirection) {
        if (!isProgrammaticScroll && (isUserDragging || listState.isScrollInProgress) && offscreenDirection != 0) {
            userDetached = true
        } else if (userDetached && !isUserDragging && !listState.isScrollInProgress && offscreenDirection == 0) {
            userDetached = false
        }
    }

    // Smooth auto-scroll whenever the active sentence leaves the comfortable reading zone.
    LaunchedEffect(activeIndex, autoScrollEnabled, userDetached, isUserDragging, segments.size) {
        if (!didInitialScroll || segments.isEmpty()) return@LaunchedEffect
        if (!autoScrollEnabled || userDetached || isUserDragging) return@LaunchedEffect
        val layout = listState.layoutInfo
        val viewportH = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(1)
        val itemInfo = layout.visibleItemsInfo.firstOrNull { it.index == activeIndex }
        val comfortablyVisible = itemInfo != null &&
            itemInfo.offset >= layout.viewportStartOffset + (viewportH * 0.08f) &&
            (itemInfo.offset + itemInfo.size) <= layout.viewportEndOffset - (viewportH * 0.18f)
        if (!comfortablyVisible) {
            scrollToSegment(activeIndex, animate = true)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Top bar: Collapse, title + progress counter, Auto-scroll toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Outlined.KeyboardArrowDown,
                            contentDescription = L.components.readAloud.collapseReader,
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.isSelection) L.components.readAloud.readingSelection else L.components.readAloud.readAloud,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (segments.isNotEmpty()) {
                            val statusPrefix = if (state.isPaused) "${L.common.paused} · " else ""
                            Text(
                                text = "$statusPrefix${activeIndex + 1} / ${segments.size}",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Explicit Auto-scroll ON / OFF chip
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (autoScrollEnabled) ClaudeTerracotta.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        border = BorderStroke(
                            1.dp,
                            if (autoScrollEnabled) ClaudeTerracotta.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .toggleable(
                                value = autoScrollEnabled,
                                role = Role.Switch
                            ) { next ->
                                autoScrollEnabled = next
                                if (next) {
                                    userDetached = false
                                    scope.launch { scrollToSegment(activeIndex, animate = true) }
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.VerticalAlignCenter,
                                contentDescription = null,
                                tint = if (autoScrollEnabled) ClaudeTerracotta else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = L.components.readAloud.autoScroll,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (autoScrollEnabled) ClaudeTerracotta else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))

                // Main scrollable text body with real-time highlighting + floating "Back to current" pill
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (segments.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                color = ClaudeTerracotta,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp)
                        ) {
                            itemsIndexed(
                                items = segments,
                                key = { index, _ -> index }
                            ) { index, segment ->
                                val isCurrent = index == activeIndex
                                val isPlayed = index < activeIndex
                                val topGap = if (segment.paragraphBreakBefore) 14.dp else 3.dp

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = topGap)
                                ) {
                                    if (isCurrent) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = ClaudeTerracotta.copy(alpha = 0.10f),
                                            border = BorderStroke(1.dp, ClaudeTerracotta.copy(alpha = 0.28f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable {
                                                    userDetached = false
                                                    ChatReadAloud.seekTo(context, index, playIfPaused = true)
                                                }
                                        ) {
                                            ActiveSegmentText(
                                                text = segment.text,
                                                segmentIndex = index,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = segment.text,
                                            fontSize = 17.sp,
                                            lineHeight = 27.sp,
                                            color = if (isPlayed) {
                                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f)
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    userDetached = false
                                                    ChatReadAloud.seekTo(context, index, playIfPaused = true)
                                                }
                                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            item(key = "reader_bottom_spacer") {
                                Spacer(modifier = Modifier.height(64.dp))
                            }
                        }
                    }

                    // Floating pill whenever the active sentence is off-screen (manual scroll away or auto-scroll off)
                    androidx.compose.animation.AnimatedVisibility(
                        visible = offscreenDirection != 0 && segments.isNotEmpty(),
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 4.dp,
                            shadowElevation = 6.dp,
                            border = BorderStroke(1.dp, ClaudeTerracotta.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .clickable(role = Role.Button) {
                                    userDetached = false
                                    scope.launch { scrollToSegment(activeIndex, animate = true) }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (offscreenDirection < 0) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = ClaudeTerracotta,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = L.components.readAloud.backToCurrent,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ClaudeTerracotta
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))

                // Bottom playback controls: Speed · Previous · Play/Pause · Next · Stop
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ReadAloudSpeedChip(
                        speed = state.speed,
                        onSelectSpeed = { ChatReadAloud.setSpeed(context, it) }
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val canPrev = activeIndex > 0 && segments.isNotEmpty()
                        IconButton(
                            onClick = {
                                userDetached = false
                                ChatReadAloud.seekTo(context, activeIndex - 1, playIfPaused = false)
                            },
                            enabled = canPrev
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SkipPrevious,
                                contentDescription = L.components.readAloud.previousSentence,
                                tint = if (canPrev) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                                modifier = Modifier.size(26.dp)
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = ClaudeTerracotta,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    when {
                                        state.isLoading -> ChatReadAloud.stop()
                                        state.isPlaying -> ChatReadAloud.pause()
                                        else -> ChatReadAloud.resume(context)
                                    }
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (state.isLoading) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.2.dp,
                                        modifier = Modifier.size(20.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                        contentDescription = if (state.isPlaying) L.common.pause else L.components.readAloud.resume,
                                        tint = Color.White,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                        }

                        val canNext = activeIndex < segments.lastIndex && segments.isNotEmpty()
                        IconButton(
                            onClick = {
                                userDetached = false
                                ChatReadAloud.seekTo(context, activeIndex + 1, playIfPaused = false)
                            },
                            enabled = canNext
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SkipNext,
                                contentDescription = L.components.readAloud.nextSentence,
                                tint = if (canNext) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            ChatReadAloud.stop()
                            onDismiss()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Stop,
                            contentDescription = L.common.stop,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Renders only the currently playing sentence with word-level highlighting driven by [ChatReadAloud.progress].
 * Isolating the [ChatReadAloud.progress] collection here keeps the rest of the overlay from recomposing per word.
 */
@Composable
private fun ActiveSegmentText(
    text: String,
    segmentIndex: Int,
    modifier: Modifier = Modifier
) {
    val progress by ChatReadAloud.progress.collectAsState()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val playedColor = onSurface.copy(alpha = 0.62f)
    val wordBg = ClaudeTerracotta.copy(alpha = 0.28f)

    val wStart = if (progress.segmentIndex == segmentIndex) progress.wordStart.coerceIn(0, text.length) else 0
    val wEnd = if (progress.segmentIndex == segmentIndex) progress.wordEnd.coerceIn(wStart, text.length) else 0

    val annotated = remember(text, wStart, wEnd, onSurface) {
        buildAnnotatedString {
            append(text)
            if (wStart > 0) {
                addStyle(SpanStyle(color = playedColor), 0, wStart)
            }
            if (wEnd > wStart) {
                addStyle(
                    SpanStyle(
                        background = wordBg,
                        color = onSurface,
                        fontWeight = FontWeight.SemiBold
                    ),
                    wStart,
                    wEnd
                )
            }
        }
    }

    Text(
        text = annotated,
        fontSize = 17.sp,
        lineHeight = 27.sp,
        color = onSurface,
        modifier = modifier
    )
}
