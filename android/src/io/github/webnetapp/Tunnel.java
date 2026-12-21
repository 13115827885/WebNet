package io.github.webnetapp;

import android.content.Context;
import android.net.*;
import java.net.*;
import java.io.IOException;

final class Tunnel {
    static final String TS="com.tailscale.ipn", RD="com.carriez.flutter_hbb", TWIG="com.twig.app";
    final Network network;
    final String local;
    final LinkProperties links;
    private Tunnel(Network network,LinkProperties links,String address) {this.network=network;this.links=links;local=address;}
    static Tunnel find(Context context) {
        ConnectivityManager cm=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n=cm.getActiveNetwork();
        if(n==null || context.getPackageManager().getLaunchIntentForPackage(TS)==null)return null;
        NetworkCapabilities caps=cm.getNetworkCapabilities(n);
        LinkProperties links=cm.getLinkProperties(n);
        if(caps==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || links==null)return null;
        // A carrier or another VPN can also use the CGNAT pool. Check the VPN
        // owner when Android exposes it, otherwise look for the Tailscale ULA
        // on that same link or its Quad100 resolver before offering file access.
        boolean known=false;
        if(android.os.Build.VERSION.SDK_INT>=30 && caps.getOwnerUid()>=0) {
            try {
                if(caps.getOwnerUid()!=context.getPackageManager().getPackageUid(TS,0))return null;
                known=true;
            }catch(android.content.pm.PackageManager.NameNotFoundException ignored){return null;}
        }
        String local=null;
        for(LinkAddress a:links.getLinkAddresses()) {
            String ip=a.getAddress().getHostAddress();
            if(local==null && DavClient.tailIP(ip))local=ip;
            if(ip!=null && ip.startsWith("fd7a:115c:a1e0:"))known=true;
        }
        for(InetAddress dns:links.getDnsServers())if("100.100.100.100".equals(dns.getHostAddress()))known=true;
        return local!=null && known?new Tunnel(n,links,local):null;
    }
    static Tunnel check(Context context,String peer)throws IOException {
        if(!DavClient.tailIP(peer))throw new IOException("请填写另一台设备的 Tailscale IPv4 地址。");
        Tunnel t=find(context);
        if(t==null)throw new IOException("请先打开 Tailscale 并连接到同一网络。");
        if(t.local.equals(peer))throw new IOException("请填写对方地址，不能使用本机 IP。");
        InetAddress address=InetAddress.getByName(peer);
        for(RouteInfo r:t.links.getRoutes())if(r.matches(address))return t;
        throw new IOException("当前 VPN 没有到该地址的路由。请核对设备 IP。");
    }
}
