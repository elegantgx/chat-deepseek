//go:build !android

package ipc

// dataDirSessionRoot 在非 Android 平台上不启用：桌面端沿用运行时目录（tmpfs），
// 登录态随进程/重启自然失效，也不让凭据落进可能被备份或同步的数据目录。
func dataDirSessionRoot(string) string {
	return ""
}

// dataDirSessionFileName 在非 Android 平台上不启用：桌面端仍按「PID-启动时间」命名，
// 同一运行时目录可以并存多个外壳进程而互不串会话。
func dataDirSessionFileName() string {
	return ""
}
