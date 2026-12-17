package cliutil

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
)

// UninstallInfo describes what uninstalling an agent CLI will remove (binary/package vs. optional dot/data folders).
type UninstallInfo struct {
	Success      bool     `json:"success"`
	Installed    bool     `json:"installed"`
	CanUninstall bool     `json:"can_uninstall"`
	Reason       string   `json:"reason,omitempty"`
	BinaryBytes  int64    `json:"binary_bytes"`
	BinaryPaths  []string `json:"binary_paths,omitempty"`
	DataBytes    int64    `json:"data_bytes"`
	DataPaths    []string `json:"data_paths,omitempty"`
	Method       string   `json:"method,omitempty"`
}

// UninstallRequest is the JSON body of POST /api/<agent>/cli/uninstall (or /remove).
type UninstallRequest struct {
	DeleteData     bool `json:"delete_data"`
	DeleteSettings bool `json:"delete_settings"`
}

// DecodeUninstallRequest reads an optional JSON body (an empty body defaults to keeping data).
func DecodeUninstallRequest(r *http.Request) (UninstallRequest, error) {
	var req UninstallRequest
	if r.Body == nil {
		return req, nil
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<16)).Decode(&req); err != nil && err != io.EOF {
		return req, err
	}
	return req, nil
}

// Exists reports whether path exists on disk (including a dangling symlink).
func Exists(path string) bool {
	if path == "" {
		return false
	}
	_, err := os.Lstat(path)
	return err == nil
}

// SamePath reports whether a and b refer to the same path (lexically, or the same filesystem entry on Android where
// /data/data/<pkg> and /data/user/0/<pkg> alias the same directory).
func SamePath(a, b string) bool {
	if a == "" || b == "" {
		return false
	}
	if filepath.Clean(a) == filepath.Clean(b) {
		return true
	}
	fiA, errA := os.Lstat(a)
	fiB, errB := os.Lstat(b)
	return errA == nil && errB == nil && os.SameFile(fiA, fiB)
}

// IsUnder reports whether path is equal to dir or strictly inside dir (also matching aliased parent mounts such as
// Android's /data/data/<pkg> vs /data/user/0/<pkg>).
func IsUnder(path, dir string) bool {
	if path == "" || dir == "" {
		return false
	}
	p := filepath.Clean(path)
	d := filepath.Clean(dir)
	if p == d || strings.HasPrefix(p, d+string(os.PathSeparator)) {
		return true
	}
	di, err := os.Stat(d)
	if err != nil {
		return false
	}
	cur := p
	for {
		if ci, err := os.Lstat(cur); err == nil && os.SameFile(ci, di) {
			return true
		}
		parent := filepath.Dir(cur)
		if parent == cur {
			return false
		}
		cur = parent
	}
}

// PathSize returns the disk size of path without following symlinks.
func PathSize(path string) int64 {
	return PathSizeExcluding(path)
}

// PathSizeExcluding returns the disk size of path without following symlinks, skipping any cleaned path in exclude.
func PathSizeExcluding(path string, exclude ...string) int64 {
	if path == "" {
		return 0
	}
	skip := make(map[string]bool, len(exclude))
	for _, e := range exclude {
		if e != "" {
			skip[filepath.Clean(e)] = true
		}
	}
	return walkSize(filepath.Clean(path), skip)
}

func walkSize(p string, skip map[string]bool) int64 {
	if skip[p] {
		return 0
	}
	fi, err := os.Lstat(p)
	if err != nil {
		return 0
	}
	if !fi.IsDir() {
		return fi.Size()
	}
	entries, err := os.ReadDir(p)
	if err != nil {
		return 0
	}
	var total int64
	for _, e := range entries {
		child := filepath.Join(p, e.Name())
		if skip[child] {
			continue
		}
		if e.Type()&os.ModeSymlink != 0 {
			if info, err := e.Info(); err == nil {
				total += info.Size()
			}
			continue
		}
		if e.IsDir() {
			total += walkSize(child, skip)
		} else if info, err := e.Info(); err == nil {
			total += info.Size()
		}
	}
	return total
}

// TotalSize returns the combined size of paths (deduplicated by cleaned path, without following symlinks).
func TotalSize(paths []string) int64 {
	seen := make(map[string]bool, len(paths))
	var total int64
	for _, p := range paths {
		if p == "" {
			continue
		}
		cp := filepath.Clean(p)
		if seen[cp] {
			continue
		}
		seen[cp] = true
		total += PathSize(cp)
	}
	return total
}

// DedupExisting keeps existing paths in order, deduplicated by cleaned path.
func DedupExisting(paths []string) []string {
	seen := make(map[string]bool, len(paths))
	out := make([]string, 0, len(paths))
	for _, p := range paths {
		if p == "" {
			continue
		}
		cp := filepath.Clean(p)
		if seen[cp] || !Exists(cp) {
			continue
		}
		seen[cp] = true
		out = append(out, cp)
	}
	return out
}

func stripPrefixPath(base, path string) (string, bool) {
	if base == "" {
		return "", false
	}
	cb := filepath.Clean(base)
	cp := filepath.Clean(path)
	if cp == cb {
		return "", true
	}
	if strings.HasPrefix(cp, cb+string(os.PathSeparator)) {
		return cp[len(cb):], true
	}
	// On Android, /data/data/<pkg> and /data/user/0/<pkg> alias the same app directory.
	alt := ""
	if strings.HasPrefix(cb, "/data/data/") {
		alt = "/data/user/0/" + strings.TrimPrefix(cb, "/data/data/")
	} else if strings.HasPrefix(cb, "/data/user/0/") {
		alt = "/data/data/" + strings.TrimPrefix(cb, "/data/user/0/")
	}
	if alt != "" {
		if cp == alt {
			return "", true
		}
		if strings.HasPrefix(cp, alt+string(os.PathSeparator)) {
			return cp[len(alt):], true
		}
	}
	return "", false
}

// DisplayPath formats a path for UI display using ~ for home and $PREFIX for prefix.
func DisplayPath(home, prefix, path string) string {
	cp := filepath.Clean(path)
	if rest, ok := stripPrefixPath(home, cp); ok {
		return "~" + rest
	}
	if rest, ok := stripPrefixPath(prefix, cp); ok {
		return "$PREFIX" + rest
	}
	return cp
}

// DisplayPaths formats paths for UI display, deduplicating results.
func DisplayPaths(home, prefix string, paths []string) []string {
	seen := make(map[string]bool, len(paths))
	out := make([]string, 0, len(paths))
	for _, p := range paths {
		if p == "" {
			continue
		}
		d := DisplayPath(home, prefix, p)
		if !seen[d] {
			seen[d] = true
			out = append(out, d)
		}
	}
	return out
}

// FileContains reports whether path is a regular (non-symlink) file up to maxBytes that contains needle.
func FileContains(path, needle string, maxBytes int64) bool {
	fi, err := os.Lstat(path)
	if err != nil || !fi.Mode().IsRegular() || fi.Size() > maxBytes {
		return false
	}
	b, err := os.ReadFile(path)
	return err == nil && strings.Contains(string(b), needle)
}

// FormatBytes formats a byte count into a short human-readable string (e.g. "254 MB", "1.1 GB").
func FormatBytes(n int64) string {
	switch {
	case n >= 1<<30:
		return fmt.Sprintf("%.1f GB", float64(n)/(1<<30))
	case n >= 1<<20:
		return fmt.Sprintf("%.1f MB", float64(n)/(1<<20))
	case n >= 1<<10:
		return fmt.Sprintf("%.0f KB", float64(n)/(1<<10))
	default:
		return fmt.Sprintf("%d B", n)
	}
}

// ValidateRemovePath verifies that path is safe to delete: absolute, not a root/protected directory
// (such as $HOME, $PREFIX, ~/.local, ~/.config, ~/.antigem, ~/.antigem_bridge), and has no intermediate
// symlink inside home/prefix that would redirect deletion outside its intended tree.
func ValidateRemovePath(home, prefix, path string) error {
	if strings.TrimSpace(path) == "" {
		return errors.New("refusing to remove empty path")
	}
	cp := filepath.Clean(path)
	if !filepath.IsAbs(cp) {
		return fmt.Errorf("refusing to remove relative path %q", path)
	}
	if filepath.Dir(cp) == cp {
		return fmt.Errorf("refusing to remove root path %q", cp)
	}
	// Require at least 2 path components below root (blocks /home, /usr, /etc, /data, /sdcard, etc.).
	rel := strings.TrimPrefix(cp, filepath.VolumeName(cp))
	rel = strings.Trim(rel, string(os.PathSeparator))
	if len(strings.Split(rel, string(os.PathSeparator))) < 2 {
		return fmt.Errorf("refusing to remove top-level path %q", cp)
	}

	protected := make([]string, 0, 16)
	if home != "" {
		ch := filepath.Clean(home)
		protected = append(protected,
			ch,
			filepath.Dir(ch),
			filepath.Join(ch, ".local"),
			filepath.Join(ch, ".local", "bin"),
			filepath.Join(ch, ".local", "share"),
			filepath.Join(ch, ".local", "state"),
			filepath.Join(ch, ".config"),
			filepath.Join(ch, ".cache"),
			filepath.Join(ch, ".antigem"),
			filepath.Join(ch, ".antigem_bridge"),
		)
	}
	if prefix != "" {
		cpre := filepath.Clean(prefix)
		protected = append(protected,
			cpre,
			filepath.Dir(cpre),
			filepath.Join(cpre, "bin"),
			filepath.Join(cpre, "lib"),
			filepath.Join(cpre, "etc"),
			filepath.Join(cpre, "share"),
			filepath.Join(cpre, "glibc"),
		)
	}
	for _, p := range protected {
		if SamePath(cp, p) {
			return fmt.Errorf("refusing to remove protected directory %s", DisplayPath(home, prefix, cp))
		}
	}

	// Ensure no intermediate parent directory between home (or prefix) and cp is a symlink,
	// so deletion can never traverse through a symlinked parent folder into an unrelated target.
	checkAncestorsUnder := func(base string) error {
		if base == "" || !IsUnder(cp, base) {
			return nil
		}
		cur := filepath.Dir(cp)
		for !SamePath(cur, base) {
			fi, err := os.Lstat(cur)
			if err == nil && fi.Mode()&os.ModeSymlink != 0 {
				return fmt.Errorf("refusing to traverse symlinked parent directory %s", DisplayPath(home, prefix, cur))
			}
			parent := filepath.Dir(cur)
			if parent == cur {
				break
			}
			cur = parent
		}
		return nil
	}
	if err := checkAncestorsUnder(home); err != nil {
		return err
	}
	if err := checkAncestorsUnder(prefix); err != nil {
		return err
	}
	return nil
}

// SafeRemoveFile removes a single file or symlink (never a directory, never following a symlink).
func SafeRemoveFile(home, prefix, path string) error {
	if err := ValidateRemovePath(home, prefix, path); err != nil {
		return err
	}
	cp := filepath.Clean(path)
	fi, err := os.Lstat(cp)
	if os.IsNotExist(err) {
		return nil
	}
	if err != nil {
		return err
	}
	if fi.IsDir() && fi.Mode()&os.ModeSymlink == 0 {
		return fmt.Errorf("refusing to remove directory %s as a file", DisplayPath(home, prefix, cp))
	}
	if err := os.Remove(cp); err != nil && !os.IsNotExist(err) {
		return err
	}
	return nil
}

// SafeRemoveAll removes path without ever following symlinks: if path itself is a symlink, only the
// symlink is unlinked; if path is a real directory, its tree is removed recursively while unlinking
// any contained symlinks without traversing them.
func SafeRemoveAll(home, prefix, path string) error {
	if err := ValidateRemovePath(home, prefix, path); err != nil {
		return err
	}
	cp := filepath.Clean(path)
	fi, err := os.Lstat(cp)
	if os.IsNotExist(err) {
		return nil
	}
	if err != nil {
		return err
	}
	if fi.Mode()&os.ModeSymlink != 0 || !fi.IsDir() {
		if err := os.Remove(cp); err != nil && !os.IsNotExist(err) {
			return err
		}
		return nil
	}
	return removeTreeNoFollow(cp)
}

func removeTreeNoFollow(dir string) error {
	entries, err := os.ReadDir(dir)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		// Only chmod a verified real directory (never a symlink) if read-only permissions blocked listing.
		if fi, lerr := os.Lstat(dir); lerr == nil && fi.IsDir() && fi.Mode()&os.ModeSymlink == 0 {
			_ = os.Chmod(dir, 0o700)
			entries, err = os.ReadDir(dir)
		}
		if err != nil {
			if os.IsNotExist(err) {
				return nil
			}
			return err
		}
	}
	for _, e := range entries {
		child := filepath.Join(dir, e.Name())
		fi, lerr := os.Lstat(child)
		if os.IsNotExist(lerr) {
			continue
		}
		if lerr != nil {
			return lerr
		}
		if fi.Mode()&os.ModeSymlink != 0 || !fi.IsDir() {
			if rerr := os.Remove(child); rerr != nil && !os.IsNotExist(rerr) {
				if os.IsPermission(rerr) {
					if dfi, derr := os.Lstat(dir); derr == nil && dfi.IsDir() && dfi.Mode()&os.ModeSymlink == 0 {
						_ = os.Chmod(dir, 0o700)
						rerr = os.Remove(child)
					}
				}
				if rerr != nil && !os.IsNotExist(rerr) {
					return rerr
				}
			}
			continue
		}
		if rerr := removeTreeNoFollow(child); rerr != nil {
			return rerr
		}
	}
	if err := os.Remove(dir); err != nil && !os.IsNotExist(err) {
		return err
	}
	return nil
}
