package gemini

import (
	"bufio"
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// --- chats on disk -----------------------------------------------------------------------------

func (m *Manager) loadChats() []chat {
	var chats []chat
	b, err := os.ReadFile(m.chatsPath())
	if err == nil {
		_ = json.Unmarshal(b, &chats)
	}
	return chats
}

func (m *Manager) saveChats(chats []chat) error {
	b, err := json.MarshalIndent(chats, "", "  ")
	if err != nil {
		return err
	}
	return writeFileAtomic(m.chatsPath(), b, 0o600)
}

var chatsMu sync.Mutex

// updateChat loads, mutates and saves one chat under the store lock.
func (m *Manager) updateChat(id string, fn func(*chat) bool) (*chat, error) {
	chatsMu.Lock()
	defer chatsMu.Unlock()
	chats := m.loadChats()
	for i := range chats {
		if chats[i].ID == id {
			if !fn(&chats[i]) {
				c := chats[i]
				return &c, nil
			}
			chats[i].UpdatedAt = time.Now().UnixMilli()
			if err := m.saveChats(chats); err != nil {
				return nil, err
			}
			c := chats[i]
			return &c, nil
		}
	}
	return nil, errors.New("chat not found")
}

func (m *Manager) getChat(id string) *chat {
	chatsMu.Lock()
	defer chatsMu.Unlock()
	for _, c := range m.loadChats() {
		if c.ID == id {
			cc := c
			return &cc
		}
	}
	return nil
}

func (m *Manager) chatIDForSession(acpSession string) string {
	chatsMu.Lock()
	defer chatsMu.Unlock()
	return m.chatIDForSessionLocked(acpSession)
}

// chatIDForSessionLocked: caller holds chatsMu (onPermission already holds evMu, never the reverse
// order elsewhere, so the two locks cannot deadlock).
func (m *Manager) chatIDForSessionLocked(acpSession string) string {
	for _, c := range m.loadChats() {
		if c.ACPSession == acpSession && acpSession != "" {
			return c.ID
		}
	}
	return ""
}

func newID() string {
	b := make([]byte, 8)
	_, _ = rand.Read(b)
	return "gemini-" + hex.EncodeToString(b)
}

func (m *Manager) createChat(cwd string) (*chat, error) {
	if cwd == "" {
		cwd = m.WorkspaceDir
	}
	if fi, err := os.Stat(cwd); cwd == "" || err != nil || !fi.IsDir() {
		cwd = m.HomeDir
	}
	now := time.Now().UnixMilli()
	c := chat{ID: newID(), Title: "New Chat", Cwd: cwd, Model: m.loadConfig().Model,
		CreatedAt: now, UpdatedAt: now}
	chatsMu.Lock()
	defer chatsMu.Unlock()
	chats := append(m.loadChats(), c)
	if err := m.saveChats(chats); err != nil {
		return nil, err
	}
	return &c, nil
}

// ensureSession gives the chat a live ACP session in this process: session/load when the CLI
// offers it and the chat has one, else session/new.
func (m *Manager) ensureSession(ctx context.Context, p *process, c *chat) (string, error) {
	p.mu.Lock()
	loaded := c.ACPSession != "" && p.loaded[c.ACPSession]
	p.mu.Unlock()
	if loaded {
		return c.ACPSession, nil
	}
	params := map[string]interface{}{"cwd": c.Cwd, "mcpServers": []interface{}{}}
	if c.ACPSession != "" && p.canLoad {
		loadParams := map[string]interface{}{"sessionId": c.ACPSession, "cwd": c.Cwd, "mcpServers": []interface{}{}}
		if _, err := m.call(ctx, p, "session/load", loadParams); err == nil {
			p.mu.Lock()
			p.loaded[c.ACPSession] = true
			p.mu.Unlock()
			return c.ACPSession, nil
		} else {
			m.addLog("session/load failed, starting a fresh session: " + err.Error())
		}
	}
	res, err := m.call(ctx, p, "session/new", params)
	if err != nil {
		return "", err
	}
	var out struct {
		SessionID string `json:"sessionId"`
	}
	if json.Unmarshal(res, &out) != nil || out.SessionID == "" {
		return "", errors.New("Gemini CLI did not return a session id")
	}
	p.mu.Lock()
	p.loaded[out.SessionID] = true
	p.mu.Unlock()
	_, _ = m.updateChat(c.ID, func(ch *chat) bool { ch.ACPSession = out.SessionID; return true })
	return out.SessionID, nil
}

// prompt runs one turn: the user message and the accumulated answer are saved to the transcript,
// updates stream to subscribers, and the final frame says how the turn ended.
func (m *Manager) prompt(ctx context.Context, chatID, text string) error {
	c := m.getChat(chatID)
	if c == nil {
		return errors.New("chat not found")
	}
	m.evMu.Lock()
	if m.running[chatID] {
		m.evMu.Unlock()
		return errors.New("a reply is already running in this chat")
	}
	m.running[chatID] = true
	m.evMu.Unlock()
	defer func() {
		m.evMu.Lock()
		delete(m.running, chatID)
		m.evMu.Unlock()
	}()

	now := time.Now().UnixMilli()
	_, _ = m.updateChat(chatID, func(ch *chat) bool {
		ch.Messages = append(ch.Messages, message{Role: "user", Content: text, CreatedAt: now})
		if ch.Title == "New Chat" || ch.Title == "" {
			title := strings.TrimSpace(strings.SplitN(text, "\n", 2)[0])
			if len([]rune(title)) > 60 {
				title = string([]rune(title)[:60])
			}
			if title != "" {
				ch.Title = title
			}
		}
		return true
	})

	p, err := m.Ensure(ctx)
	if err != nil {
		m.publishDone(chatID, "", err)
		return err
	}
	sessionID, err := m.ensureSession(ctx, p, c)
	if err != nil {
		m.publishDone(chatID, "", err)
		return err
	}

	// accumulate the answer from the same updates the app streams
	frames, unsub := m.subscribe(chatID)
	defer unsub()
	var content, thought strings.Builder
	var tools []string
	accumulate := func(frame []byte) {
		var f struct {
			Type   string `json:"type"`
			Update struct {
				SessionUpdate string `json:"sessionUpdate"`
				Content       struct {
					Type string `json:"type"`
					Text string `json:"text"`
				} `json:"content"`
				Title string `json:"title"`
			} `json:"update"`
		}
		if json.Unmarshal(frame, &f) != nil || f.Type != "update" {
			return
		}
		switch f.Update.SessionUpdate {
		case "agent_message_chunk":
			content.WriteString(f.Update.Content.Text)
		case "agent_thought_chunk":
			thought.WriteString(f.Update.Content.Text)
		case "tool_call":
			if f.Update.Title != "" {
				tools = append(tools, f.Update.Title)
			}
		}
	}
	accDone := make(chan struct{})
	stopAcc := make(chan struct{})
	go func() {
		defer close(accDone)
		for {
			select {
			case frame := <-frames:
				accumulate(frame)
			case <-stopAcc:
				// updates were published before the prompt response; drain what is buffered
				for {
					select {
					case frame := <-frames:
						accumulate(frame)
					default:
						return
					}
				}
			}
		}
	}()

	res, err := m.call(ctx, p, "session/prompt", map[string]interface{}{
		"sessionId": sessionID,
		"prompt":    []map[string]interface{}{{"type": "text", "text": text}},
	})
	unsub()
	close(stopAcc)
	<-accDone

	stopReason := ""
	if err == nil {
		var out struct {
			StopReason string `json:"stopReason"`
		}
		_ = json.Unmarshal(res, &out)
		stopReason = out.StopReason
	}
	answer := content.String()
	if answer != "" || thought.Len() > 0 || len(tools) > 0 {
		_, _ = m.updateChat(chatID, func(ch *chat) bool {
			ch.Messages = append(ch.Messages, message{Role: "assistant", Content: answer,
				Thought: thought.String(), Tools: tools, CreatedAt: time.Now().UnixMilli()})
			return true
		})
	}
	if err == nil && answer == "" && thought.Len() == 0 && len(tools) == 0 {
		err = errors.New("Gemini CLI returned an empty reply (check the API key, model and quota in Settings)")
	}
	m.publishDone(chatID, stopReason, err)
	return err
}

func (m *Manager) publishDone(chatID, stopReason string, err error) {
	frame := map[string]interface{}{"type": "done", "stop_reason": stopReason}
	if err != nil {
		frame["error"] = err.Error()
	}
	b, _ := json.Marshal(frame)
	m.publish(chatID, b)
}

// cancel asks the CLI to stop the chat's running turn (ACP session/cancel notification).
func (m *Manager) cancel(chatID string) error {
	c := m.getChat(chatID)
	if c == nil || c.ACPSession == "" {
		return errors.New("chat not found")
	}
	p := m.liveProc()
	if p == nil {
		return errors.New("Gemini CLI is not running")
	}
	// a permission still waiting would block the turn: cancel those first
	for _, req := range m.PendingPermissions() {
		if req.SessionID == chatID {
			_ = m.ReplyPermission(req.Key, "")
		}
	}
	return m.notify(p, "session/cancel", map[string]interface{}{"sessionId": c.ACPSession})
}

// --- install -----------------------------------------------------------------------------------

type installJob struct {
	mu       sync.Mutex
	Kind     string
	Running  bool
	ExitCode *int
	Log      strings.Builder
	Started  time.Time
}

func (j *installJob) logf(format string, a ...interface{}) {
	j.mu.Lock()
	defer j.mu.Unlock()
	fmt.Fprintf(&j.Log, format+"\n", a...)
	if j.Log.Len() > 256<<10 {
		s := j.Log.String()
		j.Log.Reset()
		j.Log.WriteString("…\n" + s[len(s)-128<<10:])
	}
}

func (j *installJob) snapshot() map[string]interface{} {
	j.mu.Lock()
	defer j.mu.Unlock()
	return map[string]interface{}{"kind": j.Kind, "running": j.Running, "exit_code": j.ExitCode, "log": j.Log.String(), "started": j.Started}
}

func (m *Manager) startJob(kind string, run func(ctx context.Context, j *installJob) error) (*installJob, error) {
	m.jobMu.Lock()
	defer m.jobMu.Unlock()
	if m.job != nil {
		m.job.mu.Lock()
		running := m.job.Running
		m.job.mu.Unlock()
		if running {
			return nil, errors.New("an install is already running")
		}
	}
	j := &installJob{Kind: kind, Running: true, Started: time.Now()}
	m.job = j
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Minute)
		defer cancel()
		err := run(ctx, j)
		code := 0
		if err != nil {
			j.logf("Failed: %v", err)
			code = 1
		}
		j.mu.Lock()
		j.Running = false
		j.ExitCode = &code
		j.mu.Unlock()
	}()
	return j, nil
}

func (m *Manager) currentJob() map[string]interface{} {
	m.jobMu.Lock()
	j := m.job
	m.jobMu.Unlock()
	if j == nil {
		return nil
	}
	return j.snapshot()
}

// install runs the official npm install into the app's own prefix (never global, never the user's
// own ~/.gemini). --ignore-scripts: the package's optional native helpers (node-pty, keytar) have
// no Android build and the ACP mode does not need them; a script failure must not fail the install.
func (m *Manager) install(ctx context.Context, j *installJob) error {
	node := m.nodeBin()
	if node == "" {
		return fmt.Errorf("Node.js was not found: Gemini CLI needs Node.js %s or newer (on Android, Termux's nodejs package)", minNodeVersion)
	}
	npm := m.npmBin()
	if npm == "" {
		return errors.New("npm was not found: Gemini CLI is installed with npm")
	}
	if err := os.MkdirAll(m.root, 0o755); err != nil {
		return err
	}
	j.logf("Installing %s@latest with npm into %s", npmPackage, m.root)
	if err := m.runLogged(ctx, j, npm, "install", "--prefix", m.root, "--ignore-scripts",
		"--no-audit", "--no-fund", npmPackage+"@latest"); err != nil {
		return err
	}
	if m.entryJS() == "" {
		return errors.New("npm finished, but the Gemini CLI entry point was not found")
	}
	m.Stop()
	j.logf("Gemini CLI %s installed.", m.Version())
	return nil
}

func (m *Manager) remove(ctx context.Context, j *installJob) error {
	m.Stop()
	j.logf("Removing %s", filepath.Join(m.root, "node_modules"))
	return os.RemoveAll(filepath.Join(m.root, "node_modules"))
}

func (m *Manager) runLogged(ctx context.Context, j *installJob, bin string, args ...string) error {
	j.logf("$ %s %s", filepath.Base(bin), strings.Join(args, " "))
	cmd := exec.CommandContext(ctx, bin, args...)
	cmd.Env = m.env()
	out, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	cmd.Stderr = cmd.Stdout
	if err := cmd.Start(); err != nil {
		return err
	}
	sc := bufio.NewScanner(out)
	sc.Buffer(make([]byte, 64<<10), 1<<20)
	for sc.Scan() {
		j.logf("%s", sc.Text())
	}
	if err := cmd.Wait(); err != nil {
		return fmt.Errorf("%s failed: %w", filepath.Base(bin), err)
	}
	return nil
}

// --- HTTP --------------------------------------------------------------------------------------

// ServeHTTP routes /api/gemini/.
//
//	GET  /api/gemini/status                  install, version, Node, key set?, model, running, log, job
//	POST /api/gemini/cli/{install|update|remove}; GET /api/gemini/cli/job
//	GET  /api/gemini/config; POST /api/gemini/config {api_key?, clear_key?, model?, approval?}
//	POST /api/gemini/start | /restart | /stop
//	GET  /api/gemini/sessions; POST /api/gemini/sessions {cwd?}
//	POST /api/gemini/sessions/{id}/{delete|rename|archive}
//	GET  /api/gemini/transcript?session=ID
//	POST /api/gemini/prompt {session_id, text}   Server-Sent Events: update / permission / done
//	POST /api/gemini/cancel {session_id}
//	GET  /api/gemini/requests; POST /api/gemini/requests/{key}/reply {option_id?}
func (m *Manager) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	path := strings.TrimPrefix(r.URL.Path, "/api/gemini")
	switch {
	case path == "/status" && r.Method == http.MethodGet:
		cfg := m.loadConfig()
		m.evMu.Lock()
		runningChats := make([]string, 0, len(m.running))
		for id := range m.running {
			runningChats = append(runningChats, id)
		}
		pending := len(m.pending)
		m.evMu.Unlock()
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"success": true, "installed": m.Installed(), "version": m.Version(),
			"custom_bin": m.BinPath, "node": m.nodeBin(), "node_version": m.nodeVersion(),
			"min_node_version": minNodeVersion, "has_key": cfg.APIKey != "",
			"model": cfg.Model, "approval": cfg.Approval, "running": m.Running(),
			"running_chats": runningChats, "pending_requests": pending,
			"logs": m.recentLogs(80), "job": m.currentJob(),
		})
	case strings.HasPrefix(path, "/cli/"):
		m.handleCLI(w, r, strings.TrimPrefix(path, "/cli/"))
	case path == "/config":
		m.handleConfig(w, r)
	case path == "/start" && r.Method == http.MethodPost:
		if _, err := m.Ensure(r.Context()); err != nil {
			fail(w, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case path == "/restart" && r.Method == http.MethodPost:
		m.Stop()
		if _, err := m.Ensure(r.Context()); err != nil {
			fail(w, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case path == "/stop" && r.Method == http.MethodPost:
		m.Stop()
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case path == "/sessions" && r.Method == http.MethodGet:
		chatsMu.Lock()
		chats := m.loadChats()
		chatsMu.Unlock()
		sort.Slice(chats, func(i, j int) bool { return chats[i].UpdatedAt > chats[j].UpdatedAt })
		list := make([]map[string]interface{}, 0, len(chats))
		for _, c := range chats {
			list = append(list, map[string]interface{}{
				"id": c.ID, "title": c.Title, "cwd": c.Cwd, "model": c.Model,
				"archived": c.Archived, "created_at": c.CreatedAt, "updated_at": c.UpdatedAt,
				"message_count": len(c.Messages),
			})
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "sessions": list})
	case path == "/sessions" && r.Method == http.MethodPost:
		var body struct {
			Cwd string `json:"cwd"`
		}
		_ = json.NewDecoder(r.Body).Decode(&body)
		c, err := m.createChat(body.Cwd)
		if err != nil {
			fail(w, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "session": c})
	case strings.HasPrefix(path, "/sessions/") && r.Method == http.MethodPost:
		m.handleSessionAction(w, r, strings.TrimPrefix(path, "/sessions/"))
	case path == "/transcript" && r.Method == http.MethodGet:
		c := m.getChat(r.URL.Query().Get("session"))
		if c == nil {
			fail(w, errors.New("chat not found"))
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "messages": c.Messages})
	case path == "/prompt" && r.Method == http.MethodPost:
		m.handlePrompt(w, r)
	case path == "/cancel" && r.Method == http.MethodPost:
		var body struct {
			SessionID string `json:"session_id"`
		}
		_ = json.NewDecoder(r.Body).Decode(&body)
		if err := m.cancel(body.SessionID); err != nil {
			fail(w, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case path == "/requests" && r.Method == http.MethodGet:
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "requests": m.PendingPermissions()})
	case strings.HasPrefix(path, "/requests/") && strings.HasSuffix(path, "/reply") && r.Method == http.MethodPost:
		key := strings.TrimSuffix(strings.TrimPrefix(path, "/requests/"), "/reply")
		var body struct {
			OptionID string `json:"option_id"`
		}
		_ = json.NewDecoder(r.Body).Decode(&body)
		if err := m.ReplyPermission(key, body.OptionID); err != nil {
			fail(w, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown gemini endpoint"})
	}
}

func (m *Manager) handleCLI(w http.ResponseWriter, r *http.Request, action string) {
	if action == "job" && r.Method == http.MethodGet {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": m.currentJob()})
		return
	}
	if r.Method != http.MethodPost {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]interface{}{"success": false, "error": "POST only"})
		return
	}
	var run func(ctx context.Context, j *installJob) error
	switch action {
	case "install", "update":
		run = m.install
	case "remove":
		run = m.remove
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown cli action"})
		return
	}
	j, err := m.startJob(action, run)
	if err != nil {
		fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": j.snapshot()})
}

func (m *Manager) handleConfig(w http.ResponseWriter, r *http.Request) {
	cfg := m.loadConfig()
	if r.Method == http.MethodGet {
		// the key itself never leaves the bridge
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "config": map[string]interface{}{
			"has_key": cfg.APIKey != "", "model": cfg.Model, "approval": cfg.Approval}})
		return
	}
	var body struct {
		APIKey   *string `json:"api_key"`
		ClearKey bool    `json:"clear_key"`
		Model    *string `json:"model"`
		Approval *string `json:"approval"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		fail(w, err)
		return
	}
	if body.ClearKey {
		cfg.APIKey = ""
	} else if body.APIKey != nil && strings.TrimSpace(*body.APIKey) != "" {
		cfg.APIKey = strings.TrimSpace(*body.APIKey)
	}
	if body.Model != nil {
		cfg.Model = strings.TrimSpace(*body.Model)
	}
	if body.Approval != nil {
		if *body.Approval != "ask" && *body.Approval != "auto" {
			fail(w, errors.New("approval must be ask or auto"))
			return
		}
		cfg.Approval = *body.Approval
	}
	if err := m.saveConfig(cfg); err != nil {
		fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "config": map[string]interface{}{
		"has_key": cfg.APIKey != "", "model": cfg.Model, "approval": cfg.Approval}})
}

func (m *Manager) handleSessionAction(w http.ResponseWriter, r *http.Request, rest string) {
	parts := strings.SplitN(rest, "/", 2)
	if len(parts) != 2 {
		fail(w, errors.New("bad session path"))
		return
	}
	id, action := parts[0], parts[1]
	switch action {
	case "delete":
		chatsMu.Lock()
		chats := m.loadChats()
		kept := chats[:0]
		for _, c := range chats {
			if c.ID != id {
				kept = append(kept, c)
			}
		}
		err := m.saveChats(kept)
		chatsMu.Unlock()
		if err != nil {
			fail(w, err)
			return
		}
	case "rename":
		var body struct {
			Title string `json:"title"`
		}
		_ = json.NewDecoder(r.Body).Decode(&body)
		if _, err := m.updateChat(id, func(c *chat) bool { c.Title = body.Title; return true }); err != nil {
			fail(w, err)
			return
		}
	case "archive":
		var body struct {
			Archived *bool `json:"archived"`
		}
		_ = json.NewDecoder(r.Body).Decode(&body)
		archived := true
		if body.Archived != nil {
			archived = *body.Archived
		}
		if _, err := m.updateChat(id, func(c *chat) bool { c.Archived = archived; return true }); err != nil {
			fail(w, err)
			return
		}
	default:
		fail(w, errors.New("unknown session action"))
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
}

// handlePrompt streams one turn as Server-Sent Events until the done frame.
func (m *Manager) handlePrompt(w http.ResponseWriter, r *http.Request) {
	var body struct {
		SessionID string `json:"session_id"`
		Text      string `json:"text"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.SessionID == "" || strings.TrimSpace(body.Text) == "" {
		fail(w, errors.New("session_id and text are required"))
		return
	}
	flusher, ok := w.(http.Flusher)
	if !ok {
		fail(w, errors.New("streaming is not supported here"))
		return
	}
	frames, unsub := m.subscribe(body.SessionID)
	defer unsub()
	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache")
	w.WriteHeader(http.StatusOK)
	flusher.Flush()

	done := make(chan struct{})
	go func() {
		defer close(done)
		_ = m.prompt(context.Background(), body.SessionID, body.Text)
	}()
	for {
		select {
		case frame := <-frames:
			fmt.Fprintf(w, "data: %s\n\n", frame)
			flusher.Flush()
			var f struct {
				Type string `json:"type"`
			}
			if json.Unmarshal(frame, &f) == nil && f.Type == "done" {
				return
			}
		case <-done:
			// prompt publishes done before returning; drain briefly, then close
			select {
			case frame := <-frames:
				fmt.Fprintf(w, "data: %s\n\n", frame)
				flusher.Flush()
			case <-time.After(2 * time.Second):
			}
			return
		case <-r.Context().Done():
			return
		}
	}
}

func fail(w http.ResponseWriter, err error) {
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
