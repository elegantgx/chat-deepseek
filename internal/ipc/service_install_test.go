package ipc

import (
	"bytes"
	"encoding/json"
	"errors"
	"log"
	"path/filepath"
	"strings"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/service"
)

func TestServiceInstallPassesOptionsAndWarnings(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedActiveOwner(t, dir)
	// warnings 属于用户可见信息，必须随结果返回，不能只写 stderr。
	var stderr bytes.Buffer
	server.logger = log.New(&stderr, "ipc: ", 0)
	warning := "未开启 linger：注销后服务会停止。以该用户执行：loginctl enable-linger <user>"
	fake := &fakeServiceController{installResult: service.InstallResult{
		UnitPath: "/tmp/chat-deepseek.service", Enabled: true, Warnings: []string{warning},
	}}
	useFakeService(server, fake)

	value, rpcErr := server.serviceInstall(jsonParams(t, map[string]bool{"enable": true}))
	if rpcErr != nil {
		t.Fatalf("service.install: %+v", rpcErr)
	}
	result := value.(serviceInstallResult)
	if !result.OK || !result.Enabled || result.UnitPath != "/tmp/chat-deepseek.service" ||
		len(result.Warnings) != 1 || result.Warnings[0] != warning {
		t.Fatalf("service.install = %+v", result)
	}
	if strings.Contains(stderr.String(), "linger") {
		t.Fatalf("warnings 不应写 stderr: %q", stderr.String())
	}
	fake.mu.Lock()
	opts := fake.lastInstall
	installs := fake.installs
	fake.mu.Unlock()
	if installs != 1 || opts.Scope != "user" || opts.DataDir != dir ||
		!filepath.IsAbs(opts.Binary) || !opts.Enable || opts.Force {
		t.Fatalf("InstallOptions = %+v（调用 %d 次）", opts, installs)
	}

	// 没有 warning 时必须是 []，不能让界面拿到 null。
	fake.installResult = service.InstallResult{UnitPath: "/tmp/chat-deepseek.service"}
	value, rpcErr = server.serviceInstall(nil)
	if rpcErr != nil {
		t.Fatalf("service.install: %+v", rpcErr)
	}
	if data, err := json.Marshal(value); err != nil || !strings.Contains(string(data), `"warnings":[]`) {
		t.Fatalf("空 warnings 应为 []: %s (%v)", data, err)
	}
}

func TestServiceInstallParamValidation(t *testing.T) {
	server, dir := newTestServer(t, "127.0.0.1:1")
	seedActiveOwner(t, dir)
	fake := &fakeServiceController{installResult: service.InstallResult{UnitPath: "/tmp/x"}}
	useFakeService(server, fake)

	for _, params := range []string{`{"force":"yes"}`, `{"enable":"yes"}`} {
		if _, rpcErr := server.serviceInstall(json.RawMessage(params)); rpcErr == nil ||
			rpcErr.Code != codeBadRequest {
			t.Fatalf("非法参数 %s = %+v，期望 bad_request", params, rpcErr)
		}
	}
	if fake.installs != 0 {
		t.Fatal("参数非法时不应调用 Install")
	}
	// force=true 应原样传给 InstallOptions。
	if _, rpcErr := server.serviceInstall(json.RawMessage(`{"force":true}`)); rpcErr != nil {
		t.Fatalf("force=true: %+v", rpcErr)
	}
	if !fake.lastInstall.Force {
		t.Fatal("force=true 应传给 InstallOptions.Force")
	}
}

func TestServiceInstallUnavailable(t *testing.T) {
	// 平台不支持：SupportError 优先于数据目录检查。
	unsupported, dir := newTestServer(t, "127.0.0.1:1")
	seedActiveOwner(t, dir)
	fake := &fakeServiceController{supportErr: errors.New("当前平台不支持 systemd 服务；请用 tmux 托管")}
	useFakeService(unsupported, fake)
	_, rpcErr := unsupported.serviceInstall(nil)
	if rpcErr == nil || rpcErr.Code != codeUnavailable ||
		rpcErr.Message != "当前平台不支持 systemd 服务；请用 tmux 托管" || fake.installs != 0 {
		t.Fatalf("平台不支持 = %+v", rpcErr)
	}

	// 数据目录尚未初始化时不能写 unit。
	uninitialized, _ := newTestServer(t, "127.0.0.1:1")
	uninitializedFake := &fakeServiceController{installResult: service.InstallResult{UnitPath: "/tmp/x"}}
	useFakeService(uninitialized, uninitializedFake)
	if _, rpcErr := uninitialized.serviceInstall(nil); rpcErr == nil ||
		rpcErr.Code != codeUnavailable || !strings.Contains(rpcErr.Message, "数据目录尚未初始化") ||
		uninitializedFake.installs != 0 {
		t.Fatalf("未初始化 = %+v", rpcErr)
	}

	// controller 返回的安装错误映射成 unavailable。
	failing, failingDir := newTestServer(t, "127.0.0.1:1")
	seedActiveOwner(t, failingDir)
	useFakeService(failing, &fakeServiceController{installErr: errors.New("unit 已存在")})
	if _, rpcErr := failing.serviceInstall(nil); rpcErr == nil || rpcErr.Code != codeUnavailable {
		t.Fatalf("安装错误 = %+v，期望 unavailable", rpcErr)
	}
}

func TestServiceInstallSerialized(t *testing.T) {
	server, _ := newTestServer(t, "127.0.0.1:1")
	useFakeService(server, &fakeServiceController{})
	// 占住服务操作信号量，模拟 start/stop/restart 正在进行。
	server.serviceOp <- struct{}{}
	defer func() { <-server.serviceOp }()
	_, rpcErr := server.serviceInstall(nil)
	if rpcErr == nil || rpcErr.Code != codeUnavailable ||
		rpcErr.Message != "服务操作正在进行，请稍候" {
		t.Fatalf("并发 service.install = %+v", rpcErr)
	}
}
