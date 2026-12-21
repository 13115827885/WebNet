package io.github.webnetapp;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.net.Uri;
import java.security.SecureRandom;
import java.io.IOException;

public final class ShareService extends Service {
    static final String STOP="io.github.webnetapp.STOP";
    static final String UPDATE="io.github.webnetapp.UPDATE";
    static final String CHANNEL="webnet_sharing";
    static volatile String code,peer,ip,label,error;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private DavServer server;
    private Tunnel active;
    private final Runnable verify=new Runnable(){
        @Override public void run() {
            if(server==null)return;
            try {
                Tunnel now=Tunnel.check(ShareService.this,peer);
                if(!active.network.equals(now.network) || !ip.equals(now.local))throw new IOException();
                handler.postDelayed(this,3000);
            }catch(Exception e){error="网络已变化，已停止共享。";stopSelf();}
        }
    };
    public IBinder onBind(Intent intent){return null;}
    private void changed() {sendBroadcast(new Intent(UPDATE).setPackage(getPackageName()));}
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if(intent==null || STOP.equals(intent.getAction())) {stopSelf();return START_NOT_STICKY;}
        if(server!=null)return START_NOT_STICKY;
        error=null;
        try {
            Uri tree=intent.getData();
            peer=intent.getStringExtra("peer");label=intent.getStringExtra("label");
            active=Tunnel.check(this,peer);ip=active.local;
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"只读共享",NotificationManager.IMPORTANCE_LOW));
            Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int opts=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent close=PendingIntent.getService(this,0,new Intent(this,ShareService.class).setAction(STOP),opts);
            Notification note=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(R.drawable.notice).setContentTitle("WebNet 正在只读共享")
                .setContentText("仅允许指定设备访问，点按查看详情。")
                .setContentIntent(PendingIntent.getActivity(this,1,open,opts))
                .addAction(new Notification.Action.Builder(null,"停止共享",close).build())
                .setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE).build();
            startForeground(17,note);
            SecureRandom random=new SecureRandom();
            StringBuilder token=new StringBuilder();
            for(int i=0;i<12;i++)token.append("ABCDEFGHJKLMNPQRSTUVWXYZ23456789".charAt(random.nextInt(32)));
            server=new DavServer(new TreeNode(getContentResolver(),tree),ip,peer,8787,token.toString());
            code=token.toString();
            handler.postDelayed(verify,3000);
            changed();
        } catch(Exception e) {
            error="无法开启共享，请检查 Tailscale、目录权限与端口 8787。";
            stopSelf();
        }
        return START_NOT_STICKY;
    }
    @Override public void onDestroy(){
        handler.removeCallbacksAndMessages(null);
        if(server!=null)server.close();
        server=null;code=null;peer=null;ip=null;label=null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        changed();
        super.onDestroy();
    }
}
