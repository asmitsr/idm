package ai.antigem.ui.accountshub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

/**
 * Custom isolated sites (new).
 *
 * A custom site is a user-added https site opened in its own isolated
 * WebView profile, the same isolation the built-in providers get. Sites
 * are stored separately from [AccountsHubStore] on purpose: built-in
 * account loading filters to [ALL_HUB_PROVIDERS], so a custom id placed
 * there would vanish on reload (or crash a strict provider lookup).
 * Integration registers these as dynamic providers — see PORT-NOTE.md —
 * or opens them through the existing createHubWebView factory with
 * [HubCustomSite.profileName]. Either way the session stays isolated and
 * no password is ever asked for or stored here.
 */
data class HubCustomSite(
    val id: String,
    val name: String,
    val url: String,
    val profileName: String
) {
    fun toProvider(): HubProvider = HubProvider(id, name, url)
}

object HubCustomSiteStore {
    private const val PREFS = "accounts_hub"
    private const val KEY = "custom_sites_json"

    fun load(context: Context): List<HubCustomSite> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                HubCustomSite(
                    id = o.getString("id"),
                    name = o.optString("name"),
                    url = o.getString("url"),
                    profileName = o.getString("profileName")
                )
            }.filter { hubCustomSiteUrlError(it.url) == null }
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, sites: List<HubCustomSite>) {
        val arr = JSONArray()
        sites.forEach { s ->
            arr.put(
                JSONObject().put("id", s.id).put("name", s.name)
                    .put("url", s.url).put("profileName", s.profileName)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    /** Returns the new site, or null with [error] set via the pair. */
    fun add(
        context: Context,
        name: String,
        url: String
    ): Pair<HubCustomSite?, String> {
        val cleanUrl = url.trim()
        hubCustomSiteUrlError(cleanUrl)?.let { return null to it }
        val host = runCatching { URI(cleanUrl).host }.getOrNull() ?: cleanUrl
        val site = HubCustomSite(
            id = "custom-" + UUID.randomUUID().toString(),
            name = name.trim().ifBlank { host },
            url = cleanUrl,
            profileName = "hub-custom-" + UUID.randomUUID().toString()
        )
        save(context, load(context) + site)
        return site to "Added ${site.name}. Open it from More > Custom sites."
    }

    fun remove(context: Context, site: HubCustomSite) {
        save(context, load(context).filter { it.id != site.id })
        // Profile deletion reuses the same path as account removal.
        AccountsHubStore.deleteProfile(
            HubAccount(site.id, site.id, site.name, site.profileName)
        )
    }
}

/**
 * https-only, real host, no embedded credentials. Returns a plain error
 * message, or null when the URL is acceptable. Pure function, unit-testable.
 */
fun hubCustomSiteUrlError(url: String): String? {
    if (url.isBlank()) return "Enter a site URL."
    val uri = runCatching { URI(url) }.getOrNull()
        ?: return "That URL could not be read."
    if (!uri.scheme.equals("https", ignoreCase = true)) {
        return "Use an https:// URL so the sign-in stays encrypted."
    }
    if (uri.host.isNullOrBlank()) return "That URL has no site name (host)."
    if (uri.userInfo != null) {
        return "Remove the username/password from the URL; sign in on the site itself."
    }
    return null
}

/**
 * Dynamic providers for custom sites. Integration hook (PORT-NOTE.md):
 * make hubProviderOrNull fall back to [providerOrNull] after registering
 * the loaded sites once, so existing screens resolve custom ids safely
 * instead of throwing on a strict lookup.
 */
object HubCustomProviders {
    @Volatile
    private var sites: List<HubCustomSite> = emptyList()

    fun register(loaded: List<HubCustomSite>) {
        sites = loaded
    }

    fun all(): List<HubProvider> = sites.map { it.toProvider() }

    fun providerOrNull(providerId: String): HubProvider? =
        sites.firstOrNull { it.id == providerId }?.toProvider()
}

object HubCustomSiteRegistry {
    private val sites = mutableMapOf<String, HubCustomSite>()
    fun register(site: HubCustomSite) { sites[site.id] = site }
    fun provider(id: String): HubProvider = sites[id]?.toProvider() ?: HubProvider(id, id, "")
}
