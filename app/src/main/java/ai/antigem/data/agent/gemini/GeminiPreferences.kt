package ai.antigem.data.agent.gemini

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Gemini CLI choices the app remembers: the model for new chats (blank = the CLI's own default).
 * The API key is not kept here: it lives bridge-side only (see GeminiBridgeClient.saveConfig).
 */
class GeminiPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("gemini_prefs", Context.MODE_PRIVATE)

    private val _model = MutableStateFlow(prefs.getString(KEY_MODEL, "").orEmpty())
    val model: StateFlow<String> = _model.asStateFlow()

    fun setModel(id: String) {
        prefs.edit().putString(KEY_MODEL, id).apply()
        _model.value = id
    }

    companion object {
        private const val KEY_MODEL = "model"

        /** Models the picker offers; "" is the CLI's default. Ids are the CLI's own --model values. */
        val MODELS = listOf("", "gemini-2.5-pro", "gemini-2.5-flash")
    }
}
