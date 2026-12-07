package account

import (
	"context"
	"errors"
	"strings"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/database"
)

func newTestStore(t *testing.T) *Store {
	t.Helper()
	db, err := database.Open(t.TempDir())
	if err != nil {
		t.Fatalf("open database: %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	return NewStore(db)
}

func TestCreateAndLookup(t *testing.T) {
	store := newTestStore(t)
	ctx := context.Background()
	owner, err := store.Create(ctx, "owner", "hash", []Group{GroupOwner, GroupAdmin, GroupOwner})
	if err != nil {
		t.Fatalf("create owner: %v", err)
	}
	// 基础 User 组自动加入，重复组去重，顺序按权限从低到高。
	if len(owner.Groups) != 3 || owner.Groups[0] != GroupUser || owner.Groups[2] != GroupOwner {
		t.Fatalf("groups = %v", owner.Groups)
	}
	if found, err := store.GetByUsername(ctx, " OWNER "); err != nil || found.ID != owner.ID {
		t.Fatalf("case-insensitive lookup = %+v, %v", found, err)
	}
	if _, err := store.Create(ctx, "Owner", "hash", nil); !errors.Is(err, ErrUsernameTaken) {
		t.Fatalf("duplicate username error = %v", err)
	}
}

func TestOwnerGuard(t *testing.T) {
	store := newTestStore(t)
	ctx := context.Background()
	owner, err := store.Create(ctx, "owner", "hash", []Group{GroupOwner})
	if err != nil {
		t.Fatalf("create owner: %v", err)
	}
	if err := store.RemoveGroup(ctx, owner.ID, GroupOwner); !errors.Is(err, ErrLastOwner) {
		t.Fatalf("remove last owner error = %v", err)
	}
	if err := store.SetDisabled(ctx, owner.ID, true); !errors.Is(err, ErrLastOwner) {
		t.Fatalf("disable last owner error = %v", err)
	}
	if err := store.Delete(ctx, owner.ID); !errors.Is(err, ErrLastOwner) {
		t.Fatalf("delete last owner error = %v", err)
	}
	if _, err := store.Create(ctx, "second", "hash", []Group{GroupAdmin, GroupOwner}); err != nil {
		t.Fatalf("create second owner: %v", err)
	}
}

func TestBaseGroupAndValidation(t *testing.T) {
	store := newTestStore(t)
	ctx := context.Background()
	user, err := store.Create(ctx, "alice", "hash", nil)
	if err != nil {
		t.Fatalf("create user: %v", err)
	}
	if err := store.RemoveGroup(ctx, user.ID, GroupUser); !errors.Is(err, ErrBaseGroup) {
		t.Fatalf("remove base group error = %v", err)
	}
	if err := store.AddGroup(ctx, user.ID, GroupAdmin); err != nil {
		t.Fatalf("add admin: %v", err)
	}
	if updated, err := store.GetByID(ctx, user.ID); err != nil || len(updated.Groups) != 2 || updated.Groups[1] != GroupAdmin {
		t.Fatalf("updated groups = %+v, %v", updated, err)
	}
	for _, tc := range []struct {
		username string
		ok       bool
	}{{"a", true}, {"a b", false}, {strings.Repeat("a", 65), false}} {
		if err := ValidateUsername(tc.username); (err == nil) != tc.ok {
			t.Fatalf("ValidateUsername(%q) = %v", tc.username, err)
		}
	}
}
