// WebNet's only network backend. The application owns a userspace node.
// Neither a host VPN nor a localhost TCP proxy participates in data transport.
package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"tailscale.com/client/local"
	"tailscale.com/ipn"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/tailcfg"
	"tailscale.com/tsnet"
	"tailscale.com/types/logger"
)

const filePort = 8787
const controlPort = 8790

// Only the small set of fields used in the UI crosses the FFI boundary.
// In particular, peer endpoints, node keys and login names are not exported.
type device struct {
	ID, HostName, DNSName, OS, Address, Route string
	TailscaleIPs                              []string
	Online, Trusted, ViewOnly                 bool
	user                                      string
}

type result struct {
	Error, BackendState, AuthURL, Probe string
	MAC                                 string
	Relay                               *wakeStatus
	Self, Remote                        *device
	Peer                                map[string]*device
	Handle, Code                        int
	Length                              int64
}

type request struct {
	Op, Dir, Name, ID, IP, Local, Path, Auth string
	LAN, MAC                                 string
	Handle, Port                             int
	List, ViewOnly                           bool
	Interactive                              bool
	Links                                    []link
	Gateway, Default                         string
}
type link struct {
	Name       string
	Index, MTU int
	Addresses  []string
}

type listener struct {
	net.Listener
	port           int
	local, allowed string
	key, ip        string
}

type pipe struct {
	net.Conn
	reader          io.Reader
	remote          *device
	grantKey        string
	incomingControl bool
	owner           int
	timeout         time.Duration
}

type engine struct {
	node      *tsnet.Server
	client    *local.Client
	mu        sync.Mutex
	stopped   bool
	pipes     map[int]*pipe
	listeners map[int]*listener
	trusted   map[string]bool
	state     string
	relay     *wakeRelay
}

var (
	runtimeMu    sync.Mutex
	current      *engine
	sequence     atomic.Uint32
	pool         sync.Map // handle -> *pipe. Handles are never reused on restart.
	notConnected = errors.New("请先连接 WebNet 网络。")
	stale        = errors.New("设备身份或网络状态已变化，请刷新后重试。")
	gone         = errors.New("连接已关闭。")
	failed       = errors.New("连接失败，请检查对方是否已打开 WebNet 并开启对应功能。")
)

func newEngine(s *tsnet.Server) (*engine, error) {
	if err := s.Start(); err != nil {
		return nil, errors.New("内置网络启动失败，请检查本机存储空间和网络。")
	}
	lc, err := s.LocalClient()
	if err != nil {
		s.Close()
		return nil, notConnected
	}
	e := &engine{node: s, client: lc, pipes: map[int]*pipe{}, listeners: map[int]*listener{},
		state: filepath.Join(s.Dir, "approved-devices.json"), trusted: map[string]bool{}}
	b, err := os.ReadFile(e.state)
	var grants map[string]bool
	if err == nil && json.Unmarshal(b, &grants) == nil && grants != nil {
		e.trusted = grants
	}
	return e, nil
}

// Auto-start must not silently register a replacement node when its data
// directory is missing, empty or unreadable. tsnet owns validation of the
// underlying state. Never copy identity material from another installation.
func canResume(dir string) bool {
	b, err := os.ReadFile(filepath.Join(dir, "tailscaled.state"))
	if err != nil {
		return false
	}
	var state map[ipn.StateKey]json.RawMessage
	return json.Unmarshal(b, &state) == nil && len(state[ipn.MachineKeyStateKey]) > 4
}

func start(r request) error {
	if current != nil {
		if r.Interactive {
			return current.reauthorize()
		}
		return nil
	}
	if !filepath.IsAbs(r.Dir) || r.Name == "" {
		return errors.New("无法创建本机设备。")
	}
	if !r.Interactive && !canResume(r.Dir) {
		return errors.New("未找到原有的设备身份。已暂停自动连接，请核对后手动登录。")
	}
	if err := os.MkdirAll(r.Dir, 0700); err != nil {
		return errors.New("无法打开网络数据目录。")
	}
	// Ignore service-account environment variables inherited from developer shells.
	for _, k := range []string{"TS_AUTHKEY", "TS_AUTH_KEY", "TS_CLIENT_ID", "TS_CLIENT_SECRET", "TS_ID_TOKEN", "TS_AUDIENCE", "TSNET_FORCE_LOGIN"} {
		os.Unsetenv(k)
	}
	log.SetOutput(io.Discard)
	srv := &tsnet.Server{Dir: r.Dir, Hostname: r.Name, ControlURL: ipn.DefaultControlURL, UserLogf: logger.Discard, Logf: logger.Discard}
	var err error
	current, err = newEngine(srv)
	return err
}

// tsnet starts interactive login at startup. If a running node later loses
// its authorization, polling Status alone need not produce a new login URL.
// Only ask again on an explicit user action, never on background refresh.
func (e *engine) reauthorize() error {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	s, err := e.client.StatusWithoutPeers(ctx)
	if err != nil {
		return notConnected
	}
	if s.BackendState != "NeedsLogin" || validLogin(s.AuthURL) {
		return nil
	}
	// A signed-out backend can also have a new, stopped profile. Reapply
	// this instance's tsnet configuration before opening the browser.
	prefs := ipn.NewPrefs()
	prefs.WantRunning = true
	prefs.ControlURL = e.node.ControlURL
	prefs.Hostname = e.node.Hostname
	if err := e.client.Start(ctx, ipn.Options{UpdatePrefs: prefs}); err != nil {
		return errors.New("无法恢复内置网络，请关闭 WebNet 后重新打开。")
	}
	s, err = e.client.StatusWithoutPeers(ctx)
	if err != nil {
		return notConnected
	}
	if s.BackendState != "NeedsLogin" || validLogin(s.AuthURL) {
		return nil
	}
	if err := e.client.StartLoginInteractive(ctx); err != nil {
		return errors.New("无法重新发起网页登录，请检查网络连接后重试。")
	}
	return nil
}

func (e *engine) shutdown(logout bool) error {
	e.mu.Lock()
	e.stopped = true
	e.relay = nil
	for id, l := range e.listeners {
		l.Close()
		delete(e.listeners, id)
	}
	for id := range e.pipes {
		e.removeLocked(id)
	}
	e.mu.Unlock()
	var err error
	if logout {
		if e.revoke("") != nil {
			err = errors.New("无法清除已信任的设备。")
		}
		ctx, cancel := context.WithTimeout(context.Background(), 6*time.Second)
		defer cancel()
		if e.client.Logout(ctx) != nil {
			err = errors.New("网络退出未完成，请检查网络后重试。")
		}
	}
	e.node.Close()
	return err
}

func convert(v *ipnstate.PeerStatus) *device {
	if v == nil || v.ID == "" || v.Expired {
		return nil
	}
	for _, addr := range v.TailscaleIPs {
		if !addr.Is4() || !netip.MustParsePrefix("100.64.0.0/10").Contains(addr) || addr.String() == "100.100.100.100" {
			continue
		}
		name := strings.TrimSpace(v.HostName)
		if name == "" {
			name = addr.String()
		}
		d := &device{ID: string(v.ID), HostName: name, DNSName: v.DNSName, OS: v.OS, Address: addr.String(),
			TailscaleIPs: []string{addr.String()}, Online: v.Online || v.Active, user: fmt.Sprint(uint64(v.UserID))}
		if v.Active && v.CurAddr != "" {
			d.Route = "直连"
		} else if v.Active && (v.Relay != "" || v.PeerRelay != "") {
			d.Route = "中继"
		}
		return d
	}
	return nil
}
func validLogin(raw string) bool {
	u, err := url.Parse(raw)
	return err == nil && u.Scheme == "https" && u.Host == "login.tailscale.com" && u.User == nil && strings.HasPrefix(u.Path, "/a/")
}

func (e *engine) status(login bool) (result, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	s, err := e.client.Status(ctx)
	if err != nil {
		return result{}, notConnected
	}
	res := result{BackendState: s.BackendState, Self: convert(s.Self), Peer: map[string]*device{}}
	if login && validLogin(s.AuthURL) {
		res.AuthURL = s.AuthURL
	}
	if res.Self == nil || s.BackendState != "Running" {
		return res, nil
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.stopped {
		return result{}, gone
	}
	for _, v := range s.Peer {
		if !v.InNetworkMap {
			continue
		}
		d := convert(v)
		if d == nil || d.ID == res.Self.ID {
			continue
		}
		e.applyTrustLocked(d, grantKey(res.Self, d))
		res.Peer[d.ID] = d
	}
	if e.relay != nil {
		info := e.relay.info
		res.Relay = &info
	}
	return res, nil
}

// A hostname or IP can change hands. A grant belongs to this exact pair of
// control-plane node IDs and user IDs. It never authorizes a file transfer.
func grantKey(self, remote *device) string {
	return self.ID + "/" + self.user + "/" + remote.user + "/" + remote.ID
}

func (e *engine) persistLocked(next map[string]bool) error {
	b, _ := json.Marshal(next)
	tmp := e.state + ".new"
	if os.WriteFile(tmp, b, 0600) != nil || os.Rename(tmp, e.state) != nil {
		os.Remove(tmp)
		return errors.New("无法保存设备信任设置。")
	}
	e.trusted = next
	return nil
}

// Presence means the user trusted this device. A false value is a saved
// viewing-only approval and cannot be promoted to gesture control implicitly.
func (e *engine) applyTrustLocked(d *device, key string) {
	full, ok := e.trusted[key]
	d.Trusted = ok
	d.ViewOnly = ok && !full
}
func (e *engine) grant(handle int, viewOnly bool) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	p := e.pipes[handle]
	if p == nil || !p.incomingControl || p.grantKey == "" {
		return gone
	}
	next := map[string]bool{}
	for k, v := range e.trusted {
		next[k] = v
	}
	next[p.grantKey] = !viewOnly
	return e.persistLocked(next)
}

func (e *engine) revoke(id string) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	for h, p := range e.pipes {
		if p.incomingControl && (id == "" || p.remote.ID == id) {
			e.removeLocked(h)
		}
	}
	next := map[string]bool{}
	for k, v := range e.trusted {
		if id != "" && !strings.HasSuffix(k, "/"+id) {
			next[k] = v
		}
	}
	if err := e.persistLocked(next); err != nil {
		e.trusted = map[string]bool{}
		if os.Remove(e.state) != nil {
			return err
		}
	}
	return nil
}

func (e *engine) resolve(addr, expected, localIP string) (*device, string, error) {
	s, err := e.status(false)
	if err != nil || s.Self == nil || s.Self.Address != localIP {
		return nil, "", stale
	}
	for _, d := range s.Peer {
		if d.Address == addr && (expected == "" || expected == d.ID) {
			return d, grantKey(s.Self, d), nil
		}
	}
	return nil, "", stale
}

func (e *engine) listen(r request) (result, error) {
	if (r.Port != filePort && r.Port != controlPort) || (r.Port == filePort && r.ID == "") {
		return result{}, stale
	}
	return e.listenInternal(r)
}

func (e *engine) listenInternal(r request) (result, error) {
	s, err := e.status(false)
	if err != nil || s.BackendState != "Running" || s.Self == nil || s.Self.Address != r.Local {
		return result{}, stale
	}
	if r.ID != "" && (s.Peer[r.ID] == nil || s.Peer[r.ID].Address != r.IP) {
		return result{}, stale
	}
	l, err := e.node.Listen("tcp", net.JoinHostPort(r.Local, fmt.Sprint(r.Port)))
	if err != nil {
		return result{}, errors.New("此功能已开启，或网络尚未就绪。")
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.stopped {
		l.Close()
		return result{}, gone
	}
	h := int(sequence.Add(1))
	entry := &listener{Listener: l, port: r.Port, local: r.Local, allowed: r.ID}
	if r.ID != "" {
		entry.key = grantKey(s.Self, s.Peer[r.ID])
		entry.ip = r.IP
	}
	e.listeners[h] = entry
	return result{Handle: h}, nil
}

func (e *engine) keep(p *pipe) (result, error) {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.stopped || len(e.pipes) >= 32 || (p.owner != 0 && e.listeners[p.owner] == nil) {
		p.Close()
		return result{}, gone
	}
	if p.reader == nil {
		p.reader = p.Conn
	}
	if p.incomingControl {
		e.applyTrustLocked(p.remote, p.grantKey)
	}
	h := int(sequence.Add(1))
	e.pipes[h] = p
	pool.Store(h, p)
	return result{Handle: h, Remote: p.remote}, nil
}

func (e *engine) accept(h int) (result, error) {
	e.mu.Lock()
	l := e.listeners[h]
	e.mu.Unlock()
	if l == nil {
		return result{}, gone
	}
	for {
		c, err := l.Accept()
		if err != nil {
			return result{}, gone
		}
		addr, _, err := net.SplitHostPort(c.RemoteAddr().String())
		if err != nil {
			c.Close()
			continue
		}
		d, k, err := e.resolve(addr, l.allowed, l.local)
		if err != nil || (l.allowed != "" && (k != l.key || addr != l.ip)) {
			c.Close()
			continue
		}
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		who, err := e.client.WhoIs(ctx, c.RemoteAddr().String())
		cancel()
		if err != nil || who == nil || who.Node == nil || string(who.Node.StableID) != d.ID || fmt.Sprint(uint64(who.Node.User)) != d.user {
			c.Close()
			continue
		}
		return e.keep(&pipe{Conn: c, owner: h, remote: d, grantKey: k, incomingControl: l.port == controlPort, timeout: 30 * time.Second})
	}
}

func (e *engine) dial(r request) (*pipe, error) {
	if r.ID == "" || r.Port < 1 || r.Port > 65535 {
		return nil, stale
	}
	d, k, err := e.resolve(r.IP, r.ID, r.Local)
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
	defer cancel()
	c, err := e.node.Dial(ctx, "tcp", net.JoinHostPort(d.Address, fmt.Sprint(r.Port)))
	if err != nil {
		return nil, failed
	}
	_, key, err := e.resolve(r.IP, r.ID, r.Local)
	if err != nil || key != k {
		c.Close()
		return nil, stale
	}
	timeout := 30 * time.Second
	if r.Port == controlPort {
		timeout = 90 * time.Second
	}
	return &pipe{Conn: c, remote: d, timeout: timeout}, nil
}

func (e *engine) removeLocked(h int) {
	if p := e.pipes[h]; p != nil {
		pool.Delete(h)
		delete(e.pipes, h)
		p.Close()
	}
}
func (e *engine) close(h int) {
	e.mu.Lock()
	defer e.mu.Unlock()
	if l := e.listeners[h]; l != nil {
		if e.relay != nil && e.relay.handle == h {
			e.relay = nil
		}
		l.Close()
		delete(e.listeners, h)
		for id, p := range e.pipes {
			if p.owner == h {
				e.removeLocked(id)
			}
		}
	}
	e.removeLocked(h)
}

// Report a real round trip without disclosing IP endpoints or DERP regions.
func (e *engine) probe(r request) (result, error) {
	if r.ID == "" {
		return result{}, stale
	}
	d, key, err := e.resolve(r.IP, r.ID, r.Local)
	if err != nil {
		return result{}, err
	}
	ip, err := netip.ParseAddr(d.Address)
	if err != nil {
		return result{}, stale
	}
	ctx, cancel := context.WithTimeout(context.Background(), 9*time.Second)
	defer cancel()
	var label string
	for i := 0; i < 3; i++ {
		attempt, stop := context.WithTimeout(ctx, 2500*time.Millisecond)
		pong, err := e.client.Ping(attempt, ip, tailcfg.PingDisco)
		stop()
		if err == nil && pong != nil && pong.Err == "" && pong.LatencySeconds >= 0 {
			route := "已连接"
			if pong.PeerRelay != "" || pong.DERPRegionID != 0 {
				route = "中继"
			} else if pong.Endpoint != "" {
				route = "直连"
				if ap, err := netip.ParseAddrPort(pong.Endpoint); err == nil {
					addr := ap.Addr().Unmap()
					if addr.IsGlobalUnicast() && !addr.IsPrivate() && !netip.MustParsePrefix("100.64.0.0/10").Contains(addr) {
						route = "公网直连"
					}
				}
			}
			label = fmt.Sprintf("%s  ·  %.0f ms", route, max(1.0, pong.LatencySeconds*1000))
			if pong.Endpoint != "" && pong.PeerRelay == "" {
				break
			}
		}
		if i != 2 {
			time.Sleep(320 * time.Millisecond)
		}
	}
	if label == "" {
		return result{}, errors.New("对方没有响应。请检查两端网络和设备在线状态。")
	}
	_, again, err := e.resolve(r.IP, r.ID, r.Local)
	if err != nil || again != key {
		return result{}, stale
	}
	return result{Probe: label}, nil
}

func (e *engine) run(r request) (result, error) {
	switch r.Op {
	case "probe":
		return e.probe(r)
	case "wake-target", "wake-via":
		return e.wakeRemote(r)
	case "relay-start":
		return e.startRelay(r, broadcastWake)
	case "relay-stop":
		e.stopRelay()
		return result{}, nil
	case "status", "login":
		return e.status(r.Op == "login")
	case "listen":
		return e.listen(r)
	case "accept":
		return e.accept(r.Handle)
	case "close":
		e.close(r.Handle)
		return result{}, nil
	case "grant":
		return result{}, e.grant(r.Handle, r.ViewOnly)
	case "revoke":
		return result{}, e.revoke(r.ID)
	case "dial":
		p, err := e.dial(r)
		if err != nil {
			return result{}, err
		}
		return e.keep(p)
	case "dav":
		return e.dav(r)
	}
	return result{}, errors.New("未知的网络操作。")
}

func dispatch(r request) (result, error) {
	if r.Op == "wake-local" || r.Op == "wake-check" {
		return localWake(r)
	}
	runtimeMu.Lock()
	switch r.Op {
	case "start":
		defer runtimeMu.Unlock()
		return result{}, start(r)
	case "links":
		defer runtimeMu.Unlock()
		updateLinks(r, current)
		return result{}, nil
	case "stop", "logout":
		defer runtimeMu.Unlock()
		if current == nil {
			return result{}, nil
		}
		e := current
		current = nil
		return result{}, e.shutdown(r.Op == "logout")
	}
	e := current
	runtimeMu.Unlock()
	if e == nil {
		if r.Op == "status" || r.Op == "close" || r.Op == "relay-stop" {
			return result{BackendState: "Stopped"}, nil
		}
		return result{}, notConnected
	}
	return e.run(r)
}

func main() {}
