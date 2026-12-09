package ai.antigem.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * The terminal's colors. With [useAppTheme] (Settings → Terminal → Use app theme) the theme's terminal colors
 * (terminal_bg, terminal_fg, terminal_cursor, ansi_0…ansi_15) go into the terminal emulator; off (the default) it keeps
 * Termux's own look: black, white text, Termux's palette, no wallpaper. The emulator's shared color scheme is what
 * every session starts from, and running sessions are reset to it so they repaint at once. [version] changes after
 * each update, so terminal views know to redraw.
 *
 * Terminal screens draw around the text with [bg], [isLight] and [on] (not AppColors' terminal colors, which other
 * dark boxes in the app keep using), so the whole terminal follows the switch.
 */
object ThemeTerminal {
    private const val KEY = "terminal_use_app_theme"

    @Volatile private var applied: ThemeColors? = null
    @Volatile private var appliedWithTheme = false
    private var sp: SharedPreferences? = null

    var version by mutableIntStateOf(0)
        private set

    /** The terminal uses the app theme's colors; off: Termux's own black look. */
    var useAppTheme by mutableStateOf(false)
        private set

    /** Reads the saved choice (from the prefs file the app has already loaded), before the first screen draws. */
    fun init(context: Context) {
        if (sp != null) return
        val p = context.applicationContext.getSharedPreferences("anti_gem_sync_prefs", Context.MODE_PRIVATE)
        sp = p
        useAppTheme = p.getBoolean(KEY, false)
    }

    fun changeUseAppTheme(on: Boolean) {
        if (useAppTheme == on) return
        useAppTheme = on
        sp?.edit()?.putBoolean(KEY, on)?.apply()
        applied?.let { apply(it) }
    }

    /** The terminal's background. */
    val bg: Color get() = if (useAppTheme) AppColors.terminalBg else Color.Black

    /** Whether the terminal is light: what is drawn on [bg] must be dark. Termux's look is always dark. */
    val isLight: Boolean get() = useAppTheme && AppColors.terminalIsLight

    /** Text or an icon drawn on [bg]: [onDark] on a dark terminal (see AppColors.onTerminal for a light one). */
    fun on(onDark: Color, lightAlpha: Float = 1f): Color =
        if (useAppTheme) AppColors.onTerminal(onDark, lightAlpha) else onDark

    private fun hex(c: Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)

    fun apply(c: ThemeColors) {
        val withTheme = useAppTheme
        if (applied === c && appliedWithTheme == withTheme) return
        applied = c
        appliedWithTheme = withTheme
        runCatching {
            // empty: the emulator's own defaults (Termux's black, white and palette)
            val p = java.util.Properties()
            if (withTheme) {
                p["foreground"] = hex(c.terminalFg)
                p["background"] = hex(c.terminalBg)
                p["cursor"] = hex(c.terminalCursor)
                c.ansi.forEachIndexed { i, v -> p["color$i"] = "#%06X".format(v and 0xFFFFFF) }
            }
            com.termux.terminal.TerminalColors.COLOR_SCHEME.updateWith(p)
            ai.antigem.data.local.LocalTerminalManager.sessions.value.forEach { s ->
                runCatching { s.terminalSession.emulator?.mColors?.reset() }
            }
        }
        version++
    }
}
