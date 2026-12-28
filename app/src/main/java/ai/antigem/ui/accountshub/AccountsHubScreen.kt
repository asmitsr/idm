package ai.antigem.ui.accountshub

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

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
 * on the provider's own page inside the WebView. No proxy, timezone or
 * identity spoofing, and no claim of bypassing any provider limit.
 */

data class HubProvider(val id: String, val name: String, val url: String)

val HUB_PROVIDERS = listOf(
    HubProvider("muse", "Muse", "https://muse.ai/"),
    HubProvider("chatgpt", "ChatGPT", "https://chatgpt.com/"),
    HubProvider("claude", "Claude", "https://claude.ai/"),
    HubProvider("gemini", "Gemini", "https://gemini.google.com/"),
    HubProvider("deepseek", "DeepSeek", "https://chat.deepseek.com/"),
    HubProvider("grok", "Grok", "https://grok.com/")
)

data class HubAccount(
    val id: String,
    val providerId: String,
    val name: String,
    val profileName: String
) {
    val provider: HubProvider get() = HUB_PROVIDERS.first { it.id == providerId }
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
            }.filter { a -> HUB_PROVIDERS.any { it.id == a.providerId } }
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

    /** Removes the account's isolated WebView profile (cookies/storage) too. */
    fun deleteProfile(account: HubAccount) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching { ProfileStore.getInstance().deleteProfile(account.profileName) }
        }
    }
}

@Composable
fun AccountsHubScreen(cardBg: Color, cardBorder: Color) {
    val context = LocalContext.current
    var accounts by remember { mutableStateOf(AccountsHubStore.load(context)) }
    var openAccount by remember { mutableStateOf<HubAccount?>(null) }
    var adding by remember { mutableStateOf<HubProvider?>(null) }
    val isolated = remember {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    }

    val current = openAccount
    if (current != null) {
        AccountWebView(account = current, onClose = { openAccount = null })
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        Text("Accounts Hub", fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            if (isolated)
                "Each account keeps its own signed-in session, separate from the others. " +
                    "You sign in on the provider's own page; IDM never sees or stores your password."
            else
                "This phone's WebView does not support isolated sessions, so accounts would " +
                    "share one sign-in. Update Android System WebView to use separate accounts."
        )
        Spacer(Modifier.height(16.dp))

        HUB_PROVIDERS.forEach { provider ->
            Text(provider.name, fontWeight = FontWeight.SemiBold)
            accounts.filter { it.providerId == provider.id }.forEach { account ->
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        .clickable { openAccount = account }
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            account.name.ifBlank { provider.name },
                            Modifier.weight(1f)
                        )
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
            TextButton(onClick = { adding = provider }) {
                Icon(Icons.Outlined.Add, contentDescription = null)
                Text("Add ${provider.name} account")
            }
            Spacer(Modifier.height(12.dp))
        }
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AccountWebView(account: HubAccount, onClose: () -> Unit) {
    var webView by remember { mutableStateOf<WebView?>(null) }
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
                fontWeight = FontWeight.SemiBold
            )
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    // Bind the isolated profile before any content loads.
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                        ProfileStore.getInstance().getOrCreateProfile(account.profileName)
                        WebViewCompat.setProfile(this, account.profileName)
                    }
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = WebViewClient()
                    webChromeClient = WebChromeClient()
                    webView = this
                    loadUrl(account.provider.url)
                }
            },
            onRelease = { view ->
                view.stopLoading()
                view.destroy()
            }
        )
    }
}
