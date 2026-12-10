package chat

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"io"
	"strings"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/account"
	"github.com/elegantgx/chat-deepseek/internal/database"
)

func newTestStore(t *testing.T) (*Store, string, string) {
	t.Helper()
	db, err := database.Open(t.TempDir())
	if err != nil {
		t.Fatalf("open database: %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	return NewStore(db), createUser(t, db, "alice"), createUser(t, db, "bob")
}

func createUser(t *testing.T, db *sql.DB, name string) string {
	t.Helper()
	user, err := account.NewStore(db).Create(context.Background(), name, "hash", []account.Group{account.GroupUser})
	if err != nil {
		t.Fatalf("create %s: %v", name, err)
	}
	return user.ID
}

func sessionJSON(id, title string) []byte {
	data, _ := json.Marshal(map[string]any{
		"id": id, "title": title, "createdAt": 1000, "updatedAt": 2000, "messages": []any{},
	})
	return data
}

func sessionWithFiles(id string, fileIDs ...string) []byte {
	files := make([]any, 0, len(fileIDs))
	for _, fileID := range fileIDs {
		files = append(files, map[string]any{"id": fileID})
	}
	data, _ := json.Marshal(map[string]any{
		"id": id, "title": id,
		"messages": []any{map[string]any{"role": "user", "files": files}},
	})
	return data
}

func TestCreateGetListUpdate(t *testing.T) {
	store, userID, otherID := newTestStore(t)
	ctx := context.Background()

	created, err := store.Create(ctx, userID, sessionJSON("session-1", " Hello "))
	if err != nil || created.Version != 1 {
		t.Fatalf("create = %+v, %v", created, err)
	}
	got, err := store.Get(ctx, userID, "session-1")
	if err != nil || got.Version != 1 || string(got.Session) != string(sessionJSON("session-1", " Hello ")) {
		t.Fatalf("get = %+v, %v", got, err)
	}
	if _, err := store.Get(ctx, otherID, "session-1"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("other user get error = %v", err)
	}

	updated, err := store.Update(ctx, userID, "session-1", sessionJSON("session-1", "Renamed"), 1)
	if err != nil || updated.Version != 2 {
		t.Fatalf("update = %+v, %v", updated, err)
	}
	if _, err := store.Update(ctx, userID, "session-1", sessionJSON("session-1", "x"), 1); !errors.Is(err, ErrConflict) {
		t.Fatalf("stale update error = %v", err)
	}
}

func TestDeleteReturnsFileReferences(t *testing.T) {
	store, userID, _ := newTestStore(t)
	ctx := context.Background()
	if _, err := store.Create(ctx, userID, sessionWithFiles("a", "file-1", "file-2")); err != nil {
		t.Fatalf("create a: %v", err)
	}
	if _, err := store.Create(ctx, userID, sessionWithFiles("b", "file-2", "file-3")); err != nil {
		t.Fatalf("create b: %v", err)
	}
	fileIDs, err := store.Delete(ctx, userID, "a")
	if err != nil || len(fileIDs) != 2 || fileIDs[0] == fileIDs[1] {
		t.Fatalf("deleted file ids = %v, %v", fileIDs, err)
	}
	referenced, err := store.ReferencedFileIDs(ctx, userID)
	if err != nil {
		t.Fatalf("references: %v", err)
	}
	if _, ok := referenced["file-2"]; !ok || len(referenced) != 2 {
		t.Fatalf("references = %v, want only file-2 and file-3", referenced)
	}
}

func TestValidation(t *testing.T) {
	store, userID, _ := newTestStore(t)
	ctx := context.Background()
	for _, raw := range [][]byte{
		[]byte(`{}`),
		[]byte(`{"id":"bad/id"}`),
	} {
		if _, err := store.Create(ctx, userID, raw); !errors.Is(err, ErrInvalidSession) {
			t.Fatalf("Create(%.40s) error = %v", raw, err)
		}
	}
	oversized := []byte(`{"id":"session-1","data":"` + strings.Repeat("a", MaxSessionSize) + `"}`)
	if _, err := store.Create(ctx, userID, oversized); !errors.Is(err, ErrInvalidSession) {
		t.Fatalf("oversized error = %v", err)
	}

	raw := sessionJSON("session-1", "x")
	if _, err := store.Create(ctx, userID, raw); err != nil {
		t.Fatalf("create: %v", err)
	}
	if _, err := store.Create(ctx, userID, raw); !errors.Is(err, ErrConflict) {
		t.Fatalf("duplicate error = %v", err)
	}
	if _, err := store.Update(ctx, userID, "session-1", sessionJSON("other", "x"), 1); !errors.Is(err, ErrInvalidSession) {
		t.Fatalf("id mismatch error = %v", err)
	}
	if _, err := store.Update(ctx, userID, "session-1", raw, 0); !errors.Is(err, ErrInvalidSession) {
		t.Fatalf("invalid version error = %v", err)
	}
}

// ImportStream 是流式导入的底层入口：逐条取会话、逐条写，成功返回条数。
func TestImportStreamReplacesChats(t *testing.T) {
	store, userID, _ := newTestStore(t)
	ctx := context.Background()
	for _, id := range []string{"old-1", "old-2"} {
		if _, err := store.Create(ctx, userID, sessionJSON(id, "old")); err != nil {
			t.Fatalf("create %s: %v", id, err)
		}
	}

	incoming := [][]byte{
		sessionJSON("new-1", "A"),
		sessionJSON("new-2", "B"),
		sessionJSON("new-3", " C "),
	}
	index := 0
	count, err := store.ImportStream(ctx, userID, func() ([]byte, error) {
		if index >= len(incoming) {
			return nil, io.EOF
		}
		raw := incoming[index]
		index++
		return raw, nil
	})
	if err != nil || count != len(incoming) {
		t.Fatalf("ImportStream = %d, %v", count, err)
	}
	list, err := store.List(ctx, userID)
	if err != nil || len(list) != len(incoming) {
		t.Fatalf("list after import = %+v, %v", list, err)
	}
	for _, id := range []string{"old-1", "old-2"} {
		if _, err := store.Get(ctx, userID, id); !errors.Is(err, ErrNotFound) {
			t.Fatalf("old %s after import error = %v", id, err)
		}
	}
	got, err := store.Get(ctx, userID, "new-3")
	if err != nil {
		t.Fatalf("get imported: %v", err)
	}
	title := ""
	for _, summary := range list {
		if summary.ID == "new-3" {
			title = summary.Title
		}
	}
	if title != "C" {
		t.Fatalf("imported title = %q, want trimmed", title)
	}
	if string(got.Session) != string(incoming[2]) {
		t.Fatalf("imported session changed: %s", got.Session)
	}
}

// next 中途出错时整个事务回滚：旧会话原样还在，也不会留下半批新会话。
func TestImportStreamRollsBackOnError(t *testing.T) {
	store, userID, _ := newTestStore(t)
	ctx := context.Background()
	if _, err := store.Create(ctx, userID, sessionJSON("old-1", "old")); err != nil {
		t.Fatalf("create old: %v", err)
	}

	t.Run("校验失败", func(t *testing.T) {
		calls := 0
		incoming := [][]byte{sessionJSON("new-1", "A"), []byte(`{"id":"bad/id"}`)}
		_, err := store.ImportStream(ctx, userID, func() ([]byte, error) {
			calls++
			if calls > len(incoming) {
				return nil, io.EOF
			}
			return incoming[calls-1], nil
		})
		if !errors.Is(err, ErrInvalidSession) {
			t.Fatalf("ImportStream error = %v", err)
		}
		if calls != len(incoming) {
			t.Fatalf("next calls = %d, want %d (出错后不要再取)", calls, len(incoming))
		}
		if _, err := store.Get(ctx, userID, "old-1"); err != nil {
			t.Fatalf("old chat after failed import: %v", err)
		}
		if _, err := store.Get(ctx, userID, "new-1"); !errors.Is(err, ErrNotFound) {
			t.Fatalf("partial import leaked: %v", err)
		}
	})

	t.Run("读取错误", func(t *testing.T) {
		boom := errors.New("reader failed")
		calls := 0
		_, err := store.ImportStream(ctx, userID, func() ([]byte, error) {
			calls++
			if calls == 1 {
				return sessionJSON("new-1", "A"), nil
			}
			return nil, boom
		})
		if !errors.Is(err, boom) {
			t.Fatalf("ImportStream error = %v", err)
		}
		if _, err := store.Get(ctx, userID, "old-1"); err != nil {
			t.Fatalf("old chat after reader error: %v", err)
		}
	})
}

// 逐条拉取而不是先收集：next 的调用次数与顺序必须和写入的会话一一对应。
func TestImportStreamPullsSessionsLazily(t *testing.T) {
	store, userID, _ := newTestStore(t)
	ctx := context.Background()
	incoming := [][]byte{sessionJSON("a", "A"), sessionJSON("b", "B"), sessionJSON("c", "C")}
	calls := 0
	order := make([]string, 0, len(incoming)+1)
	count, err := store.ImportStream(ctx, userID, func() ([]byte, error) {
		calls++
		if calls > len(incoming) {
			order = append(order, "eof")
			return nil, io.EOF
		}
		order = append(order, string(incoming[calls-1]))
		return incoming[calls-1], nil
	})
	if err != nil || count != len(incoming) {
		t.Fatalf("ImportStream = %d, %v", count, err)
	}
	if calls != len(incoming)+1 {
		t.Fatalf("next calls = %d, want %d", calls, len(incoming)+1)
	}
	for i := range incoming {
		if order[i] != string(incoming[i]) {
			t.Fatalf("next order[%d] = %.40s, want %.40s", i, order[i], incoming[i])
		}
	}
	if order[len(incoming)] != "eof" {
		t.Fatalf("last next call = %q, want eof", order[len(incoming)])
	}
}

// Import 是 ImportStream 的包装：整批语义（替换、重复 ID 拒绝）不变。
func TestImportWrapper(t *testing.T) {
	store, userID, _ := newTestStore(t)
	ctx := context.Background()
	if _, err := store.Create(ctx, userID, sessionJSON("old-1", "old")); err != nil {
		t.Fatalf("create old: %v", err)
	}
	if err := store.Import(ctx, userID, [][]byte{
		sessionJSON("new-1", "A"),
		sessionJSON("new-2", "B"),
	}); err != nil {
		t.Fatalf("Import: %v", err)
	}
	if _, err := store.Get(ctx, userID, "old-1"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("old chat after Import error = %v", err)
	}
	if list, err := store.List(ctx, userID); err != nil || len(list) != 2 {
		t.Fatalf("list after Import = %+v, %v", list, err)
	}
	if err := store.Import(ctx, userID, [][]byte{
		sessionJSON("dup", "A"),
		sessionJSON("dup", "B"),
	}); !errors.Is(err, ErrInvalidSession) {
		t.Fatalf("duplicate Import error = %v", err)
	}
	if list, err := store.List(ctx, userID); err != nil || len(list) != 2 {
		t.Fatalf("list after failed Import = %+v, %v", list, err)
	}
}
