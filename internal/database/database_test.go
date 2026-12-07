package database

import (
	"database/sql"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func hasColumn(t *testing.T, db *sql.DB, table, column string) bool {
	t.Helper()
	rows, err := db.Query("PRAGMA table_info(" + table + ")")
	if err != nil {
		t.Fatalf("table info %s: %v", table, err)
	}
	defer func() { _ = rows.Close() }()
	for rows.Next() {
		var cid, notNull, pk int
		var name, columnType string
		var defaultValue any
		if err := rows.Scan(&cid, &name, &columnType, &notNull, &defaultValue, &pk); err != nil {
			t.Fatalf("scan column %s: %v", table, err)
		}
		if name == column {
			return true
		}
	}
	return false
}

// TestDSNPaths 覆盖 Windows 盘符和 UNC 路径：file://C:/... 会被 SQLite
// 当成非法 authority，必须序列化成 file:///C:/...。
func TestDSNPaths(t *testing.T) {
	wantPragmas := "busy_timeout(5000),journal_mode(WAL),foreign_keys(1),synchronous(NORMAL)"
	for _, tc := range []struct {
		name string
		path string
		want string
	}{
		{"windows drive", `C:/Users/Alice/My Data/chat.db`, `file:///C:/Users/Alice/My%20Data/chat.db`},
	} {
		t.Run(tc.name, func(t *testing.T) {
			got := dsn(tc.path)
			if !strings.HasPrefix(got, tc.want+"?") {
				t.Fatalf("dsn(%q) = %q, want prefix %q", tc.path, got, tc.want)
			}
			parsed, err := url.Parse(got)
			if err != nil || parsed.Scheme != "file" || parsed.Host != "" {
				t.Fatalf("parse dsn %q = %+v, %v", got, parsed, err)
			}
			if pragmas := strings.Join(parsed.Query()["_pragma"], ","); pragmas != wantPragmas {
				t.Fatalf("pragmas = %v", pragmas)
			}
		})
	}
}

func TestMigrateFromV1(t *testing.T) {
	dataDir := t.TempDir()
	old, err := sql.Open("sqlite", dsn(filepath.Join(dataDir, "chat.db")))
	if err != nil {
		t.Fatalf("open old database: %v", err)
	}
	if _, err := old.Exec(schemaV1 + "; PRAGMA user_version = 1"); err != nil {
		t.Fatalf("create v1 schema: %v", err)
	}
	if err := old.Close(); err != nil {
		t.Fatalf("close old database: %v", err)
	}

	db, err := Open(dataDir)
	if err != nil {
		t.Fatalf("migrate: %v", err)
	}
	defer func() { _ = db.Close() }()
	var version int
	if err := db.QueryRow("PRAGMA user_version").Scan(&version); err != nil || version != schemaVersion {
		t.Fatalf("version = %d, %v, want %d", version, err, schemaVersion)
	}
	for _, want := range []struct{ table, column string }{
		{"users", "avatar"}, {"files", "purpose"},
		{"auth_sessions", "scope"},
	} {
		if !hasColumn(t, db, want.table, want.column) {
			t.Fatalf("%s.%s missing after migration", want.table, want.column)
		}
	}
	var leases int
	if err := db.QueryRow(
		`SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'generation_leases'`,
	).Scan(&leases); err != nil || leases != 0 {
		t.Fatalf("generation_leases = %d, %v", leases, err)
	}
}

func TestInitialized(t *testing.T) {
	dir := t.TempDir()
	if initialized, err := Initialized(dir); err != nil || initialized {
		t.Fatalf("empty directory = %v, %v", initialized, err)
	}

	db, err := Open(dir)
	if err != nil {
		t.Fatalf("Open: %v", err)
	}
	if _, err := db.Exec(
		`INSERT INTO users (id, username, password_hash, created_at, updated_at)
		 VALUES ('u1', 'owner', 'hash', 0, 0)`,
	); err != nil {
		t.Fatalf("insert user: %v", err)
	}
	if initialized, err := Initialized(dir); err != nil || initialized {
		t.Fatalf("without owner = %v, %v", initialized, err)
	}
	if _, err := db.Exec(`INSERT INTO user_groups (user_id, group_name) VALUES ('u1', 'Owner')`); err != nil {
		t.Fatalf("insert owner group: %v", err)
	}
	if err := db.Close(); err != nil {
		t.Fatalf("close database: %v", err)
	}
	// 只读检查不能留下 WAL/SHM，否则备份会误判服务仍在运行。
	if initialized, err := Initialized(dir); err != nil || !initialized {
		t.Fatalf("active owner = %v, %v", initialized, err)
	}
	for _, name := range []string{"chat.db-wal", "chat.db-shm"} {
		if _, err := os.Stat(filepath.Join(dir, name)); !os.IsNotExist(err) {
			t.Fatalf("Initialized created %s", name)
		}
	}
	// 禁用的 Owner 不算活动 Owner。
	db, err = Open(dir)
	if err != nil {
		t.Fatalf("reopen: %v", err)
	}
	if _, err := db.Exec(`UPDATE users SET disabled = 1 WHERE id = 'u1'`); err != nil {
		t.Fatalf("disable owner: %v", err)
	}
	if err := db.Close(); err != nil {
		t.Fatalf("close disabled database: %v", err)
	}
	if initialized, err := Initialized(dir); err != nil || initialized {
		t.Fatalf("disabled owner = %v, %v", initialized, err)
	}
}
