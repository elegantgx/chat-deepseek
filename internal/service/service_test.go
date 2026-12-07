package service

import (
	"strings"
	"testing"
)

func TestRenderUnit(t *testing.T) {
	user := renderUnit(InstallOptions{
		Scope:   ScopeUser,
		Binary:  "/opt/chat-deepseek/chat-deepseek",
		DataDir: "/home/alice/My Data",
	})
	for _, want := range []string{
		`ExecStart=/opt/chat-deepseek/chat-deepseek serve --data-dir "/home/alice/My Data" --no-browser`,
		"WantedBy=default.target",
	} {
		if !strings.Contains(user, want) {
			t.Fatalf("user unit missing %q:\n%s", want, user)
		}
	}

	system := renderUnit(InstallOptions{
		Scope:   ScopeSystem,
		Binary:  "/srv/chat deepseek/chat-deepseek",
		DataDir: "/srv/chat data",
		RunAs:   "alice",
		Group:   "users",
	})
	for _, want := range []string{
		`ExecStart="/srv/chat deepseek/chat-deepseek" serve --data-dir "/srv/chat data" --no-browser`,
		"User=alice",
		"Group=users",
		"WantedBy=multi-user.target",
	} {
		if !strings.Contains(system, want) {
			t.Fatalf("system unit missing %q:\n%s", want, system)
		}
	}
}

func TestQuoteUnitValue(t *testing.T) {
	for _, tc := range []struct{ in, want string }{
		{"/home/alice", "/home/alice"},
		{"/home/alice/my data", `"/home/alice/my data"`},
		{"/home/100%", "/home/100%%"},
		{"/home/$USER", "/home/$$USER"},
		{`/home/back\slash`, `"/home/back\\slash"`},
	} {
		if got := quoteUnitValue(tc.in); got != tc.want {
			t.Fatalf("quoteUnitValue(%q) = %q, want %q", tc.in, got, tc.want)
		}
	}
}
