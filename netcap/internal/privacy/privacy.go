// Package privacy finds personal and device data in what apps send: device IDs (from facts the phone gives, kept in
// memory only), the installed-apps list, location, email addresses and phone numbers, trackers, weak transport, and
// what was sent in the first seconds. Reports name the kind of data and where it went, never the device values.
package privacy

import (
	"bytes"
	"crypto/md5"
	"crypto/sha1"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net/netip"
	"net/url"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
)

// Facts are the real device values the app hands over (any may be empty). Never written anywhere.
type Facts struct {
	AdID         string            `json:"ad_id"`
	AndroidIDs   map[string]string `json:"android_ids"` // package → that app's Android ID (hex)
	Model        string            `json:"model"`
	Brand        string            `json:"brand"`
	Manufacturer string            `json:"manufacturer"`
	Device       string            `json:"device"`
	Fingerprint  string            `json:"fingerprint"`
	Packages     []string          `json:"packages"` // installed packages
}

// Empty reports whether no fact is known.
func (f *Facts) Empty() bool {
	return f == nil || (f.AdID == "" && len(f.AndroidIDs) == 0 && f.Model == "" && f.Fingerprint == "" && len(f.Packages) == 0)
}

// Item is one flow as the detectors see it: what the app sent.
type Item struct {
	ID         int64
	App        string
	Start      time.Time
	End        time.Time
	Kind       string // http, ws, grpc, tls, tcp, udp
	Scheme     string
	Host       string
	Path       string
	Query      string
	Headers    [][2]string // request headers
	ResHeaders [][2]string
	Body       []byte // the decoded request body when it is text, plus the text messages the app sent (WebSocket)
	Form       bool   // Body is form-encoded
	BodySize   int64  // request body bytes on the wire
	TLSVersion string // "TLS 1.0" …
}

// Finding is one kind of data an app sent.
type Finding struct {
	Severity string   `json:"severity"` // high, medium, low
	Kind     string   `json:"kind"`
	Title    string   `json:"title"`
	Detail   string   `json:"detail"`
	Hosts    []string `json:"hosts"`
	Count    int      `json:"count"`
	FirstMs  int64    `json:"first_ms"` // after the app's first flow
	Flows    []int64  `json:"flows"`    // at most 20, earliest first
}

// TrackerHit is a tracker host an app contacted.
type TrackerHit struct {
	Host     string `json:"host"`
	Company  string `json:"company"`
	Category string `json:"category"`
	Count    int    `json:"count"`
}

// AppReport is the report of one app.
type AppReport struct {
	App        string       `json:"app"`
	Flows      int          `json:"flows"`
	Hosts      int          `json:"hosts"`
	DurationMs int64        `json:"duration_ms"`
	Findings   []Finding    `json:"findings"`
	Trackers   []TrackerHit `json:"trackers"`
}

// EarlyWindow: data sent this soon after the app's first flow is "early" (before the user did much).
const EarlyWindow = 10 * time.Second

// ---- the analyzer ----

type occurrence struct {
	kind    string
	flow    int64
	start   time.Time
	host    string
	third   bool
	tracker bool
	forms   []string
	values  []string // masked emails / phone numbers, secret key names
	n       int      // installed apps: package names found
	precise bool     // location
}

type appState struct {
	app        string
	flows      int
	hosts      map[string]int
	first      time.Time
	last       time.Time
	occ        []occurrence
	trackers   map[string]int
	androidIDs *matcher
}

// Analyzer collects the flows of a session and builds the report.
type Analyzer struct {
	facts    *Facts
	global   *matcher // ad ID, fingerprint, model, brand (case-insensitive forms)
	globalX  *matcher // base64 forms (exact)
	pkgs     *matcher
	apps     map[string]*appState
	order    []string
	withFact bool
}

// New makes an analyzer; facts may be nil (the device checks are then skipped).
func New(facts *Facts) *Analyzer {
	a := &Analyzer{facts: facts, apps: map[string]*appState{}, withFact: !facts.Empty()}
	if facts != nil {
		var fold, exact []needle
		add := func(kind, v string, minLen int, hashes bool) {
			f, x := valueNeedles(kind, v, minLen, hashes)
			fold, exact = append(fold, f...), append(exact, x...)
		}
		if v := strings.TrimSpace(facts.AdID); strings.Trim(v, "0-") != "" {
			add("ad_id", v, 8, true)
		}
		add("fingerprint", strings.TrimSpace(facts.Fingerprint), 10, true)
		for _, n := range wordNeedles("model", strings.TrimSpace(facts.Model)) {
			fold = append(fold, n)
		}
		for _, v := range []string{facts.Brand, facts.Manufacturer} {
			fold = append(fold, wordNeedles("brand", strings.TrimSpace(v))...)
		}
		a.global, a.globalX = newMatcher(fold), newMatcher(exact)
		if len(facts.Packages) > 0 {
			var ns []needle
			for _, p := range facts.Packages {
				if p = strings.TrimSpace(p); len(p) >= 3 && strings.Contains(p, ".") {
					ns = append(ns, needle{text: p, kind: "pkg", form: p, pkg: true})
				}
			}
			a.pkgs = newMatcher(ns)
		}
	}
	return a
}

func (a *Analyzer) state(app string) *appState {
	st := a.apps[app]
	if st == nil {
		st = &appState{app: app, hosts: map[string]int{}, trackers: map[string]int{}}
		if a.facts != nil {
			if id := strings.TrimSpace(a.facts.AndroidIDs[app]); id != "" {
				fold, exact := valueNeedles("android_id", id, 8, true)
				st.androidIDs = newMatcher(append(fold, exact...))
			}
		}
		a.apps[app] = st
		a.order = append(a.order, app)
	}
	return st
}

// Add looks at one flow.
func (a *Analyzer) Add(it *Item) {
	st := a.state(it.App)
	st.flows++
	host := strings.ToLower(strings.TrimSuffix(it.Host, "."))
	if host != "" {
		st.hosts[host]++
	}
	if st.first.IsZero() || it.Start.Before(st.first) {
		st.first = it.Start
	}
	end := it.End
	if end.IsZero() {
		end = it.Start
	}
	if end.After(st.last) {
		st.last = end
	}
	tr, isTracker := Tracker(host)
	third := thirdParty(it.App, host, isTracker)
	occ := func(o occurrence) {
		o.flow, o.start, o.host, o.third, o.tracker = it.ID, it.Start, host, third, isTracker
		st.occ = append(st.occ, o)
	}
	if isTracker {
		st.trackers[host]++
		occ(occurrence{kind: "tracker", values: []string{tr.Company}})
	}

	// what the app sent, in parts: the User-Agent is left out of the device checks (every Android app's default
	// one names the model and build)
	pathQuery := it.Path
	if it.Query != "" {
		pathQuery += "?" + it.Query
	}
	decodedPQ := pathQuery
	if d, err := url.QueryUnescape(pathQuery); err == nil {
		decodedPQ = d
	} else if d, err := url.PathUnescape(pathQuery); err == nil {
		decodedPQ = d
	}
	var hdr, ua strings.Builder
	for _, kv := range it.Headers {
		lk := strings.ToLower(kv[0])
		switch lk {
		case "host", ":authority", "content-length":
			continue
		case "user-agent":
			ua.WriteString(kv[1])
			ua.WriteByte('\n')
			continue
		}
		hdr.WriteString(kv[1])
		hdr.WriteByte('\n')
	}
	parts := [][]byte{[]byte(pathQuery + "\n" + decodedPQ), []byte(hdr.String()), it.Body}

	// device values
	if a.withFact {
		found := map[string]map[string]bool{} // kind → forms
		hit := func(n *needle) {
			if found[n.kind] == nil {
				found[n.kind] = map[string]bool{}
			}
			found[n.kind][n.form] = true
		}
		scan := func(m *matcher, deviceToo bool, data []byte) {
			if m == nil || len(data) == 0 {
				return
			}
			m.find(data, func(n *needle) {
				if deviceToo || (n.kind != "model" && n.kind != "brand" && n.kind != "fingerprint") {
					hit(n)
				}
			})
		}
		for i, p := range append(parts, []byte(ua.String())) {
			device := i < len(parts) // not the User-Agent
			low := bytes.ToLower(p)
			scan(a.global, device, low)
			scan(a.globalX, device, p)
			if st.androidIDs != nil {
				scan(st.androidIDs, true, low)
				scan(st.androidIDs, true, p)
			}
		}
		for _, k := range []string{"ad_id", "android_id"} {
			if forms := found[k]; len(forms) > 0 {
				occ(occurrence{kind: k, forms: keys(forms)})
			}
		}
		if len(found["fingerprint"]) > 0 || (len(found["model"]) > 0 && len(found["brand"]) > 0) {
			forms := map[string]bool{}
			for _, k := range []string{"fingerprint", "model"} {
				for f := range found[k] {
					forms[f] = true
				}
			}
			occ(occurrence{kind: "device_info", forms: keys(forms)})
		}
		if a.pkgs != nil {
			names := map[string]bool{}
			for _, p := range [][]byte{parts[0], it.Body} {
				a.pkgs.find(p, func(n *needle) {
					if n.text != it.App {
						names[n.text] = true
					}
				})
			}
			if len(names) >= 10 {
				occ(occurrence{kind: "installed_apps", n: len(names)})
			}
		}
	}

	// location, phone numbers in named fields
	fields := map[string]string{}
	if q, err := url.ParseQuery(it.Query); err == nil {
		for k, v := range q {
			fields[k] = v[0]
		}
	}
	if it.Form {
		if q, err := url.ParseQuery(string(it.Body)); err == nil {
			for k, v := range q {
				fields[k] = v[0]
			}
		}
	}
	precise, located := locationIn(fields)
	var phones []string
	phones = append(phones, phoneFields(fields)...)
	if doc, ok := jsonDoc(it.Body); ok {
		walkJSON(doc, 0, func(obj map[string]any) {
			flat := map[string]string{}
			for k, v := range obj {
				switch x := v.(type) {
				case string:
					flat[k] = x
				case json.Number:
					flat[k] = x.String()
				}
			}
			if p, ok := locationIn(flat); ok {
				located = true
				precise = precise || p
			}
			phones = append(phones, phoneFields(flat)...)
		})
	}
	if located {
		occ(occurrence{kind: "location", precise: precise})
	}

	// email addresses and phone numbers anywhere in the text
	emails := map[string]bool{}
	textParts := [][]byte{[]byte(decodedPQ), []byte(hdr.String()), it.Body}
	if bytes.Contains(it.Body, []byte("%40")) { // form-encoded: user%40example.com
		if d, err := url.QueryUnescape(string(it.Body)); err == nil {
			textParts = append(textParts, []byte(d))
		}
	}
	for _, p := range textParts {
		if bytes.IndexByte(p, '@') < 0 {
			continue
		}
		for _, m := range emailRe.FindAll(p, 50) {
			e := string(m)
			if strings.HasSuffix(e, ".") {
				e = strings.TrimRight(e, ".")
			}
			if !badEmail(e) {
				emails[maskEmail(e)] = true
			}
		}
	}
	if len(emails) > 0 {
		occ(occurrence{kind: "email", values: keys(emails)})
	}
	for _, p := range [][]byte{[]byte(decodedPQ), it.Body} {
		for _, m := range phoneRe.FindAllSubmatch(p, 50) {
			phones = append(phones, string(m[1]))
		}
	}
	if len(phones) > 0 {
		masked := map[string]bool{}
		for _, p := range phones {
			masked[maskPhone(p)] = true
		}
		occ(occurrence{kind: "phone", values: keys(masked)})
	}

	// transport
	httpLike := it.Kind == "http" || it.Kind == "ws" || it.Kind == "grpc"
	if httpLike && it.Scheme == "http" && !localHost(host) {
		cookie := hasHeader(it.Headers, "cookie") || hasHeader(it.Headers, "authorization") || hasHeader(it.ResHeaders, "set-cookie")
		if it.BodySize > 0 || cookie {
			occ(occurrence{kind: "plain_http"})
		}
	}
	if it.TLSVersion == "TLS 1.0" || it.TLSVersion == "TLS 1.1" {
		occ(occurrence{kind: "weak_tls", values: []string{it.TLSVersion}})
	}
	if q, err := url.ParseQuery(it.Query); err == nil {
		var names []string
		for k, v := range q {
			if secretKey(k) && len(v[0]) >= 6 {
				names = append(names, strings.ToLower(k))
			}
		}
		if len(names) > 0 {
			sort.Strings(names)
			occ(occurrence{kind: "secret_in_url", values: names})
		}
	}
}

// ---- needles and matching ----

type needle struct {
	text string // lowercase when fold
	kind string
	form string
	fold bool // case-insensitive
	word bool // letters or digits may not touch it on either side
	pkg  bool // a package name: may not touch [A-Za-z0-9_.]
}

// valueNeedles are the forms an app may send a value in: as is, URL-encoded, hex, md5/sha1/sha256 (of the value, its
// upper and lower case and, for UUIDs, without dashes), base64.
func valueNeedles(kind, v string, minLen int, hashes bool) (fold, exact []needle) {
	if len(v) < minLen {
		return nil, nil
	}
	seen := map[string]bool{}
	add := func(list *[]needle, text, form string, f bool) {
		if f {
			text = strings.ToLower(text)
		}
		key := strconv.FormatBool(f) + text
		if len(text) < 3 || seen[key] {
			return
		}
		seen[key] = true
		*list = append(*list, needle{text: text, kind: kind, form: form, fold: f})
	}
	vars := []string{v, strings.ToUpper(v), strings.ToLower(v)}
	if strings.Count(v, "-") == 4 {
		vars = append(vars, strings.ReplaceAll(strings.ToLower(v), "-", ""), strings.ReplaceAll(strings.ToUpper(v), "-", ""))
	}
	for _, x := range vars {
		add(&fold, x, "plain", true)
		if e := url.QueryEscape(x); e != x {
			add(&fold, e, "url", true)
		}
		if e := url.PathEscape(x); e != x {
			add(&fold, e, "url", true)
		}
		add(&fold, hex.EncodeToString([]byte(x)), "hex", true)
		if hashes {
			m := md5.Sum([]byte(x))
			s1 := sha1.Sum([]byte(x))
			s2 := sha256.Sum256([]byte(x))
			add(&fold, hex.EncodeToString(m[:]), "md5", true)
			add(&fold, hex.EncodeToString(s1[:]), "sha1", true)
			add(&fold, hex.EncodeToString(s2[:]), "sha256", true)
			add(&exact, base64.RawStdEncoding.EncodeToString(s2[:]), "sha256", false)
		}
		add(&exact, base64.RawStdEncoding.EncodeToString([]byte(x)), "base64", false)
		add(&exact, base64.RawURLEncoding.EncodeToString([]byte(x)), "base64", false)
	}
	return fold, exact
}

// wordNeedles are a short value (model, brand) as a whole word, plain or URL-encoded.
func wordNeedles(kind, v string) []needle {
	if len(v) < 3 {
		return nil
	}
	low := strings.ToLower(v)
	out := []needle{{text: low, kind: kind, form: "plain", fold: true, word: true}}
	for _, e := range []string{url.QueryEscape(low), url.PathEscape(low)} {
		if e != low {
			out = append(out, needle{text: strings.ToLower(e), kind: kind, form: "url", fold: true, word: true})
		}
	}
	return out
}

// matcher finds many needles in one pass: candidates by their first three bytes.
type matcher struct {
	needles []needle
	byKey   map[[3]byte][]int
	first   []bool // first two bytes seen (65536)
}

func newMatcher(ns []needle) *matcher {
	m := &matcher{byKey: map[[3]byte][]int{}, first: make([]bool, 1<<16)}
	for _, n := range ns {
		if len(n.text) < 3 {
			continue
		}
		m.needles = append(m.needles, n)
		i := len(m.needles) - 1
		k := [3]byte{n.text[0], n.text[1], n.text[2]}
		m.byKey[k] = append(m.byKey[k], i)
		m.first[int(n.text[0])<<8|int(n.text[1])] = true
	}
	if len(m.needles) == 0 {
		return nil
	}
	return m
}

func wordByte(c byte) bool {
	return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
}

// find calls fn for every needle found in data (data is lowercased by the caller for fold needles; fold and exact
// needles are kept in separate matchers).
func (m *matcher) find(data []byte, fn func(n *needle)) {
	if m == nil {
		return
	}
	for i := 0; i+3 <= len(data); i++ {
		if !m.first[int(data[i])<<8|int(data[i+1])] {
			continue
		}
		list := m.byKey[[3]byte{data[i], data[i+1], data[i+2]}]
		for _, idx := range list {
			n := &m.needles[idx]
			if !bytes.HasPrefix(data[i:], []byte(n.text)) {
				continue
			}
			end := i + len(n.text)
			if n.word && ((i > 0 && wordByte(data[i-1])) || (end < len(data) && wordByte(data[end]))) {
				continue
			}
			if n.pkg && ((i > 0 && pkgByte(data[i-1])) || (end < len(data) && pkgByte(data[end]))) {
				continue
			}
			fn(n)
		}
	}
}

func pkgByte(c byte) bool { return wordByte(c) || c == '_' || c == '.' }

func keys(m map[string]bool) []string {
	out := make([]string, 0, len(m))
	for k := range m {
		out = append(out, k)
	}
	sort.Strings(out)
	return out
}

// ---- location, email, phone ----

func latKey(k string) bool {
	k = strings.ToLower(k)
	return k == "lat" || strings.HasSuffix(k, "latitude") || strings.HasSuffix(k, "_lat") || strings.HasSuffix(k, ".lat")
}

func lonKey(k string) bool {
	k = strings.ToLower(k)
	return k == "lng" || k == "lon" || k == "long" || strings.HasSuffix(k, "longitude") || strings.HasSuffix(k, "_lng") ||
		strings.HasSuffix(k, "_lon") || strings.HasSuffix(k, "_long") || strings.HasSuffix(k, ".lng") || strings.HasSuffix(k, ".lon")
}

// locationIn finds a latitude/longitude pair among fields; precise = both have at least 3 decimals (about 100 m).
func locationIn(fields map[string]string) (precise, ok bool) {
	var lat, lon string
	for k, v := range fields {
		switch {
		case latKey(k):
			lat = v
		case lonKey(k):
			lon = v
		}
	}
	if lat == "" || lon == "" {
		return false, false
	}
	la, err1 := strconv.ParseFloat(strings.TrimSpace(lat), 64)
	lo, err2 := strconv.ParseFloat(strings.TrimSpace(lon), 64)
	if err1 != nil || err2 != nil || la < -90 || la > 90 || lo < -180 || lo > 180 || (la == 0 && lo == 0) {
		return false, false
	}
	return decimals(lat) >= 3 && decimals(lon) >= 3, true
}

func decimals(s string) int {
	s = strings.TrimSpace(s)
	i := strings.IndexByte(s, '.')
	if i < 0 {
		return 0
	}
	n := 0
	for _, c := range s[i+1:] {
		if c < '0' || c > '9' {
			break
		}
		n++
	}
	return n
}

func phoneKey(k string) bool {
	k = strings.ToLower(k)
	return strings.Contains(k, "phone") || strings.Contains(k, "msisdn") || strings.Contains(k, "mobile_number") ||
		strings.Contains(k, "mobilenumber") || k == "mobile" || k == "tel" || k == "telephone"
}

// phoneFields returns phone-number values of fields named like phone, mobile, msisdn, tel.
func phoneFields(fields map[string]string) []string {
	var out []string
	for k, v := range fields {
		if !phoneKey(k) {
			continue
		}
		digits, other := 0, 0
		for _, c := range v {
			switch {
			case c >= '0' && c <= '9':
				digits++
			case c == ' ' || c == '-' || c == '(' || c == ')' || c == '+' || c == '.':
			default:
				other++
			}
		}
		if other == 0 && digits >= 7 && digits <= 15 {
			out = append(out, v)
		}
	}
	return out
}

var (
	emailRe = regexp.MustCompile(`[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,24}`)
	phoneRe = regexp.MustCompile(`(?:^|[^0-9A-Za-z+%])(\+[1-9][0-9]{7,14})(?:[^0-9]|$)`)
)

func badEmail(e string) bool {
	at := strings.LastIndexByte(e, '@')
	if at <= 0 {
		return true
	}
	dom := strings.ToLower(e[at+1:])
	for _, ext := range []string{".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".js", ".css", ".json", ".html"} {
		if strings.HasSuffix(dom, ext) {
			return true // icon@2x.png
		}
	}
	return false
}

// maskEmail keeps the first letter and the domain: j***@gmail.com.
func maskEmail(e string) string {
	at := strings.LastIndexByte(e, '@')
	if at <= 0 {
		return "***"
	}
	return e[:1] + "***@" + strings.ToLower(e[at+1:])
}

// maskPhone keeps the first two and the last two digits: +49*******12.
func maskPhone(p string) string {
	var d []byte
	for i := 0; i < len(p); i++ {
		if p[i] >= '0' && p[i] <= '9' {
			d = append(d, p[i])
		}
	}
	prefix := ""
	if strings.HasPrefix(strings.TrimSpace(p), "+") {
		prefix = "+"
	}
	if len(d) < 5 {
		return prefix + strings.Repeat("*", len(d))
	}
	return prefix + string(d[:2]) + strings.Repeat("*", len(d)-4) + string(d[len(d)-2:])
}

func jsonDoc(b []byte) (any, bool) {
	t := bytes.TrimSpace(b)
	if len(t) == 0 || (t[0] != '{' && t[0] != '[') {
		return nil, false
	}
	dec := json.NewDecoder(bytes.NewReader(t))
	dec.UseNumber()
	var v any
	if dec.Decode(&v) != nil {
		return nil, false
	}
	return v, true
}

// walkJSON calls fn for every object (depth ≤ 30).
func walkJSON(v any, depth int, fn func(map[string]any)) {
	if depth > 30 {
		return
	}
	switch x := v.(type) {
	case map[string]any:
		fn(x)
		for _, c := range x {
			walkJSON(c, depth+1, fn)
		}
	case []any:
		for _, c := range x {
			walkJSON(c, depth+1, fn)
		}
	}
}

func hasHeader(h [][2]string, name string) bool {
	for _, kv := range h {
		if strings.EqualFold(kv[0], name) && kv[1] != "" {
			return true
		}
	}
	return false
}

var secretNames = map[string]bool{"token": true, "access_token": true, "api_key": true, "apikey": true, "key": true,
	"password": true, "passwd": true, "pwd": true, "secret": true, "client_secret": true, "session": true,
	"sessionid": true, "session_id": true, "sid": true, "auth": true, "auth_token": true, "id_token": true,
	"refresh_token": true}

func secretKey(k string) bool {
	k = strings.ToLower(k)
	return secretNames[k] || strings.HasSuffix(k, "_token") || strings.HasSuffix(k, "_secret") || strings.Contains(k, "password")
}

// ---- whose server is it ----

var genericSegments = map[string]bool{"com": true, "org": true, "net": true, "io": true, "co": true, "app": true,
	"apps": true, "android": true, "mobile": true, "www": true, "inc": true, "ltd": true, "gmbh": true, "de": true,
	"uk": true, "us": true, "in": true, "cn": true, "jp": true, "fr": true, "ru": true, "br": true, "es": true,
	"it": true, "nl": true, "client": true, "free": true, "pro": true, "lite": true, "beta": true, "debug": true,
	"release": true, "main": true, "official": true, "global": true, "intl": true}

var twoLevel = map[string]bool{"co.uk": true, "org.uk": true, "ac.uk": true, "com.au": true, "net.au": true,
	"co.jp": true, "ne.jp": true, "co.in": true, "com.br": true, "com.cn": true, "com.mx": true, "co.kr": true,
	"co.nz": true, "com.tr": true, "com.sg": true, "com.hk": true, "co.za": true, "com.ar": true, "com.tw": true,
	"co.id": true, "com.vn": true, "com.my": true, "com.ph": true, "com.pk": true, "com.np": true, "co.il": true}

// siteLabel is the name part of a host's registrable domain: api.some.co.uk → some.
func siteLabel(host string) string {
	labels := strings.Split(host, ".")
	n := len(labels)
	switch {
	case n >= 3 && twoLevel[labels[n-2]+"."+labels[n-1]]:
		return labels[n-3]
	case n >= 2:
		return labels[n-2]
	}
	return host
}

func localHost(host string) bool {
	h := strings.Trim(host, "[]")
	if h == "localhost" || strings.HasSuffix(h, ".local") || strings.HasSuffix(h, ".localhost") {
		return true
	}
	if a, err := netip.ParseAddr(h); err == nil {
		a = a.Unmap()
		return a.IsLoopback() || a.IsPrivate() || a.IsLinkLocalUnicast()
	}
	return false
}

// ownHost guesses whether host belongs to the app (com.spotify.music → *.spotify.com, *.spotifycdn.com).
func ownHost(app, host string) bool {
	if localHost(host) {
		return true
	}
	if _, err := netip.ParseAddr(strings.Trim(host, "[]")); err == nil || app == "" {
		return false
	}
	site := siteLabel(host)
	for _, seg := range strings.Split(strings.ToLower(app), ".") {
		if len(seg) < 3 || genericSegments[seg] {
			continue
		}
		if site == seg || (len(seg) >= 4 && strings.Contains(site, seg)) {
			return true
		}
	}
	return false
}

// thirdParty: a tracker, or a host not under the app's own domain (unknown app: trackers only).
func thirdParty(app, host string, tracker bool) bool {
	if app == "" {
		return tracker
	}
	return !ownHost(app, host)
}

// ---- the report ----

var kindTitles = map[string]string{"ad_id": "Advertising ID", "android_id": "Android ID", "device_info": "Device model and build",
	"installed_apps": "Installed apps list", "location": "Location", "email": "Email address", "phone": "Phone number",
	"tracker": "Trackers", "plain_http": "Plain HTTP", "weak_tls": "Old TLS version", "secret_in_url": "Secrets in URLs",
	"early": "Sent in the first 10 s"}

// kindNames name the kinds inside a sentence.
var kindNames = map[string]string{"ad_id": "advertising ID", "android_id": "Android ID", "device_info": "device model/build",
	"installed_apps": "installed apps", "location": "location", "email": "email", "phone": "phone number", "tracker": "trackers",
	"plain_http": "plain http", "weak_tls": "old TLS", "secret_in_url": "secrets in URLs"}

var formNames = map[string]string{"plain": "as is", "url": "URL-encoded", "hex": "hex", "md5": "md5", "sha1": "sha1",
	"sha256": "sha256", "base64": "base64"}

var sevRank = map[string]int{"high": 3, "medium": 2, "low": 1}

var sevShort = map[string]string{"high": "HIGH", "medium": "MED", "low": "LOW"}

func severityOf(kind string, occ []occurrence) string {
	anyThird, anyTracker := false, false
	for _, o := range occ {
		anyThird = anyThird || o.third
		anyTracker = anyTracker || o.tracker
	}
	switch kind {
	case "ad_id", "android_id", "installed_apps", "email", "phone":
		if anyThird {
			return "high"
		}
		return "medium"
	case "location":
		sev := "low"
		for _, o := range occ {
			switch {
			case o.precise && o.third:
				return "high"
			case o.precise || o.third:
				sev = "medium"
			}
		}
		return sev
	case "device_info":
		if anyTracker {
			return "medium"
		}
		return "low"
	}
	return "low"
}

type hostCount struct {
	host string
	n    int
}

func hostCounts(occ []occurrence) []hostCount {
	m := map[string]int{}
	for _, o := range occ {
		m[o.host]++
	}
	out := make([]hostCount, 0, len(m))
	for h, n := range m {
		out = append(out, hostCount{h, n})
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].n != out[j].n {
			return out[i].n > out[j].n
		}
		return out[i].host < out[j].host
	})
	return out
}

func hostsText(hc []hostCount, max int) string {
	var parts []string
	for i, h := range hc {
		if i >= max {
			parts = append(parts, fmt.Sprintf("%d more", len(hc)-i))
			break
		}
		parts = append(parts, fmt.Sprintf("%s (%d×)", nonEmpty(h.host, "?"), h.n))
	}
	return strings.Join(parts, ", ")
}

func nonEmpty(a, b string) string {
	if a != "" {
		return a
	}
	return b
}

func (st *appState) finding(kind string, occ []occurrence) Finding {
	sort.SliceStable(occ, func(i, j int) bool { return occ[i].start.Before(occ[j].start) })
	f := Finding{Kind: kind, Title: kindTitles[kind], Count: len(occ), Hosts: []string{}, Flows: []int64{}}
	f.Severity = severityOf(kind, occ)
	hc := hostCounts(occ)
	for i, h := range hc {
		if i >= 20 {
			break
		}
		f.Hosts = append(f.Hosts, h.host)
	}
	seen := map[int64]bool{}
	for _, o := range occ {
		if !seen[o.flow] {
			seen[o.flow] = true
			if len(f.Flows) < 20 {
				f.Flows = append(f.Flows, o.flow)
			}
		}
	}
	if kind == "early" {
		f.Count = len(seen)
	}
	if len(occ) > 0 {
		f.FirstMs = occ[0].start.Sub(st.first).Milliseconds()
	}
	values := map[string]bool{}
	forms := map[string]bool{}
	maxN, precise := 0, false
	for _, o := range occ {
		for _, v := range o.values {
			values[v] = true
		}
		for _, x := range o.forms {
			forms[x] = true
		}
		maxN = max(maxN, o.n)
		precise = precise || o.precise
	}
	to := "sent to " + hostsText(hc, 6)
	switch kind {
	case "ad_id", "android_id", "device_info":
		var fn []string
		for _, x := range keys(forms) {
			fn = append(fn, formNames[x])
		}
		f.Detail = to
		if len(fn) > 0 && !(len(fn) == 1 && fn[0] == "as is") {
			f.Detail += " · " + strings.Join(fn, ", ")
		}
	case "installed_apps":
		f.Title = fmt.Sprintf("Installed apps list (%d packages)", maxN)
		f.Detail = fmt.Sprintf("%d package names %s", maxN, to)
	case "location":
		if precise {
			f.Title = "Precise location"
			f.Detail = to + " · 3 or more decimals (about 100 m or better)"
		} else {
			f.Title = "Location (coarse)"
			f.Detail = to
		}
	case "email", "phone":
		vs := keys(values)
		more := ""
		if len(vs) > 3 {
			more = fmt.Sprintf(" and %d more", len(vs)-3)
			vs = vs[:3]
		}
		f.Detail = strings.Join(vs, ", ") + more + " " + to
	case "tracker":
		f.Title = fmt.Sprintf("Trackers (%d)", len(hc))
		var parts []string
		for i, h := range hc {
			if i >= 8 {
				parts = append(parts, fmt.Sprintf("%d more", len(hc)-i))
				break
			}
			t, _ := Tracker(h.host)
			parts = append(parts, fmt.Sprintf("%s (%s, %s) %d×", h.host, t.Company, t.Category, h.n))
		}
		f.Detail = strings.Join(parts, ", ")
	case "plain_http":
		f.Detail = fmt.Sprintf("%d requests with a body or cookies over plain http: %s", len(occ), hostsText(hc, 6))
	case "weak_tls":
		f.Detail = strings.Join(keys(values), ", ") + " to " + hostsText(hc, 6)
	case "secret_in_url":
		f.Detail = strings.Join(keys(values), ", ") + " in the URL of " + hostsText(hc, 6)
	}
	return f
}

// Report builds the report of every app (most flows first).
func (a *Analyzer) Report() []AppReport {
	out := []AppReport{}
	for _, app := range a.order {
		st := a.apps[app]
		r := AppReport{App: app, Flows: st.flows, Hosts: len(st.hosts), DurationMs: st.last.Sub(st.first).Milliseconds(),
			Findings: []Finding{}, Trackers: []TrackerHit{}}
		byKind := map[string][]occurrence{}
		var kinds []string
		for _, o := range st.occ {
			if byKind[o.kind] == nil {
				kinds = append(kinds, o.kind)
			}
			byKind[o.kind] = append(byKind[o.kind], o)
		}
		for _, k := range kinds {
			r.Findings = append(r.Findings, st.finding(k, byKind[k]))
		}
		// early: what of the above happened within the first seconds
		var early []occurrence
		earlyKinds := map[string]bool{}
		highEarly := false
		for _, f := range r.Findings {
			for _, o := range byKind[f.Kind] {
				if o.start.Sub(st.first) <= EarlyWindow {
					early = append(early, o)
					if !earlyKinds[f.Kind] {
						earlyKinds[f.Kind] = true
						highEarly = highEarly || f.Severity == "high"
					}
				}
			}
		}
		if len(early) > 0 {
			ef := st.finding("early", early)
			ef.Severity = "low"
			if highEarly {
				ef.Severity = "medium"
			}
			var names []string
			for _, f := range r.Findings {
				if earlyKinds[f.Kind] {
					names = append(names, kindNames[f.Kind])
				}
			}
			ef.Detail = strings.Join(names, ", ") + " within 10 s of the app's first request"
			r.Findings = append(r.Findings, ef)
		}
		sort.SliceStable(r.Findings, func(i, j int) bool {
			fi, fj := r.Findings[i], r.Findings[j]
			if sevRank[fi.Severity] != sevRank[fj.Severity] {
				return sevRank[fi.Severity] > sevRank[fj.Severity]
			}
			if (fi.Kind == "early") != (fj.Kind == "early") {
				return fj.Kind == "early"
			}
			return fi.Count > fj.Count
		})
		for h, n := range st.trackers {
			t, _ := Tracker(h)
			r.Trackers = append(r.Trackers, TrackerHit{Host: h, Company: t.Company, Category: t.Category, Count: n})
		}
		sort.Slice(r.Trackers, func(i, j int) bool {
			if r.Trackers[i].Count != r.Trackers[j].Count {
				return r.Trackers[i].Count > r.Trackers[j].Count
			}
			return r.Trackers[i].Host < r.Trackers[j].Host
		})
		out = append(out, r)
	}
	sort.SliceStable(out, func(i, j int) bool { return out[i].Flows > out[j].Flows })
	return out
}

// HasFacts reports whether device facts were given (else the device checks were skipped).
func (a *Analyzer) HasFacts() bool { return a.withFact }

// ---- text ----

func durText(ms int64) string {
	d := time.Duration(ms) * time.Millisecond
	switch {
	case d < time.Minute:
		return fmt.Sprintf("%d s", int(d.Seconds()))
	case d < time.Hour:
		return fmt.Sprintf("%d min", int(d.Minutes()+0.5))
	}
	return fmt.Sprintf("%.1f h", d.Hours())
}

func appName(app string) string { return nonEmpty(app, "(unknown app)") }

func flowIDs(ids []int64, max int) string {
	var parts []string
	for i, id := range ids {
		if i >= max {
			break
		}
		parts = append(parts, "f"+strconv.FormatInt(id, 10))
	}
	return strings.Join(parts, " ")
}

// Summary is the short text for agents: one block per app, one line per finding.
func Summary(apps []AppReport, reportPath string, facts bool) string {
	var b strings.Builder
	if len(apps) == 0 {
		b.WriteString("no flows to check\n")
	}
	for i, r := range apps {
		if i >= 10 {
			fmt.Fprintf(&b, "… %d more apps (see the report)\n", len(apps)-i)
			break
		}
		fmt.Fprintf(&b, "%s · %s · %d flows · %d hosts\n", appName(r.App), durText(r.DurationMs), r.Flows, r.Hosts)
		if len(r.Findings) == 0 {
			b.WriteString("  nothing found\n")
		}
		for j, f := range r.Findings {
			if j >= 15 {
				fmt.Fprintf(&b, "  … %d more findings\n", len(r.Findings)-j)
				break
			}
			fmt.Fprintf(&b, "%-5s %s: %s · first at +%.1f s · %s\n", sevShort[f.Severity], f.Title, f.Detail,
				float64(f.FirstMs)/1000, flowIDs(f.Flows, 3))
		}
	}
	if !facts {
		b.WriteString("note: the phone gave no device facts, so advertising ID, Android ID, device and installed-apps checks were skipped\n")
	}
	if reportPath != "" {
		b.WriteString("full report: " + reportPath + "\n")
	}
	return b.String()
}

// Markdown is the full report.
func Markdown(apps []AppReport, title string, made time.Time, facts bool) string {
	var b strings.Builder
	fmt.Fprintf(&b, "# Privacy report · %s\n\n", title)
	fmt.Fprintf(&b, "Made %s by the IDM Network Interceptor. It lists what kinds of data the apps sent and where; "+
		"the device's own values are not written here. Flow ids (f123) are the proof: open them in the Network page or with `net_get`.\n\n",
		made.Format("2006-01-02 15:04"))
	if !facts {
		b.WriteString("> The phone gave no device facts: the advertising ID, Android ID, device and installed-apps checks were skipped.\n\n")
	}
	if len(apps) == 0 {
		b.WriteString("No flows to check.\n")
	}
	for _, r := range apps {
		fmt.Fprintf(&b, "## %s\n\n%s · %d flows · %d hosts\n\n", appName(r.App), durText(r.DurationMs), r.Flows, r.Hosts)
		if len(r.Findings) == 0 {
			b.WriteString("Nothing found.\n\n")
			continue
		}
		b.WriteString("| Severity | What | Where | Flows | First |\n|---|---|---|---|---|\n")
		for _, f := range r.Findings {
			fmt.Fprintf(&b, "| %s | %s | %s | %d | +%.1f s |\n", strings.ToUpper(f.Severity), mdCell(f.Title), mdCell(strings.Join(first(f.Hosts, 4), ", ")),
				f.Count, float64(f.FirstMs)/1000)
		}
		b.WriteString("\n")
		for _, f := range r.Findings {
			fmt.Fprintf(&b, "### %s (%s)\n\n%s\n\nFlows: %s\n\n", f.Title, f.Severity, f.Detail, flowIDs(f.Flows, 20))
		}
		if len(r.Trackers) > 0 {
			b.WriteString("### Tracker hosts\n\n| Host | Company | Category | Flows |\n|---|---|---|---|\n")
			for _, t := range r.Trackers {
				fmt.Fprintf(&b, "| %s | %s | %s | %d |\n", t.Host, t.Company, t.Category, t.Count)
			}
			b.WriteString("\n")
		}
	}
	b.WriteString("---\nSeverity: high = advertising ID, Android ID, installed apps, precise location, email or phone number sent to a third party " +
		"(a tracker or a host outside the app's own domain); medium = the same to the app's own servers, or device model/build to trackers; " +
		"low = trackers contacted, weak transport (plain http with a body or cookies, TLS 1.0/1.1, secrets in URLs). " +
		"\"Own domain\" is a guess from the package name.\n")
	return b.String()
}

func first(list []string, n int) []string {
	if len(list) > n {
		return append(append([]string{}, list[:n]...), fmt.Sprintf("+%d", len(list)-n))
	}
	return list
}

func mdCell(s string) string { return strings.ReplaceAll(s, "|", "\\|") }
