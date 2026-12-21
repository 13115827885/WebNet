package main

import (
	"bufio"
	"context"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"

	"tailscale.com/net/netns"
	"tailscale.com/tailcfg"
	"tailscale.com/tsnet"
	"tailscale.com/tstest/integration"
	"tailscale.com/tstest/integration/testcontrol"
	"tailscale.com/types/logger"
)

func TestLoginOrigins(t *testing.T) {
	if !validLogin("https://login.tailscale.com/a/sample") {
		t.Fatal("official URL")
	}
	for _, u := range []string{"http://login.tailscale.com/a/sample", "https://login.tailscale.com.invalid/a/sample", "https://user@login.tailscale.com/a/sample", "https://login.tailscale.com/other"} {
		if validLogin(u) {
			t.Fatal("untrusted URL accepted")
		}
	}
}

func TestReauthorizeExistingNode(t *testing.T) {
	if testing.Short() {
		t.Skip()
	}
	n := nodeForTest(t, lab(t), "desktop")
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	initial, err := n.status(false)
	if err != nil || initial.BackendState != "Running" {
		t.Fatal("test node didn't start")
	}
	if err := n.reauthorize(); err != nil {
		t.Fatal(err)
	}
	if after, err := n.status(false); err != nil || after.BackendState != "Running" || after.Self.ID != initial.Self.ID {
		t.Fatal("interactive retry disturbed a healthy session")
	}
	if err := n.client.Logout(ctx); err != nil {
		t.Fatal(err)
	}
	s, err := n.status(false)
	if err != nil || s.BackendState != "NeedsLogin" || s.AuthURL != "" || len(s.Peer) != 0 {
		t.Fatalf("unexpected logged out state %q: %v", s.BackendState, err)
	}
	if err := n.reauthorize(); err != nil {
		t.Fatal(err)
	}
	if _, err := n.node.Up(ctx); err != nil {
		t.Fatal("same node could not start an interactive login", err)
	}
}
func TestGrantScope(t *testing.T) {
	a := &device{ID: "first", user: "one"}
	b := &device{ID: "second", user: "two", HostName: "mobile", Address: "100.80.1.1"}
	key := grantKey(a, b)
	b.HostName = "new"
	b.Address = "100.80.1.2"
	if key != grantKey(a, b) {
		t.Fatal("rename or move changed identity")
	}
	b.ID = "third"
	if key == grantKey(a, b) {
		t.Fatal("address reuse inherited approval")
	}
	b.ID = "second"
	b.user = "other"
	if key == grantKey(a, b) {
		t.Fatal("account change inherited approval")
	}
	b.user = "two"
	a.ID = "new"
	if key == grantKey(a, b) {
		t.Fatal("different local node inherited approval")
	}
}

func lab(t *testing.T) string {
	t.Helper()
	netns.SetEnabled(false)
	t.Cleanup(func() { netns.SetEnabled(true) })
	control := &testcontrol.Server{
		DERPMap:        integration.RunDERPAndSTUN(t, logger.Discard, "127.0.0.1"),
		DNSConfig:      &tailcfg.DNSConfig{Proxied: true},
		MagicDNSDomain: "test.invalid", Logf: logger.Discard,
	}
	control.HTTPTestServer = httptest.NewUnstartedServer(control)
	control.HTTPTestServer.Start()
	t.Cleanup(control.HTTPTestServer.Close)
	return control.HTTPTestServer.URL
}
func nodeForTest(t *testing.T, url, name string) *engine {
	t.Helper()
	s := &tsnet.Server{Dir: t.TempDir(), Hostname: name, ControlURL: url, UserLogf: logger.Discard, Logf: logger.Discard}
	e, err := newEngine(s)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { e.shutdown(false) })
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	if _, err := s.Up(ctx); err != nil {
		t.Fatal(err)
	}
	return e
}
func find(t *testing.T, e *engine, peer string) (*device, *device) {
	t.Helper()
	limit := time.Now().Add(10 * time.Second)
	for time.Now().Before(limit) {
		s, err := e.status(false)
		if err != nil {
			t.Fatal(err)
		}
		for _, p := range s.Peer {
			if p.HostName == peer {
				return s.Self, p
			}
		}
		time.Sleep(100 * time.Millisecond)
	}
	t.Fatal("missing peer", peer)
	return nil, nil
}
func openPair(t *testing.T, server, client *engine, l int, r request) (result, result) {
	t.Helper()
	type pending struct {
		res result
		err error
	}
	ch := make(chan pending, 1)
	go func() { v, err := server.accept(l); ch <- pending{v, err} }()
	out, err := client.run(r)
	if err != nil {
		t.Fatal(err)
	}
	select {
	case in := <-ch:
		if in.err != nil {
			t.Fatal(in.err)
		}
		return in.res, out
	case <-time.After(8 * time.Second):
		t.Fatal("timed out waiting for verified peer")
	}
	return result{}, result{}
}
func lookup(t *testing.T, h int) *pipe {
	t.Helper()
	v, ok := pool.Load(h)
	if !ok {
		t.Fatal("stream not present")
	}
	p := v.(*pipe)
	p.SetDeadline(time.Now().Add(8 * time.Second))
	return p
}

func TestPrivateNetwork(t *testing.T) {
	if testing.Short() {
		t.Skip()
	}
	url := lab(t)
	a := nodeForTest(t, url, "desktop")
	b := nodeForTest(t, url, "mobile")
	local, remote := find(t, a, "mobile")
	phone, desktop := find(t, b, "desktop")
	if local.ID != desktop.ID || phone.ID != remote.ID {
		t.Fatal("bad identity")
	}
	dial := request{Op: "dial", ID: desktop.ID, IP: desktop.Address, Local: phone.Address, Port: controlPort}
	probe := dial
	probe.Op = "probe"
	if res, err := b.run(probe); err != nil || res.Probe == "" {
		t.Fatal("No round trip", err)
	}
	wrong := dial
	wrong.ID = "not-the-same-device"
	if _, err := b.run(wrong); err == nil {
		t.Fatal("allowed wrong device")
	}
	l, err := a.listen(request{Local: local.Address, Port: controlPort})
	if err != nil {
		t.Fatal(err)
	}
	in, out := openPair(t, a, b, l.Handle, dial)
	if in.Remote.ID != phone.ID || in.Remote.Trusted {
		t.Fatal("first connection must prompt")
	}
	if err := b.grant(out.Handle, false); err == nil {
		t.Fatal("controller granted itself access")
	}
	if err := a.grant(in.Handle, true); err != nil {
		t.Fatal(err)
	}
	a.close(in.Handle)
	b.close(out.Handle)
	in, out = openPair(t, a, b, l.Handle, dial)
	if !in.Remote.Trusted || !in.Remote.ViewOnly {
		t.Fatal("viewing approval was lost or promoted to input")
	}
	if err := a.grant(in.Handle, false); err != nil {
		t.Fatal(err)
	}
	if data, err := os.ReadFile(filepath.Join(a.node.Dir, "approved-devices.json")); err != nil || len(data) < 3 {
		t.Fatal("grant not saved")
	}
	a.close(in.Handle)
	b.close(out.Handle)
	in, out = openPair(t, a, b, l.Handle, dial)
	if !in.Remote.Trusted || in.Remote.ViewOnly {
		t.Fatal("approval missing")
	}
	if _, err := lookup(t, out.Handle).Write([]byte("signal")); err != nil {
		t.Fatal(err)
	}
	buf := make([]byte, 6)
	if _, err := io.ReadFull(lookup(t, in.Handle), buf); err != nil || string(buf) != "signal" {
		t.Fatal("remote stream", err)
	}
	if err := a.revoke(phone.ID); err != nil {
		t.Fatal(err)
	}
	if _, ok := pool.Load(in.Handle); ok {
		t.Fatal("revoke did not terminate session")
	}
	b.close(out.Handle)
	in, out = openPair(t, a, b, l.Handle, dial)
	if in.Remote.Trusted {
		t.Fatal("revocation did not take effect")
	}
	a.close(l.Handle)
	b.close(out.Handle)
	if _, ok := pool.Load(in.Handle); ok {
		t.Fatal("listener shutdown left stream open")
	}
	for _, pair := range []struct {
		server, client *engine
		self, peer     *device
	}{{a, b, local, phone}, {b, a, phone, local}} {
		s, c := pair.server, pair.client
		l, err := s.listen(request{Local: pair.self.Address, ID: pair.peer.ID, IP: pair.peer.Address, Port: filePort})
		if err != nil {
			t.Fatal(err)
		}
		ch := make(chan error, 1)
		go func() {
			in, err := s.accept(l.Handle)
			if err != nil {
				ch <- err
				return
			}
			if s.grant(in.Handle, false) == nil {
				ch <- fmt.Errorf("file stream granted remote access")
				return
			}
			v, _ := pool.Load(in.Handle)
			p := v.(*pipe)
			p.SetDeadline(time.Now().Add(6 * time.Second))
			req, err := http.ReadRequest(bufio.NewReader(p))
			if err != nil || req.Method != "PROPFIND" || req.Header.Get("Depth") != "1" || req.Header.Get("Authorization") != "Basic fixture" {
				ch <- fmt.Errorf("DAV headers: %v", err)
				return
			}
			_, err = io.WriteString(p, "HTTP/1.1 207 Multi-Status\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello")
			ch <- err
		}()
		res, err := c.dav(request{ID: pair.self.ID, Local: pair.peer.Address, IP: pair.self.Address, Port: filePort, Path: "/", Auth: "Basic fixture", List: true})
		if err != nil || res.Code != 207 {
			t.Fatal("DAV", err)
		}
		data, err := io.ReadAll(lookup(t, res.Handle).reader)
		if err != nil || string(data) != "hello" {
			t.Fatal("payload", err)
		}
		if err := <-ch; err != nil {
			t.Fatal(err)
		}
		s.close(l.Handle)
		c.close(res.Handle)
	}
}

// Keep a net.Conn assertion here so the tests check that our transfer handles
// preserve deadlines, addresses, cancellation and concurrent reads/writes.
var _ net.Conn = (*pipe)(nil)
