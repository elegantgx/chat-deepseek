// Package pricing 保存 DeepSeek 价目快照，供各客户端估算 token 费用。
package pricing

import (
	_ "embed"
	"slices"
)

// snapshot 是某个时刻官方价格页与法定节假日安排的完整快照。
//
// 价格、峰谷时段或节假日变化时整体替换 snapshot.json，不在 Go、Web 或 Android 里做增量修补；
// 客户端只读取这份文档并按其中的规则计算，因此两端不会各自维护一套价格。
//
//go:embed snapshot.json
var snapshot []byte

// JSON 返回完整快照的副本，避免调用方改写内嵌文档。
func JSON() []byte {
	return slices.Clone(snapshot)
}
