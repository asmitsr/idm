package ai.antigem.data.agent.gemini

import ai.antigem.data.agent.opencode.obj
import ai.antigem.data.agent.opencode.str
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.AgyBridgeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

val GeminiJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; isLenient = true; coerceInputValues = true }

/** Gemini CLI is turned off on the bridge (`--no-gemini`), or the bridge has no Gemini CLI support yet. */
class GeminiUnavailableException(message: String, val disabled: Boolean = false, val outdated: Boolean = false) : Exception(message)

/** `GET /api/gemini/status`: install, version, Node, key set?, model, the running process. */
@Serializable
data class GeminiStatus(
    val success: Boolean = false,
    val installed: Boolean = false,
    val version: String = "",
    val custom_bin: String = "",
    val node: String = "",
    val node_version: String = "",
    val min_node_version: String = "",
    val has_key: Boolean = false,
    val model: String = "",
    val approval: String = "ask",
    val running: Boolean = false,
    val running_chats: List<String> = emptyList(),
    val pending_requests: Int = 0,
    val logs: List<String> = emptyList(),
    val job: GeminiCliJob? = null
)

/** An install / update / remove of Gemini CLI running on the bridge (its log grows while it runs). */
@Serializable
data class GeminiCliJob(
    val kind: String = "",
    val running: Boolean = false,
    val exit_code: Int? = null,
    val log: String = ""
)

@Serializable
private data class GeminiJobResponse(val success: Boolean = false, val error: String? = null, val job: GeminiCliJob? = null)

@Serializable
private data class GeminiSimpleResponse(val success: Boolean = false, val error: String? = null)

/** `GET /api/gemini/config`: what the app set for Gemini CLI (the key itself never comes back). */
@Serializable
data class GeminiConfig(
    val has_key: Boolean = false,
    val model: String = "",
    val approval: String = "ask"
)

@Serializable
private data class GeminiConfigResponse(val success: Boolean = false, val error: String? = null, val config: GeminiConfig? = null)

/** One Gemini CLI chat as the bridge lists it. */
@Serializable
data class GeminiSession(
    val id: String = "",
    val title: String = "",
    val cwd: String = "",
    val model: String = "",
    val archived: Boolean = false,
    val created_at: Long = 0,
    val updated_at: Long = 0,
    val message_count: Int = 0
)

@Serializable
private data class GeminiSessionsResponse(val success: Boolean = false, val error: String? = null, val sessions: List<GeminiSession> = emptyList())

@Serializable
private data class GeminiSessionResponse(val success: Boolean = false, val error: String? = null, val session: GeminiSession? = null)

/** One saved message of a Gemini CLI chat (the bridge's transcript). */
@Serializable
data class GeminiMessage(
    val role: String = "",
    val content: String = "",
    val thought: String = "",
    val tools: List<String> = emptyList(),
    val created_at: Long = 0
)

@Serializable
private data class GeminiTranscriptResponse(val success: Boolean = false, val error: String? = null, val messages: List<GeminiMessage> = emptyList())

/** A tool-permission request waiting for the user's answer. */
data class GeminiPermission(val key: String, val sessionId: String, val params: JsonObject)

/**
 * Talks to the bridge's /api/gemini/ endpoints. The bridge owns the `gemini --acp` process, the
 * install, the API key (write-only from here) and the chat transcripts.
 */
class GeminiBridgeClient(private val bridge: AgyBridgeService = AgyBridgeService.instance) {

    private val jsonType = "application/json".toMediaType()

    private fun base() = AuthPreferences.currentBridgeHttpUrl.trimEnd('/')
    private fun url(path: String) = base() + "/api/gemini" + path

    /** A cold CLI start can take a while on a phone; a prompt turn can run for minutes. */
    private val client by lazy { bridge.client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build() }

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val isJson = text.trimStart().let { it.startsWith("{") || it.startsWith("[") }
            if (resp.code == 404 && !isJson) throw GeminiUnavailableException("This server has no Gemini CLI support yet. Update and restart the server.", outdated = true)
            if (resp.code == 503 && text.contains("\"disabled\":true")) {
                throw GeminiUnavailableException("The server was started with Gemini CLI turned off. Restart it to use it.", disabled = true)
            }
            if (!resp.isSuccessful && !isJson) error(text.trim().take(200).ifBlank { "HTTP ${resp.code}" })
            text
        }
    }

    private fun get(path: String) = Request.Builder().url(url(path)).get().build()

    private fun post(path: String, body: JsonElement = JsonObject(emptyMap())) =
        Request.Builder().url(url(path)).post(GeminiJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)).build()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    suspend fun status(): Result<GeminiStatus> = runCatching {
        GeminiJson.decodeFromString(GeminiStatus.serializer(), execute(get("/status")))
    }

    suspend fun cli(action: String): Result<GeminiCliJob?> = runCatching {
        val resp = GeminiJson.decodeFromString(GeminiJobResponse.serializer(), execute(post("/cli/$action")))
        if (!resp.success) error(resp.error ?: "Gemini CLI $action failed")
        resp.job
    }

    suspend fun cliJob(): Result<GeminiCliJob?> = runCatching {
        GeminiJson.decodeFromString(GeminiJobResponse.serializer(), execute(get("/cli/job"))).job
    }

    suspend fun config(): Result<GeminiConfig> = runCatching {
        val resp = GeminiJson.decodeFromString(GeminiConfigResponse.serializer(), execute(get("/config")))
        resp.config ?: error(resp.error ?: "no Gemini CLI config")
    }

    /** Saves config; [apiKey] is sent once and never read back (blank = keep, [clearKey] removes it). */
    suspend fun saveConfig(apiKey: String? = null, clearKey: Boolean = false, model: String? = null, approval: String? = null): Result<GeminiConfig> = runCatching {
        val body = buildJsonObject {
            if (!apiKey.isNullOrBlank()) put("api_key", apiKey.trim())
            if (clearKey) put("clear_key", true)
            if (model != null) put("model", model)
            if (approval != null) put("approval", approval)
        }
        val resp = GeminiJson.decodeFromString(GeminiConfigResponse.serializer(), execute(post("/config", body)))
        resp.config ?: error(resp.error ?: "could not save the Gemini CLI config")
    }

    suspend fun control(action: String): Result<Unit> = runCatching {
        val resp = GeminiJson.decodeFromString(GeminiSimpleResponse.serializer(), execute(post("/$action")))
        if (!resp.success) error(resp.error ?: "Gemini CLI $action failed")
    }

    suspend fun sessions(): Result<List<GeminiSession>> = runCatching {
        val resp = GeminiJson.decodeFromString(GeminiSessionsResponse.serializer(), execute(get("/sessions")))
        if (!resp.success) error(resp.error ?: "could not list Gemini CLI chats")
        resp.sessions
    }

    suspend fun createSession(cwd: String = ""): Result<GeminiSession> = runCatching {
        val resp = GeminiJson.decodeFromString(
            GeminiSessionResponse.serializer(),
            execute(post("/sessions", buildJsonObject { if (cwd.isNotBlank()) put("cwd", cwd) }))
        )
        resp.session ?: error(resp.error ?: "could not create a Gemini CLI chat")
    }

    suspend fun sessionAction(id: String, action: String, body: JsonElement = JsonObject(emptyMap())): Result<Unit> = runCatching {
        val resp = GeminiJson.decodeFromString(GeminiSimpleResponse.serializer(), execute(post("/sessions/${enc(id)}/$action", body)))
        if (!resp.success) error(resp.error ?: "Gemini CLI chat $action failed")
    }

    suspend fun transcript(id: String): Result<List<GeminiMessage>> = runCatching {
        val resp = GeminiJson.decodeFromString(GeminiTranscriptResponse.serializer(), execute(get("/transcript?session=${enc(id)}")))
        if (!resp.success) error(resp.error ?: "could not load the Gemini CLI chat")
        resp.messages
    }

    suspend fun cancel(id: String): Result<Unit> = runCatching {
        val resp = GeminiJson.decodeFromString(
            GeminiSimpleResponse.serializer(),
            execute(post("/cancel", buildJsonObject { put("session_id", id) }))
        )
        if (!resp.success) error(resp.error ?: "could not stop the Gemini CLI reply")
    }

    suspend fun pendingPermissions(): Result<List<GeminiPermission>> = runCatching {
        val root = GeminiJson.parseToJsonElement(execute(get("/requests"))).obj() ?: error("bad answer from the server")
        val list = root["requests"] as? kotlinx.serialization.json.JsonArray ?: return@runCatching emptyList()
        list.mapNotNull { item ->
            val o = item.obj() ?: return@mapNotNull null
            GeminiPermission(
                key = o.str("key") ?: return@mapNotNull null,
                sessionId = o.str("session_id") ?: "",
                params = o["params"].obj() ?: JsonObject(emptyMap())
            )
        }
    }

    /** Answers a permission request; [optionId] null cancels it. */
    suspend fun replyPermission(key: String, optionId: String?): Result<Unit> = runCatching {
        val resp = GeminiJson.decodeFromString(
            GeminiSimpleResponse.serializer(),
            execute(post("/requests/${enc(key)}/reply", buildJsonObject { if (optionId != null) put("option_id", optionId) }))
        )
        if (!resp.success) error(resp.error ?: "Gemini CLI did not take the answer")
    }

    /**
     * One turn, streamed: each frame is the bridge's SSE JSON
     * ({type:"update",update:{sessionUpdate,…}} | {type:"permission",key,params} | {type:"done",…}).
     */
    fun prompt(sessionId: String, text: String): Flow<JsonObject> = flow {
        val request = post("/prompt", buildJsonObject {
            put("session_id", sessionId)
            put("text", text)
        })
        client.newCall(request).execute().use { resp ->
            if (resp.code == 503) throw GeminiUnavailableException("The server was started with Gemini CLI turned off. Restart it to use it.", disabled = true)
            if (resp.code == 404) throw GeminiUnavailableException("This server has no Gemini CLI support yet. Update and restart the server.", outdated = true)
            val source = resp.body?.source() ?: error("no answer from the server")
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty()) continue
                GeminiJson.parseToJsonElement(data).obj()?.let { emit(it) }
            }
        }
    }.flowOn(Dispatchers.IO)
}
