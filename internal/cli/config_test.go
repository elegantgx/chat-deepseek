package cli

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/config"
)

func TestCLIConfigSetAllKeys(t *testing.T) {
	c := newTestCLI(t)
	if err := os.MkdirAll(c.dataDir, 0o700); err != nil {
		t.Fatalf("create data dir: %v", err)
	}
	configPath := filepath.Join(c.dataDir, "config.json")
	if err := os.WriteFile(configPath, []byte(`{"custom_future_field": {"keep": true}}`), 0o600); err != nil {
		t.Fatalf("write config: %v", err)
	}
	backupDir := filepath.Join(t.TempDir(), "backups")

	// 文本输出是契约：前三个键提示重启 serve 生效，backup_dir 提示下次 backup 生效。
	for _, tc := range []struct{ key, value, want string }{
		{"listen", "0.0.0.0:9999", "重启 chat-deepseek serve 后生效"},
		{"public_url", "https://chat.example.com/", "重启 chat-deepseek serve 后生效"},
		{"api_origin", "https://api.example.com", "重启 chat-deepseek serve 后生效"},
		{"backup_dir", backupDir, "下次 backup 生效"},
	} {
		output := c.must("", "config", "set", tc.key, tc.value, "--data-dir", c.dataDir)
		if !strings.Contains(output, tc.want) {
			t.Fatalf("config set %s output = %q", tc.key, output)
		}
	}

	cfg, err := config.Load(c.dataDir)
	if err != nil {
		t.Fatalf("Load: %v", err)
	}
	// public_url 末尾斜杠会被去掉。
	if cfg.Listen != "0.0.0.0:9999" || cfg.PublicURL != "https://chat.example.com" ||
		cfg.APIOrigin != "https://api.example.com" || cfg.BackupDir != backupDir {
		t.Fatalf("config = %+v", cfg)
	}
	data, err := os.ReadFile(configPath)
	if err != nil {
		t.Fatalf("read config: %v", err)
	}
	fields := map[string]json.RawMessage{}
	if err := json.Unmarshal(data, &fields); err != nil {
		t.Fatalf("parse config: %v", err)
	}
	if _, ok := fields["custom_future_field"]; !ok {
		t.Fatal("unknown field was dropped")
	}
	if info, err := os.Stat(configPath); err != nil || info.Mode().Perm() != 0o600 {
		t.Fatalf("config mode = %v (%v), want 600", info, err)
	}

	// 传空串清除可选值。
	if output := c.must("", "config", "set", "public_url", "", "--data-dir", c.dataDir); !strings.Contains(output, "已清除 public_url") {
		t.Fatalf("clear public_url output = %q", output)
	}
	if output := c.must("", "config", "set", "backup_dir", "", "--data-dir", c.dataDir); !strings.Contains(output, "已清除 backup_dir") {
		t.Fatalf("clear backup_dir output = %q", output)
	}
	if cfg, err := config.Load(c.dataDir); err != nil || cfg.PublicURL != "" || cfg.BackupDir != "" {
		t.Fatalf("config after clear = %+v (%v)", cfg, err)
	}
}

func TestCLIConfigSetValidation(t *testing.T) {
	c := newTestCLI(t)
	for _, args := range [][]string{
		{"config", "set", "listen", "", "--data-dir", c.dataDir},
		{"config", "set", "listen", "not-an-address", "--data-dir", c.dataDir},
		{"config", "set", "public_url", "ftp://example.com", "--data-dir", c.dataDir},
		{"config", "set", "api_origin", "", "--data-dir", c.dataDir},
		{"config", "set", "backup_dir", "relative/path", "--data-dir", c.dataDir},
		{"config", "set", "unknown", "x", "--data-dir", c.dataDir},
		{"config", "set", "listen", "--data-dir", c.dataDir},
	} {
		c.expectStatus(exitUsage, "", args...)
	}
}

func TestCLIConfigSetDoesNotOverwriteBrokenFile(t *testing.T) {
	c := newTestCLI(t)
	if err := os.MkdirAll(c.dataDir, 0o700); err != nil {
		t.Fatalf("create data dir: %v", err)
	}
	configPath := filepath.Join(c.dataDir, "config.json")
	if err := os.WriteFile(configPath, []byte("{broken"), 0o600); err != nil {
		t.Fatalf("write config: %v", err)
	}
	err := c.expectStatus(exitRuntime, "", "config", "set", "listen", "127.0.0.1:9999", "--data-dir", c.dataDir)
	if !strings.Contains(err.Error(), "parse config") {
		t.Fatalf("error = %v", err)
	}
	if data, readErr := os.ReadFile(configPath); readErr != nil || string(data) != "{broken" {
		t.Fatalf("broken config was rewritten: %q (%v)", data, readErr)
	}
}

// backup_dir 优先级：--backup-dir > config.json > data/backups，restore 同样按 config.json 找目录。
func TestCLIBackupDirPrecedence(t *testing.T) {
	c := newTestCLI(t)
	c.setup("owner", testOwnerPassword)
	c.login("owner", testOwnerPassword)
	configDir := filepath.Join(t.TempDir(), "configured")
	flagDir := filepath.Join(t.TempDir(), "flagged")
	c.must("", "config", "set", "backup_dir", configDir, "--data-dir", c.dataDir)

	output := c.must("", "backup", "--data-dir", c.dataDir)
	created := strings.TrimPrefix(strings.TrimSpace(output), "备份已写入 ")
	if filepath.Dir(created) != configDir {
		t.Fatalf("default backup path = %q, want dir %q", created, configDir)
	}
	if _, err := os.Stat(created); err != nil {
		t.Fatalf("backup file: %v", err)
	}

	flagged := filepath.Join(flagDir, "custom-flag.zip")
	output = c.must("", "backup", "--backup-dir", flagDir, "--output", flagged, "--data-dir", c.dataDir)
	if got := strings.TrimPrefix(strings.TrimSpace(output), "备份已写入 "); got != flagged {
		t.Fatalf("flag backup path = %q, want %q", got, flagged)
	}
	output = c.must("", "backup", "list", "--data-dir", c.dataDir)
	if !strings.Contains(output, filepath.Base(created)) || strings.Contains(output, filepath.Base(flagged)) {
		t.Fatalf("backup list 应只列 config 目录: %q", output)
	}
	c.must("", "backup", "restore", "--yes", "--data-dir", c.dataDir, filepath.Base(created))
}
