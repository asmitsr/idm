package opencode

import (
	"os"
	"path/filepath"
	"testing"
)

func TestOpenCodeUninstallKeepAndDeleteData(t *testing.T) {
	home := t.TempDir()
	t.Setenv("XDG_DATA_HOME", "")
	t.Setenv("XDG_CONFIG_HOME", "")
	t.Setenv("XDG_STATE_HOME", "")
	t.Setenv("XDG_CACHE_HOME", "")

	bin := filepath.Join(home, ".opencode", "bin", "opencode")
	db := filepath.Join(home, ".local", "share", "opencode", "opencode.db")
	cfg := filepath.Join(home, ".config", "opencode", "opencode.json")
	bridgeCfg := filepath.Join(home, ".antigem_bridge", "opencode", "opencode.json")
	for _, f := range []string{bin, db, cfg, bridgeCfg} {
		if err := os.MkdirAll(filepath.Dir(f), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(f, []byte("data"), 0o755); err != nil {
			t.Fatal(err)
		}
	}

	m := NewManager(home, home, bin)
	info, _, _ := m.uninstallTargets()
	if !info.Installed || !info.CanUninstall {
		t.Fatalf("expected uninstallable opencode, got %+v", info)
	}

	if err := m.uninstall(&installJob{Kind: "uninstall"}, false); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Lstat(filepath.Join(home, ".opencode")); !os.IsNotExist(err) {
		t.Fatal("expected empty ~/.opencode removed")
	}
	for _, kept := range []string{db, cfg, bridgeCfg} {
		if _, err := os.Stat(kept); err != nil {
			t.Fatalf("expected %s kept", kept)
		}
	}

	// Re-create binary and uninstall with deleteData=true.
	if err := os.MkdirAll(filepath.Dir(bin), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(bin, []byte("data"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := m.uninstall(&installJob{Kind: "uninstall"}, true); err != nil {
		t.Fatal(err)
	}
	for _, gone := range []string{
		filepath.Join(home, ".local", "share", "opencode"),
		filepath.Join(home, ".config", "opencode"),
		filepath.Join(home, ".antigem_bridge", "opencode"),
	} {
		if _, err := os.Lstat(gone); !os.IsNotExist(err) {
			t.Fatalf("expected %s removed", gone)
		}
	}
}
