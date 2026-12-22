package io.github.webnetapp;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.net.Uri;
import java.security.SecureRandom;
import java.io.IOException;

public final class ShareService extends Service {
    static final String OPEN="io.github.webnetapp.OPEN_SHARE";
    static final String STOP="io.github.webnetapp.STOP";
    static final String UPDATE="io.github.webnetapp.UPDATE";
    static final String CHANNEL="webnet_sharing";
    static volatile String code,peer,ip,label,error;
    static volatile boolean direct;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private DavServer server;
    private Tunnel active;
    private String peerId;
    private volatile boolean stopped,starting;
    private final Runnable verify=new Runnable(){
        @Override public void run() {
            if(server==null)return;
            Mesh.network.execute(()->{
                try {
                    Mesh.refresh();
                    Tunnel now=Tunnel.check(peer,peerId);
                    NotificationManager manager=getSystemService(NotificationManager.class);
                    if(!active.network.equals(now.network) || !manager.areNotificationsEnabled() ||
                        manager.getNotificationChannel(CHANNEL).getImportance()==NotificationManager.IMPORTANCE_NONE)throw new IOException();
                    if(!stopped)handler.postDelayed(this,5000);
                }catch(Exception e){if(!stopped){error="网络、设备或通知权限变化，已停止共享。";stopSelf();}}
            });
        }
    };
    public IBinder onBind(Intent intent){return null;}
    private void changed() {sendBroadcast(new Intent(UPDATE).setPackage(getPackageName()));}
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        // Retain Android's start record for the URI grant until stop. Never
        // re-open a share from a system retry or a re-delivered intent.
        if(intent==null || STOP.equals(intent.getAction()) || (flags & (START_FLAG_REDELIVERY|START_FLAG_RETRY))!=0) {
            stopSelf(id);
            return START_NOT_STICKY;
        }
        if(server!=null || starting)return START_REDELIVER_INTENT;
        starting=true;
        error=null;
        try {
            Uri tree=intent.getData();
            peer=intent.getStringExtra("peer");label=intent.getStringExtra("label");
            peerId=intent.getStringExtra("peerId");
            active=Tunnel.check(peer,peerId);ip=active.local;
            if(!active.network.equals(intent.getStringExtra("network")))throw new IOException();
            final boolean byDevice=intent.getBooleanExtra("direct",false);
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"只读共享",NotificationManager.IMPORTANCE_LOW));
            if(!nm.areNotificationsEnabled() || nm.getNotificationChannel(CHANNEL).getImportance()==NotificationManager.IMPORTANCE_NONE)
                throw new IOException("请先在系统中允许只读共享通知。");
            Intent open=new Intent(this,MainActivity.class).setAction(OPEN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int opts=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent close=PendingIntent.getService(this,0,new Intent(this,ShareService.class).setAction(STOP),opts);
            Notification.Builder builder=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(R.drawable.notice).setContentTitle("WebNet 正在只读共享")
                .setContentText("仅允许 "+active.target.name+" 访问。点按管理共享。")
                .setContentIntent(PendingIntent.getActivity(this,1,open,opts))
                .addAction(new Notification.Action.Builder(null,"停止共享",close).build())
                .setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE);
            if(Build.VERSION.SDK_INT>=31)builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
            startForeground(17,builder.build());
            SecureRandom random=new SecureRandom();
            StringBuilder token=new StringBuilder();
            for(int i=0;i<12;i++)token.append("ABCDEFGHJKLMNPQRSTUVWXYZ23456789".charAt(random.nextInt(32)));
            TreeNode root=new TreeNode(getContentResolver(),tree);
            Mesh.network.execute(()->{
                try {
                    if(stopped)return;
                    Mesh.refresh();
                    if(!active.network.equals(Tunnel.check(peer,peerId).network) || stopped)throw new IOException();
                    Mesh.Listener listener=new Mesh.Listener(ip,active.target,8787);
                    handler.post(()->{
                        if(stopped){try{listener.close();}catch(Exception ignored){}return;}
                        try {
                            // A caller cannot self-assert identity using an HTTP header.
                            // Only a tsnet stream already pinned to this peer is eligible.
                            server=new DavServer(root,ip,peer,token.toString(),listener,s->{
                                if(!byDevice || stopped || !(s instanceof Mesh.SocketLink))return false;
                                Mesh.Device d=((Mesh.SocketLink)s).peer;
                                return d.id.equals(active.target.id) && d.ip.equals(active.target.ip);
                            });
                            direct=byDevice;
                            code=token.toString();
                            handler.postDelayed(verify,5000);
                            changed();
                        }catch(Exception e){
                            try{listener.close();}catch(Exception ignored){}
                            error="无法开启共享。";stopSelf();
                        }
                    });
                }catch(Exception e){if(!stopped){error="网络未就绪或设备已变化。";stopSelf();}}
            });
        } catch(Exception e) {
            error=e instanceof IOException && e.getMessage()!=null?e.getMessage():"无法开启共享，请检查网络、目录权限与端口 8787。";
            stopSelf();
        }
        return START_REDELIVER_INTENT;
    }
    @Override public void onDestroy(){
        stopped=true;
        handler.removeCallbacks(verify);
        if(server!=null)server.close();
        server=null;code=null;direct=false;peer=null;ip=null;label=null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        changed();
        super.onDestroy();
    }
}
