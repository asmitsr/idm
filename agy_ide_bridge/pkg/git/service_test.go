package git

import (
	"os"
	"path/filepath"
	"testing"

	"gemini-server/pkg/models"
)

func TestValidateGitRef(t *testing.T) {
	valid := []string{"main", "feature/my-branch", "origin/main", "v1.2.3"}
	for _, ref := range valid {
		if err := validateGitRef(ref); err != nil {
			t.Errorf("validateGitRef(%q) unexpected error: %v", ref, err)
		}
	}

	invalid := []string{"", "   ", "-f", "--force", "--detach", "a..b", "foo bar", "/leading", "trailing/", "bad\nref"}
	for _, ref := range invalid {
		if err := validateGitRef(ref); err == nil {
			t.Errorf("validateGitRef(%q) expected error, got nil", ref)
		}
	}
}

func TestValidateCommitHash(t *testing.T) {
	valid := []string{"HEAD", "HEAD~1", "4b825dc642cb6eb9a060e54bf8d69288fbee4904", "abc1234"}
	for _, h := range valid {
		if err := validateCommitHash(h); err != nil {
			t.Errorf("validateCommitHash(%q) unexpected error: %v", h, err)
		}
	}

	invalid := []string{"", "  ", "--output=/tmp/pwn", "-s", "HEAD:secret", "abc..def", "abc def", "bad\x00hash"}
	for _, h := range invalid {
		if err := validateCommitHash(h); err == nil {
			t.Errorf("validateCommitHash(%q) expected error, got nil", h)
		}
	}
}

func TestResolveSafeRepoPath(t *testing.T) {
	outer := t.TempDir()
	repo := filepath.Join(outer, "repo")
	if err := os.MkdirAll(filepath.Join(repo, "sub"), 0755); err != nil {
		t.Fatal(err)
	}
	inFile := filepath.Join(repo, "sub", "ok.txt")
	if err := os.WriteFile(inFile, []byte("ok"), 0644); err != nil {
		t.Fatal(err)
	}
	secretFile := filepath.Join(outer, "secret.txt")
	if err := os.WriteFile(secretFile, []byte("secret"), 0644); err != nil {
		t.Fatal(err)
	}
	linkFile := filepath.Join(repo, "escape.txt")
	_ = os.Symlink(secretFile, linkFile)

	if rel, full, err := resolveSafeRepoPath(repo, "sub/ok.txt"); err != nil || rel != "sub/ok.txt" || full != inFile {
		t.Fatalf("resolveSafeRepoPath(sub/ok.txt) = (%q, %q, %v)", rel, full, err)
	}
	if rel, _, err := resolveSafeRepoPath(repo, inFile); err != nil || rel != "sub/ok.txt" {
		t.Fatalf("resolveSafeRepoPath(abs in-repo) = (%q, %v)", rel, err)
	}
	// Non-existent in-repo file (e.g. deleted file in historical commit) should be allowed.
	if rel, _, err := resolveSafeRepoPath(repo, "deleted.txt"); err != nil || rel != "deleted.txt" {
		t.Fatalf("resolveSafeRepoPath(deleted.txt) = (%q, %v)", rel, err)
	}

	for _, bad := range []string{"", ".", "..", "../secret.txt", "sub/../../secret.txt", secretFile, "escape.txt"} {
		if _, _, err := resolveSafeRepoPath(repo, bad); err == nil {
			t.Errorf("resolveSafeRepoPath(%q) expected error, got nil", bad)
		}
	}
}

func TestGitSecurityGuards(t *testing.T) {
	outer := t.TempDir()
	repo := filepath.Join(outer, "repo")
	if err := os.MkdirAll(repo, 0755); err != nil {
		t.Fatal(err)
	}
	secretFile := filepath.Join(outer, "secret.txt")
	if err := os.WriteFile(secretFile, []byte("TOP_SECRET"), 0644); err != nil {
		t.Fatal(err)
	}

	if res, err := GetDiff(repo, "../secret.txt", false); err == nil || res.Diff != "" {
		t.Fatalf("GetDiff traversal should fail with empty diff, got diff=%q err=%v", res.Diff, err)
	}
	if _, err := GetCommitDetails(repo, "--output="+filepath.Join(outer, "pwn")); err == nil {
		t.Fatalf("GetCommitDetails should reject option-like hash")
	}
	if _, err := GetCommitFileDiff(repo, "--output="+filepath.Join(outer, "pwn"), "a.txt"); err == nil {
		t.Fatalf("GetCommitFileDiff should reject option-like hash")
	}
	if _, err := GetCommitFileContent(repo, "--output="+filepath.Join(outer, "pwn"), "a.txt"); err == nil {
		t.Fatalf("GetCommitFileContent should reject option-like hash")
	}
	if err := CheckoutBranch(repo, "--force", false); err == nil {
		t.Fatalf("CheckoutBranch should reject option-like branch")
	}
	if err := SetConfig(repo, models.GitSetConfigReq{RemoteURL: "--push"}); err == nil {
		t.Fatalf("SetConfig should reject option-like RemoteURL")
	}
}
