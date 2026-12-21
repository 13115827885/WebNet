package main

import (
	"bytes"
	"errors"
	"io"
	"net"
	"net/netip"
	"sync/atomic"
	"testing"
	"time"
)

const fixtureMAC = "02:12:34:56:78:90"

func TestWakeFrame(t *testing.T) {
	for _, v := range []string{fixtureMAC, "02-12-34-56-78-90", "021234567890"} {
		mac, err := parseWakeMAC(v)
		if err != nil {
			t.Fatal(err)
		}
		packet := magicFrame(mac)
		if len(packet) != 102 || !bytes.Equal(packet[:6], bytes.Repeat([]byte{255}, 6)) ||
			!bytes.Equal(packet[6:], bytes.Repeat([]byte{2, 0x12, 0x34, 0x56, 0x78, 0x90}, 16)) {
			t.Fatal("malformed packet")
		}
	}
	for _, bad := range []string{"", "ff-ff-ff-ff-ff-ff", "00:00:00:00:00:00", "03:22:33:44:55:66",
		"badaddress", "01:00:5e:0a:0b:0c", "02:12:34:56:78:90:09:09", "02123456g890", "02:-1234567890"} {
		if _, err := parseWakeMAC(bad); err == nil {
			t.Errorf("invalid MAC accepted: %q", bad)
		}
	}
}

func TestWakeBroadcast(t *testing.T) {
	for cidr, want := range map[string]string{"192.168.1.34/24": "192.168.1.255:9",
		"10.1.9.251/23": "10.1.9.255:9", "172.17.1.1/30": "172.17.1.3:9"} {
		src, dst, err := wakeEndpoints(cidr)
		if err != nil || !src.IsPrivate() || dst.String() != want {
			t.Errorf("wrong LAN: %q %v %v", cidr, dst, err)
		}
	}
	for _, bad := range []string{"", "127.0.0.1/24", "172.16.1.3/8", "100.100.1.3/23", "192.168.1.0/24", "192.168.1.255/24",
		"192.168.1.33/31", "192.168.1.1/2", "10.10.0.1/32", "8.8.8.8/24", "169.254.1.1/16", "fc00::1/64"} {
		if _, _, err := wakeEndpoints(bad); err == nil {
			t.Errorf("accepted unsafe subnet %q", bad)
		}
	}
	// Exercise the UDP writer on loopback only. No real LAN wake is sent.
	loop := netip.MustParseAddr("127.0.0.1")
	l, err := net.ListenUDP("udp4", &net.UDPAddr{IP: loop.AsSlice()})
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	l.SetDeadline(time.Now().Add(3 * time.Second))
	mac, _ := parseWakeMAC(fixtureMAC)
	if err := writeWake(loop, l.LocalAddr().(*net.UDPAddr).AddrPort(), mac); err != nil {
		t.Fatal(err)
	}
	var got [103]byte
	n, err := l.Read(got[:])
	if err != nil || !bytes.Equal(got[:n], magicFrame(mac)) {
		t.Fatal("wire mismatch", n, err)
	}
}

func TestWakeRelay(t *testing.T) {
	if testing.Short() {
		t.Skip()
	}
	u := lab(t)
	sender := nodeForTest(t, u, "sender")
	relay := nodeForTest(t, u, "forwarder")
	second := nodeForTest(t, u, "other")
	s, host := find(t, sender, "forwarder")
	other, otherHost := find(t, second, "forwarder")
	middle, caller := find(t, relay, "sender")
	find(t, relay, "other")
	route := request{Local: s.Address, ID: host.ID, IP: host.Address, MAC: fixtureMAC, Op: "wake-via"}
	setup := request{Local: middle.Address, ID: caller.ID, IP: caller.Address, MAC: fixtureMAC, LAN: "192.168.22.30/24"}
	var calls atomic.Int32
	forward := func(lan string, mac [6]byte) error {
		if lan != setup.LAN || mac != [6]byte{2, 0x12, 0x34, 0x56, 0x78, 0x90} {
			return errors.New("unexpected destination")
		}
		calls.Add(1)
		return nil
	}
	if v, _ := relay.status(false); v.Relay != nil {
		t.Fatal("enabled by default")
	}
	if _, err := relay.startRelay(request{Local: setup.Local, LAN: setup.LAN, MAC: fixtureMAC}, forward); err == nil {
		t.Fatal("unbound relay")
	}
	if _, err := relay.startRelay(setup, forward); err != nil {
		t.Fatal(err)
	}
	defer relay.stopRelay()
	if _, err := relay.startRelay(setup, forward); err == nil {
		t.Fatal("two relays allowed")
	}
	if _, err := relay.run(request{Op: "listen", Port: wakePort, Local: setup.Local, ID: caller.ID, IP: caller.Address}); err == nil {
		t.Fatal("raw access to relay listener")
	}
	attacker := request{Local: other.Address, ID: otherHost.ID, IP: otherHost.Address, Op: "wake-via", MAC: fixtureMAC}
	if _, err := second.run(attacker); err == nil {
		t.Fatal("unapproved peer sent a wake")
	}
	query := route
	query.Op = "wake-target"
	if info, err := sender.run(query); err != nil || info.MAC != fixtureMAC {
		t.Fatal("could not verify relay target", err)
	}
	mismatch := route
	mismatch.MAC = "02:22:33:44:55:66"
	if _, err := sender.run(mismatch); err == nil {
		t.Fatal("wrong destination")
	}
	if calls.Load() != 0 {
		t.Fatal("unexpected datagram")
	}
	if _, err := sender.run(route); err != nil {
		t.Fatal(err)
	}
	if _, err := sender.run(route); err == nil {
		t.Fatal("missing cooldown")
	}
	check, err := relay.status(false)
	if err != nil || check.Relay == nil || check.Relay.Count != 1 || calls.Load() != 1 {
		t.Fatal("unexpected forwarded count")
	}
	if caller.Trusted || check.Peer[caller.ID].Trusted {
		t.Fatal("wake also authorized remote control")
	}
	relay.stopRelay()
	if v, _ := relay.status(false); v.Relay != nil {
		t.Fatal("relay still active")
	}
	if _, err := sender.run(query); err == nil {
		t.Fatal("relay still answering")
	}
	if calls.Load() != 1 {
		t.Fatal("unexpected extra sends")
	}
}

func TestWakeRejectsInvalidMessage(t *testing.T) {
	mac, _ := parseWakeMAC(fixtureMAC)
	for _, s := range []string{"", "WNW1", "garbage", "POST / ", "WNW1aaaaaa"} {
		if _, err := readWakeCommand(bytes.NewBufferString(s), mac); err == nil {
			t.Fatal("malformed wake accepted", s)
		}
	}
	if q, err := readWakeCommand(io.LimitReader(bytes.NewReader([]byte("WNQ1")), 4), mac); !q || err != nil {
		t.Fatal("query rejected")
	}
}
