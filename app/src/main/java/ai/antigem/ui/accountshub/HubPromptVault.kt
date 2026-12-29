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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/**
 * Prompt & Skill Vault section (new, separate section in existing hub).
 *
 * Original prompt packs ship as assets/hub/prompt-vault-data.json
 * (categories: Cartoon, Reels, AI Skills, Bangla, Study). Nothing here is
 * fetched from a server and no third-party pack is bundled, so the vault
 * works fully offline. If the asset is missing the screen says so and the
 * user's own saved prompts still work.
 *
 * Actions per prompt: Copy (clipboard), Broadcast (hands the text to the
 * existing broadcast/compare flow through [onBroadcast]; the caller sets
 * the hub prompt and opens account selection), Save (favourite on this
 * phone, and optionally into the existing notebook through
 * [onSaveToNotebook]). Prompts are plain text; sending stays the user's
 * tap, exactly like the existing broadcast fill.
 */
data class HubVaultPrompt(
    val id: String,
    val packId: String,
    val category: String,
    val title: String,
    val tags: List<String>,
    val body: String
)

data class HubVaultPack(
    val id: String,
    val category: String,
    val titleEn: String,
    val titleBn: String,
    val description: String,
    val prompts: List<HubVaultPrompt>
)

val HUB_VAULT_CATEGORIES = listOf("Cartoon", "Reels", "AI Skills", "Bangla", "Study")

object HubPromptVaultStore {
    private const val PREFS = "accounts_hub"
    private const val KEY_SAVED = "vault_saved_ids"
    private const val KEY_OWN = "vault_own_prompts"

    /** Bundled packs from assets; empty list if the asset is absent/broken. */
    fun loadPacks(context: Context): List<HubVaultPack> = runCatching {
        val raw = context.assets.open("hub/prompt-vault-data.json")
            .bufferedReader().use { it.readText() }
        parsePacks(raw)
    }.getOrDefault(emptyList())

    fun parsePacks(raw: String): List<HubVaultPack> {
        val packs = JSONObject(raw).optJSONArray("packs") ?: JSONArray()
        return List(packs.length()) { i ->
            val p = packs.getJSONObject(i)
            val packId = p.optString("id")
            val category = p.optString("category")
            val arr = p.optJSONArray("prompts") ?: JSONArray()
            HubVaultPack(
                id = packId,
                category = category,
                titleEn = p.optString("titleEn"),
                titleBn = p.optString("titleBn"),
                description = p.optString("description"),
                prompts = List(arr.length()) { j ->
                    val o = arr.getJSONObject(j)
                    val tags = o.optJSONArray("tags") ?: JSONArray()
                    HubVaultPrompt(
                        id = o.optString("id"),
                        packId = packId,
                        category = category,
                        title = o.optString("title"),
                        tags = List(tags.length()) { t -> tags.optString(t) },
                        body = o.optString("body")
                    )
                }
            )
        }
    }

    fun loadSavedIds(context: Context): Set<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SAVED, null) ?: return emptySet()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
        }.getOrDefault(emptySet())
    }

    fun saveSavedIds(context: Context, ids: Set<String>) {
        val arr = JSONArray()
        ids.sorted().forEach { arr.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SAVED, arr.toString()).apply()
    }

    /** Prompts the user wrote/saved themselves; stored on this phone only. */
    fun loadOwnPrompts(context: Context): List<HubVaultPrompt> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_OWN, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                HubVaultPrompt(
                    id = o.optString("id"),
                    packId = "own",
                    category = o.optString("category", "Study"),
                    title = o.optString("title"),
                    tags = listOf("mine"),
                    body = o.optString("body")
                )
            }.filter { it.body.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun saveOwnPrompts(context: Context, prompts: List<HubVaultPrompt>) {
        val arr = JSONArray()
        prompts.forEach { p ->
            arr.put(
                JSONObject().put("id", p.id).put("category", p.category)
                    .put("title", p.title).put("body", p.body)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_OWN, arr.toString()).apply()
    }
}

/** Category (null = all, "Saved" = favourites) + free-text search. */
fun filterVaultPrompts(
    prompts: List<HubVaultPrompt>,
    category: String?,
    savedIds: Set<String>,
    query: String
): List<HubVaultPrompt> = prompts.filter { p ->
    val inCategory = when (category) {
        null -> true
        "Saved" -> p.id in savedIds
        else -> p.category == category
    }
    val q = query.trim()
    inCategory && (q.isBlank() ||
        p.title.contains(q, ignoreCase = true) ||
        p.body.contains(q, ignoreCase = true) ||
        p.category.contains(q, ignoreCase = true) ||
        p.tags.any { it.contains(q, ignoreCase = true) })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HubPromptVaultSection(
    modifier: Modifier = Modifier,
    bengali: Boolean = false,
    onBroadcast: (String) -> Unit,
    onSaveToNotebook: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val packs = remember { HubPromptVaultStore.loadPacks(context) }
    var own by remember { mutableStateOf(HubPromptVaultStore.loadOwnPrompts(context)) }
    var savedIds by remember { mutableStateOf(HubPromptVaultStore.loadSavedIds(context)) }
    var category by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var newTitle by remember { mutableStateOf("") }
    var newBody by remember { mutableStateOf("") }

    val all = packs.flatMap { it.prompts } + own
    val shown = filterVaultPrompts(all, category, savedIds, query)

    Column(
        modifier.fillMaxWidth()
    ) {
        Text(
            if (bengali) "প্রম্পট ও স্কিল ভল্ট" else "Prompt & Skill Vault",
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (bengali) {
                "তৈরি প্রম্পট প্যাক — কপি করুন, সব অ্যাকাউন্টে পাঠান, বা সেভ করে রাখুন। অফলাইনেও কাজ করে।"
            } else {
                "Ready-made prompt packs. Copy, broadcast to your accounts, or save. Works offline."
            }
        )
        if (packs.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Bundled packs were not found (assets/hub/prompt-vault-data.json). " +
                    "Your own saved prompts below still work."
            )
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(if (bengali) "প্রম্পট খুঁজুন" else "Search prompts") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VaultChip("All (${all.size})", category == null) { category = null }
            HUB_VAULT_CATEGORIES.forEach { c ->
                val count = all.count { it.category == c }
                VaultChip("$c ($count)", category == c) { category = c }
            }
            VaultChip("Saved (${savedIds.size})", category == "Saved") {
                category = "Saved"
            }
        }
        if (status.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(status, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(8.dp))
        if (shown.isEmpty()) {
            Text(if (bengali) "কোনো প্রম্পট মিলল না।" else "No prompts match.")
        }
        shown.forEach { prompt ->
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(prompt.title, fontWeight = FontWeight.SemiBold)
                    Text(
                        prompt.category +
                            if (prompt.tags.isEmpty()) "" else
                                " · " + prompt.tags.joinToString(", "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(prompt.body, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Button(onClick = {
                            clipboard.setText(AnnotatedString(prompt.body))
                            status = "Copied: ${prompt.title}"
                        }) { Text("Copy") }
                        TextButton(onClick = { onBroadcast(prompt.body) }) {
                            Text("Broadcast")
                        }
                        TextButton(onClick = {
                            savedIds = if (prompt.id in savedIds) {
                                savedIds - prompt.id
                            } else {
                                savedIds + prompt.id
                            }
                            HubPromptVaultStore.saveSavedIds(context, savedIds)
                            status = if (prompt.id in savedIds) {
                                "Saved: ${prompt.title}"
                            } else {
                                "Removed from Saved: ${prompt.title}"
                            }
                        }) {
                            Text(if (prompt.id in savedIds) "Saved ✓" else "Save")
                        }
                        if (onSaveToNotebook != null) {
                            TextButton(onClick = {
                                onSaveToNotebook(prompt.title + "\n" + prompt.body)
                                status = "Added to notebook: ${prompt.title}"
                            }) { Text("Notebook") }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            if (bengali) "নিজের প্রম্পট যোগ করুন" else "Add your own prompt",
            fontWeight = FontWeight.SemiBold
        )
        OutlinedTextField(
            value = newTitle,
            onValueChange = { newTitle = it },
            label = { Text("Title") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = newBody,
            onValueChange = { newBody = it },
            label = { Text("Prompt text (use {placeholders} for fill-ins)") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Button(
            enabled = newBody.isNotBlank(),
            onClick = {
                val mine = HubVaultPrompt(
                    id = "own-" + System.currentTimeMillis(),
                    packId = "own",
                    category = category?.takeIf { it in HUB_VAULT_CATEGORIES }
                        ?: "Study",
                    title = newTitle.ifBlank { "My prompt" },
                    tags = listOf("mine"),
                    body = newBody.trim()
                )
                own = own + mine
                HubPromptVaultStore.saveOwnPrompts(context, own)
                newTitle = ""
                newBody = ""
                status = "Your prompt was saved on this phone."
            }
        ) { Text("Save my prompt") }
    }
}

@Composable
private fun VaultChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val background = if (selected) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.surfaceVariant
    val foreground = if (selected) MaterialTheme.colorScheme.onPrimary
    else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
            .background(background).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            label,
            color = foreground,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            style = MaterialTheme.typography.labelLarge
        )
    }
}
