package handlers

import (
	"archive/zip"
	"bytes"
	"encoding/binary"
	"mime/multipart"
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

func TestRestoreRejectsTotalAcrossMembersWithoutPartialWrite(t *testing.T) {
	h := restoreTestHandler(t)
	oldEntry, oldTotal := maxRestoreEntryBytes, maxRestoreTotalBytes
	maxRestoreEntryBytes = 1 << 10
	maxRestoreTotalBytes = 1500
	defer func() {
		maxRestoreEntryBytes = oldEntry
		maxRestoreTotalBytes = oldTotal
	}()

	var archive bytes.Buffer
	zw := zip.NewWriter(&archive)
	for _, entry := range []struct {
		name string
		size int
	}{
		{"conversations/conv1.db", 900},
		{"brain/conv1/note.txt", 900},
	} {
		w, err := zw.Create(entry.name)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := w.Write(bytes.Repeat([]byte("a"), entry.size)); err != nil {
			t.Fatal(err)
		}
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
		t.Fatal("earlier member remained on disk after total-limit rejection")
	}
	if _, err := os.Stat(filepath.Join(h.Cfg.BrainDir, "conv1", "note.txt")); err == nil {
		t.Fatal("second member remained on disk after total-limit rejection")
	}
}

func TestRestoreRejectsCorruptCRCAndEnforcesTotalCap(t *testing.T) {
	h := restoreTestHandler(t)
	oldEntry, oldTotal := maxRestoreEntryBytes, maxRestoreTotalBytes
	maxRestoreEntryBytes = 1 << 10
	maxRestoreTotalBytes = 1500
	defer func() {
		maxRestoreEntryBytes = oldEntry
		maxRestoreTotalBytes = oldTotal
	}()

	var archive bytes.Buffer
	zw := zip.NewWriter(&archive)
	w1, err := zw.Create("conversations/conv1.db")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := w1.Write(bytes.Repeat([]byte("b"), 800)); err != nil {
		t.Fatal(err)
	}
	w2, err := zw.Create("brain/conv1/part2.txt")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := w2.Write(bytes.Repeat([]byte("c"), 600)); err != nil {
		t.Fatal(err)
	}
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}

	// Flip the CRC-32 of the first entry in both its local header (offset 14) and central directory header so
	// archive/zip returns zip.ErrChecksum after reading its bytes.
	raw := append([]byte(nil), archive.Bytes()...)
	raw[14] ^= 0xff
	cdSig := []byte{0x50, 0x4b, 0x01, 0x02}
	if idx := bytes.Index(raw, cdSig); idx >= 0 && idx+20 <= len(raw) {
		binary.LittleEndian.PutUint32(raw[idx+16:idx+20], binary.LittleEndian.Uint32(raw[idx+16:idx+20])^0xff)
	}

	req := httptest.NewRequest(http.MethodPost, "/api/conversations/restore", bytes.NewReader(raw))
	rec := httptest.NewRecorder()
	h.RestoreConversationHandler(rec, req)

	if rec.Code != http.StatusBadRequest {
		t.Fatalf("got %d, want %d: %s", rec.Code, http.StatusBadRequest, rec.Body)
	}
	if _, err := os.Stat(filepath.Join(h.Cfg.AppDataDir, "conversations", "conv1.db")); err == nil {
		t.Fatal("corrupted member was installed to disk")
	}
}

func TestRestoreRejectsTooLargeMultipartUpload(t *testing.T) {
	h := restoreTestHandler(t)
	old := maxRestoreArchiveBytes
	maxRestoreArchiveBytes = 1 << 10
	defer func() { maxRestoreArchiveBytes = old }()

	for _, payloadSize := range []int{int(maxRestoreArchiveBytes) + 1, int(maxRestoreArchiveBytes) + (2 << 20)} {
		var body bytes.Buffer
		mw := multipart.NewWriter(&body)
		part, err := mw.CreateFormFile("file", "chat.antigem")
		if err != nil {
			t.Fatal(err)
		}
		if _, err := part.Write(bytes.Repeat([]byte("x"), payloadSize)); err != nil {
			t.Fatal(err)
		}
		if err := mw.Close(); err != nil {
			t.Fatal(err)
		}

		req := httptest.NewRequest(http.MethodPost, "/api/conversations/restore", &body)
		req.Header.Set("Content-Type", mw.FormDataContentType())
		rec := httptest.NewRecorder()
		h.RestoreConversationHandler(rec, req)

		if rec.Code != http.StatusRequestEntityTooLarge {
			t.Fatalf("payloadSize=%d: got %d, want %d: %s", payloadSize, rec.Code, http.StatusRequestEntityTooLarge, rec.Body)
		}
	}
}
