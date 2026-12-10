package server

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"time"
)

const maxImportSize = 256 << 20

var (
	// errImportInvalidRequest 表示请求体不是合法 JSON、顶层键不认识或出现重复键。
	errImportInvalidRequest = errors.New("import: invalid request")
	// errImportMissingSessions 表示请求里没有非空的 sessions 数组。
	errImportMissingSessions = errors.New("import: missing sessions")
)

// handleImport 用一批已校验的会话原子替换当前用户的全部会话。
//
// 请求体按会话逐条解码、逐条写入同一个事务，不在内存里攒整包 sessions：
// 229MiB 级别的导入只要求单条会话能放下。附件必须已经上传；替换成功后清理
// 旧会话不再引用的附件。
func (s *Server) handleImport(w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, maxImportSize)
	next, err := importSessions(json.NewDecoder(r.Body))
	if err != nil {
		s.writeImportError(w, err)
		return
	}
	user := userFromContext(r.Context())
	var oldFileIDs []string
	if s.files != nil {
		ids, err := s.files.IDs(r.Context(), user.ID)
		if err != nil {
			s.logger.Error("list attachments before import failed", "error", err)
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "导入失败")
			return
		}
		oldFileIDs = ids
	}
	if _, err := s.chats.ImportStream(r.Context(), user.ID, next); err != nil {
		s.writeImportError(w, err)
		return
	}
	ctx, cancel := context.WithTimeout(context.WithoutCancel(r.Context()), 30*time.Second)
	defer cancel()
	s.cleanupAttachments(ctx, user.ID, oldFileIDs)
	w.WriteHeader(http.StatusNoContent)
}

// importSessions 手工走一遍顶层 token，只接受 {"sessions":[...]}。
//
// 返回的 next 逐条吐出一个会话元素，并且在会话数组读完后才确认顶层对象已经闭合：
// 这样「sessions 之后还有未知键/重复键」会作为 next 的错误进入导入事务并回滚，
// 不会出现数据已经提交、响应却是 400 的半成功状态。尾随多余数据保持旧行为
// （decoder 只解一个值，后面的内容忽略）。
func importSessions(decoder *json.Decoder) (func() ([]byte, error), error) {
	token, err := decoder.Token()
	if err != nil {
		return nil, importRequestError(err)
	}
	if token != json.Delim('{') {
		return nil, errImportInvalidRequest
	}
	token, err = decoder.Token()
	if err != nil {
		return nil, importRequestError(err)
	}
	switch token {
	case json.Delim('}'):
		return nil, errImportMissingSessions
	case "sessions":
	default:
		return nil, errImportInvalidRequest
	}
	value, err := decoder.Token()
	if err != nil {
		return nil, importRequestError(err)
	}
	if value == nil { // sessions: null 与缺省一样按「没有会话」处理。
		return nil, errImportMissingSessions
	}
	if value != json.Delim('[') {
		return nil, errImportInvalidRequest
	}
	if !decoder.More() {
		if err := finishImportEnvelope(decoder); err != nil {
			return nil, err
		}
		return nil, errImportMissingSessions
	}
	return func() ([]byte, error) {
		if decoder.More() {
			var raw json.RawMessage
			if err := decoder.Decode(&raw); err != nil {
				return nil, importRequestError(err)
			}
			return raw, nil
		}
		if err := finishImportEnvelope(decoder); err != nil {
			return nil, err
		}
		return nil, io.EOF
	}, nil
}

// finishImportEnvelope 消费 sessions 数组的结尾与顶层对象的闭合。
// 顶层只允许 sessions 一个键，所以这里遇到任何别的东西都是未知键或重复键。
func finishImportEnvelope(decoder *json.Decoder) error {
	token, err := decoder.Token()
	if err != nil {
		return importRequestError(err)
	}
	if token != json.Delim(']') {
		return errImportInvalidRequest
	}
	token, err = decoder.Token()
	if err != nil {
		return importRequestError(err)
	}
	if token != json.Delim('}') {
		return errImportInvalidRequest
	}
	return nil
}

// importRequestError 把 JSON 解码错误统一归到「请求格式不正确」，
// 但保留原因给日志/测试用 errors.Is 判断。
func importRequestError(err error) error {
	if err == nil || errors.Is(err, io.EOF) {
		return errImportInvalidRequest
	}
	return fmt.Errorf("%w: %v", errImportInvalidRequest, err)
}

func (s *Server) writeImportError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, errImportMissingSessions):
		writeAPIError(w, http.StatusBadRequest, "invalid_session", "缺少会话数据")
	case errors.Is(err, errImportInvalidRequest):
		writeAPIError(w, http.StatusBadRequest, "invalid_request", "请求格式不正确")
	default:
		s.writeChatError(w, err)
	}
}
