package ipc

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/elegantgx/chat-deepseek/internal/buildinfo"
	"github.com/elegantgx/chat-deepseek/internal/config"
)

type testResponse struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id"`
	Result  json.RawMessage `json:"result"`
	Error   *rpcError       `json:"error"`
}

func newTestServer(t *testing.T, listen string) (*Server, string) {
	t.Helper()
	dir := t.TempDir()
	if err := config.Save(dir, config.Config{
		Listen:    listen,
		APIOrigin: "https://api.deepseek.com",
	}); err != nil {
		t.Fatalf("写入测试配置: %v", err)
	}
	server, err := New(dir, io.Discard)
	if err != nil {
		t.Fatalf("创建服务: %v", err)
	}
	server.probeTimeout = 100 * time.Millisecond
	// 会话文件写进临时目录，避免污染本机 CLI 登录态。
	server.sessionRoot = t.TempDir()
	return server, dir
}

func requestLine(id int, method string) string {
	return fmt.Sprintf(`{"jsonrpc":"2.0","id":%d,"method":%q,"params":{}}`, id, method)
}

// serve 跑一次 Serve 并解析 stdout；stdout 必须每行都是完整 JSON。
func serve(t *testing.T, server *Server, input string) ([]testResponse, string) {
	t.Helper()
	var out bytes.Buffer
	if err := server.Serve(strings.NewReader(input), &out); err != nil {
		t.Fatalf("Serve: %v", err)
	}
	output := out.String()
	if output == "" {
		return nil, output
	}
	lines := strings.Split(strings.TrimSuffix(output, "\n"), "\n")
	responses := make([]testResponse, 0, len(lines))
	for i, line := range lines {
		if !json.Valid([]byte(line)) {
			t.Fatalf("stdout 第 %d 行不是 JSON: %q", i+1, line)
		}
		var resp testResponse
		if err := json.Unmarshal([]byte(line), &resp); err != nil {
			t.Fatalf("解析响应: %v", err)
		}
		responses = append(responses, resp)
	}
	return responses, output
}

func byID(t *testing.T, responses []testResponse) map[int]testResponse {
	t.Helper()
	result := make(map[int]testResponse, len(responses))
	for _, resp := range responses {
		if string(resp.ID) == "null" {
			continue
		}
		var id int
		if err := json.Unmarshal(resp.ID, &id); err != nil {
			t.Fatalf("响应 id 不是数字: %s", resp.ID)
		}
		result[id] = resp
	}
	return result
}

func TestServeReadOnlyMethods(t *testing.T) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("监听测试端口: %v", err)
	}
	defer func() { _ = listener.Close() }()

	server, dir := newTestServer(t, listener.Addr().String())
	backupDir := filepath.Join(dir, "backups")
	if err := os.MkdirAll(backupDir, 0o700); err != nil {
		t.Fatalf("创建备份目录: %v", err)
	}
	archive := filepath.Join(backupDir, "chat-deepseek-20261126-021400.zip")
	if err := os.WriteFile(archive, []byte("0123456789"), 0o600); err != nil {
		t.Fatalf("写入测试备份: %v", err)
	}

	input := strings.Join([]string{
		requestLine(1, "system.status"),
		requestLine(2, "system.capabilities"),
		requestLine(3, "config.get"),
		requestLine(4, "backup.list"),
	}, "\n") + "\n"
	responses, _ := serve(t, server, input)
	if len(responses) != 4 {
		t.Fatalf("期望 4 个响应，得到 %d", len(responses))
	}
	got := byID(t, responses)
	for id, resp := range got {
		if resp.JSONRPC != "2.0" || resp.Error != nil {
			t.Errorf("id=%d 响应不对: %+v", id, resp)
		}
	}

	var status statusResult
	if err := json.Unmarshal(got[1].Result, &status); err != nil {
		t.Fatalf("解析 status: %v", err)
	}
	if status.Version != buildinfo.Version || status.DataDir != dir {
		t.Errorf("status = %+v", status)
	}
	if status.Service.State != stateRunning || status.Service.Source != "probe" ||
		status.Service.Listen != listener.Addr().String() {
		t.Errorf("status.service = %+v", status.Service)
	}

	var caps capabilitiesResult
	if err := json.Unmarshal(got[2].Result, &caps); err != nil {
		t.Fatalf("解析 capabilities: %v", err)
	}
	if caps.IPCVersion != 1 || caps.Platform == "" || len(caps.Methods) != len(server.methods) {
		t.Errorf("capabilities = %+v", caps)
	}
	for i, name := range caps.Methods {
		if name != server.methodOrder[i] {
			t.Errorf("methods[%d]=%q，注册表=%q", i, name, server.methodOrder[i])
		}
	}
	if caps.Features.Systemd || caps.Features.SSH || caps.Features.Autostart ||
		!caps.Features.Backup || !caps.Features.Service {
		t.Errorf("features = %+v", caps.Features)
	}

	var cfg configResult
	if err := json.Unmarshal(got[3].Result, &cfg); err != nil {
		t.Fatalf("解析 config.get: %v", err)
	}
	if cfg.DataDir != dir || cfg.Listen != listener.Addr().String() ||
		cfg.PublicURL != "" || cfg.APIOrigin != "https://api.deepseek.com" ||
		cfg.BackupDir != backupDir || cfg.Version != buildinfo.Version {
		t.Errorf("config.get = %+v", cfg)
	}
	var rawConfig map[string]json.RawMessage
	if err := json.Unmarshal(got[3].Result, &rawConfig); err != nil {
		t.Fatalf("解析原始 config.get: %v", err)
	}
	if len(rawConfig) != 6 {
		t.Errorf("config.get 应有 6 个字段: %s", got[3].Result)
	}
	if _, ok := rawConfig["publicUrl"]; !ok {
		t.Errorf("config.get 应返回 publicUrl: %s", got[3].Result)
	}
	for _, forbidden := range []string{"public_url", "password", "key", "secret"} {
		if _, ok := rawConfig[forbidden]; ok {
			t.Errorf("config.get 不应返回 %q", forbidden)
		}
	}

	var list backupListResult
	if err := json.Unmarshal(got[4].Result, &list); err != nil {
		t.Fatalf("解析 backup.list: %v", err)
	}
	if list.Dir != backupDir || len(list.Backups) != 1 {
		t.Fatalf("backup.list = %+v", list)
	}
	entry := list.Backups[0]
	if entry.File != filepath.Base(archive) || entry.Path != archive || entry.Size != 10 {
		t.Errorf("backup 条目不对: %+v", entry)
	}
	if _, err := time.Parse(time.RFC3339, entry.MTime); err != nil {
		t.Errorf("mtime 不是 RFC3339: %q", entry.MTime)
	}
}

// capabilities 的方法表顺序是 ipc 契约（docs/ipc.md），不能静默增删。
func TestCapabilitiesMethodContract(t *testing.T) {
	server, _ := newTestServer(t, "127.0.0.1:1")
	value, rpcErr := server.systemCapabilities()
	if rpcErr != nil {
		t.Fatalf("capabilities: %+v", rpcErr)
	}
	want := []string{
		"system.status", "system.capabilities", "config.get",
		"backup.list", "backup.create", "backup.restore", "backup.delete",
		"service.start", "service.stop", "service.restart", "service.logs",
		"auth.whoami", "auth.login", "auth.setup", "auth.logout",
		"account.list", "account.add", "account.password", "account.delete",
		"config.set", "service.install", "service.uninstall",
	}
	if got := value.(capabilitiesResult).Methods; strings.Join(got, ",") != strings.Join(want, ",") {
		t.Fatalf("methods = %v，期望 %v", got, want)
	}
}

func TestBadLineThenContinue(t *testing.T) {
	cases := map[string]string{
		"坏 JSON": "这不是 JSON\n",
		"超长行":    strings.Repeat("x", MaxLineBytes+1) + "\n",
	}
	for name, badLine := range cases {
		t.Run(name, func(t *testing.T) {
			server, _ := newTestServer(t, "127.0.0.1:1")
			responses, _ := serve(t, server, badLine+requestLine(7, "system.capabilities")+"\n")
			if len(responses) != 2 {
				t.Fatalf("期望继续服务，得到 %d 个响应", len(responses))
			}
			// 请求并发处理，响应顺序不保证；按 id 与错误码判定。
			var bad, good *testResponse
			for i := range responses {
				if responses[i].Error != nil && responses[i].Error.Code == codeBadRequest {
					bad = &responses[i]
				}
				if string(responses[i].ID) == "7" {
					good = &responses[i]
				}
			}
			if bad == nil || string(bad.ID) != "null" {
				t.Fatalf("坏行应为 bad_request 且 id=null: %+v", responses)
			}
			if good == nil || good.Error != nil {
				t.Fatalf("后续请求应成功: %+v", responses)
			}
		})
	}
}

func TestBackupListMissingDirectory(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	value, rpcErr := server.backupList()
	if rpcErr != nil {
		t.Fatalf("backup.list: %+v", rpcErr)
	}
	result := value.(backupListResult)
	if result.Dir != filepath.Join(dir, "backups") || result.Backups == nil || len(result.Backups) != 0 {
		t.Fatalf("backup.list = %+v", result)
	}
	data, err := json.Marshal(result)
	if err != nil || !strings.Contains(string(data), `"backups":[]`) {
		t.Fatalf("JSON 应包含空数组: %s (%v)", data, err)
	}
}
