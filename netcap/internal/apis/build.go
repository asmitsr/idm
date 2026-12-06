package apis

import (
	"bytes"
	"context"
	"crypto/sha256"
	"crypto/tls"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"mime"
	"mime/multipart"
	"net/http"
	"net/textproto"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"antigem/netcap/internal/flow"
)

// ---- the transport (the service sends and records; tests use the plain one) ----

// Outgoing is one request to send.
type Outgoing struct {
	Workspace       string
	Method          string
	URL             string
	Header          [][2]string
	Body            func() (io.ReadCloser, int64, error) // nil = no body; opened again for redirects
	FollowRedirects bool
	VerifyTLS       bool
	Timeout         time.Duration
	Record          bool          // keep it in the workspace's history (session api:<workspace>)
	Info            *flow.APIInfo // what the history shows
}

// Incoming is the answer.
type Incoming struct {
	Flow          int64 // the recorded flow (0 = not recorded)
	Status        int
	Reason        string
	Proto         string
	Header        [][2]string
	ReqHeader     [][2]string // the headers as sent (with the ones the client added)
	Body          []byte      // decoded (Content-Encoding removed), at most MaxBody bytes
	BodyTruncated bool
	Size          int64 // body bytes on the wire
	Ms            float64
}

// MaxBody is how much of an answer scripts see.
const MaxBody = 16 << 20

// Transport sends requests.
type Transport interface {
	// RoundTrip sends one request. A failed send that was recorded returns its Incoming (with Flow) and the error.
	RoundTrip(ctx context.Context, o *Outgoing) (*Incoming, error)
	// Annotate updates the history entry of a recorded send (test results).
	Annotate(ws string, flowID int64, info flow.APIInfo)
}

// directTransport is a plain HTTP client that records nothing.
type directTransport struct{}

func (directTransport) Annotate(string, int64, flow.APIInfo) {}

func (directTransport) RoundTrip(ctx context.Context, o *Outgoing) (*Incoming, error) {
	tr := &http.Transport{TLSClientConfig: &tls.Config{InsecureSkipVerify: !o.VerifyTLS}, DisableCompression: true, ForceAttemptHTTP2: true}
	defer tr.CloseIdleConnections()
	c := &http.Client{Transport: tr}
	if !o.FollowRedirects {
		c.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
	}
	return Do(ctx, c, o)
}

// Do sends o with an HTTP client (shared by the plain transport and the service's own sends that aren't recorded).
func Do(ctx context.Context, c *http.Client, o *Outgoing) (*Incoming, error) {
	req, err := NewHTTPRequest(ctx, o)
	if err != nil {
		return nil, err
	}
	timeout := o.Timeout
	if timeout <= 0 {
		timeout = 30 * time.Second
	}
	ctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	req = req.WithContext(ctx)
	start := time.Now()
	resp, err := c.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	in := &Incoming{Status: resp.StatusCode, Reason: Reason(resp), Proto: resp.Proto, ReqHeader: headerList(req.Header)}
	in.Header = headerList(resp.Header)
	var buf bytes.Buffer
	n, rerr := io.Copy(&buf, io.LimitReader(resp.Body, MaxBody+1))
	rest, _ := io.Copy(io.Discard, resp.Body)
	in.Size = n + rest
	data := buf.Bytes()
	if len(data) > MaxBody {
		data, in.BodyTruncated = data[:MaxBody], true
	}
	in.Body = DecodeBody(data, resp.Header.Get("Content-Encoding"), in.BodyTruncated)
	in.Ms = float64(time.Since(start).Microseconds()) / 1000
	if rerr != nil {
		return in, fmt.Errorf("reading the answer: %w", rerr)
	}
	return in, nil
}

// DecodeBodyFunc removes a Content-Encoding (set by the service to the engine's decoder).
var DecodeBodyFunc func(data []byte, encoding string) ([]byte, error)

// DecodeBody removes the Content-Encoding when it can (a cut body stays as it is).
func DecodeBody(data []byte, enc string, truncated bool) []byte {
	if enc == "" || enc == "identity" || truncated || DecodeBodyFunc == nil {
		return data
	}
	if d, err := DecodeBodyFunc(data, enc); err == nil {
		return d
	}
	return data
}

// Reason is the status line's text ("OK").
func Reason(resp *http.Response) string {
	r := strings.TrimSpace(strings.TrimPrefix(resp.Status, strconv.Itoa(resp.StatusCode)))
	if r == "" {
		r = http.StatusText(resp.StatusCode)
	}
	return r
}

func headerList(h http.Header) [][2]string {
	return [][2]string(flow.FromHTTP(h, ""))
}

// NewHTTPRequest makes the http.Request of o (headers in order, Host taken from a Host header).
func NewHTTPRequest(ctx context.Context, o *Outgoing) (*http.Request, error) {
	var body io.ReadCloser
	var size int64
	if o.Body != nil {
		b, n, err := o.Body()
		if err != nil {
			return nil, err
		}
		body, size = b, n
	}
	var rb io.Reader
	if body != nil && size != 0 {
		rb = body
	} else if body != nil {
		body.Close()
		body = nil
	}
	req, err := http.NewRequestWithContext(ctx, o.Method, o.URL, rb)
	if err != nil {
		if body != nil {
			body.Close()
		}
		return nil, err
	}
	if body != nil {
		req.Body = body
		req.ContentLength = size
		if o.Body != nil {
			req.GetBody = func() (io.ReadCloser, error) { b, _, err := o.Body(); return b, err }
		}
	}
	for _, kv := range o.Header {
		if strings.EqualFold(kv[0], "Host") {
			req.Host = kv[1]
			continue
		}
		if strings.EqualFold(kv[0], "Content-Length") {
			continue
		}
		req.Header[textproto.CanonicalMIMEHeaderKey(kv[0])] = append(req.Header[textproto.CanonicalMIMEHeaderKey(kv[0])], kv[1])
	}
	if _, ok := req.Header["User-Agent"]; !ok {
		req.Header.Set("User-Agent", "IDMAPIs/1.0")
	}
	if _, ok := req.Header["Accept"]; !ok {
		req.Header.Set("Accept", "*/*")
	}
	return req, nil
}

// ---- building a request from the file format ----

type prepared struct {
	method, url string
	header      [][2]string
	body        func() (io.ReadCloser, int64, error)
	bodyText    string // text bodies, for pm.request.body in tests and the code export
	bodyMode    string
	form        []KV // multipart, resolved (code export)
	file        string
	follow      bool
	verify      bool
	timeout     time.Duration
	cleanup     []string
	offline     bool
}

func (p *prepared) close() {
	for _, f := range p.cleanup {
		os.Remove(f)
	}
}

func hasHeader(h [][2]string, name string) bool {
	for _, kv := range h {
		if strings.EqualFold(kv[0], name) {
			return true
		}
	}
	return false
}

// encodeQuery percent-encodes what can't stay in a query (like Postman: % is left alone, so encoded values pass).
func encodeQuery(s string, key bool) string {
	var b strings.Builder
	for i := 0; i < len(s); i++ {
		c := s[i]
		if c <= 0x20 || c >= 0x7f || c == '"' || c == '#' || c == '&' || c == '\'' || c == '<' || c == '>' || (key && c == '=') {
			fmt.Fprintf(&b, "%%%02X", c)
			continue
		}
		b.WriteByte(c)
	}
	return b.String()
}

func formEncode(fields []KV, sc *scopes) string {
	var parts []string
	for _, f := range fields {
		if !f.On || f.Key == "" {
			continue
		}
		parts = append(parts, url.QueryEscape(sc.resolve(f.Key))+"="+url.QueryEscape(sc.resolve(f.Value)))
	}
	return strings.Join(parts, "&")
}

// prepare resolves variables and builds the request (auth = the effective one, already inherited).
func (m *Manager) prepare(ctx context.Context, ws string, r *Request, auth *Auth, sc *scopes) (*prepared, error) {
	return m.prepareWith(ctx, ws, r, auth, sc, false)
}

// prepareOffline is prepare for the code export: no token request (a cached token or a placeholder) and no
// multipart body (the form fields are enough).
func (m *Manager) prepareOffline(ctx context.Context, ws string, r *Request, auth *Auth, sc *scopes) (*prepared, error) {
	return m.prepareWith(ctx, ws, r, auth, sc, true)
}

func (m *Manager) prepareWith(ctx context.Context, ws string, r *Request, auth *Auth, sc *scopes, offline bool) (*prepared, error) {
	p := &prepared{offline: offline, method: strings.ToUpper(strings.TrimSpace(sc.resolve(r.Method))), follow: true, verify: true, timeout: 30 * time.Second}
	if p.method == "" {
		p.method = "GET"
	}
	if st := r.Settings; st != nil {
		if st.FollowRedirects != nil {
			p.follow = *st.FollowRedirects
		}
		if st.VerifyTLS != nil {
			p.verify = *st.VerifyTLS
		}
		if st.TimeoutMs > 0 {
			p.timeout = min(time.Duration(st.TimeoutMs)*time.Millisecond, 10*time.Minute)
		}
	}
	raw := strings.TrimSpace(sc.resolve(r.URL))
	if raw == "" {
		return nil, errors.New("the request has no URL")
	}
	if !strings.Contains(raw, "://") {
		raw = "http://" + raw
	}
	frag := ""
	if i := strings.IndexByte(raw, '#'); i >= 0 {
		raw, frag = raw[:i], raw[i:]
	}
	_ = frag // fragments are not sent
	var query []string
	for _, kv := range r.Params {
		if !kv.On || kv.Key == "" {
			continue
		}
		query = append(query, encodeQuery(sc.resolve(kv.Key), true)+"="+encodeQuery(sc.resolve(kv.Value), false))
	}
	for _, kv := range r.Headers {
		if !kv.On || strings.TrimSpace(kv.Key) == "" {
			continue
		}
		p.header = append(p.header, [2]string{strings.TrimSpace(sc.resolve(kv.Key)), sc.resolve(kv.Value)})
	}
	// auth
	if auth != nil {
		switch auth.Type {
		case "bearer":
			if tok := strings.TrimSpace(sc.resolve(auth.Token)); tok != "" && !hasHeader(p.header, "Authorization") {
				p.header = append(p.header, [2]string{"Authorization", "Bearer " + tok})
			}
		case "basic":
			if !hasHeader(p.header, "Authorization") {
				cred := sc.resolve(auth.Username) + ":" + sc.resolve(auth.Password)
				p.header = append(p.header, [2]string{"Authorization", "Basic " + base64.StdEncoding.EncodeToString([]byte(cred))})
			}
		case "apikey":
			key, val := strings.TrimSpace(sc.resolve(auth.Key)), sc.resolve(auth.Value)
			if key != "" {
				if auth.In == "query" {
					query = append(query, encodeQuery(key, true)+"="+encodeQuery(val, false))
				} else if !hasHeader(p.header, key) {
					p.header = append(p.header, [2]string{key, val})
				}
			}
		case "oauth2_cc":
			if !hasHeader(p.header, "Authorization") {
				if offline {
					tokenURL := strings.TrimSpace(sc.resolve(auth.TokenURL))
					val := "Bearer <a token from " + tokenURL + ">"
					if t, ok := m.tokens.get(oauthKey(tokenURL, sc.resolve(auth.ClientID), sc.resolve(auth.ClientSecret), sc.resolve(auth.Scope))); ok {
						val = t.typ + " " + t.token
					}
					p.header = append(p.header, [2]string{"Authorization", val})
					break
				}
				tok, typ, err := m.oauthToken(ctx, ws, auth, sc, p.verify)
				if err != nil {
					return nil, fmt.Errorf("oauth2 token: %w", err)
				}
				p.header = append(p.header, [2]string{"Authorization", typ + " " + tok})
			}
		}
	}
	if len(query) > 0 {
		sep := "?"
		if strings.Contains(raw, "?") {
			sep = "&"
			if strings.HasSuffix(raw, "?") || strings.HasSuffix(raw, "&") {
				sep = ""
			}
		}
		raw += sep + strings.Join(query, "&")
	}
	if left := unresolved(raw); len(left) > 0 {
		if u, err := url.Parse(raw); err != nil || u.Host == "" || strings.Contains(u.Host, "{") {
			return nil, fmt.Errorf("the URL %s has unknown variables: %s (set them in the environment, collection or globals)", raw, strings.Join(left, ", "))
		}
	}
	u, err := url.Parse(raw)
	if err != nil {
		return nil, fmt.Errorf("bad URL %s: %v", raw, err)
	}
	if u.Scheme != "http" && u.Scheme != "https" {
		return nil, fmt.Errorf("bad URL %s: only http and https", raw)
	}
	if u.Host == "" {
		return nil, fmt.Errorf("bad URL %s: no host", raw)
	}
	p.url = raw
	if err := m.body(ws, r.Body, sc, p); err != nil {
		p.close()
		return nil, err
	}
	return p, nil
}

func textBody(data []byte) func() (io.ReadCloser, int64, error) {
	return func() (io.ReadCloser, int64, error) {
		return io.NopCloser(bytes.NewReader(data)), int64(len(data)), nil
	}
}

func fileBody(path string) func() (io.ReadCloser, int64, error) {
	return func() (io.ReadCloser, int64, error) {
		f, err := os.Open(path)
		if err != nil {
			return nil, 0, err
		}
		st, err := f.Stat()
		if err != nil {
			f.Close()
			return nil, 0, err
		}
		return f, st.Size(), nil
	}
}

func typeByName(path string) string {
	if t := mime.TypeByExtension(strings.ToLower(filepath.Ext(path))); t != "" {
		return t
	}
	return "application/octet-stream"
}

func (m *Manager) body(ws string, b *Body, sc *scopes, p *prepared) error {
	if b == nil {
		return nil
	}
	setCT := func(ct string) {
		if ct != "" && !hasHeader(p.header, "Content-Type") {
			p.header = append(p.header, [2]string{"Content-Type", ct})
		}
	}
	p.bodyMode = b.Mode
	switch b.Mode {
	case "", "none":
		p.bodyMode = "none"
	case "json":
		p.bodyText = sc.resolve(b.Raw)
		p.body = textBody([]byte(p.bodyText))
		setCT("application/json")
	case "raw":
		p.bodyText = sc.resolve(b.Raw)
		p.body = textBody([]byte(p.bodyText))
		ct := strings.TrimSpace(sc.resolve(b.ContentType))
		if ct == "" {
			ct = "text/plain"
		}
		setCT(ct)
	case "urlencoded":
		p.bodyText = formEncode(b.Form, sc)
		p.body = textBody([]byte(p.bodyText))
		setCT("application/x-www-form-urlencoded")
	case "graphql":
		g := GraphQL{}
		if b.GraphQL != nil {
			g = *b.GraphQL
		}
		payload := map[string]any{"query": sc.resolve(g.Query)}
		if v := strings.TrimSpace(sc.resolve(g.Variables)); v != "" {
			var vars any
			if err := json.Unmarshal([]byte(v), &vars); err != nil {
				return fmt.Errorf("graphql variables are not JSON: %v", err)
			}
			payload["variables"] = vars
		}
		data, _ := json.Marshal(payload)
		p.bodyText = string(data)
		p.body = textBody(data)
		setCT("application/json")
	case "file":
		path := strings.TrimSpace(sc.resolve(b.File))
		if path == "" {
			return errors.New("body mode file: pick a file")
		}
		if st, err := os.Stat(path); (err != nil || st.IsDir()) && !p.offline {
			return fmt.Errorf("body file %s is not a readable file", path)
		}
		p.file = path
		p.body = fileBody(path)
		ct := strings.TrimSpace(sc.resolve(b.ContentType))
		if ct == "" {
			ct = typeByName(path)
		}
		setCT(ct)
	case "multipart":
		return m.multipart(ws, b.Form, sc, p, setCT)
	default:
		return fmt.Errorf("body mode %q is not known", b.Mode)
	}
	return nil
}

// multipart builds a multipart/form-data body (in memory, or in a temporary file when it has files).
func (m *Manager) multipart(ws string, form []KV, sc *scopes, p *prepared, setCT func(string)) error {
	var fields []KV
	files := false
	for _, f := range form {
		if !f.On || f.Key == "" {
			continue
		}
		r := KV{Key: sc.resolve(f.Key), Value: sc.resolve(f.Value), On: true, Type: f.Type}
		if f.Type == "file" {
			r.File = strings.TrimSpace(sc.resolve(f.File))
			if r.File == "" {
				r.File = strings.TrimSpace(r.Value)
			}
			if st, err := os.Stat(r.File); (err != nil || st.IsDir()) && !p.offline {
				return fmt.Errorf("form field %s: %s is not a readable file", r.Key, r.File)
			}
			files = true
		}
		fields = append(fields, r)
	}
	p.form = fields
	if p.offline {
		setCT("multipart/form-data")
		return nil
	}
	var w io.Writer
	var mem bytes.Buffer
	var tmp *os.File
	if files {
		dir := filepath.Join(m.opts.Root, ".tmp")
		if err := os.MkdirAll(dir, 0o700); err != nil {
			return err
		}
		f, err := os.CreateTemp(dir, "multipart-*.bin")
		if err != nil {
			return err
		}
		tmp = f
		p.cleanup = append(p.cleanup, f.Name())
		w = f
	} else {
		w = &mem
	}
	mw := multipart.NewWriter(w)
	for _, f := range fields {
		if f.Type != "file" {
			if err := mw.WriteField(f.Key, f.Value); err != nil {
				return err
			}
			continue
		}
		h := textproto.MIMEHeader{}
		h.Set("Content-Disposition", fmt.Sprintf(`form-data; name="%s"; filename="%s"`, quoteEscape(f.Key), quoteEscape(filepath.Base(f.File))))
		h.Set("Content-Type", typeByName(f.File))
		part, err := mw.CreatePart(h)
		if err != nil {
			return err
		}
		in, err := os.Open(f.File)
		if err != nil {
			return err
		}
		_, err = io.Copy(part, in)
		in.Close()
		if err != nil {
			return err
		}
	}
	if err := mw.Close(); err != nil {
		return err
	}
	setCT(mw.FormDataContentType())
	if tmp != nil {
		name := tmp.Name()
		if err := tmp.Close(); err != nil {
			return err
		}
		p.body = fileBody(name)
	} else {
		p.bodyText = mem.String()
		p.body = textBody(mem.Bytes())
	}
	return nil
}

var quoteEscaper = strings.NewReplacer("\\", "\\\\", `"`, "\\\"")

func quoteEscape(s string) string { return quoteEscaper.Replace(s) }

// effectiveAuth: the request's own, else the nearest folder's or the collection's (inner first); none at the top.
func effectiveAuth(r *Request, chain []*Container) *Auth {
	if !r.Auth.inherits() {
		return r.Auth
	}
	for i := len(chain) - 1; i >= 0; i-- {
		if !chain[i].Auth.inherits() {
			return chain[i].Auth
		}
	}
	return nil
}

// ---- OAuth 2 client credentials (the token is cached until it expires) ----

type cachedToken struct {
	token, typ string
	until      time.Time
}

type tokenCache struct {
	mu sync.Mutex
	m  map[string]cachedToken
}

func (c *tokenCache) get(key string) (cachedToken, bool) {
	c.mu.Lock()
	defer c.mu.Unlock()
	t, ok := c.m[key]
	if ok && time.Now().After(t.until) {
		delete(c.m, key)
		ok = false
	}
	return t, ok
}

func (c *tokenCache) put(key string, t cachedToken) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.m == nil {
		c.m = map[string]cachedToken{}
	}
	c.m[key] = t
}

func oauthKey(tokenURL, id, secret, scope string) string {
	sum := sha256.Sum256([]byte(tokenURL + "\x00" + id + "\x00" + secret + "\x00" + scope))
	return hex.EncodeToString(sum[:])
}

func (m *Manager) oauthToken(ctx context.Context, ws string, a *Auth, sc *scopes, verify bool) (string, string, error) {
	tokenURL := strings.TrimSpace(sc.resolve(a.TokenURL))
	id, secret, scope := sc.resolve(a.ClientID), sc.resolve(a.ClientSecret), sc.resolve(a.Scope)
	if tokenURL == "" {
		return "", "", errors.New("no token URL")
	}
	key := oauthKey(tokenURL, id, secret, scope)
	if t, ok := m.tokens.get(key); ok {
		return t.token, t.typ, nil
	}
	form := url.Values{"grant_type": {"client_credentials"}}
	if scope != "" {
		form.Set("scope", scope)
	}
	header := [][2]string{{"Content-Type", "application/x-www-form-urlencoded"}, {"Accept", "application/json"}}
	if a.ClientAuth == "body" {
		form.Set("client_id", id)
		form.Set("client_secret", secret)
	} else {
		header = append(header, [2]string{"Authorization", "Basic " + base64.StdEncoding.EncodeToString([]byte(id+":"+secret))})
	}
	data := []byte(form.Encode())
	in, err := m.opts.Transport.RoundTrip(ctx, &Outgoing{Workspace: ws, Method: "POST", URL: tokenURL, Header: header, Body: textBody(data),
		FollowRedirects: true, VerifyTLS: verify, Timeout: 30 * time.Second})
	if err != nil {
		return "", "", err
	}
	if in.Status >= 400 {
		return "", "", fmt.Errorf("%s answered %d: %s", tokenURL, in.Status, cutStr(string(in.Body), 300))
	}
	var tok struct {
		AccessToken string `json:"access_token"`
		TokenType   string `json:"token_type"`
		ExpiresIn   text   `json:"expires_in"`
	}
	if json.Unmarshal(in.Body, &tok) != nil || tok.AccessToken == "" {
		if v, err := url.ParseQuery(string(in.Body)); err == nil && v.Get("access_token") != "" { // GitHub-style form answers
			tok.AccessToken, tok.TokenType, tok.ExpiresIn = v.Get("access_token"), v.Get("token_type"), text(v.Get("expires_in"))
		}
	}
	if tok.AccessToken == "" {
		return "", "", fmt.Errorf("%s gave no access_token: %s", tokenURL, cutStr(string(in.Body), 300))
	}
	typ := "Bearer"
	if t := strings.TrimSpace(tok.TokenType); t != "" && !strings.EqualFold(t, "bearer") {
		typ = t
	}
	life := time.Hour
	if n, err := strconv.ParseFloat(strings.Trim(string(tok.ExpiresIn), `"`), 64); err == nil && n > 0 {
		life = time.Duration(n) * time.Second
	}
	if life > time.Minute {
		life -= 30 * time.Second
	}
	m.tokens.put(key, cachedToken{token: tok.AccessToken, typ: typ, until: time.Now().Add(life)})
	return tok.AccessToken, typ, nil
}

func cutStr(s string, n int) string {
	if len(s) <= n {
		return s
	}
	cut := n
	for cut > 0 && !utf8Start(s[cut]) {
		cut--
	}
	return s[:cut] + "…"
}

func utf8Start(b byte) bool { return b&0xC0 != 0x80 }
