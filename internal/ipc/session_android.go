//go:build android

package ipc

// dataDirSessionRoot 在 Android 上把登录态放进数据目录。
//
// 桌面端的候选目录（XDG_RUNTIME_DIR、$HOME）在 Android 应用进程里都不存在，
// 而 os.TempDir() 通常指向 app 不可写的 /data/local/tmp：会话文件写不进去，
// auth.login 就会「登录成功但下次请求仍未登录」。数据目录由外壳显式传入，
// 是 app 私有的可写目录，且与数据库同生命周期，最适合放凭据。
func dataDirSessionRoot(dataDir string) string {
	if dataDir == "" {
		return ""
	}
	return dataDir
}

// dataDirSessionFileName 固定 Android 上的会话文件名。
//
// 桌面端按「PID-启动时间」区分进程，是为了同一运行时目录里可能并存多个外壳进程；
// Android 上 ipc 由 App 唯一拉起、数据目录也唯一，按 PID 命名反而有害：
// 每次冷启动 PID 都会变，新进程找不到旧文件，用户每次开 App 都得重新登录。
// 固定名字后，登录态跟着数据目录走，过期仍由会话文件里的 expiresAt 拦住。
func dataDirSessionFileName() string {
	return "ipc.json"
}
