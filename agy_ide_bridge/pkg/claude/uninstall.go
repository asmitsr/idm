package claude

import (
	"fmt"
	"io"
	"os"
	"path/filepath"
	"runtime"
	"strings"

	"gemini-server/pkg/cliutil"
)

const claudeWrapperMarker = "# Claude Code launcher written by IDM"
const claudeWrapperMarkerLegacy = "# Claude Code launcher written by AntiGem"

func (m *Manager) termuxPrefix() string {
	if runtime.GOOS != "android" {
		return ""
	}
	if p := os.Getenv("PREFIX"); p != "" {
		return p
	}
	if m.HomeDir != "" {
		return filepath.Join(filepath.Dir(m.HomeDir), "usr")
	}
	return ""
}

func (m *Manager) claudeCacheDir() string {
	if xdg := strings.TrimSpace(os.Getenv("XDG_CACHE_HOME")); xdg != "" {
		return filepath.Join(xdg, "claude-cli-nodejs")
	}
	return filepath.Join(m.HomeDir, ".cache", "claude-cli-nodejs")
}

func (m *Manager) claudeDataPaths() []string {
	var raw []string
	if m.HomeDir == "" {
		return nil
	}
	raw = append(raw,
		filepath.Join(m.HomeDir, ".claude"),
		filepath.Join(m.HomeDir, ".claude.json"),
		m.claudeCacheDir(),
		m.rewindsDir(),
		m.attachmentsRoot(),
	)
	if entries, err := os.ReadDir(m.HomeDir); err == nil {
		for _, e := range entries {
			if !e.IsDir() && strings.HasPrefix(e.Name(), ".claude.json.tmp.") {
				raw = append(raw, filepath.Join(m.HomeDir, e.Name()))
			}
		}
	}
	return cliutil.DedupExisting(raw)
}

func (m *Manager) hasTermuxNpmClaude(prefix string) bool {
	if prefix == "" {
		return false
	}
	for _, name := range []string{"claude.exe", "claude"} {
		p := filepath.Join(prefix, "lib", "node_modules", "@anthropic-ai", "claude-code", "bin", name)
		if fi, err := os.Stat(p); err == nil && !fi.IsDir() {
			return true
		}
	}
	return false
}

func (m *Manager) uninstallTargets() (info cliutil.UninstallInfo, binPaths []string, dataPaths []string) {
	prefix := m.termuxPrefix()
	nativeDir := filepath.Join(m.HomeDir, ".local", "share", "claude")
	legacyLocalDir := filepath.Join(m.HomeDir, ".claude", "local")
	localBinName := "claude"
	if runtime.GOOS == "windows" {
		localBinName = "claude.exe"
	}
	localBin := filepath.Join(m.HomeDir, ".local", "bin", localBinName)

	dataPaths = m.claudeDataPaths()
	// Exclude ~/.claude/local from data size so legacy binary install is not counted twice.
	var dataBytes int64
	for _, p := range dataPaths {
		if cliutil.SamePath(p, filepath.Join(m.HomeDir, ".claude")) {
			dataBytes += cliutil.PathSizeExcluding(p, legacyLocalDir)
		} else {
			dataBytes += cliutil.PathSize(p)
		}
	}
	// Display paths: keep ~/.claude.json.tmp.* collapsed so the dialog list stays readable.
	var displayData []string
	for _, p := range dataPaths {
		if strings.HasPrefix(filepath.Base(p), ".claude.json.tmp.") {
			continue
		}
		displayData = append(displayData, p)
	}

	info = cliutil.UninstallInfo{
		Success:   true,
		Method:    "files",
		DataBytes: dataBytes,
		DataPaths: cliutil.DisplayPaths(m.HomeDir, prefix, displayData),
	}

	if runtime.GOOS == "android" {
		hasNative := m.hasNativeVersion()
		hasNpm := m.hasTermuxNpmClaude(prefix)
		if !hasNative {
			if hasNpm {
				info.Installed = true
				info.CanUninstall = false
				info.Reason = "Claude Code is installed as a global npm package. Run `npm uninstall -g @anthropic-ai/claude-code` in the terminal to remove it."
				return info, nil, dataPaths
			}
			// Check if user configured a custom non-wrapper binary.
			bin, err := m.ResolveBinary()
			wrapper := filepath.Join(prefix, "bin", "claude")
			if err != nil || cliutil.SamePath(bin, wrapper) || (cliutil.FileContains(bin, claudeWrapperMarker, 16<<10) || cliutil.FileContains(bin, claudeWrapperMarkerLegacy, 16<<10)) {
				info.Installed = false
				info.CanUninstall = false
				info.Reason = "Claude Code is not installed."
				return info, nil, dataPaths
			}
			info.Installed = true
			info.CanUninstall = false
			info.Reason = fmt.Sprintf("Claude Code is installed at %s; remove it manually.", bin)
			return info, nil, dataPaths
		}

		info.Installed = true
		info.CanUninstall = true
		var rawBins []string
		rawBins = append(rawBins, nativeDir)
		if cliutil.Exists(legacyLocalDir) {
			rawBins = append(rawBins, legacyLocalDir)
		}
		wrapper := filepath.Join(prefix, "bin", "claude")
		if (cliutil.FileContains(wrapper, claudeWrapperMarker, 16<<10) || cliutil.FileContains(wrapper, claudeWrapperMarkerLegacy, 16<<10)) {
			rawBins = append(rawBins, wrapper)
		}
		if target, err := os.Readlink(localBin); err == nil {
			if cliutil.SamePath(target, wrapper) || cliutil.IsUnder(target, nativeDir) || cliutil.IsUnder(target, legacyLocalDir) {
				rawBins = append(rawBins, localBin)
			}
		}
		binPaths = cliutil.DedupExisting(rawBins)
		info.BinaryBytes = cliutil.TotalSize(binPaths)
		info.BinaryPaths = cliutil.DisplayPaths(m.HomeDir, prefix, binPaths)
		return info, binPaths, dataPaths
	}

	// Non-Android (Ubuntu chroot, Linux, macOS, Windows).
	bin, err := m.ResolveBinary()
	if err != nil {
		if m.hasNativeVersion() {
			info.Installed = true
			info.CanUninstall = true
			binPaths = cliutil.DedupExisting([]string{nativeDir, legacyLocalDir})
			info.BinaryBytes = cliutil.TotalSize(binPaths)
			info.BinaryPaths = cliutil.DisplayPaths(m.HomeDir, prefix, binPaths)
			return info, binPaths, dataPaths
		}
		info.Installed = false
		info.CanUninstall = false
		info.Reason = "Claude Code is not installed."
		return info, nil, dataPaths
	}

	info.Installed = true
	real, rerr := filepath.EvalSymlinks(bin)
	if rerr != nil {
		real = bin
	}
	managed := cliutil.IsUnder(real, nativeDir) ||
		cliutil.IsUnder(bin, nativeDir) ||
		cliutil.IsUnder(real, legacyLocalDir) ||
		cliutil.IsUnder(bin, legacyLocalDir) ||
		(cliutil.SamePath(bin, localBin) && m.HomeDir != "" && cliutil.IsUnder(real, m.HomeDir))

	if !managed {
		info.CanUninstall = false
		info.Reason = fmt.Sprintf("Claude Code is installed externally at %s; remove it using the tool that installed it.", bin)
		return info, nil, dataPaths
	}

	var rawBins []string
	if cliutil.Exists(nativeDir) {
		rawBins = append(rawBins, nativeDir)
	}
	if cliutil.Exists(legacyLocalDir) {
		rawBins = append(rawBins, legacyLocalDir)
	}
	rawBins = append(rawBins, bin)
	if cliutil.Exists(localBin) {
		if target, err := os.Readlink(localBin); err == nil {
			resolvedTarget := target
			if !filepath.IsAbs(resolvedTarget) {
				resolvedTarget = filepath.Join(filepath.Dir(localBin), target)
			}
			if cliutil.IsUnder(resolvedTarget, nativeDir) || cliutil.IsUnder(resolvedTarget, legacyLocalDir) || cliutil.SamePath(resolvedTarget, real) {
				rawBins = append(rawBins, localBin)
			}
		} else if cliutil.SamePath(bin, localBin) {
			rawBins = append(rawBins, localBin)
		}
	}

	binPaths = cliutil.DedupExisting(rawBins)
	info.CanUninstall = true
	info.BinaryBytes = cliutil.TotalSize(binPaths)
	info.BinaryPaths = cliutil.DisplayPaths(m.HomeDir, prefix, binPaths)
	return info, binPaths, dataPaths
}

func (m *Manager) cancelAllLogins() {
	m.logins.mu.Lock()
	procs := make([]*controlProc, 0, len(m.logins.sessions))
	for id, ls := range m.logins.sessions {
		if ls.State == "pending" {
			ls.State = "cancelled"
		}
		if ls.proc != nil {
			procs = append(procs, ls.proc)
		}
		delete(m.logins.sessions, id)
	}
	m.logins.mu.Unlock()
	for _, p := range procs {
		p.close()
	}
}

func (m *Manager) uninstall(log io.Writer, deleteData bool) error {
	info, binPaths, dataPaths := m.uninstallTargets()
	if !info.Installed {
		return fmt.Errorf("Claude Code is not installed")
	}
	if !info.CanUninstall {
		return fmt.Errorf("%s", info.Reason)
	}
	prefix := m.termuxPrefix()

	fmt.Fprintln(log, "Stopping Claude Code sessions…")
	m.cancelAllLogins()
	m.StopAll()
	m.invalidateCaches()

	var freed int64
	for _, p := range binPaths {
		sz := cliutil.PathSize(p)
		if err := cliutil.SafeRemoveAll(m.HomeDir, prefix, p); err != nil {
			return fmt.Errorf("could not remove %s: %w", cliutil.DisplayPath(m.HomeDir, prefix, p), err)
		}
		freed += sz
		fmt.Fprintf(log, "Removed %s (%s)\n", cliutil.DisplayPath(m.HomeDir, prefix, p), cliutil.FormatBytes(sz))
	}

	if deleteData {
		for _, p := range dataPaths {
			sz := cliutil.PathSize(p)
			if err := cliutil.SafeRemoveAll(m.HomeDir, prefix, p); err != nil {
				return fmt.Errorf("could not remove %s: %w", cliutil.DisplayPath(m.HomeDir, prefix, p), err)
			}
			freed += sz
			if !strings.HasPrefix(filepath.Base(p), ".claude.json.tmp.") {
				fmt.Fprintf(log, "Removed %s (%s)\n", cliutil.DisplayPath(m.HomeDir, prefix, p), cliutil.FormatBytes(sz))
			}
		}
		fmt.Fprintf(log, "Uninstalled Claude Code and deleted its data (~%s freed).\n", cliutil.FormatBytes(freed))
	} else {
		fmt.Fprintf(log, "Uninstalled Claude Code (~%s freed). Your chats, settings, and login in ~/.claude were kept.\n", cliutil.FormatBytes(freed))
	}
	if runtime.GOOS == "android" && m.hasTermuxNpmClaude(prefix) {
		fmt.Fprintln(log, "Note: an older global npm install (@anthropic-ai/claude-code) is still present; run `npm uninstall -g @anthropic-ai/claude-code` to remove it too.")
	}
	m.invalidateCaches()
	return nil
}
