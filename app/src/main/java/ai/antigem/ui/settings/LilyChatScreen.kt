package ai.antigem.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.i18n.L
import ai.antigem.ui.settings.search.SearchableSetting
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class LilyMessage(val text: String, val fromUser: Boolean)

/**
 * Settings → Lily: a small chat with Lily, the assistant served by her public Worker.
 * No key is needed; each message is one POST and the reply is shown as it comes back.
 * The chat lives only on this page: leaving it clears the messages.
 */
@Composable
fun LilyChatScreen() {
    val messages = remember { mutableStateListOf(LilyMessage(L.lily.greeting, fromUser = false)) }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || sending) return
        input = ""
        messages.add(LilyMessage(text, fromUser = true))
        sending = true
        scope.launch {
            val reply = runCatching { withContext(Dispatchers.IO) { askLily(text) } }
                .getOrElse { L.lily.error }
            messages.add(LilyMessage(reply, fromUser = false))
            sending = false
            if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(L.lily.subtitle, fontSize = 12.5.sp, lineHeight = 17.sp, color = muted)
        Spacer(Modifier.height(8.dp))
        SearchableSetting(
            SettingsSection.LILY, L.lily.clearChat,
            hint = L.lily.clearChatHint, keywords = "lily chat clear reset"
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(L.lily.clearChat, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = {
                        messages.clear()
                        messages.add(LilyMessage(L.lily.greeting, fromUser = false))
                    },
                    enabled = !sending && messages.size > 1
                ) { Text(L.common.clear) }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages) { message ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (message.fromUser) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(0.85f)
                    ) {
                        SelectionContainer {
                            Text(
                                message.text,
                                fontSize = 14.sp, lineHeight = 19.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }
            if (sending) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(L.lily.thinking, fontSize = 12.5.sp, color = muted)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(L.lily.messageHint) },
                maxLines = 4,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { send() }, enabled = !sending && input.isNotBlank()) {
                Text(L.common.send)
            }
        }
    }
}

/** One message to Lily's Worker: POST {"message": …} and read its {"reply": …} back. */
private fun askLily(text: String): String {
    val connection = URL("https://lily-autoreply.asmitsr.workers.dev/reply")
        .openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(JSONObject().put("message", text).toString().toByteArray()) }
        val body = (if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        val json = runCatching { JSONObject(body) }.getOrNull()
        // The Worker answers {"reply": …}; text/response are read too, in case its shape ever changes.
        val reply = listOf("reply", "text", "response")
            .firstNotNullOfOrNull { key -> json?.optString(key)?.takeIf { it.isNotBlank() } }
        return reply ?: throw IllegalStateException("Empty reply")
    } finally {
        connection.disconnect()
    }
}
