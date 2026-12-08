package androiddns

import (
	"bufio"
	"context"
	"net"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"time"
)

// Neither the Termux build nor the chroot build has a reliable /etc/resolv.conf: it goes stale when the phone
// switches networks (Wi-Fi -> mobile data), and then every lookup in the bridge asks a dead server while the
// app's own network (Android's live DNS) keeps working. So the bridge never trusts resolv.conf alone: each lookup
// tries the servers named there first (re-read every time, so a refreshed file is picked up at once) and falls
// back to public DNS when none of them answers. A resolv.conf that names no usable server (some ROMs ship one
// pointing at ::1) counts as missing.
//
// This is deliberately ONE file with no GOOS suffix, serving both builds. It used to be two files
// (dns_android.go + dns_linux.go) with identical symbols, but Go matches GOOS=android builds against _linux
// files too ("Using GOOS=android matches build tags and files as for GOOS=linux"), so the two files were compiled
// together and the build failed with "nameservers redeclared". Keep the resolver here only.
func init() {
	var next uint32
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
			d := net.Dialer{Timeout: 5 * time.Second}
			servers := nameservers()
			start := int(atomic.AddUint32(&next, 1))
			var lastErr error
			for i := range servers {
				c, err := d.DialContext(ctx, network, servers[(start+i)%len(servers)])
				if err == nil {
					return c, nil
				}
				lastErr = err
			}
			return nil, lastErr
		},
	}
}

// nameservers: /etc/resolv.conf first (the chroot's file in chroot mode, Termux's file in Termux mode), then the
// Termux prefix copies, then public DNS as a last resort. Loopback and link-local nameservers never count, so the
// list always ends with a server that can answer.
func nameservers() []string {
	seen := map[string]bool{}
	var out []string
	add := func(path string) {
		for _, s := range readNameservers(path) {
			if !seen[s] {
				seen[s] = true
				out = append(out, s)
			}
		}
	}
	add("/etc/resolv.conf")
	if prefix := os.Getenv("PREFIX"); prefix != "" {
		add(filepath.Join(prefix, "etc", "resolv.conf"))
	}
	add("/data/data/com.termux/files/usr/etc/resolv.conf")
	for _, s := range []string{"8.8.8.8:53", "1.1.1.1:53"} {
		if !seen[s] {
			out = append(out, s)
		}
	}
	return out
}

func readNameservers(path string) []string {
	f, err := os.Open(path)
	if err != nil {
		return nil
	}
	defer f.Close()
	var out []string
	sc := bufio.NewScanner(f)
	for sc.Scan() {
		fields := strings.Fields(sc.Text())
		if len(fields) >= 2 && fields[0] == "nameserver" {
			if ip := net.ParseIP(fields[1]); ip != nil && !ip.IsLoopback() && !ip.IsLinkLocalUnicast() {
				out = append(out, net.JoinHostPort(fields[1], "53"))
			}
		}
	}
	return out
}
