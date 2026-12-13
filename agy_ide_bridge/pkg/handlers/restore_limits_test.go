package handlers

import (
	"archive/zip"
	"bytes"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"

	"gemini-server/pkg/config"
)

// A restore writes whatever it is given to disk, so the size is checked before anything is unpacked. Both checks
// are exercised here with tiny limits: the point is where the limit is applied, not the 512 MB number.
func restoreTestHandler(t *testing.T) *Handler {
	t.Helper()
	base := t.TempDir()
	cfg := &config.Config{
		AppDataDir: filepath.Join(base, "data"),
		BrainDir:   filepath.Join(base, "brain"),
	}
	for _, dir := range []string{cfg.AppDataDir, cfg.BrainDir} {
		if err := os.MkdirAll(dir, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	return NewHandler(cfg, nil)
}

func TestRestoreRejectsTooLargeUpload(t *testing.T) {
	h := restoreTestHandler(t)
	old := maxRestoreArchiveBytes
	maxRestoreArchiveBytes = 1 << 10
	defer func() { maxRestoreArchiveBytes = old }()

	body := bytes.Repeat([]byte("x"), int(maxRestoreArchiveBytes)+1)
	req := httptest.NewRequest(http.MethodPost, "/api/conversations/restore", bytes.NewReader(body))
	rec := httptest.NewRecorder()
	h.RestoreConversationHandler(rec, req)

	if rec.Code != http.StatusRequestEntityTooLarge {
		t.Fatalf("got %d, want %d: %s", rec.Code, http.StatusRequestEntityTooLarge, rec.Body)
	}
}

func TestRestoreRejectsOversizedMember(t *testing.T) {
	h := restoreTestHandler(t)
	old := maxRestoreEntryBytes
	maxRestoreEntryBytes = 1 << 10
	defer func() { maxRestoreEntryBytes = old }()

	var archive bytes.Buffer
	zw := zip.NewWriter(&archive)
	w, err := zw.Create("conversations/conv1.db")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := w.Write(bytes.Repeat([]byte("x"), int(maxRestoreEntryBytes)+1)); err != nil {
		t.Fatal(err)
	}
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}

	req := httptest.NewRequest(http.MethodPost, "/api/conversations/restore", bytes.NewReader(archive.Bytes()))
	rec := httptest.NewRecorder()
	h.RestoreConversationHandler(rec, req)

	if rec.Code != http.StatusRequestEntityTooLarge {
		t.Fatalf("got %d, want %d: %s", rec.Code, http.StatusRequestEntityTooLarge, rec.Body)
	}
	if _, err := os.Stat(filepath.Join(h.Cfg.AppDataDir, "conversations", "conv1.db")); err == nil {
		t.Fatal("the oversized member was written before it was rejected")
	}
}
