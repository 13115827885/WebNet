package io.github.webnetapp;

import android.app.*;
import android.content.Intent;
import android.net.*;
import android.os.*;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;

// Optional one-session relay. It never starts on boot. The incoming request
// has no address, port, path or shell command, just a checked target MAC.
public final class WakeService extends Service {
    private static final String CHANNEL=NoticeUse.Channel.RELAY.id;
    private static final String STOP="io.github.webnetapp.STOP_WAKE";
    static volatile boolean active;
    static volatile String error;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private boolean watching;
    private String source,sourceAddress,localId,localIp,lan;
    private Network network;
    private ConnectivityManager connectivity;

    static String local(ConnectivityManager cm) throws IOException {
        Network current=cm.getActiveNetwork();
        if(current!=null) {
            NetworkCapabilities caps=cm.getNetworkCapabilities(current);
            LinkProperties properties=cm.getLinkProperties(current);
            if(caps!=null && properties!=null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
                for(LinkAddress item:properties.getLinkAddresses()){
                    InetAddress a=item.getAddress();
                    int bits=item.getPrefixLength();
                    if(a instanceof Inet4Address && a.isSiteLocalAddress() && bits>=8 && bits<=30)
                        return a.getHostAddress()+"/"+bits;
                }
            }
        }
        throw new IOException("本地唤醒需要连接家庭 Wi-Fi 或有线局域网。使用移动数据时可选择在线转发设备。");
    }

    private final ConnectivityManager.NetworkCallback changes=new ConnectivityManager.NetworkCallback(){
        @Override public void onAvailable(Network n){if(!n.equals(network))finish("本地网络已切换，已停止唤醒转发。");}
        @Override public void onLost(Network n){if(n.equals(network))finish("本地网络已断开，已停止唤醒转发。");}
        @Override public void onLinkPropertiesChanged(Network n,LinkProperties properties){
            if(!n.equals(network))return;
            try{if(!lan.equals(local(connectivity)))finish("局域网地址已变化，已停止唤醒转发。");}
            catch(Exception e){finish("局域网不可用，已停止唤醒转发。");}
        }
    };
    private void publish(){sendBroadcast(new Intent(ShareService.UPDATE).setPackage(getPackageName()));}
    private void finish(String reason){
        handler.post(()->{
            if(!stopped){error=reason;stopSelf();}
        });
    }
    private boolean paired(Mesh.State state){
        Mesh.Device allowed=state.byId(source);
        return state.self!=null && state.self.id.equals(localId) && state.self.ip.equals(localIp)
                && allowed!=null && allowed.ip.equals(sourceAddress);
    }
    private final Runnable verify=new Runnable(){
        @Override public void run(){
            if(stopped)return;
            Mesh.network.execute(()->{
                try {
                    if(stopped)return;
                    if(NotificationAccess.blocked(WakeService.this,NoticeUse.RELAY)!=null){
                        finish("通知已关闭，唤醒转发已停止。");return;
                    }
                    Mesh.State s=Mesh.refresh();
                    if(!paired(s) || !source.equals(s.relayId) || !network.equals(connectivity.getActiveNetwork())
                            || !lan.equals(local(connectivity)))throw new IOException();
                    if(!stopped)handler.postDelayed(this,5000);
                }catch(Exception e){finish("网络或设备身份变化，已停止唤醒转发。");}
            });
        }
    };
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null || STOP.equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        if(active)return START_NOT_STICKY;
        try {
            String mac=intent.getStringExtra("mac");
            source=intent.getStringExtra("source");sourceAddress=intent.getStringExtra("address");
            localId=intent.getStringExtra("localId");localIp=intent.getStringExtra("localIp");
            connectivity=getSystemService(ConnectivityManager.class);
            network=connectivity.getActiveNetwork();
            lan=local(connectivity);
            if(network==null || !lan.equals(intent.getStringExtra("lan")) || !paired(Mesh.state))
                throw new IOException("网络或设备已变更，请重新确认。");
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,NoticeUse.Channel.RELAY.title,NotificationManager.IMPORTANCE_LOW));
            if(NotificationAccess.blocked(this,NoticeUse.RELAY)!=null)
                throw new IOException("转发期间需要显示通知，未开启唤醒转发。");
            int opts=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent open=PendingIntent.getActivity(this,42,new Intent(this,MainActivity.class)
                .setAction("io.github.webnetapp.OPEN_WAKE").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),opts);
            PendingIntent stop=PendingIntent.getService(this,43,new Intent(this,WakeService.class).setAction(STOP),opts);
            Notification note=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notice)
                .setContentTitle("WebNet 正在转发唤醒请求").setContentText("仅允许已确认的设备唤醒一个目标。")
                .setContentIntent(open).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null,"停止转发",stop).build()).build();
            startForeground(42,note);
            error=null;active=true;
            connectivity.registerDefaultNetworkCallback(changes,handler);watching=true;
            Mesh.network.execute(()->{
                try {
                    if(stopped)return;
                    if(!paired(Mesh.refresh()))throw new IOException("设备身份已变化。");
                    Mesh.call("relay-start","Local",localIp,"ID",source,"IP",sourceAddress,"LAN",lan,"MAC",mac);
                    Mesh.refresh();
                    if(!stopped){handler.postDelayed(verify,5000);publish();}
                }catch(Exception e){finish("未能开启唤醒转发，请核对目标地址、网络及请求设备。");}
            });
        }catch(Exception e){
            error=e instanceof IOException?e.getMessage():"无法开启唤醒转发，请检查 Wi-Fi 和通知权限。";
            stopSelf();
        }
        return START_NOT_STICKY;
    }
    @Override public void onDestroy(){
        stopped=true;active=false;
        handler.removeCallbacksAndMessages(null);
        if(watching)try{connectivity.unregisterNetworkCallback(changes);}catch(Exception ignored){}
        Mesh.network.execute(()->{
            try{Mesh.call("relay-stop");Mesh.refresh();}catch(IOException ignored){}
            publish();
        });
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
