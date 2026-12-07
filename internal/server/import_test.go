package server

import (
	"encoding/json"
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"testing"
)

func importSession(id string, fileIDs ...string) map[string]any {
	session, _ := chatWithFiles(id, fileIDs...)["session"].(map[string]any)
	return session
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
