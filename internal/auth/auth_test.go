package auth

import (
	"strings"
	"testing"
)

func TestHashAndVerifyPassword(t *testing.T) {
	hash, err := HashPassword("correct-horse-battery")
	if err != nil {
		t.Fatalf("HashPassword: %v", err)
	}
	if ok, err := VerifyPassword(hash, "correct-horse-battery"); err != nil || !ok {
		t.Fatalf("verify correct = %v, %v", ok, err)
	}
	if ok, err := VerifyPassword(hash, "wrong-password"); err != nil || ok {
		t.Fatalf("verify wrong = %v, %v", ok, err)
	}
	if _, err := VerifyPassword("not-a-hash", "x"); err == nil {
		t.Fatal("malformed hash accepted")
	}
}

func TestValidatePassword(t *testing.T) {
	if err := ValidatePassword("short"); err == nil {
		t.Fatal("short password accepted")
	}
	if err := ValidatePassword(strings.Repeat("x", MaxPasswordLength+1)); err == nil {
		t.Fatal("overlong password accepted")
	}
	if err := ValidatePassword("long-enough"); err != nil {
		t.Fatalf("valid password rejected: %v", err)
	}
}
