package ai.antigem.ui.netcap

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.netcap.NetApps
import ai.antigem.data.netcap.NetRow
import ai.antigem.data.netcap.NetStore
import ai.antigem.data.netcap.NetcapApi
import ai.antigem.data.netcap.NetcapDeviceFacts
import ai.antigem.data.netcap.NetcapManager
import ai.antigem.data.netcap.objects
import ai.antigem.i18n.L
import ai.antigem.theme.AppColors
import ai.antigem.ui.components.AppToastHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// ---------------------------------------------------------------------------------------------------------------------
// Save to Downloads, copy as cURL / Python
// ---------------------------------------------------------------------------------------------------------------------

/** Files saved from the Network page go to Download/IDM/Network (MediaStore on Android 10+, no permission). */
internal object NetDownloads {
    private const val SUB = "IDM/Network"

    /** Where a saved file is, as a path other apps and terminals can open. */
    fun absolutePath(name: String): String =
        File(Environment.getExternalStorageDirectory(), "${Environment.DIRECTORY_DOWNLOADS}/$SUB/$name").absolutePath

    /** Copies [src] (streamed, any size) and returns the name it got (Android renames it when the name is taken). */
    suspend fun copy(context: Context, src: File, name: String, mime: String): String = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime.ifEmpty { "application/octet-stream" })
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUB")
            }
            val uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: throw java.io.IOException("Android did not let the app create the file")
            resolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } } ?: throw java.io.IOException("could not write")
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: name
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), SUB).apply { mkdirs() }
            var dst = File(dir, name)
            var n = 1
            while (dst.exists()) { dst = File(dir, name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.', "bin")); n++ }
            src.copyTo(dst)
            dst.name
        }
    }

    suspend fun writeText(context: Context, name: String, text: String, mime: String): String {
        val tmp = File(context.cacheDir, "netcap_save").apply { mkdirs() }.let { File(it, name) }
        withContext(Dispatchers.IO) { tmp.writeText(text) }
        return try { copy(context, tmp, name, mime) } finally { tmp.delete() }
    }
}

/** One part of a flow saved to Downloads: request, response, request_body, response_body, har. */
internal suspend fun saveFlowPart(context: Context, flowId: Long, what: String, session: String = ""): String {
    val r = NetcapApi.post("/v1/ui/save", JSONObject().put("session", session).put("id", flowId.toString()).put("what", what))
    val name = NetDownloads.copy(context, File(r.getString("path")), r.optString("name").ifEmpty { "f$flowId-$what" }, r.optString("mime"))
    return "${Environment.DIRECTORY_DOWNLOADS}/IDM/Network/$name"
}

/** The request as a command: cURL or Python, every header and the body as the app sent it. */
internal suspend fun flowCode(flowId: Long, lang: String, session: String = ""): JSONObject =
    // inline bodies only up to what the clipboard takes; bigger ones are read from a file by the command
    NetcapApi.get("/v1/ui/code", mapOf("session" to session, "id" to flowId, "lang" to lang, "inline_max" to 200_000))

internal suspend fun copyFlowCode(context: Context, flowId: Long, lang: String, session: String = "") {
    val r = flowCode(flowId, lang, session)
    copyText(context, if (lang == "python") "Python" else "cURL", r.optString("code"))
    r.optString("body_file").takeIf { it.isNotEmpty() }?.let { AppToastHelper.showToast(L.netcap.ui.codeBodyInFile(it)) }
}

/** The command saved as a script (.sh / .py) in Downloads, with its body file next to it when the body is big. */
internal suspend fun saveFlowCode(context: Context, flowId: Long, lang: String, session: String = ""): String {
    val r = flowCode(flowId, lang, session)
    var code = r.optString("code")
    val bodyFile = r.optString("body_file")
    if (bodyFile.isNotEmpty()) {
        val saved = NetDownloads.copy(context, File(bodyFile), "f$flowId-request-body.bin", "application/octet-stream")
        code = code.replace(bodyFile, NetDownloads.absolutePath(saved))
    }
    val name = if (lang == "python") "f$flowId-request.py" else "f$flowId-request.sh"
    val text = if (lang == "python") code + "\n" else "#!/bin/sh\n" + code + "\n"
    return "${Environment.DIRECTORY_DOWNLOADS}/IDM/Network/" + NetDownloads.writeText(context, name, text, if (lang == "python") "text/x-python" else "application/x-sh")
}

/** "Save to Downloads": which part of the request. */
@Composable
internal fun SaveFlowDialog(r: NetRow, session: String = "", onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun run(block: suspend () -> String) {
        busy = true
        scope.launch {
            val where = netTry { block() }
            busy = false
            if (where != null) { AppToastHelper.showToast(L.netcap.ui.savedToDownloads(where)); onDismiss() }
        }
    }
    val http = r.isHttp && r.kind != "ws"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.netcap.ui.saveToDownloads) },
        text = {
            Column {
                Hint(L.netcap.ui.saveToDownloadsHint)
                Spacer(Modifier.height(6.dp))
                @Composable
                fun opt(icon: ImageVector, text: String, enabled: Boolean = true, action: suspend () -> String) {
                    if (!enabled) return
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = !busy) { run(action) }.padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(icon, null, tint = AppColors.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(text, color = AppColors.onBackground, fontSize = 14.sp)
                    }
                }
                opt(Icons.Outlined.Upload, L.netcap.ui.saveRequest, http) { saveFlowPart(context, r.id, "request", session) }
                opt(Icons.Outlined.Download, L.netcap.ui.saveResponse, http && r.status > 0) { saveFlowPart(context, r.id, "response", session) }
                opt(Icons.Outlined.Description, L.netcap.ui.saveRequestBody, http && r.reqSize > 0) { saveFlowPart(context, r.id, "request_body", session) }
                opt(Icons.Outlined.Description, L.netcap.ui.saveResponseBody, r.resSize > 0) { saveFlowPart(context, r.id, "response_body", session) }
                opt(Icons.Outlined.DataObject, L.netcap.ui.saveHar, http) { saveFlowPart(context, r.id, "har", session) }
                opt(Icons.Outlined.Terminal, L.netcap.ui.saveCurlScript, http) { saveFlowCode(context, r.id, "curl", session) }
                opt(Icons.Outlined.Code, L.netcap.ui.savePythonScript, http) { saveFlowCode(context, r.id, "python", session) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(L.common.close) } }
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// What a breakpoint changed (the flow's overview), and "Save as rule"
// ---------------------------------------------------------------------------------------------------------------------

@Composable
internal fun EditsCard(flowId: Long) {
    val host = LocalNetHost.current
    val netSess = LocalNetSession.current
    val scope = rememberCoroutineScope()
    var edits by remember(flowId) { mutableStateOf<List<JSONObject>?>(null) }
    LaunchedEffect(flowId) {
        edits = netTry { NetcapApi.get("/v1/ui/edits", mapOf("session" to netSess, "id" to flowId)).optJSONArray("edits").objects() } ?: emptyList()
    }
    val list = edits ?: return
    list.forEach { e ->
        val phase = e.optString("phase")
        NetCard(
            when {
                e.optBoolean("answered") -> L.netcap.ui.editAnswered
                phase == "response" -> L.netcap.ui.editResponse
                else -> L.netcap.ui.editRequest
            }
        ) {
            fun fromTo(key: String) = e.optJSONObject(key)?.let { "${it.opt("from")} → ${it.opt("to")}" }
            fromTo("status")?.let { InfoLine(L.netcap.ui.status, it, mono = true) }
            fromTo("method")?.let { InfoLine(L.netcap.ui.method, it, mono = true) }
            fromTo("url")?.let { InfoLine("URL", it, mono = true) }
            val h = e.optJSONObject("headers")
            fun pairs(name: String) = h?.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONArray(it) } }.orEmpty()
            pairs("added").forEach { Text("+ ${it.optString(0)}: ${it.optString(1)}", color = AppColors.success, fontFamily = Mono, fontSize = 12.sp) }
            pairs("removed").forEach { Text("− ${it.optString(0)}: ${it.optString(1)}", color = AppColors.danger, fontFamily = Mono, fontSize = 12.sp) }
            pairs("changed").forEach { Text("~ ${it.optString(0)}: ${it.optString(1)} → ${it.optString(2)}", color = AppColors.warning, fontFamily = Mono, fontSize = 12.sp) }
            val b = e.optJSONObject("body")
            if (b?.optBoolean("changed") == true) {
                InfoLine(L.netcap.ui.body, "${fmtSize(b.optLong("from_size"))} → ${fmtSize(b.optLong("to_size"))}")
                var open by remember { mutableStateOf(false) }
                val diff = b.optString("diff")
                if (diff.isNotEmpty()) {
                    TextButton(onClick = { open = !open }) { Text(if (open) L.netcap.ui.hideDiff else L.netcap.ui.showDiff) }
                    if (open) MonoTextBlock(diff, Modifier.heightIn(max = 320.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = {
                scope.launch {
                    netTry {
                        val rule = NetcapApi.post("/v1/ui/edits/rule", JSONObject().put("id", flowId.toString()).put("phase", phase)).getJSONObject("rule")
                        host.navigate(NetDest.RuleEdit(rule))
                    }
                }
            }) {
                Icon(Icons.Outlined.Rule, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(L.netcap.ui.saveAsRule)
            }
            Hint(L.netcap.ui.saveAsRuleHint)
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Hosts: a host name answered with another IP
// ---------------------------------------------------------------------------------------------------------------------

private data class HostEntry(val host: String, val ip: String, val on: Boolean)

@Composable
internal fun HostsScreen() {
    val host = LocalNetHost.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<HostEntry>?>(null) }
    var editing by remember { mutableStateOf<Pair<Int, HostEntry>?>(null) }
    fun parse(o: JSONObject) = o.optJSONArray("hosts").objects().map { HostEntry(it.optString("host"), it.optString("ip"), it.optBoolean("on", true)) }
    LaunchedEffect(Unit) { list = netTry { parse(NetcapApi.get("/v1/ui/hosts")) } ?: emptyList() }
    fun save(next: List<HostEntry>) {
        scope.launch {
            val arr = JSONArray()
            next.forEach { arr.put(JSONObject().put("host", it.host).put("ip", it.ip).put("on", it.on)) }
            netTry { parse(NetcapApi.post("/v1/ui/hosts", JSONObject().put("hosts", arr))) }?.let { list = it }
        }
    }
    Column(Modifier.fillMaxSize()) {
        NetTopBar(L.netcap.ui.hosts, onBack = host.back)
        val l = list
        if (l == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Hint(L.netcap.ui.hostsHint) }
            item { NewRowButton(L.netcap.ui.addHost) { editing = -1 to HostEntry("", "", true) } }
            if (l.isEmpty()) item { EmptyState(Icons.Outlined.Dns, L.netcap.ui.noHosts) }
            items(l.size) { i ->
                val e = l[i]
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppColors.card).clickable { editing = i to e }
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(e.host, color = AppColors.onBackground, fontFamily = Mono, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("→ ${e.ip}", color = AppColors.textSecondary, fontFamily = Mono, fontSize = 12.5.sp)
                    }
                    Switch(e.on, { on -> save(l.toMutableList().also { it[i] = e.copy(on = on) }) })
                    IconButton(onClick = { save(l.toMutableList().also { it.removeAt(i) }) }) { Icon(Icons.Outlined.Delete, L.common.delete, tint = AppColors.danger) }
                }
            }
        }
    }
    editing?.let { (i, e) ->
        var h by remember(e) { mutableStateOf(e.host) }
        var ip by remember(e) { mutableStateOf(e.ip) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (i < 0) L.netcap.ui.addHost else L.common.edit) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(h, { h = it.trim() }, label = { Text(L.netcap.ui.hostName) }, placeholder = { Text("api.example.com, *.example.com") },
                        singleLine = true, textStyle = TextStyle(fontFamily = Mono, fontSize = 13.sp))
                    OutlinedTextField(ip, { ip = it.trim() }, label = { Text(L.netcap.ui.ipAddress) }, placeholder = { Text("192.168.1.10") },
                        singleLine = true, textStyle = TextStyle(fontFamily = Mono, fontSize = 13.sp))
                }
            },
            confirmButton = {
                TextButton(enabled = h.isNotEmpty() && ip.isNotEmpty(), onClick = {
                    val cur = list.orEmpty().toMutableList()
                    val n = HostEntry(h, ip, e.on)
                    if (i < 0) cur.add(n) else cur[i] = n
                    save(cur)
                    editing = null
                }) { Text(L.common.save) }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(L.common.cancel) } }
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Network conditions: a slow or lossy network for the whole capture
// ---------------------------------------------------------------------------------------------------------------------

internal fun conditionsLabel(id: String): String = when (id) {
    "offline" -> L.netcap.ui.condOffline
    "slow3g" -> L.netcap.ui.condSlow3g
    "3g" -> L.netcap.ui.cond3g
    "4g" -> L.netcap.ui.cond4g
    "lossy" -> L.netcap.ui.condLossy
    "custom" -> L.netcap.ui.condCustom
    else -> L.netcap.ui.condOff
}

@Composable
internal fun ConditionsScreen() {
    val host = LocalNetHost.current
    val scope = rememberCoroutineScope()
    var cur by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(Unit) { cur = netTry { NetcapApi.get("/v1/ui/conditions") } }
    fun apply(body: JSONObject) {
        scope.launch { netTry { NetcapApi.post("/v1/ui/conditions", body) }?.let { cur = it; NetStore.reload() } }
    }
    Column(Modifier.fillMaxSize()) {
        NetTopBar(L.netcap.ui.conditions, onBack = host.back)
        val c = cur
        if (c == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
        val active = c.optString("preset", "off")
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint(L.netcap.ui.conditionsHint)
            @Composable
            fun option(id: String, detail: String?, onClick: () -> Unit) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (active == id) AppColors.primary.copy(alpha = 0.12f) else AppColors.card)
                        .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(active == id, onClick)
                    Column(Modifier.weight(1f)) {
                        Text(conditionsLabel(id), color = AppColors.onBackground, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                        if (!detail.isNullOrEmpty()) Text(detail, color = AppColors.textSecondary, fontSize = 12.5.sp)
                    }
                }
            }
            fun describe(o: JSONObject): String = buildList {
                val lat = o.optInt("latency_ms"); val down = o.optInt("down_kbps"); val up = o.optInt("up_kbps"); val loss = o.optDouble("loss_pct", 0.0)
                if (lat > 0) add(L.netcap.ui.condLatency(lat))
                if (down > 0) add("↓ ${kbps(down)}")
                if (up > 0) add("↑ ${kbps(up)}")
                if (loss > 0) add(L.netcap.ui.condLoss(if (loss % 1.0 == 0.0) loss.toInt().toString() else loss.toString()))
            }.joinToString(" · ")
            option("off", L.netcap.ui.condOffHint) { apply(JSONObject().put("preset", "off")) }
            c.optJSONArray("presets").objects().forEach { p ->
                val id = p.optString("id")
                option(id, if (id == "offline") L.netcap.ui.condOfflineHint else describe(p)) { apply(JSONObject().put("preset", id)) }
            }
            // custom values
            var lat by remember { mutableStateOf(c.optInt("latency_ms").takeIf { active == "custom" && it > 0 }?.toString().orEmpty()) }
            var down by remember { mutableStateOf(c.optInt("down_kbps").takeIf { active == "custom" && it > 0 }?.toString().orEmpty()) }
            var up by remember { mutableStateOf(c.optInt("up_kbps").takeIf { active == "custom" && it > 0 }?.toString().orEmpty()) }
            var loss by remember { mutableStateOf(c.optDouble("loss_pct", 0.0).takeIf { active == "custom" && it > 0 }?.toString().orEmpty()) }
            NetCard(L.netcap.ui.condCustom) {
                @Composable
                fun num(v: String, set: (String) -> Unit, label: String) {
                    OutlinedTextField(v, { s -> set(s.filter { it.isDigit() || it == '.' }) }, label = { Text(label) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                }
                num(lat, { lat = it }, L.netcap.ui.condLatencyField)
                num(down, { down = it }, L.netcap.ui.condDownField)
                num(up, { up = it }, L.netcap.ui.condUpField)
                num(loss, { loss = it }, L.netcap.ui.condLossField)
                Spacer(Modifier.height(6.dp))
                Button(onClick = {
                    apply(JSONObject().put("preset", "custom").put("latency_ms", lat.toIntOrNull() ?: 0).put("down_kbps", down.toIntOrNull() ?: 0)
                        .put("up_kbps", up.toIntOrNull() ?: 0).put("loss_pct", loss.toDoubleOrNull() ?: 0.0))
                }) { Text(L.netcap.ui.condApply) }
            }
            Spacer(Modifier.height(LIST_BOTTOM))
        }
    }
}

private fun kbps(k: Int): String = if (k >= 1000) "%.1f Mbit/s".format(k / 1000.0).replace(".0 ", " ") else "$k kbit/s"

// ---------------------------------------------------------------------------------------------------------------------
// Privacy report
// ---------------------------------------------------------------------------------------------------------------------

@Composable
internal fun PrivacyScreen() {
    val host = LocalNetHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by NetStore.state.collectAsState()
    val prefs = remember { context.getSharedPreferences("netcap_prefs", Context.MODE_PRIVATE) }
    var withRoot by remember { mutableStateOf(prefs.getBoolean("privacy_root_ids", false)) }
    var report by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun make() {
        busy = true
        scope.launch {
            netTry {
                // the phone's real identifiers, for the engine to look for (kept in its memory only)
                val apps = st.capture.apps.ifEmpty { NetcapManager.Prefs.lastApps(context) }
                NetcapDeviceFacts.send(context, apps, withRoot)
                delay(300)
                report = NetcapApi.get("/v1/ui/privacy")
            }
            busy = false
        }
    }
    LaunchedEffect(Unit) { make() }
    Column(Modifier.fillMaxSize()) {
        NetTopBar(L.netcap.ui.privacy, subtitle = st.sessionName.ifEmpty { st.sessionId }.takeIf { it.isNotEmpty() }, onBack = host.back) {
            val path = report?.optString("report_path").orEmpty()
            if (path.isNotEmpty()) TextButton(onClick = { host.openInIde(path) }) { Text(L.netcap.ui.fullReport) }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                NetCard {
                    Hint(L.netcap.ui.privacyHint)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(L.netcap.ui.privacyRootIds, color = AppColors.onBackground, fontSize = 13.5.sp)
                            Hint(L.netcap.ui.privacyRootIdsHint)
                        }
                        Switch(withRoot, { withRoot = it; prefs.edit().putBoolean("privacy_root_ids", it).apply() })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy, onClick = { make() }) { Text(L.netcap.ui.privacyRefresh) }
                        val path = report?.optString("report_path").orEmpty()
                        if (path.isNotEmpty()) OutlinedButton(onClick = { host.askAi(L.netcap.ui.privacyAskAi(path)) }) { Text(L.netcap.ui.askAi) }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            val apps = report?.optJSONArray("apps").objects()
            if (report != null && apps.isEmpty()) item { EmptyState(Icons.Outlined.Shield, L.netcap.ui.privacyNothing) }
            items(apps, key = { it.optString("app") }) { a -> PrivacyApp(a) }
            item { Spacer(Modifier.height(LIST_BOTTOM)) }
        }
    }
}

@Composable
private fun PrivacyApp(a: JSONObject) {
    val host = LocalNetHost.current
    val context = LocalContext.current
    val pkg = a.optString("app")
    NetCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(pkg, 28.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(NetApps.label(context, pkg), color = AppColors.onBackground, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(L.netcap.ui.privacyAppLine(a.optInt("flows"), a.optInt("hosts")), color = AppColors.textSecondary, fontSize = 12.sp)
            }
        }
        val findings = a.optJSONArray("findings").objects()
        if (findings.isEmpty()) Hint(L.netcap.ui.privacyAppClean)
        findings.forEach { f ->
            val sev = f.optString("severity")
            val color = when (sev) { "high" -> AppColors.danger; "medium" -> AppColors.warning; else -> AppColors.textSecondary }
            val flows = f.optJSONArray("flows")
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = (flows?.length() ?: 0) > 0) { flows?.optLong(0)?.let { host.navigate(NetDest.Detail(it)) } }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.Top
            ) {
                Tag(when (sev) { "high" -> L.netcap.ui.sevHigh; "medium" -> L.netcap.ui.sevMedium; else -> L.netcap.ui.sevLow }, color, filled = sev == "high")
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.optString("title"), color = AppColors.onBackground, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    Text(f.optString("detail"), color = AppColors.textSecondary, fontSize = 12.5.sp)
                    val first = f.optLong("first_ms", -1)
                    if (first >= 0) Text(L.netcap.ui.privacyFirstAt("%.1f".format(first / 1000.0)), color = AppColors.textSecondary, fontSize = 11.5.sp)
                }
            }
        }
        val trackers = a.optJSONArray("trackers").objects()
        if (trackers.isNotEmpty()) {
            var open by remember { mutableStateOf(false) }
            TextButton(onClick = { open = !open }) { Text(L.netcap.ui.privacyTrackers(trackers.size)) }
            if (open) trackers.forEach { t ->
                InfoLine("${t.optString("company")} · ${t.optString("category")}", "${t.optString("host")} (${t.optInt("count")}×)", mono = true)
            }
        }
    }
}

/** The ⋮ of an APIs-tab send: copy / save it (it isn't in the capture: no rules, resend or compare here). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ApiFlowMenu(r: NetRow, session: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var save by remember { mutableStateOf(false) }
    if (save) { SaveFlowDialog(r, session) { save = false; onDismiss() }; return }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = AppColors.surface) {
        @Composable
        fun item(icon: ImageVector, text: String, close: Boolean = true, action: suspend () -> Unit) {
            Row(
                Modifier.fillMaxWidth().clickable { scope.launch { netTry { action() } }; if (close) onDismiss() }.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(icon, null, tint = AppColors.onBackground, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(16.dp))
                Text(text, color = AppColors.onBackground, fontSize = 14.5.sp)
            }
        }
        item(Icons.Outlined.Link, L.netcap.ui.copyUrl) { copyText(context, "URL", r.url) }
        item(Icons.Outlined.Terminal, L.netcap.ui.copyCurl) { copyFlowCode(context, r.id, "curl", session) }
        item(Icons.Outlined.Code, L.netcap.ui.copyPython) { copyFlowCode(context, r.id, "python", session) }
        item(Icons.Outlined.Download, L.netcap.ui.saveToDownloads, close = false) { save = true }
        Spacer(Modifier.height(24.dp))
    }
}
