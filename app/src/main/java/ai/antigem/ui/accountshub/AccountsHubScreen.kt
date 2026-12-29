package ai.antigem.ui.accountshub

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import java.security.KeyStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * Accounts Hub: several AI web accounts side by side, each in its own
 * isolated WebView session.
 *
 * Isolation uses androidx.webkit multi-profile (already a dependency):
 * every account gets a named profile via [ProfileStore], and the WebView is
 * bound to it with [WebViewCompat.setProfile] before any page loads, so
 * cookies, DOM storage and cache stay separate per account. On a WebView
 * build without MULTI_PROFILE the screen says so plainly and accounts would
 * share one session — it never pretends isolation exists when it does not.
 *
 * No password is ever asked for, stored or handled here: the user signs in
 * on the provider's own page inside the WebView. Optional per-account
 * proxy (global in effect) and experimental timezone live in HubAdvanced
 * with their limits stated in the UI; no claim of bypassing any provider
 * limit. File upload/camera, downloads and sign-in popups come from the
 * shared createHubWebView factory.
 */

data class HubProvider(val id: String, val name: String, val url: String)

val HUB_PROVIDERS = listOf(
    HubProvider("muse", "Muse", "https://muse.ai/"),
    HubProvider("chatgpt", "ChatGPT", "https://chatgpt.com/"),
    HubProvider("claude", "Claude", "https://claude.ai/"),
    HubProvider("gemini", "Gemini", "https://gemini.google.com/"),
    HubProvider("deepseek", "DeepSeek", "https://chat.deepseek.com/"),
    HubProvider("grok", "Grok", "https://grok.com/"),
    HubProvider("manus", "Manus", "https://manus.im/"),
    HubProvider("perplexity", "Perplexity", "https://www.perplexity.ai/")
)

data class HubAccount(
    val id: String,
    val providerId: String,
    val name: String,
    val profileName: String
) {
    val provider: HubProvider get() = ALL_HUB_PROVIDERS.firstOrNull { it.id == providerId } ?: HubCustomSiteRegistry.provider(providerId)
}

/** Account list only (names + profile ids). Never credentials. */
object AccountsHubStore {
    private const val PREFS = "accounts_hub"
    private const val KEY = "accounts_json"

    fun load(context: Context): List<HubAccount> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                HubAccount(
                    id = o.getString("id"),
                    providerId = o.getString("providerId"),
                    name = o.optString("name"),
                    profileName = o.getString("profileName")
                )
            }.filter { a -> ALL_HUB_PROVIDERS.any { it.id == a.providerId } }
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, accounts: List<HubAccount>) {
        val arr = JSONArray()
        accounts.forEach { a ->
            arr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("providerId", a.providerId)
                    .put("name", a.name)
                    .put("profileName", a.profileName)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    fun newAccount(provider: HubProvider, name: String): HubAccount {
        val id = UUID.randomUUID().toString()
        return HubAccount(id, provider.id, name.trim(), "hub-$id")
    }

    // Privacy PIN: only a salted SHA-256 hash is kept, never the PIN itself.
    fun hasPin(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("pin_hash")

    fun setPin(context: Context, pin: String?) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (pin.isNullOrBlank()) prefs.remove("pin_hash").remove("pin_salt")
        else {
            val salt = UUID.randomUUID().toString()
            prefs.putString("pin_salt", salt).putString("pin_hash", hashPin(salt, pin))
        }
        prefs.apply()
    }

    fun checkPin(context: Context, pin: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = prefs.getString("pin_salt", null) ?: return true
        return prefs.getString("pin_hash", null) == hashPin(salt, pin)
    }

    private fun hashPin(salt: String, pin: String): String =
        MessageDigest.getInstance("SHA-256").digest("$salt:$pin".toByteArray())
            .joinToString("") { "%02x".format(it) }

    /** Clears one account's session (cookies/storage); next open starts signed out. */
    fun clearSession(account: HubAccount) = deleteProfile(account)

    /** Removes the account's isolated WebView profile (cookies/storage) too. */
    fun deleteProfile(account: HubAccount) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching { ProfileStore.getInstance().deleteProfile(account.profileName) }
        }
    }
}

@Composable
fun AccountsHubScreen(cardBg: Color, cardBorder: BorderStroke, onOpenApiKeys: (() -> Unit)? = null, initialProviderId: String? = null, onInitialConsumed: (() -> Unit)? = null, initialCompare: Boolean = false) {
    val context = LocalContext.current
    var accounts by remember { mutableStateOf(AccountsHubStore.load(context)) }
    // Opened from the Agents list (Muse card): go straight to that provider's first account,
    // or to adding one when none exists yet. PIN lock below still applies first.
    var openAccount by remember { mutableStateOf(accounts.firstOrNull { it.providerId == initialProviderId }) }
    var adding by remember {
        mutableStateOf(
            if (initialProviderId != null && accounts.none { it.providerId == initialProviderId })
                ALL_HUB_PROVIDERS.firstOrNull { it.id == initialProviderId } else null
        )
    }
    var renaming by remember { mutableStateOf<HubAccount?>(null) }
    var search by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Set<String>>(
        if (initialCompare) ALL_HUB_PROVIDERS.mapNotNull { prov ->
            accounts.firstOrNull { it.providerId == prov.id }?.id
        }.take(4).toSet() else emptySet()) }
    var selectedByok by remember { mutableStateOf<Set<String>>(emptySet()) }
    var comparing by remember { mutableStateOf<List<HubAccount>>(emptyList()) }
    var comparingActive by remember { mutableStateOf(false) }
    var unlocked by remember { mutableStateOf(!AccountsHubStore.hasPin(context)) }
    androidx.compose.runtime.LaunchedEffect(Unit) { if (initialProviderId != null) onInitialConsumed?.invoke() }
    var pinDialog by remember { mutableStateOf(false) }
    var cookieTarget by remember { mutableStateOf<HubAccount?>(null) }
    var apiStudio by remember { mutableStateOf(false) }
    var advancedTarget by remember { mutableStateOf<HubAccount?>(null) }
    var categoryFilter by remember { mutableStateOf<HubCategory?>(null) }
    var categories by remember { mutableStateOf(HubCategoryStore.load(context)) }
    var syncStatus by remember { mutableStateOf("") }
    var notebook by remember {
        mutableStateOf(
            context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE)
                .getString("notebook", "") ?: ""
        )
    }
    val isolated = remember {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    }
    // Host Activity file-picker wiring (item 15): one launcher for the
    // account view and every Compare pane; results go to whichever pane
    // asked. Camera capture is offered for image inputs when the app
    // declares the FileProvider (see HOOKS.md).
    val fileChooserCallback = rememberHubFileChooserCallback()
    var cookieStatus by remember { mutableStateOf("") }

    if (!unlocked) {
        PinGate(onUnlock = { unlocked = true })
        return
    }
    if (comparingActive) {
        HubCompareScreen(comparing, prompt,
            onSaveWinnerToNotebook = { text ->
                notebook = if (notebook.isBlank()) text else notebook + "\n\n" + text
                context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE)
                    .edit().putString("notebook", notebook).apply()
            },
            fileChooserCallback = fileChooserCallback,
            byokEndpoints = HUB_API_ENDPOINTS.filter { it.id in selectedByok },
            onClose = {
                comparing = emptyList(); comparingActive = false
                // The global proxy must not leak into the rest of IDM.
                HubAdvanced.clearProxy { }
            })
        return
    }
    if (apiStudio) {
        HubApiStudioScreen(onClose = { apiStudio = false },
            onSaveToNotebook = { text ->
                notebook = if (notebook.isBlank()) text else notebook + "\n\n" + text
                context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE)
                    .edit().putString("notebook", notebook).apply()
            })
        return
    }
    val current = openAccount
    if (current != null) {
        AccountWebView(
            account = current,
            fileChooserCallback = fileChooserCallback,
            onClose = {
                openAccount = null
                // Applied on open, cleared on close: the global proxy
                // belongs to this account screen only.
                HubAdvanced.clearProxy { }
            }
        )
        return
    }

    // Host screen already shows the "Accounts Hub" header — do not repeat
    // it here (that duplicate clipped against the host title).
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            if (isolated)
                "Each account keeps its own signed-in session, separate from the others. " +
                    "You sign in on the provider's own page; IDM never sees or stores your password."
            else
                "This phone's WebView does not support isolated sessions, so accounts would " +
                    "share one sign-in. Update Android System WebView to use separate accounts.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = search, onValueChange = { search = it },
            label = { Text("Search accounts") }, singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        )
        HubDashboardStats(accounts, categories)
        HubCategoryFilterRow(accounts, categories, categoryFilter) { categoryFilter = it }
        Text("Agent Compare", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = prompt, onValueChange = { prompt = it },
            label = { Text("One task for every agent") },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                enabled = selected.size + selectedByok.size in 2..7 && selected.size <= 4,
                onClick = { comparing = accounts.filter { it.id in selected }; comparingActive = true }
            ) { Text("Compare") }
            TextButton(onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("prompt", prompt))
            }) { Text("Copy prompt") }
            TextButton(onClick = { pinDialog = true }) {
                Text(if (AccountsHubStore.hasPin(context)) "Change PIN" else "Set PIN lock")
            }
        }
        Text("BYOK models (key saved in API Studio)",
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        HUB_API_ENDPOINTS.forEach { endpoint ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = endpoint.id in selectedByok, onCheckedChange = { on ->
                    selectedByok = if (on) selectedByok + endpoint.id else selectedByok - endpoint.id
                })
                Text(
                    endpoint.name + if (endpoint.needsKey && !HubApiKeyStore.has(context, endpoint.id)) " (no key yet)" else "",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        Text(
            "Tick accounts below and/or BYOK models, write one prompt, tap Compare, then pick the winner.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        ALL_HUB_PROVIDERS.forEach { provider ->
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    provider.name, Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = { adding = provider }) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Text("Add account")
                }
            }
            accounts.filter { it.providerId == provider.id && (categoryFilter == null || categories[it.id] == categoryFilter) &&
                (search.isBlank() || it.name.contains(search, true) || provider.name.contains(search, true)) }
                .forEach { account ->
                Card(
                    Modifier.fillMaxWidth()
                        .clickable { openAccount = account },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = account.id in selected,
                            onCheckedChange = { on ->
                                selected = if (on) selected + account.id else selected - account.id
                            }
                        )
                        Text(
                            account.name.ifBlank { provider.name },
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                        TextButton(onClick = { renaming = account }) { Text("Rename") }
                        TextButton(onClick = { cookieTarget = account }) { Text("Cookies") }
                        TextButton(onClick = { advancedTarget = account }) { Text("Advanced") }
                        TextButton(onClick = {
                            val i = accounts.indexOf(account)
                            if (i > 0) {
                                accounts = accounts.toMutableList().also {
                                    it[i] = it[i - 1]; it[i - 1] = account
                                }
                                AccountsHubStore.save(context, accounts)
                            }
                        }) { Text("Up") }
                        TextButton(onClick = { AccountsHubStore.clearSession(account) }) {
                            Text("Clear")
                        }
                        IconButton(onClick = {
                            AccountsHubStore.deleteProfile(account)
                            accounts = accounts - account
                            AccountsHubStore.save(context, accounts)
                        }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Remove account")
                        }
                    }
                }
            }
        }


        Spacer(Modifier.height(8.dp))
        Text("API keys (BYOK)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Use your own provider API keys in IDM's existing provider settings. " +
            "Accounts Hub does not store API keys.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { apiStudio = true }) { Text("Open API Studio (your own key)") }
        if (onOpenApiKeys != null) TextButton(onClick = onOpenApiKeys) {
            Text("Open provider / API key settings")
        }
        Spacer(Modifier.height(8.dp))
        Text("Sync account list and notebook (WebDAV)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Syncs only account names, providers and notebook/templates. " +
            "Never cookies, sessions or passwords. Use HTTPS WebDAV you trust.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        var davUrl by remember { mutableStateOf(context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE).getString("dav_url", "") ?: "") }
        var davUser by remember { mutableStateOf(context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE).getString("dav_user", "") ?: "") }
        var davPass by remember { mutableStateOf(HubSecretStore.load(context)) }
        OutlinedTextField(davUrl, { davUrl = it }, label = { Text("WebDAV file URL (https://.../accounts-hub.json)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(davUser, { davUser = it }, label = { Text("WebDAV username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(davPass, { davPass = it }, label = { Text("WebDAV password (remembered encrypted on this phone)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Row {
            Button(onClick = {
                saveDavSettings(context, davUrl, davUser, davPass)
                syncStatus = "Uploading..."
                Thread {
                    val r = webDavTransfer(davUrl, davUser, davPass, exportMetadata(accounts, notebook))
                    android.os.Handler(android.os.Looper.getMainLooper()).post { syncStatus = r }
                }.start()
            }) { Text("Upload") }
            TextButton(onClick = {
                saveDavSettings(context, davUrl, davUser, davPass)
                syncStatus = "Downloading..."
                Thread {
                    val r = webDavTransfer(davUrl, davUser, davPass, null)
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        val parsed = parseMetadata(r)
                        if (parsed == null) syncStatus = r else {
                            accounts = parsed.first.map { AccountsHubStore.newAccount(it.second, it.first) }
                            AccountsHubStore.save(context, accounts)
                            notebook = parsed.second
                            context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE).edit().putString("notebook", notebook).apply()
                            syncStatus = "Downloaded. Sign in again on each account; sessions never sync."
                        }
                    }
                }.start()
            }) { Text("Download") }
            TextButton(onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("accounts-hub", exportMetadata(accounts, notebook)))
                syncStatus = "Metadata JSON copied. It has no cookies or passwords."
            }) { Text("Copy export JSON") }
        }
        if (syncStatus.isNotBlank()) Text(syncStatus)
        if (cookieStatus.isNotBlank()) Text(cookieStatus)
        Text("Per-account proxy/timezone (Advanced on each account): Android WebView " +
            "proxy is global, not per profile — it is applied when an account opens " +
            "and cleared when it closes, and affects every WebView while on. " +
            "Timezone is an experimental JS override; the server still sees your " +
            "real IP timezone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Text("Notebook / prompt templates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = notebook,
            onValueChange = {
                notebook = it
                context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE)
                    .edit().putString("notebook", it).apply()
            },
            label = { Text("Notes and reusable prompts (saved on this phone only)") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
        HubLanSyncSection(accounts, notebook, categories) { parsed ->
            accounts = parsed.accounts.mapNotNull { imp -> hubProviderOrNull(imp.providerId)?.let { AccountsHubStore.newAccount(it, imp.name) } }
            AccountsHubStore.save(context, accounts)
            notebook = parsed.notebook
            context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE)
                .edit().putString("notebook", notebook).apply()
        }
        Spacer(Modifier.height(16.dp))
        val (hubTheme, pickHubTheme) = rememberHubTheme()
        HubThemePicker(hubTheme) { pickHubTheme(it) }
        Spacer(Modifier.height(16.dp))
        HubHelpSection()
        Spacer(Modifier.height(16.dp))
        HubBugReportSection()
        Spacer(Modifier.height(16.dp))
        HubPromptVaultSection(onBroadcast = { prompt = it; syncStatus = "Prompt ready above in Agent Compare." },
            onSaveToNotebook = { text ->
                notebook = if (notebook.isBlank()) text else notebook + "\n\n" + text
                context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE).edit().putString("notebook", notebook).apply()
            })
        Spacer(Modifier.height(16.dp))
        HubGroupChatSection(accounts) { group -> comparing = group; comparingActive = true }
        Spacer(Modifier.height(16.dp))
        HubQuotaDashboardSection(accounts, false)
        Spacer(Modifier.height(16.dp))
        HubEncryptedBackupSection(accounts, categories, notebook,
            onStatus = { syncStatus = it },
            onRestorePayload = { payload ->
                val parsed = parseMetadata(payload) ?: return@HubEncryptedBackupSection "Restore failed: unknown account in backup."
                accounts = parsed.first.map { (name, provider) -> AccountsHubStore.newAccount(provider, name) }
                AccountsHubStore.save(context, accounts)
                notebook = parsed.second
                context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE).edit().putString("notebook", notebook).apply()
                "Restored. Sign in again on each provider."
            },
            onSyncUploadEncrypted = null)
        Spacer(Modifier.height(16.dp))
        HubCustomSitesSection(
            onOpenCustomSite = { site ->
                HubCustomSiteRegistry.register(site)
                openAccount = HubAccount(site.id, site.id, site.name, site.profileName)
            },
            onStatus = { syncStatus = it })
        Spacer(Modifier.height(16.dp))
        HubPromptShortcutsSection(onBroadcast = { prompt = it; syncStatus = "Shortcut ready above in Agent Compare." },
            onStatus = { syncStatus = it })
        Spacer(Modifier.height(16.dp))
        HubProxyPoolsSection(accounts) { syncStatus = it }
    }

    advancedTarget?.let { account ->
        AlertDialog(
            onDismissRequest = { advancedTarget = null },
            title = { Text("Advanced: " + account.name.ifBlank { account.provider.name }) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                DesktopModeToggle(account) { }
                HubCategoryPicker(categories[account.id] ?: HubCategory.OTHER) { cat ->
                    categories = categories + (account.id to cat)
                    HubCategoryStore.save(context, categories)
                }
                HubAdvancedSection(account)
            } },
            confirmButton = { TextButton(onClick = { advancedTarget = null }) { Text("Close") } }
        )
    }

    cookieTarget?.let { account ->
        var cookieText by remember(account) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { cookieTarget = null },
            title = { Text("Import cookies for ${account.provider.name}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Only for your own account. Cookies are a live sign-in: anyone with them " +
                        "can act as you. They go straight into this account's WebView profile, " +
                        "are never stored, logged or synced by IDM. Accepted: " +
                        "name=value; name2=value2, Set-Cookie lines (Domain/Path/" +
                        "Expires/Max-Age/Secure/HttpOnly/SameSite honoured), or a " +
                        "Netscape cookies.txt. Expired cookies are skipped and reported.")
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(cookieText, { cookieText = it }, label = { Text("Cookies") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(enabled = cookieText.isNotBlank(), onClick = {
                    cookieStatus = HubAdvanced.importPastedCookies(account, cookieText)
                        .summary()
                    cookieText = ""
                    cookieTarget = null
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { cookieTarget = null }) { Text("Cancel") } }
        )
    }

    if (pinDialog) {
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pinDialog = false },
            title = { Text("Privacy PIN lock") },
            text = {
                Column {
                    Text("4+ digits. Leave empty and save to remove the lock. " +
                        "If you forget it, clear IDM app data to reset.")
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pin, onValueChange = { pin = it.filter(Char::isDigit) },
                        label = { Text("New PIN (empty = remove)") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = pin.isEmpty() || pin.length >= 4,
                    onClick = {
                        AccountsHubStore.setPin(context, pin.ifEmpty { null })
                        pinDialog = false
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { pinDialog = false }) { Text("Cancel") }
            }
        )
    }

    renaming?.let { account ->
        var name by remember(account) { mutableStateOf(account.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename account") },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Name") }, singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    accounts = accounts.map {
                        if (it.id == account.id) it.copy(name = name.trim()) else it
                    }
                    AccountsHubStore.save(context, accounts)
                    renaming = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text("Cancel") }
            }
        )
    }

    adding?.let { provider ->
        var name by remember(provider) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = null },
            title = { Text("Add ${provider.name} account") },
            text = {
                Column {
                    Text("Name is optional, only to tell your accounts apart.")
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name (optional)") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val account = AccountsHubStore.newAccount(provider, name)
                    accounts = accounts + account
                    AccountsHubStore.save(context, accounts)
                    adding = null
                    openAccount = account
                }) { Text("Create and open") }
            },
            dismissButton = {
                TextButton(onClick = { adding = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun AccountWebView(
    account: HubAccount,
    fileChooserCallback: HubFileChooserCallback?,
    onClose: () -> Unit
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var status by remember { mutableStateOf("") }
    BackHandler {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else onClose()
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onClose) { Text("Back") }
            Text(
                account.name.ifBlank { account.provider.name },
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { webView?.reload() }) { Text("Reload") }
        }
        if (status.isNotBlank()) {
            Text(status, Modifier.padding(horizontal = 16.dp))
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                // Shared factory: isolated profile, file upload + camera,
                // downloads, sign-in popups, early timezone injection.
                // initialUrl is null on purpose: the account's proxy is
                // applied first (globally) and the page loads only in its
                // callback, so the first request cannot race past it.
                createHubWebView(
                    context = ctx,
                    account = account,
                    desktopMode = HubDesktopMode.load(ctx, account),
                    fileChooserCallback = fileChooserCallback,
                    onStatus = { status = it },
                    initialUrl = null
                ).also { view ->
                    webView = view
                    HubAdvanced.applyStoredProxy(ctx, account) { message ->
                        status = message
                        view.loadUrl(account.provider.url)
                    }
                }
            },
            onRelease = { view ->
                view.stopLoading()
                view.destroy()
            }
        )
    }
}

@Composable
private fun PinGate(onUnlock: () -> Unit) {
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("Accounts Hub locked", fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = pin, onValueChange = { pin = it.filter(Char::isDigit); wrong = false },
            label = { Text("Enter PIN") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        if (wrong) Text("Wrong PIN")
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            if (AccountsHubStore.checkPin(context, pin)) onUnlock() else wrong = true
        }) { Text("Unlock") }
    }
}

/**
 * Broadcast/compare: 2-4 accounts stacked, each in its isolated session.
 * "Fill prompt" only puts the text into the page's input box; the user
 * reviews and presses send themselves — nothing is auto-sent.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CompareView(accounts: List<HubAccount>, prompt: String, onClose: () -> Unit) {
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onClose) { Text("Back") }
            Text("Compare ${accounts.size} accounts", fontWeight = FontWeight.SemiBold)
        }
        accounts.forEach { account ->
            var view by remember(account.id) { mutableStateOf<WebView?>(null) }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    account.name.ifBlank { account.provider.name },
                    Modifier.weight(1f), fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = { view?.let { fillPrompt(it, prompt) } }) {
                    Text("Fill prompt")
                }
            }
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                            ProfileStore.getInstance().getOrCreateProfile(account.profileName)
                            WebViewCompat.setProfile(this, account.profileName)
                        }
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = WebViewClient()
                        webChromeClient = WebChromeClient()
                        view = this
                        loadUrl(account.provider.url)
                    }
                },
                onRelease = { it.stopLoading(); it.destroy() }
            )
        }
    }
}

private fun fillPrompt(view: WebView, prompt: String) {
    val escaped = prompt.replace("\\", "\\\\").replace("'", "\\'")
        .replace("\n", "\\n")
    view.evaluateJavascript(
        "(function(){var t='$escaped';" +
            "var e=document.querySelector('textarea,[contenteditable=\"true\"]');" +
            "if(!e)return 'none';e.focus();" +
            "if(e.tagName==='TEXTAREA'){e.value=t;}else{e.innerText=t;}" +
            "e.dispatchEvent(new Event('input',{bubbles:true}));return 'ok';})()",
        null
    )
}

/** Metadata only: names, providers, notebook. Never cookies/sessions/passwords/profile ids. */
private fun exportMetadata(accounts: List<HubAccount>, notebook: String): String {
    val arr = JSONArray()
    accounts.forEach { arr.put(JSONObject().put("name", it.name).put("providerId", it.providerId)) }
    return JSONObject().put("version", 1).put("accounts", arr).put("notebook", notebook).toString(2)
}

private fun parseMetadata(raw: String): Pair<List<Pair<String, HubProvider>>, String>? = runCatching {
    val o = JSONObject(raw)
    val arr = o.getJSONArray("accounts")
    val list = List(arr.length()) { i ->
        val a = arr.getJSONObject(i)
        a.optString("name") to ALL_HUB_PROVIDERS.first { it.id == a.getString("providerId") }
    }
    list to o.optString("notebook")
}.getOrNull()

private fun saveDavSettings(context: Context, url: String, user: String, pass: String) {
    context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE).edit()
        .putString("dav_url", url.trim()).putString("dav_user", user.trim()).apply()
    HubSecretStore.save(context, pass)
}

/** WebDAV PUT (body != null) or GET. Returns status text or downloaded body. */
private fun webDavTransfer(url: String, user: String, pass: String, body: String?): String {
    if (!url.startsWith("https://")) return "Use an https:// WebDAV URL."
    return runCatching {
        val conn = URL(url.trim()).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000; conn.readTimeout = 15000
        if (user.isNotBlank()) {
            val auth = Base64.encodeToString("$user:$pass".toByteArray(), Base64.NO_WRAP)
            conn.setRequestProperty("Authorization", "Basic $auth")
        }
        if (body != null) {
            conn.requestMethod = "PUT"; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = conn.responseCode
        if (code !in 200..299) "WebDAV failed: HTTP $code"
        else if (body != null) "Uploaded account list and notebook."
        else conn.inputStream.bufferedReader().use { it.readText() }
    }.getOrElse { "WebDAV failed: ${it.message}" }
}

/** WebDAV password encrypted with an Android Keystore AES-GCM key; never plaintext at rest. */
private object HubSecretStore {
    private const val ALIAS = "accounts_hub_dav"
    private fun key(): javax.crypto.SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return gen.generateKey()
    }
    fun save(context: Context, secret: String) {
        val prefs = context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE).edit()
        if (secret.isEmpty()) { prefs.remove("dav_pass_enc").apply(); return }
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val enc = cipher.doFinal(secret.toByteArray())
            val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(enc, Base64.NO_WRAP)
            prefs.putString("dav_pass_enc", packed).apply()
        }
    }
    fun load(context: Context): String {
        val packed = context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE)
            .getString("dav_pass_enc", null) ?: return ""
        return runCatching {
            val (iv, enc) = packed.split(":", limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP)))
        }.getOrDefault("")
    }
}

// Pasted cookie import lives in HubAdvanced.importPastedCookies: it parses
// Cookie-header, Set-Cookie (attributes honoured) and Netscape formats and
// reports imported/skipped counts instead of failing silently.
