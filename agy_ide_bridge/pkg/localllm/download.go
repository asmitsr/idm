package localllm

import (
	"archive/zip"
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

// The runtime library is copied out of the downloaded .aar straight to disk. A zip member can declare one size and
// produce another, so the copy is capped: 512 MB is far above the real .so and turns a malformed archive into an error
// instead of a full disk.
const maxRuntimeLibBytes = 512 << 20

// job is one download running in the background; the app polls its progress through /status.
type job struct {
	mu      sync.Mutex
	done    int64
	total   int64
	running bool
	err     string
	cancel  context.CancelFunc
}

type jobStatus struct {
	Done    int64  `json:"done"`
	Total   int64  `json:"total"`
	Running bool   `json:"running"`
	Error   string `json:"error,omitempty"`
}

func (j *job) set(done, total int64) {
	j.mu.Lock()
	j.done, j.total = done, total
	j.mu.Unlock()
}

// jobStatus is nil when key never ran (or finished without an error).
func (m *Manager) jobStatus(key string) *jobStatus {
	m.mu.Lock()
	j := m.jobs[key]
	m.mu.Unlock()
	if j == nil {
		return nil
	}
	j.mu.Lock()
	defer j.mu.Unlock()
	return &jobStatus{Done: j.done, Total: j.total, Running: j.running, Error: j.err}
}

// startJob runs fn in the background unless key is already running. A job that ends without an error is forgotten;
// one that failed stays (with its error) until the next start.
func (m *Manager) startJob(key string, fn func(ctx context.Context, j *job) error) {
	m.mu.Lock()
	if j := m.jobs[key]; j != nil {
		j.mu.Lock()
		running := j.running
		j.mu.Unlock()
		if running {
			m.mu.Unlock()
			return
		}
	}
	ctx, cancel := context.WithCancel(context.Background())
	j := &job{running: true, cancel: cancel}
	m.jobs[key] = j
	m.mu.Unlock()
	go func() {
		defer cancel()
		err := fn(ctx, j)
		j.mu.Lock()
		j.running = false
		if err != nil {
			j.err = err.Error()
		}
		j.mu.Unlock()
		if err == nil {
			m.mu.Lock()
			if m.jobs[key] == j {
				delete(m.jobs, key)
			}
			m.mu.Unlock()
		}
	}()
}

func (m *Manager) cancelJob(key string) {
	m.mu.Lock()
	j := m.jobs[key]
	delete(m.jobs, key)
	m.mu.Unlock()
	if j != nil && j.cancel != nil {
		j.cancel()
	}
}

// download fetches rawURL into dest, resuming dest.part when the server allows ranges. A Hugging Face token is only
// sent to huggingface.co (Go drops it on the redirect to the CDN).
func (m *Manager) download(ctx context.Context, j *job, rawURL, dest, hfToken string) error {
	if err := os.MkdirAll(filepath.Dir(dest), 0700); err != nil {
		return err
	}
	part := dest + ".part"
	have := int64(0)
	if fi, err := os.Stat(part); err == nil {
		have = fi.Size()
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return err
	}
	if u, err := url.Parse(rawURL); err == nil && hfToken != "" && (u.Hostname() == "huggingface.co" || strings.HasSuffix(u.Hostname(), ".huggingface.co")) {
		req.Header.Set("Authorization", "Bearer "+hfToken)
	}
	if have > 0 {
		req.Header.Set("Range", fmt.Sprintf("bytes=%d-", have))
	}
	client := &http.Client{Timeout: 0, Transport: &http.Transport{
		Proxy:                 http.ProxyFromEnvironment,
		ResponseHeaderTimeout: 60 * time.Second,
		TLSHandshakeTimeout:   30 * time.Second,
	}}
	resp, err := client.Do(req)
	if err != nil {
		if ctx.Err() != nil {
			return errCanceled
		}
		return err
	}
	defer resp.Body.Close()
	flags := os.O_CREATE | os.O_WRONLY
	switch {
	case resp.StatusCode == http.StatusPartialContent && have > 0:
		flags |= os.O_APPEND
	case resp.StatusCode == http.StatusRequestedRangeNotSatisfiable && have > 0:
		// the part is already whole
		return os.Rename(part, dest)
	case resp.StatusCode == http.StatusOK:
		have = 0
		flags |= os.O_TRUNC
	default:
		msg, _ := io.ReadAll(io.LimitReader(resp.Body, 300))
		return fmt.Errorf("HTTP %d from %s %s", resp.StatusCode, req.URL.Host, strings.TrimSpace(string(msg)))
	}
	total := int64(-1)
	if resp.ContentLength > 0 {
		total = have + resp.ContentLength
	}
	f, err := os.OpenFile(part, flags, 0600)
	if err != nil {
		return err
	}
	j.set(have, total)
	buf := make([]byte, 256<<10)
	done := have
	for {
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			if _, werr := f.Write(buf[:n]); werr != nil {
				f.Close()
				return werr
			}
			done += int64(n)
			j.set(done, total)
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			f.Close()
			if ctx.Err() != nil {
				return errCanceled
			}
			return fmt.Errorf("download interrupted (start it again to resume): %w", rerr)
		}
	}
	if err := f.Close(); err != nil {
		return err
	}
	if total > 0 && done != total {
		return fmt.Errorf("download incomplete: %d of %d bytes (start it again to resume)", done, total)
	}
	return os.Rename(part, dest)
}

// installRuntime downloads LiteRT-LM's Android AAR from Google's Maven and keeps only this ABI's native library.
func (m *Manager) installRuntime(ctx context.Context, j *job) error {
	a := abi()
	if a == "" {
		return errors.New("LiteRT-LM has no build for this processor (it needs arm64 or x86_64)")
	}
	dest := m.runtimePath()
	aar := filepath.Join(m.dataDir(), "runtime", "litertlm-android-"+RuntimeVersion+".aar")
	if err := m.download(ctx, j, runtimeAARURL(), aar, ""); err != nil {
		return err
	}
	defer os.Remove(aar)
	zr, err := zip.OpenReader(aar)
	if err != nil {
		os.Remove(aar)
		return fmt.Errorf("the downloaded runtime is not a valid archive: %w", err)
	}
	defer zr.Close()
	want := "jni/" + a + "/" + runtimeLib
	for _, f := range zr.File {
		if f.Name != want {
			continue
		}
		rc, err := f.Open()
		if err != nil {
			return err
		}
		defer rc.Close()
		if err := os.MkdirAll(filepath.Dir(dest), 0700); err != nil {
			return err
		}
		tmp := dest + ".tmp"
		out, err := os.OpenFile(tmp, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0700)
		if err != nil {
			return err
		}
		written, err := io.Copy(out, io.LimitReader(rc, maxRuntimeLibBytes+1))
		if err != nil {
			out.Close()
			os.Remove(tmp)
			return err
		}
		if written > maxRuntimeLibBytes {
			out.Close()
			os.Remove(tmp)
			return fmt.Errorf("%s in the LiteRT-LM archive is larger than %d MB", want, maxRuntimeLibBytes>>20)
		}
		if err := out.Close(); err != nil {
			return err
		}
		return os.Rename(tmp, dest)
	}
	return fmt.Errorf("%s is missing from the LiteRT-LM %s archive", want, RuntimeVersion)
}
