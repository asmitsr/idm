package ai.antigem.ui.netcap

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.netcap.ApiClient
import ai.antigem.i18n.L
import ai.antigem.theme.AppColors
import ai.antigem.ui.components.AppToastHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** A tree row as shown: the item and how deep it sits. */
private data class ApiLine(val item: ApiClient.Item, val depth: Int)

/**
 * The APIs tab: a Postman-style client. Workspace and environment chips on top, the collections tree (tap a request
 * to open it, a collection or folder to fold it; long-press for its actions), and New at the bottom.
 */
@Composable
internal fun ApisTab() {
    val host = LocalNetHost.current
    val scope = rememberCoroutineScope()
    var tree by remember { mutableStateOf<ApiClient.Tree?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var envs by remember { mutableStateOf<ApiClient.Envs?>(null) }
    var q by remember { mutableStateOf("") }
    var actionsFor by remember { mutableStateOf<ApiClient.Item?>(null) }
    var naming by remember { mutableStateOf<Pair<String, (String) -> Unit>?>(null) }
    LaunchedEffect(ApiUi.tick) {
        runCatching { ApiClient.tree() }.onSuccess { tree = it; error = null }.onFailure { error = it.message }
        envs = netTry { ApiClient.envs() }
    }
    fun ask(title: String, initial: String = "", done: suspend (String) -> Unit) {
        naming = title to { name -> scope.launch { netTry { done(name) }; ApiUi.reload() } }
        namingInitial = initial
    }
    Column(Modifier.fillMaxSize()) {
        // workspace · environment · history · more
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WorkspaceChip(tree?.workspaceName.orEmpty(), Modifier.weight(1f, fill = false))
            EnvChip(envs, Modifier.weight(1f, fill = false))
            Spacer(Modifier.weight(0.01f))
            IconButton(onClick = { host.navigate(NetDest.ApiHistory) }) { Icon(Icons.Outlined.History, L.netcap.api.history, tint = AppColors.onBackground) }
            var more by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Outlined.MoreVert, L.common.more, tint = AppColors.onBackground) }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(text = { Text(L.netcap.api.importAction) }, leadingIcon = { Icon(Icons.Outlined.FileDownload, null) },
                        onClick = { more = false; host.navigate(NetDest.ApiImport(null)) })
                    DropdownMenuItem(text = { Text(L.netcap.api.runner) }, leadingIcon = { Icon(Icons.Outlined.PlaylistPlay, null) },
                        onClick = { more = false; host.navigate(NetDest.ApiRunner(null)) })
                    DropdownMenuItem(text = { Text(L.netcap.api.environments) }, leadingIcon = { Icon(Icons.Outlined.Tune, null) },
                        onClick = { more = false; host.navigate(NetDest.ApiEnvs) })
                    DropdownMenuItem(text = { Text(L.netcap.api.workspaces) }, leadingIcon = { Icon(Icons.Outlined.Workspaces, null) },
                        onClick = { more = false; host.navigate(NetDest.ApiWorkspaces) })
                    DropdownMenuItem(text = { Text(L.netcap.api.newCollection) }, leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, null) },
                        onClick = { more = false; ask(L.netcap.api.newCollection) { ApiClient.saveItem("collection", JSONObject().put("name", it), parent = "") } })
                }
            }
        }
        NetSearchField(q, { q = it }, L.netcap.api.search, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp))
        val t = tree
        when {
            error != null && t == null -> Box(Modifier.fillMaxSize().padding(16.dp)) { Text(error!!, color = AppColors.danger) }
            t == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            t.items.isEmpty() -> ApisEmpty(onNew = { host.navigate(NetDest.ApiRequest(null, null)) }, onImport = { host.navigate(NetDest.ApiImport(null)) })
            else -> {
                val lines = remember(t, q, ApiUi.expanded.toMap()) { flatten(t.items, q.trim()) }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LIST_BOTTOM)) {
                    items(lines, key = { it.item.id }) { line -> TreeRow(line, onLong = { actionsFor = line.item }) }
                }
            }
        }
    }
    actionsFor?.let { item -> ItemActions(item, onDismiss = { actionsFor = null }, ask = ::ask) }
    naming?.let { (title, done) ->
        var text by remember(title) { mutableStateOf(namingInitial) }
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text(title) },
            text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text(L.netcap.api.name) }) },
            confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { naming = null; done(text.trim()) }) { Text(L.common.save) } },
            dismissButton = { TextButton(onClick = { naming = null }) { Text(L.common.cancel) } }
        )
    }
}

/** The name field's first text for [ApisTab]'s ask() (kept outside so the dialog can read it). */
private var namingInitial by mutableStateOf("")

/** Collections, folders and requests in order; a search shows matching requests with their folders open. */
private fun flatten(items: List<ApiClient.Item>, q: String): List<ApiLine> {
    val out = ArrayList<ApiLine>()
    fun matches(i: ApiClient.Item): Boolean = i.name.contains(q, true) || i.url.contains(q, true) || i.children.any { matches(it) }
    fun walk(list: List<ApiClient.Item>, depth: Int) {
        list.forEach { i ->
            if (q.isNotEmpty() && !matches(i)) return@forEach
            out += ApiLine(i, depth)
            val open = q.isNotEmpty() || ApiUi.expanded[i.id] == true
            if (!i.isRequest && open) walk(i.children, depth + 1)
        }
    }
    walk(items, 0)
    return out
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeRow(line: ApiLine, onLong: () -> Unit) {
    val host = LocalNetHost.current
    val i = line.item
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (i.isRequest) host.navigate(NetDest.ApiRequest(i.id, null))
                    else ApiUi.expanded[i.id] = ApiUi.expanded[i.id] != true
                },
                onLongClick = onLong
            )
            .padding(start = (12 + line.depth * 18).dp, end = 8.dp, top = if (i.isRequest) 7.dp else 9.dp, bottom = if (i.isRequest) 7.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (i.isRequest) {
            Text(
                i.method.ifEmpty { "GET" }.take(6), color = methodColor(i.method), fontFamily = Mono, fontWeight = FontWeight.Bold,
                fontSize = 11.sp, modifier = Modifier.width(52.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(i.name, color = AppColors.onBackground, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (i.url.isNotEmpty()) Text(i.url, color = AppColors.textSecondary, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Icon(if (ApiUi.expanded[i.id] == true) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight, null,
                tint = AppColors.textSecondary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(4.dp))
            Icon(if (i.kind == "collection") Icons.Outlined.Inventory2 else Icons.Outlined.Folder, null,
                tint = if (i.kind == "collection") AppColors.primary else AppColors.warning, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(i.name, color = AppColors.onBackground, fontSize = 14.5.sp, fontWeight = if (i.kind == "collection") FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(countRequests(i).toString(), color = AppColors.textSecondary, fontSize = 12.sp)
        }
    }
}

private fun countRequests(i: ApiClient.Item): Int = if (i.isRequest) 1 else i.children.sumOf { countRequests(it) }

@Composable
private fun ApisEmpty(onNew: () -> Unit, onImport: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Outlined.Api, null, tint = AppColors.primary, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(10.dp))
        Text(L.netcap.api.emptyTitle, color = AppColors.onBackground, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Hint(L.netcap.api.emptyHint)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onNew) { Text(L.netcap.api.newRequest) }
            OutlinedButton(onClick = onImport) { Text(L.netcap.api.importAction) }
        }
    }
}

@Composable
private fun WorkspaceChip(name: String, modifier: Modifier = Modifier) {
    val host = LocalNetHost.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var list by remember { mutableStateOf<List<ApiClient.Workspace>>(emptyList()) }
    Box(modifier) {
        Chip(Icons.Outlined.Workspaces, name.ifEmpty { "…" }) { open = true; scope.launch { list = netTry { ApiClient.workspaces() } ?: emptyList() } }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            list.forEach { w ->
                DropdownMenuItem(text = { Text(w.name) }, trailingIcon = { if (w.selected) Icon(Icons.Outlined.Check, null) },
                    onClick = { open = false; scope.launch { netTry { ApiClient.workspaceAction("select", w.id) }; ApiUi.reload() } })
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text(L.netcap.api.manageWorkspaces) }, leadingIcon = { Icon(Icons.Outlined.Settings, null) },
                onClick = { open = false; host.navigate(NetDest.ApiWorkspaces) })
        }
    }
}

@Composable
private fun EnvChip(envs: ApiClient.Envs?, modifier: Modifier = Modifier) {
    val host = LocalNetHost.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val active = envs?.list?.firstOrNull { it.id == envs.active }
    Box(modifier) {
        Chip(Icons.Outlined.Tune, active?.name ?: L.netcap.api.noEnvironment, highlight = active != null) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(L.netcap.api.noEnvironment) }, trailingIcon = { if (active == null) Icon(Icons.Outlined.Check, null) },
                onClick = { open = false; scope.launch { netTry { ApiClient.envAction("select", "") }; ApiUi.reload() } })
            envs?.list?.forEach { e ->
                DropdownMenuItem(text = { Text(e.name) }, trailingIcon = { if (e.id == envs.active) Icon(Icons.Outlined.Check, null) },
                    onClick = { open = false; scope.launch { netTry { ApiClient.envAction("select", e.id) }; ApiUi.reload() } })
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text(L.netcap.api.editEnvironments) }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                onClick = { open = false; host.navigate(NetDest.ApiEnvs) })
        }
    }
}

@Composable
private fun Chip(icon: ImageVector, text: String, highlight: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).border(1.dp, if (highlight) AppColors.primary else AppColors.border, RoundedCornerShape(50))
            .background(if (highlight) AppColors.primary.copy(alpha = 0.10f) else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = AppColors.primary, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        Text(text, color = AppColors.onBackground, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Filled.KeyboardArrowDown, null, tint = AppColors.textSecondary, modifier = Modifier.size(16.dp))
    }
}

/** Long-press actions of a collection, folder or request. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemActions(item: ApiClient.Item, onDismiss: () -> Unit, ask: (String, String, suspend (String) -> Unit) -> Unit) {
    val host = LocalNetHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var moving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    if (moving) { MoveDialog(item) { moving = false; onDismiss() }; return }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false; onDismiss() },
            title = { Text(L.netcap.api.deleteTitle(item.name)) },
            text = { Text(if (item.isRequest) L.netcap.api.deleteRequestText else L.netcap.api.deleteFolderText(countRequests(item))) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDismiss(); scope.launch { netTry { ApiClient.delete(item.id) }; ApiUi.reload() } }) {
                    Text(L.common.delete, color = AppColors.danger)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false; onDismiss() }) { Text(L.common.cancel) } }
        )
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = AppColors.surface) {
        Text(item.name, color = AppColors.onBackground, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
        HorizontalDivider(color = AppColors.border)
        @Composable
        fun row(icon: ImageVector, text: String, color: Color = AppColors.onBackground, close: Boolean = true, action: suspend () -> Unit) {
            Row(
                Modifier.fillMaxWidth().clickable { scope.launch { netTry { action() } }; if (close) onDismiss() }.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(16.dp))
                Text(text, color = color, fontSize = 14.5.sp)
            }
        }
        if (item.isRequest) {
            row(Icons.Outlined.OpenInNew, L.common.open) { host.navigate(NetDest.ApiRequest(item.id, null)) }
            row(Icons.Outlined.Send, L.netcap.api.sendNow) {
                val r = ApiClient.send(item.id, null)
                ApiUi.lastResult[item.id] = r
                val failed = r.tests.count { !it.ok }
                AppToastHelper.showToast(
                    (if (r.status > 0) "${r.status} · ${fmtMs(r.ms)}" else r.error.ifEmpty { L.netcap.api.failed }) +
                        (if (r.tests.isNotEmpty()) " · " + L.netcap.api.testsCount(r.tests.size - failed, r.tests.size) else "")
                )
            }
            row(Icons.Outlined.Terminal, L.netcap.ui.copyCurl) {
                val text = withContext(Dispatchers.IO) { File(ApiClient.export(item.id, "curl").getString("path")).readText() }
                copyText(context, "cURL", text)
            }
            row(Icons.Outlined.Code, L.netcap.ui.copyPython) {
                val text = withContext(Dispatchers.IO) { File(ApiClient.export(item.id, "python").getString("path")).readText() }
                copyText(context, "Python", text)
            }
        } else {
            row(Icons.Outlined.Add, L.netcap.api.newRequestHere) { host.navigate(NetDest.ApiRequest(null, item.id)) }
            row(Icons.Outlined.CreateNewFolder, L.netcap.api.newFolderHere) {
                ask(L.netcap.api.newFolder, "") { ApiClient.saveItem("folder", JSONObject().put("name", it), parent = item.id) }
            }
            row(Icons.Outlined.Settings, L.netcap.api.folderSettingsShort) { host.navigate(NetDest.ApiFolder(item.id)) }
            row(Icons.Outlined.PlaylistPlay, L.netcap.api.runAll) { host.navigate(NetDest.ApiRunner(item.id)) }
            if (item.kind == "collection") row(Icons.Outlined.IosShare, L.netcap.api.exportPostman) {
                val r = ApiClient.export(item.id, "postman")
                val name = NetDownloads.copy(context, File(r.getString("path")), r.optString("name").ifEmpty { "${item.name}.postman_collection.json" }, "application/json")
                AppToastHelper.showToast(L.netcap.ui.savedToDownloads("Download/IDM/Network/$name"))
            }
            row(Icons.Outlined.FileDownload, L.netcap.api.importHere) { host.navigate(NetDest.ApiImport(item.id)) }
        }
        row(Icons.Outlined.DriveFileRenameOutline, L.netcap.api.rename) {
            ask(L.netcap.api.rename, item.name) { name ->
                val kind = item.kind
                val data = ApiClient.item(item.id).put("name", name)
                ApiClient.saveItem(kind, data, id = item.id)
            }
        }
        row(Icons.Outlined.ContentCopy, L.netcap.api.duplicate) { ApiClient.duplicate(item.id); ApiUi.reload() }
        if (item.kind != "collection") row(Icons.Outlined.DriveFileMove, L.netcap.api.moveTo, close = false) { moving = true }
        row(Icons.Outlined.Delete, L.common.delete, color = AppColors.danger, close = false) { confirmDelete = true }
        Spacer(Modifier.height(24.dp))
    }
}

/** Pick the collection or folder to move [item] into. */
@Composable
private fun MoveDialog(item: ApiClient.Item, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var targets by remember { mutableStateOf<List<ApiLine>>(emptyList()) }
    LaunchedEffect(Unit) {
        val t = netTry { ApiClient.tree() } ?: return@LaunchedEffect
        val out = ArrayList<ApiLine>()
        fun walk(list: List<ApiClient.Item>, depth: Int) {
            list.forEach { i ->
                if (i.isRequest || i.id == item.id) return@forEach
                out += ApiLine(i, depth); walk(i.children, depth + 1)
            }
        }
        walk(t.items, 0)
        targets = out
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(L.netcap.api.moveTo) },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(targets, key = { it.item.id }) { l ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                            scope.launch { netTry { ApiClient.move(item.id, l.item.id) }; ApiUi.reload(); onDone() }
                        }.padding(start = (8 + l.depth * 16).dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(if (l.item.kind == "collection") Icons.Outlined.Inventory2 else Icons.Outlined.Folder, null,
                            tint = if (l.item.kind == "collection") AppColors.primary else AppColors.warning, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(l.item.name, color = AppColors.onBackground, fontSize = 14.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text(L.common.cancel) } }
    )
}

/** The APIs tab's bottom button: a new request (in a new collection when there is none), folder, collection or import. */
@Composable
internal fun ApisFab(modifier: Modifier = Modifier) {
    val host = LocalNetHost.current
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        FloatingActionButton(onClick = { open = true }, shape = CircleShape, containerColor = AppColors.primary, contentColor = Color.White) {
            Icon(Icons.Filled.Add, L.netcap.api.new, Modifier.size(28.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(L.netcap.api.newRequest) }, leadingIcon = { Icon(Icons.Outlined.Send, null) },
                onClick = { open = false; host.navigate(NetDest.ApiRequest(null, null)) })
            DropdownMenuItem(text = { Text(L.netcap.api.importAction) }, leadingIcon = { Icon(Icons.Outlined.FileDownload, null) },
                onClick = { open = false; host.navigate(NetDest.ApiImport(null)) })
        }
    }
}
