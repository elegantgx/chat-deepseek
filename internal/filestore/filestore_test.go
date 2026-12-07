package filestore

import (
	"context"
	"errors"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/account"
	"github.com/elegantgx/chat-deepseek/internal/database"
)

func newTestStore(t *testing.T) (*Store, string, string) {
	t.Helper()
	dir := t.TempDir()
	db, err := database.Open(dir)
	if err != nil {
		t.Fatalf("open database: %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	accounts := account.NewStore(db)
	first, err := accounts.Create(context.Background(), "alice", "hash", []account.Group{account.GroupUser})
	if err != nil {
		t.Fatalf("create alice: %v", err)
	}
	second, err := accounts.Create(context.Background(), "bob", "hash", []account.Group{account.GroupUser})
	if err != nil {
		t.Fatalf("create bob: %v", err)
	}
	store, err := NewStore(db, dir)
	if err != nil {
		t.Fatalf("new store: %v", err)
	}
	return store, first.ID, second.ID
}

func TestCreateOpenSetServerIDDelete(t *testing.T) {
	store, userID, otherID := newTestStore(t)
	ctx := context.Background()
	file, err := store.Create(ctx, userID, "", "../报告.txt", "text/plain", "user_data", false, 5, strings.NewReader("hello"))
	if err != nil || file.Name != "报告.txt" || file.Size != 5 {
		t.Fatalf("create = %+v, %v", file, err)
	}
	metadata, handle, err := store.Open(ctx, userID, file.ID)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	data, err := io.ReadAll(handle)
	_ = handle.Close()
	if err != nil || string(data) != "hello" || metadata.ID != file.ID {
		t.Fatalf("data = %q, metadata = %+v, %v", data, metadata, err)
	}
	// 附件严格按用户隔离。
	if _, _, err := store.Open(ctx, otherID, file.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("other user open error = %v", err)
	}
	if err := store.SetServerID(ctx, userID, file.ID, "file-remote"); err != nil {
		t.Fatalf("set server id: %v", err)
	}
	if got, err := store.Get(ctx, userID, file.ID); err != nil || got.ServerID != "file-remote" {
		t.Fatalf("server id = %+v, %v", got, err)
	}
	if err := store.Delete(ctx, userID, file.ID); err != nil {
		t.Fatalf("delete: %v", err)
	}
	if _, err := store.Get(ctx, userID, file.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("get deleted error = %v", err)
	}
	if _, err := os.Stat(filepath.Join(store.root, userID)); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("empty user directory still exists: %v", err)
	}
}

func TestCreateValidation(t *testing.T) {
	store, userID, _ := newTestStore(t)
	ctx := context.Background()
	for _, tc := range []struct {
		user, name, purpose string
		size                int64
		src                 string
		want                error
	}{
		{userID, "empty.txt", "user_data", 0, "", ErrInvalidFile},
		{userID, "x.txt", "bad", 1, "x", ErrInvalidFile},
		{userID, "big.txt", "user_data", MaxUserDataSize + 1, "x", ErrTooLarge},
		{"../alice", "x.txt", "", 1, "x", ErrInvalidFile},
	} {
		_, err := store.Create(ctx, tc.user, "", tc.name, "text/plain", tc.purpose, false, tc.size, strings.NewReader(tc.src))
		if !errors.Is(err, tc.want) {
			t.Fatalf("Create(%+v) error = %v, want %v", tc, err, tc.want)
		}
	}
}

func TestExplicitIDIsIdempotentAndScoped(t *testing.T) {
	store, userID, otherID := newTestStore(t)
	ctx := context.Background()
	if _, err := store.Create(ctx, userID, "same-id", "a.txt", "text/plain", "user_data", false, 3, strings.NewReader("one")); err != nil {
		t.Fatalf("first create: %v", err)
	}
	if _, err := store.Create(ctx, userID, "same-id", "b.txt", "text/plain", "user_data", false, 3, strings.NewReader("two")); err != nil {
		t.Fatalf("replace: %v", err)
	}
	metadata, handle, err := store.Open(ctx, userID, "same-id")
	if err != nil {
		t.Fatalf("open replaced: %v", err)
	}
	data, _ := io.ReadAll(handle)
	_ = handle.Close()
	if metadata.Name != "b.txt" || string(data) != "two" {
		t.Fatalf("replaced = %+v, data = %q", metadata, data)
	}
	// 别的用户不能覆盖已有 ID。
	if _, err := store.Create(ctx, otherID, "same-id", "c.txt", "text/plain", "user_data", false, 3, strings.NewReader("bad")); !errors.Is(err, ErrAlreadyExists) {
		t.Fatalf("other user error = %v", err)
	}
}
