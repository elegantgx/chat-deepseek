package auth

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/elegantgx/chat-deepseek/internal/database"
)

func newSessionTestStore(t *testing.T) *SessionStore {
	t.Helper()
	db, err := database.Open(t.TempDir())
	if err != nil {
		t.Fatalf("open database: %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	if _, err := db.Exec(
		`INSERT INTO users (id, username, password_hash, created_at, updated_at)
		 VALUES ('u1', 'u1', 'x', 0, 0)`,
	); err != nil {
		t.Fatalf("insert user: %v", err)
	}
	return NewSessionStore(db)
}

func createSession(t *testing.T, store *SessionStore, scope SessionScope, now time.Time, ttl time.Duration) (*Session, string) {
	t.Helper()
	_, hash, csrf, err := NewSessionSecrets()
	if err != nil {
		t.Fatalf("new secrets: %v", err)
	}
	session, err := store.Create(context.Background(), SessionParams{
		UserID: "u1", TokenHash: hash, CSRF: csrf, Scope: scope, TTL: ttl,
	}, now)
	if err != nil {
		t.Fatalf("create %s session: %v", scope, err)
	}
	return session, hash
}

func TestSessionScopeAndTTL(t *testing.T) {
	store := newSessionTestStore(t)
	ctx := context.Background()
	now := time.Date(2026, 11, 25, 12, 0, 0, 0, time.Local)
	session, hash := createSession(t, store, ScopeCLI, now, 15*time.Minute)
	if session.ExpiresAt != now.Add(15*time.Minute).UnixMilli() {
		t.Fatalf("expires_at = %d", session.ExpiresAt)
	}
	found, err := store.GetByTokenHash(ctx, ScopeCLI, hash)
	if err != nil || found.ID != session.ID {
		t.Fatalf("get cli session = %+v, %v", found, err)
	}
	// 同一 token 不能被浏览器会话冒用。
	if _, err := store.GetByTokenHash(ctx, ScopeWeb, hash); !errors.Is(err, ErrSessionNotFound) {
		t.Fatalf("web lookup of cli token = %v", err)
	}
	if _, err := store.Create(ctx, SessionParams{UserID: "u1", TokenHash: "h2", Scope: "bogus", TTL: time.Minute}, now); err == nil {
		t.Fatal("unknown scope accepted")
	}
}

func TestSessionExpiryAndRevocation(t *testing.T) {
	store := newSessionTestStore(t)
	ctx := context.Background()
	now := time.Now()
	_, shortHash := createSession(t, store, ScopeWeb, now, time.Minute)
	_, longHash := createSession(t, store, ScopeWeb, now, 10*time.Minute)
	_, cliHash := createSession(t, store, ScopeCLI, now, time.Hour)

	// 只清理已过期会话，未过期的保留。
	if count, err := store.DeleteExpired(ctx, now.Add(5*time.Minute)); err != nil || count != 1 {
		t.Fatalf("delete expired = %d, %v", count, err)
	}
	if _, err := store.GetByTokenHash(ctx, ScopeWeb, shortHash); !errors.Is(err, ErrSessionNotFound) {
		t.Fatalf("expired session survived: %v", err)
	}

	// 禁用账户/改密会连带吊销两种 scope 的会话。
	if err := store.DeleteByUser(ctx, "u1"); err != nil {
		t.Fatalf("delete by user: %v", err)
	}
	for _, item := range []struct {
		scope SessionScope
		hash  string
	}{{ScopeWeb, longHash}, {ScopeCLI, cliHash}} {
		if _, err := store.GetByTokenHash(ctx, item.scope, item.hash); !errors.Is(err, ErrSessionNotFound) {
			t.Fatalf("%s session survived: %v", item.scope, err)
		}
	}
}
