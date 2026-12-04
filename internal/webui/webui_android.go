//go:build android

package webui

import "net/http"

// Android 客户端是原生 Compose，本机 serve 只提供 /api/v1，不需要浏览器界面。
// 这里不嵌入 dist：Android 包里的 libchatd.so 因此小约 4.3MB。
// 如果误把这条构建标签去掉，CI 里的「libchatd.so 不含 dist/index.html」检查会失败。
func Available() bool { return false }

func Handler() http.Handler { return http.NotFoundHandler() }
