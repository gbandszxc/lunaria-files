package main

import (
	"bytes"
	"context"
	"database/sql"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/netip"
	"os"
	"os/signal"
	"regexp"
	"strconv"
	"strings"
	"syscall"
	"time"
	"unicode/utf8"
)

const api = "/api/lunaria/danmaku"

type relay struct {
	store  *store
	dandan *dandanClient
	github *deviceClient
}

type matchRequest struct {
	FileName      string `json:"fileName"`
	FileHash      string `json:"fileHash"`
	FileSize      int64  `json:"fileSize"`
	VideoDuration int    `json:"videoDuration"`
	MatchMode     string `json:"matchMode"`
}

type requestError struct {
	status     int
	message    string
	retryAfter int64
}

func (e *requestError) Error() string { return e.message }

var (
	badRequest    = &requestError{status: 400, message: "请求参数无效"}
	loginRequired = &requestError{status: 401, message: "请登录 GitHub 后使用在线弹幕"}
	hashPattern   = regexp.MustCompile(`^[0-9a-fA-F]{32}$`)
	episodeNumber = regexp.MustCompile(`^[CSO]?[1-9][0-9]{0,3}$`)
)

func (r *relay) handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, req *http.Request) {
		if err := r.store.db.PingContext(req.Context()); err != nil {
			http.Error(w, "unavailable", http.StatusServiceUnavailable)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	})
	mux.HandleFunc("POST "+api+"/auth/github/device", respond(r.startDevice))
	mux.HandleFunc("POST "+api+"/auth/github/poll", respond(r.pollDevice))
	mux.HandleFunc("POST "+api+"/auth/github/logout", respond(r.logout))
	mux.HandleFunc("POST "+api+"/match", respond(r.match))
	mux.HandleFunc("GET "+api+"/search", respond(r.search))
	mux.HandleFunc("GET "+api+"/comments/{episodeID}", respond(r.comments))
	return mux
}

func respond(call func(*http.Request) (any, error)) http.HandlerFunc {
	return func(w http.ResponseWriter, req *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		data, err := call(req)
		response := struct {
			Code    int    `json:"code"`
			Message string `json:"message"`
			Data    any    `json:"data"`
		}{Code: 200, Data: data}
		if err != nil {
			var failure *requestError
			var upstream *upstreamError
			var retryAfter int64
			switch {
			case errors.As(err, &failure):
				response.Code, response.Message, retryAfter = failure.status, failure.message, failure.retryAfter
			case errors.As(err, &upstream):
				response.Code, response.Message, retryAfter = upstream.status, upstream.message, upstream.retryAfter
			case errors.Is(err, errDeviceExpired):
				response.Code, response.Message = 410, "本次 GitHub 登录已结束，请重新获取设备码"
			case errors.Is(err, context.Canceled):
				return
			default:
				slog.Error("处理弹幕请求失败", "route", req.Pattern, "error_type", fmt.Sprintf("%T", err))
				response.Code, response.Message = 503, "弹幕服务暂不可用，请稍后重试"
			}
			if response.Code == 429 {
				w.Header().Set("Retry-After", strconv.FormatInt(max(1, retryAfter), 10))
			}
		}
		w.WriteHeader(response.Code)
		if err := json.NewEncoder(w).Encode(response); err != nil {
			slog.Warn("发送响应失败", "route", req.Pattern, "status", response.Code, "error_type", fmt.Sprintf("%T", err))
		}
	}
}

func (r *relay) startDevice(req *http.Request) (any, error) {
	if _, err := parseBody(req, true); err != nil {
		return nil, err
	}
	ip := clientIP(req)
	if err := r.checkQuota(req.Context(), quota{"login:ip:" + ip, 5, 60}, quota{"login:minute", 30, 60}, quota{"login:day", 300, 86400}); err != nil {
		return nil, err
	}
	device, err := r.github.start(req.Context())
	if err != nil {
		return nil, err
	}
	id := randomHandle()
	expires, err := r.store.putDevice(req.Context(), id, device)
	if err != nil {
		return nil, err
	}
	return map[string]any{"loginId": id, "userCode": device.UserCode, "verificationUri": device.VerificationURI,
		"interval": device.Interval, "expiresAt": expires * 1000}, nil
}

func (r *relay) pollDevice(req *http.Request) (any, error) {
	body, err := parseBody(req, false, "loginId")
	if err != nil {
		return nil, err
	}
	var id string
	if json.Unmarshal(body["loginId"], &id) != nil {
		return nil, badRequest
	}
	if !validHandle(id) {
		return nil, errDeviceExpired
	}
	claim, err := r.store.claimDevice(req.Context(), id)
	if err != nil {
		return nil, err
	}
	if claim.code == "" {
		return pending(claim.interval), nil
	}
	result, upstreamErr := r.github.poll(req.Context(), claim.code)
	// Persist GitHub's outcome even if the TV leaves while authorization is being finalized.
	ctx, cancel := context.WithTimeout(context.WithoutCancel(req.Context()), 2*time.Second)
	defer cancel()
	var failure *upstreamError
	if errors.As(upstreamErr, &failure) && (failure.deviceCodeConsumed || failure.status == 403 || failure.status == 410) {
		if err := r.store.cancelDevice(ctx, id, claim); err != nil {
			return nil, err
		}
		return nil, upstreamErr
	}
	if upstreamErr != nil || result.UserID == 0 {
		interval := claim.interval
		if result.SlowDown {
			interval += 5
		}
		interval = max(interval, result.RetryAfter)
		if failure != nil {
			interval = max(interval, failure.retryAfter)
		}
		if err := r.store.postponeDevice(ctx, id, claim, interval); err != nil {
			return nil, err
		}
		if upstreamErr != nil {
			return nil, upstreamErr
		}
		return pending(interval), nil
	}
	token, expires, err := r.store.grantDevice(ctx, id, claim, result.UserID)
	if err != nil {
		return nil, err
	}
	return map[string]any{"status": "authorized", "userId": result.UserID, "userName": result.UserName,
		"sessionToken": token, "expiresAt": expires * 1000}, nil
}

func pending(interval int64) any {
	return map[string]any{"status": "pending", "interval": interval}
}

func (r *relay) logout(req *http.Request) (any, error) {
	if _, err := parseBody(req, true); err != nil {
		return nil, err
	}
	token := bearer(req)
	if token == "" {
		return nil, loginRequired
	}
	err := r.store.logout(req.Context(), token)
	if errors.Is(err, errDeviceExpired) {
		err = loginRequired
	}
	return nil, err
}

func (r *relay) match(req *http.Request) (any, error) {
	if err := r.checkReadAccess(req); err != nil {
		return nil, err
	}
	body, err := parseBody(req, false, "fileName", "fileHash", "fileSize", "videoDuration", "matchMode")
	if err != nil {
		return nil, err
	}
	var input matchRequest
	if json.Unmarshal(body["fileName"], &input.FileName) != nil || strings.TrimSpace(input.FileName) == "" ||
		utf8.RuneCountInString(input.FileName) > 512 || strings.ContainsAny(input.FileName, `/\`) ||
		json.Unmarshal(body["fileHash"], &input.FileHash) != nil || !hashPattern.MatchString(input.FileHash) ||
		json.Unmarshal(body["fileSize"], &input.FileSize) != nil || input.FileSize < 0 ||
		json.Unmarshal(body["videoDuration"], &input.VideoDuration) != nil || input.VideoDuration < 0 || input.VideoDuration > 2147483647 {
		return nil, badRequest
	}
	input.MatchMode = "hashAndFileName"
	if mode, present := body["matchMode"]; present {
		if json.Unmarshal(mode, &input.MatchMode) != nil || input.MatchMode != "hashAndFileName" {
			return nil, badRequest
		}
	}
	return r.dandan.match(req.Context(), input)
}

func (r *relay) search(req *http.Request) (any, error) {
	if err := r.checkReadAccess(req); err != nil {
		return nil, err
	}
	query := req.URL.Query()
	anime := strings.TrimSpace(query.Get("anime"))
	episode := strings.TrimSpace(query.Get("episode"))
	if length := utf8.RuneCountInString(anime); length < 2 || length > 180 || episode != "" && !episodeNumber.MatchString(episode) {
		return nil, badRequest
	}
	return r.dandan.search(req.Context(), anime, episode)
}

func (r *relay) comments(req *http.Request) (any, error) {
	if err := r.checkReadAccess(req); err != nil {
		return nil, err
	}
	id, err := strconv.ParseInt(req.PathValue("episodeID"), 10, 64)
	if err != nil || id <= 0 {
		return nil, badRequest
	}
	return r.dandan.comments(req.Context(), id)
}

func (r *relay) checkReadAccess(req *http.Request) error {
	token := bearer(req)
	if token == "" {
		return loginRequired
	}
	id, err := r.store.useSession(req.Context(), token)
	if errors.Is(err, sql.ErrNoRows) {
		return loginRequired
	}
	if err != nil {
		return err
	}
	user := "user:" + strconv.FormatInt(id, 10)
	return r.checkQuota(req.Context(), quota{user + ":minute", 10, 60}, quota{user + ":day", 100, 86400},
		quota{"read:minute", 120, 60}, quota{"read:day", 1000, 86400})
}

func (r *relay) checkQuota(ctx context.Context, buckets ...quota) error {
	wait, err := r.store.takeQuota(ctx, buckets...)
	if err != nil {
		return err
	}
	if wait > 0 {
		return &requestError{status: 429, message: "请求次数已达额度，请稍后重试", retryAfter: wait}
	}
	return nil
}

func validHandle(s string) bool {
	if len(s) != 43 {
		return false
	}
	_, err := base64.RawURLEncoding.Strict().DecodeString(s)
	return err == nil
}

func bearer(req *http.Request) string {
	values := req.Header.Values("Authorization")
	if len(values) != 1 || len(values[0]) != 50 || !strings.EqualFold(values[0][:7], "Bearer ") || !validHandle(values[0][7:]) {
		return ""
	}
	return values[0][7:]
}

func clientIP(req *http.Request) string {
	host, _, _ := net.SplitHostPort(req.RemoteAddr)
	peer, err := netip.ParseAddr(host)
	if err != nil {
		return "unknown"
	}
	if peer.Unmap().IsLoopback() {
		if forwarded, err := netip.ParseAddr(req.Header.Get("X-Real-IP")); err == nil && forwarded.Zone() == "" {
			return forwarded.Unmap().String()
		}
	}
	return peer.Unmap().String()
}

func parseBody(req *http.Request, allowEmpty bool, fields ...string) (map[string]json.RawMessage, error) {
	const maxBytes = 8192
	if req.ContentLength > maxBytes {
		return nil, badRequest
	}
	body, err := io.ReadAll(io.LimitReader(req.Body, maxBytes+1))
	if err != nil || len(body) > maxBytes || !utf8.Valid(body) {
		return nil, badRequest
	}
	if allowEmpty && len(body) == 0 {
		return nil, nil
	}
	decoder := json.NewDecoder(bytes.NewReader(body))
	if token, err := decoder.Token(); err != nil || token != json.Delim('{') {
		return nil, badRequest
	}
	values := make(map[string]json.RawMessage, len(fields))
	for decoder.More() {
		key, err := decoder.Token()
		field, ok := key.(string)
		if err != nil || !ok {
			return nil, badRequest
		}
		allowed := false
		for _, name := range fields {
			allowed = allowed || name == field
		}
		if !allowed || values[field] != nil {
			return nil, badRequest
		}
		var value json.RawMessage
		if err := decoder.Decode(&value); err != nil || bytes.Equal(value, []byte("null")) {
			return nil, badRequest
		}
		values[field] = value
	}
	if _, err := decoder.Token(); err != nil {
		return nil, badRequest
	}
	if _, err := decoder.Token(); err != io.EOF {
		return nil, badRequest
	}
	return values, nil
}

func run() error {
	appID, secret := strings.TrimSpace(os.Getenv("DANDAN_APP_ID")), strings.TrimSpace(os.Getenv("DANDAN_APP_SECRET"))
	githubID := strings.TrimSpace(os.Getenv("GITHUB_CLIENT_ID"))
	if appID == "" || secret == "" || githubID == "" {
		return errors.New("缺少 DANDAN_APP_ID、DANDAN_APP_SECRET 或 GITHUB_CLIENT_ID")
	}
	path := os.Getenv("LUNARIA_DB_PATH")
	if path == "" {
		path = "lunaria.db"
	}
	port := os.Getenv("LUNARIA_PORT")
	if port == "" {
		port = "19090"
	}
	if n, err := strconv.Atoi(port); err != nil || n < 1 || n > 65535 {
		return errors.New("LUNARIA_PORT 必须是 1 至 65535 的端口号")
	}
	store, err := openStore(path)
	if err != nil {
		return fmt.Errorf("初始化 SQLite: %w", err)
	}
	defer store.db.Close()
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	go func() {
		ticker := time.NewTicker(time.Hour)
		defer ticker.Stop()
		for {
			if err := store.purge(ctx); err != nil && !errors.Is(err, context.Canceled) {
				slog.Error("清理过期状态失败", "error_type", fmt.Sprintf("%T", err))
			}
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
			}
		}
	}()
	d := &relay{store: store, dandan: newDandanClient(appID, secret), github: newDeviceClient(githubID)}
	server := &http.Server{Addr: net.JoinHostPort("127.0.0.1", port), Handler: d.handler(), ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout: 8 * time.Second, WriteTimeout: 24 * time.Second, IdleTimeout: time.Minute, MaxHeaderBytes: 16 * 1024}
	done := make(chan error, 1)
	go func() { done <- server.ListenAndServe() }()
	slog.Info("Lunaria 弹幕服务启动", "address", server.Addr)
	select {
	case err := <-done:
		return err
	case <-ctx.Done():
		shutdown, cancel := context.WithTimeout(context.Background(), 25*time.Second)
		defer cancel()
		return server.Shutdown(shutdown)
	}
}

func main() {
	if err := run(); err != nil {
		slog.Error("Lunaria 弹幕服务退出", "error", err)
		os.Exit(1)
	}
}
