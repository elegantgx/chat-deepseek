package settings

import (
	"bytes"
	"context"
	"database/sql"
	"errors"
	"strings"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/account"
	"github.com/elegantgx/chat-deepseek/internal/database"
	"github.com/elegantgx/chat-deepseek/internal/secret"
)

func newTestStore(t *testing.T) (*Store, *sql.DB, string) {
	t.Helper()
	dir := t.TempDir()
	db, err := database.Open(dir)
	if err != nil {
		t.Fatalf("open database: %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	key, err := secret.LoadOrCreate(dir)
	if err != nil {
		t.Fatalf("load key: %v", err)
	}
	user, err := account.NewStore(db).Create(context.Background(), "alice", "hash", []account.Group{account.GroupUser})
	if err != nil {
		t.Fatalf("create user: %v", err)
	}
	return NewStore(db, key), db, user.ID
}

func TestPreferencesRoundTrip(t *testing.T) {
	store, _, userID := newTestStore(t)
	ctx := context.Background()
	initial, err := store.Get(ctx, userID)
	if err != nil || string(initial.Preferences) != `{}` || initial.HasAPIKey {
		t.Fatalf("initial = %+v, %v", initial, err)
	}
	saved, err := store.SavePreferences(ctx, userID, []byte(`{"locale":"zh-CN","thinking":true}`))
	if err != nil {
		t.Fatalf("save: %v", err)
	}
	if string(saved.Preferences) != `{"locale":"zh-CN","thinking":true}` {
		t.Fatalf("preferences = %s", saved.Preferences)
	}
}

func TestAPIKeyIsEncryptedAndPreservesPreferences(t *testing.T) {
	store, db, userID := newTestStore(t)
	ctx := context.Background()
	if _, err := store.SavePreferences(ctx, userID, []byte(`{"themePreference":"dark"}`)); err != nil {
		t.Fatalf("save preferences: %v", err)
	}
	if hasKey, err := store.SetAPIKey(ctx, userID, "sk-test-secret"); err != nil || !hasKey {
		t.Fatalf("set api key = %v, %v", hasKey, err)
	}
	if apiKey, err := store.APIKey(ctx, userID); err != nil || apiKey != "sk-test-secret" {
		t.Fatalf("api key = %q, %v", apiKey, err)
	}
	var ciphertext, nonce []byte
	if err := db.QueryRowContext(
		ctx, `SELECT api_key_ciphertext, api_key_nonce FROM user_settings WHERE user_id = ?`, userID,
	).Scan(&ciphertext, &nonce); err != nil {
		t.Fatalf("read ciphertext: %v", err)
	}
	if len(ciphertext) == 0 || len(nonce) == 0 || bytes.Contains(ciphertext, []byte("sk-test-secret")) {
		t.Fatal("api key is not encrypted at rest")
	}
	// 保存 Key 不能抹掉偏好。
	if current, err := store.Get(ctx, userID); err != nil || string(current.Preferences) != `{"themePreference":"dark"}` || !current.HasAPIKey {
		t.Fatalf("settings after key = %+v, %v", current, err)
	}
	if hasKey, err := store.SetAPIKey(ctx, userID, ""); err != nil || hasKey {
		t.Fatalf("clear api key = %v, %v", hasKey, err)
	}
	if _, err := store.APIKey(ctx, userID); !errors.Is(err, ErrNoAPIKey) {
		t.Fatalf("api key after clear error = %v", err)
	}
}

func TestInvalidPreferencesAndAPIKey(t *testing.T) {
	store, _, userID := newTestStore(t)
	ctx := context.Background()
	for _, raw := range []string{
		`[]`,
		`{"apiKey":"sk-leak"}`,
		`{"blob":"` + strings.Repeat("a", MaxPreferencesSize) + `"}`,
	} {
		if _, err := store.SavePreferences(ctx, userID, []byte(raw)); !errors.Is(err, ErrInvalidPreferences) {
			t.Fatalf("SavePreferences(%.20s) error = %v", raw, err)
		}
	}
	if _, err := store.SetAPIKey(ctx, userID, strings.Repeat("k", MaxAPIKeyLength+1)); !errors.Is(err, ErrInvalidAPIKey) {
		t.Fatalf("oversized api key error = %v", err)
	}
}
