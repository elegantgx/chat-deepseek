package backup

import (
	"archive/zip"
	"errors"
	"io"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func writeFile(t *testing.T, path, content string) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		t.Fatalf("mkdir %s: %v", path, err)
	}
	if err := os.WriteFile(path, []byte(content), 0o600); err != nil {
		t.Fatalf("write %s: %v", path, err)
	}
}

func readZip(t *testing.T, path string) map[string]string {
	t.Helper()
	reader, err := zip.OpenReader(path)
	if err != nil {
		t.Fatalf("open archive: %v", err)
	}
	defer func() { _ = reader.Close() }()
	files := make(map[string]string)
	for _, file := range reader.File {
		handle, err := file.Open()
		if err != nil {
			t.Fatalf("open %s: %v", file.Name, err)
		}
		data, err := io.ReadAll(handle)
		_ = handle.Close()
		if err != nil {
			t.Fatalf("read %s: %v", file.Name, err)
		}
		files[file.Name] = string(data)
	}
	return files
}

func writeZip(t *testing.T, path string, entries map[string]string) {
	t.Helper()
	file, err := os.Create(path)
	if err != nil {
		t.Fatalf("create zip: %v", err)
	}
	writer := zip.NewWriter(file)
	for name, content := range entries {
		entry, err := writer.Create(name)
		if err != nil {
			t.Fatalf("create zip entry %s: %v", name, err)
		}
		if _, err := entry.Write([]byte(content)); err != nil {
			t.Fatalf("write zip entry %s: %v", name, err)
		}
	}
	if err := writer.Close(); err != nil {
		t.Fatalf("close zip: %v", err)
	}
	if err := file.Close(); err != nil {
		t.Fatalf("close file: %v", err)
	}
}

func newDataDir(t *testing.T) string {
	t.Helper()
	dir := t.TempDir()
	writeFile(t, filepath.Join(dir, "chat.db"), "database")
	writeFile(t, filepath.Join(dir, "config.json"), `{"listen":"127.0.0.1:8090"}`)
	writeFile(t, filepath.Join(dir, "master.key"), "secret")
	writeFile(t, filepath.Join(dir, "files", "user-1", "file-1"), "attachment")
	return dir
}

func TestCreate(t *testing.T) {
	dir := newDataDir(t)
	writeFile(t, filepath.Join(dir, "backups", "old.zip"), "old backup")

	path, err := Create(dir, "", "")
	if err != nil {
		t.Fatalf("Create: %v", err)
	}
	if filepath.Dir(path) != filepath.Join(dir, "backups") {
		t.Fatalf("backup path = %s", path)
	}
	files := readZip(t, path)
	if files["chat.db"] != "database" || files["master.key"] != "secret" || files["files/user-1/file-1"] != "attachment" {
		t.Fatalf("archive files = %v", files)
	}
	if _, ok := files["backups/old.zip"]; ok {
		t.Fatal("backup directory should be excluded")
	}

	// 输出文件落在数据目录里时不能把自己打包进去。
	output := filepath.Join(dir, "snapshot.zip")
	if _, err := Create(dir, "", output); err != nil {
		t.Fatalf("Create explicit output: %v", err)
	}
	if _, ok := readZip(t, output)["snapshot.zip"]; ok {
		t.Fatal("backup archive contains itself")
	}
}

func TestCreateRejectsBadTargets(t *testing.T) {
	dir := newDataDir(t)
	if _, err := Create(t.TempDir(), "", ""); err == nil {
		t.Fatal("Create without chat.db should fail")
	}
	if _, err := Create(dir, dir, ""); err == nil {
		t.Fatal("Create should reject the data directory as backup directory")
	}
	if _, err := Create(dir, "", filepath.Join(dir, "chat.db")); err == nil {
		t.Fatal("Create should reject overwriting a data file")
	}
}

func TestCreateRefusesRunningDatabase(t *testing.T) {
	for _, name := range []string{"chat.db-wal", "chat.db-shm"} {
		t.Run(name, func(t *testing.T) {
			dir := newDataDir(t)
			writeFile(t, filepath.Join(dir, name), "live")
			if _, err := Create(dir, "", ""); !errors.Is(err, ErrDatabaseInUse) {
				t.Fatalf("Create error = %v, want ErrDatabaseInUse", err)
			}
		})
	}
}

func TestList(t *testing.T) {
	dir := t.TempDir()
	writeFile(t, filepath.Join(dir, "chat-deepseek-20260101-010101.zip"), "old")
	writeFile(t, filepath.Join(dir, "chat-deepseek-20261123-120220.zip"), "new")
	writeFile(t, filepath.Join(dir, "notes.txt"), "ignored")

	archives, err := List(dir)
	if err != nil || len(archives) != 2 || archives[0].Name != "chat-deepseek-20261123-120220.zip" {
		t.Fatalf("archives = %+v, %v", archives, err)
	}
	if !archives[0].Time.Equal(time.Date(2026, 11, 23, 12, 2, 20, 0, time.Local)) {
		t.Fatalf("first archive = %+v", archives[0])
	}
	// 目录不存在时返回空列表，方便首次 list。
	if missing, err := List(filepath.Join(t.TempDir(), "missing")); err != nil || len(missing) != 0 {
		t.Fatalf("List missing = %+v, %v", missing, err)
	}
}

func TestRestore(t *testing.T) {
	dir := newDataDir(t)
	writeFile(t, filepath.Join(dir, "backups", "keep.zip"), "keep")
	path, err := Create(dir, "", "")
	if err != nil {
		t.Fatalf("Create: %v", err)
	}

	for _, name := range []string{"chat.db", "config.json", "master.key", "files/user-1/file-1"} {
		writeFile(t, filepath.Join(dir, filepath.FromSlash(name)), "changed")
	}
	writeFile(t, filepath.Join(dir, "files", "extra", "file-2"), "extra")
	if _, err := Restore(dir, "", filepath.Base(path)); err != nil {
		t.Fatalf("Restore: %v", err)
	}
	for name, want := range map[string]string{
		"chat.db":             "database",
		"config.json":         `{"listen":"127.0.0.1:8090"}`,
		"master.key":          "secret",
		"files/user-1/file-1": "attachment",
	} {
		if data, err := os.ReadFile(filepath.Join(dir, filepath.FromSlash(name))); err != nil || string(data) != want {
			t.Fatalf("%s = %q, %v, want %q", name, data, err, want)
		}
	}
	if _, err := os.Stat(filepath.Join(dir, "files", "extra")); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("extra files should be removed: %v", err)
	}
	if _, err := os.Stat(filepath.Join(dir, "backups", "keep.zip")); err != nil {
		t.Fatalf("backups should be preserved: %v", err)
	}
}

func TestRestoreRejectsBadArchives(t *testing.T) {
	t.Run("unsafe path", func(t *testing.T) {
		dir := t.TempDir()
		archive := filepath.Join(dir, "bad.zip")
		writeZip(t, archive, map[string]string{"../escape": "bad", "chat.db": "database"})
		if _, err := Restore(dir, "", archive); err == nil {
			t.Fatal("Restore should reject unsafe paths")
		}
	})
	t.Run("running database", func(t *testing.T) {
		dir := newDataDir(t)
		writeFile(t, filepath.Join(dir, "chat.db-wal"), "live")
		archive := filepath.Join(dir, "backup.zip")
		writeZip(t, archive, map[string]string{"chat.db": "restored"})
		if _, err := Restore(dir, "", archive); !errors.Is(err, ErrDatabaseInUse) {
			t.Fatalf("Restore error = %v, want ErrDatabaseInUse", err)
		}
	})
}
