package main

import (
	"compress/gzip"
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"sync/atomic"
	"testing"
	"time"
)

type fixtureTransport func(*http.Request) (*http.Response, error)

func (transport fixtureTransport) RoundTrip(request *http.Request) (*http.Response, error) {
	return transport(request)
}

func upstreamFixture(t *testing.T, handler http.HandlerFunc) *http.Client {
	t.Helper()
	server := httptest.NewServer(handler)
	t.Cleanup(server.Close)
	fixtureURL, err := url.Parse(server.URL)
	if err != nil {
		t.Fatal(err)
	}
	client := newUpstreamHTTPClient()
	transport := http.DefaultTransport.(*http.Transport).Clone()
	t.Cleanup(transport.CloseIdleConnections)
	client.Transport = fixtureTransport(func(request *http.Request) (*http.Response, error) {
		local := request.Clone(request.Context())
		local.URL.Scheme, local.URL.Host = fixtureURL.Scheme, fixtureURL.Host
		return transport.RoundTrip(local)
	})
	return client
}

func TestDandanCommentsRetriesAndFollowsOneAnonymousGzipDownload(t *testing.T) {
	var official, download atomic.Int32
	client := newDandanClient("test-app", "test-secret")
	client.client = upstreamFixture(t, func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/api/v2/comment/321":
			stamp := r.Header.Get("X-Timestamp")
			digest := sha256.Sum256([]byte("test-app" + stamp + "/api/v2/comment/321test-secret"))
			if r.Host != "api.dandanplay.net" || r.Header.Get("X-AppId") != "test-app" || stamp == "" ||
				r.Header.Get("X-Signature") != base64.StdEncoding.EncodeToString(digest[:]) {
				t.Error("official request must be valid and signed")
			}
			if r.URL.Query().Get("withRelated") != "true" || r.URL.Query().Get("chConvert") != "0" {
				t.Error("official request must include related comments without conversion")
			}
			if official.Add(1) == 1 {
				w.WriteHeader(http.StatusServiceUnavailable)
				return
			}
			http.Redirect(w, r, "https://cdn.example.org/comments?as=opaque", http.StatusFound)
		case "/comments":
			download.Add(1)
			if r.Host != "cdn.example.org" || r.Header.Get("X-AppId") != "" || r.Header.Get("X-Timestamp") != "" ||
				r.Header.Get("X-Signature") != "" || r.Header.Get("Authorization") != "" || r.URL.RawQuery != "as=opaque" {
				t.Error("CDN GET must preserve the destination and omit all credentials")
			}
			w.Header().Set("Content-Encoding", "gzip")
			z := gzip.NewWriter(w)
			_, _ = fmt.Fprint(z, `{"count":900,"comments":[{"p":"1,1,16777215","m":"test"}]}`)
			_ = z.Close()
		default:
			http.NotFound(w, r)
		}
	})
	result, err := client.comments(t.Context(), 321)
	if err != nil {
		t.Fatal(err)
	}
	data, err := json.Marshal(result)
	if err != nil || string(data) != `{"comments":[{"p":"1,1,16777215","m":"test"}],"count":1}` {
		t.Fatalf("unexpected normalized comments: %s (%v)", data, err)
	}
	if official.Load() != 2 || download.Load() != 1 {
		t.Fatalf("unexpected request counts: official=%d CDN=%d", official.Load(), download.Load())
	}
}

func TestDandanCommentsShareDeadlineWithResponseBody(t *testing.T) {
	client := newDandanClient("test-app", "test-secret")
	bodyStarted := make(chan struct{})
	bodyCanceled := make(chan struct{})
	client.client = upstreamFixture(t, func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/download" {
			http.Redirect(w, r, "https://cdn.example.org/download", http.StatusFound)
			return
		}
		_, _ = fmt.Fprint(w, `{"comments":[`)
		w.(http.Flusher).Flush()
		close(bodyStarted)
		<-r.Context().Done()
		close(bodyCanceled)
	})
	ctx, cancel := context.WithTimeout(t.Context(), 600*time.Millisecond)
	defer cancel()
	_, err := client.comments(ctx, 321)
	var failure *upstreamError
	if !errors.As(err, &failure) || failure.status != 504 {
		t.Fatalf("a stalled body must produce a gateway timeout, got %v", err)
	}
	select {
	case <-bodyStarted:
	default:
		t.Fatal("fixture never entered the CDN response body")
	}
	select {
	case <-bodyCanceled:
	case <-time.After(time.Second):
		t.Fatal("CDN request still active")
	}
}

func TestDandanRateLimitIsNotRetried(t *testing.T) {
	var hits atomic.Int32
	client := newDandanClient("test-app", "test-secret")
	client.client = upstreamFixture(t, func(w http.ResponseWriter, _ *http.Request) {
		hits.Add(1)
		w.Header().Set("Retry-After", "25")
		w.WriteHeader(http.StatusTooManyRequests)
	})
	_, err := client.comments(t.Context(), 321)
	var failure *upstreamError
	if !errors.As(err, &failure) || failure.status != 429 || failure.retryAfter != 25 || hits.Load() != 1 {
		t.Fatalf("invalid rate-limit result: failure=%+v hits=%d", failure, hits.Load())
	}
}

func TestDandanRedirectRejectsPrivateAndNonHTTPSDestinations(t *testing.T) {
	for _, location := range []string{
		"https://127.0.0.1/internal", "https://[::ffff:127.0.0.1]/internal", "https://100.100.100.200/metadata",
		"http://cdn.example.org/comments", "https://cdn.example.org:444/comments", "https://secret@cdn.example.org/comments",
	} {
		if dandanRedirect("https://api.dandanplay.net/", location) != "" {
			t.Errorf("accepted unsafe redirect %q", location)
		}
	}
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	_, port, err := net.SplitHostPort(listener.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	// A hostname can still resolve directly to a loopback listener.
	if connection, err := dialPublicIP(t.Context(), "tcp", net.JoinHostPort("localhost", port)); err == nil {
		connection.Close()
		t.Fatal("connected to a private resolved address")
	}
}

func TestGithubDeviceExchangeReturnsOnlyVerifiedAccount(t *testing.T) {
	client := newDeviceClient("test-client")
	client.client = upstreamFixture(t, func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/login/device/code":
			if r.Method != "POST" || r.PostFormValue("client_id") != "test-client" {
				t.Error("wrong device request")
			}
			_, _ = fmt.Fprint(w, `{"device_code":"private-device","user_code":"ABCD-0123","verification_uri":"https://github.com/login/device","expires_in":900}`)
		case "/login/oauth/access_token":
			if r.PostFormValue("grant_type") != githubDeviceGrant || r.PostFormValue("device_code") != "private-device" {
				t.Error("wrong device poll request")
			}
			_, _ = fmt.Fprint(w, `{"access_token":"private-token","token_type":"bearer"}`)
		case "/user":
			if r.Host != "api.github.com" || r.Header.Get("Authorization") != "Bearer private-token" {
				t.Error("token must be sent to the GitHub account endpoint")
			}
			_, _ = fmt.Fprint(w, `{"id":123,"login":"test-user"}`)
		default:
			http.NotFound(w, r)
		}
	})
	challenge, err := client.start(t.Context())
	if err != nil || challenge.Interval != 5 || challenge.UserCode != "ABCD-0123" || challenge.ExpiresIn != 900 {
		t.Fatalf("unexpected challenge result: %v", err)
	}
	result, err := client.poll(t.Context(), challenge.DeviceCode)
	if err != nil || result.UserID != 123 || result.UserName != "test-user" {
		t.Fatalf("unexpected authorized account: %+v (%v)", result, err)
	}
}
