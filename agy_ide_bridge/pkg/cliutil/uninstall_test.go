package cliutil

import (
	"os"
	"path/filepath"
	"testing"
)

func TestPathSizeExcludingAndSymlinks(t *testing.T) {
	dir := t.TempDir()
	keep := filepath.Join(dir, "keep.txt")
	exclDir := filepath.Join(dir, "packages")
	exclFile := filepath.Join(exclDir, "big.bin")
	if err := os.MkdirAll(exclDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(keep, make([]byte, 120), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(exclFile, make([]byte, 5000), 0o644); err != nil {
		t.Fatal(err)
	}
	// Symlink to big file should not follow and double count.
	if err := os.Symlink(exclFile, filepath.Join(dir, "link")); err != nil {
		t.Fatal(err)
	}

	got := PathSizeExcluding(dir, exclDir)
	if got < 120 || got >= 5000 {
		t.Fatalf("unexpected excluded size: %d", got)
	}
	if full := PathSize(exclDir); full != 5000 {
		t.Fatalf("expected 5000 for exclDir, got %d", full)
	}
}

func TestDisplayPathAndIsUnder(t *testing.T) {
	home := "/data/user/0/ai.antidev/files/home"
	prefix := "/data/user/0/ai.antidev/files/usr"
	if got := DisplayPath(home, prefix, filepath.Join(home, ".codex")); got != "~/.codex" {
		t.Fatalf("got %q", got)
	}
	if got := DisplayPath(home, prefix, filepath.Join(prefix, "bin", "codex")); got != "$PREFIX/bin/codex" {
		t.Fatalf("got %q", got)
	}
	if !IsUnder(filepath.Join(home, ".local", "bin", "agy"), home) {
		t.Fatal("expected IsUnder true")
	}
	if IsUnder("/usr/bin/agy", home) {
		t.Fatal("expected IsUnder false")
	}
}

func TestSafeRemoveAllNeverFollowsSymlinks(t *testing.T) {
	root := t.TempDir()
	home := filepath.Join(root, "home")
	outside := filepath.Join(root, "outside")
	outsideSub := filepath.Join(outside, "packages")
	secret := filepath.Join(outside, "secret.txt")
	outsidePkgFile := filepath.Join(outsideSub, "keep.txt")
	for _, f := range []string{secret, outsidePkgFile} {
		if err := os.MkdirAll(filepath.Dir(f), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(f, []byte("precious"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	if err := os.MkdirAll(home, 0o755); err != nil {
		t.Fatal(err)
	}

	// 1. Directory containing symlinks to outside directory and outside file:
	// SafeRemoveAll must unlink only the symlinks and never touch outside files.
	agentDir := filepath.Join(home, ".claude")
	if err := os.MkdirAll(filepath.Join(agentDir, "nested"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(outside, filepath.Join(agentDir, "link-to-outside-dir")); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(secret, filepath.Join(agentDir, "nested", "link-to-secret")); err != nil {
		t.Fatal(err)
	}
	if err := SafeRemoveAll(home, "", agentDir); err != nil {
		t.Fatalf("SafeRemoveAll(agentDir) failed: %v", err)
	}
	if _, err := os.Lstat(agentDir); !os.IsNotExist(err) {
		t.Fatal("expected agentDir removed")
	}
	if _, err := os.Stat(secret); err != nil {
		t.Fatalf("outside secret was touched: %v", err)
	}
	if _, err := os.Stat(outsidePkgFile); err != nil {
		t.Fatalf("outside packages file was touched: %v", err)
	}

	// 2. Symlinked parent directory inside home: trying to delete a child through it must be refused.
	symlinkedDot := filepath.Join(home, ".codex")
	if err := os.Symlink(outside, symlinkedDot); err != nil {
		t.Fatal(err)
	}
	if err := SafeRemoveAll(home, "", filepath.Join(symlinkedDot, "packages")); err == nil {
		t.Fatal("expected SafeRemoveAll to refuse traversing symlinked parent directory")
	}
	if _, err := os.Stat(outsidePkgFile); err != nil {
		t.Fatalf("outside packages file was deleted through symlinked parent: %v", err)
	}

	// 3. Target itself is a symlink to an outside directory: only the symlink is unlinked, outside stays intact.
	if err := SafeRemoveAll(home, "", symlinkedDot); err != nil {
		t.Fatalf("SafeRemoveAll(symlinkedDot) failed: %v", err)
	}
	if _, err := os.Lstat(symlinkedDot); !os.IsNotExist(err) {
		t.Fatal("expected symlink itself to be removed")
	}
	if _, err := os.Stat(secret); err != nil {
		t.Fatalf("outside target of symlink was touched: %v", err)
	}

	// 4. Read-only directory inside target is still removed cleanly.
	roDir := filepath.Join(home, ".dsh", "ro")
	roFile := filepath.Join(roDir, "file.txt")
	if err := os.MkdirAll(roDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(roFile, []byte("x"), 0o444); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(roDir, 0o500); err != nil {
		t.Fatal(err)
	}
	if err := SafeRemoveAll(home, "", filepath.Join(home, ".dsh")); err != nil {
		t.Fatalf("SafeRemoveAll failed on read-only subdir: %v", err)
	}
	if _, err := os.Lstat(filepath.Join(home, ".dsh")); !os.IsNotExist(err) {
		t.Fatal("expected .dsh with read-only subdir removed")
	}
}

func TestValidateRemovePathBlocksProtectedPaths(t *testing.T) {
	root := t.TempDir()
	home := filepath.Join(root, "files", "home")
	prefix := filepath.Join(root, "files", "usr")
	blocked := []string{
		"",
		".",
		"relative/path",
		"/",
		"/usr",
		"/sdcard",
		home,
		filepath.Dir(home),
		prefix,
		filepath.Join(prefix, "bin"),
		filepath.Join(prefix, "glibc"),
		filepath.Join(home, ".local"),
		filepath.Join(home, ".local", "bin"),
		filepath.Join(home, ".local", "share"),
		filepath.Join(home, ".config"),
		filepath.Join(home, ".cache"),
		filepath.Join(home, ".antigem"),
		filepath.Join(home, ".antigem_bridge"),
	}
	for _, p := range blocked {
		if err := ValidateRemovePath(home, prefix, p); err == nil {
			t.Fatalf("expected ValidateRemovePath to block %q", p)
		}
	}
	allowed := []string{
		filepath.Join(home, ".codex"),
		filepath.Join(home, ".local", "bin", "agy"),
		filepath.Join(home, ".local", "share", "claude"),
		filepath.Join(home, ".antigem", "claude-attachments"),
		filepath.Join(home, ".antigem_bridge", "opencode"),
		filepath.Join(prefix, "bin", "claude"),
	}
	for _, p := range allowed {
		if err := ValidateRemovePath(home, prefix, p); err != nil {
			t.Fatalf("expected ValidateRemovePath to allow %q, got %v", p, err)
		}
	}
}
