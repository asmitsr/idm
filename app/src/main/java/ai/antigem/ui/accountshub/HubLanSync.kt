package ai.antigem.ui.accountshub

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.security.SecureRandom

/**
 * LAN / text-code sync of hub METADATA ONLY: account names, providers,
 * categories and the notebook/templates. Cookies, sessions, passwords and
 * profile ids are never exported, served or imported — after importing, the
 * user signs in again on each account.
 *
 * QR: [HubQr] renders [HubLanShare.url] with ZXing core
 * (implementation("com.google.zxing:core:3.6.0") must be added with these
 * files). The share link + one-time code are always also shown as large
 * selectable text, so typing/copying works with no camera.
 *
 * Cleartext: the app network security config keeps cleartext OFF for the
 * platform HTTP stacks (res/xml/network_security_config.xml explains why a
 * "private LAN only" config exception is impossible — no CIDR syntax, and
 * the peer address is only known at runtime). The one cleartext case here
 * therefore uses a raw [Socket], gated by [isPrivateLanHost], instead of
 * HttpURLConnection. The copy/paste JSON path always works too.
 */

data class HubImportedAccount(
    val name: String,
    val providerId: String,
    val category: HubCategory
)

data class ParsedHubMetadata(
    val accounts: List<HubImportedAccount>,
    val notebook: String
)

/** Metadata JSON (v2). Compatible with the existing WebDAV export fields. */
fun exportHubMetadata(
    accounts: List<HubAccount>,
    notebook: String,
    categories: Map<String, HubCategory> = emptyMap()
): String {
    val arr = JSONArray()
    accounts.forEach { account ->
        arr.put(
            JSONObject()
                .put("name", account.name)
                .put("providerId", account.providerId)
                .put("category", hubCategoryOf(account, categories).name)
        )
    }
    return JSONObject()
        .put("version", 2)
        .put("accounts", arr)
        .put("notebook", notebook)
        .toString(2)
}

/**
 * Parses metadata JSON. Only name/providerId/category/notebook are read;
 * every other field (including anything cookie- or password-like a sender
 * might add) is ignored. Unknown providers are dropped.
 */
fun parseHubMetadata(raw: String): ParsedHubMetadata? = runCatching {
    val obj = JSONObject(raw.trim())
    val arr = obj.getJSONArray("accounts")
    val accounts = buildList {
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            val providerId = item.optString("providerId")
            if (hubProviderOrNull(providerId) == null) continue
            add(
                HubImportedAccount(
                    name = item.optString("name"),
                    providerId = providerId,
                    category = HubCategory.fromName(item.optString("category"))
                )
            )
        }
    }
    ParsedHubMetadata(accounts, obj.optString("notebook"))
}.getOrNull()

/** First site-local IPv4 address (the Wi-Fi/LAN address), if any. */
fun hubLanIpAddress(): String? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }
        ?.hostAddress
}.getOrNull()

data class HubLanShare(val url: String, val code: String, val port: Int)

/**
 * One-shot LAN HTTP server: serves the metadata payload exactly once to a
 * request carrying the one-time code, then stops. Wrong codes are refused
 * and counted; after 5 wrong tries, or 5 minutes, the server stops itself.
 * The code is the only gate, so share it only with the receiving phone on a
 * network you trust, and stop the server when done.
 */
class HubLanSyncServer(private val payload: String) {
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    val isRunning: Boolean get() = running

    /** Starts serving; returns the share link/code, or null if no LAN address. */
    fun start(onStatus: (String) -> Unit): HubLanShare? {
        stop()
        val ip = hubLanIpAddress() ?: run {
            onStatus("No Wi-Fi/LAN address found. Connect both phones to the same Wi-Fi, or use copy/paste JSON.")
            return null
        }
        val code = "%06d".format(SecureRandom().nextInt(1_000_000))
        // Bind only the LAN interface, not every interface.
        val socket = ServerSocket(0, 5, InetAddress.getByName(ip))
        serverSocket = socket
        running = true
        Thread {
            var wrongTries = 0
            try {
                socket.soTimeout = 5 * 60 * 1000
                while (running) {
                    val client = try {
                        socket.accept()
                    } catch (e: SocketTimeoutException) {
                        onStatus("LAN share timed out and stopped.")
                        break
                    }
                    val served = handleClient(client, code)
                    if (served) {
                        onStatus("Metadata sent once. Server stopped; the code no longer works.")
                        break
                    }
                    wrongTries++
                    if (wrongTries >= 5) {
                        onStatus("Too many wrong codes. Server stopped.")
                        break
                    }
                }
            } catch (e: Exception) {
                if (running) onStatus("LAN share stopped: ${e.message}")
            } finally {
                running = false
                runCatching { socket.close() }
            }
        }.apply { isDaemon = true }.start()
        return HubLanShare(
            url = "http://$ip:${socket.localPort}/sync?code=$code",
            code = code,
            port = socket.localPort
        )
    }

    /** Returns true only when the payload was served (correct code). */
    private fun handleClient(client: Socket, code: String): Boolean {
        client.use { socket ->
            socket.soTimeout = 10_000
            val requestLine = socket.getInputStream().bufferedReader()
                .readLine() ?: return false
            val path = requestLine.split(" ").getOrNull(1) ?: return false
            val givenCode = path.substringAfter("code=", "")
                .substringBefore("&").trim()
            val out = socket.getOutputStream()
            return if (path.startsWith("/sync") && givenCode == code) {
                val body = payload.toByteArray(Charsets.UTF_8)
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                        .toByteArray()
                )
                out.write(body)
                out.flush()
                true
            } else {
                val body = "Forbidden".toByteArray()
                out.write(
                    ("HTTP/1.1 403 Forbidden\r\nContent-Length: ${body.size}\r\n" +
                        "Connection: close\r\n\r\n").toByteArray()
                )
                out.write(body)
                out.flush()
                false
            }
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
    }
}

/**
 * Strict private-LAN host check: localhost, or a dotted-quad IPv4 literal in
 * 10/8, 172.16/12, 192.168/16 or 127/8 with every octet in 0..255. Hostnames
 * that merely start with digits (e.g. "192.168.example.com") are rejected —
 * only IP literals pass, so DNS cannot redirect the fetch off the LAN.
 */
fun isPrivateLanHost(host: String): Boolean {
    if (host.equals("localhost", ignoreCase = true)) return true
    val parts = host.split(".")
    if (parts.size != 4) return false
    val octets = parts.map { part ->
        if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) {
            return false
        }
        part.toInt().also { if (it > 255) return false }
    }
    return octets[0] == 10 || octets[0] == 127 ||
        (octets[0] == 172 && octets[1] in 16..31) ||
        (octets[0] == 192 && octets[1] == 168)
}

private const val MAX_METADATA_BYTES = 1_000_000

private fun readCapped(input: InputStream, limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() <= limit) {
        val read = input.read(buffer)
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    require(out.size() <= limit) { "Metadata response is too large." }
    return out.toByteArray()
}

/**
 * Fetches metadata from a LAN share link. Plain http is accepted only for
 * private/LAN hosts (see [isPrivateLanHost]) and is fetched over a raw
 * socket, because the network security config rightly blocks cleartext in
 * the platform HTTP stacks and cannot express a private-range exception.
 * Https goes through HttpURLConnection with redirects disabled.
 */
fun fetchHubMetadata(url: String): Result<String> = runCatching {
    val parsed = URL(url.trim())
    val host = parsed.host.orEmpty()
    val isPrivate = isPrivateLanHost(host)
    require(parsed.protocol == "https" || (parsed.protocol == "http" && isPrivate)) {
        "Only https, or http to a private LAN address, is allowed."
    }
    if (parsed.protocol == "https") {
        val conn = parsed.openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = false
        val code = conn.responseCode
        check(code in 200..299) { "Server replied HTTP $code (wrong or used code?)." }
        return@runCatching readCapped(conn.inputStream, MAX_METADATA_BYTES)
            .toString(Charsets.UTF_8)
    }
    val port = if (parsed.port > 0) parsed.port else 80
    val path = parsed.file.ifEmpty { "/" }
    Socket().use { socket ->
        socket.connect(InetSocketAddress(host, port), 10_000)
        socket.soTimeout = 10_000
        socket.getOutputStream().write(
            ("GET $path HTTP/1.1\r\nHost: $host:$port\r\n" +
                "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8)
        )
        val input = socket.getInputStream().buffered()
        val statusLine = input.readLineUtf8()
            ?: error("Empty reply from the other phone.")
        val code = statusLine.split(" ").getOrNull(1)?.toIntOrNull()
        check(code in 200..299) {
            "Server replied ${code ?: statusLine} (wrong or used code?)."
        }
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = input.readLineUtf8() ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] =
                    line.substring(colon + 1).trim()
            }
        }
        val body = when {
            headers["transfer-encoding"]?.contains("chunked", true) == true ->
                readChunked(input)
            else -> {
                val length = headers["content-length"]?.toIntOrNull()
                if (length != null) {
                    require(length <= MAX_METADATA_BYTES) {
                        "Metadata response is too large."
                    }
                    ByteArray(length).also { bytes ->
                        var offset = 0
                        while (offset < length) {
                            val read = input.read(bytes, offset, length - offset)
                            check(read >= 0) {
                                "Connection closed mid-response."
                            }
                            offset += read
                        }
                    }
                } else {
                    readCapped(input, MAX_METADATA_BYTES)
                }
            }
        }
        body.toString(Charsets.UTF_8)
    }
}

/** Reads one CRLF/LF-terminated line as UTF-8, or null at end of stream. */
private fun InputStream.readLineUtf8(): String? {
    val out = java.io.ByteArrayOutputStream()
    while (true) {
        val byte = read()
        if (byte < 0) return if (out.size() == 0) null else out.toString("UTF-8")
        if (byte == '\n'.code) {
            return out.toString("UTF-8").removeSuffix("\r")
        }
        out.write(byte)
        require(out.size() <= 8192) { "Response header line is too long." }
    }
}

private fun readChunked(input: InputStream): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    while (true) {
        val sizeLine = input.readLineUtf8() ?: break
        val size = sizeLine.substringBefore(';').trim().toIntOrNull(16)
            ?: error("Bad chunked response from the other phone.")
        if (size == 0) break
        require(out.size() + size <= MAX_METADATA_BYTES) {
            "Metadata response is too large."
        }
        var remaining = size
        val buffer = ByteArray(8192)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            check(read >= 0) { "Connection closed mid-response." }
            out.write(buffer, 0, read)
            remaining -= read
        }
        input.readLineUtf8() // trailing CRLF after each chunk
    }
    return out.toByteArray()
}

/**
 * Sync section: copy/paste JSON plus one-time-code LAN share.
 * [onImported] receives parsed metadata; the caller creates fresh accounts
 * (new profile ids) and applies categories — sessions never transfer.
 */
@Composable
fun HubLanSyncSection(
    accounts: List<HubAccount>,
    notebook: String,
    categories: Map<String, HubCategory> = emptyMap(),
    modifier: Modifier = Modifier,
    onImported: (ParsedHubMetadata) -> Unit
) {
    val context = LocalContext.current
    var status by remember { mutableStateOf("") }
    var importText by remember { mutableStateOf("") }
    var fetchUrl by remember { mutableStateOf("") }
    var share by remember { mutableStateOf<HubLanShare?>(null) }
    var activeServer by remember { mutableStateOf<HubLanSyncServer?>(null) }

    DisposableEffect(Unit) {
        onDispose { activeServer?.stop() }
    }

    Column(modifier.fillMaxWidth()) {
        Text(
            "Sync to another phone (metadata only)",
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Copies account names, providers, categories and notebook only. " +
                "Never cookies, sessions or passwords — sign in again on the " +
                "other phone."
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Button(onClick = {
                val clipboard = context.getSystemService(
                    Context.CLIPBOARD_SERVICE
                ) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                        "accounts-hub",
                        exportHubMetadata(accounts, notebook, categories)
                    )
                )
                status = "Metadata JSON copied. It has no cookies or passwords."
            }) { Text("Copy export JSON") }
            TextButton(onClick = {
                activeServer?.stop()
                val fresh = HubLanSyncServer(
                    exportHubMetadata(accounts, notebook, categories)
                )
                activeServer = fresh
                share = fresh.start { message ->
                    android.os.Handler(android.os.Looper.getMainLooper())
                        .post { status = message }
                }
                if (share != null) {
                    status = "LAN share is on. On the other phone (same Wi-Fi) " +
                        "paste the link below. It works once, then stops."
                }
            }) { Text("Start LAN share") }
            if (share != null) {
                TextButton(onClick = {
                    activeServer?.stop()
                    share = null
                    status = "LAN share stopped."
                }) { Text("Stop") }
            }
        }
        share?.let { current ->
            Spacer(Modifier.height(4.dp))
            Text("One-time code", style = MaterialTheme.typography.labelMedium)
            SelectionContainer {
                Text(
                    current.code,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                "Scan with the other phone, or type/copy the link below:",
                style = MaterialTheme.typography.labelMedium
            )
            HubQr(current.url, Modifier.padding(vertical = 8.dp))
            SelectionContainer {
                Text(current.url, Modifier.padding(vertical = 4.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = fetchUrl,
            onValueChange = { fetchUrl = it },
            label = { Text("LAN share link from the other phone") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Button(
                enabled = fetchUrl.isNotBlank(),
                onClick = {
                    status = "Fetching..."
                    Thread {
                        val result = fetchHubMetadata(fetchUrl)
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            val parsed = result.getOrNull()
                                ?.let { parseHubMetadata(it) }
                            if (parsed == null) {
                                status = "Fetch failed: " +
                                    (result.exceptionOrNull()?.message
                                        ?: "not valid metadata")
                            } else {
                                onImported(parsed)
                                status = "Imported ${parsed.accounts.size} " +
                                    "account(s). Sign in again on each one."
                            }
                        }
                    }.start()
                }
            ) { Text("Fetch and import") }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = importText,
            onValueChange = { importText = it },
            label = { Text("Or paste metadata JSON here") },
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Button(
                enabled = importText.isNotBlank(),
                onClick = {
                    val parsed = parseHubMetadata(importText)
                    if (parsed == null) {
                        status = "That is not valid hub metadata JSON."
                    } else {
                        onImported(parsed)
                        importText = ""
                        status = "Imported ${parsed.accounts.size} account(s). " +
                            "Sign in again on each one."
                    }
                }
            ) { Text("Import pasted JSON") }
        }
        if (status.isNotBlank()) Text(status)
    }
}
