package ai.antigem.ui.accountshub

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.webkit.ProfileStore
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executor
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Accounts Hub advanced options (23 proxy, 24 timezone, 26 encrypted cookie
 * transfer). Standalone: AccountsHubScreen only needs to call
 * [HubAdvancedSection] for an account, [HubAdvanced.applyStoredProxy] before
 * loading that account's page, and [HubAdvanced.injectTimezone] from
 * onPageFinished. Nothing here is telemetry; no password is stored.
 *
 * Honest limits, also shown in the UI:
 * 23. androidx.webkit ProxyController is GLOBAL for the whole WebView
 *     process. There is no per-profile proxy API. A proxy is stored per
 *     account and applied when that account opens (and cleared when an
 *     account without one opens, and when the account screen closes), but
 *     while it is on it affects EVERY account/WebView in IDM, and in
 *     Compare view the last applied wins. [HubAdvanced.testProxy] proves
 *     only that the proxy answers its protocol and can CONNECT to the
 *     provider host; it does not prove WebView traffic uses it.
 * 24. Timezone is a JS override only: partial and EXPERIMENTAL. It is
 *     injected at onPageStarted (the earliest WebViewClient hook) and
 *     re-asserted at onPageFinished, and covers Intl.DateTimeFormat,
 *     Date.getTimezoneOffset, toString/toDateString/toTimeString and the
 *     toLocale* family. The server still sees the real IP/timezone;
 *     workers, cross-origin frames, and any page script that ran before
 *     onPageStarted are not covered.
 * 26. Cookie export is end-to-end encrypted with a user password and never
 *     touches a server, but CookieManager.getCookie only returns
 *     "name=value" pairs for the provider URL: no domain/path/expiry/
 *     SameSite/HttpOnly attributes, and cookies set on other auth domains
 *     are missing, so encrypted import re-creates them as Path=/; Secure
 *     on the provider domain, which some providers will reject or expire.
 *     Pasted import ([parseHubCookieImport]) does honour attributes when
 *     the user supplies Set-Cookie lines or a Netscape cookies.txt.
 */

data class HubAdvancedSettings(
    val proxyRule: String = "",
    val bypassRules: String = "",
    val timezone: String = "" // "" = device default, no injection
)

/** One parsed cookie with whatever attributes the source actually carried. */
data class HubParsedCookie(
    val name: String,
    val value: String,
    val domain: String? = null, // null = host-only on the provider URL
    val path: String = "/",
    val secure: Boolean = true,
    val httpOnly: Boolean = false,
    val sameSite: String? = null, // Lax / Strict / None
    val expiresEpochSec: Long? = null // null = session cookie
)

data class HubCookieParseResult(
    val cookies: List<HubParsedCookie>,
    val skipped: Int,
    val warnings: List<String>
)

data class HubCookieImportResult(
    val imported: Int,
    val skipped: Int,
    val warnings: List<String>
) {
    fun summary(): String {
        val base = if (imported > 0) {
            "Imported $imported cookie(s) into this account's profile. " +
                "WebView gives no per-cookie confirmation, so open the " +
                "account to check the sign-in took."
        } else {
            "No cookies imported."
        }
        val skippedText = if (skipped > 0) " Skipped $skipped." else ""
        val warnText = if (warnings.isEmpty()) ""
        else " " + warnings.distinct().take(4).joinToString(" ")
        return base + skippedText + warnText
    }
}

object HubAdvanced {
    private const val PREFS = "accounts_hub_advanced"
    private val mainExecutor = Executor { r -> Handler(Looper.getMainLooper()).post(r) }

    // ---- stored per-account settings (proxy host/port + timezone only) ----

    fun load(context: Context, account: HubAccount): HubAdvancedSettings {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(account.id, null) ?: return HubAdvancedSettings()
        return runCatching {
            val o = JSONObject(raw)
            HubAdvancedSettings(
                o.optString("proxy"), o.optString("bypass"), o.optString("tz")
            )
        }.getOrDefault(HubAdvancedSettings())
    }

    fun save(context: Context, account: HubAccount, s: HubAdvancedSettings) {
        val o = JSONObject().put("proxy", s.proxyRule.trim())
            .put("bypass", s.bypassRules.trim()).put("tz", s.timezone)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(account.id, o.toString()).apply()
    }

    // ---- 23: global proxy, applied per account on open ----

    fun proxySupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)

    /** Parsed proxy rule; [host] is unbracketed for IPv6. */
    data class HubProxy(val scheme: String, val host: String, val port: Int)

    private val HOSTNAME_RE = Regex(
        "^(?=.{1,253}$)[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?" +
            "(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$"
    )

    private fun isIpv4(host: String): Boolean {
        val parts = host.split('.')
        return parts.size == 4 && parts.all {
            it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) &&
                (it == "0" || !it.startsWith("0")) && it.toInt() in 0..255
        }
    }

    private fun isValidProxyHost(host: String): Boolean = when {
        host.equals("localhost", true) -> true
        host.contains(':') -> // IPv6 literal (brackets stripped by caller)
            runCatching { InetAddress.getByName(host) }.isSuccess &&
                host.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' || it in ":." }
        host.all { it.isDigit() || it == '.' } -> isIpv4(host)
        else -> HOSTNAME_RE.matches(host)
    }

    /** Parses scheme://host:port (IPv6 as scheme://[::1]:port); null if invalid. */
    fun parseProxyRule(rule: String): HubProxy? {
        val r = rule.trim()
        val scheme = r.substringBefore("://", "").lowercase()
        if (scheme !in listOf("http", "https", "socks4", "socks5")) return null
        val rest = r.substringAfter("://")
        if (rest.isEmpty() || rest.any { it in "/?#@ \\" }) return null
        val host: String
        val portText: String
        if (rest.startsWith("[")) {
            val close = rest.indexOf(']')
            if (close < 0 || rest.getOrNull(close + 1) != ':') return null
            host = rest.substring(1, close)
            portText = rest.substring(close + 2)
        } else {
            if (rest.count { it == ':' } != 1) return null
            host = rest.substringBefore(':')
            portText = rest.substringAfter(':')
        }
        val port = portText.toIntOrNull() ?: return null
        if (port !in 1..65535 || !isValidProxyHost(host)) return null
        return HubProxy(scheme, host, port)
    }

    /** Null = valid. Credentials in the rule are refused: IDM stores no passwords. */
    fun validateProxyRule(rule: String): String? {
        val r = rule.trim()
        if (r.isEmpty()) return null
        if (r.contains('@')) return "Proxy username/password is not supported: " +
            "IDM will not store a proxy password. Use a proxy without sign-in."
        if (parseProxyRule(r) != null) return null
        val port = r.substringAfterLast(':').toIntOrNull()
        if (port != null && port !in 1..65535) return "Port must be 1-65535."
        return "Use scheme://host:port, e.g. socks5://127.0.0.1:1080, " +
            "http://proxy.example.com:8080 or socks5://[::1]:1080 " +
            "(no path, no username/password)."
    }

    /**
     * Validates comma-separated bypass hosts. Accepted: example.com,
     * *.example.com, localhost, an IP, or <local>. Returns the error, or
     * null and fills [valid] with the accepted rules.
     */
    fun validateBypassRules(raw: String, valid: MutableList<String>? = null): String? {
        for (entry in raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val host = entry.removePrefix("*.")
            val ok = entry == "<local>" || isValidProxyHost(host)
            if (!ok) return "Bad bypass host \"$entry\". Use hosts like " +
                "example.com, *.example.com or localhost, comma separated."
            valid?.add(entry.lowercase())
        }
        return null
    }

    // Last rule this process successfully asked WebView to apply ("" = none).
    // Lets reopening the same account skip a redundant global re-apply.
    @Volatile private var appliedRule: String? = null
    @Volatile private var appliedBypass: String = ""

    /** The proxy rule currently applied process-wide, if known ("" = none). */
    fun currentAppliedProxy(): String? = appliedRule

    /**
     * Applies [settings]' proxy GLOBALLY (all accounts), or clears the global
     * proxy when blank. [onReady] runs exactly once: after WebView confirms,
     * on failure, or after a 5 s timeout saying confirmation never came (the
     * proxy may or may not be on — the status says so). Load the account
     * page from inside [onReady]; loading earlier races and may go direct.
     * Returns false if this WebView has no proxy override / rule is invalid.
     */
    fun applyProxy(settings: HubAdvancedSettings, onReady: (String) -> Unit): Boolean {
        val rule = settings.proxyRule.trim()
        validateProxyRule(rule)?.let { onReady(it); return false }
        val bypass = mutableListOf<String>()
        validateBypassRules(settings.bypassRules, bypass)?.let { onReady(it); return false }
        if (!proxySupported()) {
            onReady("This phone's WebView does not support proxy override " +
                "(PROXY_OVERRIDE). Update Android System WebView.")
            return false
        }
        val bypassKey = bypass.joinToString(",")
        if (appliedRule == rule && appliedBypass == bypassKey) {
            onReady(
                if (rule.isEmpty()) "No proxy (already cleared for all accounts)."
                else "Proxy already ON for ALL accounts/WebViews in IDM: $rule"
            )
            return true
        }
        var done = false
        val handler = Handler(Looper.getMainLooper())
        fun finish(message: String, confirmed: Boolean) {
            handler.post {
                if (done) return@post
                done = true
                if (confirmed) { appliedRule = rule; appliedBypass = bypassKey }
                onReady(message)
            }
        }
        handler.postDelayed({
            finish(
                "Proxy change not confirmed by WebView within 5s — it may or " +
                    "may not be active. Reload the page and check before trusting it.",
                confirmed = false
            )
        }, 5_000)
        runCatching {
            if (rule.isEmpty()) {
                ProxyController.getInstance().clearProxyOverride(mainExecutor) {
                    finish("Proxy cleared for all accounts.", confirmed = true)
                }
            } else {
                val builder = ProxyConfig.Builder().addProxyRule(rule)
                bypass.forEach { builder.addBypassRule(it) }
                ProxyController.getInstance()
                    .setProxyOverride(builder.build(), mainExecutor) {
                        finish(
                            "Proxy ON for ALL accounts/WebViews in IDM: $rule",
                            confirmed = true
                        )
                    }
            }
        }.onFailure { finish("Proxy failed: ${it.message}", confirmed = false) }
        return true
    }

    /** Call before opening [account]; load its page inside [onReady]. */
    fun applyStoredProxy(context: Context, account: HubAccount, onReady: (String) -> Unit) {
        applyProxy(load(context, account), onReady)
    }

    fun clearProxy(onReady: (String) -> Unit) = applyProxy(HubAdvancedSettings(), onReady)

    /**
     * Tests the proxy itself (not WebView): TCP connect, then the real
     * protocol handshake — SOCKS5 greeting+CONNECT, SOCKS4 CONNECT, or
     * HTTP CONNECT — to [targetHost]:443 (the account's provider host).
     * Runs on a background thread; [onResult] is called on the main thread
     * with an honest pass/fail line. No credentials are sent; a proxy that
     * demands sign-in fails the test, matching applyProxy's refusal.
     */
    fun testProxy(
        settings: HubAdvancedSettings,
        targetHost: String,
        onResult: (String) -> Unit
    ) {
        val proxy = parseProxyRule(settings.proxyRule)
        if (proxy == null) {
            onResult(validateProxyRule(settings.proxyRule) ?: "No proxy set to test.")
            return
        }
        Thread {
            val started = System.currentTimeMillis()
            val result = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(proxy.host, proxy.port), 5_000)
                    socket.soTimeout = 5_000
                    val out = socket.getOutputStream()
                    val input = socket.getInputStream()
                    when (proxy.scheme) {
                        "socks5" -> {
                            out.write(byteArrayOf(5, 1, 0)); out.flush()
                            val greet = ByteArray(2)
                            readFully(input, greet)
                            require(greet[0].toInt() == 5 && greet[1].toInt() == 0) {
                                "SOCKS5 proxy refused no-auth (it may need a " +
                                    "username/password, which IDM will not store)"
                            }
                            val hostBytes = targetHost.toByteArray(Charsets.US_ASCII)
                            require(hostBytes.size <= 255) { "Target host too long" }
                            out.write(
                                byteArrayOf(5, 1, 0, 3, hostBytes.size.toByte()) +
                                    hostBytes + byteArrayOf(0x01, 0xBB.toByte())
                            ); out.flush()
                            val head = ByteArray(4); readFully(input, head)
                            require(head[0].toInt() == 5 && head[1].toInt() == 0) {
                                "SOCKS5 CONNECT to $targetHost:443 refused " +
                                    "(reply code ${head[1].toInt() and 0xFF})"
                            }
                        }
                        "socks4" -> {
                            val ip = InetAddress.getByName(targetHost).address
                            require(ip.size == 4) { "SOCKS4 needs an IPv4 target" }
                            out.write(
                                byteArrayOf(4, 1, 0x01, 0xBB.toByte()) + ip + byteArrayOf(0)
                            ); out.flush()
                            val reply = ByteArray(8); readFully(input, reply)
                            require(reply[1].toInt() == 90) {
                                "SOCKS4 CONNECT to $targetHost:443 refused " +
                                    "(reply code ${reply[1].toInt() and 0xFF})"
                            }
                        }
                        else -> { // http / https proxy: CONNECT tunnel
                            out.write(
                                ("CONNECT $targetHost:443 HTTP/1.1\r\n" +
                                    "Host: $targetHost:443\r\n" +
                                    "Proxy-Connection: close\r\n\r\n")
                                    .toByteArray(Charsets.US_ASCII)
                            ); out.flush()
                            val status = BufferedReader(
                                InputStreamReader(input, Charsets.US_ASCII)
                            ).readLine() ?: throw IllegalStateException(
                                "Proxy closed the connection without answering"
                            )
                            require(status.contains(" 200")) {
                                "Proxy CONNECT answered: $status"
                            }
                        }
                    }
                }
                "Proxy test passed: ${proxy.scheme}://${proxy.host}:${proxy.port} " +
                    "connected to $targetHost:443 in " +
                    "${System.currentTimeMillis() - started} ms. This tests the " +
                    "proxy only — WebView applies it globally (see warning)."
            }.getOrElse {
                "Proxy test failed for ${proxy.scheme}://${proxy.host}:${proxy.port}: " +
                    "${it.message ?: it.javaClass.simpleName}. Check the proxy is " +
                    "running and reachable from this phone."
            }
            Handler(Looper.getMainLooper()).post { onResult(result) }
        }.start()
    }

    private fun readFully(input: java.io.InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val n = input.read(buffer, offset, buffer.size - offset)
            require(n > 0) { "Proxy closed the connection early" }
            offset += n
        }
    }

    // ---- 24: experimental timezone JS override ----

    val TIMEZONES = listOf(
        "Asia/Dhaka", "Asia/Kolkata", "Asia/Karachi", "Asia/Dubai",
        "Asia/Singapore", "Asia/Tokyo", "Asia/Shanghai", "Australia/Sydney",
        "Europe/London", "Europe/Berlin", "Europe/Paris", "Europe/Moscow",
        "Africa/Cairo", "America/New_York", "America/Chicago",
        "America/Denver", "America/Los_Angeles", "America/Sao_Paulo",
        "Pacific/Auckland", "UTC"
    )

    fun isValidZone(zone: String): Boolean =
        zone.isNotEmpty() && TimeZone.getTimeZone(zone).id == zone

    /**
     * JS forcing the page's timezone view to [zone]: Intl.DateTimeFormat
     * (constructor and plain call, resolvedOptions), Date.getTimezoneOffset,
     * toString/toDateString/toTimeString (with a GMT±HHMM offset for the
     * zone) and toLocaleString/toLocaleDateString/toLocaleTimeString when
     * the page does not pass its own timeZone. Originals are kept on
     * window.__hubTzOrig so re-injection and zone switches re-wrap from the
     * real implementations, never stack wrappers.
     *
     * Partial by design: workers, cross-origin frames, Temporal (absent in
     * WebView), performance timing and anything read before injection
     * still show the device zone; the server sees the real IP zone anyway.
     * Returns 'ok', 'already', or 'bad-zone'.
     */
    fun timezoneScript(zone: String): String? {
        if (!isValidZone(zone)) return null
        return """
        (function(zone){
          try{ new Intl.DateTimeFormat('en-US',{timeZone:zone}); }
          catch(e){ return 'bad-zone'; }
          if(window.__hubTz===zone) return 'already';
          var O=window.__hubTzOrig;
          if(!O){
            O=window.__hubTzOrig={
              dtf:Intl.DateTimeFormat,
              offset:Date.prototype.getTimezoneOffset,
              toString:Date.prototype.toString,
              toDateString:Date.prototype.toDateString,
              toTimeString:Date.prototype.toTimeString,
              toLocaleString:Date.prototype.toLocaleString,
              toLocaleDateString:Date.prototype.toLocaleDateString,
              toLocaleTimeString:Date.prototype.toLocaleTimeString
            };
          }
          window.__hubTz=zone;
          var Orig=O.dtf;
          function Hub(locales,options){
            options=Object.assign({},options||{});
            options.timeZone=zone;
            return new Orig(locales,options);
          }
          Hub.prototype=Orig.prototype;
          Hub.supportedLocalesOf=Orig.supportedLocalesOf.bind(Orig);
          Intl.DateTimeFormat=Hub;
          function parts(date,extra){
            var p={};
            var opts={timeZone:zone,hourCycle:'h23',year:'numeric',
              month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',
              second:'2-digit',weekday:'short'};
            if(extra) for(var k in extra) opts[k]=extra[k];
            new Orig('en-US',opts).formatToParts(date)
              .forEach(function(x){p[x.type]=x.value;});
            return p;
          }
          function offsetMinutes(date){
            if(isNaN(date.getTime())) return NaN;
            var p=parts(date);
            var asUTC=Date.UTC(+p.year,+p.month-1,+p.day,
              (+p.hour)%24,+p.minute,+p.second);
            return Math.round((date.getTime()-asUTC)/60000);
          }
          Date.prototype.getTimezoneOffset=function(){
            return offsetMinutes(this);
          };
          var MONTHS=['Jan','Feb','Mar','Apr','May','Jun',
                      'Jul','Aug','Sep','Oct','Nov','Dec'];
          function pad(n){ return (n<10?'0':'')+n; }
          function gmt(date){
            var off=-offsetMinutes(date);
            var sign=off<0?'-':'+';
            var abs=Math.abs(off);
            return 'GMT'+sign+pad(Math.floor(abs/60))+pad(abs%60);
          }
          Date.prototype.toDateString=function(){
            if(isNaN(this.getTime())) return 'Invalid Date';
            var p=parts(this);
            return p.weekday+' '+MONTHS[+p.month-1]+' '+p.day+' '+p.year;
          };
          Date.prototype.toTimeString=function(){
            if(isNaN(this.getTime())) return 'Invalid Date';
            var p=parts(this);
            return pad((+p.hour)%24)+':'+p.minute+':'+p.second+
              ' '+gmt(this)+' ('+zone+')';
          };
          Date.prototype.toString=function(){
            if(isNaN(this.getTime())) return 'Invalid Date';
            return this.toDateString()+' '+this.toTimeString();
          };
          function locale(orig){
            return function(locales,options){
              options=Object.assign({},options||{});
              if(!options.timeZone) options.timeZone=zone;
              return orig.call(this,locales,options);
            };
          }
          Date.prototype.toLocaleString=locale(O.toLocaleString);
          Date.prototype.toLocaleDateString=locale(O.toLocaleDateString);
          Date.prototype.toLocaleTimeString=locale(O.toLocaleTimeString);
          return 'ok';
        })('$zone')
        """.trimIndent()
    }

    /**
     * Injects the timezone override. Call from BOTH
     * WebViewClient.onPageStarted (earliest hook; some page script may
     * already have run — that is the honest limit) and onPageFinished
     * (re-assert after redirects/SPA swaps). createHubWebView does this
     * automatically when a zone/account is passed.
     */
    fun injectTimezone(webView: WebView, zone: String) {
        timezoneScript(zone)?.let { webView.evaluateJavascript(it, null) }
    }

    fun injectStoredTimezone(context: Context, account: HubAccount, webView: WebView) {
        injectTimezone(webView, load(context, account).timezone)
    }

    // ---- 26: E2E-encrypted cookie transfer (password, file/text, no server) ----

    private const val ITERATIONS = 310_000
    private const val AAD_PREFIX = "idm-hub-cookies-v1:"

    private fun cookieManager(account: HubAccount): CookieManager =
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching {
                ProfileStore.getInstance().getOrCreateProfile(account.profileName).cookieManager
            }.getOrDefault(CookieManager.getInstance())
        } else CookieManager.getInstance()

    private fun deriveKey(password: CharArray, salt: ByteArray, kdf: String, iter: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iter, 256)
        try {
            val bytes = SecretKeyFactory.getInstance(kdf).generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES").also { bytes.fill(0) }
        } finally {
            spec.clearPassword()
        }
    }

    private fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    // ---- 26a: pasted cookie import with attributes ----

    private val COOKIE_NAME_RE = Regex("^[!#\$%&'*+\\-.^_`|~0-9A-Za-z]+$")
    private val COOKIE_ATTRS = setOf(
        "domain", "path", "expires", "max-age", "secure", "httponly",
        "samesite", "partitioned"
    )

    private fun parseCookieExpiry(text: String): Long? {
        val value = text.trim()
        val formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd-MMM-yyyy HH:mm:ss zzz",
            "EEE, dd MMM yy HH:mm:ss zzz",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (pattern in formats) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(value)
            }.getOrNull()
            if (parsed != null) return parsed.time / 1000
        }
        return value.toLongOrNull()?.let { if (it > 10_000_000_000L) it / 1000 else it }
    }

    /**
     * Parses pasted cookies in any of three shapes:
     *  - Cookie header: `name=value; name2=value2` (attributes unknown, so
     *    they import as Path=/; Secure on the provider domain),
     *  - Set-Cookie lines (one per line, optional `Set-Cookie:` prefix)
     *    honouring Domain/Path/Expires/Max-Age/Secure/HttpOnly/SameSite,
     *  - Netscape cookies.txt (tab-separated, `#HttpOnly_` supported).
     * Expired, malformed or unsafe entries are skipped and counted, never
     * silently "fixed" beyond the documented SameSite=None/__Secure-/
     * __Host- rules. Pure function: no storage, no logging of values.
     */
    fun parseCookieImport(
        raw: String,
        nowEpochSec: Long = System.currentTimeMillis() / 1000
    ): HubCookieParseResult {
        val cookies = mutableListOf<HubParsedCookie>()
        val warnings = mutableListOf<String>()
        var skipped = 0

        fun add(cookie: HubParsedCookie) {
            var c = cookie
            if (c.name.startsWith("__Secure-", true) && !c.secure) {
                c = c.copy(secure = true)
                warnings += "${c.name}: Secure forced (__Secure- prefix)."
            }
            if (c.name.startsWith("__Host-", true)) {
                if (!c.secure || c.path != "/" || c.domain != null) {
                    warnings += "${c.name}: adjusted to Secure, Path=/, " +
                        "host-only (__Host- rules)."
                }
                c = c.copy(secure = true, path = "/", domain = null)
            }
            if (c.sameSite == "None" && !c.secure) {
                c = c.copy(secure = true)
                warnings += "${c.name}: Secure forced (SameSite=None requires it)."
            }
            val expires = c.expiresEpochSec
            if (expires != null && expires <= nowEpochSec) {
                skipped++
                warnings += "${c.name}: already expired, skipped."
                return
            }
            cookies += c
        }

        fun validNameValue(name: String, value: String): Pair<String, String>? {
            val n = name.trim()
            var v = value.trim()
            if (v.length >= 2 && v.first() == '"' && v.last() == '"') {
                v = v.substring(1, v.length - 1)
            }
            if (!COOKIE_NAME_RE.matches(n)) {
                skipped++; warnings += "Skipped a cookie with an invalid name."
                return null
            }
            if (v.any { it == ';' || it.code < 0x20 || it.code == 0x7F }) {
                skipped++; warnings += "$n: value contains illegal characters, skipped."
                return null
            }
            return n to v
        }

        fun validDomain(rawDomain: String, cookieName: String): String? {
            val domain = rawDomain.trim().removePrefix(".").lowercase()
            val ok = domain == "localhost" ||
                (domain.contains('.') && HOSTNAME_RE.matches(domain)) ||
                isIpv4(domain)
            if (!ok) {
                skipped++
                warnings += "$cookieName: invalid Domain \"$rawDomain\", skipped."
                return null
            }
            return domain
        }

        for (rawLine in raw.lines()) {
            var line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#") && !line.startsWith("#HttpOnly_", true)) continue

            // Netscape cookies.txt: domain flag path secure expiry name value
            val tabs = line.split('\t')
            if (tabs.size >= 7) {
                val httpOnly = tabs[0].startsWith("#HttpOnly_", true)
                val domainText = tabs[0].removePrefix("#HttpOnly_")
                    .removePrefix("#httponly_")
                val nv = validNameValue(tabs[5], tabs.drop(6).joinToString("\t"))
                    ?: continue
                val domain = validDomain(domainText, nv.first) ?: continue
                val expiry = tabs[4].trim().toLongOrNull()?.takeIf { it > 0 }
                add(
                    HubParsedCookie(
                        name = nv.first, value = nv.second, domain = domain,
                        path = tabs[2].trim().takeIf { it.startsWith("/") } ?: "/",
                        secure = tabs[3].trim().equals("TRUE", true),
                        httpOnly = httpOnly, expiresEpochSec = expiry
                    )
                )
                continue
            }

            if (line.startsWith("Set-Cookie:", true)) {
                line = line.substringAfter(':').trim()
            }
            val segments = line.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            if (segments.isEmpty()) continue
            val isSetCookie = segments.drop(1).any { segment ->
                segment.substringBefore('=').trim().lowercase() in COOKIE_ATTRS
            }
            if (!isSetCookie) {
                // Cookie header: every segment is a name=value pair.
                for (segment in segments) {
                    if (!segment.contains('=')) {
                        skipped++
                        warnings += "Skipped \"$segment\" (not name=value)."
                        continue
                    }
                    val nv = validNameValue(
                        segment.substringBefore('='), segment.substringAfter('=')
                    ) ?: continue
                    add(HubParsedCookie(nv.first, nv.second))
                }
                continue
            }

            // Set-Cookie: first segment is the pair, the rest attributes.
            val first = segments.first()
            if (!first.contains('=')) {
                skipped++; warnings += "Skipped a Set-Cookie line with no name=value."
                continue
            }
            val nv = validNameValue(
                first.substringBefore('='), first.substringAfter('=')
            ) ?: continue
            var domain: String? = null
            var path = "/"
            var secure = false
            var httpOnly = false
            var sameSite: String? = null
            var expires: Long? = null
            var maxAge: Long? = null
            var bad = false
            for (segment in segments.drop(1)) {
                val attr = segment.substringBefore('=').trim().lowercase()
                val attrValue = segment.substringAfter('=', "").trim()
                when (attr) {
                    "domain" -> {
                        domain = validDomain(attrValue, nv.first)
                        if (domain == null) bad = true
                    }
                    "path" -> if (attrValue.startsWith("/") &&
                        attrValue.none { it.code < 0x20 || it == ';' }
                    ) path = attrValue else warnings +=
                        "${nv.first}: invalid Path ignored, using /."
                    "secure" -> secure = true
                    "httponly" -> httpOnly = true
                    "expires" -> {
                        expires = parseCookieExpiry(attrValue)
                        if (expires == null) warnings +=
                            "${nv.first}: unparseable Expires ignored (session cookie)."
                    }
                    "max-age" -> {
                        maxAge = attrValue.toLongOrNull()
                        if (maxAge == null) warnings +=
                            "${nv.first}: unparseable Max-Age ignored."
                    }
                    "samesite" -> sameSite = when (attrValue.lowercase()) {
                        "lax" -> "Lax"; "strict" -> "Strict"; "none" -> "None"
                        else -> {
                            warnings += "${nv.first}: invalid SameSite " +
                                "\"$attrValue\" dropped."
                            null
                        }
                    }
                    "partitioned" -> warnings +=
                        "${nv.first}: Partitioned (CHIPS) is not supported by " +
                        "WebView CookieManager; attribute dropped."
                    else -> warnings += "${nv.first}: unknown attribute " +
                        "\"$attr\" ignored."
                }
            }
            if (bad) continue
            // Max-Age wins over Expires (RFC 6265); <= 0 means delete/expired.
            val maxAgeValue = maxAge
            val effectiveExpiry = if (maxAgeValue != null) {
                nowEpochSec + maxAgeValue
            } else {
                expires
            }
            add(
                HubParsedCookie(
                    name = nv.first, value = nv.second, domain = domain,
                    path = path, secure = secure, httpOnly = httpOnly,
                    sameSite = sameSite, expiresEpochSec = effectiveExpiry
                )
            )
        }
        return HubCookieParseResult(cookies, skipped, warnings)
    }

    /** Set-Cookie string for CookieManager.setCookie, attributes included. */
    fun hubCookieSetString(cookie: HubParsedCookie): String = buildString {
        append(cookie.name).append('=').append(cookie.value)
        append("; Path=").append(cookie.path)
        cookie.domain?.let { append("; Domain=").append(it) }
        cookie.expiresEpochSec?.let { epoch ->
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            format.timeZone = TimeZone.getTimeZone("UTC")
            append("; Expires=").append(format.format(java.util.Date(epoch * 1000)))
        }
        if (cookie.secure) append("; Secure")
        if (cookie.httpOnly) append("; HttpOnly")
        cookie.sameSite?.let { append("; SameSite=").append(it) }
    }

    /**
     * Writes parsed cookies into [account]'s own profile. A cookie with a
     * Domain is set against https://domain/ (CookieManager silently drops
     * a Domain that does not match the URL host); host-only cookies go to
     * the provider URL. Values are never stored or logged by IDM.
     */
    fun importPastedCookies(account: HubAccount, raw: String): HubCookieImportResult {
        val parsed = parseCookieImport(raw)
        val manager = cookieManager(account)
        parsed.cookies.forEach { cookie ->
            val target = cookie.domain?.let { "https://$it${cookie.path}" }
                ?: account.provider.url
            manager.setCookie(target, hubCookieSetString(cookie))
        }
        if (parsed.cookies.isNotEmpty()) manager.flush()
        return HubCookieImportResult(parsed.cookies.size, parsed.skipped, parsed.warnings)
    }

    /**
     * Encrypts this account's cookies for its provider URL with [password]
     * (PBKDF2-HMAC-SHA256, AES-256-GCM). Only name=value pairs are available
     * from CookieManager — attributes and other-domain cookies are NOT in
     * the export. The password is used once and wiped, never stored.
     * Returns the envelope text, or throws with a user-readable message.
     */
    fun exportCookiesEncrypted(account: HubAccount, password: CharArray): String {
        try {
            require(password.size >= 8) { "Use a password of at least 8 characters." }
            val cookies = cookieManager(account).getCookie(account.provider.url)
            require(!cookies.isNullOrBlank()) {
                "No cookies found for ${account.provider.url}. " +
                    "Open the account and sign in first."
            }
            // Structured list alongside the legacy header string, so import
            // does not have to re-split values that contain '='. Attributes
            // stay honestly unknown: getCookie never exposes them.
            val cookieList = JSONArray()
            parseCookieImport(cookies).cookies.forEach { cookie ->
                cookieList.put(
                    JSONObject().put("name", cookie.name).put("value", cookie.value)
                )
            }
            val plain = JSONObject()
                .put("providerId", account.providerId)
                .put("url", account.provider.url)
                .put("exportedAt", System.currentTimeMillis())
                .put("attrsKnown", false)
                .put("cookieList", cookieList)
                .put("cookies", cookies).toString().toByteArray(Charsets.UTF_8)
            val random = SecureRandom()
            val salt = ByteArray(16).also(random::nextBytes)
            val iv = ByteArray(12).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                deriveKey(password, salt, "PBKDF2WithHmacSHA256", ITERATIONS),
                GCMParameterSpec(128, iv)
            )
            cipher.updateAAD((AAD_PREFIX + account.providerId).toByteArray(Charsets.UTF_8))
            val ct = cipher.doFinal(plain)
            plain.fill(0)
            return JSONObject()
                .put("v", 1).put("kind", "idm-hub-cookies")
                .put("providerId", account.providerId)
                .put("kdf", "PBKDF2WithHmacSHA256").put("iter", ITERATIONS)
                .put("salt", b64(salt)).put("iv", b64(iv)).put("ct", b64(ct))
                .toString()
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Decrypts an envelope into [account]'s own profile. Refuses a provider
     * mismatch. Cookies return as Path=/; Secure on the provider domain
     * (original attributes were never exported). Returns cookie count.
     */
    fun importCookiesEncrypted(account: HubAccount, envelope: String, password: CharArray): Int {
        try {
            val o = JSONObject(envelope.trim())
            require(o.optString("kind") == "idm-hub-cookies" && o.optInt("v") == 1) {
                "This is not an IDM encrypted cookie export."
            }
            require(o.optString("providerId") == account.providerId) {
                "Export is for a different provider; import it into a " +
                    "${o.optString("providerId")} account."
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(
                    password,
                    Base64.decode(o.getString("salt"), Base64.NO_WRAP),
                    o.optString("kdf", "PBKDF2WithHmacSHA256"),
                    o.optInt("iter", ITERATIONS)
                ),
                GCMParameterSpec(128, Base64.decode(o.getString("iv"), Base64.NO_WRAP))
            )
            cipher.updateAAD((AAD_PREFIX + account.providerId).toByteArray(Charsets.UTF_8))
            val plain = try {
                cipher.doFinal(Base64.decode(o.getString("ct"), Base64.NO_WRAP))
            } catch (e: Exception) {
                throw IllegalArgumentException("Wrong password or damaged export.")
            }
            val data = JSONObject(String(plain, Charsets.UTF_8))
            plain.fill(0)
            require(data.optString("providerId") == account.providerId) {
                "Export is for a different provider."
            }
            val manager = cookieManager(account)
            val list = data.optJSONArray("cookieList")
            val parsedCookies = if (list != null && list.length() > 0) {
                List(list.length()) { i ->
                    val entry = list.getJSONObject(i)
                    HubParsedCookie(
                        entry.getString("name"), entry.getString("value")
                    )
                }.filter { COOKIE_NAME_RE.matches(it.name) }
            } else {
                // Legacy exports: only the header string was stored.
                parseCookieImport(data.optString("cookies")).cookies
            }
            require(parsedCookies.isNotEmpty()) { "Export contains no cookies." }
            parsedCookies.forEach { cookie ->
                manager.setCookie(account.provider.url, hubCookieSetString(cookie))
            }
            manager.flush()
            return parsedCookies.size
        } finally {
            password.fill('\u0000')
        }
    }
}

/**
 * Per-account advanced UI. Wire-in: show under the account row / in its
 * settings. Applying a proxy here affects all accounts immediately (see
 * warning text); stored settings also apply when the account next opens.
 */
@Composable
fun HubAdvancedSection(account: HubAccount) {
    val context = LocalContext.current
    var settings by remember(account.id) { mutableStateOf(HubAdvanced.load(context, account)) }
    var proxyText by remember(account.id) { mutableStateOf(settings.proxyRule) }
    var bypassText by remember(account.id) { mutableStateOf(settings.bypassRules) }
    var status by remember(account.id) { mutableStateOf("") }
    var tzDialog by remember(account.id) { mutableStateOf(false) }
    var cookieDialog by remember(account.id) { mutableStateOf(false) }
    var expanded by remember(account.id) { mutableStateOf(false) }

    // UI UX Pro Max quick-reference applied: progressive disclosure (summary
    // first, complex options on tap), one primary action per section,
    // visible labels + helper/error text near fields, status as text (never
    // colour alone), Material semantic colours, 48dp default touch targets.
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Advanced — ${account.name.ifBlank { account.provider.name }}",
                    fontWeight = FontWeight.SemiBold)
                Text(
                    "Proxy: " + settings.proxyRule.ifEmpty { "off" } +
                        "  •  Timezone: " + settings.timezone.ifEmpty { "device" } +
                        "  •  Cookie transfer: encrypted"
                )
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Hide" else "Show")
            }
        }
        if (!expanded) {
            if (status.isNotBlank()) Text(status)
            return@Column
        }
        Spacer(Modifier.height(8.dp))

        // 23 proxy
        Text("Proxy (global, not per-account)", fontWeight = FontWeight.SemiBold)
        WarningText(
            "Android WebView has ONE proxy for the whole app. This account's " +
                "proxy is applied when the account opens, but while it is on it " +
                "affects ALL accounts, and in Compare view the last one applied " +
                "wins. Opening an account with no proxy clears it." +
                if (HubAdvanced.proxySupported()) ""
                else " This phone's WebView does not support proxy override."
        )
        OutlinedTextField(
            value = proxyText, onValueChange = { proxyText = it },
            label = { Text("socks5://host:1080 or http://host:8080 (empty = none)") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        HubAdvanced.validateProxyRule(proxyText)?.let {
            if (proxyText.isNotBlank()) Text(it, color = MaterialTheme.colorScheme.error)
        }
        OutlinedTextField(
            value = bypassText, onValueChange = { bypassText = it },
            label = { Text("Bypass hosts, comma separated (optional)") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        HubAdvanced.validateBypassRules(bypassText)?.let {
            if (bypassText.isNotBlank()) Text(it, color = MaterialTheme.colorScheme.error)
        }
        Row {
            Button(onClick = {
                val next = settings.copy(
                    proxyRule = proxyText.trim(), bypassRules = bypassText.trim()
                )
                val error = HubAdvanced.validateProxyRule(next.proxyRule)
                    ?: HubAdvanced.validateBypassRules(next.bypassRules)
                if (error != null) status = error else {
                    settings = next
                    HubAdvanced.save(context, account, next)
                    HubAdvanced.applyProxy(next) { status = it }
                }
            }) { Text("Save + apply now") }
            TextButton(onClick = {
                proxyText = ""; bypassText = ""
                settings = settings.copy(proxyRule = "", bypassRules = "")
                HubAdvanced.save(context, account, settings)
                HubAdvanced.clearProxy { status = it }
            }) { Text("Clear proxy (all accounts)") }
        }
        TextButton(
            enabled = proxyText.isNotBlank() &&
                HubAdvanced.validateProxyRule(proxyText) == null,
            onClick = {
                status = "Testing proxy (connecting to the provider host through it)..."
                val targetHost = runCatching {
                    URI(account.provider.url).host
                }.getOrNull() ?: account.provider.url
                HubAdvanced.testProxy(
                    settings.copy(proxyRule = proxyText.trim()), targetHost
                ) { status = it }
            }
        ) { Text("Test proxy connection") }
        Spacer(Modifier.height(8.dp))

        // 24 timezone
        Text("Timezone (EXPERIMENTAL, partial)", fontWeight = FontWeight.SemiBold)
        Text(
            "JS override only, injected as early as WebView allows and " +
                "re-asserted after load: pages see the chosen zone in Intl, " +
                "Date offset, Date strings and locale formatting, but the " +
                "server still sees your real IP timezone and workers / " +
                "scripts that ran before injection will still see the " +
                "device zone. Applies on next page load of this account."
        )
        Row {
            Text(
                "Current: " + settings.timezone.ifEmpty { "device default" },
                Modifier.weight(1f)
            )
            TextButton(onClick = { tzDialog = true }) { Text("Change") }
        }
        Spacer(Modifier.height(8.dp))

        // 26 encrypted cookie transfer
        Text("Encrypted cookie transfer", fontWeight = FontWeight.SemiBold)
        WarningText(
            "Export this account's cookies encrypted with your password " +
                "(PBKDF2 + AES-GCM), move the text/file yourself, import on " +
                "the other device. Never plaintext, never a server, password " +
                "never stored. WARNING: cookies are a live sign-in — anyone " +
                "with the export AND password can act as you. Only " +
                "name=value pairs for ${account.provider.url} are exported; " +
                "cookie attributes and other-domain sign-in cookies are " +
                "missing, so some providers may not accept the import. " +
                "(Pasted import from the account's Cookies button does " +
                "honour Domain/Path/Expires/Secure/HttpOnly/SameSite when " +
                "you paste Set-Cookie lines or a cookies.txt.)"
        )
        Button(onClick = { cookieDialog = true }) { Text("Export / import cookies") }
        if (status.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(status)
        }
    }

    if (tzDialog) {
        AlertDialog(
            onDismissRequest = { tzDialog = false },
            title = { Text("Timezone (experimental)") },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    TextButton(onClick = {
                        settings = settings.copy(timezone = "")
                        HubAdvanced.save(context, account, settings)
                        tzDialog = false
                    }) { Text("Device default (off)") }
                    HubAdvanced.TIMEZONES.forEach { zone ->
                        TextButton(onClick = {
                            settings = settings.copy(timezone = zone)
                            HubAdvanced.save(context, account, settings)
                            status = "Timezone $zone saved for this account " +
                                "(experimental, next page load)."
                            tzDialog = false
                        }) { Text(zone) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { tzDialog = false }) { Text("Cancel") } }
        )
    }

    if (cookieDialog) {
        CookieTransferDialog(account, onClose = { cookieDialog = false }) { status = it }
    }
}

@Composable
private fun WarningText(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Text("Warning: $text", Modifier.padding(12.dp))
    }
}

@Composable
private fun CookieTransferDialog(
    account: HubAccount,
    onClose: () -> Unit,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    var password by remember(account.id) { mutableStateOf("") }
    var envelope by remember(account.id) { mutableStateOf("") }
    var busy by remember(account.id) { mutableStateOf(false) }
    var showPassword by remember(account.id) { mutableStateOf(false) }
    var message by remember(account.id) { mutableStateOf("") }

    // work returns (message, newEnvelope or null to keep); state changes
    // happen back on the main thread. The captured password CharArray is
    // wiped by the crypto call's finally block.
    fun runCrypto(work: () -> Pair<String, String?>) {
        busy = true; message = "Working..."
        password = ""
        Thread {
            val result = runCatching { work() }
            Handler(Looper.getMainLooper()).post {
                busy = false
                result.onSuccess { (msg, newEnvelope) ->
                    message = msg
                    if (newEnvelope != null) envelope = newEnvelope
                    onStatus(msg)
                }.onFailure { message = it.message ?: "Failed." }
            }
        }.start()
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Encrypted cookies — ${account.provider.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Cookies are a live sign-in. Keep the export and password " +
                        "separate; anyone with both can act as you. The " +
                        "password is never stored — if you forget it, the " +
                        "export cannot be opened."
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    label = { Text("Password (min 8 characters)") },
                    singleLine = true,
                    visualTransformation = if (showPassword)
                        androidx.compose.ui.text.input.VisualTransformation.None
                    else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = { showPassword = !showPassword }) {
                    Text(if (showPassword) "Hide password" else "Show password")
                }
                OutlinedTextField(
                    value = envelope, onValueChange = { envelope = it },
                    label = { Text("Encrypted export text (export fills this; paste here to import)") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 180.dp)
                )
                if (message.isNotBlank()) Text(message)
                Row {
                    TextButton(
                        enabled = !busy && password.length >= 8,
                        onClick = {
                            val pass = password.toCharArray()
                            runCrypto {
                                "Exported encrypted. Copy or share it, then close." to
                                    HubAdvanced.exportCookiesEncrypted(account, pass)
                            }
                        }
                    ) { Text("Export") }
                    TextButton(
                        enabled = !busy && password.isNotEmpty() && envelope.isNotBlank(),
                        onClick = {
                            val pass = password.toCharArray()
                            val text = envelope
                            runCrypto {
                                val n = HubAdvanced.importCookiesEncrypted(account, text, pass)
                                "Imported $n cookies into this account. " +
                                    "Open it to check the sign-in took." to ""
                            }
                        }
                    ) { Text("Import") }
                }
                Row {
                    TextButton(enabled = envelope.isNotBlank(), onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
                            as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("idm-hub-cookies", envelope))
                        message = "Copied. Paste it only where you trust."
                    }) { Text("Copy") }
                    TextButton(enabled = envelope.isNotBlank(), onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, envelope)
                            putExtra(Intent.EXTRA_SUBJECT, "IDM encrypted cookie export")
                        }
                        context.startActivity(Intent.createChooser(send, "Send encrypted export"))
                    }) { Text("Share / save file") }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = { password = ""; envelope = ""; onClose() }) { Text("Close") }
        }
    )
}
