package ipc

import (
	"archive/zip"
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"net"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/elegantgx/chat-deepseek/internal/service"
)

// fakeServiceController 让服务方法测试不依赖 systemd。
type fakeServiceController struct {
	mu            sync.Mutex
	starts        int
	stops         int
	restarts      int
	installs      int
	uninstalls    int
	startErr      error
	stopErr       error
	restartErr    error
	supportErr    error
	installErr    error
	removeErr     error
	pid           int
	gate          chan struct{}
	entered       chan struct{}
	once          sync.Once
	installResult service.InstallResult
	lastInstall   service.InstallOptions
	uninstallDone bool
	status        service.Status
	statusErr     error
}

func (f *fakeServiceController) Start(context.Context) error {
	f.mu.Lock()
	f.starts++
	f.mu.Unlock()
	if f.entered != nil {
		f.once.Do(func() { close(f.entered) })
	}
	if f.gate != nil {
		<-f.gate
	}
	return f.startErr
}

func (f *fakeServiceController) Stop(context.Context) error {
	f.mu.Lock()
	f.stops++
	f.mu.Unlock()
	return f.stopErr
}

func (f *fakeServiceController) Restart(context.Context) error {
	f.mu.Lock()
	f.restarts++
	f.mu.Unlock()
	return f.restartErr
}

func (f *fakeServiceController) MainPID(context.Context) (int, error) { return f.pid, nil }

func (f *fakeServiceController) Status(context.Context) (service.Status, error) {
	return f.status, f.statusErr
}

func (f *fakeServiceController) SupportError() error { return f.supportErr }

func (f *fakeServiceController) Install(
	_ context.Context, opts service.InstallOptions,
) (service.InstallResult, error) {
	f.mu.Lock()
	f.installs++
	f.lastInstall = opts
	f.mu.Unlock()
	return f.installResult, f.installErr
}

func (f *fakeServiceController) Uninstall(context.Context) (bool, error) {
	f.mu.Lock()
	f.uninstalls++
	f.mu.Unlock()
	return f.uninstallDone, f.removeErr
}

func (f *fakeServiceController) counts() (int, int, int) {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.starts, f.stops, f.restarts
}

// useFakeService 默认投影成「平台支持且 unit 已安装」，让服务方法走 systemd 分支；
// 本地进程模式用例显式用未安装的 fake。
func useFakeService(server *Server, fake serviceController) {
	if concrete, ok := fake.(*fakeServiceController); ok && !concrete.status.Installed {
		concrete.status = service.Status{Supported: true, Installed: true}
	}
	server.newService = func() serviceController { return fake }
	server.newLogTailer = func() (logTailer, error) { return &fakeLogTailer{}, nil }
}

func writeDatabase(t *testing.T, dir, content string) {
	t.Helper()
	if err := os.WriteFile(filepath.Join(dir, "chat.db"), []byte(content), 0o600); err != nil {
		t.Fatalf("写入 chat.db: %v", err)
	}
}

func jsonParams(t *testing.T, value any) json.RawMessage {
	t.Helper()
	data, err := json.Marshal(value)
	if err != nil {
		t.Fatalf("序列化参数: %v", err)
	}
	return data
}

func liveListener(t *testing.T) net.Listener {
	t.Helper()
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("监听: %v", err)
	}
	t.Cleanup(func() { _ = listener.Close() })
	return listener
}

func writeZipEntries(t *testing.T, path string, entries map[string]string) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		t.Fatalf("创建 zip 目录: %v", err)
	}
	file, err := os.Create(path)
	if err != nil {
		t.Fatalf("创建 zip: %v", err)
	}
	zipWriter := zip.NewWriter(file)
	for name, content := range entries {
		entry, err := zipWriter.Create(name)
		if err != nil {
			t.Fatalf("创建 zip 条目 %s: %v", name, err)
		}
		if _, err := entry.Write([]byte(content)); err != nil {
			t.Fatalf("写入 zip 条目 %s: %v", name, err)
		}
	}
	if err := zipWriter.Close(); err != nil {
		t.Fatalf("关闭 zip: %v", err)
	}
	if err := file.Close(); err != nil {
		t.Fatalf("关闭文件: %v", err)
	}
}

// 并发 start 只允许一个真正执行：第二个立即返回 unavailable。
func TestConcurrentServiceStartOnlyOneSucceeds(t *testing.T) {
	server, _ := newTestServer(t, "127.0.0.1:1")
	fake := &fakeServiceController{gate: make(chan struct{}), entered: make(chan struct{})}
	useFakeService(server, fake)
	type outcome struct {
		value any
		err   *rpcError
	}
	first := make(chan outcome, 1)
	go func() {
		value, rpcErr := server.serviceStart(nil)
		first <- outcome{value: value, err: rpcErr}
	}()
	select {
	case <-fake.entered:
	case <-time.After(2 * time.Second):
		t.Fatal("第一个 start 没有进入 controller")
	}
	second := make(chan *rpcError, 1)
	go func() {
		_, rpcErr := server.serviceStart(nil)
		second <- rpcErr
	}()
	select {
	case err := <-second:
		if err == nil || err.Code != codeUnavailable {
			t.Fatalf("并发 start 应返回 unavailable，得到 %+v", err)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("并发 start 被阻塞，应立即失败")
	}
	close(fake.gate)
	got := <-first
	if got.err != nil {
		t.Fatalf("第一个 start 失败: %+v", got.err)
	}
	if result := got.value.(serviceStateResult); result.State != "starting" || result.PID != 0 {
		t.Fatalf("第一个 start = %+v", result)
	}
	if starts, _, _ := fake.counts(); starts != 1 {
		t.Fatalf("controller.Start 调用 %d 次，期望 1 次", starts)
	}
}

func TestBackupCreateRefusesRunningOrWAL(t *testing.T) {
	running := liveListener(t)
	runningServer, runningDir := newTestServer(t, running.Addr().String())
	writeDatabase(t, runningDir, "database")
	walServer, walDir := newTestServer(t, "127.0.0.1:1")
	writeDatabase(t, walDir, "database")
	if err := os.WriteFile(filepath.Join(walDir, "chat.db-wal"), []byte("live"), 0o600); err != nil {
		t.Fatalf("写入 wal: %v", err)
	}
	for name, testCase := range map[string]struct {
		server *Server
		dir    string
	}{"运行中": {runningServer, runningDir}, "WAL": {walServer, walDir}} {
		_, rpcErr := testCase.server.backupCreate(nil)
		if rpcErr == nil || rpcErr.Code != codeUnavailable || rpcErr.Message != backupRunningMessage {
			t.Fatalf("%s backup.create error = %+v，期望 unavailable/%q", name, rpcErr, backupRunningMessage)
		}
		if _, err := os.Stat(filepath.Join(testCase.dir, "backups")); !errors.Is(err, os.ErrNotExist) {
			t.Fatalf("%s: 拒绝时不应创建 backups 目录: %v", name, err)
		}
	}
	missingServer, _ := newTestServer(t, "127.0.0.1:1")
	if _, rpcErr := missingServer.backupCreate(nil); rpcErr == nil || rpcErr.Code != codeNotFound {
		t.Fatalf("无数据库时 backup.create error = %+v，期望 not_found", rpcErr)
	}
}

func TestBackupRestoreRefusesRunningOrWAL(t *testing.T) {
	listener := liveListener(t)
	runningServer, runningDir := newTestServer(t, listener.Addr().String())
	writeDatabase(t, runningDir, "current")
	walServer, walDir := newTestServer(t, "127.0.0.1:1")
	writeDatabase(t, walDir, "current")
	if err := os.WriteFile(filepath.Join(walDir, "chat.db-wal"), []byte("live"), 0o600); err != nil {
		t.Fatalf("写入 wal: %v", err)
	}
	for name, testCase := range map[string]struct {
		server *Server
		dir    string
	}{"运行中": {runningServer, runningDir}, "WAL": {walServer, walDir}} {
		archive := filepath.Join(testCase.dir, "backups", "chat-deepseek-20261127-010101.zip")
		writeZipEntries(t, archive, map[string]string{"chat.db": "restored"})
		_, rpcErr := testCase.server.backupRestore(
			jsonParams(t, map[string]string{"file": filepath.Base(archive)}),
		)
		if rpcErr == nil || rpcErr.Code != codeUnavailable || rpcErr.Message != restoreRunningMessage {
			t.Fatalf("%s backup.restore error = %+v，期望 unavailable/%q", name, rpcErr, restoreRunningMessage)
		}
		if data, _ := os.ReadFile(filepath.Join(testCase.dir, "chat.db")); string(data) != "current" {
			t.Fatalf("%s: 拒绝恢复后 chat.db = %q", name, data)
		}
	}
}

// 备份文件名只允许落在配置的备份目录里；路径穿越与符号链接都必须拒绝。
func TestBackupPathTraversalRejected(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	writeDatabase(t, dir, "database")
	backupDir := filepath.Join(dir, "backups")
	if err := os.MkdirAll(backupDir, 0o700); err != nil {
		t.Fatalf("创建备份目录: %v", err)
	}
	outside := filepath.Join(filepath.Dir(dir), "outside.zip")
	writeZipEntries(t, outside, map[string]string{"chat.db": "outside"})
	t.Cleanup(func() { _ = os.Remove(outside) })
	names := []string{"../outside.zip", outside, "nested/outside.zip", "..", ".", "chat.db"}
	if err := os.Symlink(outside, filepath.Join(backupDir, "link.zip")); err == nil {
		names = append(names, "link.zip")
	}
	names = append(names, "missing.zip")
	for _, name := range names {
		params := jsonParams(t, map[string]string{"file": name})
		for method, call := range map[string]func(json.RawMessage) (any, *rpcError){
			"restore": server.backupRestore, "delete": server.backupDelete,
		} {
			want := codeBadRequest
			if name == "missing.zip" {
				want = codeNotFound
			}
			if _, rpcErr := call(params); rpcErr == nil || rpcErr.Code != want {
				t.Fatalf("%s(%q) = %+v，期望 %s", method, name, rpcErr, want)
			}
		}
	}
	if _, err := os.Stat(outside); err != nil {
		t.Fatalf("目录穿越不应删除备份目录外的文件: %v", err)
	}
}

// fakeLogTailer 用内存数据替代 journalctl。
type fakeLogTailer struct {
	lines   []string
	lastN   int
	tailErr error
	follow  func(context.Context, func(string, string)) error
}

func (f *fakeLogTailer) Tail(n int) ([]string, error) {
	f.lastN = n
	if f.tailErr != nil {
		return nil, f.tailErr
	}
	if n > len(f.lines) {
		n = len(f.lines)
	}
	return append([]string(nil), f.lines[len(f.lines)-n:]...), nil
}

func (f *fakeLogTailer) Follow(ctx context.Context, emit func(string, string)) error {
	if f.follow != nil {
		return f.follow(ctx, emit)
	}
	<-ctx.Done()
	return nil
}

func TestEventLineFormat(t *testing.T) {
	var buffer bytes.Buffer
	writer := &protocolWriter{out: bufio.NewWriter(&buffer)}
	writer.writeEvent("event.service.log", serviceLogEvent{Line: "hello", Stream: "stderr"})
	line := strings.TrimSuffix(buffer.String(), "\n")
	var raw map[string]json.RawMessage
	if err := json.Unmarshal([]byte(line), &raw); err != nil {
		t.Fatalf("事件不是 JSON: %v (%q)", err, line)
	}
	if _, ok := raw["id"]; ok {
		t.Fatalf("事件不能带 id: %s", line)
	}
	var method string
	var params serviceLogEvent
	if err := json.Unmarshal(raw["method"], &method); err != nil || method != "event.service.log" {
		t.Fatalf("method = %s, err = %v", raw["method"], err)
	}
	if err := json.Unmarshal(raw["params"], &params); err != nil ||
		params.Line != "hello" || params.Stream != "stderr" {
		t.Fatalf("params = %+v, err = %v", params, err)
	}
}

// 事件与响应共用一把写锁：并发写不能出现半行。
func TestConcurrentEventAndResponseWritesStayLineDelimited(t *testing.T) {
	var buffer bytes.Buffer
	writer := &protocolWriter{out: bufio.NewWriter(&buffer)}
	var wg sync.WaitGroup
	for i := 0; i < 50; i++ {
		wg.Add(2)
		go func(i int) {
			defer wg.Done()
			writer.writeEvent("event.service.log", serviceLogEvent{Line: strings.Repeat("x", i), Stream: "stdout"})
		}(i)
		go func(i int) {
			defer wg.Done()
			writer.writeSuccess(json.RawMessage("1"), map[string]int{"i": i})
		}(i)
	}
	wg.Wait()
	for index, line := range strings.Split(strings.TrimSuffix(buffer.String(), "\n"), "\n") {
		if !json.Valid([]byte(line)) {
			t.Fatalf("第 %d 行不是完整 JSON: %q", index+1, line)
		}
	}
}
