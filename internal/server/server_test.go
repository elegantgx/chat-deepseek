package server

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/account"
	"github.com/elegantgx/chat-deepseek/internal/auth"
	"github.com/elegantgx/chat-deepseek/internal/config"
	"github.com/elegantgx/chat-deepseek/internal/database"
	"github.com/elegantgx/chat-deepseek/internal/filestore"
	"github.com/elegantgx/chat-deepseek/internal/secret"
)

func newTestServer(t *testing.T) (*Server, *httptest.Server, *http.Client) {
	t.Helper()
	return newTestServerAt(t, t.TempDir())
}

func newTestServerAt(t *testing.T, dir string) (*Server, *httptest.Server, *http.Client) {
	t.Helper()
	db, err := database.Open(dir)
	if err != nil {
		t.Fatalf("open database: %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	key, err := secret.LoadOrCreate(dir)
	if err != nil {
		t.Fatalf("load key: %v", err)
	}
	files, err := filestore.NewStore(db, dir)
	if err != nil {
		t.Fatalf("create file store: %v", err)
	}
	hash, err := auth.HashPassword("password123")
	if err != nil {
		t.Fatalf("hash password: %v", err)
	}
	if _, err := account.NewStore(db).Create(
		context.Background(), "owner", hash,
		[]account.Group{account.GroupUser, account.GroupOwner},
	); err != nil {
		t.Fatalf("create owner: %v", err)
	}
	logger := slog.New(slog.NewTextHandler(io.Discard, nil))
	srv := New(config.Default(), db, logger, key, files)
	ts := httptest.NewServer(srv.Handler())
	t.Cleanup(ts.Close)
	jar, err := cookiejar.New(nil)
	if err != nil {
		t.Fatalf("cookie jar: %v", err)
	}
	return srv, ts, &http.Client{Jar: jar}
}

func requestJSON(
	t *testing.T,
	client *http.Client,
	method string,
	url string,
	body any,
	csrf string,
) (int, []byte) {
	t.Helper()
	var reader io.Reader
	if body != nil {
		data, err := json.Marshal(body)
		if err != nil {
			t.Fatalf("marshal body: %v", err)
		}
		reader = bytes.NewReader(data)
	}
	request, err := http.NewRequest(method, url, reader)
	if err != nil {
		t.Fatalf("new request: %v", err)
	}
	if body != nil {
		request.Header.Set("Content-Type", "application/json")
	}
	if csrf != "" {
		request.Header.Set("X-CSRF-Token", csrf)
	}
	response, err := client.Do(request)
	if err != nil {
		t.Fatalf("do request: %v", err)
	}
	defer func() { _ = response.Body.Close() }()
	data, err := io.ReadAll(response.Body)
	if err != nil {
		t.Fatalf("read response: %v", err)
	}
	return response.StatusCode, data
}

func login(t *testing.T, client *http.Client, baseURL string) (userJSON, string) {
	t.Helper()
	status, body := requestJSON(t, client, http.MethodPost, baseURL+"/api/v1/auth/login", map[string]string{
		"username": "owner", "password": "password123",
	}, "")
	if status != http.StatusOK {
		t.Fatalf("login status = %d, body = %s", status, body)
	}
	var response sessionResponse
	if err := json.Unmarshal(body, &response); err != nil || response.CSRF == "" {
		t.Fatalf("decode login = %+v / %v", response, err)
	}
	return response.User, response.CSRF
}

// /api/v1 的鉴权与 CSRF：未登录 401，写操作缺 CSRF 403，登出后 Cookie 失效。
func TestAuthLoginAndCSRF(t *testing.T) {
	_, ts, client := newTestServer(t)
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/healthz", nil, ""); status != http.StatusOK {
		t.Fatalf("health status = %d", status)
	}
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/auth/me", nil, ""); status != http.StatusUnauthorized {
		t.Fatalf("unauthenticated me status = %d", status)
	}
	if status, _ := requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/auth/login", map[string]string{
		"username": "owner", "password": "wrong-password",
	}, ""); status != http.StatusUnauthorized {
		t.Fatalf("wrong login status = %d", status)
	}
	user, csrf := login(t, client, ts.URL)
	if user.Username != "owner" || len(user.Groups) != 2 {
		t.Fatalf("login user = %+v", user)
	}

	status, body := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/auth/me", nil, "")
	var me meResponse
	if err := json.Unmarshal(body, &me); status != http.StatusOK || err != nil {
		t.Fatalf("me status = %d, body = %s", status, body)
	}
	if me.User.Username != "owner" || me.CSRF != csrf || me.HasAPIKey {
		t.Fatalf("me = %+v", me)
	}
	// 写操作缺 CSRF：403。
	if status, _ := requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/auth/logout", nil, ""); status != http.StatusForbidden {
		t.Fatalf("logout without csrf status = %d", status)
	}
	if status, _ := requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/auth/logout", nil, csrf); status != http.StatusNoContent {
		t.Fatalf("logout status = %d", status)
	}
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/auth/me", nil, ""); status != http.StatusUnauthorized {
		t.Fatalf("me after logout status = %d", status)
	}
}
