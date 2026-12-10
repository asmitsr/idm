package ai.antigem.data.debug

import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.updater.BetaUpdates
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Settings → Developer options: unlocked by tapping the version in About 7 times, then a row on the main Settings page.
 *
 * [enabled] is the page's master switch (unlocking turns it on). Off hides the row and the page (and their search
 * results) and makes what is inside inactive, without forgetting it: the Diagnostics switches are parked and switched
 * off, and come back as they were when it is turned on again; "Always get beta updates" only counts while it is on.
 *
 * Costs nothing until used: one small SharedPreferences file, read on first use.
 */
object DeveloperOptions {
    private const val PREFS = "developer_options"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ALWAYS_BETA = "always_beta"
    // the Diagnostics switches as they were when the master switch was turned off
    private const val KEY_PARKED = "parked_diagnostics"
    private const val PARK_HUD = "hud"
    private const val PARK_INSPECTOR = "inspector"
    private const val PARK_BUBBLE = "bubble"

    /** Taps on the version that unlock the page. */
    const val TAPS_TO_UNLOCK = 7

    private var prefs: SharedPreferences? = null

    /** The master switch (snapshot state: the main Settings page and search follow it). */
    var enabled by mutableStateOf(false)
        private set

    /** "Always get beta updates" as saved (it only counts while [enabled]: see [alwaysBeta]). */
    var alwaysBetaSaved by mutableStateOf(false)
        private set

    private fun prefs(context: Context): SharedPreferences = prefs ?: synchronized(this) {
        prefs ?: run {
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!p.contains(KEY_ENABLED)) {
                // Diagnostics was on the main page before: someone who has one of its switches on keeps the way to it
                val sync = context.applicationContext.getSharedPreferences("anti_gem_sync_prefs", Context.MODE_PRIVATE)
                val usesDiagnostics = sync.getBoolean("is_floating_diagnostics_enabled", false) ||
                    sync.getBoolean("is_network_inspector_enabled", false) ||
                    sync.getBoolean("is_floating_network_inspector_enabled", false)
                p.edit().putBoolean(KEY_ENABLED, usesDiagnostics).apply()
            }
            enabled = p.getBoolean(KEY_ENABLED, false)
            alwaysBetaSaved = p.getBoolean(KEY_ALWAYS_BETA, false)
            prefs = p
            p
        }
    }

    /** Reads the saved state (once); [enabled] is right after it. */
    fun init(context: Context) {
        prefs(context)
    }

    fun isOn(context: Context): Boolean {
        prefs(context)
        return enabled
    }

    /** Beta updates stay on through stable releases (and the "turned off" notice doesn't show). */
    fun alwaysBeta(context: Context): Boolean {
        prefs(context)
        return enabled && alwaysBetaSaved
    }

    /** The 7th tap on the version: the page is on from now (true: the network inspector came back, see [setEnabled]). */
    suspend fun unlock(context: Context): Boolean = setEnabled(context, true)

    /**
     * The master switch. Off: the Diagnostics switches are parked and switched off, beta updates follow the normal rule
     * again (on until the next stable release). On: what was parked comes back. True when the network inspector came
     * back: it records again only after a restart.
     */
    suspend fun setEnabled(context: Context, on: Boolean): Boolean {
        val p = prefs(context)
        if (on == enabled) return false
        val auth = AuthPreferences(context.applicationContext)
        if (!on) {
            val parked = buildSet {
                if (auth.getFloatingDiagnosticsEnabledSync()) add(PARK_HUD)
                if (auth.getNetworkInspectorEnabledSync()) add(PARK_INSPECTOR)
                if (auth.getFloatingNetworkInspectorEnabledSync()) add(PARK_BUBBLE)
            }
            p.edit().putStringSet(KEY_PARKED, parked).putBoolean(KEY_ENABLED, false).commit()
            if (PARK_HUD in parked) auth.saveFloatingDiagnosticsEnabled(false)
            if (PARK_INSPECTOR in parked) auth.saveNetworkInspectorEnabled(false)
            if (PARK_BUBBLE in parked) auth.saveFloatingNetworkInspectorEnabled(false)
            if (alwaysBetaSaved) keepBetaForThisVersion(context)
            enabled = false
            return false
        } else {
            val parked = p.getStringSet(KEY_PARKED, emptySet()).orEmpty()
            p.edit().remove(KEY_PARKED).putBoolean(KEY_ENABLED, true).commit()
            enabled = true
            if (PARK_HUD in parked) auth.saveFloatingDiagnosticsEnabled(true)
            if (PARK_INSPECTOR in parked) auth.saveNetworkInspectorEnabled(true)
            if (PARK_BUBBLE in parked) auth.saveFloatingNetworkInspectorEnabled(true)
            return PARK_INSPECTOR in parked
        }
    }

    fun setAlwaysBeta(context: Context, on: Boolean) {
        val p = prefs(context)
        p.edit().putBoolean(KEY_ALWAYS_BETA, on).apply()
        alwaysBetaSaved = on
        if (!on) keepBetaForThisVersion(context)
    }

    /** Turning "always" off: beta updates stay on until the next stable release, the rule they have anyway. */
    private fun keepBetaForThisVersion(context: Context) {
        BetaUpdates.setEnabled(context, true)
    }
}
