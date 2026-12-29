/*
 * Accounts Hub — shared WebView factory.
 *
 * This file is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License v3.0 as published by
 * the Free Software Foundation. See the LICENSE file in the project root.
 */
package ai.antigem.ui.accountshub

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Message
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.graphics.Bitmap
import android.provider.MediaStore
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.core.content.FileProvider
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder

/**
 * Host-side file picker for WebView uploads.
 *
 * A WebView cannot show a file chooser by itself: [WebChromeClient.onShowFileChooser]
 * needs an Activity result. The host Activity must implement this, e.g. by
 * registering an ActivityResultLauncher, launching [intent] with it, and then
 * calling [onResult] exactly once with the picked URIs (or null if cancelled).
 * [hubFileChooserResult] parses that result Intent for the host.
 *
 * Return true only if the picker was actually launched. If this callback is
 * null or returns false, uploads simply do not work on that screen; nothing
 * here pretends otherwise.
 */
interface HubFileChooserCallback {
    fun launchFileChooser(intent: Intent, onResult: (Array<Uri>?) -> Unit): Boolean

    /**
     * Variant that also knows the camera-capture output Uri (the photo is
     * written there, so the result Intent itself carries no Uri). Hosts
     * that ignore [cameraUri] still work for plain file picking.
     */
    fun launchFileChooser(
        intent: Intent,
        cameraUri: Uri?,
        onResult: (Array<Uri>?) -> Unit
    ): Boolean = launchFileChooser(intent, onResult)
}

/**
 * Ready-made host: owns the one pending WebView callback, launches through
 * whatever Activity-result mechanism the host registered, and delivers the
 * result exactly once (picked URIs, the camera photo, a saved camera
 * thumbnail, or null on cancel). A second chooser request while one is
 * open is refused instead of orphaning the first callback, which would
 * wedge the page's file input.
 *
 * Compose: use [rememberHubFileChooserCallback]. Plain Activity: see the
 * integration snippet in HOOKS.md (registerForActivityResult must be
 * called before the Activity is STARTED; call [cancel] from onDestroy).
 */
class HubFileChooserHost(
    private val context: Context? = null,
    private val launch: (Intent) -> Unit
) : HubFileChooserCallback {
    private var pending: ((Array<Uri>?) -> Unit)? = null
    private var pendingCameraUri: Uri? = null

    override fun launchFileChooser(
        intent: Intent,
        onResult: (Array<Uri>?) -> Unit
    ): Boolean = launchFileChooser(intent, null, onResult)

    override fun launchFileChooser(
        intent: Intent,
        cameraUri: Uri?,
        onResult: (Array<Uri>?) -> Unit
    ): Boolean {
        if (pending != null) return false
        pending = onResult
        pendingCameraUri = cameraUri
        return runCatching { launch(intent); true }.getOrElse {
            pending = null
            pendingCameraUri = null
            false
        }
    }

    /** Feed every Activity result for the chooser launcher into here. */
    fun onActivityResult(resultCode: Int, data: Intent?) {
        val callback = pending ?: return
        val cameraUri = pendingCameraUri
        pending = null
        pendingCameraUri = null
        if (resultCode != Activity.RESULT_OK) {
            callback(null)
            return
        }
        val picked = hubFileChooserResult(data)
            ?: cameraUri?.let { arrayOf(it) }
            ?: saveCameraThumbnail(data)?.let { arrayOf(it) }
        callback(picked)
    }

    /** Cancels a pending chooser (host going away); safe to call anytime. */
    fun cancel() {
        val callback = pending
        pending = null
        pendingCameraUri = null
        callback?.invoke(null)
    }

    private fun saveCameraThumbnail(data: Intent?): Uri? {
        val ctx = context ?: return null
        @Suppress("DEPRECATION")
        val bitmap = data?.extras?.get("data") as? Bitmap ?: return null
        return runCatching {
            val dir = File(ctx.cacheDir, "hub-camera").apply { mkdirs() }
            val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            hubFileProviderUri(ctx, file) ?: Uri.fromFile(file)
        }.getOrNull()
    }
}

/**
 * Compose host wiring: registers the Activity-result launcher and returns
 * a callback ready to pass to [createHubWebView] / HubCompareScreen.
 * Cancels any pending chooser when the composable leaves composition.
 */
@Composable
fun rememberHubFileChooserCallback(): HubFileChooserCallback {
    val context = androidx.compose.ui.platform.LocalContext.current
    val hostHolder = remember { arrayOfNulls<HubFileChooserHost>(1) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        hostHolder[0]?.onActivityResult(result.resultCode, result.data)
    }
    val host = remember {
        HubFileChooserHost(context.applicationContext) { intent ->
            launcher.launch(intent)
        }
    }
    hostHolder[0] = host
    DisposableEffect(host) { onDispose { host.cancel() } }
    return host
}

/**
 * FileProvider Uri for a camera output file, using the conventional
 * authority "<package>.fileprovider". Returns null when the host app has
 * not declared that provider (see HOOKS.md for the manifest + xml snippet);
 * camera capture then degrades to the file picker, never a crash.
 */
fun hubFileProviderUri(context: Context, file: File): Uri? = runCatching {
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}.getOrNull()

/**
 * Camera-capture Intent + its output Uri for an image file-chooser
 * request, or null when the page does not accept images or no FileProvider
 * is declared. The photo lands in cacheDir/hub-camera (app-private).
 */
fun hubCameraCaptureIntent(
    context: Context,
    params: WebChromeClient.FileChooserParams
): Pair<Intent, Uri>? {
    val acceptsImage = params.acceptTypes.any { type ->
        type.isBlank() || type == "*/*" || type.startsWith("image/")
    }
    if (!acceptsImage && !params.isCaptureEnabled) return null
    val dir = File(context.cacheDir, "hub-camera").apply { mkdirs() }
    val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
    val uri = hubFileProviderUri(context, file) ?: return null
    val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
        putExtra(MediaStore.EXTRA_OUTPUT, uri)
        addFlags(
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
    }
    if (intent.resolveActivity(context.packageManager) == null) return null
    return intent to uri
}

/** Builds the picker Intent for a WebView file-chooser request. */
fun hubFileChooserIntent(params: WebChromeClient.FileChooserParams): Intent =
    hubFileChooserIntent(null, params, null)

/**
 * Picker Intent honouring the page's accept types and multiple mode, with
 * the camera offered alongside the file picker when [cameraIntent] is
 * given (chooser initial intents). When the page asked for capture
 * (capture attribute), the camera is the primary intent.
 */
fun hubFileChooserIntent(
    context: Context?,
    params: WebChromeClient.FileChooserParams,
    cameraIntent: Intent?
): Intent {
    val intent = params.createIntent()
    val mimeTypes = params.acceptTypes
        .map { it.trim().lowercase() }
        .filter { it.contains('/') }
        .distinct()
    if (mimeTypes.isNotEmpty()) {
        intent.type = if (mimeTypes.size == 1) mimeTypes[0] else "*/*"
        if (mimeTypes.size > 1) {
            intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
        }
    }
    if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
    }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (cameraIntent == null) return intent
    if (params.isCaptureEnabled) return cameraIntent
    return Intent.createChooser(intent, "Choose file").apply {
        putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
    }
}

/** Parses an Activity-result Intent into picked URIs (null = cancelled/none). */
fun hubFileChooserResult(data: Intent?): Array<Uri>? {
    if (data == null) return null
    val clip = data.clipData
    if (clip != null && clip.itemCount > 0) {
        val uris = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        if (uris.isNotEmpty()) return uris.toTypedArray()
    }
    @Suppress("DEPRECATION")
    val streamed = data.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
    return (data.data ?: streamed)?.let { arrayOf(it) }
}

/** True when this phone's WebView can keep a separate session per account. */
fun hubIsolatedProfilesSupported(): Boolean =
    WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

/**
 * Desktop-mode user agent. This only changes the UA string the page sees so
 * sites serve their desktop layout; it is not identity/location spoofing and
 * sites can still tell this is a WebView. Some sign-in pages (notably Google)
 * may refuse a desktop UA in a WebView, so desktop mode is opt-in per screen.
 */
const val HUB_DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/124.0.0.0 Safari/537.36"

/** Switches desktop mode on a live WebView and reloads the current page. */
fun setHubDesktopMode(view: WebView, enabled: Boolean) {
    view.settings.userAgentString =
        if (enabled) HUB_DESKTOP_USER_AGENT
        else WebSettings.getDefaultUserAgent(view.context)
    view.reload()
}

/**
 * Convenience overload: one account, its isolated profile, its provider
 * page, and its stored experimental timezone (injected early, see
 * [HubAdvanced.timezoneScript]). Proxy is NOT applied here: the caller
 * must run [HubAdvanced.applyStoredProxy] and only then load, because the
 * global proxy change is asynchronous — pass [initialUrl] = null and load
 * inside its callback when a proxy may be set.
 */
fun createHubWebView(
    context: Context,
    account: HubAccount,
    desktopMode: Boolean = false,
    fileChooserCallback: HubFileChooserCallback? = null,
    onPageFinished: ((String?) -> Unit)? = null,
    onStatus: ((String) -> Unit)? = null,
    initialUrl: String? = account.provider.url
): WebView = createHubWebView(
    context = context,
    profileName = account.profileName,
    initialUrl = initialUrl,
    desktopMode = desktopMode,
    fileChooserCallback = fileChooserCallback,
    onPageFinished = onPageFinished,
    onStatus = onStatus,
    timezoneZone = HubAdvanced.load(context, account).timezone
)

/**
 * Creates a WebView bound to the named isolated profile (cookies, DOM storage
 * and cache separate from other profiles) when the device supports
 * multi-profile; otherwise it falls back to the shared default session and
 * callers should warn the user (see [hubIsolatedProfilesSupported]).
 *
 * Sign-in honesty: the standard WebView user agent is left untouched by
 * default (no fake Chrome UA, no "; wv" stripping) and third-party cookies
 * are accepted, which is what provider sign-in pages need. Even so, some
 * providers (notably Google) may refuse sign-in inside an embedded WebView;
 * that is the provider's decision and this code makes no claim to bypass it.
 *
 * Downloads go through the system [DownloadManager] into the public Downloads
 * folder. blob:/data: downloads cannot be handled that way and are reported
 * through [onStatus] instead of silently failing.
 *
 * [timezoneZone] (experimental, item 24) is injected at onPageStarted —
 * the earliest hook WebView offers — and re-asserted at onPageFinished.
 * Page script that ran before onPageStarted still sees the device zone.
 *
 * Camera/microphone permission requests are denied unless the host supplies
 * [onPermissionRequest] and handles the runtime permission itself.
 */
@SuppressLint("SetJavaScriptEnabled")
fun createHubWebView(
    context: Context,
    profileName: String?,
    initialUrl: String?,
    desktopMode: Boolean = false,
    fileChooserCallback: HubFileChooserCallback? = null,
    onPageFinished: ((String?) -> Unit)? = null,
    onStatus: ((String) -> Unit)? = null,
    onPermissionRequest: ((PermissionRequest) -> Unit)? = null,
    enablePopups: Boolean = true,
    timezoneZone: String = ""
): WebView {
    val view = WebView(context)

    // Bind the isolated profile before any other use or page load.
    var profileCookies: CookieManager? = null
    if (!profileName.isNullOrBlank() && hubIsolatedProfilesSupported()) {
        runCatching {
            val profile = ProfileStore.getInstance().getOrCreateProfile(profileName)
            WebViewCompat.setProfile(view, profileName)
            profileCookies = profile.cookieManager
        }
    }

    val settings = view.settings
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = true
    settings.setAllowFileAccessFromFileURLs(false)
    settings.setAllowUniversalAccessFromFileURLs(false)
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
    settings.setSupportZoom(true)
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        settings.safeBrowsingEnabled = true
    }
    if (enablePopups) {
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true
    }
    if (desktopMode) settings.userAgentString = HUB_DESKTOP_USER_AGENT

    // Provider sign-in flows need cookies, including third-party ones for
    // the sign-in iframe/redirect chain, scoped to this account's profile.
    val cookies = profileCookies ?: CookieManager.getInstance()
    cookies.setAcceptCookie(true)
    runCatching { cookies.setAcceptThirdPartyCookies(view, true) }

    view.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            v: WebView?, request: WebResourceRequest?
        ): Boolean {
            val uri = request?.url ?: return false
            val scheme = uri.scheme?.lowercase()
            if (scheme == "http" || scheme == "https" || scheme == "about") return false
            // Hand a small allowlist of external schemes to other apps;
            // never launch arbitrary intent:// URLs from a web page.
            if (scheme != null && scheme in listOf("mailto", "tel", "sms", "geo")) {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, uri)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            } else {
                onStatus?.invoke("Blocked opening a link with scheme: $scheme")
            }
            return true
        }

        override fun onPageStarted(v: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            // Earliest injection point WebView offers for the timezone
            // override; some page script may already have run.
            if (v != null && timezoneZone.isNotBlank()) {
                HubAdvanced.injectTimezone(v, timezoneZone)
            }
        }

        override fun onPageFinished(v: WebView?, url: String?) {
            if (v != null && timezoneZone.isNotBlank()) {
                HubAdvanced.injectTimezone(v, timezoneZone)
            }
            cookies.flush()
            onPageFinished?.invoke(url)
        }

        override fun onReceivedError(
            v: WebView?, request: WebResourceRequest?, error: WebResourceError?
        ) {
            if (request?.isForMainFrame == true) {
                onStatus?.invoke(
                    "Page failed to load (${error?.description ?: "network error"}). " +
                        "Check the connection and reload."
                )
            }
        }
    }

    view.webChromeClient = object : WebChromeClient() {
        override fun onShowFileChooser(
            v: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: WebChromeClient.FileChooserParams?
        ): Boolean {
            val callback = fileChooserCallback
            if (callback == null || filePathCallback == null || fileChooserParams == null) {
                onStatus?.invoke("File upload is not wired up on this screen.")
                return false
            }
            val camera = hubCameraCaptureIntent(context, fileChooserParams)
            if (camera == null && fileChooserParams.isCaptureEnabled) {
                onStatus?.invoke(
                    "Camera capture is not available (no FileProvider declared " +
                        "for this app); opening the file picker instead."
                )
            }
            val intent = hubFileChooserIntent(context, fileChooserParams, camera?.first)
            val launched = runCatching {
                callback.launchFileChooser(intent, camera?.second) { uris ->
                    filePathCallback.onReceiveValue(uris)
                }
            }.getOrDefault(false)
            if (!launched) {
                onStatus?.invoke(
                    "Could not open the file picker (another picker may " +
                        "already be open)."
                )
                filePathCallback.onReceiveValue(null)
            }
            return launched
        }

        override fun onCreateWindow(
            v: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?
        ): Boolean {
            // Sign-in popups (window.open) get a child WebView in the same
            // isolated profile, shown in a dialog the user can close.
            val activity = context as? Activity ?: return false
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val child = createHubWebView(
                context = activity,
                profileName = profileName,
                initialUrl = null,
                desktopMode = desktopMode,
                fileChooserCallback = fileChooserCallback,
                onStatus = onStatus,
                onPermissionRequest = onPermissionRequest,
                enablePopups = false,
                timezoneZone = timezoneZone
            )
            val dialog = AlertDialog.Builder(activity)
                .setView(child)
                .setNegativeButton("Close") { d, _ -> d.dismiss() }
                .setOnDismissListener { child.stopLoading(); child.destroy() }
                .create()
            val childChrome = child.webChromeClient
            child.webChromeClient = object : WebChromeClient() {
                override fun onCloseWindow(window: WebView?) {
                    dialog.dismiss()
                }

                override fun onShowFileChooser(
                    cv: WebView?,
                    cb: ValueCallback<Array<Uri>>?,
                    params: WebChromeClient.FileChooserParams?
                ): Boolean = childChrome?.onShowFileChooser(cv, cb, params) ?: false
            }
            transport.webView = child
            resultMsg.sendToTarget()
            dialog.show()
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest?) {
            if (request == null) return
            val handler = onPermissionRequest
            if (handler != null) handler(request)
            else {
                request.deny()
                onStatus?.invoke("Camera/microphone request denied on this screen.")
            }
        }
    }

    view.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
        startHubDownload(context, cookies, url, userAgent, contentDisposition, mimeType, onStatus)
    }

    if (!initialUrl.isNullOrBlank()) view.loadUrl(initialUrl)
    return view
}

private fun startHubDownload(
    context: Context,
    cookies: CookieManager,
    url: String?,
    userAgent: String?,
    contentDisposition: String?,
    mimeType: String?,
    onStatus: ((String) -> Unit)?
) {
    if (url.isNullOrBlank() || !(url.startsWith("http://") || url.startsWith("https://"))) {
        val scheme = url?.substringBefore(':')?.lowercase()
        onStatus?.invoke(
            if (scheme == "blob" || scheme == "data") {
                "This site generated the file inside the page ($scheme:), " +
                    "which IDM cannot download yet. Try the site's own " +
                    "export/share option instead."
            } else {
                "This download type is not supported here (only http/https files)."
            }
        )
        return
    }
    val fileName = hubDownloadFileName(url, contentDisposition, mimeType)
    val request = DownloadManager.Request(Uri.parse(url)).apply {
        setTitle(fileName)
        setDescription("Downloading $fileName")
        if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
        // Reuse this account's session so signed-in downloads work; the
        // cookie goes only to the same host the file is downloaded from.
        cookies.getCookie(url)?.let { addRequestHeader("Cookie", it) }
        if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
        setNotificationVisibility(
            DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
        )
        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
    }
    val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
    if (manager == null) {
        onStatus?.invoke("Download manager is not available on this phone.")
        return
    }
    runCatching { manager.enqueue(request) }
        .onSuccess {
            onStatus?.invoke("Download started: $fileName (in the Downloads folder)")
        }
        .onFailure { onStatus?.invoke("Download could not start: ${it.message}") }
}

/**
 * Download filename: RFC 5987 `filename*=UTF-8''...` first, then the
 * platform guess, sanitised and length-capped with the extension kept.
 */
fun hubDownloadFileName(
    url: String,
    contentDisposition: String?,
    mimeType: String?
): String {
    val encoded = contentDisposition
        ?.let { Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(it) }
        ?.groupValues?.getOrNull(1)?.trim()?.trim('"')
    val decoded = encoded?.let {
        runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull()
    }
    val raw = decoded?.takeIf { it.isNotBlank() }
        ?: URLUtil.guessFileName(url, contentDisposition, mimeType)
    val clean = raw.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
        .trim().trim('.').ifBlank { "download" }
    if (clean.length <= 120) return clean
    val dot = clean.lastIndexOf('.')
    return if (dot in 1..clean.length - 2 && clean.length - dot <= 10) {
        clean.substring(0, 120 - (clean.length - dot)) + clean.substring(dot)
    } else {
        clean.substring(0, 120)
    }
}
