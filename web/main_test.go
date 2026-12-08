package main

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func TestDeviceGrantCanOnlyBeClaimedOnce(t *testing.T) {
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "lunaria.db")
	s, err := openStore(path)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { s.db.Close() })
	handle := randomHandle()
	if _, err := s.putDevice(ctx, handle, deviceChallenge{DeviceCode: "upstream-code", ExpiresIn: 60}); err != nil {
		t.Fatal(err)
	}

	var claims atomic.Int32
	var group sync.WaitGroup
	for range 8 {
		group.Go(func() {
			claim, err := s.claimDevice(ctx, handle)
			if errors.Is(err, errDeviceExpired) {
				return
			}
			if err != nil {
				t.Error(err)
			} else if claim.code != "" {
				claims.Add(1)
				token, expires, err := s.grantDevice(ctx, handle, claim, 42)
				if err != nil {
					t.Error(err)
					return
				}
				if days := (expires - time.Now().Unix() + 60) / 86400; days != 90 {
					t.Errorf("new session lifetime = %d days, want 90", days)
				}
				if user, err := s.useSession(ctx, token); err != nil || user != 42 {
					t.Errorf("authorization = %d, %v", user, err)
				}
			}
		})
	}
	group.Wait()
	if count := claims.Load(); count != 1 {
		t.Fatalf("obtained %d claims, want 1", count)
	}
	if _, err := s.claimDevice(ctx, handle); !errors.Is(err, errDeviceExpired) {
		t.Errorf("consumed authorization = %v", err)
	}
}

func TestRelayRenewsExistingSessionAndRejectsExpiredOrLoggedOutSessions(t *testing.T) {
	ctx := t.Context()
	path := filepath.Join(t.TempDir(), "lunaria.db")
	s, err := openStore(path)
	if err != nil {
		t.Fatal(err)
	}
	defer s.db.Close()
	active, expired := randomHandle(), randomHandle()
	now := time.Now().Unix()
	if _, err := s.db.ExecContext(ctx, `INSERT INTO sessions (token_hash, user_id, expires) VALUES (?, 42, ?), (?, 42, ?)`,
		handleHash(active), now+21*86400, handleHash(expired), now-60); err != nil {
		t.Fatal(err)
	}
	upstream := newDandanClient("test-app", "test-secret")
	upstream.client = upstreamFixture(t, func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"count":0,"comments":[]}`))
	})
	handler := (&relay{store: s, dandan: upstream}).handler()
	request := func(method, path, token string, want int) {
		t.Helper()
		req := httptest.NewRequest(method, api+path, nil)
		req.Header.Set("Authorization", "Bearer "+token)
		response := httptest.NewRecorder()
		handler.ServeHTTP(response, req)
		if response.Code != want {
			t.Fatalf("%s %s = %d, want %d: %s", method, path, response.Code, want, response.Body)
		}
	}
	request(http.MethodGet, "/comments/23", active, http.StatusOK)
	var renewed int64
	if err := s.db.QueryRowContext(ctx, `SELECT expires FROM sessions WHERE token_hash = ?`, handleHash(active)).Scan(&renewed); err != nil {
		t.Fatal(err)
	}
	if renewed < now+90*86400 || renewed > time.Now().Unix()+90*86400 {
		t.Fatalf("renewed expiration = %d, want 90 days from request", renewed)
	}
	if err := s.db.Close(); err != nil {
		t.Fatal(err)
	}
	reopened, err := openStore(path)
	if err != nil {
		t.Fatal(err)
	}
	defer reopened.db.Close()
	handler = (&relay{store: reopened, dandan: upstream}).handler()
	request(http.MethodGet, "/comments/23", expired, http.StatusUnauthorized)
	request(http.MethodGet, "/comments/23", active, http.StatusOK)
	request(http.MethodPost, "/auth/github/logout", active, http.StatusOK)
	request(http.MethodGet, "/comments/23", active, http.StatusUnauthorized)
}

func TestDeniedQuotaDoesNotDebitOtherBuckets(t *testing.T) {
	ctx := context.Background()
	s, err := openStore(filepath.Join(t.TempDir(), "lunaria.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer s.db.Close()
	user := quota{"user", 1, 60}
	global := quota{"global", 2, 60}
	if wait, err := s.takeQuota(ctx, user, global); err != nil || wait != 0 {
		t.Fatalf("first request = %ds, %v", wait, err)
	}
	if wait, err := s.takeQuota(ctx, user, global); err != nil || wait < 1 {
		t.Fatalf("over quota = %ds, %v", wait, err)
	}
	if wait, err := s.takeQuota(ctx, global); err != nil || wait != 0 {
		t.Fatalf("global allowance after denial = %ds, %v", wait, err)
	}
}
