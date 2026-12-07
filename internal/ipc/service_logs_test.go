package ipc

import (
	"context"
	"encoding/json"
	"errors"
	"regexp"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/elegantgx/chat-deepseek/internal/service"
)

// logLineContract 是渲染层 logs.ts 的 RAW_LINE 在 Go 侧的最小镜像：
// 控制面的格式化结果必须满足它，否则页面会退回「盖当前时间」。
var logLineContract = regexp.MustCompile(`^\d{2}:\d{2}:\d{2} (INFO|WARN|ERROR) .+$`)

func journalRecord(t *testing.T, fields map[string]any) string {
	t.Helper()
	data, err := json.Marshal(fields)
	if err != nil {
		t.Fatalf("编码 journal 记录: %v", err)
	}
	return string(data)
}

func journalTimestamp(moment time.Time) string {
	return strconv.FormatInt(moment.UnixMicro(), 10)
}

func TestJournalTailFormatsTimeLevelAndMessage(t *testing.T) {
	base := time.Date(2026, 11, 27, 9, 8, 7, 0, time.Local)
	records := []string{
		journalRecord(t, map[string]any{
			"MESSAGE": "service started", "PRIORITY": "6", "__REALTIME_TIMESTAMP": journalTimestamp(base),
		}),
		// PRIORITY 有时是数字；缺失时按 INFO 投影。
		journalRecord(t, map[string]any{
			"MESSAGE": "disk nearly full", "PRIORITY": 4, "__REALTIME_TIMESTAMP": journalTimestamp(base.Add(time.Second)),
		}),
		journalRecord(t, map[string]any{
			"MESSAGE": "panic", "PRIORITY": "3", "__REALTIME_TIMESTAMP": journalTimestamp(base.Add(2 * time.Second)),
		}),
		journalRecord(t, map[string]any{
			"MESSAGE": "no priority", "__REALTIME_TIMESTAMP": journalTimestamp(base.Add(3 * time.Second)),
		}),
		// 多行 message 必须压成一行，\r 也折叠。
		journalRecord(t, map[string]any{
			"MESSAGE": "first\n\nsecond\r\nthird", "PRIORITY": "6", "__REALTIME_TIMESTAMP": journalTimestamp(base.Add(4 * time.Second)),
		}),
		// journald 对非 UTF-8 消息输出字节数组（「测试」的 UTF-8 字节）。
		`{"MESSAGE":[230,181,139,232,175,149],"PRIORITY":"6","__REALTIME_TIMESTAMP":"` +
			journalTimestamp(base.Add(5*time.Second)) + `"}`,
		"not json", // 坏行跳过
	}
	want := []string{
		base.Format("15:04:05") + " INFO service started",
		base.Add(time.Second).Format("15:04:05") + " WARN disk nearly full",
		base.Add(2*time.Second).Format("15:04:05") + " ERROR panic",
		base.Add(3*time.Second).Format("15:04:05") + " INFO no priority",
		base.Add(4*time.Second).Format("15:04:05") + " INFO first / second / third",
		base.Add(5*time.Second).Format("15:04:05") + " INFO 测试",
	}
	lines := formatJournalEntries([]byte(strings.Join(records, "\n")))
	if strings.Join(lines, "\n") != strings.Join(want, "\n") {
		t.Fatalf("lines = %v，期望 %v", lines, want)
	}
	for _, line := range lines {
		if !logLineContract.MatchString(line) || strings.ContainsAny(line, "\r\n") {
			t.Fatalf("不符合渲染层契约: %q", line)
		}
	}
	// 空输出与 journalctl 的哨兵行不产生日志。
	for _, output := range []string{"", "\n\n", "-- No entries --\n"} {
		if lines := formatJournalEntries([]byte(output)); len(lines) != 0 {
			t.Fatalf("output %q 应返回空: %v", output, lines)
		}
	}
}

func TestJournalTailUsesJSONOutput(t *testing.T) {
	var args []string
	tailer := journalTailer{run: func(_ context.Context, got ...string) ([]byte, error) {
		args = append([]string(nil), got...)
		return []byte(journalRecord(t, map[string]any{
			"MESSAGE": "hello", "PRIORITY": "6", "__REALTIME_TIMESTAMP": journalTimestamp(time.Now()),
		})), nil
	}}
	lines, err := tailer.Tail(20)
	if err != nil || len(lines) != 1 || !strings.HasSuffix(lines[0], " INFO hello") {
		t.Fatalf("Tail = %v / %v", lines, err)
	}
	joined := strings.Join(args, " ")
	for _, want := range []string{"--user", "-u " + service.UnitName, "-n 20", "-o json"} {
		if !strings.Contains(joined, want) {
			t.Fatalf("journalctl 参数 %q 缺少 %q", joined, want)
		}
	}
	if strings.Contains(joined, "-o cat") {
		t.Fatalf("不能丢时间戳: %q", joined)
	}
}

func TestJournalTailWrapsReadErrorAsUnavailable(t *testing.T) {
	tailer := journalTailer{run: func(context.Context, ...string) ([]byte, error) {
		return nil, errors.New("journalctl: failed to connect to bus")
	}}
	if _, err := tailer.Tail(5); !errors.Is(err, errLogsUnavailable) {
		t.Fatalf("error = %v，期望包装成 errLogsUnavailable", err)
	}
}

func TestServiceLogsUninstalledReturnsEmptyWithoutReadingJournal(t *testing.T) {
	server, _ := newTestServer(t, "127.0.0.1:1")
	server.newService = func() serviceController {
		return &fakeServiceController{status: service.Status{Supported: true}}
	}
	called := false
	server.newLogTailer = func() (logTailer, error) {
		called = true
		return &fakeLogTailer{lines: []string{"stale"}}, nil
	}
	value, rpcErr := server.serviceLogs(jsonParams(t, map[string]int{"tail": maxLogTail + 1}))
	if rpcErr != nil {
		t.Fatalf("service.logs: %+v", rpcErr)
	}
	result := value.(serviceLogsResult)
	if result.Lines == nil || len(result.Lines) != 0 || !result.Truncated {
		t.Fatalf("未安装时 service.logs = %#v（应返回空数组且保留 truncated）", result)
	}
	if called {
		t.Fatal("未安装时不应读取 journal")
	}
}

// system.status 的 service 字段是 GUI/桌面端的 JSON 契约。
func TestSystemStatusProjectsInstalledAndSupported(t *testing.T) {
	cases := []struct {
		name       string
		status     service.Status
		statusErr  error
		supportErr error
		installed  bool
		supported  bool
	}{
		{"已安装且平台支持", service.Status{Supported: true, Installed: true}, nil, nil, true, true},
		{"未安装但平台支持", service.Status{Supported: true}, nil, nil, false, true},
		{"平台不支持", service.Status{}, nil, nil, false, false},
		{"状态读取失败但平台支持", service.Status{}, errors.New("stat 失败"), nil, false, true},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			server, _ := newTestServer(t, "127.0.0.1:1")
			fake := &fakeServiceController{
				status: tc.status, statusErr: tc.statusErr, supportErr: tc.supportErr,
			}
			server.newService = func() serviceController { return fake }
			value, rpcErr := server.systemStatus()
			if rpcErr != nil {
				t.Fatalf("system.status: %+v", rpcErr)
			}
			info := value.(statusResult).Service
			if info.Installed != tc.installed || info.Supported != tc.supported {
				t.Fatalf("installed/supported = %v/%v，期望 %v/%v",
					info.Installed, info.Supported, tc.installed, tc.supported)
			}
			if info.State != stateStopped {
				t.Fatalf("state = %q，状态查询不能影响 TCP 探测", info.State)
			}
			fields := jsonFields(t, info)
			for _, key := range []string{"state", "listen", "source", "installed", "supported", "mode", "linger"} {
				if _, ok := fields[key]; !ok {
					t.Fatalf("service 字段缺少 %q: %v", key, fields)
				}
			}
		})
	}
}
