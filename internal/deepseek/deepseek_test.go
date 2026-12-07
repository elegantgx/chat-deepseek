package deepseek

import (
	"context"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestUploadAndMessages(t *testing.T) {
	var sawPurpose, sawBeta, sawKey bool
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/anthropic/v1/files":
			sawKey = r.Header.Get("x-api-key") == "sk-test"
			sawBeta = r.Header.Get("anthropic-beta") == filesBeta
			if err := r.ParseMultipartForm(1 << 20); err != nil {
				http.Error(w, "bad form", http.StatusBadRequest)
				return
			}
			sawPurpose = r.FormValue("purpose") == "user_data"
			file, _, err := r.FormFile("file")
			if err != nil {
				http.Error(w, "missing file", http.StatusBadRequest)
				return
			}
			defer func() { _ = file.Close() }()
			_, _ = io.Copy(io.Discard, file)
			_, _ = w.Write([]byte(`{"id":"file-123","type":"file"}`))
		case "/anthropic/v1/messages":
			if body, _ := io.ReadAll(r.Body); !strings.Contains(string(body), `"stream":true`) {
				t.Errorf("body = %s", body)
			}
			_, _ = w.Write([]byte("data: {\"type\":\"message_stop\"}\n\n"))
		default:
			http.NotFound(w, r)
		}
	}))
	defer server.Close()

	client := New(server.URL, nil)
	fileID, err := client.UploadFile(context.Background(), "sk-test", "notes.txt", "user_data", strings.NewReader("hello"))
	if err != nil || fileID != "file-123" {
		t.Fatalf("upload = %q, %v", fileID, err)
	}
	if !sawPurpose || !sawBeta || !sawKey {
		t.Fatalf("upload flags = purpose %v beta %v key %v", sawPurpose, sawBeta, sawKey)
	}
	response, err := client.Messages(context.Background(), "sk-test", []byte(`{"stream":true}`), true)
	if err != nil {
		t.Fatalf("messages: %v", err)
	}
	body, _ := io.ReadAll(response.Body)
	_ = response.Body.Close()
	if !strings.Contains(string(body), "message_stop") {
		t.Fatalf("stream body = %s", body)
	}
}

func TestAPIError(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusUnauthorized)
		_, _ = w.Write([]byte(`{"error":{"message":"invalid api key"}}`))
	}))
	defer server.Close()

	client := New(server.URL, nil)
	_, err := client.UploadFile(context.Background(), "bad", "x.txt", "", strings.NewReader("x"))
	var apiErr *APIError
	if !errors.As(err, &apiErr) {
		t.Fatalf("error = %v", err)
	}
	if apiErr.StatusCode != http.StatusUnauthorized || apiErr.Message() != "invalid api key" {
		t.Fatalf("api error = %+v, message = %q", apiErr, apiErr.Message())
	}
}
