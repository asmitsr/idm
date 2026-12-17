package handlers

import (
	"os"
	"path/filepath"
	"testing"

	"gemini-server/pkg/config"
	"gemini-server/pkg/hub"
)

func TestAgyUninstallKeepAndDeleteData(t *testing.T) {
	home := t.TempDir()
	bin := filepath.Join(home, ".local", "bin", "agy")
	oldBackup := filepath.Join(home, ".local", "bin", "agy.12345.old")
	unrelated := filepath.Join(home, ".local", "bin", "agy_ide_bridge")
	geminiFile := filepath.Join(home, ".gemini", "antigravity-cli", "state.pbtxt")
	cfgFile := filepath.Join(home, ".config", "antigravity", "credential-user-scope")

	for _, f := range []string{bin, oldBackup, unrelated, geminiFile, cfgFile} {
		if err := os.MkdirAll(filepath.Dir(f), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(f, []byte("payload"), 0o755); err != nil {
			t.Fatal(err)
		}
	}

	h := NewHandler(&config.Config{HomeDir: home}, hub.NewHubManager("0", home, filepath.Join(home, ".gemini", "antigravity-cli"), "", bin))
	resetCalled := false
	h.OnResetWebProxy = func() { resetCalled = true }

	info, _, _ := h.agyUninstallTargets()
	if !info.Installed || !info.CanUninstall {
		t.Fatalf("expected uninstallable agy, got %+v", info)
	}
	if info.BinaryBytes != 14 {
		t.Fatalf("expected 14 binary bytes (bin + .old, not agy_ide_bridge), got %d", info.BinaryBytes)
	}

	// Uninstall keeping data.
	if err := h.uninstallAgy(&agyCliJob{Kind: "uninstall"}, false); err != nil {
		t.Fatal(err)
	}
	for _, gone := range []string{bin, oldBackup} {
		if _, err := os.Lstat(gone); !os.IsNotExist(err) {
			t.Fatalf("expected %s removed", gone)
		}
	}
	for _, kept := range []string{unrelated, geminiFile, cfgFile} {
		if _, err := os.Stat(kept); err != nil {
			t.Fatalf("expected %s kept", kept)
		}
	}
	if resetCalled {
		t.Fatal("OnResetWebProxy must not be called when deleteData is false")
	}

	// Re-create binary and uninstall deleting data.
	if err := os.WriteFile(bin, []byte("payload"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := h.uninstallAgy(&agyCliJob{Kind: "uninstall"}, true); err != nil {
		t.Fatal(err)
	}
	for _, gone := range []string{bin, filepath.Join(home, ".gemini"), filepath.Join(home, ".config", "antigravity")} {
		if _, err := os.Lstat(gone); !os.IsNotExist(err) {
			t.Fatalf("expected %s removed", gone)
		}
	}
	if !resetCalled {
		t.Fatal("expected OnResetWebProxy called when deleteData is true")
	}
}
