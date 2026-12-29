package ai.antigem.ui.accountshub

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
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
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.net.URLEncoder

/**
 * Bug report: opens the project's GitHub "new issue" page in the browser and
 * can copy a small diagnostics block for pasting into it.
 *
 * The default issue URL is derived from the update URL already shipped in
 * the app (the in-app updater points at the same repository's releases).
 * Pass [issueUrl] to override. Nothing is sent automatically: the user
 * reviews the pre-filled text on GitHub and presses submit themselves.
 * Diagnostics contain no account names, emails, cookies or passwords.
 */
const val HUB_DEFAULT_ISSUE_URL = "https://github.com/asmitsr/idm/issues/new"

/** Non-personal diagnostics only. [appVersion] is supplied by the caller. */
fun hubDiagnostics(context: Context, appVersion: String): String {
    val webViewVersion = runCatching {
        WebViewCompat.getCurrentWebViewPackage(context)?.versionName
    }.getOrNull() ?: "unknown"
    val isolated = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    return buildString {
        appendLine("App version: ${appVersion.ifBlank { "unknown" }}")
        appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("WebView: $webViewVersion")
        appendLine("Isolated profiles (MULTI_PROFILE): $isolated")
        appendLine("Area: Accounts Hub")
    }.trimEnd()
}

private fun hubIssueUrlWithTemplate(issueUrl: String, diagnostics: String): String {
    val title = URLEncoder.encode("[Accounts Hub] Bug report", "UTF-8")
    val body = URLEncoder.encode(
        "What happened:\n\n\nWhat I expected:\n\n\nSteps to reproduce:\n1. \n2. \n\n" +
            "Diagnostics (review before submitting — delete anything you do not want to share):\n" +
            "```\n$diagnostics\n```",
        "UTF-8"
    )
    val separator = if (issueUrl.contains("?")) "&" else "?"
    return "$issueUrl${separator}title=$title&body=$body"
}

@Composable
fun HubBugReportSection(
    modifier: Modifier = Modifier,
    appVersion: String = "unknown",
    issueUrl: String = HUB_DEFAULT_ISSUE_URL
) {
    val context = LocalContext.current
    val diagnostics = remember(appVersion) { hubDiagnostics(context, appVersion) }
    var status by remember { mutableStateOf("") }

    Column(modifier.fillMaxWidth()) {
        Text(
            "Report a bug",
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Opens the project's GitHub issue page with a template and the " +
                "diagnostics below pre-filled. Nothing is sent until you " +
                "review it there and press submit. The diagnostics have no " +
                "account names, emails, cookies or passwords."
        )
        Spacer(Modifier.height(8.dp))
        SelectionContainer {
            Text(
                diagnostics,
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Button(onClick = {
                status = runCatching {
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse(hubIssueUrlWithTemplate(issueUrl, diagnostics))
                        )
                    )
                    ""
                }.getOrElse { "No browser found to open the issue page." }
            }) { Text("Open GitHub issue") }
            TextButton(onClick = {
                val clipboard = context.getSystemService(
                    Context.CLIPBOARD_SERVICE
                ) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText("diagnostics", diagnostics)
                )
                status = "Diagnostics copied."
            }) { Text("Copy diagnostics") }
        }
        if (status.isNotBlank()) Text(status)
    }
}
