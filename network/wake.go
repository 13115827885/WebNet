package main

import (
	"encoding/binary"
	"encoding/hex"
	"errors"
	"io"
	"net"
	"net/netip"
	"strings"
	"time"
)

// The only network service here is a private tsnet listener. The sender
// cannot name a network address, choose a port or supply a UDP payload.
const wakePort = 8791

type wakeStatus struct {
	ID, Name, MAC string
	Count         int
}

type wakeRelay struct {
	handle   int
	key, lan string
	mac      [6]byte
	forward  func(string, [6]byte) error
	info     wakeStatus
	last     time.Time
}

var invalidMAC = errors.New("请输入有线网卡的 12 位 MAC 地址，例如 02-12-34-56-78-90。")
var invalidLAN = errors.New("需要已连接的局域网，请使用家庭 Wi-Fi 或有线网络。")
var sendFailed = errors.New("局域网唤醒包未能发出，请检查网卡及本地网络权限。")

func parseWakeMAC(raw string) (mac [6]byte, err error) {
	raw = strings.TrimSpace(raw)
	if len(raw) == 17 && (raw[2] == ':' || raw[2] == '-') {
		for i := 2; i < 17; i += 3 {
			if raw[i] != raw[2] {
				return mac, invalidMAC
			}
		}
		raw = strings.ReplaceAll(raw, raw[2:3], "")
	}
	if len(raw) != 12 {
		return mac, invalidMAC
	}
	_, err = hex.Decode(mac[:], []byte(raw))
	if err != nil || mac[0]&1 != 0 || mac == [6]byte{} {
		return mac, invalidMAC
	}
	return mac, nil
}
func formatMAC(mac [6]byte) string {
	return strings.ToUpper(net.HardwareAddr(mac[:]).String())
}

func magicFrame(mac [6]byte) []byte {
	packet := make([]byte, 6+16*6)
	for i := 0; i < 6; i++ {
		packet[i] = 0xff
	}
	for i := 6; i < len(packet); i += 6 {
		copy(packet[i:], mac[:])
	}
	return packet
}

// The CIDR comes from a local physical interface. Broadcast only to the
// directed broadcast address of a private, usable IPv4 subnet.
func wakeEndpoints(cidr string) (netip.Addr, netip.AddrPort, error) {
	var zero netip.AddrPort
	p, err := netip.ParsePrefix(cidr)
	src := p.Addr()
	if err != nil || !src.Is4() || !src.IsPrivate() || p.Bits() < 8 || p.Bits() > 30 {
		return src, zero, invalidLAN
	}
	base := p.Masked().Addr()
	b := src.As4()
	host := uint32(0xffffffff) >> p.Bits()
	binary.BigEndian.PutUint32(b[:], binary.BigEndian.Uint32(b[:])|host)
	dst := netip.AddrFrom4(b)
	if !base.IsPrivate() || !dst.IsPrivate() || src == base || src == dst {
		return src, zero, invalidLAN
	}
	return src, netip.AddrPortFrom(dst, 9), nil
}
func writeWake(source netip.Addr, dest netip.AddrPort, mac [6]byte) error {
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: source.AsSlice()})
	if err != nil {
		return sendFailed
	}
	defer conn.Close()
	if err := conn.SetWriteDeadline(time.Now().Add(time.Second)); err != nil {
		return sendFailed
	}
	packet := magicFrame(mac)
	if n, err := conn.WriteToUDPAddrPort(packet, dest); err != nil || n != len(packet) {
		return sendFailed
	}
	return nil
}
func broadcastWake(cidr string, mac [6]byte) error {
	source, dest, err := wakeEndpoints(cidr)
	if err != nil {
		return err
	}
	return writeWake(source, dest, mac)
}
func localWake(r request) (result, error) {
	mac, err := parseWakeMAC(r.MAC)
	if err != nil {
		return result{}, err
	}
	if r.Op == "wake-local" {
		if err := broadcastWake(r.LAN, mac); err != nil {
			return result{}, err
		}
	}
	return result{MAC: formatMAC(mac)}, nil
}

func (e *engine) startRelay(r request, forward func(string, [6]byte) error) (result, error) {
	if r.ID == "" || r.IP == "" || r.IP == r.Local {
		return result{}, stale
	}
	mac, err := parseWakeMAC(r.MAC)
	if err != nil {
		return result{}, err
	}
	if _, _, err = wakeEndpoints(r.LAN); err != nil {
		return result{}, err
	}
	d, key, err := e.resolve(r.IP, r.ID, r.Local)
	if err != nil {
		return result{}, err
	}
	r.Port = wakePort
	l, err := e.listenInternal(r)
	if err != nil {
		return result{}, err
	}
	info := wakeStatus{ID: d.ID, Name: d.HostName, MAC: formatMAC(mac)}
	w := &wakeRelay{handle: l.Handle, key: key, mac: mac, lan: r.LAN, forward: forward, info: info}
	e.mu.Lock()
	if e.stopped || e.relay != nil || e.listeners[l.Handle] == nil {
		e.mu.Unlock()
		e.close(l.Handle)
		return result{}, errors.New("唤醒转发已开启或网络已断开。")
	}
	e.relay = w
	e.mu.Unlock()
	go e.runRelay(w)
	return result{Relay: &info}, nil
}
func (e *engine) stopRelay() {
	e.mu.Lock()
	w := e.relay
	e.mu.Unlock()
	if w != nil {
		e.close(w.handle)
	}
}

func (e *engine) runRelay(w *wakeRelay) {
	defer e.close(w.handle)
	for {
		accepted, err := e.accept(w.handle)
		if err != nil {
			return
		}
		e.mu.Lock()
		p := e.pipes[accepted.Handle]
		l := e.listeners[w.handle]
		e.mu.Unlock()
		if p == nil || l == nil {
			return
		}
		if p.grantKey != w.key {
			e.close(accepted.Handle)
			return
		}
		p.SetDeadline(time.Now().Add(4 * time.Second))
		query, err := readWakeCommand(p, w.mac)
		if err != nil {
			io.WriteString(p, "WNNO")
		} else {
			_, key, check := e.resolve(p.remote.Address, l.allowed, l.local)
			if check != nil || key != w.key {
				e.close(accepted.Handle)
				return
			}
			reply := e.relayCommand(w, query)
			p.Write(reply)
		}
		e.close(accepted.Handle)
	}
}

// Only the explicitly named peer can ask which single target was paired.
// Sending includes that MAC again so a changed target requires confirmation.
func readWakeCommand(r io.Reader, allowed [6]byte) (bool, error) {
	var header [4]byte
	if _, err := io.ReadFull(r, header[:]); err != nil {
		return false, err
	}
	switch string(header[:]) {
	case "WNQ1":
		return true, nil
	case "WNW1":
		var requested [6]byte
		if _, err := io.ReadFull(r, requested[:]); err == nil && requested == allowed {
			return false, nil
		}
	}
	return false, invalidMAC
}
func (e *engine) relayCommand(w *wakeRelay, query bool) []byte {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.stopped || e.relay != w || e.listeners[w.handle] == nil {
		return []byte("WNNO")
	}
	if query {
		return append([]byte("WNID"), w.mac[:]...)
	}
	if time.Since(w.last) < 15*time.Second {
		return []byte("WAIT")
	}
	w.last = time.Now()
	if err := w.forward(w.lan, w.mac); err != nil {
		return []byte("FAIL")
	}
	w.info.Count++
	return []byte("WNOK")
}

func (e *engine) wakeRemote(r request) (result, error) {
	var msg []byte
	if r.Op == "wake-target" {
		msg = []byte("WNQ1")
	} else {
		mac, err := parseWakeMAC(r.MAC)
		if err != nil {
			return result{}, err
		}
		msg = append([]byte("WNW1"), mac[:]...)
	}
	r.Port = wakePort
	p, err := e.dial(r)
	if err != nil {
		return result{}, errors.New("无法连接转发设备。请核对对方是否在线并已专门为本机开启唤醒转发。")
	}
	defer p.Close()
	p.SetDeadline(time.Now().Add(6 * time.Second))
	if n, err := p.Write(msg); err != nil || n != len(msg) {
		return result{}, failed
	}
	var reply [4]byte
	if _, err := io.ReadFull(p, reply[:]); err != nil {
		return result{}, errors.New("转发端未响应，请核对允许的请求设备。")
	}
	switch string(reply[:]) {
	case "WNID":
		if r.Op != "wake-target" {
			return result{}, failed
		}
		var mac [6]byte
		if _, err := io.ReadFull(p, mac[:]); err != nil {
			return result{}, failed
		}
		normalized, err := parseWakeMAC(formatMAC(mac))
		if err != nil {
			return result{}, err
		}
		return result{MAC: formatMAC(normalized)}, nil
	case "WNOK":
		if r.Op == "wake-via" {
			return result{}, nil
		}
	case "WNNO":
		return result{}, errors.New("目标网卡与转发端的授权不符，请重新读取目标。")
	case "WAIT":
		return result{}, errors.New("请等待 15 秒后再试。")
	case "FAIL":
		return result{}, errors.New("转发设备未能发送唤醒包，请检查它的局域网连接。")
	}
	return result{}, failed
}
