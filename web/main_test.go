package main

import (
	"context"
	"errors"
	"path/filepath"
	"sync"
	"sync/atomic"
	"testing"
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
				token, _, err := s.grantDevice(ctx, handle, claim, 42)
				if err != nil {
					t.Error(err)
					return
				}
				if user, err := s.userID(ctx, token); err != nil || user != 42 {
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
