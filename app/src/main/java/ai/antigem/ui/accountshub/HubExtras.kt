package ai.antigem.ui.accountshub

import android.content.Context
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Extra (non-AI) providers for Accounts Hub: WhatsApp Web and Telegram Web.
 *
 * INTEGRATION HOOK (required, in AccountsHubScreen.kt — not done here):
 *  1. `HubAccount.provider` looks up [HUB_PROVIDERS] only and will throw for
 *     these ids. Change it to look up [ALL_HUB_PROVIDERS].
 *  2. `AccountsHubStore.load` filters saved accounts to [HUB_PROVIDERS], so
 *     extra-provider accounts would vanish on reload. Change that filter to
 *     [ALL_HUB_PROVIDERS] too.
 *  3. Iterate [ALL_HUB_PROVIDERS] where the screen lists providers.
 * Until then use [providerOrNull] for safe lookups from new code.
 */
val EXTRA_PROVIDERS = listOf(
    HubProvider("whatsapp", "WhatsApp Web", "https://web.whatsapp.com/"),
    HubProvider("telegram", "Telegram Web", "https://web.telegram.org/")
)

/** Every provider the hub can show: built-in AI providers + extras. */
val ALL_HUB_PROVIDERS: List<HubProvider> = HUB_PROVIDERS + EXTRA_PROVIDERS

fun hubProviderOrNull(providerId: String): HubProvider? =
    ALL_HUB_PROVIDERS.firstOrNull { it.id == providerId }

/** Safe provider lookup that also resolves extra providers. */
val HubAccount.providerOrNull: HubProvider?
    get() = hubProviderOrNull(providerId)

/**
 * Desktop Mode: a standard browser feature — asks the site for its desktop
 * layout by using a desktop user-agent and a wide viewport. WhatsApp Web in
 * particular refuses mobile user-agents, so it needs this to load at all.
 * It changes layout only; it does not spoof location, identity or limits.
 * The choice is remembered per account.
 */
object HubDesktopMode {
    private const val PREFS = "accounts_hub"

    // Generic desktop Chrome user-agent (layout request, not an identity).
    const val DESKTOP_UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    /** WhatsApp Web only serves its app to desktop user-agents. */
    fun defaultFor(providerId: String): Boolean = providerId == "whatsapp"

    fun load(context: Context, account: HubAccount): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("desktop_${account.id}", defaultFor(account.providerId))

    fun save(context: Context, account: HubAccount, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean("desktop_${account.id}", enabled).apply()
    }

    /** Call before loadUrl (or reload after toggling). */
    fun applyTo(webView: WebView, enabled: Boolean) {
        val settings = webView.settings
        settings.userAgentString =
            if (enabled) DESKTOP_UA
            else WebSettings.getDefaultUserAgent(webView.context)
        settings.useWideViewPort = enabled
        settings.loadWithOverviewMode = enabled
        settings.setSupportZoom(true)
        settings.builtInZoomControls = enabled
        settings.displayZoomControls = false
    }
}

/** Desktop Mode switch row (48dp touch target). Persists per account. */
@Composable
fun DesktopModeToggle(
    account: HubAccount,
    modifier: Modifier = Modifier,
    onChanged: (Boolean) -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var enabled by remember(account.id) {
        mutableStateOf(HubDesktopMode.load(context, account))
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Desktop Mode", Modifier.weight(1f))
        Switch(
            checked = enabled,
            onCheckedChange = { on ->
                enabled = on
                HubDesktopMode.save(context, account, on)
                onChanged(on)
            }
        )
    }
}

/**
 * "Add account" rows for the extra providers. The caller creates the account
 * the same way as for built-in providers (AccountsHubStore.newAccount).
 * Honest note shown to the user: sign-in happens on the provider's own page
 * (WhatsApp asks you to scan a QR code with your phone; Telegram asks for
 * your number/code there). IDM never sees the code or password.
 */
@Composable
fun ExtraProvidersSection(
    modifier: Modifier = Modifier,
    onAdd: (HubProvider) -> Unit
) {
    androidx.compose.foundation.layout.Column(modifier.fillMaxWidth()) {
        Text(
            "Messaging (sign in on the provider's own page; " +
                "WhatsApp shows a QR code to scan with your phone)",
            modifier = Modifier.padding(vertical = 4.dp)
        )
        EXTRA_PROVIDERS.forEach { provider ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(provider.name, Modifier.weight(1f))
                Button(onClick = { onAdd(provider) }) {
                    Text("Add ${provider.name} account")
                }
            }
        }
    }
}
