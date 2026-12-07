package config

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"testing"
)

func readConfigFields(t *testing.T, dir string) map[string]json.RawMessage {
	t.Helper()
	data, err := os.ReadFile(filepath.Join(dir, "config.json"))
	if err != nil {
		t.Fatalf("read config: %v", err)
	}
	fields := map[string]json.RawMessage{}
	if err := json.Unmarshal(data, &fields); err != nil {
		t.Fatalf("parse config: %v", err)
	}
	return fields
}

func TestSaveLoad(t *testing.T) {
	dir := t.TempDir()
	if defaults, err := Load(dir); err != nil || defaults != Default() {
		t.Fatalf("defaults = %+v, %v", defaults, err)
	}
	want := Default()
	want.Listen = "0.0.0.0:9000"
	want.PublicURL = "https://chat.example.com"
	want.BackupDir = filepath.Join(dir, "backups-custom")
	if err := Save(dir, want); err != nil {
		t.Fatalf("Save: %v", err)
	}
	if got, err := Load(dir); err != nil || got != want {
		t.Fatalf("Load = %+v, %v, want %+v", got, err, want)
	}
}

func TestSetPreservesUnknownFields(t *testing.T) {
	dir := t.TempDir()
	if err := os.WriteFile(
		filepath.Join(dir, "config.json"),
		[]byte(`{"listen":"127.0.0.1:9000","custom_future_field":{"keep":true}}`),
		0o600,
	); err != nil {
		t.Fatalf("write config: %v", err)
	}
	backupDir := filepath.Join(dir, "backups-custom")
	if normalized, err := Set(dir, "backup_dir", backupDir); err != nil || normalized != backupDir {
		t.Fatalf("Set backup_dir = %q, %v", normalized, err)
	}
	if cfg, err := Load(dir); err != nil || cfg.BackupDir != backupDir {
		t.Fatalf("Load = %+v, %v", cfg, err)
	}
	if _, ok := readConfigFields(t, dir)["custom_future_field"]; !ok {
		t.Fatal("unknown field was dropped")
	}
	// 空值表示清除；键从文件里删掉，让 Load 回落到默认值。
	if _, err := Set(dir, "backup_dir", ""); err != nil {
		t.Fatalf("clear backup_dir: %v", err)
	}
	if _, ok := readConfigFields(t, dir)["backup_dir"]; ok {
		t.Fatal("empty backup_dir should be removed from config.json")
	}
}

func TestSetValidation(t *testing.T) {
	dir := t.TempDir()
	for _, tc := range []struct{ key, value string }{
		{"backup_dir", "relative/path"},
	} {
		_, err := Set(dir, tc.key, tc.value)
		var invalid *InvalidError
		if !errors.As(err, &invalid) {
			t.Fatalf("Set(%q, %q) error = %v, want InvalidError", tc.key, tc.value, err)
		}
	}
}

func TestResolveBackupDir(t *testing.T) {
	dir := t.TempDir()
	for _, tc := range []struct {
		configured string
		want       string
	}{
		{"", filepath.Join(dir, "backups")},
		{"relative-backups", filepath.Join(dir, "relative-backups")},
	} {
		got, err := ResolveBackupDir(dir, tc.configured)
		if err != nil || got != tc.want {
			t.Fatalf("ResolveBackupDir(%q) = %q, %v, want %q", tc.configured, got, err, tc.want)
		}
	}
}
