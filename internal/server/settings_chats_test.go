package server

import (
	"bytes"
	"encoding/json"
	"net/http"
	"strings"
	"testing"
)

// 设置接口：未登录 401、缺 CSRF 403；API Key 只以密文存储，响应永不回明文。
func TestSettingsAPI(t *testing.T) {
	srv, ts, client := newTestServer(t)
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/settings", nil, ""); status != http.StatusUnauthorized {
		t.Fatalf("unauthenticated settings status = %d", status)
	}
	_, csrf := login(t, client, ts.URL)
	status, body := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/settings", nil, "")
	var initial settingsResponse
	if err := json.Unmarshal(body, &initial); status != http.StatusOK || err != nil ||
		string(initial.Preferences) != `{}` || initial.HasAPIKey {
		t.Fatalf("initial settings = %+v (%v)", initial, err)
	}
	if status, _ := requestJSON(t, client, http.MethodPut, ts.URL+"/api/v1/settings", map[string]any{
		"preferences": map[string]any{"locale": "zh-CN"},
	}, ""); status != http.StatusForbidden {
		t.Fatalf("settings without csrf status = %d", status)
	}
	status, body = requestJSON(t, client, http.MethodPut, ts.URL+"/api/v1/settings", map[string]any{
		"preferences": map[string]any{"locale": "zh-CN", "thinking": true},
	}, csrf)
	if status != http.StatusOK || !bytes.Contains(body, []byte(`"locale":"zh-CN"`)) {
		t.Fatalf("updated settings = %d %s", status, body)
	}

	// 存 Key：响应只回 hasApiKey，明文不能出现在任何响应或密文里。
	status, body = requestJSON(t, client, http.MethodPut, ts.URL+"/api/v1/settings/api-key", map[string]string{
		"apiKey": "sk-test-secret",
	}, csrf)
	var keyResponse map[string]bool
	if err := json.Unmarshal(body, &keyResponse); status != http.StatusOK || err != nil ||
		!keyResponse["hasApiKey"] || bytes.Contains(body, []byte("sk-test-secret")) {
		t.Fatalf("set key response = %s", body)
	}
	status, body = requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/settings", nil, "")
	var withKey settingsResponse
	if err := json.Unmarshal(body, &withKey); status != http.StatusOK || err != nil ||
		!withKey.HasAPIKey || strings.Contains(string(body), "sk-test-secret") {
		t.Fatalf("settings after key = %+v (%v)", withKey, err)
	}
	var ciphertext []byte
	if err := srv.db.QueryRow(`SELECT api_key_ciphertext FROM user_settings`).Scan(&ciphertext); err != nil ||
		bytes.Contains(ciphertext, []byte("sk-test-secret")) {
		t.Fatalf("stored ciphertext = %q (%v)", ciphertext, err)
	}
	if status, _ := requestJSON(t, client, http.MethodDelete, ts.URL+"/api/v1/settings/api-key", nil, csrf); status != http.StatusOK {
		t.Fatalf("clear api key status = %d", status)
	}
}

// 会话保存按 version 串行：过期写入返回 409，不能静默覆盖。
func TestChatsVersionConflict(t *testing.T) {
	_, ts, client := newTestServer(t)
	_, csrf := login(t, client, ts.URL)
	session := map[string]any{
		"id": "session-1", "title": "Hello", "createdAt": 1000, "updatedAt": 2000,
		"messages": []any{
			map[string]any{"id": "m1", "role": "user", "content": "hi", "files": []any{}, "createdAt": 1000},
		},
	}
	if status, _ := requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/chats", map[string]any{
		"session": session,
	}, ""); status != http.StatusForbidden {
		t.Fatalf("create without csrf status = %d", status)
	}
	status, body := requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/chats", map[string]any{
		"session": session,
	}, csrf)
	var created chatResponse
	if err := json.Unmarshal(body, &created); status != http.StatusCreated || err != nil || created.Version != 1 {
		t.Fatalf("create = %d %s", status, body)
	}

	// 列表只投影元数据，GET 单条返回原始 session 与 version。
	status, body = requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/chats", nil, "")
	var list chatListResponse
	if err := json.Unmarshal(body, &list); status != http.StatusOK || err != nil ||
		len(list.Chats) != 1 || list.Chats[0].ID != "session-1" {
		t.Fatalf("list = %+v (%v)", list, err)
	}
	status, body = requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/chats/session-1", nil, "")
	var got chatResponse
	if err := json.Unmarshal(body, &got); status != http.StatusOK || err != nil ||
		got.Version != 1 || !bytes.Contains(got.Session, []byte(`"title":"Hello"`)) {
		t.Fatalf("get = %+v (%v)", got, err)
	}

	session["title"] = "Renamed"
	status, body = requestJSON(t, client, http.MethodPut, ts.URL+"/api/v1/chats/session-1", map[string]any{
		"session": session, "version": 1,
	}, csrf)
	var updated chatResponse
	if err := json.Unmarshal(body, &updated); status != http.StatusOK || err != nil || updated.Version != 2 {
		t.Fatalf("update = %d %s", status, body)
	}
	// 用旧 version 再写：409。
	if status, _ := requestJSON(t, client, http.MethodPut, ts.URL+"/api/v1/chats/session-1", map[string]any{
		"session": session, "version": 1,
	}, csrf); status != http.StatusConflict {
		t.Fatalf("stale update status = %d", status)
	}

	if status, _ := requestJSON(t, client, http.MethodDelete, ts.URL+"/api/v1/chats/session-1", nil, csrf); status != http.StatusNoContent {
		t.Fatalf("delete status = %d", status)
	}
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/chats/session-1", nil, ""); status != http.StatusNotFound {
		t.Fatalf("get deleted status = %d", status)
	}
}
