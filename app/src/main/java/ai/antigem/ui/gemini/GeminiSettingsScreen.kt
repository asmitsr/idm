package ai.antigem.ui.gemini

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.agent.gemini.GeminiBridgeClient
import ai.antigem.data.agent.gemini.GeminiChatBackend
import ai.antigem.data.agent.gemini.GeminiPreferences
import ai.antigem.data.agent.gemini.GeminiState
import ai.antigem.i18n.L
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.search.SearchableSetting
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Settings → Gemini CLI: install / update / remove, the API key (sent to the bridge once, never
 * read back), model, and whether tool calls ask first.
 */
@Composable
fun GeminiSettingsScreen(backend: GeminiChatBackend, client: GeminiBridgeClient = GeminiBridgeClient()) {
    val state by backend.state.collectAsState()
    val status by backend.status.collectAsState()
    val scope = rememberCoroutineScope()
    var apiKey by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { backend.refresh() }
    // while an install runs, keep the log and state fresh
    LaunchedEffect(status?.job?.running) {
        while (status?.job?.running == true) {
            delay(2000)
            backend.refresh()
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            when (state) {
                GeminiState.READY -> L.gemini.settings.ready(status?.version.orEmpty())
                GeminiState.NOT_INSTALLED -> L.gemini.settings.notInstalled
                GeminiState.NO_KEY -> L.gemini.settings.noKey
                GeminiState.DISABLED -> L.gemini.settings.disabled
                GeminiState.UNAVAILABLE -> L.gemini.settings.unavailable
                GeminiState.CHECKING -> L.gemini.settings.checking
            },
            style = MaterialTheme.typography.bodyMedium
        )
        Text(L.gemini.settings.about, style = MaterialTheme.typography.bodySmall)

        SearchableSetting(SettingsSection.GEMINI, L.gemini.settings.install, hint = L.gemini.settings.installHint, keywords = "gemini cli install update remove npm") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch {
                        notice = client.cli(if (status?.installed == true) "update" else "install")
                            .fold({ null }, { it.message })
                        backend.refresh()
                    }
                }) {
                    Text(if (status?.installed == true) L.gemini.settings.update else L.gemini.settings.install)
                }
                if (status?.installed == true) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            notice = client.cli("remove").fold({ null }, { it.message })
                            backend.refresh()
                        }
                    }) { Text(L.gemini.settings.remove) }
                }
            }
        }
        status?.job?.let { job ->
            if (job.log.isNotBlank()) {
                Text(job.log.takeLast(2000), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }

        SearchableSetting(SettingsSection.GEMINI, L.gemini.settings.apiKey, hint = L.gemini.settings.apiKeyHint, keywords = "gemini api key aistudio") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(if (status?.has_key == true) L.gemini.settings.apiKeySet else L.gemini.settings.apiKey) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = apiKey.isNotBlank(),
                        onClick = {
                            scope.launch {
                                notice = client.saveConfig(apiKey = apiKey).fold({ L.gemini.settings.keySaved }, { it.message })
                                apiKey = ""
                                backend.refresh()
                            }
                        }
                    ) { Text(L.common.save) }
                    if (status?.has_key == true) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                notice = client.saveConfig(clearKey = true).fold({ null }, { it.message })
                                backend.refresh()
                            }
                        }) { Text(L.gemini.settings.removeKey) }
                    }
                }
                Text(L.gemini.settings.apiKeyHint, style = MaterialTheme.typography.bodySmall)
            }
        }

        SearchableSetting(SettingsSection.GEMINI, L.gemini.settings.model, hint = L.gemini.settings.modelHint, keywords = "gemini model pro flash") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(L.gemini.settings.model, style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GeminiPreferences.MODELS.forEach { model ->
                        FilterChip(
                            selected = (status?.model ?: "") == model,
                            onClick = { backend.selectModel(model) },
                            label = { Text(model.ifBlank { L.agent.geminiChatBackend.defaultModel }) }
                        )
                    }
                }
            }
        }

        SearchableSetting(SettingsSection.GEMINI, L.gemini.settings.askBeforeTools, hint = L.gemini.settings.askBeforeToolsHint, keywords = "gemini approval permission tools yolo") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(L.gemini.settings.askBeforeTools, style = MaterialTheme.typography.titleSmall)
                    Text(L.gemini.settings.askBeforeToolsHint, style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = (status?.approval ?: "ask") == "ask",
                    onCheckedChange = { ask ->
                        scope.launch {
                            notice = client.saveConfig(approval = if (ask) "ask" else "auto").fold({ null }, { it.message })
                            backend.refresh()
                        }
                    }
                )
            }
        }

        SearchableSetting(SettingsSection.GEMINI, L.gemini.settings.server, hint = L.gemini.settings.serverHint, keywords = "gemini restart stop server") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    scope.launch {
                        notice = client.control("restart").fold({ null }, { it.message })
                        backend.refresh()
                    }
                }) { Text(L.common.restart) }
                OutlinedButton(onClick = {
                    scope.launch {
                        notice = client.control("stop").fold({ null }, { it.message })
                        backend.refresh()
                    }
                }) { Text(L.common.stop) }
            }
        }

        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        status?.logs?.takeLast(12)?.takeIf { it.isNotEmpty() }?.let { logs ->
            Text(logs.joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
    }
}
