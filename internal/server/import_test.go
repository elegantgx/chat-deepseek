package server

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func importSession(id string, fileIDs ...string) map[string]any {
	session, _ := chatWithFiles(id, fileIDs...)["session"].(map[string]any)
	return session
}

// requestRawJSON 用原始 body 发请求：导入校验要覆盖 map 表达不了的重复键、坏 JSON 和截断体。
func requestRawJSON(t *testing.T, client *http.Client, method, url string, body []byte, csrf string) (int, []byte) {
	t.Helper()
	request, err := http.NewRequest(method, url, bytes.NewReader(body))
	if err != nil {
		t.Fatalf("new request: %v", err)
	}
	request.Header.Set("Content-Type", "application/json")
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

func decodeAPIError(t *testing.T, body []byte) (code, message string) {
	t.Helper()
	var payload apiErrorBody
	if err := json.Unmarshal(body, &payload); err != nil {
		t.Fatalf("decode api error %.200s: %v", body, err)
	}
	return payload.Error.Code, payload.Error.Message
}

func importSessionJSON(t *testing.T, id string) []byte {
	t.Helper()
	raw, err := json.Marshal(importSession(id))
	if err != nil {
		t.Fatalf("marshal import session %s: %v", id, err)
	}
	return raw
}

// 导入是单事务替换：校验失败不动旧数据，成功后旧会话与旧附件一起消失。
func TestImportReplacesChatsAtomically(t *testing.T) {
	dir := t.TempDir()
	_, ts, client := newTestServerAt(t, dir)
	user, csrf := login(t, client, ts.URL)
	oldFile := uploadTestFile(t, client, ts.URL, csrf, "old.txt")
	newFile := uploadTestFile(t, client, ts.URL, csrf, "new.txt")
	if status, body := requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/chats", chatWithFiles("old-session", oldFile.ID), csrf); status != http.StatusCreated {
		t.Fatalf("create old chat status = %d, body = %s", status, body)
	}

	// 重复会话 ID 在事务前失败，旧会话和旧附件不能被动过。
	status, body := requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/import", map[string]any{
		"sessions": []any{importSession("import-a", newFile.ID), importSession("import-a")},
	}, csrf)
	if status != http.StatusBadRequest {
		t.Fatalf("invalid import status = %d, body = %s", status, body)
	}
	if code, _ := decodeAPIError(t, body); code != "invalid_session" {
		t.Fatalf("duplicate import error code = %q, body = %s", code, body)
	}
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/chats/old-session", nil, ""); status != http.StatusOK {
		t.Fatalf("old chat after failed import status = %d", status)
	}
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/files/"+oldFile.ID, nil, ""); status != http.StatusOK {
		t.Fatalf("old file after failed import status = %d", status)
	}

	status, body = requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/import", map[string]any{
		"sessions": []any{importSession("import-a", newFile.ID), importSession("import-b")},
	}, csrf)
	if status != http.StatusNoContent {
		t.Fatalf("import status = %d, body = %s", status, body)
	}
	status, body = requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/chats", nil, "")
	var list chatListResponse
	if err := json.Unmarshal(body, &list); status != http.StatusOK || err != nil || len(list.Chats) != 2 {
		t.Fatalf("chats after import = %s (%v)", body, err)
	}
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/chats/old-session", nil, ""); status != http.StatusNotFound {
		t.Fatalf("old chat after import status = %d", status)
	}
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/files/"+oldFile.ID, nil, ""); status != http.StatusNotFound {
		t.Fatalf("old file after import status = %d", status)
	}
	if _, err := os.Stat(filepath.Join(dir, "files", user.ID, oldFile.ID)); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("old file still on disk: %v", err)
	}
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/files/"+newFile.ID, nil, ""); status != http.StatusOK {
		t.Fatalf("new file after import status = %d", status)
	}
}

// 顶层信封的校验：只接受 {"sessions":[...]}，错误码与文案保持原有约定；
// 每一次失败都不能动旧历史（sessions 之后才发现未知键也一样，靠事务回滚）。
func TestImportRequestValidation(t *testing.T) {
	_, ts, client := newTestServerAt(t, t.TempDir())
	_, csrf := login(t, client, ts.URL)
	if status, body := requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/chats", chatWithFiles("old-session"), csrf); status != http.StatusCreated {
		t.Fatalf("create old chat status = %d, body = %s", status, body)
	}
	valid := string(importSessionJSON(t, "import-ok"))
	cases := []struct {
		name    string
		body    string
		status  int
		code    string
		message string
	}{
		{"空请求体", ``, http.StatusBadRequest, "invalid_request", "请求格式不正确"},
		{"顶层不是对象", `[]`, http.StatusBadRequest, "invalid_request", "请求格式不正确"},
		{"未知顶层字段", `{"unknown":1}`, http.StatusBadRequest, "invalid_request", "请求格式不正确"},
		{"缺少 sessions", `{}`, http.StatusBadRequest, "invalid_session", "缺少会话数据"},
		{"sessions 为空数组", `{"sessions":[]}`, http.StatusBadRequest, "invalid_session", "缺少会话数据"},
		{"sessions 为 null", `{"sessions":null}`, http.StatusBadRequest, "invalid_session", "缺少会话数据"},
		{"sessions 不是数组", `{"sessions":{}}`, http.StatusBadRequest, "invalid_request", "请求格式不正确"},
		{"JSON 截断", `{"sessions":[` + valid + `]`, http.StatusBadRequest, "invalid_request", "请求格式不正确"},
		{"重复 sessions 键", `{"sessions":[` + valid + `],"sessions":[` + valid + `]}`, http.StatusBadRequest, "invalid_request", "请求格式不正确"},
		{"sessions 之后有未知键", `{"sessions":[` + valid + `],"extra":1}`, http.StatusBadRequest, "invalid_request", "请求格式不正确"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			status, body := requestRawJSON(t, client, http.MethodPost, ts.URL+"/api/v1/import", []byte(tc.body), csrf)
			if status != tc.status {
				t.Fatalf("status = %d, want %d, body = %s", status, tc.status, body)
			}
			code, message := decodeAPIError(t, body)
			if code != tc.code || message != tc.message {
				t.Fatalf("error = %s/%q, want %s/%q", code, message, tc.code, tc.message)
			}
			if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/chats/old-session", nil, ""); status != http.StatusOK {
				t.Fatalf("旧会话在失败导入后状态 = %d", status)
			}
		})
	}
}

// 流式导入在第二条会话才失败时，第一条已经 INSERT 过，但事务必须整体回滚。
func TestImportInvalidSecondSessionKeepsHistory(t *testing.T) {
	dir := t.TempDir()
	_, ts, client := newTestServerAt(t, dir)
	_, csrf := login(t, client, ts.URL)
	if status, body := requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/chats", chatWithFiles("old-session"), csrf); status != http.StatusCreated {
		t.Fatalf("create old chat status = %d, body = %s", status, body)
	}

	body := []byte(`{"sessions":[` + string(importSessionJSON(t, "import-first")) + `,{"id":"bad/id"}]}`)
	status, response := requestRawJSON(t, client, http.MethodPost, ts.URL+"/api/v1/import", body, csrf)
	if status != http.StatusBadRequest {
		t.Fatalf("import status = %d, body = %s", status, response)
	}
	if code, message := decodeAPIError(t, response); code != "invalid_session" || message != "会话数据不合法" {
		t.Fatalf("import error = %s/%q", code, message)
	}
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/chats/old-session", nil, ""); status != http.StatusOK {
		t.Fatalf("old chat after failed import status = %d", status)
	}
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/chats/import-first", nil, ""); status != http.StatusNotFound {
		t.Fatalf("partially imported chat leaked, status = %d", status)
	}
}

// 20–40MiB 的合法请求体走流式路径：不攒整包 sessions，也不触发大小上限。
func TestImportLargeBodyStreams(t *testing.T) {
	_, ts, client := newTestServerAt(t, t.TempDir())
	_, csrf := login(t, client, ts.URL)

	const perSession = 8 << 20
	sessions := make([]any, 0, 3)
	for index := 0; index < 3; index++ {
		sessions = append(sessions, map[string]any{
			"id":        fmt.Sprintf("big-%d", index),
			"title":     "big",
			"createdAt": 1,
			"updatedAt": 1,
			"messages": []any{
				map[string]any{"id": "message-1", "role": "user", "content": strings.Repeat("x", perSession)},
			},
		})
	}
	body, err := json.Marshal(map[string]any{"sessions": sessions})
	if err != nil {
		t.Fatalf("marshal large import: %v", err)
	}
	if size := len(body); size < 20<<20 || size > 40<<20 {
		t.Fatalf("测试请求体 %.1fMiB 不在 20–40MiB", float64(size)/(1<<20))
	}
	status, response := requestRawJSON(t, client, http.MethodPost, ts.URL+"/api/v1/import", body, csrf)
	if status != http.StatusNoContent {
		t.Fatalf("large import status = %d, body = %.200s", status, response)
	}
	status, listBody := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/chats", nil, "")
	var list chatListResponse
	if err := json.Unmarshal(listBody, &list); status != http.StatusOK || err != nil || len(list.Chats) != 3 {
		t.Fatalf("chats after large import status = %d, count = %d, err = %v", status, len(list.Chats), err)
	}
}
