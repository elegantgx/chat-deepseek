package server

import (
	"encoding/json"
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/filestore"
)

func chatWithFiles(id string, fileIDs ...string) map[string]any {
	files := make([]any, 0, len(fileIDs))
	for _, fileID := range fileIDs {
		files = append(files, map[string]any{"id": fileID, "name": "note.txt", "isImage": false})
	}
	return map[string]any{
		"session": map[string]any{
			"id":        id,
			"title":     id,
			"createdAt": 1,
			"updatedAt": 1,
			"messages": []any{
				map[string]any{"id": "message-1", "role": "user", "content": "hello", "files": files},
			},
		},
	}
}

func uploadTestFile(t *testing.T, client *http.Client, baseURL, csrf, name string) filestore.File {
	t.Helper()
	status, body := uploadMultipart(
		t, client, baseURL+"/api/v1/files", csrf, name, "text/plain", "user_data", false, []byte("hello"),
	)
	if status != http.StatusCreated {
		t.Fatalf("upload %s status = %d, body = %s", name, status, body)
	}
	var file filestore.File
	if err := json.Unmarshal(body, &file); err != nil {
		t.Fatalf("decode uploaded %s: %v", name, err)
	}
	return file
}

// attachmentState 同时检查文件行、磁盘原件与下载接口的一致状态。
func attachmentState(t *testing.T, client *http.Client, srv *Server, baseURL, dir, userID, fileID string) (exists bool) {
	t.Helper()
	response, err := client.Get(baseURL + "/api/v1/files/" + fileID)
	if err != nil {
		t.Fatalf("get attachment %s: %v", fileID, err)
	}
	_ = response.Body.Close()
	var rows int
	if err := srv.db.QueryRow(`SELECT COUNT(*) FROM files WHERE id = ?`, fileID).Scan(&rows); err != nil {
		t.Fatalf("count attachment %s: %v", fileID, err)
	}
	_, statErr := os.Stat(filepath.Join(dir, "files", userID, fileID))
	exists = response.StatusCode == http.StatusOK
	if exists != (rows == 1) || exists != (statErr == nil) {
		t.Fatalf("attachment %s 状态不一致: status=%d rows=%d stat=%v",
			fileID, response.StatusCode, rows, statErr)
	}
	if !exists && !errors.Is(statErr, os.ErrNotExist) {
		t.Fatalf("attachment %s 磁盘状态错误: %v", fileID, statErr)
	}
	return exists
}

// 删除会话只清理不再被其它会话引用的附件。
func TestDeleteChatDeletesUnreferencedAttachments(t *testing.T) {
	dir := t.TempDir()
	srv, ts, client := newTestServerAt(t, dir)
	user, csrf := login(t, client, ts.URL)
	only := uploadTestFile(t, client, ts.URL, csrf, "only.txt")
	shared := uploadTestFile(t, client, ts.URL, csrf, "shared.txt")

	for id, files := range map[string][]string{"session-a": {only.ID, shared.ID}, "session-b": {shared.ID}} {
		status, body := requestJSON(t, client, http.MethodPost, ts.URL+"/api/v1/chats", chatWithFiles(id, files...), csrf)
		if status != http.StatusCreated {
			t.Fatalf("create %s status = %d, body = %s", id, status, body)
		}
	}
	if status, body := requestJSON(t, client, http.MethodDelete, ts.URL+"/api/v1/chats/session-a", nil, csrf); status != http.StatusNoContent {
		t.Fatalf("delete session-a status = %d, body = %s", status, body)
	}
	if attachmentState(t, client, srv, ts.URL, dir, user.ID, only.ID) {
		t.Fatal("only 附件应随 session-a 删除")
	}
	if !attachmentState(t, client, srv, ts.URL, dir, user.ID, shared.ID) {
		t.Fatal("shared 仍被 session-b 引用，不能删")
	}
	if status, _ := requestJSON(t, client, http.MethodDelete, ts.URL+"/api/v1/chats/session-b", nil, csrf); status != http.StatusNoContent {
		t.Fatalf("delete session-b status = %d", status)
	}
	if attachmentState(t, client, srv, ts.URL, dir, user.ID, shared.ID) {
		t.Fatal("session-b 删除后 shared 也应清理")
	}
}
