package apis

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"path"
	"path/filepath"
	"strings"
	"time"
)

// ExportResult is the file an export wrote (under <workspace>/exports/).
type ExportResult struct {
	Path string `json:"path"`
	Name string `json:"name"`
	Mime string `json:"mime"`
}

// Export writes a collection or folder as Postman v2.1 JSON (postman), an environment as a Postman environment
// (postman_env; id = the environment's id), or a request as a curl or Python command (curl, python: variables of the
// active environment and auth filled in, scripts not run).
func (m *Manager) Export(ctx context.Context, ws, id, format string) (*ExportResult, error) {
	m.mu.Lock()
	ws, err := m.ws(ws)
	if err != nil {
		m.mu.Unlock()
		return nil, err
	}
	var data []byte
	var name, mime string
	switch format {
	case "postman", "":
		data, name, err = m.exportPostman(ws, id)
		mime = "application/json"
	case "postman_env":
		data, name, err = m.exportEnv(ws, id)
		mime = "application/json"
	case "curl", "python":
		var p *sendPlan
		p, err = m.plan(SendInput{Workspace: ws, ID: id})
		m.mu.Unlock()
		if err != nil {
			return nil, err
		}
		data, err = m.code(ctx, p, format)
		m.mu.Lock()
		base := slug(p.req.Name, "request")
		if format == "curl" {
			name, mime = base+".sh", "text/x-shellscript"
		} else {
			name, mime = base+".py", "text/x-python"
		}
	default:
		err = errors.New("format is postman, postman_env, curl or python")
	}
	defer m.mu.Unlock()
	if err != nil {
		return nil, err
	}
	p := filepath.Join(m.wsDir(ws), "exports", name)
	if err := writeAtomic(p, data); err != nil {
		return nil, err
	}
	return &ExportResult{Path: p, Name: name, Mime: mime}, nil
}

// CodeOf returns a request as a curl or Python command (what Export writes).
func (m *Manager) CodeOf(ctx context.Context, ws, id string, req json.RawMessage, lang string) (string, error) {
	m.mu.Lock()
	p, err := m.plan(SendInput{Workspace: ws, ID: id, Request: req})
	m.mu.Unlock()
	if err != nil {
		return "", err
	}
	b, err := m.code(ctx, p, lang)
	return string(b), err
}

func (m *Manager) code(ctx context.Context, p *sendPlan, lang string) ([]byte, error) {
	sc := &scopes{Globals: p.globals}
	if p.env != nil {
		sc.Env = p.env.Values
	}
	if len(p.chain) > 0 {
		sc.Coll = p.chain[0].Variables
	}
	prep, err := m.prepareOffline(ctx, p.ws, p.req, effectiveAuth(p.req, p.chain), sc)
	if err != nil {
		return nil, err
	}
	defer prep.close()
	if lang == "python" {
		return []byte(pythonOf(prep)), nil
	}
	return []byte(curlOf(prep)), nil
}

func shq(s string) string { return "'" + strings.ReplaceAll(s, "'", `'\''`) + "'" }

func pyq(s string) string {
	var b bytes.Buffer
	enc := json.NewEncoder(&b)
	enc.SetEscapeHTML(false)
	_ = enc.Encode(s)
	return strings.TrimSpace(b.String())
}

func curlOf(p *prepared) string {
	var b strings.Builder
	b.WriteString("curl")
	if strings.ContainsAny(p.url, "[]{}") {
		b.WriteString(" -g")
	}
	if p.method != "GET" || p.bodyMode == "multipart" {
		b.WriteString(" -X " + p.method)
	}
	b.WriteString(" " + shq(p.url))
	for _, kv := range p.header {
		if p.bodyMode == "multipart" && strings.EqualFold(kv[0], "Content-Type") {
			continue // curl writes its own boundary
		}
		b.WriteString(" \\\n  -H " + shq(kv[0]+": "+kv[1]))
	}
	switch p.bodyMode {
	case "multipart":
		for _, f := range p.form {
			if f.Type == "file" {
				b.WriteString(" \\\n  -F " + shq(f.Key+"=@"+f.File))
			} else {
				b.WriteString(" \\\n  --form-string " + shq(f.Key+"="+f.Value))
			}
		}
	case "file":
		b.WriteString(" \\\n  --data-binary @" + shq(p.file))
	case "none", "":
	default:
		b.WriteString(" \\\n  --data-raw " + shq(p.bodyText))
	}
	if p.follow {
		b.WriteString(" \\\n  -L")
	}
	if !p.verify {
		b.WriteString(" \\\n  -k")
	}
	b.WriteString("\n")
	return b.String()
}

func pythonOf(p *prepared) string {
	var b strings.Builder
	b.WriteString("import requests\n\n")
	b.WriteString("url = " + pyq(p.url) + "\n")
	b.WriteString("headers = {\n")
	seen := map[string]int{}
	type kv struct{ k, v string }
	var list []kv
	for _, h := range p.header {
		if p.bodyMode == "multipart" && strings.EqualFold(h[0], "Content-Type") {
			continue
		}
		lk := strings.ToLower(h[0])
		if i, ok := seen[lk]; ok {
			list[i].v += ", " + h[1]
			continue
		}
		seen[lk] = len(list)
		list = append(list, kv{h[0], h[1]})
	}
	for _, h := range list {
		b.WriteString("    " + pyq(h.k) + ": " + pyq(h.v) + ",\n")
	}
	b.WriteString("}\n")
	args := "headers=headers"
	switch p.bodyMode {
	case "multipart":
		b.WriteString("data = {\n")
		for _, f := range p.form {
			if f.Type != "file" {
				b.WriteString("    " + pyq(f.Key) + ": " + pyq(f.Value) + ",\n")
			}
		}
		b.WriteString("}\nfiles = {\n")
		for _, f := range p.form {
			if f.Type == "file" {
				b.WriteString("    " + pyq(f.Key) + ": open(" + pyq(f.File) + ", \"rb\"),\n")
			}
		}
		b.WriteString("}\n")
		args += ", data=data, files=files"
	case "file":
		b.WriteString("data = open(" + pyq(p.file) + ", \"rb\")\n")
		args += ", data=data"
	case "none", "":
	default:
		b.WriteString("data = " + pyq(p.bodyText) + ".encode(\"utf-8\")\n")
		args += ", data=data"
	}
	follow := "True"
	if !p.follow {
		follow = "False"
	}
	verify := "True"
	if !p.verify {
		verify = "False"
	}
	fmt.Fprintf(&b, "\nr = requests.request(%s, url, %s, allow_redirects=%s, verify=%s, timeout=%d)\n", pyq(p.method), args, follow, verify, int(p.timeout/time.Second))
	b.WriteString("print(r.status_code)\nprint(r.text[:2000])\n")
	return b.String()
}

// ---- Postman v2.1 ----

const pmSchema = "https://schema.getpostman.com/json/collection/v2.1.0/collection.json"

func pmKVList(key string, pairs [][2]string) []map[string]any {
	out := []map[string]any{}
	for _, p := range pairs {
		out = append(out, map[string]any{"key": p[0], "value": p[1], "type": "string"})
	}
	return out
}

func pmAuthOut(a *Auth) any {
	if a.inherits() {
		return nil
	}
	switch a.Type {
	case "none":
		return map[string]any{"type": "noauth"}
	case "bearer":
		return map[string]any{"type": "bearer", "bearer": pmKVList("", [][2]string{{"token", a.Token}})}
	case "basic":
		return map[string]any{"type": "basic", "basic": pmKVList("", [][2]string{{"username", a.Username}, {"password", a.Password}})}
	case "apikey":
		in := a.In
		if in == "" {
			in = "header"
		}
		return map[string]any{"type": "apikey", "apikey": pmKVList("", [][2]string{{"key", a.Key}, {"value", a.Value}, {"in", in}})}
	case "oauth2_cc":
		ca := "header"
		if a.ClientAuth == "body" {
			ca = "body"
		}
		return map[string]any{"type": "oauth2", "oauth2": pmKVList("", [][2]string{{"grant_type", "client_credentials"},
			{"accessTokenUrl", a.TokenURL}, {"clientId", a.ClientID}, {"clientSecret", a.ClientSecret}, {"scope", a.Scope},
			{"client_authentication", ca}, {"addTokenTo", "header"}})}
	}
	return nil
}

func pmEvents(s Scripts) []map[string]any {
	var out []map[string]any
	for _, e := range []struct{ listen, code string }{{"prerequest", s.Pre}, {"test", s.Test}} {
		if strings.TrimSpace(e.code) == "" {
			continue
		}
		out = append(out, map[string]any{"listen": e.listen, "script": map[string]any{"type": "text/javascript", "exec": strings.Split(e.code, "\n")}})
	}
	return out
}

func pmVarsOut(vars []Var) []map[string]any {
	out := []map[string]any{}
	for _, v := range vars {
		typ := "string"
		if v.Secret {
			typ = "secret"
		}
		e := map[string]any{"key": v.Key, "value": v.Value, "type": typ}
		if !v.On {
			e["disabled"] = true
		}
		out = append(out, e)
	}
	return out
}

func pmURLOut(raw string, params []KV) map[string]any {
	var q []string
	query := []map[string]any{}
	for _, p := range params {
		if p.Key == "" {
			continue
		}
		e := map[string]any{"key": p.Key, "value": p.Value}
		if !p.On {
			e["disabled"] = true
		} else {
			q = append(q, p.Key+"="+p.Value)
		}
		if p.Description != "" {
			e["description"] = p.Description
		}
		query = append(query, e)
	}
	full := raw
	if len(q) > 0 {
		sep := "?"
		if strings.Contains(raw, "?") {
			sep = "&"
		}
		full += sep + strings.Join(q, "&")
	}
	u := map[string]any{"raw": full}
	rest := raw
	if i := strings.Index(rest, "://"); i >= 0 {
		u["protocol"] = rest[:i]
		rest = rest[i+3:]
	}
	if i := strings.IndexByte(rest, '?'); i >= 0 {
		rest = rest[:i]
	}
	host, p, _ := strings.Cut(rest, "/")
	if h, port, ok := strings.Cut(host, ":"); ok && port != "" && !strings.Contains(port, "}") {
		host = h
		u["port"] = port
	}
	if strings.HasPrefix(host, "{{") && strings.HasSuffix(host, "}}") {
		u["host"] = []string{host}
	} else if host != "" {
		u["host"] = strings.Split(host, ".")
	}
	if p != "" {
		u["path"] = strings.Split(p, "/")
	}
	if len(query) > 0 {
		u["query"] = query
	}
	return u
}

func rawLanguage(ct string) string {
	ct = strings.ToLower(ct)
	switch {
	case strings.Contains(ct, "json"):
		return "json"
	case strings.Contains(ct, "xml"):
		return "xml"
	case strings.Contains(ct, "html"):
		return "html"
	case strings.Contains(ct, "javascript"):
		return "javascript"
	}
	return "text"
}

func pmRequestOut(r *Request) *object {
	normRequest(r)
	o := newObject()
	o.set("name", r.Name)
	if ev := pmEvents(r.scripts()); len(ev) > 0 {
		o.set("event", ev)
	}
	if st := r.Settings; st != nil {
		b := map[string]any{}
		if st.FollowRedirects != nil && !*st.FollowRedirects {
			b["followRedirects"] = false
		}
		if st.VerifyTLS != nil && !*st.VerifyTLS {
			b["strictSSL"] = false
		}
		if len(b) > 0 {
			o.set("protocolProfileBehavior", b)
		}
	}
	req := newObject()
	if a := pmAuthOut(r.Auth); a != nil {
		req.set("auth", a)
	}
	req.set("method", r.Method)
	headers := []map[string]any{}
	for _, h := range r.Headers {
		if h.Key == "" {
			continue
		}
		e := map[string]any{"key": h.Key, "value": h.Value, "type": "text"}
		if !h.On {
			e["disabled"] = true
		}
		headers = append(headers, e)
	}
	b := r.Body
	if b.Mode == "raw" && b.ContentType != "" && headerValue(r.Headers, "Content-Type") == "" {
		headers = append(headers, map[string]any{"key": "Content-Type", "value": b.ContentType, "type": "text"})
	}
	req.set("header", headers)
	formOut := func(list []KV, files bool) []map[string]any {
		out := []map[string]any{}
		for _, f := range list {
			e := map[string]any{"key": f.Key, "value": f.Value, "type": "text"}
			if files && f.Type == "file" {
				e = map[string]any{"key": f.Key, "type": "file", "src": f.File}
			}
			if !f.On {
				e["disabled"] = true
			}
			out = append(out, e)
		}
		return out
	}
	switch b.Mode {
	case "json":
		req.set("body", map[string]any{"mode": "raw", "raw": b.Raw, "options": map[string]any{"raw": map[string]any{"language": "json"}}})
	case "raw":
		req.set("body", map[string]any{"mode": "raw", "raw": b.Raw, "options": map[string]any{"raw": map[string]any{"language": rawLanguage(b.ContentType)}}})
	case "urlencoded":
		req.set("body", map[string]any{"mode": "urlencoded", "urlencoded": formOut(b.Form, false)})
	case "multipart":
		req.set("body", map[string]any{"mode": "formdata", "formdata": formOut(b.Form, true)})
	case "file":
		req.set("body", map[string]any{"mode": "file", "file": map[string]any{"src": b.File}})
	case "graphql":
		g := GraphQL{}
		if b.GraphQL != nil {
			g = *b.GraphQL
		}
		req.set("body", map[string]any{"mode": "graphql", "graphql": map[string]any{"query": g.Query, "variables": g.Variables}})
	}
	req.set("url", pmURLOut(r.URL, r.Params))
	if r.Docs != "" {
		req.set("description", r.Docs)
	}
	o.setRaw("request", req.compact())
	o.set("response", []any{})
	return o
}

func (m *Manager) pmItemsOut(ws, cid string, depth int) []json.RawMessage {
	out := []json.RawMessage{}
	c, _, _ := m.readContainer(ws, cid)
	for _, n := range childNames(m.abs(ws, cid), c.Order) {
		id := cid + "/" + n
		if strings.HasSuffix(n, requestSuffix) {
			r, err := m.readRequest(ws, id)
			if err != nil {
				continue
			}
			if r.Name == "" {
				r.Name = strings.TrimSuffix(n, requestSuffix)
			}
			out = append(out, pmRequestOut(r).compact())
			continue
		}
		if depth >= maxDepth {
			continue
		}
		f, _, _ := m.readContainer(ws, id)
		o := newObject()
		o.set("name", f.Name)
		if f.Description != "" {
			o.set("description", f.Description)
		}
		items := m.pmItemsOut(ws, id, depth+1)
		o.set("item", items)
		if a := pmAuthOut(f.Auth); a != nil {
			o.set("auth", a)
		}
		if ev := pmEvents(f.scripts()); len(ev) > 0 {
			o.set("event", ev)
		}
		out = append(out, o.compact())
	}
	return out
}

func (m *Manager) exportPostman(ws, id string) ([]byte, string, error) {
	id, kind, err := m.existing(ws, id)
	if err != nil {
		return nil, "", err
	}
	if kind == "request" {
		return nil, "", fmt.Errorf("%s is a request: export its collection or folder (or use curl / python)", id)
	}
	c, _, err := m.readContainer(ws, id)
	if err != nil {
		return nil, "", err
	}
	vars := c.Variables
	if kind == "folder" {
		coll, _, _ := m.readContainer(ws, strings.Join(strings.Split(id, "/")[:2], "/"))
		vars = coll.Variables
	}
	o := newObject()
	info := map[string]any{"_postman_id": uuid4(), "name": c.Name, "schema": pmSchema}
	if c.Description != "" {
		info["description"] = c.Description
	}
	o.set("info", info)
	o.set("item", m.pmItemsOut(ws, id, 0))
	if a := pmAuthOut(c.Auth); a != nil {
		o.set("auth", a)
	}
	if ev := pmEvents(c.scripts()); len(ev) > 0 {
		o.set("event", ev)
	}
	if len(vars) > 0 {
		o.set("variable", pmVarsOut(vars))
	}
	return o.pretty(), slug(c.Name, path.Base(id)) + ".postman_collection.json", nil
}

func (m *Manager) exportEnv(ws, id string) ([]byte, string, error) {
	id = strings.TrimSuffix(strings.TrimPrefix(id, "environments/"), ".json")
	e, err := m.readEnv(ws, id)
	if err != nil {
		return nil, "", err
	}
	values := []map[string]any{}
	for _, v := range e.Values {
		typ := "default"
		if v.Secret {
			typ = "secret"
		}
		values = append(values, map[string]any{"key": v.Key, "value": v.Value, "type": typ, "enabled": v.On})
	}
	o := newObject()
	o.set("id", uuid4())
	o.set("name", e.Name)
	o.set("values", values)
	o.set("_postman_variable_scope", "environment")
	o.set("_postman_exported_at", time.Now().UTC().Format("2006-01-02T15:04:05.000Z"))
	o.set("_postman_exported_using", "IDM APIs")
	return o.pretty(), slug(e.Name, id) + ".postman_environment.json", nil
}
