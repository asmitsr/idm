package ai.antigem.ui.settings

import ai.antigem.data.netcap.NetcapCert
import ai.antigem.data.netcap.NetcapCertTask
import ai.antigem.data.netcap.NetcapManager
import ai.antigem.i18n.L
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchableSetting
import ai.antigem.theme.QuotaGreen
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription

/** The `network_security_config` a developer adds so their debug build trusts user certificates. */
private const val DEV_SNIPPET = """<!-- res/xml/network_security_config.xml -->
<network-security-config>
    <debug-overrides>
        <trust-anchors>
            <certificates src="system" />
            <certificates src="user" />
        </trust-anchors>
    </debug-overrides>
</network-security-config>

<!-- AndroidManifest.xml -->
<application android:networkSecurityConfig="@xml/network_security_config" ...>"""

/**
 * Settings → Network Interceptor → Certificate: what the certificate is and does, where the phone stands, and each way
 * to install it, with what it does, which apps it works for, how long it lasts and how to undo it. Root runs show every
 * step live (and the exact commands before they run).
 */
@Composable
internal fun NetcapCertSection(cardBg: Color, cardBorder: BorderStroke, refreshKey: Int) {
    val C = L.netcap.cert
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val task by NetcapCertTask.state.collectAsState()
    val dim = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
    val engine by NetcapManager.state.collectAsState()
    var trust by remember { mutableStateOf<NetcapCert.Trust?>(null) }
    LaunchedEffect(refreshKey, task.running, engine.engine) {
        trust = withContext(Dispatchers.IO) { NetcapCert.trust(context) }
    }
    var showCommands by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }
    var certAuto by remember { mutableStateOf(NetcapManager.Prefs.certAuto(context)) }
    val hasCert = trust != null && trust != NetcapCert.Trust.NO_CERT

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // what it is + where the phone stands
        Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cardBg), border = cardBorder) {
            Column(Modifier.searchableSetting(
                SettingsSection.NETWORK_INTERCEPTOR, L.netcap.screen.certificate, hint = L.netcap.cert.what, keywords = "ca https ssl trust"
            ).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(L.netcap.screen.certificate, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                Text(C.what, fontSize = 12.5.sp, color = dim)
                val (icon, color, text) = when (trust) {
                    NetcapCert.Trust.SYSTEM -> Triple(Icons.Outlined.VerifiedUser, QuotaGreen, C.statusSystem)
                    NetcapCert.Trust.ROOT_THIS_BOOT -> Triple(Icons.Outlined.VerifiedUser, QuotaGreen, C.statusRootBoot)
                    NetcapCert.Trust.USER -> Triple(Icons.Outlined.Person, MaterialTheme.colorScheme.tertiary, C.statusUser)
                    NetcapCert.Trust.NONE -> Triple(Icons.Outlined.GppMaybe, MaterialTheme.colorScheme.error, C.statusNone)
                    NetcapCert.Trust.NO_CERT -> Triple(Icons.Outlined.HourglassEmpty, dim, C.statusNoCert)
                    null -> Triple(Icons.Outlined.HourglassEmpty, dim, "…")
                }
                Surface(shape = RoundedCornerShape(10.dp), color = color.copy(alpha = 0.10f)) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Text(L.netcap.screen.restartApps, fontSize = 12.sp, color = dim)
            }
        }

        // way 1: root
        SearchableSetting(SettingsSection.NETWORK_INTERCEPTOR, L.netcap.cert.rootTitle, hint = L.netcap.cert.rootWhat, keywords = "system store certificate install") {
            WayCard(cardBg, cardBorder, Icons.Outlined.AdminPanelSettings, C.rootTitle, C.rootBadge) {
                Text(C.rootWhat, fontSize = 12.5.sp)
                Fact(C.worksFor, C.rootWorksFor, dim)
                Fact(C.needs, C.rootNeeds, dim)
                Fact(C.undo, C.rootUndo, dim)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = hasCert && !task.running, onClick = { NetcapCertTask.install(context) }) { Text(L.netcap.screen.installWithRoot) }
                    OutlinedButton(enabled = !task.running, onClick = { NetcapCertTask.remove(context) }) { Text(L.common.remove) }
                    TextButton(enabled = hasCert, onClick = { showCommands = NetcapCert.installScriptPreview(context) }) { Text(C.showCommands) }
                }
                // the live log of the last root run
                if (task.running || task.lines.isNotEmpty() || task.message != null) {
                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (task.running) {
                                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    when (task.action) {
                                        "install" -> C.logInstall
                                        "remove" -> C.logRemove
                                        "module_install" -> C.logModuleInstall
                                        "browsers_install" -> C.logBrowsersInstall
                                        "browsers_remove" -> C.logBrowsersRemove
                                        else -> C.logModuleRemove
                                    },
                                    fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
                                )
                                if (task.running) TextButton(onClick = { NetcapCertTask.cancel(C.cancelled) }) { Text(L.common.cancel) }
                            }
                            task.lines.forEach { line ->
                                Text("› $line", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp)
                            }
                            task.message?.let { msg ->
                                Text(
                                    (if (task.ok == true) "✓ " else "✗ ") + msg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                    color = if (task.ok == true) QuotaGreen else MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
                // browsers: Chromium ones trust Android's user certificates, not added system ones
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                var forBrowsers by remember { mutableStateOf(false) }
                LaunchedEffect(task.running, refreshKey) { forBrowsers = withContext(Dispatchers.IO) { NetcapCert.inUserStore(context) } }
                Row(Modifier.searchableSetting(SettingsSection.NETWORK_INTERCEPTOR, L.netcap.cert.browsersTitle, hint = L.netcap.cert.browsersWhat, keywords = "chrome chromium certificate"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(C.browsersTitle, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (forBrowsers) {
                        Surface(shape = RoundedCornerShape(50), color = QuotaGreen.copy(alpha = 0.14f)) {
                            Text(C.moduleInstalled, fontSize = 11.sp, color = QuotaGreen, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }
                Text(C.browsersWhat, fontSize = 12.sp, color = dim)
                Text(C.browsersMaybe, fontSize = 12.sp, color = MaterialTheme.colorScheme.tertiary)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = hasCert && !task.running, onClick = { NetcapCertTask.installForBrowsers(context) }) {
                        Text(if (forBrowsers) C.moduleReinstall else C.browsersInstall)
                    }
                    if (forBrowsers) OutlinedButton(enabled = !task.running, onClick = { NetcapCertTask.removeForBrowsers(context) }) { Text(L.common.remove) }
                }

                // the same at every boot: a small root module
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                val moduleOn = remember(task.running, refreshKey) { NetcapCert.moduleInstalled(context) }
                Row(Modifier.searchableSetting(SettingsSection.NETWORK_INTERCEPTOR, L.netcap.cert.moduleTitle, hint = L.netcap.cert.moduleWhat, keywords = "magisk boot certificate"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(C.moduleTitle, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (moduleOn) {
                        Surface(shape = RoundedCornerShape(50), color = QuotaGreen.copy(alpha = 0.14f)) {
                            Text(C.moduleInstalled, fontSize = 11.sp, color = QuotaGreen, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }
                Text(C.moduleWhat, fontSize = 12.sp, color = dim)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = hasCert && !task.running, onClick = { NetcapCertTask.installModule(context) }) {
                        Text(if (moduleOn) C.moduleReinstall else C.moduleInstall)
                    }
                    if (moduleOn) OutlinedButton(enabled = !task.running, onClick = { NetcapCertTask.removeModule(context) }) { Text(C.moduleRemove) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                Row(Modifier.searchableSetting(SettingsSection.NETWORK_INTERCEPTOR, L.netcap.cert.autoTitle, hint = L.netcap.cert.autoHint, keywords = "certificate automatic"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(C.autoTitle, fontSize = 13.5.sp)
                        Text(C.autoHint, fontSize = 12.sp, color = dim)
                    }
                    Switch(checked = certAuto, onCheckedChange = { certAuto = it; NetcapManager.Prefs.setCertAuto(context, it) }, modifier = Modifier.semantics { contentDescription = C.autoTitle })
                }
            }
        }

        // way 2: by hand, as a user certificate
        SearchableSetting(SettingsSection.NETWORK_INTERCEPTOR, L.netcap.cert.userTitle, hint = L.netcap.cert.userWhat, keywords = "user store certificate manual") {
            WayCard(cardBg, cardBorder, Icons.Outlined.TouchApp, C.userTitle, C.userBadge) {
                Text(C.userWhat, fontSize = 12.5.sp)
                Fact(C.worksFor, C.userWorksFor, dim)
                val direct = remember { NetcapCert.installIntent(context) != null }
                Step(1, C.step1)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = hasCert, onClick = {
                        scope.launch {
                            saved = runCatching { C.savedAt(NetcapCert.saveToDownloads(context).first) }.getOrElse { C.saveFailed(it.message ?: "?") }
                        }
                    }) {
                        Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(L.netcap.screen.saveToDownloads)
                    }
                }
                saved?.let { Text(it, fontSize = 12.sp, color = dim) }
                if (direct) {
                    // Android 7–10: the system's own install screen takes the certificate straight from the app
                    Step(2, C.step2Old)
                    Button(enabled = hasCert, onClick = {
                        NetcapCert.installIntent(context)?.let { i -> runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                    }) { Text(C.installNow) }
                } else {
                    Step(2, C.step2)
                    OutlinedButton(onClick = { NetcapCert.openSecuritySettings(context) }) {
                        Icon(Icons.Outlined.OpenInNew, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(C.openSecurity)
                    }
                    Step(3, C.step3)
                }
                Step(if (direct) 3 else 4, C.stepCheck)
                Text(C.userMonitored, fontSize = 12.sp, color = dim)
                Fact(C.undo, C.userUndo, dim)
                TextButton(onClick = { NetcapCert.openTrustedCredentials(context) }) { Text(C.openTrusted) }
            }
        }

        // way 3: the user's own app
        SearchableSetting(SettingsSection.NETWORK_INTERCEPTOR, L.netcap.cert.devTitle, hint = L.netcap.cert.devWhat, keywords = "network security config debug") {
            WayCard(cardBg, cardBorder, Icons.Outlined.Code, C.devTitle, null) {
                Text(C.devWhat, fontSize = 12.5.sp)
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)) {
                    Box {
                        Text(
                            DEV_SNIPPET, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp,
                            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 44.dp, top = 10.dp, bottom = 10.dp)
                        )
                        IconButton(onClick = { clipboard.setText(AnnotatedString(DEV_SNIPPET)) }, modifier = Modifier.align(Alignment.TopEnd)) {
                            Icon(Icons.Outlined.ContentCopy, L.common.copy)
                        }
                    }
                }
            }
        }

        // other: the file for other tools
        SearchableSetting(SettingsSection.NETWORK_INTERCEPTOR, L.netcap.cert.fileTitle, hint = L.netcap.cert.fileWhat, keywords = "share export pem certificate") {
            WayCard(cardBg, cardBorder, Icons.Outlined.Share, C.fileTitle, null) {
                Text(C.fileWhat, fontSize = 12.5.sp, color = dim)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = hasCert, onClick = {
                        runCatching {
                            val f = NetcapCert.shareFile(context)
                            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                            val send = Intent(Intent.ACTION_SEND).setType("application/x-x509-ca-cert")
                                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(send, C.share).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure { saved = C.saveFailed(it.message ?: "?") }
                    }) { Text(C.share) }
                    OutlinedButton(enabled = hasCert, onClick = {
                        NetcapCert.certPem(context)?.let { clipboard.setText(AnnotatedString(it)) }
                    }) { Text(C.copyPem) }
                }
            }
        }
    }

    showCommands?.let { script ->
        AlertDialog(
            onDismissRequest = { showCommands = null },
            title = { Text(C.commandsTitle) },
            text = {
                Column {
                    Text(C.commandsHint, fontSize = 12.5.sp, color = dim)
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer(
                        Modifier.heightIn(max = 380.dp).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                    ) {
                        Text(
                            script, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, lineHeight = 14.sp,
                            modifier = Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(8.dp)
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCommands = null }) { Text(L.common.close) } },
            dismissButton = {
                Row {
                    TextButton(onClick = { showCommands = NetcapCert.removeScriptPreview() }) { Text(C.removeCommands) }
                    TextButton(onClick = { clipboard.setText(AnnotatedString(script)) }) { Text(L.common.copy) }
                }
            }
        )
    }
}

@Composable
private fun WayCard(cardBg: Color, cardBorder: BorderStroke, icon: ImageVector, title: String, badge: String?, content: @Composable ColumnScope.() -> Unit) {
    Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cardBg), border = cardBorder) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (badge != null) {
                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) {
                        Text(badge, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                    }
                }
            }
            content()
        }
    }
}

/** "Works for: …" with the label in bold. */
@Composable
private fun Fact(label: String, text: String, dim: Color) {
    Row {
        Text("$label ", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text(text, fontSize = 12.sp, color = dim)
    }
}

@Composable
private fun Step(n: Int, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(20.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) { Text("$n", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 12.5.sp)
    }
}
