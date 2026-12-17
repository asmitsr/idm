package codex

import (
	"context"
	"os"
	"path/filepath"
	"testing"
)

func TestCodexUninstallOfficialLayoutKeepAndDeleteData(t *testing.T) {
	home := t.TempDir()
	t.Setenv("CODEX_HOME", "")

	pkgBin := filepath.Join(home, ".codex", "packages", "standalone", "current", "bin", "codex")
	localBin := filepath.Join(home, ".local", "bin", "codex")
	localHost := filepath.Join(home, ".local", "bin", codeModeHostName)
	authFile := filepath.Join(home, ".codex", "auth.json")

	for _, f := range []string{pkgBin, localHost, authFile} {
		if err := os.MkdirAll(filepath.Dir(f), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(f, []byte("codex-data"), 0o755); err != nil {
			t.Fatal(err)
		}
	}
	if err := os.Symlink(pkgBin, localBin); err != nil {
		t.Fatal(err)
	}

	m := NewManager(home, home, localBin)
	info, _, _ := m.uninstallTargets()
	if !info.Installed || !info.CanUninstall {
		t.Fatalf("expected uninstallable codex, got %+v", info)
	}
	// ~/.codex/packages must NOT be counted in data_bytes.
	if info.DataBytes != int64(len("codex-data")) {
		t.Fatalf("expected data_bytes=%d, got %d", len("codex-data"), info.DataBytes)
	}

	// Uninstall keeping ~/.codex: packages + links go, auth.json stays.
	if err := m.uninstall(context.Background(), &installJob{Kind: "uninstall"}, false); err != nil {
		t.Fatal(err)
	}
	for _, gone := range []string{filepath.Join(home, ".codex", "packages"), localBin, localHost} {
		if _, err := os.Lstat(gone); !os.IsNotExist(err) {
			t.Fatalf("expected %s removed", gone)
		}
	}
	if _, err := os.Stat(authFile); err != nil {
		t.Fatalf("expected auth.json kept: %v", err)
	}

	// Re-create standalone binary and uninstall deleting ~/.codex.
	if err := os.WriteFile(localBin, []byte("bin"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := m.uninstall(context.Background(), &installJob{Kind: "uninstall"}, true); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Lstat(filepath.Join(home, ".codex")); !os.IsNotExist(err) {
		t.Fatal("expected ~/.codex removed")
	}
}

func TestCodexUninstallRefusesDangerousCodexHome(t *testing.T) {
	home := t.TempDir()
	localBin := filepath.Join(home, ".local", "bin", "codex")
	important := filepath.Join(home, "my-project.txt")
	for _, f := range []string{localBin, important} {
		if err := os.MkdirAll(filepath.Dir(f), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(f, []byte("keep"), 0o755); err != nil {
			t.Fatal(err)
		}
	}
	// Misconfigured CODEX_HOME pointing at $HOME itself must never wipe $HOME.
	t.Setenv("CODEX_HOME", home)
	m := NewManager(home, home, localBin)
	info, _, _ := m.uninstallTargets()
	if len(info.DataPaths) != 0 {
		t.Fatalf("expected protected CODEX_HOME=$HOME excluded from data_paths, got %v", info.DataPaths)
	}
	err := m.uninstall(context.Background(), &installJob{Kind: "uninstall"}, true)
	if err == nil {
		t.Fatal("expected uninstall(deleteData=true) with CODEX_HOME=$HOME to refuse wiping $HOME")
	}
	if _, statErr := os.Stat(important); statErr != nil {
		t.Fatalf("$HOME file must remain untouched: %v", statErr)
	}
}
