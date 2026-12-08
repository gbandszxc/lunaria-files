package main

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"database/sql"
	"encoding/base64"
	"errors"
	"net/url"
	"path/filepath"
	"strings"
	"time"

	_ "modernc.org/sqlite"
)

type store struct{ db *sql.DB }

const sessionLifetime = 90 * 86400

func openStore(path string) (*store, error) {
	absolute, err := filepath.Abs(path)
	if err != nil {
		return nil, err
	}
	uri := url.URL{Scheme: "file", Path: "/" + strings.TrimPrefix(filepath.ToSlash(absolute), "/")}
	uri.RawQuery = "_pragma=busy_timeout(1000)&_pragma=journal_mode(WAL)"
	db, err := sql.Open("sqlite", uri.String())
	if err != nil {
		return nil, err
	}
	// One writer is enough for single-instance quota and device authorization.
	db.SetMaxOpenConns(1)
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_, err = db.ExecContext(ctx, `
		CREATE TABLE IF NOT EXISTS quotas (
			bucket TEXT PRIMARY KEY, used INTEGER NOT NULL, expires INTEGER NOT NULL
		);
		CREATE TABLE IF NOT EXISTS devices (
			handle_hash BLOB PRIMARY KEY, code TEXT NOT NULL, interval INTEGER NOT NULL,
			next_at INTEGER NOT NULL, expires INTEGER NOT NULL, owner TEXT, busy_until INTEGER NOT NULL DEFAULT 0
		);
		CREATE TABLE IF NOT EXISTS sessions (
			token_hash BLOB PRIMARY KEY, user_id INTEGER NOT NULL, expires INTEGER NOT NULL
		);`)
	if err != nil {
		db.Close()
		return nil, err
	}
	return &store{db}, nil
}

func (s *store) purge(ctx context.Context) error {
	_, err := s.db.ExecContext(ctx, `
		DELETE FROM quotas WHERE expires <= unixepoch();
		DELETE FROM devices WHERE expires <= unixepoch();
		DELETE FROM sessions WHERE expires <= unixepoch();`)
	return err
}

type quota struct {
	bucket          string
	limit, duration int64
}

func (s *store) takeQuota(ctx context.Context, buckets ...quota) (int64, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	now := time.Now().Unix()
	var wait int64
	for _, q := range buckets {
		var used, expiry int64
		err := tx.QueryRowContext(ctx, `SELECT used, expires FROM quotas WHERE bucket = ?`, q.bucket).Scan(&used, &expiry)
		if err != nil && !errors.Is(err, sql.ErrNoRows) {
			return 0, err
		}
		if used >= q.limit && expiry > now {
			wait = max(wait, expiry-now)
		}
	}
	if wait > 0 {
		return wait, nil
	}
	for _, q := range buckets {
		_, err := tx.ExecContext(ctx, `INSERT INTO quotas (bucket, used, expires) VALUES (?, 1, ?)
			ON CONFLICT(bucket) DO UPDATE SET
			used = CASE WHEN expires <= ? THEN 1 ELSE used + 1 END,
			expires = CASE WHEN expires <= ? THEN excluded.expires ELSE expires END`, q.bucket, now+q.duration, now, now)
		if err != nil {
			return 0, err
		}
	}
	return 0, tx.Commit()
}

func randomHandle() string {
	var bytes [32]byte
	rand.Read(bytes[:])
	return base64.RawURLEncoding.EncodeToString(bytes[:])
}

func handleHash(handle string) []byte {
	sum := sha256.Sum256([]byte(handle))
	return sum[:]
}

func (s *store) putDevice(ctx context.Context, handle string, d deviceChallenge) (int64, error) {
	now := time.Now().Unix()
	expires := now + d.ExpiresIn
	_, err := s.db.ExecContext(ctx, `INSERT INTO devices (handle_hash, code, interval, next_at, expires) VALUES (?, ?, ?, ?, ?)`,
		handleHash(handle), d.DeviceCode, d.Interval, now+d.Interval, expires)
	return expires, err
}

var errDeviceExpired = errors.New("device authorization expired")

type deviceClaim struct {
	code, owner string
	interval    int64
}

func (s *store) claimDevice(ctx context.Context, handle string) (deviceClaim, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return deviceClaim{}, err
	}
	defer tx.Rollback()
	now := time.Now().Unix()
	var next, busy int64
	var claim deviceClaim
	err = tx.QueryRowContext(ctx, `SELECT code, interval, next_at, busy_until FROM devices WHERE handle_hash = ? AND expires > ?`,
		handleHash(handle), now).Scan(&claim.code, &claim.interval, &next, &busy)
	if errors.Is(err, sql.ErrNoRows) {
		return deviceClaim{}, errDeviceExpired
	}
	if err != nil {
		return deviceClaim{}, err
	}
	if next > now || busy > now {
		return deviceClaim{interval: claim.interval}, nil
	}
	claim.owner = randomHandle()
	_, err = tx.ExecContext(ctx, `UPDATE devices SET owner = ?, busy_until = ? WHERE handle_hash = ?`, claim.owner, now+30, handleHash(handle))
	if err != nil {
		return deviceClaim{}, err
	}
	return claim, tx.Commit()
}

func (s *store) postponeDevice(ctx context.Context, handle string, claim deviceClaim, interval int64) error {
	now := time.Now().Unix()
	return checkClaim(s.db.ExecContext(ctx, `UPDATE devices SET interval = ?, next_at = ?, owner = NULL, busy_until = 0
		WHERE handle_hash = ? AND owner = ? AND expires > ?`, interval, now+interval, handleHash(handle), claim.owner, now))
}

func (s *store) cancelDevice(ctx context.Context, handle string, claim deviceClaim) error {
	return checkClaim(s.db.ExecContext(ctx, `DELETE FROM devices WHERE handle_hash = ? AND owner = ?`, handleHash(handle), claim.owner))
}

func (s *store) grantDevice(ctx context.Context, handle string, claim deviceClaim, userID int64) (string, int64, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return "", 0, err
	}
	defer tx.Rollback()
	now := time.Now().Unix()
	if err := checkClaim(tx.ExecContext(ctx, `DELETE FROM devices WHERE handle_hash = ? AND owner = ? AND expires > ?`,
		handleHash(handle), claim.owner, now)); err != nil {
		return "", 0, err
	}
	token := randomHandle()
	expires := now + sessionLifetime
	if _, err := tx.ExecContext(ctx, `INSERT INTO sessions (token_hash, user_id, expires) VALUES (?, ?, ?)`, handleHash(token), userID, expires); err != nil {
		return "", 0, err
	}
	return token, expires, tx.Commit()
}

func checkClaim(result sql.Result, err error) error {
	if err != nil {
		return err
	}
	rows, err := result.RowsAffected()
	if err == nil && rows == 0 {
		return errDeviceExpired
	}
	return err
}

func (s *store) useSession(ctx context.Context, token string) (int64, error) {
	hash := handleHash(token)
	var id, expires int64
	if err := s.db.QueryRowContext(ctx, `SELECT user_id, expires FROM sessions WHERE token_hash = ? AND expires > unixepoch()`, hash).Scan(&id, &expires); err != nil {
		return 0, err
	}
	// Renew at most once a day, including existing sessions issued with the old lifetime.
	if renewed := time.Now().Unix() + sessionLifetime; renewed-expires >= 86400 {
		if _, err := s.db.ExecContext(ctx, `UPDATE sessions SET expires = ? WHERE token_hash = ? AND expires = ? AND expires > unixepoch()`, renewed, hash, expires); err != nil {
			return 0, err
		}
	}
	return id, nil
}

func (s *store) logout(ctx context.Context, token string) error {
	return checkClaim(s.db.ExecContext(ctx, `DELETE FROM sessions WHERE token_hash = ? AND expires > unixepoch()`, handleHash(token)))
}
