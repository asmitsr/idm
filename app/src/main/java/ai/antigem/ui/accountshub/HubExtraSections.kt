package ai.antigem.ui.accountshub

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID


data class HubPromptShortcut(
    val id: String,
    val keyword: String,
    val title: String,
    val body: String
)

data class HubProxyPool(
    val id: String,
    val label: String,
    val rule: String, // host:port or scheme://host:port, never credentials
    val bypass: String = ""
)

object HubMoreStore {
    private const val PREFS = "accounts_hub"

    fun loadShortcuts(context: Context): List<HubPromptShortcut> {
        val raw = prefs(context).getString("prompt_shortcuts", null)
            ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                HubPromptShortcut(
                    o.optString("id"), o.optString("keyword"),
                    o.optString("title"), o.optString("body")
                )
            }.filter { it.body.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun saveShortcuts(context: Context, items: List<HubPromptShortcut>) {
        val arr = JSONArray()
        items.forEach { s ->
            arr.put(
                JSONObject().put("id", s.id).put("keyword", s.keyword)
                    .put("title", s.title).put("body", s.body)
            )
        }
        prefs(context).edit().putString("prompt_shortcuts", arr.toString()).apply()
    }

    fun loadProxyPools(context: Context): List<HubProxyPool> {
        val raw = prefs(context).getString("proxy_pools", null)
            ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                HubProxyPool(
                    o.optString("id"), o.optString("label"),
                    o.optString("rule"), o.optString("bypass")
                )
            }.filter { hubProxyRuleError(it.rule) == null }
        }.getOrDefault(emptyList())
    }

    fun saveProxyPools(context: Context, items: List<HubProxyPool>) {
        val arr = JSONArray()
        items.forEach { p ->
            arr.put(
                JSONObject().put("id", p.id).put("label", p.label)
                    .put("rule", p.rule).put("bypass", p.bypass)
            )
        }
        prefs(context).edit().putString("proxy_pools", arr.toString()).apply()
    }

    /** Manual quota note per provider, typed by the user (never fetched). */
    fun loadQuotaNotes(context: Context): Map<String, String> {
        val raw = prefs(context).getString("quota_notes", null)
            ?: return emptyMap()
        return runCatching {
            val o = JSONObject(raw)
            o.keys().asSequence().associateWith { o.optString(it) }
        }.getOrDefault(emptyMap())
    }

    fun saveQuotaNote(context: Context, providerId: String, note: String) {
        val notes = loadQuotaNotes(context).toMutableMap()
        if (note.isBlank()) notes.remove(providerId) else notes[providerId] = note
        val o = JSONObject()
        notes.forEach { (k, v) -> o.put(k, v) }
        prefs(context).edit().putString("quota_notes", o.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Local usage counters for the quota dashboard. Integration calls
 * [record] from the existing compare/broadcast/API-studio flows; until a
 * flow records, its count honestly stays at whatever was recorded.
 * No provider usage percentage is ever shown: providers do not expose
 * that to a WebView, and inventing one would be a fake number.
 */
object HubUsageStore {
    private const val PREFS = "accounts_hub"

    fun record(context: Context, event: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "usage_" + event.filter { it.isLetterOrDigit() || it == '_' }
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
    }

    fun count(context: Context, event: String): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt("usage_" + event, 0)
}

/** Proxy rule check: host:port, optional scheme, no credentials/spaces. */
fun hubProxyRuleError(rule: String): String? {
    val clean = rule.trim()
    if (clean.isBlank()) return "Enter host:port."
    if (clean.any { it.isWhitespace() }) return "Remove spaces from the proxy rule."
    if (clean.contains('@')) {
        return "Do not put a username/password in a pool entry."
    }
    val hostPort = clean.substringAfter("://", clean)
    val port = hostPort.substringAfterLast(':', "").toIntOrNull()
    val host = hostPort.substringBeforeLast(':')
    if (host.isBlank() || port == null || port !in 1..65535) {
        return "Use host:port, for example proxy.example.com:8080."
    }
    return null
}

/**
 * Separate extra sections for the existing Accounts Hub: quota dashboard,
 * encrypted backup/restore, custom isolated sites, prompt shortcuts and
 * proxy pools. Each section is dropped into the existing scrolling column
 * as-is; nothing here changes the app layout or navigation.
 * Backup/sync payloads exclude cookies, sessions, passwords, PIN, API
 * keys and proxy credentials. Quota shows honest local counts only.
 */

@Composable
private fun ExtraSectionTitle(text: String) {
    Text(
        text,
        fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.titleMedium
    )
    Spacer(Modifier.height(8.dp))
}


/**
 * Extra sections only. The existing Accounts Hub screen, layout and
 * navigation stay exactly as they are; the caller drops these separate
 * sections into its existing scrolling column (20dp sides, 12dp rhythm).
 * No bottom nav, no Home/More tab, no redesign.
 */
@Composable
fun HubGroupChatSection(
    accounts: List<HubAccount>,
    bengali: Boolean = false,
    onGroupChat: (List<HubAccount>) -> Unit
) {
    ExtraSectionTitle(if (bengali) "গ্রুপ চ্যাট" else "Group chat")
    val groups = ALL_HUB_PROVIDERS.mapNotNull { provider ->
        val group = accounts.filter { it.providerId == provider.id }
        if (group.size >= 2) provider to group else null
    }
    if (groups.isEmpty()) {
        Text(
            if (bengali) {
                "একই provider-এর ২টি account থাকলে group chat চালু হবে।"
            } else {
                "Add 2 accounts of the same provider to use group chat."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    groups.forEach { (provider, group) ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Text(
                "${provider.name} (${group.size})",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { onGroupChat(group.take(4)) }) {
                Text(if (bengali) "গ্রুপ চ্যাট" else "Group chat")
            }
        }
    }
}

@Composable
fun HubQuotaDashboardSection(accounts: List<HubAccount>, bengali: Boolean) {
    val context = LocalContext.current
    var notes by remember { mutableStateOf(HubMoreStore.loadQuotaNotes(context)) }
    ExtraSectionTitle(if (bengali) "কোটা ড্যাশবোর্ড" else "Quota dashboard")
    Text(
        "Real local counts only. Providers do not report remaining quota " +
            "to this app, so no usage percentage is shown. Write your own " +
            "limit/reset note per provider if you track it."
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        QuotaCard("Accounts", accounts.size.toString(), Modifier.weight(1f))
        QuotaCard(
            "Broadcasts",
            HubUsageStore.count(context, "broadcast").toString(),
            Modifier.weight(1f)
        )
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        QuotaCard(
            "Compares",
            HubUsageStore.count(context, "compare").toString(),
            Modifier.weight(1f)
        )
        QuotaCard(
            "API chats",
            HubUsageStore.count(context, "api_chat").toString(),
            Modifier.weight(1f)
        )
    }
    Spacer(Modifier.height(8.dp))
    ALL_HUB_PROVIDERS.forEach { provider ->
        val count = accounts.count { it.providerId == provider.id }
        if (count == 0 && notes[provider.id].isNullOrBlank()) return@forEach
        var note by remember(provider.id, notes[provider.id]) {
            mutableStateOf(notes[provider.id] ?: "")
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text("${provider.name} ($count)")
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("My limit / reset note") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            TextButton(onClick = {
                HubMoreStore.saveQuotaNote(context, provider.id, note.trim())
                notes = HubMoreStore.loadQuotaNotes(context)
            }) { Text("Save") }
        }
    }
}

@Composable
private fun QuotaCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(
                value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun HubEncryptedBackupSection(
    accounts: List<HubAccount>,
    categories: Map<String, HubCategory>,
    notebook: String,
    onStatus: (String) -> Unit,
    onRestorePayload: (String) -> String,
    onSyncUploadEncrypted: ((String) -> String)?
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var passphrase by remember { mutableStateOf("") }
    var envelope by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<HubEncryptedBackup.Preview?>(null) }
    var pendingPayload by remember { mutableStateOf<String?>(null) }

    ExtraSectionTitle("Encrypted backup / restore")
    Text(
        "AES-256-GCM with your passphrase (8+ characters, never stored). " +
            "Includes account list, notebook, vault saves, custom sites, " +
            "shortcuts and proxy pools. Never cookies, sessions, " +
            "passwords, PIN or API keys — you sign in again after restore."
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = passphrase,
        onValueChange = { passphrase = it },
        label = { Text("Backup passphrase") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            enabled = passphrase.length >= 8,
            onClick = {
                val payload = HubEncryptedBackup.buildPayload(
                    accounts = accounts,
                    categories = categories,
                    notebook = notebook,
                    vaultSavedIds = HubPromptVaultStore.loadSavedIds(context),
                    ownPrompts = HubPromptVaultStore.loadOwnPrompts(context),
                    customSites = HubCustomSiteStore.load(context),
                    shortcuts = HubMoreStore.loadShortcuts(context),
                    proxyPools = HubMoreStore.loadProxyPools(context)
                )
                val sealed = HubEncryptedBackup.encrypt(payload, passphrase)
                if (sealed == null) {
                    onStatus("Backup failed. Try a longer passphrase.")
                } else {
                    envelope = sealed
                    onStatus("Encrypted backup ready below. Copy and keep it safe.")
                }
            }
        ) { Text("Create backup") }
        Button(
            enabled = envelope.isNotBlank() && passphrase.isNotEmpty(),
            onClick = {
                val payload = HubEncryptedBackup.decrypt(envelope, passphrase)
                if (payload == null) {
                    preview = null
                    pendingPayload = null
                    onStatus("Could not open backup: wrong passphrase or damaged text.")
                } else {
                    pendingPayload = payload
                    preview = HubEncryptedBackup.preview(payload)
                    onStatus("Backup opened. Check the preview, then apply.")
                }
            }
        ) { Text("Open backup") }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = envelope,
        onValueChange = { envelope = it },
        label = { Text("Encrypted backup text (paste here to restore)") },
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(
            enabled = envelope.isNotBlank(),
            onClick = {
                clipboard.setText(AnnotatedString(envelope))
                onStatus("Encrypted backup copied.")
            }
        ) { Text("Copy") }
        if (onSyncUploadEncrypted != null) {
            TextButton(
                enabled = envelope.isNotBlank(),
                onClick = { onStatus(onSyncUploadEncrypted(envelope)) }
            ) { Text("Upload encrypted (sync)") }
        }
    }
    preview?.let { p ->
        Spacer(Modifier.height(8.dp))
        Text(
            "Restore preview: ${p.accounts} accounts, ${p.ownPrompts} own " +
                "prompts, ${p.customSites} custom sites, ${p.shortcuts} " +
                "shortcuts, ${p.proxyPools} proxy pools" +
                if (p.hasNotebook) ", notebook included." else "."
        )
        Spacer(Modifier.height(8.dp))
        Button(
            enabled = pendingPayload != null,
            onClick = {
                val payload = pendingPayload ?: return@Button
                onStatus(onRestorePayload(payload))
                pendingPayload = null
                preview = null
            }
        ) { Text("Apply restore") }
    }
}

@Composable
fun HubCustomSitesSection(
    onOpenCustomSite: (HubCustomSite) -> Unit,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    var sites by remember { mutableStateOf(HubCustomSiteStore.load(context)) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    ExtraSectionTitle("Custom isolated sites")
    if (sites.isEmpty()) Text("No custom sites yet.")
    sites.forEach { site ->
        Card(
            Modifier.fillMaxWidth().padding(vertical = 4.dp)
                .clickable { onOpenCustomSite(site) }
        ) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(site.name, fontWeight = FontWeight.SemiBold)
                    Text(
                        site.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = {
                    HubCustomSiteStore.remove(context, site)
                    sites = HubCustomSiteStore.load(context)
                    HubCustomProviders.register(sites)
                    onStatus("Removed ${site.name} and its isolated session.")
                }) { Text("Remove") }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text("Site name") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = url,
        onValueChange = { url = it },
        label = { Text("https://example.com") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    Button(
        enabled = url.isNotBlank(),
        onClick = {
            val (site, message) = HubCustomSiteStore.add(context, name, url)
            onStatus(message)
            if (site != null) {
                sites = HubCustomSiteStore.load(context)
                HubCustomProviders.register(sites)
                name = ""
                url = ""
            }
        }
    ) { Text("Add custom site") }
}

@Composable
fun HubPromptShortcutsSection(
    onBroadcast: (String) -> Unit,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var items by remember { mutableStateOf(HubMoreStore.loadShortcuts(context)) }
    var keyword by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }

    ExtraSectionTitle("Prompt shortcuts")
    Text(
        "Your own keyword prompts, one tap to copy or broadcast inside " +
            "the hub. They do not expand system-wide in other apps."
    )
    Spacer(Modifier.height(8.dp))
    if (items.isEmpty()) Text("No shortcuts yet.")
    items.forEach { item ->
        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(
                    item.keyword + " · " + item.title,
                    fontWeight = FontWeight.SemiBold
                )
                Text(item.body, style = MaterialTheme.typography.bodyMedium)
                Row {
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(item.body))
                        onStatus("Copied shortcut ${item.keyword}.")
                    }) { Text("Copy") }
                    TextButton(onClick = { onBroadcast(item.body) }) {
                        Text("Broadcast")
                    }
                    TextButton(onClick = {
                        items = items.filter { it.id != item.id }
                        HubMoreStore.saveShortcuts(context, items)
                    }) { Text("Delete") }
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = keyword,
        onValueChange = { keyword = it },
        label = { Text("Keyword (e.g. /fix)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = title,
        onValueChange = { title = it },
        label = { Text("Title") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = body,
        onValueChange = { body = it },
        label = { Text("Prompt text") },
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    Button(
        enabled = body.isNotBlank(),
        onClick = {
            val item = HubPromptShortcut(
                id = UUID.randomUUID().toString(),
                keyword = keyword.trim().ifBlank { "/prompt" },
                title = title.trim().ifBlank { "Shortcut" },
                body = body.trim()
            )
            items = items + item
            HubMoreStore.saveShortcuts(context, items)
            keyword = ""
            title = ""
            body = ""
            onStatus("Shortcut saved.")
        }
    ) { Text("Save shortcut") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HubProxyPoolsSection(
    accounts: List<HubAccount>,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    var pools by remember { mutableStateOf(HubMoreStore.loadProxyPools(context)) }
    var label by remember { mutableStateOf("") }
    var rule by remember { mutableStateOf("") }
    var bypass by remember { mutableStateOf("") }

    ExtraSectionTitle("Proxy pools")
    Text(
        "Named proxy entries you can apply to an account. Android WebView " +
            "proxy is global while an account is open (applied on open, " +
            "cleared on close) — it is not a separate proxy per profile. " +
            "Pool entries hold host:port only, never credentials."
    )
    Spacer(Modifier.height(8.dp))
    if (pools.isEmpty()) Text("No proxy pools yet.")
    pools.forEach { pool ->
        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(pool.label, fontWeight = FontWeight.SemiBold)
                Text(
                    pool.rule +
                        if (pool.bypass.isBlank()) "" else " · bypass: " + pool.bypass,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (accounts.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Apply to:",
                        style = MaterialTheme.typography.labelMedium
                    )
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        accounts.forEach { account ->
                            TextButton(onClick = {
                                val current = HubAdvanced.load(context, account)
                                HubAdvanced.save(
                                    context,
                                    account,
                                    current.copy(
                                        proxyRule = pool.rule,
                                        bypassRules = pool.bypass
                                    )
                                )
                                onStatus(
                                    "Proxy pool ${pool.label} applied to " +
                                        account.name.ifBlank {
                                            account.providerOrNull?.name
                                                ?: account.providerId
                                        } +
                                        ". It takes effect when that account opens."
                                )
                            }) {
                                Text(
                                    account.name.ifBlank {
                                        account.providerOrNull?.name
                                            ?: account.providerId
                                    }
                                )
                            }
                        }
                    }
                }
                TextButton(onClick = {
                    pools = pools.filter { it.id != pool.id }
                    HubMoreStore.saveProxyPools(context, pools)
                }) { Text("Delete pool") }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = label,
        onValueChange = { label = it },
        label = { Text("Pool name") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = rule,
        onValueChange = { rule = it },
        label = { Text("host:port or scheme://host:port") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = bypass,
        onValueChange = { bypass = it },
        label = { Text("Bypass list (optional)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    Button(
        enabled = rule.isNotBlank(),
        onClick = {
            val error = hubProxyRuleError(rule)
            if (error != null) {
                onStatus(error)
            } else {
                val pool = HubProxyPool(
                    id = UUID.randomUUID().toString(),
                    label = label.trim().ifBlank { "Proxy pool" },
                    rule = rule.trim(),
                    bypass = bypass.trim()
                )
                pools = pools + pool
                HubMoreStore.saveProxyPools(context, pools)
                label = ""
                rule = ""
                bypass = ""
                onStatus("Proxy pool saved.")
            }
        }
    ) { Text("Save proxy pool") }
}
