package ai.antigem.data.audio

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The chat composer's Bangla voice-prompt switch: dictation in bn-BD instead of the app language. */
object DictationLanguage {
    private const val PREFS = "dictation_language"
    private const val KEY_BANGLA = "bangla_voice_prompt"

    private val _bangla = MutableStateFlow(false)
    val bangla: StateFlow<Boolean> = _bangla.asStateFlow()

    @Volatile private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        _bangla.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_BANGLA, false)
    }

    fun setBangla(context: Context, on: Boolean) {
        init(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_BANGLA, on).apply()
        _bangla.value = on
    }

    /** The recognizer language: Bangla (Bangladesh) when the switch is on, else [fallback] (the app language). */
    fun languageTag(fallback: String): String = if (_bangla.value) "bn-BD" else fallback
}
