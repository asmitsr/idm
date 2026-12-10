package ai.antigem.ui.settings.search

import ai.antigem.data.jarvis.JarvisMcp
import ai.antigem.i18n.L
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.ui.settings.SettingsSection
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import ai.antigem.ui.components.LocalTalkBackOn
import ai.antigem.ui.components.a11yMinTouchTarget

/** Recent searches and recently opened results, kept on the phone. */
internal object SettingsSearchRecents {
    private const val MAX = 6
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("settings_search", Context.MODE_PRIVATE)

    private fun read(context: Context, key: String): List<String> = runCatching {
        val a = JSONArray(prefs(context).getString(key, "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    private fun write(context: Context, key: String, list: List<String>) {
        prefs(context).edit().putString(key, JSONArray(list).toString()).apply()
    }

    fun queries(context: Context) = read(context, "queries")
    fun opened(context: Context) = read(context, "opened")

    fun addQuery(context: Context, q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        write(context, "queries", (listOf(t) + queries(context).filterNot { it.equals(t, ignoreCase = true) }).take(MAX))
    }

    fun removeQuery(context: Context, q: String) = write(context, "queries", queries(context) - q)
    fun clearQueries(context: Context) = write(context, "queries", emptyList())

    fun addOpened(context: Context, id: String) = write(context, "opened", (listOf(id) + opened(context).filter { it != id }).take(MAX))
}

/** The icon and color of a top page, as on the main Settings page. */
@Composable
private fun topIcon(section: SettingsSection): Pair<ImageVector, Color> {
    val c = ai.antigem.theme.AppColors
    return when (section) {
        SettingsSection.THEMES -> Icons.Outlined.Palette to c.accentPink
        SettingsSection.LANGUAGE -> Icons.Outlined.Translate to c.accentTeal
        SettingsSection.APPEARANCE -> Icons.Outlined.Tune to c.accentAlt
        SettingsSection.PETS -> Icons.Outlined.Pets to c.accentPink
        SettingsSection.HOME_SCREEN -> Icons.Outlined.Widgets to c.accentTeal
        SettingsSection.FILE_PICKER -> Icons.Outlined.FolderShared to c.warning
        SettingsSection.SERVERS -> Icons.Outlined.Dns to c.info
        SettingsSection.AGENTS -> Icons.Outlined.SmartToy to MaterialTheme.colorScheme.primary
        SettingsSection.ANTIGRAVITY -> Icons.Outlined.RocketLaunch to ai.antigem.theme.GeminiBlue
        SettingsSection.CLAUDE -> Icons.Outlined.AutoAwesome to ai.antigem.ui.components.ClaudeAccent
        SettingsSection.OPENCODE -> Icons.Outlined.Code to ai.antigem.ui.components.OpenCodeAccent
        SettingsSection.CODEX -> Icons.Outlined.Terminal to ai.antigem.ui.components.CodexAccent
        SettingsSection.DSH -> Icons.Outlined.Terminal to ai.antigem.ui.components.DshAccent
        SettingsSection.LOCAL -> Icons.Outlined.Memory to ai.antigem.ui.components.LocalAccent
        SettingsSection.TEAMS -> Icons.Outlined.Groups to c.accentIndigo
        SettingsSection.JARVIS -> Icons.Outlined.RecordVoiceOver to c.accentTeal
        SettingsSection.WEBVIEW_EXTENSIONS -> Icons.Outlined.Extension to c.accentAlt
        SettingsSection.SLASH_COMMANDS -> Icons.Outlined.Bolt to c.warning
        SettingsSection.TERMINAL -> Icons.Outlined.Terminal to c.accentIndigo
        SettingsSection.NETWORK_INTERCEPTOR -> Icons.Outlined.NetworkCheck to c.accentTeal
        SettingsSection.BACKUPS -> Icons.Outlined.Backup to c.info
        SettingsSection.DATA_PROTECTION -> Icons.Outlined.Security to c.success
        SettingsSection.PROJECT_CHECKPOINTS -> Icons.Outlined.History to c.info
        SettingsSection.CONNECT_PC -> Icons.Outlined.Computer to c.accentTeal
        SettingsSection.STEM_RENDERING -> Icons.Outlined.Science to c.accentTeal
        SettingsSection.DIAGNOSTICS -> Icons.Outlined.Speed to c.success
        SettingsSection.TERMUX_SUPPORT -> Icons.Outlined.Cable to c.accentIndigo
        SettingsSection.X11_DESKTOP -> Icons.Outlined.DesktopWindows to c.accentIndigo
        SettingsSection.UTILITIES -> Icons.Outlined.Handyman to c.accentTeal
        SettingsSection.GITHUB -> Icons.Outlined.AccountTree to c.accentAlt
        SettingsSection.REA -> Icons.Outlined.BugReport to c.accentPink
        SettingsSection.ANDROID_DEV -> Icons.Outlined.Android to c.success
        SettingsSection.ADB_CONNECT, SettingsSection.ANDROID_AUTOMATION -> Icons.Outlined.PhoneAndroid to c.accentTeal
        SettingsSection.UPDATES -> Icons.Outlined.SystemUpdateAlt to c.info
        SettingsSection.TROUBLESHOOT -> Icons.Outlined.HealthAndSafety to c.warning
        SettingsSection.ABOUT -> Icons.Outlined.Info to c.accentAlt
        else -> Icons.Outlined.Settings to MaterialTheme.colorScheme.primary
    }
}

/** The pill at the top of the main Settings page; a tap opens search. */
@Composable
fun SettingsSearchPill(onClick: () -> Unit) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(ai.antigem.theme.AppColors.card)
            .border(BorderStroke(1.dp, onSurface.copy(alpha = 0.06f)), RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.Search, null, tint = onSurface.copy(alpha = 0.6f), modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(L.settings.search.searchSettings, fontSize = 15.sp, color = onSurface.copy(alpha = 0.6f))
    }
}

/**
 * Settings search: a field with the keyboard up, recent searches and recently opened results while it is empty,
 * results grouped by page while typing (every keystroke, no waiting). [onOpen] opens a result's page.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    index: SettingsSearchIndex?,
    onOpen: (SettingsIndexEntry) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val onSurface = MaterialTheme.colorScheme.onSurface
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // recents are read again after a change here
    var recentTick by remember { mutableIntStateOf(0) }
    val recentQueries = remember(recentTick) { SettingsSearchRecents.queries(context) }
    val recentOpened = remember(recentTick, index) {
        SettingsSearchRecents.opened(context).mapNotNull { id -> index?.byId(id) }
    }
    val hits = remember(index, query) { index?.search(query).orEmpty() }
    val open: (SettingsIndexEntry) -> Unit = { e ->
        if (query.isNotBlank()) SettingsSearchRecents.addQuery(context, query)
        SettingsSearchRecents.addOpened(context, e.id)
        keyboard?.hide()
        onOpen(e)
    }

    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }

    // TalkBack only: the results' count (or "nothing found") is said once typing pauses, since the list changes silently
    val talkBackOn = ai.antigem.ui.components.rememberTalkBackOn()
    val view = LocalView.current
    if (talkBackOn) {
        LaunchedEffect(query, index) {
            if (query.isBlank() || index == null) return@LaunchedEffect
            kotlinx.coroutines.delay(700)
            @Suppress("DEPRECATION")
            view.announceForAccessibility(
                if (hits.isEmpty()) L.settings.search.nothingFoundForQuery(query.trim()) else L.settings.search.countResults(hits.size)
            )
        }
    }

    Column(Modifier.fillMaxSize()) {
        // the field
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, L.settings.search.closeSearch, tint = onSurface)
            }
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(ai.antigem.theme.AppColors.card)
                    .border(BorderStroke(1.dp, ClaudeTerracotta.copy(alpha = 0.55f)), RoundedCornerShape(24.dp))
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Search, null, tint = onSurface.copy(alpha = 0.6f), modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f).heightIn(min = 46.dp), contentAlignment = Alignment.CenterStart) {
                    // the field itself is named "Search settings": the placeholder isn't read a second time
                    if (query.isEmpty()) Text(
                        L.settings.search.searchSettings, fontSize = 15.sp, color = onSurface.copy(alpha = 0.45f),
                        modifier = Modifier.clearAndSetSemantics { }
                    )
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 15.sp, color = onSurface),
                        cursorBrush = SolidColor(ClaudeTerracotta),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        // the keyboard's search key opens the best result
                        keyboardActions = KeyboardActions(onSearch = { hits.firstOrNull()?.let { open(it.entry) } }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus)
                            .semantics { contentDescription = L.settings.search.searchSettings }
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Outlined.Close, L.settings.search.clearSearch, tint = onSurface.copy(alpha = 0.6f), modifier = Modifier.size(19.dp))
                    }
                }
            }
        }
        HorizontalDivider(thickness = 0.8.dp, color = onSurface.copy(alpha = 0.08f))

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (query.isBlank()) {
                if (recentQueries.isNotEmpty()) {
                    item(key = "rq") {
                        Column {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                SectionTitle(L.settings.search.recentSearches, Modifier.weight(1f))
                                Text(
                                    L.common.clear, fontSize = 12.5.sp, color = ClaudeTerracotta,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                        .clickable { SettingsSearchRecents.clearQueries(context); recentTick++ }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                recentQueries.forEach { q ->
                                    Row(
                                        Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(ai.antigem.theme.AppColors.card)
                                            .clickable { onQueryChange(q) }
                                            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(q, fontSize = 13.sp, color = onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 180.dp))
                                        Box(
                                            Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp).clip(CircleShape)
                                                .clickable { SettingsSearchRecents.removeQuery(context, q); recentTick++ },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Outlined.Close, L.settings.search.removeQuery(q), tint = onSurface.copy(alpha = 0.5f), modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (recentOpened.isNotEmpty()) {
                    item(key = "ro") {
                        Column {
                            Spacer(Modifier.height(6.dp))
                            SectionTitle(L.settings.search.recentlyOpened, Modifier.padding(horizontal = 4.dp))
                            Spacer(Modifier.height(6.dp))
                            ResultCard(recentOpened.map { SettingsHit(it, 0, emptyList()) }, showTop = true, onOpen = open)
                        }
                    }
                }
                if (recentQueries.isEmpty() && recentOpened.isEmpty()) {
                    item(key = "hint") {
                        Text(
                            L.settings.search.searchEverySettingByItsName, fontSize = 13.sp, color = onSurface.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 28.dp)
                        )
                    }
                }
            } else if (hits.isEmpty()) {
                item(key = "none") {
                    Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(L.settings.search.nothingFoundForQuery(query.trim()), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = onSurface)
                        Spacer(Modifier.height(4.dp))
                        Text(L.settings.search.tryOtherWordsLikeKeyboardOr, fontSize = 13.sp, color = onSurface.copy(alpha = 0.55f))
                    }
                }
            } else {
                item(key = "count") {
                    Text(L.settings.search.countResults(hits.size), fontSize = 11.5.sp, color = onSurface.copy(alpha = 0.5f),
                        modifier = Modifier.padding(horizontal = 6.dp))
                }
                // one card per top page, in the order of each page's best result
                val groups = LinkedHashMap<SettingsSection, MutableList<SettingsHit>>()
                for (h in hits) groups.getOrPut(SettingsSearchData.top(h.entry.section)) { ArrayList() }.add(h)
                items(groups.entries.toList(), key = { "g" + it.key.name }) { (top, list) ->
                    Column {
                        val (icon, tint) = topIcon(top)
                        Row(Modifier.padding(start = 6.dp, top = 6.dp, bottom = 6.dp).semantics { heading() }, verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(top.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = tint)
                        }
                        ResultCard(list, showTop = false, onOpen = open)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = ClaudeTerracotta, modifier = modifier.semantics { heading() })
}

/** Results in one rounded card, like a Settings page's rows. */
@Composable
private fun ResultCard(hits: List<SettingsHit>, showTop: Boolean, onOpen: (SettingsIndexEntry) -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val onSurface = MaterialTheme.colorScheme.onSurface
    Column(
        Modifier.fillMaxWidth().clip(shape).background(ai.antigem.theme.AppColors.card)
            .border(BorderStroke(1.dp, onSurface.copy(alpha = 0.06f)), shape)
    ) {
        hits.forEachIndexed { i, h ->
            ResultRow(h, showTop, onOpen)
            if (i < hits.lastIndex) HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.6.dp, color = onSurface.copy(alpha = 0.07f))
        }
    }
}

private fun highlighted(text: String, ranges: List<IntRange>, color: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    for (r in ranges) {
        if (r.first < 0 || r.last >= text.length) continue
        addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), r.first, r.last + 1)
    }
}

/** A Jarvis setting's value for the result's right side: "On", "Dark", "1.2". */
private fun shownValue(v: Any?): String? = when (v) {
    null -> null
    is Boolean -> if (v) L.common.on else L.common.off
    is Float, is Double -> (v as Number).toDouble().let { d -> if (d == Math.floor(d)) d.toLong().toString() else "%.2f".format(d).trimEnd('0') }
    else -> v.toString().takeIf { it.isNotBlank() }?.let { s ->
        // ENUM_NAMES read as words
        if (s.matches(Regex("[A-Z_]+"))) s.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() } else s
    }?.take(22)
}

@Composable
private fun ResultRow(hit: SettingsHit, showTop: Boolean, onOpen: (SettingsIndexEntry) -> Unit) {
    val e = hit.entry
    val onSurface = MaterialTheme.colorScheme.onSurface
    val scope = rememberCoroutineScope()
    // the place under the card's page: "Chat alerts" (the whole path in Recently opened)
    val place = if (showTop) e.path else e.path.substringAfter(" › ", "")
    val jarvis = e.jarvis
    val isSwitch = remember(jarvis) { jarvis != null && runCatching { JarvisMcp.searchIsSwitch(jarvis) }.getOrDefault(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val value by produceState<Any?>(null, jarvis, refresh) {
        value = jarvis?.let { runCatching { JarvisMcp.searchValue(it) }.getOrNull() }
    }
    Row(
        Modifier.fillMaxWidth().clickable { onOpen(e) }.heightIn(min = 56.dp).padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                highlighted(e.title, hit.ranges, ClaudeTerracotta), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            if (place.isNotBlank()) {
                Text(place, fontSize = 11.5.sp, color = onSurface.copy(alpha = 0.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            e.hint?.takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 12.sp, color = onSurface.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp))
            }
        }
        Spacer(Modifier.width(8.dp))
        val v = value
        when {
            isSwitch && v is Boolean -> Switch(
                checked = v,
                onCheckedChange = { on -> scope.launch { JarvisMcp.searchSet(jarvis!!, on.toString()); refresh++ } },
                // TalkBack: "Vibrate when a chat finishes, Switch, On" instead of a bare "Switch"
                modifier = Modifier.semantics { contentDescription = e.title }
            )
            else -> {
                shownValue(v)?.let {
                    Text(it, fontSize = 12.5.sp, color = onSurface.copy(alpha = 0.55f), maxLines = 1, modifier = Modifier.widthIn(max = 110.dp))
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = onSurface.copy(alpha = 0.35f), modifier = Modifier.size(20.dp))
            }
        }
    }
}
