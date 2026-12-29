/*
 * Accounts Hub — BYOK API chat studio.
 *
 * This file is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License v3.0 as published by
 * the Free Software Foundation. See the LICENSE file in the project root.
 */
package ai.antigem.ui.accountshub

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/**
 * BYOK chat studio: chat with an OpenAI-compatible endpoint using the user's
 * own API key. The key is stored encrypted with an Android Keystore key
 * (own alias, same pattern as the WebDAV secret in AccountsHubScreen), is
 * sent only to the endpoint the user chose, and is never logged or included
 * in error messages. No telemetry: the only network call is the chat request
 * itself, straight from this phone to that endpoint.
 *
 * Chats are saved on this phone only (plain text in app-private storage,
 * never synced) so a thread can be continued later; deleting a thread
 * removes it. Replies are non-streaming: the full answer appears when the
 * endpoint responds.
 */

data class HubApiEndpoint(
    val id: String,
    val name: String,
    val baseUrl: String,
    val defaultModel: String,
    val needsKey: Boolean,
    val note: String
)

val HUB_API_ENDPOINTS = listOf(
    HubApiEndpoint(
        "openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", true,
        "Key from platform.openai.com. Model names change; edit if needed."
    ),
    HubApiEndpoint(
        "openrouter", "OpenRouter", "https://openrouter.ai/api/v1",
        "openai/gpt-4o-mini", true,
        "One key for many models; use the exact model id from openrouter.ai/models."
    ),
    HubApiEndpoint(
        "groq", "Groq", "https://api.groq.com/openai/v1",
        "llama-3.3-70b-versatile", true,
        "Fast open models; check current model ids at console.groq.com."
    ),
    HubApiEndpoint(
        "deepseek", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", true,
        "Key from platform.deepseek.com."
    ),
    HubApiEndpoint(
        "gemini", "Gemini (OpenAI-compatible)",
        "https://generativelanguage.googleapis.com/v1beta/openai",
        "gemini-2.5-flash", true,
        "Google AI Studio key, used through Gemini's OpenAI-compatible endpoint."
    ),
    HubApiEndpoint(
        "ollama", "Ollama (local)", "http://127.0.0.1:11434/v1", "llama3.1", false,
        "No key. 127.0.0.1 is this phone; for a PC on your Wi-Fi use its LAN " +
            "address (e.g. http://192.168.1.10:11434/v1) and start Ollama so it " +
            "listens on the network. Plain http may be blocked by Android's " +
            "cleartext policy depending on app settings."
    )
)

data class HubApiMessage(val role: String, val content: String)

data class HubApiThread(
    val id: String,
    val title: String,
    val endpointId: String,
    val model: String,
    val updatedAt: Long,
    val messages: List<HubApiMessage>
)

private const val STUDIO_PREFS = "accounts_hub_api_studio"

/** API keys, Keystore-encrypted at rest, one entry per endpoint. Never logged. */
internal object HubApiKeyStore {
    private const val ALIAS = "accounts_hub_api_studio"

    private fun key(): javax.crypto.SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        )
        return gen.generateKey()
    }

    fun save(context: Context, endpointId: String, secret: String) {
        val prefs = context.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE).edit()
        if (secret.isEmpty()) {
            prefs.remove("key_$endpointId").apply(); return
        }
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val enc = cipher.doFinal(secret.toByteArray())
            val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(enc, Base64.NO_WRAP)
            prefs.putString("key_$endpointId", packed).apply()
        }
    }

    fun load(context: Context, endpointId: String): String {
        val packed = context.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE)
            .getString("key_$endpointId", null) ?: return ""
        return runCatching {
            val (iv, enc) = packed.split(":", limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, key(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP)))
        }.getOrDefault("")
    }

    fun has(context: Context, endpointId: String): Boolean =
        context.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE)
            .contains("key_$endpointId")

    fun clear(context: Context, endpointId: String) = save(context, endpointId, "")
}

/** Thread list persistence (this phone only; never synced, no keys inside). */
private object HubApiThreadStore {
    fun load(context: Context): List<HubApiThread> {
        val raw = context.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE)
            .getString("threads_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val msgs = o.optJSONArray("messages") ?: JSONArray()
                HubApiThread(
                    id = o.getString("id"),
                    title = o.optString("title"),
                    endpointId = o.optString("endpointId"),
                    model = o.optString("model"),
                    updatedAt = o.optLong("updatedAt"),
                    messages = List(msgs.length()) { j ->
                        val m = msgs.getJSONObject(j)
                        HubApiMessage(m.optString("role"), m.optString("content"))
                    }
                )
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, threads: List<HubApiThread>) {
        val arr = JSONArray()
        threads.forEach { t ->
            val msgs = JSONArray()
            t.messages.forEach { m ->
                msgs.put(JSONObject().put("role", m.role).put("content", m.content))
            }
            arr.put(
                JSONObject().put("id", t.id).put("title", t.title)
                    .put("endpointId", t.endpointId).put("model", t.model)
                    .put("updatedAt", t.updatedAt).put("messages", msgs)
            )
        }
        context.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE)
            .edit().putString("threads_json", arr.toString()).apply()
    }
}

@Composable
fun HubApiStudioScreen(
    onClose: () -> Unit,
    onSaveToNotebook: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val appContext = remember { context.applicationContext }
    var threads by remember { mutableStateOf(HubApiThreadStore.load(appContext)) }
    var openId by remember { mutableStateOf<String?>(null) }
    var endpointId by remember {
        mutableStateOf(
            appContext.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE)
                .getString("last_endpoint", HUB_API_ENDPOINTS[0].id)
                ?: HUB_API_ENDPOINTS[0].id
        )
    }
    val endpoint = HUB_API_ENDPOINTS.firstOrNull { it.id == endpointId }
        ?: HUB_API_ENDPOINTS[0]
    var baseUrl by remember(endpoint.id) {
        mutableStateOf(
            appContext.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE)
                .getString("url_${endpoint.id}", endpoint.baseUrl) ?: endpoint.baseUrl
        )
    }
    var model by remember(endpoint.id) {
        mutableStateOf(
            appContext.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE)
                .getString("model_${endpoint.id}", endpoint.defaultModel)
                ?: endpoint.defaultModel
        )
    }
    var keyInput by remember(endpoint.id) { mutableStateOf("") }
    var hasSavedKey by remember(endpoint.id) {
        mutableStateOf(HubApiKeyStore.has(appContext, endpoint.id))
    }
    var systemPrompt by remember {
        mutableStateOf(
            appContext.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE)
                .getString("system_prompt", "") ?: ""
        )
    }
    var status by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<HubApiThread?>(null) }

    fun persistSettings() {
        appContext.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE).edit()
            .putString("last_endpoint", endpoint.id)
            .putString("url_${endpoint.id}", baseUrl.trim())
            .putString("model_${endpoint.id}", model.trim())
            .putString("system_prompt", systemPrompt)
            .apply()
    }

    val open = threads.firstOrNull { it.id == openId }
    if (open != null) {
        HubApiChatView(
            thread = open,
            endpoint = HUB_API_ENDPOINTS.firstOrNull { it.id == open.endpointId } ?: endpoint,
            baseUrl = if (open.endpointId == endpoint.id) baseUrl
            else appContext.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE)
                .getString("url_${open.endpointId}", null)
                ?: (HUB_API_ENDPOINTS.firstOrNull { it.id == open.endpointId }?.baseUrl ?: baseUrl),
            systemPrompt = systemPrompt,
            typedKey = if (open.endpointId == endpoint.id) keyInput else "",
            onThreadChanged = { updated ->
                threads = (threads.filter { it.id != updated.id } + updated)
                    .sortedByDescending { it.updatedAt }
                HubApiThreadStore.save(appContext, threads)
            },
            onSaveToNotebook = onSaveToNotebook,
            onBack = { openId = null }
        )
        return
    }

    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("Back") }
            Text("API Studio (your own key)", fontWeight = FontWeight.Bold)
        }
        Text(
            "Chat through an OpenAI-compatible endpoint with your own API key. " +
                "Your key stays encrypted on this phone and is sent only to the " +
                "endpoint below. Chats are saved on this phone only."
        )
        Spacer(Modifier.height(12.dp))

        Text("Endpoint", fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            HUB_API_ENDPOINTS.forEach { e ->
                if (e.id == endpoint.id) {
                    Button(onClick = {}) { Text(e.name) }
                } else {
                    TextButton(onClick = { endpointId = e.id; status = "" }) {
                        Text(e.name)
                    }
                }
            }
        }
        Text(endpoint.note)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = baseUrl, onValueChange = { baseUrl = it },
            label = { Text("Base URL") }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = model, onValueChange = { model = it },
            label = { Text("Model id") }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = keyInput, onValueChange = { keyInput = it },
            label = {
                Text(
                    when {
                        hasSavedKey -> "API key (saved, encrypted — type to replace)"
                        endpoint.needsKey -> "API key"
                        else -> "API key (optional for local)"
                    }
                )
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Row {
            Button(
                enabled = keyInput.isNotBlank(),
                onClick = {
                    HubApiKeyStore.save(appContext, endpoint.id, keyInput.trim())
                    hasSavedKey = HubApiKeyStore.has(appContext, endpoint.id)
                    keyInput = ""
                    persistSettings()
                    status = if (hasSavedKey) "Key saved encrypted on this phone."
                    else "Key could not be saved."
                }
            ) { Text("Save key") }
            if (hasSavedKey) TextButton(onClick = {
                HubApiKeyStore.clear(appContext, endpoint.id)
                hasSavedKey = false
                status = "Saved key removed."
            }) { Text("Remove saved key") }
        }
        OutlinedTextField(
            value = systemPrompt, onValueChange = { systemPrompt = it },
            label = { Text("System prompt (optional, sent with every chat)") },
            modifier = Modifier.fillMaxWidth()
        )
        if (status.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(status)
        }

        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Chats", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Button(onClick = {
                persistSettings()
                val thread = HubApiThread(
                    id = UUID.randomUUID().toString(),
                    title = "New chat",
                    endpointId = endpoint.id,
                    model = model.trim().ifBlank { endpoint.defaultModel },
                    updatedAt = System.currentTimeMillis(),
                    messages = emptyList()
                )
                threads = listOf(thread) + threads
                HubApiThreadStore.save(appContext, threads)
                openId = thread.id
            }) { Text("New chat") }
        }
        if (threads.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("No chats yet. Pick an endpoint, save your key, then start a new chat.")
        }
        threads.forEach { thread ->
            val epName = HUB_API_ENDPOINTS.firstOrNull { it.id == thread.endpointId }?.name
                ?: thread.endpointId
            Card(
                Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .clickable { openId = thread.id }
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(thread.title.ifBlank { "Chat" }, fontWeight = FontWeight.SemiBold)
                        Text("$epName · ${thread.model} · ${thread.messages.size} messages")
                    }
                    TextButton(onClick = { openId = thread.id }) { Text("Continue") }
                    TextButton(onClick = { deleteTarget = thread }) { Text("Delete") }
                }
            }
        }
    }

    deleteTarget?.let { thread ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete this chat?") },
            text = { Text("\"${thread.title}\" will be removed from this phone.") },
            confirmButton = {
                Button(onClick = {
                    threads = threads.filter { it.id != thread.id }
                    HubApiThreadStore.save(appContext, threads)
                    deleteTarget = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun HubApiChatView(
    thread: HubApiThread,
    endpoint: HubApiEndpoint,
    baseUrl: String,
    systemPrompt: String,
    typedKey: String,
    onThreadChanged: (HubApiThread) -> Unit,
    onSaveToNotebook: ((String) -> Unit)?,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val appContext = remember { context.applicationContext }
    var input by remember(thread.id) { mutableStateOf("") }
    var sending by remember(thread.id) { mutableStateOf(false) }
    var error by remember(thread.id) { mutableStateOf("") }
    var canRetry by remember(thread.id) { mutableStateOf(false) }
    var savedNote by remember(thread.id) { mutableStateOf("") }

    fun requestReply(current: HubApiThread) {
        val key = typedKey.trim().ifBlank { HubApiKeyStore.load(appContext, endpoint.id) }
        if (endpoint.needsKey && key.isBlank()) {
            error = "No API key for ${endpoint.name}. Go back and save your key first."
            canRetry = false
            return
        }
        val urlError = validateHubApiUrl(baseUrl)
        if (urlError != null) {
            error = urlError
            canRetry = false
            return
        }
        sending = true
        error = ""
        canRetry = false
        val history = current.messages.takeLast(40)
        Thread {
            val result = runCatching {
                hubApiChatCompletion(baseUrl, key, current.model, systemPrompt, history)
            }
            Handler(Looper.getMainLooper()).post {
                sending = false
                result.onSuccess { reply ->
                    onThreadChanged(
                        current.copy(
                            updatedAt = System.currentTimeMillis(),
                            messages = current.messages + HubApiMessage("assistant", reply)
                        )
                    )
                }.onFailure { e ->
                    // Error text never contains the key (stripped in the call).
                    error = e.message ?: "Request failed."
                    canRetry = true
                }
            }
        }.start()
    }

    BackHandler { onBack() }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Chats") }
            Column(Modifier.weight(1f)) {
                Text(thread.title.ifBlank { "Chat" }, fontWeight = FontWeight.Bold)
                Text("${endpoint.name} · ${thread.model}")
            }
        }
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier.fillMaxWidth().weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            if (thread.messages.isEmpty()) {
                Text(
                    "No messages yet. Write below and press Send. " +
                        "The full reply appears when ${endpoint.name} responds."
                )
            }
            thread.messages.forEach { message ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            if (message.role == "user") "You" else endpoint.name,
                            fontWeight = FontWeight.SemiBold
                        )
                        SelectionContainer { Text(message.content) }
                        if (message.role == "assistant") {
                            Row {
                                TextButton(onClick = {
                                    val cm = context.getSystemService(
                                        Context.CLIPBOARD_SERVICE
                                    ) as ClipboardManager
                                    cm.setPrimaryClip(
                                        ClipData.newPlainText("reply", message.content)
                                    )
                                    savedNote = "Reply copied."
                                }) { Text("Copy") }
                                if (onSaveToNotebook != null) {
                                    TextButton(onClick = {
                                        onSaveToNotebook(
                                            "${endpoint.name} (${thread.model}):\n" +
                                                message.content
                                        )
                                        savedNote = "Saved to notebook."
                                    }) { Text("Save to notebook") }
                                }
                            }
                        }
                    }
                }
            }
            if (sending) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text("  Waiting for ${endpoint.name}…")
                }
            }
        }
        if (savedNote.isNotBlank()) Text(savedNote)
        if (error.isNotBlank()) {
            Text(error)
            if (canRetry) {
                TextButton(
                    enabled = !sending,
                    onClick = { requestReply(thread) }
                ) { Text("Retry sending") }
            }
        }
        OutlinedTextField(
            value = input, onValueChange = { input = it },
            label = { Text("Message") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Button(
            enabled = !sending && input.isNotBlank(),
            onClick = {
                val text = input.trim()
                input = ""
                savedNote = ""
                val updated = thread.copy(
                    title = if (thread.messages.isEmpty())
                        text.replace("\n", " ").take(48) else thread.title,
                    updatedAt = System.currentTimeMillis(),
                    messages = thread.messages + HubApiMessage("user", text)
                )
                onThreadChanged(updated)
                requestReply(updated)
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (sending) "Sending…" else "Send") }
    }
}

private fun validateHubApiUrl(raw: String): String? {
    val url = raw.trim()
    if (url.isBlank()) return "Base URL is empty. Go back and set the endpoint URL."
    if (url.startsWith("https://")) return null
    if (url.startsWith("http://")) {
        val host = runCatching { URL(url).host }.getOrDefault("")
        val local = host == "localhost" || host == "127.0.0.1" ||
            host.startsWith("192.168.") || host.startsWith("10.") ||
            Regex("^172\\.(1[6-9]|2[0-9]|3[01])\\.").containsMatchIn(host)
        return if (local) null
        else "Plain http is only allowed for a local address (Ollama). " +
            "Use https so your key is not sent in clear text."
    }
    return "Base URL must start with https:// (or http:// for a local Ollama)."
}

/**
 * One non-streaming POST to {base}/chat/completions. Throws with a readable
 * message on failure; the key is stripped from any provider error text.
 */
internal fun hubApiChatCompletion(
    baseUrl: String,
    key: String,
    model: String,
    systemPrompt: String,
    history: List<HubApiMessage>
): String {
    val base = baseUrl.trim().trimEnd('/')
    val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    val messages = JSONArray()
    if (systemPrompt.isNotBlank()) {
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
    }
    history.forEach { m ->
        messages.put(JSONObject().put("role", m.role).put("content", m.content))
    }
    val body = JSONObject()
        .put("model", model)
        .put("messages", messages)
        .toString()

    val conn = URL(url).openConnection() as HttpURLConnection
    try {
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 20000
        conn.readTimeout = 120000
        conn.setRequestProperty("Content-Type", "application/json")
        if (key.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $key")
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            val detail = runCatching {
                JSONObject(text).optJSONObject("error")?.optString("message")
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: text.take(300)
            val safe = if (key.isBlank()) detail else detail.replace(key, "[key hidden]")
            throw IllegalStateException(
                "Endpoint returned HTTP $code. $safe " +
                    "Check the model id, key and account balance, then retry."
            )
        }
        val choice = JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
            ?: throw IllegalStateException("Endpoint reply had no choices. Try another model.")
        val content = choice.optJSONObject("message")?.opt("content")
        val reply = when (content) {
            is String -> content
            is JSONArray -> buildString {
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i)
                    if (part != null) append(part.optString("text"))
                }
            }
            else -> ""
        }
        if (reply.isBlank()) {
            throw IllegalStateException(
                "Endpoint returned an empty reply. Try again or another model."
            )
        }
        return reply
    } finally {
        conn.disconnect()
    }
}


/** One prompt to a BYOK endpoint for Agent Compare. Blocking; call off main thread. */
internal fun hubByokCompareAnswer(context: Context, endpoint: HubApiEndpoint, prompt: String): String {
    val prefs = context.getSharedPreferences(STUDIO_PREFS, Context.MODE_PRIVATE)
    val baseUrl = prefs.getString("url_${endpoint.id}", endpoint.baseUrl) ?: endpoint.baseUrl
    validateHubApiUrl(baseUrl)?.let { throw IllegalStateException(it) }
    val model = prefs.getString("model_${endpoint.id}", endpoint.defaultModel) ?: endpoint.defaultModel
    val key = HubApiKeyStore.load(context, endpoint.id)
    if (endpoint.needsKey && key.isBlank())
        throw IllegalStateException("No API key saved for ${endpoint.name}. Add it in API Studio first.")
    return hubApiChatCompletion(baseUrl, key, model,
        prefs.getString("system_prompt", "") ?: "",
        listOf(HubApiMessage("user", prompt)))
}
