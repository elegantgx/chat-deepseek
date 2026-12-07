//go:build linux

package service

import (
	"context"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

type fakeRunner struct {
	calls   [][]string
	active  string
	enabled string
	linger  string
}

func (f *fakeRunner) run(_ context.Context, name string, args ...string) ([]byte, error) {
	f.calls = append(f.calls, append([]string{name}, args...))
	switch name {
	case "systemctl":
		for _, arg := range args {
			switch arg {
			case "is-active":
				return []byte(f.active), nil
			case "is-enabled":
				return []byte(f.enabled), nil
			}
		}
	case "loginctl":
		return []byte(f.linger), nil
	}
	return nil, nil
}

func (f *fakeRunner) has(parts ...string) bool {
	for _, call := range f.calls {
		if len(call) < len(parts) {
			continue
		}
		matched := true
		for i, part := range parts {
			if call[i] != part {
				matched = false
				break
			}
		}
		if matched {
			return true
		}
	}
	return false
}

func testManager(t *testing.T, runner *fakeRunner) *Manager {
	t.Helper()
	root := t.TempDir()
	return &Manager{
		Supported:    true,
		UnitName:     UnitName,
		UnitDir:      func(scope Scope) (string, error) { return filepath.Join(root, string(scope)), nil },
		Run:          runner.run,
		CurrentUser:  func() (string, error) { return "alice", nil },
		PrimaryGroup: func(string) (string, error) { return "users", nil },
		Euid:         func() int { return 1000 },
		CanWrite:     func(string, string) (bool, error) { return true, nil },
	}
}

func TestInstallWritesUserUnitWithoutStarting(t *testing.T) {
	runner := &fakeRunner{linger: "Linger=no"}
	manager := testManager(t, runner)
	dataDir := t.TempDir()
	binary := filepath.Join(t.TempDir(), "chat-deepseek")
	opts := InstallOptions{Scope: ScopeUser, DataDir: dataDir, Binary: binary}

	result, err := manager.Install(t.Context(), opts)
	if err != nil {
		t.Fatalf("Install: %v", err)
	}
	content, err := os.ReadFile(result.UnitPath)
	if err != nil {
		t.Fatalf("read unit: %v", err)
	}
	if !strings.Contains(string(content), "ExecStart="+binary+" serve --data-dir "+dataDir+" --no-browser") {
		t.Fatalf("unit missing ExecStart:\n%s", content)
	}
	if !runner.has("systemctl", "--user", "daemon-reload") || runner.has("systemctl", "--user", "start", UnitName) {
		t.Fatalf("install calls = %v", runner.calls)
	}
	found := false
	for _, warning := range result.Warnings {
		if strings.Contains(warning, "loginctl enable-linger alice") {
			found = true
		}
	}
	if !found {
		t.Fatalf("missing linger warning: %v", result.Warnings)
	}

	// 已存在且没有 Force 时拒绝，Force 后覆盖；--enable 只 enable 不启动。
	if _, err := manager.Install(t.Context(), opts); err == nil {
		t.Fatal("Install existing unit without force succeeded")
	}
	opts.Enable = true
	opts.Force = true
	if _, err := manager.Install(t.Context(), opts); err != nil {
		t.Fatalf("Install force: %v", err)
	}
	if !runner.has("systemctl", "--user", "enable", UnitName) || runner.has("systemctl", "--user", "start", UnitName) {
		t.Fatalf("enable/start calls = %v", runner.calls)
	}
}

func TestInstallSystemUnit(t *testing.T) {
	runner := &fakeRunner{}
	manager := testManager(t, runner)
	opts := InstallOptions{Scope: ScopeSystem, DataDir: t.TempDir(), Binary: filepath.Join(t.TempDir(), "chat-deepseek"), RunAs: "alice"}
	// 非 root、缺 --run-as、--run-as root 都拒绝。
	if _, err := manager.Install(t.Context(), opts); err == nil {
		t.Fatal("non-root system install succeeded")
	}
	manager.Euid = func() int { return 0 }
	missing := opts
	missing.RunAs = ""
	if _, err := manager.Install(t.Context(), missing); err == nil {
		t.Fatal("missing run-as accepted")
	}
	root := opts
	root.RunAs = "root"
	if _, err := manager.Install(t.Context(), root); err == nil {
		t.Fatal("run-as root accepted")
	}

	if _, err := manager.Install(t.Context(), opts); err != nil {
		t.Fatalf("Install system: %v", err)
	}
	if !runner.has("systemctl", "daemon-reload") || runner.has("systemctl", "--user", "daemon-reload") {
		t.Fatalf("system daemon-reload calls = %v", runner.calls)
	}
}

func TestStatus(t *testing.T) {
	runner := &fakeRunner{active: "active\n", enabled: "enabled\n", linger: "Linger=yes\n"}
	manager := testManager(t, runner)
	unitDir, err := manager.UnitDir(ScopeUser)
	if err != nil {
		t.Fatalf("unit dir: %v", err)
	}
	if err := os.MkdirAll(unitDir, 0o755); err != nil {
		t.Fatalf("create unit dir: %v", err)
	}
	if err := os.WriteFile(filepath.Join(unitDir, UnitName), []byte("[Unit]\n"), 0o644); err != nil {
		t.Fatalf("write unit: %v", err)
	}
	status, err := manager.Status(t.Context(), ScopeUser)
	if err != nil || !status.Supported || !status.Installed || !status.Active || !status.Enabled || !status.Linger {
		t.Fatalf("status = %+v, %v", status, err)
	}
}

func TestUninstallRemovesUnit(t *testing.T) {
	runner := &fakeRunner{}
	manager := testManager(t, runner)
	unitDir, err := manager.UnitDir(ScopeUser)
	if err != nil {
		t.Fatalf("unit dir: %v", err)
	}
	if err := os.MkdirAll(unitDir, 0o755); err != nil {
		t.Fatalf("create unit dir: %v", err)
	}
	unitPath := filepath.Join(unitDir, UnitName)
	if err := os.WriteFile(unitPath, []byte("[Unit]\n"), 0o644); err != nil {
		t.Fatalf("write unit: %v", err)
	}
	if removed, err := manager.Uninstall(t.Context(), ScopeUser); err != nil || !removed {
		t.Fatalf("Uninstall = %v, %v", removed, err)
	}
	if _, err := os.Stat(unitPath); !os.IsNotExist(err) {
		t.Fatalf("unit still exists: %v", err)
	}
	for _, parts := range [][]string{
		{"systemctl", "--user", "stop", UnitName},
		{"systemctl", "--user", "disable", UnitName},
		{"systemctl", "--user", "daemon-reload"},
	} {
		if !runner.has(parts...) {
			t.Fatalf("missing %v, calls = %v", parts, runner.calls)
		}
	}
	// 幂等：未安装时返回 false, nil。
	if removed, err := manager.Uninstall(t.Context(), ScopeUser); err != nil || removed {
		t.Fatalf("second Uninstall = %v, %v", removed, err)
	}
}
