package ipc

import (
	"encoding/json"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/account"
	"github.com/elegantgx/chat-deepseek/internal/service"
)

func jsonFields(t *testing.T, value any) map[string]json.RawMessage {
	t.Helper()
	data, err := json.Marshal(value)
	if err != nil {
		t.Fatalf("序列化: %v", err)
	}
	fields := map[string]json.RawMessage{}
	if err := json.Unmarshal(data, &fields); err != nil {
		t.Fatalf("解析字段: %v", err)
	}
	return fields
}

func requireFields(t *testing.T, label string, value any, want ...string) map[string]json.RawMessage {
	t.Helper()
	fields := jsonFields(t, value)
	for _, key := range want {
		if _, ok := fields[key]; !ok {
			t.Fatalf("%s 缺少字段 %q: %v", label, key, fields)
		}
	}
	return fields
}

// 桌面端渲染层按这些 JSON 字段名读取，字段增删即契约变更。
func TestMethodJSONFieldNames(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	identity := loginAs(t, server, "admin", testAccountPassword)
	if fields := requireFields(t, "auth.login", identity,
		"authenticated", "initialized", "username", "groups", "expiresAt"); len(fields) != 5 {
		t.Fatalf("auth.login 字段数 = %d: %v", len(fields), fields)
	}
	value, rpcErr := server.authWhoami()
	if rpcErr != nil {
		t.Fatalf("auth.whoami: %+v", rpcErr)
	}
	requireFields(t, "auth.whoami", value, "authenticated", "initialized", "username", "groups", "expiresAt")

	value, rpcErr = server.accountList(nil)
	if rpcErr != nil {
		t.Fatalf("account.list: %+v", rpcErr)
	}
	var entries []map[string]json.RawMessage
	if err := json.Unmarshal(jsonFields(t, value)["accounts"], &entries); err != nil || len(entries) != 1 {
		t.Fatalf("accounts = %v (%v)", entries, err)
	}
	requireFields(t, "account 条目", entries[0], "id", "username", "groups", "disabled", "createdAt", "self")

	value, rpcErr = server.configSet(jsonParams(t, map[string]string{"listen": "127.0.0.1:8092"}))
	if rpcErr != nil {
		t.Fatalf("config.set: %+v", rpcErr)
	}
	requireFields(t, "config.set", value, "dataDir", "listen", "publicUrl", "apiOrigin", "backupDir", "version")

	seedActiveOwner(t, dir)
	useFakeService(server, &fakeServiceController{
		installResult: service.InstallResult{UnitPath: "/tmp/chat-deepseek.service"},
	})
	value, rpcErr = server.serviceInstall(nil)
	if rpcErr != nil {
		t.Fatalf("service.install: %+v", rpcErr)
	}
	if fields := requireFields(t, "service.install", value, "ok", "unitPath", "enabled", "warnings"); len(fields) != 4 {
		t.Fatalf("service.install 字段数 = %d: %v", len(fields), fields)
	}
	value, rpcErr = server.authLogout(nil)
	if rpcErr != nil {
		t.Fatalf("auth.logout: %+v", rpcErr)
	}
	if fields := jsonFields(t, value); len(fields) != 1 {
		t.Fatalf("auth.logout = %v", fields)
	}
}
