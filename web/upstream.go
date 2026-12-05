package main

import (
	"bytes"
	"compress/gzip"
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"syscall"
	"time"
	"unicode"
)

const (
	dandanBudget      = 17 * time.Second
	deviceBudget      = 12 * time.Second
	connectBudget     = 5 * time.Second
	resultLimit       = 1 << 20
	commentLimit      = 16 * resultLimit
	deviceLimit       = 128 << 10
	githubVerifyURL   = "https://github.com/login/device"
	githubDeviceGrant = "urn:ietf:params:oauth:grant-type:device_code"
)

type upstreamError struct {
	status             int
	message            string
	retryAfter         int64
	deviceCodeConsumed bool
}

func (e *upstreamError) Error() string { return e.message }

func upstreamFailure(status int, message string) *upstreamError {
	return &upstreamError{status: status, message: message}
}

func newUpstreamHTTPClient() *http.Client {
	transport := http.DefaultTransport.(*http.Transport).Clone()
	transport.Proxy = nil
	transport.DialContext = dialPublicIP
	transport.TLSHandshakeTimeout = connectBudget
	transport.ResponseHeaderTimeout = 7 * time.Second
	transport.MaxIdleConnsPerHost = 8
	return &http.Client{
		Transport: transport,
		CheckRedirect: func(*http.Request, []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}
}

var reservedUpstreamNetworks = []netip.Prefix{
	netip.MustParsePrefix("0.0.0.0/8"), netip.MustParsePrefix("100.64.0.0/10"),
	netip.MustParsePrefix("192.0.0.0/24"), netip.MustParsePrefix("192.0.2.0/24"),
	netip.MustParsePrefix("198.18.0.0/15"), netip.MustParsePrefix("198.51.100.0/24"),
	netip.MustParsePrefix("203.0.113.0/24"), netip.MustParsePrefix("240.0.0.0/4"),
	netip.MustParsePrefix("2001::/32"), netip.MustParsePrefix("2001:db8::/32"),
	netip.MustParsePrefix("2002::/16"),
}

var globalIPv6Network = netip.MustParsePrefix("2000::/3")

func publicUpstreamIP(ip netip.Addr) bool {
	ip = ip.Unmap()
	if !ip.IsGlobalUnicast() || ip.IsPrivate() || (ip.Is6() && !globalIPv6Network.Contains(ip)) {
		return false
	}
	for _, network := range reservedUpstreamNetworks {
		if network.Contains(ip) {
			return false
		}
	}
	return true
}

func dialPublicIP(parent context.Context, network, address string) (net.Conn, error) {
	ctx, cancel := context.WithTimeout(parent, connectBudget)
	defer cancel()
	host, port, err := net.SplitHostPort(address)
	if err != nil {
		return nil, err
	}
	ips, err := net.DefaultResolver.LookupNetIP(ctx, "ip", strings.TrimSuffix(host, "."))
	if err != nil {
		return nil, err
	}
	dialer := net.Dialer{Timeout: connectBudget, KeepAlive: 30 * time.Second}
	if len(ips) > 1 {
		dialer.Timeout = 2 * time.Second
	}
	err = errors.New("upstream did not resolve to a public address")
	// Dial the validated address itself so a DNS change cannot bypass the redirect restriction.
	for _, ip := range ips {
		if !publicUpstreamIP(ip) {
			continue
		}
		var conn net.Conn
		conn, err = dialer.DialContext(ctx, network, net.JoinHostPort(ip.Unmap().String(), port))
		if err == nil {
			return conn, nil
		}
		if ctx.Err() != nil {
			break
		}
	}
	return nil, err
}

var errUpstreamBodyLimit = errors.New("upstream body limit exceeded")

func readUpstreamBody(response *http.Response, limit int64) ([]byte, error) {
	encoded := &io.LimitedReader{R: response.Body, N: limit + 1}
	var reader io.Reader = encoded
	switch strings.ToLower(strings.TrimSpace(response.Header.Get("Content-Encoding"))) {
	case "", "identity":
	case "gzip":
		uncompressed, err := gzip.NewReader(encoded)
		if err != nil {
			return nil, err
		}
		defer uncompressed.Close()
		reader = uncompressed
	default:
		return nil, errors.New("unsupported upstream encoding")
	}
	body, err := io.ReadAll(io.LimitReader(reader, limit+1))
	if int64(len(body)) > limit || encoded.N == 0 {
		return nil, errUpstreamBodyLimit
	}
	return body, err
}

func retryAfterSeconds(headers http.Header, fallback int64, gitHub bool) int64 {
	retry := headers.Get("Retry-After")
	delay, err := strconv.ParseUint(retry, 10, 63)
	seconds := int64(delay)
	if err != nil {
		when, dateErr := http.ParseTime(retry)
		if dateErr == nil {
			seconds = when.Unix() - time.Now().Unix()
		} else if retry == "" && gitHub && headers.Get("X-RateLimit-Remaining") == "0" {
			reset, resetErr := strconv.ParseInt(headers.Get("X-RateLimit-Reset"), 10, 64)
			if resetErr != nil {
				return fallback
			}
			seconds = max(0, reset) - time.Now().Unix()
		} else {
			return fallback
		}
	}
	return min(max(seconds, 1), 86_400)
}

func upstreamRequest(ctx context.Context, method, target, accept, encoding string, body io.Reader) (*http.Request, error) {
	request, err := http.NewRequestWithContext(ctx, method, target, body)
	if err != nil {
		return nil, err
	}
	request.Header.Set("Accept", accept)
	request.Header.Set("Accept-Encoding", encoding)
	request.Header.Set("User-Agent", "LunariaFiles")
	return request, nil
}

func upstreamTimeout(err error) bool {
	var networkError net.Error
	return errors.Is(err, context.DeadlineExceeded) || (errors.As(err, &networkError) && networkError.Timeout())
}

func temporaryUpstreamError(err error) bool {
	return upstreamTimeout(err) || errors.Is(err, io.ErrUnexpectedEOF) || errors.Is(err, io.EOF) ||
		errors.Is(err, syscall.ECONNRESET) || errors.Is(err, syscall.ECONNREFUSED) || errors.Is(err, syscall.EPIPE)
}

type dandanClient struct {
	client *http.Client
	origin string
	appID  string
	secret string
}

func newDandanClient(appID, secret string) *dandanClient {
	return &dandanClient{client: newUpstreamHTTPClient(), origin: "https://api.dandanplay.net", appID: appID, secret: secret}
}

type dandanCall struct {
	ctx     context.Context
	retried bool
}

type dandanResponse struct {
	status   int
	location string
	body     []byte
	failure  *upstreamError
	retry    bool
}

func (c *dandanClient) match(ctx context.Context, body matchRequest) (any, error) {
	ctx, cancel := context.WithTimeout(ctx, dandanBudget)
	defer cancel()
	body.MatchMode = "hashAndFileName"
	payload, err := json.Marshal(body)
	if err != nil {
		return nil, upstreamFailure(http.StatusBadRequest, "视频匹配参数无效")
	}
	return c.query(&dandanCall{ctx: ctx}, "/api/v2/match", payload)
}

func (c *dandanClient) search(ctx context.Context, anime, episode string) (any, error) {
	ctx, cancel := context.WithTimeout(ctx, dandanBudget)
	defer cancel()
	call := &dandanCall{ctx: ctx}
	query := url.Values{"anime": {anime}}
	if episode != "" {
		query.Set("episode", episode)
	}
	path := "/api/v2/search/episodes?" + query.Encode()
	result, err := c.query(call, path, nil)
	if err != nil {
		return nil, err
	}
	var animes []json.RawMessage
	if json.Unmarshal(result["animes"], &animes) == nil && animes != nil && len(animes) == 0 {
		return c.query(call, path+"&v2=true", nil)
	}
	return result, nil
}

func (c *dandanClient) query(call *dandanCall, path string, body []byte) (map[string]json.RawMessage, error) {
	response := c.send(call, c.origin+path, "origin", body, resultLimit)
	if response.failure != nil {
		return nil, response.failure
	}
	var result map[string]json.RawMessage
	if response.status != http.StatusOK || json.Unmarshal(response.body, &result) != nil ||
		!bytes.Equal(result["success"], []byte("true")) {
		return nil, invalidDandanResponse("origin")
	}
	if rawCode, exists := result["errorCode"]; exists {
		var code *float64
		if json.Unmarshal(rawCode, &code) != nil || code == nil || *code != 0 {
			return nil, invalidDandanResponse("origin")
		}
	}
	return result, nil
}

func (c *dandanClient) comments(ctx context.Context, episodeID int64) (any, error) {
	ctx, cancel := context.WithTimeout(ctx, dandanBudget)
	defer cancel()
	call := &dandanCall{ctx: ctx}
	origin := c.origin + "/api/v2/comment/" + strconv.FormatInt(episodeID, 10) + "?withRelated=true&chConvert=0"
	response := c.send(call, origin, "origin", nil, commentLimit)
	phase := "origin"
	if isUpstreamRedirect(response.status) {
		destination := dandanRedirect(origin, response.location)
		if destination == "" {
			return nil, invalidDandanResponse(phase)
		}
		phase = "cdn"
		response = c.send(call, destination, phase, nil, commentLimit)
	}
	if response.failure != nil {
		return nil, response.failure
	}
	var result struct {
		Count    json.RawMessage   `json:"count"`
		Comments []json.RawMessage `json:"comments"`
	}
	if response.status != http.StatusOK || json.Unmarshal(response.body, &result) != nil || len(result.Comments) > 100_000 {
		return nil, invalidDandanResponse(phase)
	}
	if result.Comments == nil {
		var count *float64
		if json.Unmarshal(result.Count, &count) != nil || count == nil || *count != 0 {
			return nil, invalidDandanResponse(phase)
		}
		result.Comments = []json.RawMessage{}
	}
	return map[string]any{"count": len(result.Comments), "comments": result.Comments}, nil
}

func dandanRedirect(origin, location string) string {
	if location == "" {
		return ""
	}
	base, err := url.Parse(origin)
	if err != nil {
		return ""
	}
	destination, err := base.Parse(location)
	if err != nil || destination.Scheme != "https" || destination.Hostname() == "" || destination.Opaque != "" ||
		destination.User != nil || destination.Fragment != "" || (destination.Port() != "" && destination.Port() != "443") {
		return ""
	}
	if ip, err := netip.ParseAddr(destination.Hostname()); err == nil && !publicUpstreamIP(ip) {
		return ""
	}
	return destination.String()
}

func isUpstreamRedirect(status int) bool {
	switch status {
	case 301, 302, 303, 307, 308:
		return true
	default:
		return false
	}
}

func (c *dandanClient) send(call *dandanCall, target, phase string, payload []byte, limit int64) dandanResponse {
	first := c.tryRequest(call.ctx, target, phase, payload, limit)
	deadline, _ := call.ctx.Deadline()
	if payload != nil || !first.retry || call.retried || time.Until(deadline) < 2100*time.Millisecond {
		return first
	}
	call.retried = true
	timer := time.NewTimer(100 * time.Millisecond)
	defer timer.Stop()
	select {
	case <-call.ctx.Done():
		return first
	case <-timer.C:
		return c.tryRequest(call.ctx, target, phase, nil, limit)
	}
}

func (c *dandanClient) tryRequest(ctx context.Context, target, phase string, payload []byte, limit int64) (out dandanResponse) {
	start := time.Now()
	result := "ok"
	defer func() {
		slog.Info("dandan upstream", "phase", phase, "http_status", out.status,
			"duration_ms", time.Since(start).Milliseconds(), "result", result)
	}()
	method := http.MethodGet
	var body io.Reader
	if payload != nil {
		method, body = http.MethodPost, bytes.NewReader(payload)
	}
	request, err := upstreamRequest(ctx, method, target, "application/json", "gzip", body)
	if err != nil {
		result = "invalid_request"
		return dandanResponse{failure: upstreamFailure(502, "弹弹play 服务返回了无效响应")}
	}
	if phase == "origin" {
		stamp := strconv.FormatInt(time.Now().Unix(), 10)
		signature := sha256.Sum256([]byte(c.appID + stamp + request.URL.Path + c.secret))
		request.Header.Set("X-AppId", c.appID)
		request.Header.Set("X-Timestamp", stamp)
		request.Header.Set("X-Signature", base64.StdEncoding.EncodeToString(signature[:]))
	}
	if payload != nil {
		request.Header.Set("Content-Type", "application/json; charset=utf-8")
	}
	response, err := c.client.Do(request)
	if err == nil {
		defer response.Body.Close()
		out.status = response.StatusCode
		switch {
		case isUpstreamRedirect(out.status):
			result, out.location = "redirect", response.Header.Get("Location")
			return out
		case out.status == http.StatusOK:
			out.body, err = readUpstreamBody(response, limit)
			if err == nil {
				return out
			}
		case out.status == http.StatusTooManyRequests:
			result = "rate_limited"
			out.failure = &upstreamError{status: 429, message: "弹弹play 调用额度暂时用尽", retryAfter: retryAfterSeconds(response.Header, 60, false)}
			return out
		case out.status == http.StatusUnauthorized || out.status == http.StatusForbidden:
			result, out.failure = "unauthorized", upstreamFailure(503, "弹弹play 暂未授权此应用使用该服务")
			return out
		case out.status == http.StatusNotFound:
			result, out.failure = "not_found", upstreamFailure(404, "弹弹play 未找到该资源")
			return out
		default:
			result, out.failure = "http_error", upstreamFailure(502, "弹弹play 服务返回了无效响应")
			out.retry = out.status >= 500 && out.status <= 599
			return out
		}
	}
	out.retry = temporaryUpstreamError(err)
	switch {
	case errors.Is(err, context.Canceled):
		result, out.failure = "canceled", upstreamFailure(503, "弹幕请求已中断")
	case upstreamTimeout(err):
		result, out.failure = "timeout", upstreamFailure(504, "弹弹play 服务响应超时")
	case errors.Is(err, errUpstreamBodyLimit):
		result, out.failure = "body_limit", upstreamFailure(502, "弹弹play 服务返回了无效响应")
	default:
		result, out.failure = "io_error", upstreamFailure(502, "无法读取弹弹play 服务响应")
	}
	return out
}

func invalidDandanResponse(phase string) *upstreamError {
	slog.Warn("invalid dandan upstream response", "phase", phase)
	return upstreamFailure(502, "弹弹play 服务返回了无效响应")
}

type deviceClient struct {
	client   *http.Client
	oauth    string
	api      string
	clientID string
}

type deviceChallenge struct {
	DeviceCode      string `json:"device_code"`
	UserCode        string `json:"user_code"`
	VerificationURI string `json:"verification_uri"`
	Interval        int64  `json:"interval"`
	ExpiresIn       int64  `json:"expires_in"`
}

type deviceResult struct {
	UserID     int64
	UserName   string
	SlowDown   bool
	RetryAfter int64
}

func newDeviceClient(clientID string) *deviceClient {
	return &deviceClient{client: newUpstreamHTTPClient(), oauth: "https://github.com", api: "https://api.github.com", clientID: clientID}
}

var githubUserCode = regexp.MustCompile(`^[A-Z0-9]{4}-[A-Z0-9]{4}$`)
var githubBearer = regexp.MustCompile(`^[A-Za-z0-9._~+/-]+=*$`)

func (c *deviceClient) start(ctx context.Context) (deviceChallenge, error) {
	ctx, cancel := context.WithTimeout(ctx, deviceBudget)
	defer cancel()
	form := url.Values{"client_id": {c.clientID}}
	var body struct {
		deviceChallenge
		Error string `json:"error"`
	}
	body.Interval = 5
	response, err := c.oauthRequest(ctx, "/login/device/code", form, &body)
	if err != nil {
		return deviceChallenge{}, err
	}
	if body.Error != "" {
		return deviceChallenge{}, githubOAuthError(body.Error)
	}
	if err := githubRequireOK(response.StatusCode); err != nil {
		return deviceChallenge{}, err
	}
	if !validUpstreamString(body.DeviceCode, 1024) || !githubUserCode.MatchString(body.UserCode) ||
		body.VerificationURI != githubVerifyURL || body.ExpiresIn > 86_400 || body.Interval <= 0 || body.Interval >= body.ExpiresIn {
		return deviceChallenge{}, invalidGithubResponse()
	}
	return body.deviceChallenge, nil
}

func (c *deviceClient) poll(ctx context.Context, code string) (deviceResult, error) {
	if !validUpstreamString(code, 1024) {
		return deviceResult{}, githubOAuthError("expired_token")
	}
	ctx, cancel := context.WithTimeout(ctx, deviceBudget)
	defer cancel()
	form := url.Values{"client_id": {c.clientID}, "device_code": {code}, "grant_type": {githubDeviceGrant}}
	var body struct {
		Error       string `json:"error"`
		Interval    *int64 `json:"interval"`
		AccessToken string `json:"access_token"`
		TokenType   string `json:"token_type"`
	}
	response, err := c.oauthRequest(ctx, "/login/oauth/access_token", form, &body)
	if err != nil {
		return deviceResult{}, err
	}
	switch body.Error {
	case "authorization_pending", "slow_down":
		interval := retryAfterSeconds(response.Header, 0, true)
		if body.Interval != nil {
			if *body.Interval < 1 || *body.Interval > 86_400 {
				return deviceResult{}, invalidGithubResponse()
			}
			interval = max(interval, *body.Interval)
		}
		return deviceResult{SlowDown: body.Error == "slow_down", RetryAfter: interval}, nil
	case "":
		if err := githubRequireOK(response.StatusCode); err != nil {
			return deviceResult{}, err
		}
	default:
		return deviceResult{}, githubOAuthError(body.Error)
	}
	result, failure := c.profile(ctx, body.AccessToken, body.TokenType)
	if failure != nil {
		failure.deviceCodeConsumed = true
		failure.message = "GitHub 已授权，但未能获取账号资料，请重新登录"
		return deviceResult{}, failure
	}
	return result, nil
}

func (c *deviceClient) profile(ctx context.Context, token, tokenType string) (deviceResult, *upstreamError) {
	if len(token) > 4096 || !githubBearer.MatchString(token) || !strings.EqualFold(tokenType, "bearer") {
		return deviceResult{}, invalidGithubResponse()
	}
	request, err := upstreamRequest(ctx, http.MethodGet, c.api+"/user", "application/vnd.github+json", "identity", nil)
	if err != nil {
		return deviceResult{}, invalidGithubResponse()
	}
	request.Header.Set("Authorization", "Bearer "+token)
	request.Header.Set("X-GitHub-Api-Version", "2026-03-10")
	var profile struct {
		ID    int64  `json:"id"`
		Login string `json:"login"`
	}
	response, failure := c.send(request, "profile", &profile)
	if failure != nil {
		return deviceResult{}, failure
	}
	if failure := githubRequireOK(response.StatusCode); failure != nil {
		return deviceResult{}, failure
	}
	if profile.ID <= 0 || !validUpstreamString(profile.Login, 128) {
		return deviceResult{}, invalidGithubResponse()
	}
	return deviceResult{UserID: profile.ID, UserName: profile.Login}, nil
}

func (c *deviceClient) oauthRequest(ctx context.Context, path string, form url.Values, body any) (*http.Response, *upstreamError) {
	request, err := upstreamRequest(ctx, http.MethodPost, c.oauth+path, "application/json", "identity", strings.NewReader(form.Encode()))
	if err != nil {
		return nil, invalidGithubResponse()
	}
	request.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	return c.send(request, "oauth", body)
}

func (c *deviceClient) send(request *http.Request, phase string, body any) (*http.Response, *upstreamError) {
	started := time.Now()
	status, result := 0, "ok"
	defer func() {
		slog.Info("github upstream", "phase", phase, "http_status", status,
			"duration_ms", time.Since(started).Milliseconds(), "result", result)
	}()
	response, err := c.client.Do(request)
	if err == nil {
		defer response.Body.Close()
		status = response.StatusCode
		switch {
		case status == 429 || (status == 403 && (response.Header.Get("Retry-After") != "" || response.Header.Get("X-RateLimit-Remaining") == "0")):
			result = "rate_limited"
			return nil, &upstreamError{status: 429, message: "GitHub 暂时限制登录请求，请稍后重试", retryAfter: retryAfterSeconds(response.Header, 60, true)}
		case status >= 500 || (status >= 300 && status < 400):
			result = "http_error"
			return nil, upstreamFailure(502, "无法连接 GitHub 登录服务")
		}
		if phase == "profile" && status != http.StatusOK {
			result = "http_error"
			return nil, githubRequireOK(status)
		}
		var raw []byte
		raw, err = readUpstreamBody(response, deviceLimit)
		if err == nil {
			if len(bytes.TrimSpace(raw)) == 0 || bytes.TrimSpace(raw)[0] != '{' || json.Unmarshal(raw, body) != nil {
				result = "invalid_body"
				return nil, invalidGithubResponse()
			}
			return response, nil
		}
	}
	switch {
	case errors.Is(err, context.Canceled):
		result = "canceled"
		return nil, upstreamFailure(503, "GitHub 登录请求已中断")
	case upstreamTimeout(err):
		result = "timeout"
		return nil, upstreamFailure(504, "GitHub 登录服务响应超时")
	default:
		result = "io_error"
		return nil, upstreamFailure(502, "无法连接 GitHub 登录服务")
	}
}

func validUpstreamString(value string, limit int) bool {
	return strings.TrimSpace(value) != "" && len(value) <= limit && strings.IndexFunc(value, unicode.IsControl) < 0
}

func githubRequireOK(status int) *upstreamError {
	switch status {
	case http.StatusOK:
		return nil
	case http.StatusUnauthorized, http.StatusForbidden:
		return upstreamFailure(503, "GitHub 未允许本次服务请求")
	default:
		return upstreamFailure(502, "无法连接 GitHub 登录服务")
	}
}

func githubOAuthError(code string) *upstreamError {
	switch code {
	case "access_denied":
		return upstreamFailure(403, "GitHub 授权已取消")
	case "expired_token", "token_expired", "incorrect_device_code":
		return upstreamFailure(410, "GitHub 设备授权码已失效，请重新登录")
	case "device_flow_disabled", "incorrect_client_credentials", "unauthorized_client", "invalid_client", "unsupported_grant_type":
		return upstreamFailure(503, "GitHub 未启用或未授权此应用的设备登录")
	default:
		return invalidGithubResponse()
	}
}

func invalidGithubResponse() *upstreamError {
	return upstreamFailure(502, "GitHub 登录服务返回了无效响应")
}
