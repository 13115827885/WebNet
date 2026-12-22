package main

import (
	"bufio"
	"fmt"
	"io"
	"net/http"
	"testing"
	"time"
)

// Use three real, isolated tsnet identities. A marker in an HTTP header
// must never substitute for a connection from the approved peer.
func TestDeviceFolderScope(t *testing.T) {
	if testing.Short() {
		t.Skip()
	}
	url := lab(t)
	phone := nodeForTest(t, url, "phone")
	pc := nodeForTest(t, url, "pc")
	other := nodeForTest(t, url, "other")
	local, selected := find(t, phone, "pc")
	pcLocal, remote := find(t, pc, "phone")
	otherLocal, otherRemote := find(t, other, "phone")
	find(t, phone, "other")
	req := request{ID: remote.ID, IP: remote.Address, Local: pcLocal.Address, Port: filePort, Path: "/", Auth: "WebNet-Device", List: true}
	wrongPort := req
	wrongPort.Port = 8080
	if _, err := pc.dav(wrongPort); err == nil || err.Error() != "路径或凭据无效。" {
		t.Fatal("device auth forwarded to third-party service")
	}
	l, err := phone.listen(request{Local: local.Address, ID: selected.ID, IP: selected.Address, Port: filePort})
	if err != nil {
		t.Fatal(err)
	}
	defer phone.close(l.Handle)
	seen := make(chan error, 1)
	go func() {
		in, err := phone.accept(l.Handle)
		if err != nil {
			seen <- err
			return
		}
		if in.Remote.ID != selected.ID || in.Remote.Trusted {
			seen <- fmt.Errorf("unexpected caller or trust")
			return
		}
		v, ok := pool.Load(in.Handle)
		if !ok {
			seen <- fmt.Errorf("closed pipe")
			return
		}
		p := v.(*pipe)
		p.SetDeadline(time.Now().Add(5 * time.Second))
		r, err := http.ReadRequest(bufio.NewReader(p))
		if err != nil || r.Header.Get("Authorization") != "WebNet-Device" || r.Method != "PROPFIND" {
			seen <- fmt.Errorf("bad request")
			return
		}
		_, err = io.WriteString(p, "HTTP/1.1 207 Multi-Status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
		seen <- err
	}()
	intruder := request{ID: otherRemote.ID, IP: otherRemote.Address, Local: otherLocal.Address, Port: filePort, Path: "/", Auth: req.Auth, List: true}
	if _, err := other.dav(intruder); err == nil {
		t.Fatal("other node could browse shared folder")
	}
	response, err := pc.dav(req)
	if err != nil || response.Code != 207 {
		t.Fatal("approved device could not connect", err)
	}
	pc.close(response.Handle)
	if err := <-seen; err != nil {
		t.Fatal(err)
	}
	if s, _ := phone.status(false); s.Peer[selected.ID].Trusted {
		t.Fatal("folder access granted control")
	}
}
