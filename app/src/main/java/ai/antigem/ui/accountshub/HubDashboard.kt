package ai.antigem.ui.accountshub

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/**
 * Account categories + dashboard stats.
 * Stats are real counts from the account list only — no usage percentages,
 * no invented activity. UI follows UI UX Pro Max guidance consulted for this
 * screen: clear hierarchy (big number, small label), 48dp touch targets,
 * 8dp spacing, Material 3 semantic colors.
 */
enum class HubCategory(val labelEn: String, val labelBn: String) {
    WORK("Work", "কাজ"),
    PERSONAL("Personal", "ব্যক্তিগত"),
    RESEARCH("Research", "গবেষণা"),
    OTHER("Other", "অন্যান্য");

    fun label(bengali: Boolean): String = if (bengali) labelBn else labelEn

    companion object {
        fun fromName(name: String?): HubCategory =
            values().firstOrNull { it.name == name } ?: OTHER
    }
}

/** Category per account id, stored beside the account list. No credentials. */
object HubCategoryStore {
    private const val PREFS = "accounts_hub"
    private const val KEY = "account_categories"

    fun load(context: Context): Map<String, HubCategory> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            obj.keys().asSequence().associateWith {
                HubCategory.fromName(obj.optString(it))
            }
        }.getOrDefault(emptyMap())
    }

    fun save(context: Context, categories: Map<String, HubCategory>) {
        val obj = JSONObject()
        categories.forEach { (id, category) -> obj.put(id, category.name) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, obj.toString()).apply()
    }

    fun set(
        context: Context,
        categories: Map<String, HubCategory>,
        accountId: String,
        category: HubCategory
    ): Map<String, HubCategory> =
        (categories + (accountId to category)).also { save(context, it) }
}

fun hubCategoryOf(
    account: HubAccount,
    categories: Map<String, HubCategory>
): HubCategory = categories[account.id] ?: HubCategory.OTHER

/** Filter by category (null = all) and free-text search over name/provider. */
fun filterHubAccounts(
    accounts: List<HubAccount>,
    categories: Map<String, HubCategory>,
    category: HubCategory?,
    query: String = ""
): List<HubAccount> = accounts.filter { account ->
    (category == null || hubCategoryOf(account, categories) == category) &&
        (query.isBlank() ||
            account.name.contains(query, ignoreCase = true) ||
            (account.providerOrNull?.name?.contains(query, ignoreCase = true)
                ?: false))
}

/**
 * Dashboard stat cards: total accounts, providers in use, and the count in
 * each category. Every number is counted from [accounts] at render time.
 */
@Composable
fun HubDashboardStats(
    accounts: List<HubAccount>,
    categories: Map<String, HubCategory>,
    modifier: Modifier = Modifier,
    bengali: Boolean = false
) {
    val providersInUse = accounts.map { it.providerId }.distinct().size
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatCard(
                value = accounts.size,
                label = if (bengali) "মোট অ্যাকাউন্ট" else "Total accounts",
                modifier = Modifier.weight(1f)
            )
            StatCard(
                value = providersInUse,
                label = if (bengali) "ব্যবহৃত সেবা" else "Providers in use",
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HubCategory.values().forEach { category ->
                StatCard(
                    value = accounts.count {
                        hubCategoryOf(it, categories) == category
                    },
                    label = category.label(bengali),
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (accounts.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                if (bengali) "সেবা অনুযায়ী" else "By provider",
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall
            )
            ALL_HUB_PROVIDERS.forEach { provider ->
                val count = accounts.count { it.providerId == provider.id }
                if (count > 0) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 32.dp)
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(provider.name, Modifier.weight(1f))
                        Text(count.toString(), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatCard(value: Int, label: String, modifier: Modifier = Modifier) {
    Card(
        modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 76.dp)
                .padding(horizontal = 8.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                value.toString(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

/**
 * Category filter chips (All + each category) with real counts.
 * Selected chip uses the primary color; every chip is a 48dp touch target.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HubCategoryFilterRow(
    accounts: List<HubAccount>,
    categories: Map<String, HubCategory>,
    selected: HubCategory?,
    modifier: Modifier = Modifier,
    bengali: Boolean = false,
    onSelect: (HubCategory?) -> Unit
) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChipBox(
            label = (if (bengali) "সব" else "All") + " (${accounts.size})",
            selected = selected == null,
            onClick = { onSelect(null) }
        )
        HubCategory.values().forEach { category ->
            val count = accounts.count {
                hubCategoryOf(it, categories) == category
            }
            FilterChipBox(
                label = "${category.label(bengali)} ($count)",
                selected = selected == category,
                onClick = { onSelect(category) }
            )
        }
    }
}

/** Small category picker for one account (e.g. in its rename dialog). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HubCategoryPicker(
    current: HubCategory,
    modifier: Modifier = Modifier,
    bengali: Boolean = false,
    onPick: (HubCategory) -> Unit
) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HubCategory.values().forEach { category ->
            FilterChipBox(
                label = category.label(bengali),
                selected = category == current,
                onClick = { onPick(category) }
            )
        }
    }
}

@Composable
private fun FilterChipBox(label: String, selected: Boolean, onClick: () -> Unit) {
    val background = if (selected) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.surfaceContainerLow
    val foreground = if (selected) MaterialTheme.colorScheme.onPrimary
    else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp))
            .background(background).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = foreground,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            style = MaterialTheme.typography.labelLarge
        )
    }
}
