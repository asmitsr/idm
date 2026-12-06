package ai.antigem

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import ai.antigem.data.netcap.NetStore
import ai.antigem.data.netcap.NetcapFeature
import ai.antigem.data.netcap.NetcapManager
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.i18n.L
import ai.antigem.theme.GeminiTheme
import ai.antigem.theme.isSystemInDarkThemeRobust
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.netcap.NetFloating
import ai.antigem.ui.netcap.NetHandoff
import ai.antigem.ui.netcap.NetHostKind
import ai.antigem.ui.netcap.NetPipContent
import ai.antigem.ui.netcap.NetPipHost
import ai.antigem.ui.netcap.NetworkScreen
import ai.antigem.ui.netcap.netPipParams
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * "Interceptor": the Network page in its own window (own task in Recents, own home-screen icon when turned on in
 * Settings → Network Interceptor), like the terminal's. It is also where Android's picture-in-picture window comes from
 * when IDM may not draw over other apps: closing that small window then closes only this, never the main app.
 */
class InterceptorActivity : ComponentActivity(), NetPipHost {

    private val authPreferences: AuthPreferences by lazy { AuthPreferences(applicationContext) }
    private val inPip = mutableStateOf(false)
    /** Opened to go straight into picture-in-picture (the main app's small-window button or Back). */
    private var pipOnResume = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NetcapFeature.init(this)
        if (!NetcapFeature.isActive(this)) {
            AppToastHelper.showToast(L.netcap.ui.featureOff)
            finish()
            return
        }
        enableEdgeToEdge()
        NetcapManager.init(this)
        NetFloating.attach(this)
        pipOnResume = takePipExtra(intent)
        NetFloating.handleIntent(intent, NetHostKind.INTERCEPTOR)
        if (Build.VERSION.SDK_INT >= 26) {
            addOnPictureInPictureModeChangedListener { info -> inPip.value = info.isInPictureInPictureMode }
        }
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> NetFloating.setInterceptorVisible(true)
                Lifecycle.Event.ON_STOP -> NetFloating.setInterceptorVisible(false)
                else -> Unit
            }
        })
        // the small window's buttons (Pause/Resume) and whether Home shrinks it by itself follow the capture
        if (Build.VERSION.SDK_INT >= 26) {
            lifecycleScope.launch {
                combine(NetcapManager.state, NetStore.state) { m, s -> m.capturing to s.capture.paused }
                    .distinctUntilChanged()
                    .collect { updatePipParams() }
            }
        }

        setContent {
            val initialThemeMode = remember { authPreferences.getThemeModeSync() }
            val themeMode by authPreferences.themeMode.collectAsState(initial = initialThemeMode)
            val isSystemDark = isSystemInDarkThemeRobust()
            val useDarkTheme = when (themeMode) {
                "DARK" -> true
                "LIGHT" -> false
                else -> isSystemDark
            }
            val active by NetcapFeature.active.collectAsState()
            if (!active) {
                // switched off while open
                androidx.compose.runtime.LaunchedEffect(Unit) { finish() }
                return@setContent
            }
            // the live list streams only while this window is on screen (or in picture-in-picture)
            val lifecycleState by lifecycle.currentStateFlow.collectAsState()
            GeminiTheme(darkTheme = useDarkTheme) {
                val pip = inPip.value
                Box(Modifier.fillMaxSize()) {
                    // the page stays built under the small window (its place and filters are kept for Expand)
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (pip) 0f else 1f }) {
                        NetworkScreen(
                            isVisible = lifecycleState.isAtLeast(Lifecycle.State.STARTED),
                            onClose = { finish() },
                            onOpenInIde = { path -> NetHandoff.send(this@InterceptorActivity, NetHandoff.Req.Ide(path)) },
                            onAskAi = { text -> NetHandoff.send(this@InterceptorActivity, NetHandoff.Req.AskAi(text)) },
                            onOpenSettings = { cert -> NetHandoff.send(this@InterceptorActivity, NetHandoff.Req.Settings(cert)) },
                            onMinimize = { explicit -> NetFloating.minimize(this@InterceptorActivity, NetHostKind.INTERCEPTOR, explicit) },
                            hostKind = NetHostKind.INTERCEPTOR
                        )
                    }
                    if (pip) NetPipContent()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        NetFloating.handleIntent(intent, NetHostKind.INTERCEPTOR)
        if (takePipExtra(intent)) {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                if (!enterPip()) moveTaskToBack(true)
            } else pipOnResume = true
        }
    }

    override fun onResume() {
        super.onResume()
        NetFloating.hostShown(NetHostKind.INTERCEPTOR)
        if (Build.VERSION.SDK_INT >= 26) updatePipParams()
        if (pipOnResume) {
            pipOnResume = false
            if (!enterPip()) {
                moveTaskToBack(true)
                AppToastHelper.showToast(L.netcap.ui.floatingNotAllowed)
            }
        }
    }

    /** Android 8–11: Home while capturing shrinks the window (12+ does it by itself: setAutoEnterEnabled). */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in 26..30 && autoPip()) enterPip()
    }

    private fun takePipExtra(i: Intent?): Boolean {
        val want = i?.getBooleanExtra(EXTRA_PIP, false) == true
        if (want) i.removeExtra(EXTRA_PIP)
        return want
    }

    /** Leaving while capturing shows the small window: only when no bubble can be drawn and the user wants one. */
    private fun autoPip(): Boolean =
        NetcapManager.state.value.capturing && NetFloating.isEnabled(this) && !NetFloating.canOverlay(this) && NetFloating.pipAllowed(this)

    private fun updatePipParams() {
        if (Build.VERSION.SDK_INT < 26) return
        runCatching { setPictureInPictureParams(netPipParams(this, NetStore.state.value.capture.paused, autoPip())) }
    }

    override fun enterPip(): Boolean {
        if (Build.VERSION.SDK_INT < 26 || !NetFloating.pipAllowed(this)) return false
        return runCatching { enterPictureInPictureMode(netPipParams(this, NetStore.state.value.capture.paused, autoPip())) }.getOrDefault(false)
    }

    companion object {
        const val EXTRA_PIP = "ai.antigem.netcap.PIP"
    }
}
