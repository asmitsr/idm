package claude

import (
	"bytes"
	"os"
	"path/filepath"
	"runtime"
	"testing"
)

func TestClaudeUninstallKeepAndDeleteData(t *testing.T) {
	if runtime.GOOS == "android" {
		t.Skip("Linux/desktop symlink layout test")
	}
	home := t.TempDir()
	ver := filepath.Join(home, ".local", "share", "claude", "versions", "2.1.100")
	localBin := filepath.Join(home, ".local", "bin", "claude")
	settings := filepath.Join(home, ".claude", "settings.json")
	dotJson := filepath.Join(home, ".claude.json")
	dotTmp := filepath.Join(home, ".claude.json.tmp.99.abc")
	att := filepath.Join(home, ".antigem", "claude-attachments", "a")

	for _, f := range []string{ver, settings, dotJson, dotTmp, att} {
		if err := os.MkdirAll(filepath.Dir(f), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(f, []byte("hello"), 0o755); err != nil {
			t.Fatal(err)
		}
	}
	if err := os.MkdirAll(filepath.Dir(localBin), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(ver, localBin); err != nil {
		t.Fatal(err)
	}

	m := NewManager(home, home, localBin)
	info, _, _ := m.uninstallTargets()
	if !info.Installed || !info.CanUninstall {
		t.Fatalf("expected uninstallable claude, got %+v", info)
	}

	var logBuf bytes.Buffer
	if err := m.uninstall(&logBuf, false); err != nil {
		t.Fatal(err)
	}
	for _, gone := range []string{filepath.Join(home, ".local", "share", "claude"), localBin} {
		if _, err := os.Lstat(gone); !os.IsNotExist(err) {
			t.Fatalf("expected %s removed", gone)
		}
	}
	for _, kept := range []string{settings, dotJson, att} {
		if _, err := os.Stat(kept); err != nil {
			t.Fatalf("expected %s kept", kept)
		}
	}

	// Re-create binary and uninstall with deleteData=true.
	if err := os.MkdirAll(filepath.Dir(ver), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(ver, []byte("hello"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(ver, localBin); err != nil {
		t.Fatal(err)
	}
	if err := m.uninstall(&logBuf, true); err != nil {
		t.Fatal(err)
	}
	for _, gone := range []string{filepath.Join(home, ".claude"), dotJson, dotTmp, filepath.Join(home, ".antigem", "claude-attachments")} {
		if _, err := os.Lstat(gone); !os.IsNotExist(err) {
			t.Fatalf("expected %s removed", gone)
		}
	}
}
