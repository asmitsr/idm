package ai.antigem.ui.settings

import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.ui.components.PageOverviewPillIcon
import ai.antigem.ui.components.floatingSwitcherHandleIcon
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.toggleRowSemantics
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import ai.antigem.i18n.L
import ai.antigem.ui.settings.search.SearchableSetting

private const val MIN_PILL_SCALE = 0.6f
private const val MAX_PILL_SCALE = 1.4f
private const val MIN_EDGE_HANDLE_SCALE = 0.7f
private const val MAX_EDGE_HANDLE_SCALE = 2.0f
private const val MIN_LOCK_HOLD_MS = 500
private const val MAX_LOCK_HOLD_MS = 3000

/** The page overview's mode as state: "SWITCHER" (the switcher pill opens it), "OWN_PILL" (a second pill) or "OFF". */
@Composable
fun rememberPageOverviewMode(): String {
    val context = LocalContext.current
    val prefs = remember(context) { AuthPreferences(context) }
    val mode by prefs.pageOverviewMode.collectAsState(initial = prefs.getPageOverviewModeSync())
    return mode
}

/** The collapsed switcher handle style as state: "PILL" (default) or "RIGHT_EDGE" (slim right-edge tab). */
@Composable
fun rememberFloatingSwitcherStyle(): String {
    val context = LocalContext.current
    val prefs = remember(context) { AuthPreferences(context) }
    val style by prefs.floatingSwitcherStyle.collectAsState(initial = prefs.getFloatingSwitcherStyleSync())
    return style
}

/**
 * Card 1 of Navigation pills: pill style (floating pill vs right-edge handle), edge handle size (when right-edge),
 * and overall switcher pill size.
 */
@Composable
fun SwitcherStyleAndSizeOptions(handleIcon: String) {
    val context = LocalContext.current
    val prefs = remember(context) { AuthPreferences(context) }
    val scope = rememberCoroutineScope()
    val mode = rememberPageOverviewMode()
    val pillStyle by prefs.floatingSwitcherStyle.collectAsState(initial = prefs.getFloatingSwitcherStyleSync())
    val edgeHandleScale by prefs.floatingSwitcherEdgeHandleScale.collectAsState(initial = prefs.getFloatingSwitcherEdgeHandleScaleSync())
    val switcherScale by prefs.floatingSwitcherScale.collectAsState(initial = prefs.getFloatingSwitcherScaleSync())
    val isRightEdge = pillStyle.equals("RIGHT_EDGE", ignoreCase = true)

    Column(modifier = Modifier.fillMaxWidth()) {
        SearchableSetting(
            SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.pillStyle,
            keywords = "edge handle right tab floating pill"
        ) {
            ChoiceRow(
                title = L.settings.switcherOverviewSettings.pillStyle,
                options = listOf(
                    Triple(
                        "PILL",
                        L.settings.switcherOverviewSettings.pillStyleFloating,
                        L.settings.switcherOverviewSettings.pillStyleFloatingDesc
                    ),
                    Triple(
                        "RIGHT_EDGE",
                        L.settings.switcherOverviewSettings.pillStyleRightEdge,
                        L.settings.switcherOverviewSettings.pillStyleRightEdgeDesc
                    )
                ),
                selected = pillStyle,
                onSelect = { s -> scope.launch { prefs.saveFloatingSwitcherStyle(s) } }
            )
        }
        if (isRightEdge) {
            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            Spacer(modifier = Modifier.height(14.dp))
            SearchableSetting(
                SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.edgeHandleSize,
                hint = L.settings.switcherOverviewSettings.edgeHandleSizeHint,
                keywords = "edge handle tab sidebar resize bigger smaller arrow"
            ) {
                EdgeHandleSizeSlider(
                    title = L.settings.switcherOverviewSettings.edgeHandleSize,
                    description = L.settings.switcherOverviewSettings.edgeHandleSizeHint,
                    value = edgeHandleScale,
                    onValueChange = { s -> scope.launch { prefs.saveFloatingSwitcherEdgeHandleScale(s) } }
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
        Spacer(modifier = Modifier.height(14.dp))
        SearchableSetting(SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.switcherPillSize, keywords = "scale bigger smaller floating") {
            PillSizeSlider(
                title = L.settings.switcherOverviewSettings.switcherPillSize,
                description = if (mode == "SWITCHER") L.settings.switcherOverviewSettings.thePillAndItsIcon else L.settings.switcherOverviewSettings.thePillAndItsOpenIcon,
                icon = floatingSwitcherHandleIcon(handleIcon),
                value = switcherScale,
                onValueChange = { s -> scope.launch { prefs.saveFloatingSwitcherScale(s) } }
            )
        }
    }
}

/**
 * Card 2 of Navigation pills: page overview settings (on/off, trigger pill, layout, scroll, two-finger tap, overview pill size).
 */
@Composable
fun SwitcherPageOverviewOptions() {
    val context = LocalContext.current
    val prefs = remember(context) { AuthPreferences(context) }
    val scope = rememberCoroutineScope()
    val mode = rememberPageOverviewMode()
    val layout by prefs.pageOverviewLayout.collectAsState(initial = prefs.getPageOverviewLayoutSync())
    val keepScroll by prefs.pageOverviewKeepScroll.collectAsState(initial = prefs.getPageOverviewKeepScrollSync())
    val twoFingerTap by prefs.pageOverviewTwoFingerTap.collectAsState(initial = prefs.getPageOverviewTwoFingerTapSync())
    val overviewPillScale by prefs.overviewPillScale.collectAsState(initial = prefs.getOverviewPillScaleSync())
    val overviewOn = mode == "SWITCHER" || mode == "OWN_PILL"
    val saveMode: (String) -> Unit = { m -> scope.launch { prefs.savePageOverviewMode(m) } }

    Column(modifier = Modifier.fillMaxWidth()) {
        SearchableSetting(
            SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.pageOverview, hint = L.settings.switcherOverviewSettings.everyPageAsACardWith,
            keywords = "cards pages tabs switcher"
        ) {
            SettingSwitchRow(
                title = L.settings.switcherOverviewSettings.pageOverview,
                description = L.settings.switcherOverviewSettings.everyPageAsACardWith,
                checked = overviewOn,
                onCheckedChange = { on -> saveMode(if (on) "SWITCHER" else "OFF") }
            )
        }
        if (overviewOn) {
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            Spacer(modifier = Modifier.height(12.dp))
            SearchableSetting(SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.openItWith, keywords = "overview pill switcher tap") {
                ChoiceRow(
                    title = L.settings.switcherOverviewSettings.openItWith,
                    options = listOf(
                        Triple(
                            "SWITCHER", L.settings.switcherOverviewSettings.theSwitcherPill,
                            L.settings.switcherOverviewSettings.aTapOnThePillOpens
                        ),
                        Triple(
                            "OWN_PILL", L.settings.switcherOverviewSettings.itsOwnPill,
                            L.settings.switcherOverviewSettings.aSecondPillOpensTheOverview
                        )
                    ),
                    selected = mode,
                    onSelect = saveMode
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            Spacer(modifier = Modifier.height(12.dp))
            SearchableSetting(SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.overviewLayout, keywords = "cards grid list fit") {
                ChoiceRow(
                    title = L.settings.switcherOverviewSettings.overviewLayout,
                    options = listOf(
                        Triple("LARGE", L.settings.switcherOverviewSettings.largeCards, L.settings.switcherOverviewSettings.twoBigCardsARowScrolls),
                        Triple("FIT", L.settings.switcherOverviewSettings.fitScreen, L.settings.switcherOverviewSettings.everyPageAtOnceNoScrolling),
                        Triple("LIST", L.common.list, L.settings.switcherOverviewSettings.namesAndStatusNoPictures)
                    ),
                    selected = layout,
                    onSelect = { l -> scope.launch { prefs.savePageOverviewLayout(l) } }
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            Spacer(modifier = Modifier.height(12.dp))
            SearchableSetting(
                SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.keepScrollPosition, hint = L.settings.switcherOverviewSettings.keepScrollPositionHint,
                keywords = "overview keep top"
            ) {
                SettingSwitchRow(
                    title = L.settings.switcherOverviewSettings.keepScrollPosition,
                    description = L.settings.switcherOverviewSettings.keepScrollPositionHint,
                    checked = keepScroll,
                    onCheckedChange = { on -> scope.launch { prefs.savePageOverviewKeepScroll(on) } }
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            Spacer(modifier = Modifier.height(12.dp))
            SearchableSetting(
                SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.twoFingerTap, hint = L.settings.switcherOverviewSettings.twoFingerTapHint,
                keywords = "gesture fingers overview open"
            ) {
                SettingSwitchRow(
                    title = L.settings.switcherOverviewSettings.twoFingerTap,
                    description = L.settings.switcherOverviewSettings.twoFingerTapHint,
                    checked = twoFingerTap,
                    onCheckedChange = { on -> scope.launch { prefs.savePageOverviewTwoFingerTap(on) } }
                )
            }
            if (mode == "OWN_PILL") {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                Spacer(modifier = Modifier.height(12.dp))
                SearchableSetting(
                    SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.overviewPillSize, hint = L.settings.switcherOverviewSettings.theOverviewsOwnPillAndIts,
                    keywords = "scale bigger smaller"
                ) {
                    PillSizeSlider(
                        title = L.settings.switcherOverviewSettings.overviewPillSize,
                        description = L.settings.switcherOverviewSettings.theOverviewsOwnPillAndIts,
                        icon = PageOverviewPillIcon,
                        value = overviewPillScale,
                        onValueChange = { s -> scope.launch { prefs.saveOverviewPillScale(s) } }
                    )
                }
            }
        }
    }
}

/**
 * Card 3 of Navigation pills: keep above input, lock in place, open-panel lock icon toggle, and long-press lock.
 */
@Composable
fun SwitcherBehaviorAndLockOptions() {
    val context = LocalContext.current
    val prefs = remember(context) { AuthPreferences(context) }
    val scope = rememberCoroutineScope()
    val keepAboveInput by prefs.floatingSwitcherKeepAboveInput.collectAsState(initial = prefs.getFloatingSwitcherKeepAboveInputSync())
    val locked by prefs.floatingSwitcherLocked.collectAsState(initial = prefs.getFloatingSwitcherLockedSync())
    val showLockButton by prefs.floatingSwitcherShowLockButton.collectAsState(initial = prefs.getFloatingSwitcherShowLockButtonSync())
    val longPressLock by prefs.floatingSwitcherLongPressLock.collectAsState(initial = prefs.getFloatingSwitcherLongPressLockSync())
    val longPressLockMs by prefs.floatingSwitcherLongPressLockMs.collectAsState(initial = prefs.getFloatingSwitcherLongPressLockMsSync())

    Column(modifier = Modifier.fillMaxWidth()) {
        SearchableSetting(
            SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.keepAboveTheInputBox, hint = L.settings.switcherOverviewSettings.keepAboveTheInputBoxHint,
            keywords = "keyboard typing pills floating"
        ) {
            SettingSwitchRow(
                title = L.settings.switcherOverviewSettings.keepAboveTheInputBox,
                description = L.settings.switcherOverviewSettings.keepAboveTheInputBoxHint,
                checked = keepAboveInput,
                onCheckedChange = { on -> scope.launch { prefs.saveFloatingSwitcherKeepAboveInput(on) } }
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
        Spacer(modifier = Modifier.height(12.dp))
        SearchableSetting(
            SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.lockThePillsInPlace,
            hint = L.settings.switcherOverviewSettings.draggingTheFloatingPillsMovesNothing, keywords = "drag move fixed pin floating"
        ) {
            SettingSwitchRow(
                title = L.settings.switcherOverviewSettings.lockThePillsInPlace,
                description = L.settings.switcherOverviewSettings.draggingTheFloatingPillsMovesNothing,
                checked = locked,
                onCheckedChange = { on -> scope.launch { prefs.saveFloatingSwitcherLocked(on) } }
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
        Spacer(modifier = Modifier.height(12.dp))
        SearchableSetting(
            SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.showLockButton,
            hint = L.settings.switcherOverviewSettings.showLockButtonHint, keywords = "hide remove lock icon expanded panel"
        ) {
            SettingSwitchRow(
                title = L.settings.switcherOverviewSettings.showLockButton,
                description = L.settings.switcherOverviewSettings.showLockButtonHint,
                checked = showLockButton,
                onCheckedChange = { show -> scope.launch { prefs.saveFloatingSwitcherShowLockButton(show) } }
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
        Spacer(modifier = Modifier.height(12.dp))
        SearchableSetting(
            SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.longPressLock,
            hint = L.settings.switcherOverviewSettings.longPressLockHint, keywords = "hold lock unlock collapsed pill"
        ) {
            SettingSwitchRow(
                title = L.settings.switcherOverviewSettings.longPressLock,
                description = L.settings.switcherOverviewSettings.longPressLockHint,
                checked = longPressLock,
                onCheckedChange = { on -> scope.launch { prefs.saveFloatingSwitcherLongPressLock(on) } }
            )
        }
        if (longPressLock) {
            Spacer(modifier = Modifier.height(10.dp))
            SearchableSetting(
                SettingsSection.FLOATING_PILLS, L.settings.switcherOverviewSettings.longPressLockDuration,
                hint = L.settings.switcherOverviewSettings.longPressLockDurationHint, keywords = "hold delay seconds time lock"
            ) {
                LockHoldDurationSlider(
                    title = L.settings.switcherOverviewSettings.longPressLockDuration,
                    description = L.settings.switcherOverviewSettings.longPressLockDurationHint,
                    valueMs = longPressLockMs,
                    onValueChange = { ms -> scope.launch { prefs.saveFloatingSwitcherLongPressLockMs(ms) } }
                )
            }
        }
    }
}

/** A title, the chosen option's explanation and one button per option (the first option is the default). */
@Composable
private fun ChoiceRow(
    title: String,
    options: List<Triple<String, String, String>>,
    selected: String,
    onSelect: (String) -> Unit
) {
    val current = options.firstOrNull { it.first == selected } ?: options.first()
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = current.third,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { (id, label, _) ->
                val isSelected = id == current.first
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { if (!isSelected) onSelect(id) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSelected) ClaudeTerracotta.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isSelected) ClaudeTerracotta else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
                    )
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) ClaudeTerracotta else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().toggleRowSemantics(checked, onCheckedChange),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = ClaudeTerracotta
            ),
            modifier = Modifier.mergedIntoRow()
        )
    }
}

/**
 * Size slider (60%–140% in 5% steps) with a preview of the collapsed pill at that size (the pill itself is hidden
 * behind Settings, so the preview shows the size while dragging).
 */
@Composable
private fun PillSizeSlider(
    title: String,
    description: String,
    icon: ImageVector,
    value: Float,
    onValueChange: (Float) -> Unit
) {
    var dragValue by remember(value) { mutableFloatStateOf(value.coerceIn(MIN_PILL_SCALE, MAX_PILL_SCALE)) }
    // saved once the slider rests, not on every step of the drag
    LaunchedEffect(dragValue) {
        if (dragValue != value) {
            delay(300)
            onValueChange(dragValue)
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${(dragValue * 100).roundToInt()}%",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = ClaudeTerracotta
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = description,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The collapsed pill at this size: 44dp with a 20dp icon at 100%, like the real one
            Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(24.dp * dragValue),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
                    shadowElevation = 4.dp,
                    modifier = Modifier.size(44.dp * dragValue)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = ClaudeTerracotta,
                            modifier = Modifier.size(20.dp * dragValue)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Slider(
                value = dragValue,
                onValueChange = { dragValue = (it * 20).roundToInt() / 20f },
                valueRange = MIN_PILL_SCALE..MAX_PILL_SCALE,
                steps = 15,
                colors = SliderDefaults.colors(
                    thumbColor = ClaudeTerracotta,
                    activeTrackColor = ClaudeTerracotta
                ),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/**
 * Right-edge handle size slider (70%–200% in 5% steps) with a live preview of the right-edge tab.
 */
@Composable
private fun EdgeHandleSizeSlider(
    title: String,
    description: String,
    value: Float,
    onValueChange: (Float) -> Unit
) {
    var dragValue by remember(value) { mutableFloatStateOf(value.coerceIn(MIN_EDGE_HANDLE_SCALE, MAX_EDGE_HANDLE_SCALE)) }
    LaunchedEffect(dragValue) {
        if (dragValue != value) {
            delay(300)
            onValueChange(dragValue)
        }
    }
    val previewScale = dragValue.coerceAtMost(1.45f)
    val edgeShape = RoundedCornerShape(
        topStart = 12.dp * previewScale,
        bottomStart = 12.dp * previewScale,
        topEnd = 0.dp,
        bottomEnd = 0.dp
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${(dragValue * 100).roundToInt()}%",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = ClaudeTerracotta
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = description,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(74.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Surface(
                    shape = edgeShape,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .width(24.dp * previewScale)
                        .height(48.dp * previewScale)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 2.dp * previewScale)
                                .width(3.dp * previewScale)
                                .height(18.dp * previewScale)
                                .clip(CircleShape)
                                .background(ClaudeTerracotta.copy(alpha = 0.75f))
                        )
                        Icon(
                            imageVector = Icons.Outlined.ChevronLeft,
                            contentDescription = null,
                            tint = ClaudeTerracotta,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(start = 3.dp * previewScale)
                                .size(14.dp * previewScale)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Slider(
                value = dragValue,
                onValueChange = { dragValue = (it * 20).roundToInt() / 20f },
                valueRange = MIN_EDGE_HANDLE_SCALE..MAX_EDGE_HANDLE_SCALE,
                steps = 25,
                colors = SliderDefaults.colors(
                    thumbColor = ClaudeTerracotta,
                    activeTrackColor = ClaudeTerracotta
                ),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/**
 * Hold duration slider (0.5s–3.0s in 0.1s steps) for long-press pill lock/unlock.
 */
@Composable
private fun LockHoldDurationSlider(
    title: String,
    description: String,
    valueMs: Int,
    onValueChange: (Int) -> Unit
) {
    var dragMs by remember(valueMs) {
        mutableFloatStateOf(valueMs.coerceIn(MIN_LOCK_HOLD_MS, MAX_LOCK_HOLD_MS).toFloat())
    }
    LaunchedEffect(dragMs) {
        val rounded = (dragMs / 100f).roundToInt() * 100
        if (rounded != valueMs) {
            delay(300)
            onValueChange(rounded)
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = String.format(java.util.Locale.US, "%.1fs", dragMs / 1000f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = ClaudeTerracotta
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = description,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
        )
        Slider(
            value = dragMs,
            onValueChange = { dragMs = ((it / 100f).roundToInt() * 100).coerceIn(MIN_LOCK_HOLD_MS, MAX_LOCK_HOLD_MS).toFloat() },
            valueRange = MIN_LOCK_HOLD_MS.toFloat()..MAX_LOCK_HOLD_MS.toFloat(),
            steps = 24,
            colors = SliderDefaults.colors(
                thumbColor = ClaudeTerracotta,
                activeTrackColor = ClaudeTerracotta
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
