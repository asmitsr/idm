// Package gemini runs Google's Gemini CLI (npm @google/gemini-cli) for the app.
//
// The bridge installs the CLI with npm into ~/.local/share/gemini-cli and talks to one long-lived
// `gemini --acp` process: ACP (Agent Client Protocol), JSON-RPC 2.0 over stdio, the CLI's official
// programmatic mode for IDE integrations (https://geminicli.com/docs/cli/acp-mode/). Headless
// one-shot mode (`gemini -p --output-format stream-json`) is not used: ACP keeps sessions, streams
// message/thought/tool updates and asks the client for tool permission, which is what a chat needs.
//
// Auth: the user pastes a Gemini API key in the app; it is stored bridge-side only
// (~/.local/share/gemini-cli/config.json, 0600), passed to the CLI as GEMINI_API_KEY and never sent
// back to the app or logged. Without a key the CLI's own sign-in state is used as-is (a paid Code
// Assist licence / Vertex setup done outside the app); free individual and Google AI Pro/Ultra
// access moved to Antigravity CLI on 2026-06-18, so those accounts cannot sign in here.
//
// Chats are kept bridge-side (chats.json next to the config): the ACP session id, the transcript the
// app shows, and the workspace folder. A chat whose ACP session the running process does not know is
// resumed with session/load when the CLI offers it, else started fresh (the transcript stays).
package gemini

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"syscall"
	"time"
)

const (
	npmPackage     = "@google/gemini-cli"
	minNodeVersion = "20"
	startTimeout   = 2 * time.Minute
)

var errNotInstalled = errors.New("Gemini CLI is not installed (install it in the app: Settings > Gemini CLI)")

type rpcError struct {
	Code    int             `json:"code"`
	Message string          `json:"message"`
	Data    json.RawMessage `json:"data,omitempty"`
}

func (e *rpcError) Error() string { return fmt.Sprintf("Gemini CLI: %s (code %d)", e.Message, e.Code) }

type wireMessage struct {
	ID     json.RawMessage `json:"id,omitempty"`
	Method string          `json:"method,omitempty"`
	Params json.RawMessage `json:"params,omitempty"`
	Result json.RawMessage `json:"result,omitempty"`
	Error  *rpcError       `json:"error,omitempty"`
}

type rpcResult struct {
	result json.RawMessage
	err    error
}

// config is what the app set for Gemini CLI. APIKey is write-only from the app's side.
type config struct {
	APIKey   string `json:"api_key,omitempty"`
	Model    string `json:"model,omitempty"`
	Approval string `json:"approval,omitempty"` // "ask" (default) or "auto"
}

// chat is one conversation as the app lists it; Messages is the transcript it shows.
type chat struct {
	ID         string    `json:"id"`
	ACPSession string    `json:"acp_session,omitempty"`
	Title      string    `json:"title"`
	Cwd        string    `json:"cwd"`
	Model      string    `json:"model,omitempty"`
	Archived   bool      `json:"archived,omitempty"`
	CreatedAt  int64     `json:"created_at"`
	UpdatedAt  int64     `json:"updated_at"`
	Messages   []message `json:"messages,omitempty"`
}

type message struct {
	Role      string   `json:"role"` // user | assistant
	Content   string   `json:"content"`
	Thought   string   `json:"thought,omitempty"`
	Tools     []string `json:"tools,omitempty"`
	CreatedAt int64    `json:"created_at"`
}

// pendingPermission is a session/request_permission waiting for the app's answer.
type pendingPermission struct {
	Key       string          `json:"key"`
	SessionID string          `json:"session_id"`
	Params    json.RawMessage `json:"params"`
	Received  time.Time       `json:"received"`
	rawID     json.RawMessage
	gen       int64
}

type process struct {
	gen     int64
	cmd     *exec.Cmd
	stdin   io.WriteCloser
	writeMu sync.Mutex
	exited  chan struct{}

	mu      sync.Mutex
	nextID  int64
	calls   map[int64]chan rpcResult
	loaded  map[string]bool // ACP session ids this process owns
	canLoad bool
	model   string
	keySet  bool
}

// Manager owns the Gemini CLI process and serves /api/gemini/.
type Manager struct {
	HomeDir      string
	WorkspaceDir string
	// BinPath is the --gemini-bin flag: an existing `gemini` executable instead of the app's install.
	BinPath string

	root string

	jobMu sync.Mutex
	job   *installJob

	mu       sync.Mutex
	proc     *process
	gen      int64
	starting chan struct{}
	startErr error
	logs     []string

	evMu     sync.Mutex
	pending  map[string]*pendingPermission
	reqCount int64
	running  map[string]bool // chat id -> a turn is running
	subs     map[string]map[chan []byte]struct{}
}

func NewManager(homeDir, workspaceDir, binPath string) *Manager {
	binPath = strings.TrimSpace(binPath)
	if binPath == "~" || strings.HasPrefix(binPath, "~/") {
		binPath = filepath.Join(homeDir, strings.TrimPrefix(binPath, "~"))
	}
	return &Manager{
		HomeDir:      homeDir,
		WorkspaceDir: workspaceDir,
		BinPath:      binPath,
		root:         filepath.Join(homeDir, ".local", "share", "gemini-cli"),
		pending:      make(map[string]*pendingPermission),
		running:      make(map[string]bool),
		subs:         make(map[string]map[chan []byte]struct{}),
	}
}

func (m *Manager) configPath() string { return filepath.Join(m.root, "config.json") }
func (m *Manager) chatsPath() string  { return filepath.Join(m.root, "chats.json") }

// entryJS is the installed CLI's entry point (the npm bin `gemini` -> bundle/gemini.js).
func (m *Manager) entryJS() string {
	for _, rel := range []string{
		filepath.Join("node_modules", "@google", "gemini-cli", "bundle", "gemini.js"),
		filepath.Join("node_modules", "@google", "gemini-cli", "dist", "index.js"),
	} {
		p := filepath.Join(m.root, rel)
		if fi, err := os.Stat(p); err == nil && !fi.IsDir() {
			return p
		}
	}
	return ""
}

// Installed reports whether a runnable Gemini CLI is in place.
func (m *Manager) Installed() bool {
	if m.BinPath != "" {
		fi, err := os.Stat(m.BinPath)
		return err == nil && !fi.IsDir()
	}
	return m.entryJS() != ""
}

// Version is the installed package version, read from its package.json (no Node start needed).
func (m *Manager) Version() string {
	if m.BinPath != "" {
		return m.toolVersion(m.BinPath)
	}
	b, err := os.ReadFile(filepath.Join(m.root, "node_modules", "@google", "gemini-cli", "package.json"))
	if err != nil {
		return ""
	}
	var pkg struct {
		Version string `json:"version"`
	}
	if json.Unmarshal(b, &pkg) != nil {
		return ""
	}
	return pkg.Version
}

func (m *Manager) toolVersion(bin string) string {
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, bin, "--version")
	cmd.Env = m.env()
	out, err := cmd.Output()
	if err != nil {
		return ""
	}
	v := strings.TrimSpace(string(out))
	if i := strings.IndexByte(v, '\n'); i >= 0 {
		v = strings.TrimSpace(v[:i])
	}
	return v
}

// termuxPrefix is Termux's $PREFIX (…/files/usr), or "" when not on Android (same rule as pkg/dsh).
func (m *Manager) termuxPrefix() string {
	if runtime.GOOS != "android" {
		return ""
	}
	if p := os.Getenv("PREFIX"); p != "" {
		return p
	}
	return filepath.Join(filepath.Dir(m.HomeDir), "usr")
}

func (m *Manager) android() bool { return m.termuxPrefix() != "" }

// env is the environment the CLI, Node and npm run with: the bridge's own, without NODE_OPTIONS,
// with a TMPDIR on Android, and the API key when the user set one.
func (m *Manager) env() []string {
	cfg := m.loadConfig()
	env := make([]string, 0, len(os.Environ())+2)
	hasTmp := false
	for _, e := range os.Environ() {
		if strings.HasPrefix(e, "NODE_OPTIONS=") || strings.HasPrefix(e, "GEMINI_API_KEY=") {
			continue
		}
		if strings.HasPrefix(e, "TMPDIR=") && len(e) > len("TMPDIR=") {
			hasTmp = true
		}
		env = append(env, e)
	}
	if p := m.termuxPrefix(); p != "" && !hasTmp {
		env = append(env, "TMPDIR="+filepath.Join(p, "tmp"))
	}
	if cfg.APIKey != "" {
		env = append(env, "GEMINI_API_KEY="+cfg.APIKey)
	}
	return env
}

// nodeBin is the Node.js the CLI runs on: Termux's package on Android, else `node` on PATH.
func (m *Manager) nodeBin() string {
	if p := m.termuxPrefix(); p != "" {
		bin := filepath.Join(p, "bin", "node")
		if fi, err := os.Stat(bin); err == nil && !fi.IsDir() {
			return bin
		}
		return ""
	}
	bin, err := exec.LookPath("node")
	if err != nil {
		return ""
	}
	return bin
}

func (m *Manager) npmBin() string {
	if p := m.termuxPrefix(); p != "" {
		bin := filepath.Join(p, "bin", "npm")
		if fi, err := os.Stat(bin); err == nil && !fi.IsDir() {
			return bin
		}
		return ""
	}
	bin, err := exec.LookPath("npm")
	if err != nil {
		return ""
	}
	return bin
}

func (m *Manager) nodeVersion() string {
	node := m.nodeBin()
	if node == "" {
		return ""
	}
	return m.toolVersion(node)
}

func (m *Manager) loadConfig() config {
	var cfg config
	b, err := os.ReadFile(m.configPath())
	if err == nil {
		_ = json.Unmarshal(b, &cfg)
	}
	if cfg.Approval == "" {
		cfg.Approval = "ask"
	}
	return cfg
}

func (m *Manager) saveConfig(cfg config) error {
	b, err := json.MarshalIndent(cfg, "", "  ")
	if err != nil {
		return err
	}
	// 0600: the file holds the API key
	return writeFileAtomic(m.configPath(), b, 0o600)
}

func writeFileAtomic(path string, data []byte, perm os.FileMode) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, data, perm); err != nil {
		return err
	}
	if err := os.Chmod(tmp, perm); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return os.Rename(tmp, path)
}

func (m *Manager) addLog(line string) {
	line = time.Now().Format("15:04:05.0 ") + line
	m.mu.Lock()
	defer m.mu.Unlock()
	m.logs = append(m.logs, line)
	if len(m.logs) > 300 {
		m.logs = m.logs[len(m.logs)-300:]
	}
}

func (m *Manager) recentLogs(n int) []string {
	m.mu.Lock()
	defer m.mu.Unlock()
	if len(m.logs) <= n {
		return append([]string(nil), m.logs...)
	}
	return append([]string(nil), m.logs[len(m.logs)-n:]...)
}

// --- process lifecycle -------------------------------------------------------------------------

func (p *process) alive() bool {
	select {
	case <-p.exited:
		return false
	default:
		return true
	}
}

func (m *Manager) liveProc() *process {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.proc != nil && m.proc.alive() && m.starting == nil {
		return m.proc
	}
	return nil
}

// Running reports whether the CLI is up and initialized.
func (m *Manager) Running() bool { return m.liveProc() != nil }

// Ensure starts the CLI when it is not running. A process started with another model or key state
// is restarted first, unless a turn is running (then the new settings apply at its next start).
func (m *Manager) Ensure(ctx context.Context) (*process, error) {
	for {
		m.mu.Lock()
		if m.starting != nil {
			wait := m.starting
			m.mu.Unlock()
			select {
			case <-wait:
			case <-ctx.Done():
				return nil, ctx.Err()
			}
			m.mu.Lock()
			err, p := m.startErr, m.proc
			m.mu.Unlock()
			if p != nil && p.alive() {
				return p, nil
			}
			if err != nil {
				return nil, err
			}
			continue
		}
		if m.proc != nil && m.proc.alive() {
			p := m.proc
			m.mu.Unlock()
			cfg := m.loadConfig()
			if (p.model != cfg.Model || p.keySet != (cfg.APIKey != "")) && !m.busy() {
				m.addLog("settings changed: restarting Gemini CLI")
				m.stopProcess(p)
				continue
			}
			return p, nil
		}
		done := make(chan struct{})
		m.starting = done
		m.mu.Unlock()

		p, err := m.start()

		m.mu.Lock()
		m.startErr = err
		m.starting = nil
		m.mu.Unlock()
		close(done)
		if err != nil {
			return nil, err
		}
		return p, nil
	}
}

func (m *Manager) busy() bool {
	m.evMu.Lock()
	defer m.evMu.Unlock()
	return len(m.running) > 0 || len(m.pending) > 0
}

func (m *Manager) command(cfg config) (*exec.Cmd, error) {
	args := []string{"--acp"}
	if cfg.Model != "" {
		args = append(args, "--model", cfg.Model)
	}
	if m.BinPath != "" {
		cmd := exec.Command(m.BinPath, args...)
		cmd.Env = m.env()
		return cmd, nil
	}
	entry := m.entryJS()
	if entry == "" {
		return nil, errNotInstalled
	}
	node := m.nodeBin()
	if node == "" {
		return nil, fmt.Errorf("Node.js was not found: Gemini CLI needs Node.js %s or newer", minNodeVersion)
	}
	cmd := exec.Command(node, append([]string{entry}, args...)...)
	cmd.Env = m.env()
	return cmd, nil
}

func (m *Manager) start() (*process, error) {
	cfg := m.loadConfig()
	cmd, err := m.command(cfg)
	if err != nil {
		return nil, err
	}
	dir := m.WorkspaceDir
	if fi, err := os.Stat(dir); dir == "" || err != nil || !fi.IsDir() {
		dir = m.HomeDir
	}
	cmd.Dir = dir
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	stdin, err := cmd.StdinPipe()
	if err != nil {
		return nil, err
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return nil, err
	}
	stderr, err := cmd.StderrPipe()
	if err != nil {
		return nil, err
	}
	if err := cmd.Start(); err != nil {
		return nil, fmt.Errorf("starting Gemini CLI: %w", err)
	}

	m.mu.Lock()
	m.gen++
	p := &process{gen: m.gen, cmd: cmd, stdin: stdin, exited: make(chan struct{}),
		calls: make(map[int64]chan rpcResult), loaded: make(map[string]bool),
		model: cfg.Model, keySet: cfg.APIKey != ""}
	m.proc = p
	m.mu.Unlock()
	m.addLog(fmt.Sprintf("starting Gemini CLI (pid %d)", cmd.Process.Pid))

	go func() {
		sc := bufio.NewScanner(stderr)
		sc.Buffer(make([]byte, 64<<10), 1<<20)
		for sc.Scan() {
			if t := strings.TrimSpace(sc.Text()); t != "" {
				m.addLog(t)
			}
		}
	}()
	readerDone := make(chan struct{})
	go func() {
		defer close(readerDone)
		m.readLoop(p, stdout)
	}()
	go func() {
		<-readerDone
		_ = cmd.Wait()
		close(p.exited)
		m.onExit(p)
	}()

	ctx, cancel := context.WithTimeout(context.Background(), startTimeout)
	defer cancel()
	info, err := m.call(ctx, p, "initialize", map[string]interface{}{
		"protocolVersion": 1,
		"clientCapabilities": map[string]interface{}{
			"fs":       map[string]interface{}{"readTextFile": false, "writeTextFile": false},
			"terminal": false,
		},
		"clientInfo": map[string]interface{}{"name": "idm-bridge", "version": "1"},
	})
	if err != nil {
		m.stopProcess(p)
		if logs := m.recentLogs(6); len(logs) > 0 {
			return nil, fmt.Errorf("Gemini CLI did not start: %v (%s)", err, strings.Join(logs, " | "))
		}
		return nil, fmt.Errorf("Gemini CLI did not start: %w", err)
	}
	var init struct {
		AgentCapabilities struct {
			LoadSession bool `json:"loadSession"`
		} `json:"agentCapabilities"`
		AuthMethods []struct {
			ID   string `json:"id"`
			Name string `json:"name"`
		} `json:"authMethods"`
	}
	_ = json.Unmarshal(info, &init)
	p.canLoad = init.AgentCapabilities.LoadSession
	// ACP authenticate must run up front: with a key set, pick the advertised API-key method
	// (a stale cached sign-in otherwise outranks GEMINI_API_KEY and turns fail silently);
	// without a key, try the first advertised method (its own cached sign-in).
	if len(init.AuthMethods) > 0 {
		methodID := init.AuthMethods[0].ID
		if cfg.APIKey != "" {
			for _, am := range init.AuthMethods {
				if strings.Contains(strings.ToLower(am.ID+" "+am.Name), "api") {
					methodID = am.ID
					break
				}
			}
		}
		if _, err := m.call(ctx, p, "authenticate", map[string]interface{}{"methodId": methodID}); err != nil {
			m.addLog("authenticate: " + err.Error())
			if cfg.APIKey != "" {
				return nil, fmt.Errorf("Gemini CLI authentication failed (check the API key in Settings): %w", err)
			}
		}
	}
	m.addLog("Gemini CLI ready")
	return p, nil
}

func (m *Manager) onExit(p *process) {
	p.mu.Lock()
	calls := p.calls
	p.calls = make(map[int64]chan rpcResult)
	p.mu.Unlock()
	for _, ch := range calls {
		ch <- rpcResult{err: errors.New("Gemini CLI exited")}
	}
	m.evMu.Lock()
	for k, r := range m.pending {
		if r.gen == p.gen {
			delete(m.pending, k)
		}
	}
	m.evMu.Unlock()
	m.addLog("Gemini CLI exited")
}

func (m *Manager) stopProcess(p *process) {
	if p.cmd.Process != nil {
		// the whole group: the CLI's shell tools must not outlive it
		_ = syscall.Kill(-p.cmd.Process.Pid, syscall.SIGTERM)
		go func() {
			select {
			case <-p.exited:
			case <-time.After(5 * time.Second):
				_ = syscall.Kill(-p.cmd.Process.Pid, syscall.SIGKILL)
			}
		}()
	}
	_ = p.stdin.Close()
}

// Stop ends the CLI process (running turns end with it).
func (m *Manager) Stop() {
	m.mu.Lock()
	p := m.proc
	m.mu.Unlock()
	if p != nil && p.alive() {
		m.stopProcess(p)
	}
}

// StopAll is Stop, for bridge shutdown.
func (m *Manager) StopAll() { m.Stop() }

// --- JSON-RPC ----------------------------------------------------------------------------------

func (m *Manager) write(p *process, v interface{}) error {
	b, err := json.Marshal(v)
	if err != nil {
		return err
	}
	p.writeMu.Lock()
	defer p.writeMu.Unlock()
	_, err = p.stdin.Write(append(b, '\n'))
	return err
}

func (m *Manager) call(ctx context.Context, p *process, method string, params interface{}) (json.RawMessage, error) {
	p.mu.Lock()
	p.nextID++
	id := p.nextID
	ch := make(chan rpcResult, 1)
	p.calls[id] = ch
	p.mu.Unlock()
	if err := m.write(p, map[string]interface{}{"jsonrpc": "2.0", "id": id, "method": method, "params": params}); err != nil {
		p.mu.Lock()
		delete(p.calls, id)
		p.mu.Unlock()
		return nil, err
	}
	select {
	case r := <-ch:
		return r.result, r.err
	case <-ctx.Done():
		p.mu.Lock()
		delete(p.calls, id)
		p.mu.Unlock()
		return nil, ctx.Err()
	}
}

func (m *Manager) notify(p *process, method string, params interface{}) error {
	return m.write(p, map[string]interface{}{"jsonrpc": "2.0", "method": method, "params": params})
}

func (m *Manager) readLoop(p *process, r io.Reader) {
	sc := bufio.NewScanner(r)
	sc.Buffer(make([]byte, 64<<10), 16<<20)
	for sc.Scan() {
		line := sc.Bytes()
		if len(line) == 0 {
			continue
		}
		var msg wireMessage
		if json.Unmarshal(line, &msg) != nil {
			continue
		}
		switch {
		case msg.Method == "session/update":
			m.onUpdate(msg.Params)
		case msg.Method == "session/request_permission" && len(msg.ID) > 0:
			m.onPermission(p, msg)
		case msg.Method != "" && len(msg.ID) > 0:
			// fs/terminal proxying is not offered (see initialize): decline so nothing hangs
			_ = m.write(p, map[string]interface{}{"jsonrpc": "2.0", "id": json.RawMessage(msg.ID),
				"error": map[string]interface{}{"code": -32601, "message": "not supported by this client"}})
		case len(msg.ID) > 0:
			var id int64
			if json.Unmarshal(msg.ID, &id) != nil {
				continue
			}
			p.mu.Lock()
			ch := p.calls[id]
			delete(p.calls, id)
			p.mu.Unlock()
			if ch != nil {
				if msg.Error != nil {
					ch <- rpcResult{err: msg.Error}
				} else {
					ch <- rpcResult{result: msg.Result}
				}
			}
		}
	}
}

// onUpdate relays one session/update to the chat's subscribers (the prompt handler accumulates).
func (m *Manager) onUpdate(params json.RawMessage) {
	var u struct {
		SessionID string          `json:"sessionId"`
		Update    json.RawMessage `json:"update"`
	}
	if json.Unmarshal(params, &u) != nil || u.SessionID == "" {
		return
	}
	chatID := m.chatIDForSession(u.SessionID)
	if chatID == "" {
		return
	}
	frame, _ := json.Marshal(map[string]interface{}{"type": "update", "update": json.RawMessage(u.Update)})
	m.publish(chatID, frame)
}

func (m *Manager) publish(chatID string, frame []byte) {
	m.evMu.Lock()
	subs := m.subs[chatID]
	chans := make([]chan []byte, 0, len(subs))
	for ch := range subs {
		chans = append(chans, ch)
	}
	m.evMu.Unlock()
	for _, ch := range chans {
		select {
		case ch <- frame:
		default: // a slow reader misses frames; the transcript on disk stays complete
		}
	}
}

func (m *Manager) subscribe(chatID string) (chan []byte, func()) {
	ch := make(chan []byte, 256)
	m.evMu.Lock()
	if m.subs[chatID] == nil {
		m.subs[chatID] = make(map[chan []byte]struct{})
	}
	m.subs[chatID][ch] = struct{}{}
	m.evMu.Unlock()
	return ch, func() {
		m.evMu.Lock()
		delete(m.subs[chatID], ch)
		m.evMu.Unlock()
	}
}

// onPermission parks a tool-permission request for the app, or answers it at once in auto mode.
func (m *Manager) onPermission(p *process, msg wireMessage) {
	var params struct {
		SessionID string `json:"sessionId"`
		Options   []struct {
			OptionID string `json:"optionId"`
			Kind     string `json:"kind"`
		} `json:"options"`
	}
	_ = json.Unmarshal(msg.Params, &params)
	if m.loadConfig().Approval == "auto" {
		for _, o := range params.Options {
			if strings.HasPrefix(o.Kind, "allow") {
				m.answerPermission(p, msg.ID, o.OptionID)
				return
			}
		}
	}
	m.evMu.Lock()
	m.reqCount++
	key := fmt.Sprintf("perm-%d", m.reqCount)
	chatID := m.chatIDForSessionLocked(params.SessionID)
	m.pending[key] = &pendingPermission{Key: key, SessionID: chatID, Params: msg.Params,
		Received: time.Now(), rawID: msg.ID, gen: p.gen}
	m.evMu.Unlock()
	if chatID != "" {
		frame, _ := json.Marshal(map[string]interface{}{"type": "permission", "key": key, "params": json.RawMessage(msg.Params)})
		m.publish(chatID, frame)
	}
}

func (m *Manager) answerPermission(p *process, rawID json.RawMessage, optionID string) {
	outcome := map[string]interface{}{"outcome": "cancelled"}
	if optionID != "" {
		outcome = map[string]interface{}{"outcome": "selected", "optionId": optionID}
	}
	_ = m.write(p, map[string]interface{}{"jsonrpc": "2.0", "id": json.RawMessage(rawID),
		"result": map[string]interface{}{"outcome": outcome}})
}

// ReplyPermission answers a parked permission request (optionID "" = cancelled).
func (m *Manager) ReplyPermission(key, optionID string) error {
	m.evMu.Lock()
	req := m.pending[key]
	delete(m.pending, key)
	m.evMu.Unlock()
	if req == nil {
		return errors.New("that permission request is no longer waiting")
	}
	p := m.liveProc()
	if p == nil || p.gen != req.gen {
		return errors.New("Gemini CLI restarted; the request is gone")
	}
	m.answerPermission(p, req.rawID, optionID)
	return nil
}

// PendingPermissions lists the requests waiting for an answer.
func (m *Manager) PendingPermissions() []*pendingPermission {
	m.evMu.Lock()
	defer m.evMu.Unlock()
	out := make([]*pendingPermission, 0, len(m.pending))
	for _, r := range m.pending {
		out = append(out, r)
	}
	return out
}
