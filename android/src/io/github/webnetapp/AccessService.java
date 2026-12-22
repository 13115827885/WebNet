package io.github.webnetapp;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.os.*;
import java.io.*;
import java.util.Arrays;

/** User-started, visible, one-peer listener. It cannot grant screen sharing.
 * Only the phone UI can obtain MediaProjection consent for a session. */
public final class AccessService extends Service {
    private static final String STOP="io.github.webnetapp.STOP_ACCESS";
    private static final String REJECT="io.github.webnetapp.REJECT_REQUEST";
    private static final String CHANNEL="webnet_access", REQUEST="webnet_access_requests";
    static final String OPEN="io.github.webnetapp.OPEN_ACCESS";
    private static final int NOTICE=49, PROMPT=51;
    private static final int IMMUTABLE=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
    static volatile String error;
    private static volatile AccessService current;
    private final Handler main=new Handler(Looper.getMainLooper());
    private NotificationManager nm;
    private volatile Mesh.Listener listener;
    private volatile boolean stopping;
    private String peer,address;
    Tunnel scope;
    private Request pending;

    static final class Request {
        final Mesh.SocketLink io;
        final long stamp=SystemClock.elapsedRealtimeNanos();
        Request(Mesh.SocketLink io){this.io=io;}
        long remaining(){return 65000-(SystemClock.elapsedRealtimeNanos()-stamp)/1000000;}
    }
    static AccessService active(){AccessService a=current;return a!=null && !a.stopping?a:null;}
    boolean ready(){return this==active() && listener!=null;}
    Request pending(){
        if(pending!=null && pending.remaining()<=0)reject(pending);
        return pending;
    }
    boolean matches(Tunnel t){
        return t!=null && scope!=null && scope.network.equals(t.network) && address.equals(t.target.ip);
    }
    static void begin(Context context,Tunnel selected)throws IOException {
        if(active()!=null)throw new IOException("本机已有接入，请先关闭再切换。");
        context.startForegroundService(new Intent(context,AccessService.class)
            .putExtra("network",selected.network).putExtra("peer",selected.target.id).putExtra("ip",selected.target.ip));
    }
    static void stop(Context c){
        AccessService a=active();
        if(a!=null)a.finish(null);
        c.stopService(new Intent(c,AccessService.class));
        c.stopService(new Intent(c,ScreenService.class));
    }
    private void changed(){sendBroadcast(new Intent(ShareService.UPDATE).setPackage(getPackageName()));}
    private PendingIntent open(){
        return PendingIntent.getActivity(this,91,new Intent(this,MainActivity.class).setAction(OPEN)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP),IMMUTABLE);
    }
    private boolean notifications(){
        return nm.areNotificationsEnabled() &&
            nm.getNotificationChannel(CHANNEL).getImportance()!=NotificationManager.IMPORTANCE_NONE &&
            nm.getNotificationChannel(REQUEST).getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }
    private void showStatus(){
        PendingIntent close=PendingIntent.getService(this,92,new Intent(this,AccessService.class).setAction(STOP),IMMUTABLE);
        Notification.Builder b=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notice)
            .setContentTitle("WebNet · 后台接入已开启").setContentText("仅接收 "+scope.target.name+" 的请求。点按管理接入。")
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setOngoing(true)
            .setContentIntent(open()).addAction(new Notification.Action.Builder(null,"关闭接入",close).build());
        if(Build.VERSION.SDK_INT>=31)b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        startForeground(NOTICE,b.build());
    }
    private void showRequest(Request offer){
        long remaining=offer.remaining();
        if(remaining<=0){reject(offer);return;}
        Intent no=new Intent(this,AccessService.class).setAction(REJECT).putExtra("stamp",offer.stamp);
        PendingIntent reject=PendingIntent.getService(this,93,no,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_CANCEL_CURRENT);
        Notification n=new Notification.Builder(this,REQUEST).setSmallIcon(R.drawable.notice)
            .setContentTitle("WebNet · 收到远控请求").setContentText(offer.io.peer.name+" 请求控制手机，点按查看。")
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open()).setTimeoutAfter(remaining)
            .addAction(new Notification.Action.Builder(null,"查看请求",open()).build())
            .addAction(new Notification.Action.Builder(null,"拒绝",reject).build()).build();
        nm.notify(PROMPT,n);
    }
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null || STOP.equals(intent.getAction())){finish(null);return START_NOT_STICKY;}
        if(REJECT.equals(intent.getAction())){
            if(pending!=null && pending.stamp==intent.getLongExtra("stamp",-1))reject(pending);
            if(current!=this)stopSelf();
            return START_NOT_STICKY;
        }
        if(current==this || stopping)return START_NOT_STICKY;
        try{
            error=null;
            peer=intent.getStringExtra("peer");address=intent.getStringExtra("ip");
            scope=Tunnel.check(address,peer);
            if(!scope.network.equals(intent.getStringExtra("network")))throw new IOException("设备身份已变化，请重新确认。");
            nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"后台接入",NotificationManager.IMPORTANCE_LOW));
            nm.createNotificationChannel(new NotificationChannel(REQUEST,"远控请求",NotificationManager.IMPORTANCE_HIGH));
            if(!notifications())throw new IOException("请允许后台接入和远控请求通知。");
            current=this;
            showStatus();changed();
            Mesh.network.execute(()->{
                try {
                    if(stopping)return;
                    Mesh.refresh();
                    if(!matches(Tunnel.check(address,peer)))throw new IOException();
                    Mesh.Listener socket=new Mesh.Listener(scope.local,scope.target,RemoteWire.PORT);
                    main.post(()->{
                        if(active()!=this){RemoteUi.close(socket);return;}
                        listener=socket;changed();
                        main.postDelayed(verify,5000);
                        new Thread(()->listen(socket),"webnet-inbound").start();
                    });
                }catch(Exception e){main.post(()->finish("开启后台接入失败，请确认双方已组网并选择正确设备。"));}
            });
        }catch(Exception e){finish(e instanceof IOException?e.getMessage():"无法开启后台接入，请检查通知权限。");}
        return START_NOT_STICKY;
    }
    private final Runnable verify=new Runnable(){
        @Override public void run(){
            if(!ready())return;
            if(!notifications()){finish("通知已关闭，后台接入已停止。");return;}
            if(ScreenService.running() && nm.getNotificationChannel(ScreenService.CHANNEL)!=null &&
               nm.getNotificationChannel(ScreenService.CHANNEL).getImportance()==NotificationManager.IMPORTANCE_NONE)
                ScreenService.stopFor(AccessService.this);
            Mesh.network.execute(()->{
                try {
                    if(stopping)return;
                    Mesh.refresh();
                    if(!matches(Tunnel.check(address,peer)))throw new IOException();
                    if(!stopping)main.postDelayed(this,5000);
                }catch(Exception e){main.post(()->finish("网络或设备身份已变化，已停止后台接入。"));}
            });
        }
    };
    private void listen(Mesh.Listener socket){
        try {
            while(!stopping){
                Mesh.SocketLink io=socket.accept();
                try{
                    byte[] hello=new byte[RemoteWire.HELLO.length];
                    new DataInputStream(io.getInputStream()).readFully(hello);
                    if(!Arrays.equals(hello,RemoteWire.HELLO)){RemoteUi.close(io);continue;}
                    main.post(()->receive(io));
                }catch(Exception e){RemoteUi.close(io);}
            }
        }catch(IOException e){main.post(()->finish("接入已停止，请检查组网状态。"));}
    }
    private void receive(Mesh.SocketLink io){
        if(!ready() || pending()!=null || !peer.equals(io.peer.id) || !address.equals(io.peer.ip) || !notifications()){
            RemoteUi.close(io);return;
        }
        try {
            if(!matches(Tunnel.check(address,peer)))throw new IOException();
            if(ScreenService.running()){
                if(!ScreenService.connect(this,io))RemoteUi.close(io);
                return;
            }
            Request request=new Request(io);
            pending=request;
            showRequest(request);
            main.postDelayed(()->{if(pending==request)reject(request);},65000);
            changed();
        }catch(Exception e){
            if(pending!=null && pending.io==io)reject(pending);
            else RemoteUi.close(io);
        }
    }
    void background(Request offer){
        if(offer==null || pending!=offer || !ready())return;
        try{if(notifications())showRequest(offer);else reject(offer);}
        catch(Exception e){reject(offer);}
    }
    void viewing(Request request){if(pending==request && request!=null)nm.cancel(PROMPT);}
    Mesh.SocketLink take(Request request)throws IOException {
        if(request==null || pending()!=request || !ready() || !matches(Tunnel.check(address,peer)))throw new IOException("请求已结束，请重新连接。");
        pending=null;nm.cancel(PROMPT);
        return request.io;
    }
    void reject(Request request){
        if(request==null || pending!=request)return;
        pending=null;
        if(nm!=null)nm.cancel(PROMPT);
        RemoteUi.close(request.io);changed();
    }
    private void finish(String reason){
        if(stopping)return;
        stopping=true;
        if(reason!=null)error=reason;
        if(current==this){
            ScreenService.stopFor(this);
            reject(pending);
            RemoteUi.close(listener);listener=null;
            current=null;
        }
        stopSelf();
    }
    @Override public void onDestroy(){
        finish(null);
        main.removeCallbacks(verify);
        if(nm!=null)nm.cancel(PROMPT);
        stopForeground(STOP_FOREGROUND_REMOVE);
        changed();super.onDestroy();
    }
}
