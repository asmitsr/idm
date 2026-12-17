package ai.antigem.ui.agents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.i18n.L
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.ui.claude.ClaudeCard
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.toggleRowSemantics
import kotlinx.serialization.Serializable
import org.json.JSONObject
import java.util.Locale

/** Bridge answer to `GET /api/<agent>/cli/uninstall-info`. */
@Serializable
data class AgentUninstallInfo(
    val success: Boolean = false,
    val installed: Boolean = false,
    val can_uninstall: Boolean = false,
    val reason: String = "",
    val binary_bytes: Long = 0,
    val binary_paths: List<String> = emptyList(),
    val data_bytes: Long = 0,
    val data_paths: List<String> = emptyList(),
    val method: String = "",
    val error: String? = null
) {
    companion object {
        fun fromJson(o: JSONObject): AgentUninstallInfo {
            fun list(key: String): List<String> {
                val arr = o.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }
            return AgentUninstallInfo(
                success = o.optBoolean("success", false),
                installed = o.optBoolean("installed", false),
                can_uninstall = o.optBoolean("can_uninstall", false),
                reason = o.optString("reason", ""),
                binary_bytes = o.optLong("binary_bytes", 0L),
                binary_paths = list("binary_paths"),
                data_bytes = o.optLong("data_bytes", 0L),
                data_paths = list("data_paths"),
                method = o.optString("method", ""),
                error = o.optString("error").takeIf { it.isNotBlank() }
            )
        }
    }
}

fun formatStorageBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(Locale.US, "%.0f MB", bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> String.format(Locale.US, "%.0f KB", bytes / (1L shl 10).toDouble())
    bytes > 0 -> "$bytes B"
    else -> ""
}

/**
 * Consistent destructive Uninstall card shown at the bottom of each agent's CLI/Server settings page.
 * Hidden in Connect-to-PC mode (those CLIs belong to the PC, not IDM).
 */
@Composable
fun AgentUninstallCard(
    agentName: String,
    jobRunning: Boolean,
    uninstalling: Boolean,
    loadInfo: suspend () -> Result<AgentUninstallInfo>,
    onConfirmUninstall: (deleteData: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    useSurfaceStyle: Boolean = false
) {
    if (AuthPreferences.pcOverride != null) return
    var showDialog by remember { mutableStateOf(false) }

    val content: @Composable () -> Unit = {
        Text(L.common.uninstall, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(4.dp))
        Text(
            L.agents.agentUninstallUi.stopsAgentAndRemovesItsInstalled(agentName),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = { showDialog = true },
                enabled = !jobRunning,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    if (uninstalling) L.agents.agentUninstallUi.uninstalling else L.agents.agentUninstallUi.uninstallAgent(agentName),
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (uninstalling) {
                Spacer(Modifier.width(10.dp))
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (useSurfaceStyle) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
            modifier = modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp)) { content() }
        }
    } else {
        ClaudeCard(modifier) { content() }
    }

    if (showDialog) {
        AgentUninstallDialog(
            agentName = agentName,
            loadInfo = loadInfo,
            onDismiss = { showDialog = false },
            onConfirm = { deleteData ->
                showDialog = false
                onConfirmUninstall(deleteData)
            }
        )
    }
}

/** Confirmation dialog that lazily fetches disk footprint & paths from the bridge before uninstalling. */
@Composable
fun AgentUninstallDialog(
    agentName: String,
    loadInfo: suspend () -> Result<AgentUninstallInfo>,
    onDismiss: () -> Unit,
    onConfirm: (deleteData: Boolean) -> Unit
) {
    var loading by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf<AgentUninstallInfo?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var deleteData by remember { mutableStateOf(false) }
    var confirmPhraseStep by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        loadInfo()
            .onSuccess { res ->
                if (!res.success && !res.error.isNullOrBlank()) loadError = res.error
                else info = res
            }
            .onFailure { loadError = it.message ?: it.javaClass.simpleName }
        loading = false
    }

    if (confirmPhraseStep) {
        AgentUninstallConfirmPhraseDialog(
            agentName = agentName,
            deleteData = deleteData,
            onDismiss = onDismiss,
            onConfirm = { onConfirm(deleteData) }
        )
        return
    }

    val loaded = info
    val blocked = loaded != null && !loaded.can_uninstall

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (blocked) L.agents.agentUninstallUi.cannotUninstallAgent(agentName)
                else L.agents.agentUninstallUi.uninstallAgent2(agentName),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when {
                    loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(L.agents.agentUninstallUi.checkingInstalledFiles, fontSize = 13.sp)
                    }
                    loadError != null -> Text(
                        L.agents.agentUninstallUi.couldNotCheckInstalledFilesError(loadError!!),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    blocked -> Text(
                        loaded.reason.ifBlank { L.agents.agentUninstallUi.cannotUninstallAgent(agentName) },
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    loaded != null -> {
                        val binSize = formatStorageBytes(loaded.binary_bytes)
                        Text(
                            if (binSize.isNotBlank()) L.agents.agentUninstallUi.agentIsStoppedAndItsCli(agentName, binSize)
                            else L.agents.agentUninstallUi.agentIsStoppedAndItsCli2(agentName),
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                        if (loaded.binary_paths.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                loaded.binary_paths.joinToString("\n"),
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                        if (loaded.data_paths.isNotEmpty()) {
                            val dataSize = formatStorageBytes(loaded.data_bytes)
                            val dataPathSummary = loaded.data_paths.joinToString(", ")
                            Spacer(Modifier.height(10.dp))
                            Row(
                                verticalAlignment = Alignment.Top,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .toggleRowSemantics(deleteData, { deleteData = it }, role = Role.Checkbox)
                                    .padding(vertical = 4.dp)
                            ) {
                                Checkbox(
                                    checked = deleteData,
                                    onCheckedChange = { deleteData = it },
                                    modifier = Modifier.mergedIntoRow()
                                )
                                Column(Modifier.padding(top = 2.dp)) {
                                    Text(L.agents.agentUninstallUi.alsoDeleteChatsSettingsAndLogin, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (dataSize.isNotBlank()) "$dataPathSummary ($dataSize)" else dataPathSummary,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            if (deleteData) {
                                Text(
                                    L.agents.agentUninstallUi.thisPermanentlyDeletesYourChatsConfig,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.error
                                )
                            } else {
                                Text(
                                    L.agents.agentUninstallUi.yourChatsSettingsAndLoginsIn(dataPathSummary),
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!loading && loadError == null && loaded != null && loaded.can_uninstall) {
                Button(
                    onClick = { confirmPhraseStep = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = Color.White
                    )
                ) { Text(L.common.continueText) }
            } else if (!loading) {
                TextButton(onClick = onDismiss) { Text(L.common.ok) }
            }
        },
        dismissButton = {
            if (loading || (loadError == null && loaded?.can_uninstall == true)) {
                TextButton(onClick = onDismiss) { Text(L.common.cancel) }
            }
        }
    )
}

@Composable
private fun AgentUninstallConfirmPhraseDialog(
    agentName: String,
    deleteData: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    var phraseInput by remember { mutableStateOf("") }
    val isMatch = phraseInput.trim() == "iknowwhatiamdoing"  // i18n: keep (compared with what the user types)

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = L.agents.agentUninstallUi.confirmUninstallOfAgent(agentName),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() }
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (deleteData) {
                        L.agents.agentUninstallUi.toConfirmUninstallingAgentAndPermanently(agentName)
                    } else {
                        L.agents.agentUninstallUi.toConfirmUninstallingAgentYourChats(agentName)
                    },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = "iknowwhatiamdoing", // typed back and compared: never translated  // i18n: keep (compared with what the user types)
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = ClaudeTerracotta,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                OutlinedTextField(
                    value = phraseInput,
                    onValueChange = { phraseInput = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    isError = phraseInput.isNotEmpty() && !isMatch
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (isMatch) onConfirm() },
                enabled = isMatch,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    disabledContainerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.3f)
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(L.common.uninstall, fontWeight = FontWeight.Bold, color = Color.White)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(L.common.cancel)
            }
        },
        shape = RoundedCornerShape(16.dp),
        containerColor = MaterialTheme.colorScheme.surface
    )
}
