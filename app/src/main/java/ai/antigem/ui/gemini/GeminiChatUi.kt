package ai.antigem.ui.gemini

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ai.antigem.data.agent.gemini.GeminiChatBackend
import ai.antigem.data.agent.gemini.GeminiState
import ai.antigem.data.agent.gemini.options
import ai.antigem.data.agent.gemini.title
import ai.antigem.i18n.L

/** The tool-permission request Gemini CLI is waiting on, with its own options as buttons. */
@Composable
fun GeminiApprovalPanel(backend: GeminiChatBackend) {
    val pending by backend.pendingPermissions.collectAsState()
    val request = pending.firstOrNull() ?: return
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(L.gemini.chat.permissionTitle, style = MaterialTheme.typography.titleSmall)
            Text(request.title(), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                request.options().forEach { (optionId, name, kind) ->
                    if (kind.startsWith("allow")) {
                        Button(onClick = { backend.answerPermission(request.key, optionId) }) {
                            Text(name.ifBlank { L.gemini.chat.allow })
                        }
                    } else {
                        OutlinedButton(onClick = { backend.answerPermission(request.key, optionId) }) {
                            Text(name.ifBlank { L.gemini.chat.reject })
                        }
                    }
                }
                if (request.options().isEmpty()) {
                    OutlinedButton(onClick = { backend.answerPermission(request.key, null) }) {
                        Text(L.common.cancel)
                    }
                }
            }
        }
    }
}

/** Shown on an empty Gemini CLI chat while it still needs installing or a key. */
@Composable
fun GeminiSetupCard(backend: GeminiChatBackend, onOpenSettings: () -> Unit) {
    val state by backend.state.collectAsState()
    if (state == GeminiState.READY || state == GeminiState.CHECKING) return
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(L.common.geminiCli, style = MaterialTheme.typography.titleSmall)
            Text(
                when (state) {
                    GeminiState.NOT_INSTALLED -> L.gemini.settings.notInstalled
                    GeminiState.NO_KEY -> L.gemini.settings.noKey
                    GeminiState.DISABLED -> L.gemini.settings.disabled
                    else -> L.gemini.settings.unavailable
                },
                style = MaterialTheme.typography.bodyMedium
            )
            Button(onClick = onOpenSettings) { Text(L.gemini.chat.openSettings) }
        }
    }
}
