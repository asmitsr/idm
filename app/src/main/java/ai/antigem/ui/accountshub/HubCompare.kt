/*
 * Accounts Hub — compare accounts side by side.
 *
 * This file is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License v3.0 as published by
 * the Free Software Foundation. See the LICENSE file in the project root.
 */
package ai.antigem.ui.accountshub

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Compare 2-4 accounts, each in its own isolated WebView session (see
 * [createHubWebView]).
 *
 * "Fill prompt" only puts the text into the page's input box; the user
 * reviews it and presses send themselves. The separate, clearly labelled
 * auto-send button is the only thing that clicks a page's Send button, and
 * only when the user taps it. Auto-send is best-effort page automation:
 * scored multi-selector search (including shadow DOM) for the input and
 * the Send button, fill verified by reading the input back, up to 3 send
 * attempts (waiting out a disabled button, pointer-event click, Enter-key
 * fallback when no button exists), and a post-click verification (input
 * cleared or a stop/generating control appeared). It re-clicks only when
 * the prompt is still sitting in the input, so a sent message is not
 * sent twice. The status line under each pane says what actually
 * happened — verified, clicked-but-unverified, disabled, or not found —
 * instead of pretending success. It can still break when a site changes
 * its layout.
 *
 * "Capture answer" reads the visible answer text from the page so the user
 * can review it and save the best one ("winner") to the notebook through
 * [onSaveWinnerToNotebook]. Capture is also best-effort: if the site's
 * markup is not recognised it falls back to the page's visible text.
 */
@Composable
fun HubCompareScreen(
    accounts: List<HubAccount>,
    initialPrompt: String = "",
    onSaveWinnerToNotebook: ((String) -> Unit)? = null,
    fileChooserCallback: HubFileChooserCallback? = null,
    desktopMode: Boolean = false,
    byokEndpoints: List<HubApiEndpoint> = emptyList(),
    onClose: () -> Unit
) {
    BackHandler { onClose() }
    if (accounts.size + byokEndpoints.size !in 2..7 || accounts.size > 4) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            TextButton(onClick = onClose) { Text("Back") }
            Text(
                "Agent Compare needs 2 or more agents. Go back and tick web accounts and/or BYOK models first.",
                fontWeight = FontWeight.SemiBold
            )
        }
        return
    }

    val context = LocalContext.current
    var prompt by remember { mutableStateOf(initialPrompt) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var captured by remember { mutableStateOf<Pair<HubAccount, String>?>(null) }
    var savedNote by remember { mutableStateOf("") }
    val views = remember { mutableStateMapOf<String, WebView>() }
    val statuses = remember { mutableStateMapOf<String, String>() }
    var sendingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val byokAnswers = remember { mutableStateMapOf<String, String>() }
    val byokStatuses = remember { mutableStateMapOf<String, String>() }
    var byokRunning by remember { mutableStateOf<Set<String>>(emptySet()) }
    fun runByok(endpoint: HubApiEndpoint) {
        if (endpoint.id in byokRunning || prompt.isBlank()) return
        byokRunning = byokRunning + endpoint.id
        byokStatuses[endpoint.id] = "Asking ${endpoint.name}…"
        val text = prompt
        Thread {
            val result = runCatching { hubByokCompareAnswer(context, endpoint, text) }
            Handler(Looper.getMainLooper()).post {
                byokRunning = byokRunning - endpoint.id
                result.onSuccess {
                    byokAnswers[endpoint.id] = it
                    byokStatuses[endpoint.id] = "Answer ready. Pick the winner below."
                }.onFailure {
                    byokStatuses[endpoint.id] = it.message ?: "BYOK request failed."
                }
            }
        }.start()
    }

    fun setStatus(account: HubAccount, text: String) {
        statuses[account.id] = text
    }

    fun fill(account: HubAccount) {
        val view = views[account.id]
        if (view == null) setStatus(account, "Page is still loading.")
        else hubFillPrompt(view, prompt) { setStatus(account, it) }
    }

    fun autoSend(account: HubAccount) {
        val view = views[account.id]
        if (view == null) {
            setStatus(account, "Page is still loading.")
            return
        }
        if (account.id in sendingIds) {
            setStatus(account, "Auto-send is already running for this pane.")
            return
        }
        val text = prompt
        sendingIds = sendingIds + account.id
        fun finish(message: String) {
            sendingIds = sendingIds - account.id
            setStatus(account, message)
        }
        setStatus(account, "Filling prompt, then clicking Send…")
        hubFillPrompt(view, text) { fillStatus ->
            if (!fillStatus.startsWith("Prompt filled")) {
                finish(fillStatus)
            } else {
                attemptSend(view, text, attempt = 1, onStatus = { setStatus(account, it) },
                    onDone = { finish(it) })
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onClose) { Text("Back") }
            Text(
                "Agent Compare (${accounts.size + byokEndpoints.size} agents)",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (expandedId != null) {
                TextButton(onClick = { expandedId = null }) { Text("Show all") }
            }
        }
        if (!hubIsolatedProfilesSupported()) {
            Text(
                "This phone's WebView does not support isolated sessions, so " +
                    "these panes share one sign-in.",
                Modifier.padding(horizontal = 16.dp)
            )
        }
        OutlinedTextField(
            value = prompt, onValueChange = { prompt = it },
            label = { Text("Prompt for every account") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                enabled = prompt.isNotBlank(),
                onClick = { accounts.forEach { fill(it) } }
            ) { Text("Fill all") }
            TextButton(
                enabled = prompt.isNotBlank() && sendingIds.isEmpty(),
                onClick = { accounts.forEach { autoSend(it) }; byokEndpoints.forEach { runByok(it) } }
            ) { Text("Send to all agents") }
        }
        Text(
            "Auto-send clicks each site's Send button for you and then " +
                "checks the prompt actually left the input box. It may stop " +
                "working if a site changes its page — check every pane after using it.",
            Modifier.padding(horizontal = 16.dp)
        )
        val proxyRules = accounts.map {
            HubAdvanced.load(context, it).proxyRule
        }.filter { it.isNotBlank() }.distinct()
        if (proxyRules.isNotEmpty()) {
            Text(
                "Proxy warning: Android WebView has ONE global proxy, so " +
                    "Compare panes cannot each use their own " +
                    "(${proxyRules.joinToString()}). Whatever proxy was " +
                    "applied last applies to every pane here; open an " +
                    "account on its own to apply its proxy.",
                Modifier.padding(horizontal = 16.dp)
            )
        }
        if (savedNote.isNotBlank()) {
            Text(savedNote, Modifier.padding(horizontal = 16.dp))
        }
        Spacer(Modifier.height(4.dp))

        val visible = if (expandedId == null) accounts
        else accounts.filter { it.id == expandedId }
        visible.forEach { account ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    account.name.ifBlank { account.provider.name } +
                        " (${account.provider.name})",
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    enabled = prompt.isNotBlank(),
                    onClick = { fill(account) }
                ) { Text("Fill") }
                TextButton(
                    enabled = prompt.isNotBlank() && account.id !in sendingIds,
                    onClick = { autoSend(account) }
                ) { Text(if (account.id in sendingIds) "Sending…" else "Auto-send") }
                TextButton(onClick = {
                    val view = views[account.id]
                    if (view == null) setStatus(account, "Page is still loading.")
                    else hubCaptureAnswer(view) { text ->
                        if (text.isBlank()) {
                            setStatus(
                                account,
                                "No answer text found yet. Wait for the reply, then capture again."
                            )
                        } else captured = account to text
                    }
                }) { Text("Capture") }
                if (expandedId == null) {
                    TextButton(onClick = { expandedId = account.id }) { Text("Expand") }
                }
            }
            statuses[account.id]?.takeIf { it.isNotBlank() }?.let { status ->
                Text(status, Modifier.padding(horizontal = 16.dp))
            }
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    createHubWebView(
                        context = ctx,
                        account = account,
                        desktopMode = desktopMode,
                        fileChooserCallback = fileChooserCallback,
                        onStatus = { setStatus(account, it) }
                    ).also { views[account.id] = it }
                },
                onRelease = { view ->
                    if (views[account.id] == view) views.remove(account.id)
                    view.stopLoading()
                    view.destroy()
                }
            )
        }
        byokEndpoints.forEach { endpoint ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${endpoint.name} (BYOK API)", fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                TextButton(enabled = prompt.isNotBlank() && endpoint.id !in byokRunning,
                    onClick = { runByok(endpoint) }) {
                    Text(if (endpoint.id in byokRunning) "Asking…" else "Ask")
                }
                byokAnswers[endpoint.id]?.let { answer ->
                    TextButton(onClick = {
                        onSaveWinnerToNotebook?.invoke(
                            "Agent Compare winner — ${endpoint.name} (BYOK)\nPrompt: $prompt\nAnswer:\n$answer")
                        savedNote = "Winner saved to notebook."
                    }) { Text("🏆 Winner") }
                }
            }
            byokStatuses[endpoint.id]?.takeIf { it.isNotBlank() }?.let {
                Text(it, Modifier.padding(horizontal = 16.dp))
            }
            byokAnswers[endpoint.id]?.let { answer ->
                Column(Modifier.fillMaxWidth().heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    SelectionContainer { Text(answer) }
                }
            }
        }
        Text(
            "Local CLI agents (Claude Code, Codex, Antigravity…) run coding chats on this phone and cannot join this side-by-side web compare. Use their BYOK/API model above, or their web account pane.",
            Modifier.padding(16.dp)
        )
    }

    captured?.let { (account, text) ->
        AlertDialog(
            onDismissRequest = { captured = null },
            title = {
                Text(
                    "Answer from " +
                        account.name.ifBlank { account.provider.name }
                )
            },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer { Text(text) }
                }
            },
            confirmButton = {
                if (onSaveWinnerToNotebook != null) {
                    Button(onClick = {
                        onSaveWinnerToNotebook(
                            hubWinnerNotebookEntry(account, prompt, text)
                        )
                        savedNote = "Winner saved to notebook."
                        captured = null
                    }) { Text("🏆 Winner — save to notebook") }
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val cm = context.getSystemService(
                            Context.CLIPBOARD_SERVICE
                        ) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("answer", text))
                        savedNote = "Answer copied."
                    }) { Text("Copy") }
                    TextButton(onClick = { captured = null }) { Text("Close") }
                }
            }
        )
    }
}

private fun hubWinnerNotebookEntry(
    account: HubAccount,
    prompt: String,
    answer: String
): String {
    val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
    val who = account.name.ifBlank { account.provider.name }
    return buildString {
        append("Compare winner — $who (${account.provider.name}), $date\n")
        if (prompt.isNotBlank()) append("Prompt: $prompt\n")
        append("Answer:\n$answer")
    }
}

/** Decodes an evaluateJavascript result (a JSON-encoded string, or "null"). */
private fun decodeJsString(raw: String?): String {
    if (raw.isNullOrBlank() || raw == "null") return ""
    return runCatching { JSONArray("[$raw]").optString(0) }.getOrDefault("")
}

/**
 * Shared JS helpers for fill/send/verify: candidate collection across the
 * document and open shadow roots, visibility checks and text reading.
 * Kept as one string so the three scripts score candidates identically.
 */
private const val HUB_DOM_HELPERS_JS = """
  function hubCollect(selector){
    var out=[];
    function walk(root,depth){
      if(!root || depth>6) return;
      var nodes=[];
      try{ nodes=root.querySelectorAll(selector); }catch(e){ return; }
      for(var i=0;i<nodes.length;i++) out.push(nodes[i]);
      var all=[];
      try{ all=root.querySelectorAll('*'); }catch(e){ return; }
      for(var j=0;j<all.length;j++){
        if(all[j].shadowRoot) walk(all[j].shadowRoot,depth+1);
      }
    }
    walk(document,0);
    return out;
  }
  function hubVisible(e){
    // Note: disabled is NOT checked here — the send search must be able
    // to see a disabled Send button to report/retry it. Callers that
    // need an enabled element check e.disabled themselves.
    if(!e) return false;
    var r=e.getBoundingClientRect ? e.getBoundingClientRect() : null;
    if(r && (r.width<4 || r.height<4)) return false;
    var style=window.getComputedStyle ? getComputedStyle(e) : null;
    if(style && (style.display==='none' || style.visibility==='hidden' ||
        style.opacity==='0')) return false;
    return true;
  }
  function hubLabel(e){
    return ((e.getAttribute && (e.getAttribute('aria-label')||''))+' '+
      (e.getAttribute && (e.getAttribute('data-testid')||''))+' '+
      (e.getAttribute && (e.getAttribute('title')||''))+' '+
      (e.getAttribute && (e.getAttribute('placeholder')||''))+' '+
      (e.id||'')+' '+(typeof e.className==='string'?e.className:'')+' '+
      (e.innerText||e.value||'')).toLowerCase();
  }
  function hubInputText(e){
    if(!e) return '';
    if(e.tagName==='TEXTAREA' || e.tagName==='INPUT') return e.value||'';
    return e.innerText||e.textContent||'';
  }
  function hubNorm(s){
    return (s||'').replace(/\s+/g,' ').trim().toLowerCase();
  }
  function hubFindInput(){
    var candidates=hubCollect(
      'textarea, [contenteditable="true"], [contenteditable=""], '+
      '[role="textbox"], input[type="text"], input:not([type])');
    var best=null, bestScore=-1000;
    for(var i=0;i<candidates.length;i++){
      var e=candidates[i];
      if(!hubVisible(e) || e.disabled || e.readOnly) continue;
      if(e.getAttribute && e.getAttribute('aria-readonly')==='true') continue;
      var label=hubLabel(e);
      if(/search|login|log in|sign in|email|password|username|filter|coupon|promo/.test(label)) continue;
      var score=0;
      if(e.tagName==='TEXTAREA') score+=40;
      if(e.isContentEditable) score+=35;
      if(e.getAttribute && e.getAttribute('role')==='textbox') score+=25;
      if(/message|prompt|ask|chat|type|reply|question|describe/.test(label)) score+=30;
      if(document.activeElement===e) score+=20;
      var r=e.getBoundingClientRect();
      if(r.bottom>window.innerHeight*0.5) score+=10;
      if(r.width>window.innerWidth*0.5) score+=10;
      if(score>bestScore){ bestScore=score; best=e; }
    }
    return best;
  }
"""

/** Fill script: scored input search, three fill strategies, read-back check. */
private fun hubFillPromptJs(quotedPrompt: String): String = """
    (function(){
      var t = $quotedPrompt;
      $HUB_DOM_HELPERS_JS
      var e = hubFindInput();
      if (!e) return JSON.stringify({status:'no-input',detail:''});
      var snippet = hubNorm(t).slice(0,120);
      function verified(){
        var now = hubNorm(hubInputText(e));
        return now.length>0 && (now.indexOf(snippet)>=0 ||
          snippet.indexOf(now.slice(0,120))>=0);
      }
      function fire(){
        try{ e.dispatchEvent(new InputEvent('input',
          {bubbles:true,inputType:'insertText',data:t})); }
        catch(err){ e.dispatchEvent(new Event('input',{bubbles:true})); }
        e.dispatchEvent(new Event('change',{bubbles:true}));
      }
      e.focus();
      e.scrollIntoView({block:'center'});
      // Strategy 1: native value setter (React/Vue controlled inputs).
      if (e.tagName==='TEXTAREA' || e.tagName==='INPUT') {
        var proto = e.tagName==='TEXTAREA'
          ? window.HTMLTextAreaElement.prototype
          : window.HTMLInputElement.prototype;
        var setter = Object.getOwnPropertyDescriptor(proto,'value');
        if (setter && setter.set) setter.set.call(e,t); else e.value=t;
        fire();
      }
      // Strategy 2: editing commands (contenteditable rich editors).
      if (!verified()) {
        e.focus();
        try{
          document.execCommand('selectAll',false,null);
          document.execCommand('insertText',false,t);
        }catch(err){}
        fire();
      }
      // Strategy 3: direct assignment as a last resort.
      if (!verified()) {
        if (e.tagName==='TEXTAREA' || e.tagName==='INPUT') e.value=t;
        else e.innerText=t;
        fire();
      }
      var detail = e.tagName.toLowerCase() +
        (e.getAttribute && e.getAttribute('aria-label')
          ? ' "' + e.getAttribute('aria-label') + '"' : '');
      return JSON.stringify({
        status: verified() ? 'ok' : 'unverified', detail: detail});
    })()
""".trimIndent()

/**
 * Puts [prompt] into the page's chat input and verifies by reading it back.
 * Does not send. Status starts with "Prompt filled" only when verified.
 */
private fun hubFillPrompt(view: WebView, prompt: String, onStatus: (String) -> Unit) {
    view.evaluateJavascript(hubFillPromptJs(JSONObject.quote(prompt))) { raw ->
        val result = runCatching { JSONObject(decodeJsString(raw)) }.getOrNull()
        val detail = result?.optString("detail").orEmpty()
        onStatus(
            when (result?.optString("status")) {
                "ok" -> "Prompt filled" +
                    (if (detail.isNotBlank()) " ($detail)" else "") +
                    ". Review it, then press Send on the page."
                "no-input" -> "No chat input found on this page yet. " +
                    "Sign in / open a chat, then fill again."
                "unverified" -> "Fill could not be verified — the input did " +
                    "not keep the prompt. Check the pane and paste manually " +
                    "if it is empty. Nothing was sent."
                else -> "Fill did not work on this page. Paste the prompt manually."
            }
        )
    }
}

/**
 * Send-button script: scored candidates, dangerous controls excluded.
 * Returns clicked / disabled / no-button plus the matched label.
 * [usePointerEvents] adds a pointer/mouse sequence before click() for
 * pages that listen to pointerdown; only used on a later retry because
 * some pages would treat the sequence plus click as two sends.
 */
private fun hubClickSendJs(usePointerEvents: Boolean): String = """
    (function(){
      $HUB_DOM_HELPERS_JS
      var candidates = hubCollect(
        'button, [role="button"], input[type="submit"], input[type="image"]');
      var best=null, bestScore=-1000, bestDisabled=null, bestDisabledScore=-1000;
      for (var i=0;i<candidates.length;i++) {
        var b=candidates[i];
        if (!hubVisible(b)) continue;
        var label=hubLabel(b).trim();
        if (/stop|cancel|attach|upload|microphone|voice|record|emoji|image|file|photo|camera|new chat|regenerate|copy|like|dislike|share|settings|menu|close|delete|edit|history|sidebar|sign|login|log in/.test(label)) continue;
        var score=0;
        if (/(^|\s)send(\s|$)/.test(label)) score+=60;
        else if (label.indexOf('send')>=0) score+=45;
        if (label.indexOf('submit')>=0) score+=40;
        if (label.indexOf('ask')>=0) score+=25;
        if (b.type==='submit') score+=20;
        if (score<=0) continue;
        var disabled = b.disabled ||
          (b.getAttribute && b.getAttribute('aria-disabled')==='true');
        if (disabled) {
          if (score>bestDisabledScore){ bestDisabledScore=score; bestDisabled=b; }
        } else if (score>bestScore) { bestScore=score; best=b; }
      }
      if (!best) {
        return JSON.stringify({
          status: bestDisabled ? 'disabled' : 'no-button',
          detail: bestDisabled ? hubLabel(bestDisabled).trim().slice(0,60) : ''});
      }
      best.scrollIntoView({block:'center'});
      if (best.focus) best.focus();
      if ($usePointerEvents) {
        ['pointerdown','mousedown','pointerup','mouseup'].forEach(function(type){
          try{ best.dispatchEvent(new PointerEvent(type,
            {bubbles:true,cancelable:true,pointerId:1})); }
          catch(e){ best.dispatchEvent(new MouseEvent(type,
            {bubbles:true,cancelable:true})); }
        });
      }
      best.click();
      return JSON.stringify({status:'clicked',
        detail: hubLabel(best).trim().slice(0,60)});
    })()
""".trimIndent()

/**
 * Post-send verification: verified when the input no longer holds the
 * prompt or a stop/generating control is present. "input-full" is the
 * only unverified state where re-clicking is safe (nothing left the box).
 */
private fun hubVerifySentJs(quotedSnippet: String): String = """
    (function(){
      var snippet = hubNorm($quotedSnippet).slice(0,120);
      $HUB_DOM_HELPERS_JS
      var e = hubFindInput();
      var inputText = e ? hubNorm(hubInputText(e)) : '';
      var stillFull = snippet.length>0 && inputText.indexOf(snippet)>=0;
      var controls = hubCollect('button, [role="button"]');
      var generating = false;
      for (var i=0;i<controls.length;i++) {
        if (!hubVisible(controls[i])) continue;
        var label = hubLabel(controls[i]);
        if (/stop generating|stop response|stop answering|interrupt/.test(label) ||
            label.trim()==='stop') { generating=true; break; }
      }
      if (generating) return JSON.stringify(
        {status:'verified',detail:'the page is generating a reply'});
      if (e && !stillFull) return JSON.stringify(
        {status:'verified',detail:'the prompt left the input box'});
      if (stillFull) return JSON.stringify(
        {status:'input-full',detail:'the prompt is still in the input box'});
      return JSON.stringify(
        {status:'unknown',detail:'the input box could not be re-checked'});
    })()
""".trimIndent()

/** Enter-key fallback for chat inputs that send on Enter (no button found). */
private fun hubPressEnterJs(): String = """
    (function(){
      $HUB_DOM_HELPERS_JS
      var e = hubFindInput();
      if (!e) return JSON.stringify({status:'no-input',detail:''});
      e.focus();
      ['keydown','keypress','keyup'].forEach(function(type){
        e.dispatchEvent(new KeyboardEvent(type,{
          key:'Enter',code:'Enter',keyCode:13,which:13,
          bubbles:true,cancelable:true}));
      });
      return JSON.stringify({status:'clicked',detail:'Enter key'});
    })()
""".trimIndent()

private fun hubEvalStatus(
    view: WebView,
    js: String,
    onResult: (status: String, detail: String) -> Unit
) {
    view.evaluateJavascript(js) { raw ->
        val result = runCatching { JSONObject(decodeJsString(raw)) }.getOrNull()
        onResult(
            result?.optString("status").orEmpty(),
            result?.optString("detail").orEmpty()
        )
    }
}

/**
 * Send attempts with honest outcomes. Re-clicks ONLY when verification
 * says the prompt is still in the input (so a message that did send is
 * never sent twice); a disabled button is waited out; no button falls
 * back to Enter once. [onDone] receives the final status line.
 */
private fun attemptSend(
    view: WebView,
    prompt: String,
    attempt: Int,
    onStatus: (String) -> Unit,
    onDone: (String) -> Unit
) {
    val delays = listOf(450L, 900L, 1600L)
    val handler = Handler(Looper.getMainLooper())
    handler.postDelayed({
        hubEvalStatus(view, hubClickSendJs(usePointerEvents = attempt >= 3)) { status, detail ->
            when (status) {
                "clicked" -> {
                    onStatus("Clicked Send" +
                        (if (detail.isNotBlank()) " ($detail)" else "") +
                        ", checking it sent…")
                    verifyAfterSend(view, prompt, attempt, viaEnter = false,
                        onStatus, onDone)
                }
                "disabled" -> if (attempt < 3) {
                    onStatus("Send button is disabled; waiting and retrying " +
                        "(${attempt + 1}/3)…")
                    attemptSend(view, prompt, attempt + 1, onStatus, onDone)
                } else {
                    onDone("Send button stayed disabled (empty prompt, still " +
                        "generating, or sign-in needed). Nothing was sent — " +
                        "check the pane.")
                }
                else -> {
                    // No recognisable Send button: try Enter once.
                    onStatus("No Send button found; trying the Enter key…")
                    hubEvalStatus(view, hubPressEnterJs()) { enterStatus, _ ->
                        if (enterStatus == "clicked") {
                            verifyAfterSend(view, prompt, attempt, viaEnter = true,
                                onStatus, onDone)
                        } else {
                            onDone("No Send button or chat input found — the " +
                                "site layout may have changed. The prompt is " +
                                "filled; press Send on the page yourself.")
                        }
                    }
                }
            }
        }
    }, delays.getOrElse(attempt - 1) { 1600L })
}

private fun verifyAfterSend(
    view: WebView,
    prompt: String,
    attempt: Int,
    viaEnter: Boolean,
    onStatus: (String) -> Unit,
    onDone: (String) -> Unit
) {
    Handler(Looper.getMainLooper()).postDelayed({
        hubEvalStatus(
            view, hubVerifySentJs(JSONObject.quote(prompt.trim()))
        ) { status, detail ->
            when (status) {
                "verified" -> onDone(
                    "Auto-send verified: $detail. Check the pane for the reply."
                )
                "input-full" -> if (!viaEnter && attempt < 3) {
                    onStatus("Send did not take ($detail); retrying " +
                        "(${attempt + 1}/3)…")
                    attemptSend(view, prompt, attempt + 1, onStatus, onDone)
                } else {
                    onDone("Auto-send could not send: $detail. Nothing was " +
                        "sent — press Send on the page yourself.")
                }
                else -> onDone(
                    "Auto-send clicked Send but could not verify it sent " +
                        "($detail). It was NOT clicked again, to avoid a " +
                        "double send — check the pane."
                )
            }
        }
    }, 800L)
}

/**
 * Reads the latest visible assistant answer. Tries common assistant-message
 * markup first, then falls back to the tail of the page's visible text.
 */
private fun hubCaptureAnswer(view: WebView, onCaptured: (String) -> Unit) {
    val js = """
        (function(){
          var selectors = [
            '[data-message-author-role="assistant"]',
            '[data-testid="assistant-message"]',
            '.markdown',
            '[class*="assistant"]',
            'article'
          ];
          for (var i = 0; i < selectors.length; i++) {
            var nodes = document.querySelectorAll(selectors[i]);
            for (var j = nodes.length - 1; j >= 0; j--) {
              var text = (nodes[j].innerText || '').trim();
              if (text.length > 20) return text.slice(0, 12000);
            }
          }
          var body = (document.body && document.body.innerText || '').trim();
          return body.slice(-8000);
        })()
    """.trimIndent()
    view.evaluateJavascript(js) { raw -> onCaptured(decodeJsString(raw).trim()) }
}
