package main

import (
	"net"
	"sync"
	"tailscale.com/net/netmon"
)

// On current Android releases an ordinary app cannot enumerate netlink
// interfaces. Use the active LinkProperties and NetworkInterface information
// supplied by Android instead. Nothing is routed through a system VPN.
var (
	linksMu    sync.Mutex
	interfaces []netmon.Interface
)

func init() {
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) {
		linksMu.Lock()
		defer linksMu.Unlock()
		return append([]netmon.Interface{}, interfaces...), nil
	})
}
func updateLinks(r request, e *engine) {
	var list []netmon.Interface
	for _, l := range r.Links {
		flags := net.FlagUp | net.FlagRunning | net.FlagMulticast
		if l.Name == "lo" {
			flags |= net.FlagLoopback
		}
		i := netmon.Interface{Interface: &net.Interface{Name: l.Name, Index: l.Index, MTU: l.MTU, Flags: flags}, AltAddrs: []net.Addr{}}
		for _, a := range l.Addresses {
			ip, subnet, err := net.ParseCIDR(a)
			if err == nil {
				subnet.IP = ip
				i.AltAddrs = append(i.AltAddrs, subnet)
			}
		}
		list = append(list, i)
	}
	linksMu.Lock()
	interfaces = list
	linksMu.Unlock()
	netmon.UpdateLastKnownDefaultRouteInterface(r.Default)
	netmon.UpdateLastKnownDefaultGateway(r.Gateway)
	if e != nil {
		if mon, ok := e.node.Sys().NetMon.GetOK(); ok {
			mon.InjectEvent()
		}
	}
}
