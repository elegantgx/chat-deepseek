package pricing

import (
	"encoding/json"
	"testing"
)

type snapshotForTest struct {
	Currency       string `json:"currency"`
	PricePerTokens int64  `json:"pricePerTokens"`
	PeakHours      struct {
		TimeZone string   `json:"timeZone"`
		Days     []string `json:"days"`
		Windows  []struct {
			Start string `json:"start"`
			End   string `json:"end"`
		} `json:"windows"`
		Holidays []string `json:"holidays"`
	} `json:"peakHours"`
	Models map[string]struct {
		Aliases       []string `json:"aliases"`
		ContextWindow int64    `json:"contextWindow"`
		Rates         map[string]struct {
			CacheHit  float64 `json:"cacheHit"`
			CacheMiss float64 `json:"cacheMiss"`
			Output    float64 `json:"output"`
		} `json:"rates"`
	} `json:"models"`
}

// 价格快照是整体替换的文档；这里盯住当前文档的关键字段，避免更新时漏掉模型或峰谷规则。
func TestSnapshotDocument(t *testing.T) {
	var doc snapshotForTest
	if err := json.Unmarshal(JSON(), &doc); err != nil {
		t.Fatalf("snapshot is not valid JSON: %v", err)
	}
	if doc.Currency != "CNY" || doc.PricePerTokens != 1_000_000 {
		t.Fatalf("currency/unit = %q/%d", doc.Currency, doc.PricePerTokens)
	}
	if doc.PeakHours.TimeZone != "Asia/Shanghai" || len(doc.PeakHours.Days) != 5 {
		t.Fatalf("peak hours = %+v", doc.PeakHours)
	}
	if len(doc.PeakHours.Windows) != 2 ||
		doc.PeakHours.Windows[0].Start != "09:00" ||
		doc.PeakHours.Windows[1].End != "18:00" {
		t.Fatalf("peak windows = %+v", doc.PeakHours.Windows)
	}
	if len(doc.PeakHours.Holidays) == 0 {
		t.Fatal("peak holidays must not be empty")
	}
	if len(doc.Models) != 2 {
		t.Fatalf("models = %v", doc.Models)
	}
	for _, id := range []string{"deepseek-flash", "deepseek-v4-pro"} {
		model, ok := doc.Models[id]
		if !ok {
			t.Fatalf("missing model %q", id)
		}
		if model.ContextWindow != 1_000_000 || len(model.Rates) != 2 {
			t.Fatalf("model %q = %+v", id, model)
		}
		for _, tier := range []string{"peak", "offPeak"} {
			rates, ok := model.Rates[tier]
			if !ok {
				t.Fatalf("model %q missing %q rates", id, tier)
			}
			if rates.CacheHit <= 0 || rates.CacheMiss <= 0 || rates.Output <= 0 {
				t.Fatalf("model %q %q rates = %+v", id, tier, rates)
			}
		}
	}
	flash := doc.Models["deepseek-flash"]
	if len(flash.Aliases) == 0 || flash.Aliases[0] != "deepseek-v4-flash" {
		t.Fatalf("flash aliases = %v", flash.Aliases)
	}
	pro := doc.Models["deepseek-v4-pro"]
	if offPeak := pro.Rates["offPeak"]; offPeak.CacheMiss != 4.5 || offPeak.Output != 13.5 {
		t.Fatalf("v4-pro off-peak rates = %+v", offPeak)
	}
}
