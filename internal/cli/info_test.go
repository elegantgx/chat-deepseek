package cli

import (
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/config"
	"github.com/elegantgx/chat-deepseek/internal/service"
)

func useServiceManager(t *testing.T, manager *service.Manager) {
	t.Helper()
	previous := newServiceManager
	newServiceManager = func() *service.Manager { return manager }
	t.Cleanup(func() { newServiceManager = previous })
}

// parseKeyValues 解析 info / service status 的固定 key=value 输出。
func parseKeyValues(t *testing.T, output string) ([]string, map[string]string) {
	t.Helper()
	lines := strings.Split(strings.TrimRight(output, "\n"), "\n")
	keys := make([]string, 0, len(lines))
	values := make(map[string]string, len(lines))
	for _, line := range lines {
		key, value, ok := strings.Cut(line, "=")
		if !ok {
			t.Fatalf("line %q is not key=value", line)
		}
		keys = append(keys, key)
		values[key] = value
	}
	return keys, values
}

func TestCLIInfoUninitialized(t *testing.T) {
	c := newTestCLI(t)
	useServiceManager(t, &service.Manager{Supported: false, UnitName: service.UnitName})

	keys, values := parseKeyValues(t, c.must("", "info", "--data-dir", c.dataDir))
	wantKeys := []string{
		"version", "os", "arch", "binary", "data_dir", "initialized",
		"listen", "public_url", "api_origin", "backup_dir",
		"service_supported", "service_scope", "service_installed", "service_active",
		"service_enabled", "service_unit", "service_linger",
	}
	if got := strings.Join(keys, ","); got != strings.Join(wantKeys, ",") {
		t.Fatalf("info keys = %v, want %v", keys, wantKeys)
	}
	if values["initialized"] != "false" || values["listen"] != config.Default().Listen ||
		values["api_origin"] != config.Default().APIOrigin || values["public_url"] != "" {
		t.Fatalf("info values = %v", values)
	}
	if want := filepath.Join(c.dataDir, "backups"); values["backup_dir"] != want {
		t.Fatalf("backup_dir = %q, want %q", values["backup_dir"], want)
	}
	if values["service_supported"] != "false" || values["service_scope"] != "none" ||
		values["service_unit"] != "" {
		t.Fatalf("service fields = %v", values)
	}
	// info 是只读命令，不能创建 DB 或 config.json。
	for _, name := range []string{"chat.db", "chat.db-wal", "chat.db-shm", "config.json"} {
		if _, err := os.Stat(filepath.Join(c.dataDir, name)); !errors.Is(err, os.ErrNotExist) {
			t.Fatalf("info created %s", name)
		}
	}
}

func TestCLITextContracts(t *testing.T) {
	c := newTestCLI(t)
	c.setup("owner", testOwnerPassword)
	c.login("owner", testOwnerPassword)

	whoami := c.must("", "whoami", "--data-dir", c.dataDir)
	fields := strings.Split(strings.TrimRight(whoami, "\n"), "\t")
	if len(fields) != 3 || fields[0] != "owner" || !strings.Contains(fields[1], "Owner") {
		t.Fatalf("whoami output = %q", whoami)
	}

	users := c.must("", "user", "list", "--data-dir", c.dataDir)
	lines := strings.Split(strings.TrimRight(users, "\n"), "\n")
	if len(lines) < 2 {
		t.Fatalf("user list output = %q", users)
	}
	if header := strings.Join(strings.Fields(lines[0]), " "); header != "USERNAME GROUPS DISABLED ID" {
		t.Fatalf("user list header = %v", strings.Fields(lines[0]))
	}
	if row := strings.Fields(lines[1]); len(row) != 4 || (row[2] != "true" && row[2] != "false") {
		t.Fatalf("user list row = %q", lines[1])
	}

	backups := c.must("", "backup", "list", "--data-dir", c.dataDir)
	if !strings.HasPrefix(backups, "NAME\tSIZE\tTIME\n") {
		t.Fatalf("backup list header = %q", backups)
	}

	version := strings.TrimSpace(c.must("", "version"))
	if !strings.HasPrefix(version, "chat-deepseek ") || !strings.Contains(version, "/") {
		t.Fatalf("version output = %q", version)
	}

	// 用法错误统一退出 2。
	c.expectStatus(exitUsage, "", "user", "--data-dir", c.dataDir)
	c.expectStatus(exitUsage, "", "config", "--data-dir", c.dataDir)
}
