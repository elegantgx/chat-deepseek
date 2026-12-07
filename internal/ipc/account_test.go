package ipc

import (
	"context"
	"encoding/json"
	"strings"
	"testing"
	"time"

	"github.com/elegantgx/chat-deepseek/internal/account"
)

func accountEntries(t *testing.T, server *Server) map[string]accountEntry {
	t.Helper()
	value, rpcErr := server.accountList(nil)
	if rpcErr != nil {
		t.Fatalf("account.list: %+v", rpcErr)
	}
	entries := make(map[string]accountEntry)
	for _, entry := range value.(accountListResult).Accounts {
		entries[entry.Username] = entry
	}
	return entries
}

func TestAccountListAndSelf(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	seedAccount(t, dir, "owner", []account.Group{account.GroupOwner})
	seedDisabledAccount(t, dir, "zoe")
	loginAs(t, server, "admin", testAccountPassword)

	value, rpcErr := server.accountList(nil)
	if rpcErr != nil {
		t.Fatalf("account.list: %+v", rpcErr)
	}
	result := value.(accountListResult)
	if len(result.Accounts) != 3 {
		t.Fatalf("accounts = %+v", result.Accounts)
	}
	for i, entry := range result.Accounts {
		if i > 0 && result.Accounts[i-1].Username > entry.Username {
			t.Fatalf("账户未按用户名排序: %+v", result.Accounts)
		}
		if _, err := time.Parse(time.RFC3339, entry.CreatedAt); err != nil || entry.ID == "" {
			t.Fatalf("%s 字段不对: %+v", entry.Username, entry)
		}
		if entry.Self != (entry.Username == "admin") {
			t.Fatalf("%s self = %v", entry.Username, entry.Self)
		}
	}
	entries := accountEntries(t, server)
	if got := strings.Join(entries["admin"].Groups, ","); got != "User,Admin" {
		t.Fatalf("admin groups = %q", got)
	}
	if !entries["zoe"].Disabled {
		t.Fatal("zoe 应为 disabled")
	}
	data, err := json.Marshal(result)
	if err != nil {
		t.Fatalf("序列化: %v", err)
	}
	for _, forbidden := range []string{"password", "hash", "token", "secret"} {
		if strings.Contains(strings.ToLower(string(data)), forbidden) {
			t.Fatalf("account.list 不应包含 %q: %s", forbidden, data)
		}
	}
}

func TestAccountAddGroupsAndConflict(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "owner", []account.Group{account.GroupOwner})
	loginAs(t, server, "owner", testAccountPassword)

	// 省略 groups 默认 User；组名大小写不敏感并输出规范名、去重。
	for username, params := range map[string]map[string]any{
		"alice": {"username": "alice", "password": "alice-password"},
		"bob":   {"username": "bob", "password": "bob-password", "groups": []string{"admin", "Admin"}},
	} {
		if value, rpcErr := server.accountAdd(jsonParams(t, params)); rpcErr != nil ||
			!value.(okResult).OK {
			t.Fatalf("account.add %s = %+v / %+v", username, value, rpcErr)
		}
	}
	entries := accountEntries(t, server)
	if got := strings.Join(entries["alice"].Groups, ","); got != "User" {
		t.Fatalf("alice groups = %q", got)
	}
	if got := strings.Join(entries["bob"].Groups, ","); got != "User,Admin" {
		t.Fatalf("bob groups = %q", got)
	}
	if _, rpcErr := server.accountAdd(jsonParams(t, map[string]any{
		"username": "BOB", "password": "bob-password",
	})); rpcErr == nil || rpcErr.Code != codeConflict {
		t.Fatalf("重复用户名 = %+v，期望 conflict", rpcErr)
	}
	for name, tc := range map[string]struct {
		params  map[string]any
		message string
	}{
		"bad-username":   {map[string]any{"username": "bad name", "password": "password123"}, "用户名需为"},
		"short-password": {map[string]any{"username": "carol", "password": "short"}, "密码至少 8 位"},
		"unknown-group":  {map[string]any{"username": "carol", "password": "password123", "groups": []string{"Super"}}, "未知组"},
		"missing-fields": {map[string]any{"password": "password123"}, "缺少参数 username"},
	} {
		_, rpcErr := server.accountAdd(jsonParams(t, tc.params))
		if rpcErr == nil || rpcErr.Code != codeBadRequest ||
			!strings.Contains(rpcErr.Message, tc.message) ||
			strings.Contains(rpcErr.Message, "password123") {
			t.Fatalf("%s error = %+v，期望 bad_request 含 %q", name, rpcErr, tc.message)
		}
	}
}

func TestAccountGroupsRequireOwner(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	loginAs(t, server, "admin", testAccountPassword)

	_, rpcErr := server.accountAdd(jsonParams(t, map[string]any{
		"username": "alice", "password": "alice-password", "groups": []string{"User"},
	}))
	if rpcErr == nil || rpcErr.Code != codePermissionDenied ||
		rpcErr.Message != "只有 Owner 可以指定组；Admin 只能创建普通 User" {
		t.Fatalf("指定 groups = %+v，期望 permission_denied", rpcErr)
	}
	if _, ok := accountEntries(t, server)["alice"]; ok {
		t.Fatal("权限不足时不应创建账户")
	}
	// 不传 groups（或传空数组）时 Admin 可以创建普通 User。
	for username, groups := range map[string][]string{"alice": {}, "bob": nil} {
		params := map[string]any{"username": username, "password": username + "-password"}
		if groups != nil {
			params["groups"] = groups
		}
		if value, rpcErr := server.accountAdd(jsonParams(t, params)); rpcErr != nil ||
			!value.(okResult).OK {
			t.Fatalf("account.add %s groups=%v = %+v / %+v", username, groups, value, rpcErr)
		}
	}
}

func TestAccountPasswordResetAndRevocation(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "owner", []account.Group{account.GroupOwner})
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	loginAs(t, server, "owner", testAccountPassword)
	if _, rpcErr := server.accountAdd(jsonParams(t, map[string]any{
		"username": "alice", "password": "alice-password",
	})); rpcErr != nil {
		t.Fatalf("account.add: %+v", rpcErr)
	}
	const newPassword = "alice-new-password"
	if value, rpcErr := server.accountPassword(jsonParams(t, map[string]any{
		"username": "alice", "password": newPassword,
	})); rpcErr != nil || !value.(okResult).OK {
		t.Fatalf("account.password = %+v / %+v", value, rpcErr)
	}
	db, err := openExistingDatabase(dir)
	if err != nil {
		t.Fatalf("打开数据库: %v", err)
	}
	accounts := account.NewStore(db)
	alice, err := accounts.GetByUsername(context.Background(), "alice")
	if err != nil {
		_ = db.Close()
		t.Fatalf("读取 alice: %v", err)
	}
	valid, verifyErr := accounts.VerifyPassword(context.Background(), alice.ID, newPassword)
	_ = db.Close()
	if verifyErr != nil || !valid {
		t.Fatalf("改密后新密码校验失败: %v / %v", valid, verifyErr)
	}

	if _, rpcErr := server.accountPassword(jsonParams(t, map[string]any{
		"username": "nobody", "password": newPassword,
	})); rpcErr == nil || rpcErr.Code != codeNotFound {
		t.Fatalf("不存在账户 = %+v，期望 not_found", rpcErr)
	}
	if _, rpcErr := server.accountPassword(jsonParams(t, map[string]any{
		"username": "alice", "password": "short",
	})); rpcErr == nil || rpcErr.Code != codeBadRequest {
		t.Fatalf("过短密码 = %+v，期望 bad_request", rpcErr)
	}

	// Admin 不能重置同级或更高权限账户，包括自己；Owner 改自己的密码会吊销全部会话。
	if _, rpcErr := server.authLogout(nil); rpcErr != nil {
		t.Fatalf("logout: %+v", rpcErr)
	}
	loginAs(t, server, "admin", testAccountPassword)
	for username, message := range map[string]string{
		"owner": "只有 Owner 可以操作 owner 账户",
		"admin": "只有 Owner 可以操作 admin 账户",
	} {
		if _, rpcErr := server.accountPassword(jsonParams(t, map[string]any{
			"username": username, "password": newPassword,
		})); rpcErr == nil || rpcErr.Code != codePermissionDenied || rpcErr.Message != message {
			t.Fatalf("Admin 重置 %s = %+v", username, rpcErr)
		}
	}
	if _, rpcErr := server.authLogout(nil); rpcErr != nil {
		t.Fatalf("logout: %+v", rpcErr)
	}
	loginAs(t, server, "owner", testAccountPassword)
	if value, rpcErr := server.accountPassword(jsonParams(t, map[string]any{
		"username": "owner", "password": "owner-new-password",
	})); rpcErr != nil || !value.(okResult).OK {
		t.Fatalf("Owner 重置自己 = %+v / %+v", value, rpcErr)
	}
	if who, rpcErr := server.authWhoami(); rpcErr != nil || who.(authIdentity).Authenticated {
		t.Fatalf("改密后 whoami = %+v / %+v", who, rpcErr)
	}
	if _, err := server.readOwnSession(); err == nil {
		t.Fatal("改密吊销会话后应删除本地会话文件")
	}
}

func TestAccountDeletePermissions(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "owner", []account.Group{account.GroupOwner})
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	loginAs(t, server, "owner", testAccountPassword)
	if _, rpcErr := server.accountAdd(jsonParams(t, map[string]any{
		"username": "alice", "password": "alice-password",
	})); rpcErr != nil {
		t.Fatalf("account.add: %+v", rpcErr)
	}
	if value, rpcErr := server.accountDelete(jsonParams(t, map[string]any{"username": "alice"})); rpcErr != nil ||
		!value.(okResult).OK {
		t.Fatalf("account.delete = %+v / %+v", value, rpcErr)
	}
	if _, rpcErr := server.accountDelete(jsonParams(t, map[string]any{"username": "alice"})); rpcErr == nil ||
		rpcErr.Code != codeNotFound {
		t.Fatalf("删除不存在账户 = %+v，期望 not_found", rpcErr)
	}
	if _, rpcErr := server.accountDelete(jsonParams(t, map[string]any{"username": "owner"})); rpcErr == nil ||
		rpcErr.Code != codePermissionDenied || rpcErr.Message != "不能删除自己" {
		t.Fatalf("Owner 删除自己 = %+v", rpcErr)
	}
	// Owner 可以删除 Admin；Admin 不能删除 Owner 或同级账户。
	if _, rpcErr := server.accountDelete(jsonParams(t, map[string]any{"username": "admin"})); rpcErr != nil {
		t.Fatalf("Owner 删除 Admin: %+v", rpcErr)
	}
	seedAccount(t, dir, "admin2", []account.Group{account.GroupAdmin})
	if _, rpcErr := server.authLogout(nil); rpcErr != nil {
		t.Fatalf("logout: %+v", rpcErr)
	}
	loginAs(t, server, "admin2", testAccountPassword)
	for username, message := range map[string]string{
		"owner":  "只有 Owner 可以操作 owner 账户",
		"admin2": "只有 Owner 可以操作 admin2 账户",
	} {
		if _, rpcErr := server.accountDelete(jsonParams(t, map[string]any{"username": username})); rpcErr == nil ||
			rpcErr.Code != codePermissionDenied || rpcErr.Message != message {
			t.Fatalf("Admin 删除 %s = %+v", username, rpcErr)
		}
	}
}
