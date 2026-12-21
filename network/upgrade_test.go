package main

import (
	"context"
	"os"
	"path/filepath"
	"testing"
	"time"

	"tailscale.com/tsnet"
	"tailscale.com/types/logger"
)

// A replacement executable must reopen the same node. Checking both the
// stable ID and the observer's peer list catches a silent second registration.
func TestUpgradeReopensSameNode(t *testing.T) {
	if testing.Short() {
		t.Skip()
	}
	url := lab(t)
	observer := nodeForTest(t, url, "observer")
	dir := t.TempDir()
	run := func(name string) device {
		t.Helper()
		s := &tsnet.Server{Dir: dir, Hostname: name, ControlURL: url, Logf: logger.Discard, UserLogf: logger.Discard}
		e, err := newEngine(s)
		if err != nil {
			t.Fatal(err)
		}
		defer e.shutdown(false)
		ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
		defer cancel()
		if _, err = s.Up(ctx); err != nil {
			t.Fatal(err)
		}
		state, err := e.status(false)
		if err != nil || state.Self == nil || state.BackendState != "Running" {
			t.Fatal("missing self", err)
		}
		_, seen := find(t, observer, name)
		if seen.ID != state.Self.ID {
			t.Fatal("observer did not see this node")
		}
		others, err := observer.status(false)
		if err != nil || len(others.Peer) != 1 {
			t.Fatal("unexpected extra registrations")
		}
		return *state.Self
	}
	original := run("webnet-machine")
	if !canResume(dir) {
		t.Fatal("valid persistent data not found")
	}
	for _, name := range []string{"webnet-machine", "webnet-renamed"} {
		upgraded := run(name)
		if original.ID != upgraded.ID || original.Address != upgraded.Address {
			t.Fatalf("identity changed after restart as %s", name)
		}
	}
}

func TestDontRegisterOnAutomaticStart(t *testing.T) {
	dir := t.TempDir()
	for _, contents := range []string{"", "{}", "broken"} {
		if contents != "" {
			if err := os.WriteFile(filepath.Join(dir, "tailscaled.state"), []byte(contents), 0600); err != nil {
				t.Fatal(err)
			}
		}
		if canResume(dir) {
			t.Fatal("should not start automatically with missing or empty state")
		}
	}
}
