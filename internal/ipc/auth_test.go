package ipc

import (
	"bytes"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"

	"github.com/elegantgx/chat-deepseek/internal/account"
	"github.com/elegantgx/chat-deepseek/internal/config"
	"github.com/elegantgx/chat-deepseek/internal/database"
)

func TestAuthWhoamiStates(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	value, rpcErr := server.authWhoami()
	if rpcErr != nil {
		t.Fatalf("whoami: %+v", rpcErr)
	}
	identity := value.(authIdentity)
	if identity.Authenticated || identity.Initialized || identity.Username != "" || len(identity.Groups) != 0 {
		t.Fatalf("未登录时 whoami = %+v", identity)
	}
	data, err := json.Marshal(identity)
	if err != nil {
		t.Fatalf("序列化: %v", err)
	}
	if string(data) != `{"authenticated":false,"initialized":false}` {
		t.Fatalf("whoami JSON 字段契约变了: %s", data)
	}
	seedActiveOwner(t, dir)
	if value, rpcErr := server.authWhoami(); rpcErr != nil ||
		value.(authIdentity).Authenticated || !value.(authIdentity).Initialized {
		t.Fatalf("有 Owner 但未登录时 whoami = %+v / %+v", value, rpcErr)
	}
}

func TestAuthSetupCreatesFirstOwnerAndLogsIn(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	value, rpcErr := server.authSetup(jsonParams(t, map[string]string{
		"username": "owner", "password": testAccountPassword,
	}))
	if rpcErr != nil {
		t.Fatalf("setup: %+v", rpcErr)
	}
	identity := value.(authIdentity)
	if !identity.Authenticated || !identity.Initialized || identity.Username != "owner" ||
		strings.Join(identity.Groups, ",") != "User,Owner" {
		t.Fatalf("setup 返回 %+v", identity)
	}
	if _, err := server.readOwnSession(); err != nil {
		t.Fatalf("setup 后应写入会话文件: %v", err)
	}
	if initialized, err := database.Initialized(dir); err != nil || !initialized {
		t.Fatalf("setup 后应存在活动 Owner：initialized=%v err=%v", initialized, err)
	}
	// 已有活动 Owner 时再 setup 必须拒绝，不能变成「凭接口重置管理员」。
	if _, rpcErr := server.authSetup(jsonParams(t, map[string]string{
		"username": "another", "password": testAccountPassword,
	})); rpcErr == nil || rpcErr.Code != codeConflict {
		t.Fatalf("重复 setup = %+v，期望 conflict", rpcErr)
	}
	// setup 直接登录；退出后能用刚设置的密码登录。
	if _, rpcErr := server.authLogout(nil); rpcErr != nil {
		t.Fatalf("logout: %+v", rpcErr)
	}
	loginAs(t, server, "owner", testAccountPassword)
}

func TestAuthLoginSessionFile(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	before := time.Now()
	identity := loginAs(t, server, "admin", testAccountPassword)
	if strings.Join(identity.Groups, ",") != "User,Admin" {
		t.Fatalf("groups = %v，期望 [User Admin]", identity.Groups)
	}
	expires, err := time.Parse(time.RFC3339, identity.ExpiresAt)
	if err != nil || expires.Before(before.Add(11*time.Hour)) || expires.After(before.Add(13*time.Hour)) {
		t.Fatalf("expiresAt = %q (%v)，期望约 12 小时后", identity.ExpiresAt, err)
	}
	if !strings.Contains(identity.ExpiresAt, "+") && !strings.HasSuffix(identity.ExpiresAt, "Z") {
		t.Fatalf("expiresAt 必须是带时区的 RFC3339: %q", identity.ExpiresAt)
	}

	value, rpcErr := server.authWhoami()
	if rpcErr != nil {
		t.Fatalf("whoami: %+v", rpcErr)
	}
	if again := value.(authIdentity); !again.Authenticated || again.Username != "admin" ||
		identityExpiryUnix(t, again) < expires.Unix() {
		t.Fatalf("whoami = %+v", again)
	}

	session, err := server.readOwnSession()
	if err != nil {
		t.Fatalf("读取会话文件: %v", err)
	}
	if session.Version != 1 || session.Token == "" || session.DataDir != dir || session.Username != "admin" {
		t.Fatalf("会话文件 = %+v", session)
	}
	path := server.sessionPath()
	wantName := fmt.Sprintf("%d-%d.json", os.Getpid(), processStartTime())
	if filepath.Base(path) != wantName {
		t.Fatalf("会话文件名 = %q，期望 %q", filepath.Base(path), wantName)
	}
	if runtime.GOOS != "windows" {
		if info, err := os.Stat(path); err != nil || info.Mode().Perm() != 0o600 {
			t.Fatalf("会话文件权限 = %v (%v)，期望 600", info, err)
		}
	}
}

func identityExpiryUnix(t *testing.T, identity authIdentity) int64 {
	t.Helper()
	parsed, err := time.Parse(time.RFC3339, identity.ExpiresAt)
	if err != nil {
		t.Fatalf("expiresAt = %q: %v", identity.ExpiresAt, err)
	}
	return parsed.Unix()
}

func TestAuthLoginRejectsBadCredentials(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	seedDisabledAccount(t, dir, "blocked")
	seedAccount(t, dir, "plain", nil)

	cases := []struct {
		name    string
		params  string
		code    string
		message string
	}{
		{"unknown", `{"username":"nobody","password":"password123"}`, codeUnauthenticated, "账户不存在"},
		{"wrong-password", `{"username":"admin","password":"wrong-password"}`, codeUnauthenticated, "密码错误"},
		{"disabled", `{"username":"blocked","password":"password123"}`, codeUnauthenticated, "账户已被禁用"},
		{"not-admin", `{"username":"plain","password":"password123"}`, codePermissionDenied, "没有 CLI 管理权限"},
		{"missing-username", `{"password":"password123"}`, codeBadRequest, "缺少参数 username"},
		{"not-object", `"admin"`, codeBadRequest, "参数必须是 JSON 对象"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			_, rpcErr := server.authLogin(json.RawMessage(tc.params))
			if rpcErr == nil || rpcErr.Code != tc.code ||
				!strings.Contains(rpcErr.Message, tc.message) ||
				strings.Contains(rpcErr.Message, "password123") {
				t.Fatalf("error = %+v，期望 %s 含 %q", rpcErr, tc.code, tc.message)
			}
		})
	}
	if _, err := server.readOwnSession(); !os.IsNotExist(err) {
		t.Fatalf("失败的 login 不应留下会话文件: %v", err)
	}
}

func TestAuthLogoutRevokesSession(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	loginAs(t, server, "admin", testAccountPassword)
	value, rpcErr := server.authLogout(nil)
	if rpcErr != nil || !value.(authLogoutResult).OK {
		t.Fatalf("logout = %+v / %+v", value, rpcErr)
	}
	if _, err := server.readOwnSession(); !os.IsNotExist(err) {
		t.Fatalf("logout 后会话文件应删除: %v", err)
	}
	if value, rpcErr := server.authWhoami(); rpcErr != nil || value.(authIdentity).Authenticated {
		t.Fatalf("logout 后 whoami = %+v / %+v", value, rpcErr)
	}
	// 幂等：未登录再 logout 仍返回 ok。
	if value, rpcErr := server.authLogout(nil); rpcErr != nil || !value.(authLogoutResult).OK {
		t.Fatalf("第二次 logout = %+v / %+v", value, rpcErr)
	}
}

func TestAuthWhoamiExpiredSession(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	loginAs(t, server, "admin", testAccountPassword)
	base := time.Now()
	server.now = func() time.Time { return base.Add(13 * time.Hour) }
	value, rpcErr := server.authWhoami()
	if rpcErr != nil || value.(authIdentity).Authenticated {
		t.Fatalf("过期会话不应再认证成功: %+v / %+v", value, rpcErr)
	}
	if _, err := server.readOwnSession(); !os.IsNotExist(err) {
		t.Fatalf("过期后应删除本地会话文件: %v", err)
	}
}

func TestAuthLoginDoesNotLeakPassword(t *testing.T) {
	dir := t.TempDir()
	if err := config.Save(dir, config.Config{Listen: "127.0.0.1:1"}); err != nil {
		t.Fatalf("写入配置: %v", err)
	}
	var stderr bytes.Buffer
	server, err := New(dir, &stderr)
	if err != nil {
		t.Fatalf("创建服务: %v", err)
	}
	server.sessionRoot = t.TempDir()
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	const secret = "ultra-secret-password"
	request := requestWithParams(t, 1, "auth.login", map[string]string{
		"username": "admin", "password": secret,
	})
	responses, output := serve(t, server, request+"\n")
	if len(responses) != 1 || responses[0].Error == nil ||
		responses[0].Error.Code != codeUnauthenticated {
		t.Fatalf("responses = %+v", responses)
	}
	if strings.Contains(output, secret) || strings.Contains(stderr.String(), secret) {
		t.Fatalf("密码泄漏到输出: stdout=%q stderr=%q", output, stderr.String())
	}
	loginAs(t, server, "admin", testAccountPassword)
	value, _ := server.authWhoami()
	data, _ := json.Marshal(value)
	if strings.Contains(string(data), secret) || strings.Contains(string(data), "token") {
		t.Fatalf("登录响应含敏感字段: %s", data)
	}
}

// 会话按 PID+启动时间命名：另一个进程看不到，正常退出时只吊销自己的。
func TestServeCleansUpSessionOnExit(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedAccount(t, dir, "admin", []account.Group{account.GroupAdmin})
	login := requestWithParams(t, 1, "auth.login", map[string]string{
		"username": "admin", "password": testAccountPassword,
	})
	responses, _ := serve(t, server, login+"\n")
	if len(responses) != 1 || responses[0].Error != nil {
		t.Fatalf("login responses = %+v", responses)
	}
	if _, err := server.readOwnSession(); !os.IsNotExist(err) {
		t.Fatalf("Serve 退出后应删除会话文件: %v", err)
	}
	db, err := openExistingDatabase(dir)
	if err != nil {
		t.Fatalf("打开数据库: %v", err)
	}
	defer func() { _ = db.Close() }()
	var count int
	if err := db.QueryRow(`SELECT COUNT(*) FROM auth_sessions`).Scan(&count); err != nil || count != 0 {
		t.Fatalf("Serve 退出后数据库会话数 = %d（%v）", count, err)
	}
}

// account.* 是管理面：未登录 unauthenticated，普通 User permission_denied。
func TestAccountMethodsPermissionAndAuth(t *testing.T) {
	unauth, _ := newTestServer(t, "127.0.0.1:1")
	accounts, _ := newTestServer(t, "127.0.0.1:1")
	user := seedAccount(t, accounts.dataDir, "plain", nil)
	seedSessionForUser(t, accounts, user)
	params := jsonParams(t, map[string]any{"username": "new-user", "password": testAccountPassword})
	plainParams := jsonParams(t, map[string]any{"username": "plain", "password": testAccountPassword})
	for name, tc := range map[string]struct {
		call func(json.RawMessage) (any, *rpcError)
		args json.RawMessage
	}{
		"list":     {unauth.accountList, nil},
		"add":      {unauth.accountAdd, params},
		"password": {unauth.accountPassword, params},
		"delete":   {unauth.accountDelete, plainParams},
	} {
		if _, rpcErr := tc.call(tc.args); rpcErr == nil || rpcErr.Code != codeUnauthenticated {
			t.Fatalf("未登录 %s = %+v，期望 unauthenticated", name, rpcErr)
		}
	}
	for name, tc := range map[string]struct {
		call func(json.RawMessage) (any, *rpcError)
		args json.RawMessage
	}{
		"list":     {accounts.accountList, nil},
		"add":      {accounts.accountAdd, params},
		"password": {accounts.accountPassword, plainParams},
		"delete":   {accounts.accountDelete, jsonParams(t, map[string]any{"username": "plain"})},
	} {
		if _, rpcErr := tc.call(tc.args); rpcErr == nil || rpcErr.Code != codePermissionDenied ||
			rpcErr.Message != "需要 Admin 或 Owner 权限" {
			t.Fatalf("普通用户 %s = %+v，期望 permission_denied", name, rpcErr)
		}
	}
}
