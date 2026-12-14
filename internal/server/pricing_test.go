package server

import (
	"bytes"
	"net/http"
	"testing"

	"github.com/elegantgx/chat-deepseek/internal/pricing"
)

// 价目快照只对已登录用户可读，且原样返回内嵌文档。
func TestPricingSnapshot(t *testing.T) {
	_, ts, client := newTestServer(t)
	if status, _ := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/pricing", nil, ""); status != http.StatusUnauthorized {
		t.Fatalf("unauthenticated pricing status = %d", status)
	}
	_, _ = login(t, client, ts.URL)
	status, body := requestJSON(t, client, http.MethodGet, ts.URL+"/api/v1/pricing", nil, "")
	if status != http.StatusOK {
		t.Fatalf("pricing status = %d, body = %s", status, body)
	}
	if !bytes.Equal(body, pricing.JSON()) {
		t.Fatal("pricing response differs from embedded snapshot")
	}
}
