package ai.antigem.data.agent.gemini

import android.app.Application
import ai.antigem.data.agent.AgentChatBackend
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.queue.QueueDelivery
import ai.antigem.data.agent.opencode.obj
import ai.antigem.data.agent.opencode.str
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.ToolCall
import ai.antigem.domain.model.ToolType
import ai.antigem.i18n.L
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** What Gemini CLI needs before it can answer (shown on the empty chat and in Settings). */
enum class GeminiState(private val labelText: () -> String) {
    CHECKING({ L.gemini.settings.checking }),
    READY({ L.agent.geminiChatBackend.ready }),
    NOT_INSTALLED({ L.common.notInstalled }),
    NO_KEY({ L.gemini.settings.apiKey }),
    UNAVAILABLE({ L.gemini.settings.unavailable }),
    DISABLED({ L.gemini.settings.disabled });
    val label: String get() = labelText()
}

/**
 * Gemini CLI chats: one `gemini --acp` process on the bridge for all of them (see
 * agy_ide_bridge/pkg/gemini). The bridge keeps the transcripts; this backend lists them, streams a
 * turn's ACP updates into the open chat, and parks tool-permission requests for the approval panel.
 */
class GeminiChatBackend(
    private val application: Application,
    private val backendScope: CoroutineScope,
    private val store: ChatSessionStore,
    val prefs: GeminiPreferences = GeminiPreferences(application),
    private val client: GeminiBridgeClient = GeminiBridgeClient()
) : AgentChatBackend {

    override val kind = AgentKind.GEMINI

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()
    override val currentConversation: StateFlow<Conversation?> = store.currentConversation.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _isStreaming = MutableStateFlow(false)
    override val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()
    /** A turn is running in the chat on screen (Stop button, spinner). */
    val isCurrentChatActivelyRunning: StateFlow<Boolean> get() = isStreaming
    private val _isLoadingConversation = MutableStateFlow(false)
    override val isLoadingConversation: StateFlow<Boolean> = _isLoadingConversation.asStateFlow()
    private val _conversationError = MutableStateFlow<String?>(null)
    override val conversationError: StateFlow<String?> = _conversationError.asStateFlow()

    private val _state = MutableStateFlow(GeminiState.CHECKING)
    val state: StateFlow<GeminiState> = _state.asStateFlow()
    private val _status = MutableStateFlow<GeminiStatus?>(null)
    val status: StateFlow<GeminiStatus?> = _status.asStateFlow()

    private val _availableModels = MutableStateFlow(
        GeminiPreferences.MODELS.map { AiModel(id = it, displayName = it.ifBlank { L.agent.geminiChatBackend.defaultModel }) }
    )
    val availableModels: StateFlow<List<AiModel>> = _availableModels.asStateFlow()
    private val _selectedModelId = MutableStateFlow(prefs.model.value)
    val selectedModelId: StateFlow<String> = _selectedModelId.asStateFlow()
    private val _isRefreshingModels = MutableStateFlow(false)
    val isRefreshingModels: StateFlow<Boolean> = _isRefreshingModels.asStateFlow()

    /** Tool-permission requests waiting for the user (the approval panel shows the first). */
    private val _pendingPermissions = MutableStateFlow<List<GeminiPermission>>(emptyList())
    val pendingPermissions: StateFlow<List<GeminiPermission>> = _pendingPermissions.asStateFlow()

    @Volatile private var openId: String? = null
    @Volatile private var streamingId: String? = null
    private var turnJob: Job? = null
    private var started = false

    private fun syncStreaming() {
        _isStreaming.value = streamingId != null && streamingId == openId
    }

    fun start() {
        if (started) return
        started = true
        refresh()
    }

    fun stop() {
        started = false
        turnJob?.cancel()
        streamingId = null
        syncStreaming()
    }

    /** The chat screen moved to another agent: stop mirroring, keep any running turn saving. */
    fun detach() {
        openId = null
        syncStreaming()
    }

    fun warmUp() {
        refresh()
    }

    fun refresh() {
        backendScope.launch {
            val result = client.status()
            result.onSuccess { status ->
                _status.value = status
                _state.value = when {
                    !status.installed -> GeminiState.NOT_INSTALLED
                    !status.has_key -> GeminiState.NO_KEY
                    else -> GeminiState.READY
                }
                if (status.model.isNotBlank() || _selectedModelId.value.isBlank()) {
                    _selectedModelId.value = status.model
                }
            }.onFailure { e ->
                _state.value = if ((e as? GeminiUnavailableException)?.disabled == true) GeminiState.DISABLED else GeminiState.UNAVAILABLE
            }
            refreshConversations()
            refreshPermissions()
        }
    }

    private suspend fun refreshConversations() {
        client.sessions().onSuccess { sessions ->
            _conversations.value = sessions.map { s ->
                Conversation(
                    id = s.id,
                    title = s.title.ifBlank { L.agent.geminiChatBackend.geminiCliChat },
                    modelId = s.model,
                    createdAt = s.created_at,
                    updatedAt = s.updated_at,
                    workspaceUri = s.cwd,
                    agent = AgentKind.GEMINI,
                    archived = s.archived,
                    isRunning = _status.value?.running_chats?.contains(s.id) == true || streamingId == s.id
                )
            }
        }
    }

    private suspend fun refreshPermissions() {
        client.pendingPermissions().onSuccess { _pendingPermissions.value = it }
    }

    override fun startNewChat() {
        backendScope.launch {
            val session = client.createSession().getOrElse {
                _conversationError.value = it.message
                return@launch
            }
            refreshConversations()
            openConversation(session.id)
        }
    }

    override fun selectConversation(id: String) {
        backendScope.launch { openConversation(id) }
    }

    private suspend fun openConversation(id: String) {
        openId = id
        _isLoadingConversation.value = true
        _conversationError.value = null
        val conv = _conversations.value.firstOrNull { it.id == id }
            ?: Conversation(id = id, title = L.agent.geminiChatBackend.geminiCliChat, agent = AgentKind.GEMINI)
        store.currentConversation.value = conv
        loadMessages(id).onSuccess { _messages.value = it }
            .onFailure { _conversationError.value = it.message }
        _isLoadingConversation.value = false
        syncStreaming()
    }

    /** A chat's saved messages (also used by agent memory). */
    suspend fun loadMessages(id: String): Result<List<ChatMessage>> =
        client.transcript(id).map { saved ->
            saved.map { m ->
                ChatMessage(
                    conversationId = id,
                    role = if (m.role == "user") MessageRole.USER else MessageRole.ASSISTANT,
                    content = m.content,
                    thoughtText = m.thought.ifBlank { null },
                    toolCalls = m.tools.map { title ->
                        ToolCall(name = title, toolType = ToolType.UNKNOWN, command = title, status = "SUCCESS")
                    },
                    createdAt = m.created_at
                )
            }
        }

    override fun sendMessage(content: String, delivery: QueueDelivery?) {
        val id = openId ?: store.currentConversation.value?.takeIf { it.agent == AgentKind.GEMINI }?.id ?: run { delivery?.rejected(); return }
        if (streamingId != null) { delivery?.rejected(); return }
        delivery?.accepted()
        streamingId = id
        syncStreaming()
        _conversationError.value = null
        val userMessage = ChatMessage(conversationId = id, role = MessageRole.USER, content = content)
        if (openId == id) _messages.value = _messages.value + userMessage
        turnJob = backendScope.launch {
            val answer = StringBuilder()
            val thought = StringBuilder()
            val tools = mutableListOf<String>()
            var failure: String? = null
            try {
                client.prompt(id, content).collect { frame ->
                    when (frame.str("type")) {
                        "update" -> {
                            val update = frame["update"].obj() ?: return@collect
                            when (update.str("sessionUpdate")) {
                                "agent_message_chunk" -> answer.append(update["content"].obj()?.str("text").orEmpty())
                                "agent_thought_chunk" -> thought.append(update["content"].obj()?.str("text").orEmpty())
                                "tool_call" -> update.str("title")?.takeIf { it.isNotBlank() }?.let { tools.add(it) }
                            }
                            if (openId == id) {
                                _messages.value = _messages.value.filterNot { it.isStreaming } + ChatMessage(
                                    conversationId = id,
                                    role = MessageRole.ASSISTANT,
                                    content = answer.toString(),
                                    thoughtText = thought.toString().ifBlank { null },
                                    toolCalls = tools.map { title ->
                                        ToolCall(name = title, toolType = ToolType.UNKNOWN, command = title, status = "RUNNING")
                                    },
                                    isStreaming = true
                                )
                            }
                        }
                        "permission" -> refreshPermissions()
                        "done" -> failure = frame.str("error")
                    }
                }
            } catch (e: Exception) {
                failure = e.message
            }
            streamingId = null
            syncStreaming()
            if (failure != null) _conversationError.value = failure
            refreshConversations()
            if (openId == id) {
                loadMessages(id).onSuccess { _messages.value = it }
            }
            refreshPermissions()
        }
    }

    override fun stopStreaming() {
        val id = streamingId ?: return
        backendScope.launch { client.cancel(id) }
    }

    override fun deleteConversation(id: String) {
        backendScope.launch {
            client.sessionAction(id, "delete")
            if (openId == id) {
                openId = null
                _messages.value = emptyList()
            }
            refreshConversations()
        }
    }

    override fun forkConversation(id: String) {
        // ACP has no fork: a new chat is the honest equivalent (the transcript does not carry over).
        startNewChat()
    }

    fun renameConversation(id: String, title: String) {
        backendScope.launch {
            client.sessionAction(id, "rename", kotlinx.serialization.json.buildJsonObject {
                put("title", kotlinx.serialization.json.JsonPrimitive(title))
            })
            refreshConversations()
        }
    }

    fun setArchived(id: String, archived: Boolean) {
        backendScope.launch {
            client.sessionAction(id, "archive", kotlinx.serialization.json.buildJsonObject {
                put("archived", kotlinx.serialization.json.JsonPrimitive(archived))
            })
            refreshConversations()
        }
    }

    fun selectModel(modelId: String) {
        prefs.setModel(modelId)
        _selectedModelId.value = modelId
        backendScope.launch {
            client.saveConfig(model = modelId)
            refresh()
        }
    }

    fun refreshModels() {
        // The model list is the CLI's own --model values; nothing to fetch.
        refresh()
    }

    /** Answers the first waiting permission request (optionId null = reject/cancel). */
    fun answerPermission(key: String, optionId: String?) {
        backendScope.launch {
            client.replyPermission(key, optionId)
            refreshPermissions()
        }
    }

    override fun retryConnections() {
        refresh()
    }

    override fun onAppForegrounded() {
        if (started) refresh()
    }
}

/** The permission options of one request, as (optionId, name, kind) triples. */
fun GeminiPermission.options(): List<Triple<String, String, String>> {
    val list = params["options"] as? JsonArray ?: return emptyList()
    return list.mapNotNull { item ->
        val o = item.obj() ?: return@mapNotNull null
        Triple(o.str("optionId") ?: return@mapNotNull null, o.str("name") ?: "", o.str("kind") ?: "")
    }
}

/** The tool title a permission request is about. */
fun GeminiPermission.title(): String =
    params["toolCall"].obj()?.str("title") ?: L.agent.geminiChatBackend.toolPermission
