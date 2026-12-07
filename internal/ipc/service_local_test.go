package ipc

import (
	"os/exec"
	"path/filepath"
	"reflect"
	"runtime"
	"testing"
	"time"

	"github.com/elegantgx/chat-deepseek/internal/config"
	"github.com/elegantgx/chat-deepseek/internal/service"
)

// useUninstalledService 让服务方法走本地进程分支：平台支持 systemd，但 unit 没装。
func useUninstalledService(server *Server) *fakeServiceController {
	fake := &fakeServiceController{status: service.Status{Supported: true}}
	server.newService = func() serviceController { return fake }
	server.newLogTailer = func() (logTailer, error) { return &fakeLogTailer{}, nil }
	return fake
}

// sleepProcessCmd 用系统 sleep 冒充 serve，避免真的启动 HTTP 服务。
func sleepProcessCmd(t *testing.T, calls *int) func(string, []string) *exec.Cmd {
	t.Helper()
	if runtime.GOOS == "windows" {
		t.Skip("本地进程用例用 sleep 子进程，Windows 上跳过")
	}
	return func(string, []string) *exec.Cmd {
		if calls != nil {
			*calls++
		}
		return exec.Command("sleep", "30")
	}
}

func TestServiceStartFallsBackToLocalProcess(t *testing.T) {
	server, _ := newTestServer(t, "127.0.0.1:1")
	server.localStartTimeout = 150 * time.Millisecond
	fake := useUninstalledService(server)
	var spawned int
	var gotBinary string
	var gotArgs []string
	server.newProcessCmd = func(binary string, args []string) *exec.Cmd {
		spawned++
		gotBinary = binary
		gotArgs = append([]string(nil), args...)
		return exec.Command("sleep", "30")
	}

	value, rpcErr := server.serviceStart(nil)
	if rpcErr != nil {
		t.Fatalf("service.start: %+v", rpcErr)
	}
	t.Cleanup(func() {
		if err := server.stopLocalProcess(); err != nil {
			t.Errorf("清理本地进程: %v", err)
		}
	})
	result := value.(serviceStateResult)
	if result.State != "starting" || result.PID <= 0 || result.Listen != "127.0.0.1:1" {
		t.Fatalf("service.start = %+v（sleep 不监听端口，应为 starting）", result)
	}
	if starts, _, _ := fake.counts(); starts != 0 {
		t.Fatalf("unit 未安装时不应调用 systemd Start，调用 %d 次", starts)
	}
	if !filepath.IsAbs(gotBinary) {
		t.Fatalf("二进制路径 = %q，期望绝对路径", gotBinary)
	}
	wantArgs := []string{"serve", "--data-dir", server.dataDir, "--listen", "127.0.0.1:1", "--no-browser"}
	if spawned != 1 || !reflect.DeepEqual(gotArgs, wantArgs) {
		t.Fatalf("spawn %d 次，参数 = %v，期望 %v", spawned, gotArgs, wantArgs)
	}
	// mode 与 state 正交：端口没通，但进程归 ipc 管。
	value, rpcErr = server.systemStatus()
	if rpcErr != nil {
		t.Fatalf("system.status: %+v", rpcErr)
	}
	if info := value.(statusResult).Service; info.Mode != serviceModeProcess || info.State != stateStopped {
		t.Fatalf("status.service = %+v", info)
	}
}

// 本地进程输出同时进入有界快照缓冲与 event.service.log 事件流，格式与 journal 一致。
func TestServiceStopTerminatesLocalProcess(t *testing.T) {
	server, _ := newTestServer(t, "127.0.0.1:1")
	server.localStartTimeout = 100 * time.Millisecond
	server.localStopTimeout = 2 * time.Second
	fake := useUninstalledService(server)
	var spawned int
	server.newProcessCmd = sleepProcessCmd(t, &spawned)

	if _, rpcErr := server.serviceStart(nil); rpcErr != nil {
		t.Fatalf("service.start: %+v", rpcErr)
	}
	process := server.localProcess()
	if process == nil {
		t.Fatal("service.start 后应有本地进程")
	}
	value, rpcErr := server.serviceStop(nil)
	if rpcErr != nil || value.(serviceStopResult).State != stateStopped {
		t.Fatalf("service.stop = %+v / %+v", value, rpcErr)
	}
	select {
	case <-process.done:
	default:
		t.Fatal("service.stop 返回时子进程应已退出并被回收")
	}
	if server.localProcessRunning() {
		t.Fatal("停止后不应再登记本地进程")
	}
	if starts, stops, _ := fake.counts(); starts != 0 || stops != 0 {
		t.Fatalf("本地模式不应调用 systemd：starts=%d stops=%d", starts, stops)
	}
}

func TestServeShutdownReapsLocalProcess(t *testing.T) {
	server, _ := newTestServer(t, "127.0.0.1:1")
	server.newProcessCmd = sleepProcessCmd(t, nil)
	cfg, err := config.Load(server.dataDir)
	if err != nil {
		t.Fatalf("读取配置: %v", err)
	}
	process, err := server.startLocalProcess(cfg)
	if err != nil {
		t.Fatalf("startLocalProcess: %v", err)
	}
	serve(t, server, "")
	select {
	case <-process.done:
	default:
		t.Fatal("Serve 返回后本地进程仍未被回收")
	}
	if server.localProcessRunning() {
		t.Fatal("Serve 返回后不应再登记本地进程")
	}
}
