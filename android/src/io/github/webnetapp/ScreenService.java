package io.github.webnetapp;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.*;
import java.io.*;
import java.util.concurrent.atomic.AtomicReference;

/** Exists only for a single Android-approved MediaProjection. */
public final class ScreenService extends Service {
    static final String STOP="io.github.webnetapp.STOP_SCREEN";
    private static final String CHANNEL=NoticeUse.Channel.SCREEN.id;
    static volatile String error;
    static final class Session {
        final AccessService owner;
        final boolean grant,gestures;
        final AccessWindow window;
        volatile Mesh.SocketLink stream;
        volatile boolean ready,ended;
        ScreenService service;
        Session(AccessService source,Mesh.SocketLink s,boolean trust,boolean input){
            owner=source;stream=s;grant=trust && s!=null;gestures=input;
            Tunnel t=source.scope;
            window=s!=null?null:new AccessWindow(t.identity,t.local,t.target.id,t.target.ip,SystemClock.elapsedRealtime());
        }
    }
    private static final AtomicReference<Session> active=new AtomicReference<>();
    static boolean running(){return active.get()!=null;}
    static boolean waiting(){Session s=active.get();return s!=null && !s.ended && s.stream==null;}
    static String expiresAt(){
        Session s=active.get();
        long left=s==null || s.window==null?0:s.window.remaining(SystemClock.elapsedRealtime());
        return new java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault())
            .format(new java.util.Date(System.currentTimeMillis()+left));
    }
    static boolean inputAllowed(){Session s=active.get();return s!=null && s.gestures && GestureService.enabled();}
    static boolean controllable(Session s){
        return s!=null && s==active.get() && !s.ended && s.gestures && s.ready && s.service!=null && s.service.unlocked();
    }
    static void begin(Context c,AccessService owner,Mesh.SocketLink stream,boolean grant,boolean allowInput,Intent token)throws IOException {
        if(!owner.ready() || owner.pending()!=null)throw new IOException("接入状态已变化，请重新授权。");
        if(allowInput && !GestureService.enabled())throw new IOException("远程手势已关闭，请检查手势设置后重新授权。");
        Session next=new Session(owner,stream,grant,allowInput);
        if(!active.compareAndSet(null,next))throw new IOException("已有进行中的会话。");
        error=null;
        try{c.startForegroundService(new Intent(c,ScreenService.class).putExtra("approval",token));}
        catch(RuntimeException e){active.compareAndSet(next,null);throw e;}
    }
    static void gesturesStopped(){
        Session s=active.get();
        if(s==null || s.ended || !s.gestures)return;
        error="远程手势已关闭，本次控制授权已结束。";
        stopFor(s.owner);
    }
    static void stopFor(AccessService source){
        Session s=active.get();
        if(s==null || s.owner!=source)return;
        if(s.service!=null)s.service.finishSession();
        else {
            s.ended=true;RemoteUi.close(s.stream);
            active.compareAndSet(s,null);
        }
    }
    // This is called on the main thread, after the tsnet listener and WhoIs
    // have matched the peer. An approval is consumed even if the stream fails.
    static boolean connect(AccessService owner,Mesh.SocketLink io){
        Session s=active.get();
        if(s==null || s.owner!=owner || s.stream!=null || s.window==null || s.service==null || !s.service.unlocked())return false;
        Mesh.Device self=Mesh.state.self;
        if(self==null || !s.window.claim(self.id,self.ip,io.peer.id,io.peer.ip,SystemClock.elapsedRealtime()))return false;
        if(s.gestures && !GestureService.enabled()){gesturesStopped();return false;}
        s.stream=io;s.service.startStream();
        return true;
    }
    private Session session;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private final Handler main=new Handler(Looper.getMainLooper());
    private int w,h,width,height,rotation,density;
    private boolean watching;
    private final BroadcastReceiver screenOff=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            if(Intent.ACTION_SCREEN_OFF.equals(i.getAction()))finishSession();
        }
    };
    private final Runnable expires=()->{
        if(session!=null && session.stream==null && !session.ended){
            error="本次提前授权已过期，后台仍可接收新请求。";finishSession();
        }
    };
    private Display screen;
    private final MediaProjection.Callback callback=new MediaProjection.Callback(){
        @Override public void onStop(){finishSession();}
        @Override public void onCapturedContentResize(int x,int y) {
            if(session==null || session.stream==null || session.ended)return;
            if(Math.abs(x-w)>2 || Math.abs(y-h)>2){
                error="共享范围或屏幕方向发生变化，请使用全屏重新连接。";finishSession();
            }
        }
    };
    @Override public IBinder onBind(Intent i){return null;}
    private void changed(){sendBroadcast(new Intent(ShareService.UPDATE).setPackage(getPackageName()));}
    private void foreground(String name) {
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,NoticeUse.Channel.SCREEN.title,NotificationManager.IMPORTANCE_DEFAULT));
        if(NotificationAccess.blocked(this,NoticeUse.ACCESS)!=null)
            throw new IllegalStateException("需要远控通知。");
        boolean standby=session.stream==null;
        int opts=PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE;
        PendingIntent stop=PendingIntent.getService(this,81,new Intent(this,ScreenService.class).setAction(STOP),opts);
        PendingIntent open=PendingIntent.getActivity(this,82,new Intent(this,MainActivity.class).setAction(AccessService.OPEN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),opts);
        Notification.Builder builder=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notice)
            .setContentTitle(standby?"WebNet · 已提前授权一次":session.gestures?"WebNet · 对方正在控制手机":"WebNet · 正在共享屏幕")
            .setContentText(standby?name+" 可在 10 分钟内"+(session.gestures?"控制":"观看")+"一次，锁屏即失效。":"已连接 "+name+"，点按可返回 WebNet。")
            .setContentIntent(open).setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(new Notification.Action.Builder(null,standby?"撤销授权":"停止控制",stop).build()).setOngoing(true);
        if(standby)builder.setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setWhen(System.currentTimeMillis()+session.window.remaining(SystemClock.elapsedRealtime()));
        if(Build.VERSION.SDK_INT>=31)builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if(Build.VERSION.SDK_INT>=29)startForeground(18,builder.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(18,builder.build());
    }
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if(intent==null || STOP.equals(intent.getAction())){if(session==null)session=active.get();finishSession();return START_NOT_STICKY;}
        if(session!=null)return START_NOT_STICKY;
        session=active.get();
        if(session==null){stopSelf();return START_NOT_STICKY;}
        try {
            if(!session.owner.ready())throw new IOException();
            session.service=this;
            foreground(session.owner.scope.target.name);
            Intent approval=intent.getParcelableExtra("approval");
            if(approval==null)throw new IOException();
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,approval);
            if(projection==null)throw new IOException();
            projection.registerCallback(callback,main);
            screen=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            measureScreen();
            if(!unlocked())throw new IOException();
            IntentFilter off=new IntentFilter(Intent.ACTION_SCREEN_OFF);
            if(Build.VERSION.SDK_INT>=33)registerReceiver(screenOff,off,Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(screenOff,off);
            watching=true;
            if(session.stream!=null)startStream();
            else {
                // The consent remains in this foreground service only. No
                // virtual display or image buffer is made until the peer joins.
                changed();main.postDelayed(expires,session.window.remaining(SystemClock.elapsedRealtime()));
            }
        }catch(Exception ex){error="无法共享屏幕，请解锁手机并允许通知和共享整个屏幕。";finishSession();}
        return START_NOT_STICKY;
    }
    private void measureScreen(){
        rotation=screen.getRotation();
        DisplayMetrics metrics=new DisplayMetrics();
        screen.getRealMetrics(metrics);w=metrics.widthPixels;h=metrics.heightPixels;
        if(Build.VERSION.SDK_INT>=30){
            Rect bounds=getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
            w=bounds.width();h=bounds.height();
        }
        density=metrics.densityDpi;
    }
    private void startStream(){
        main.removeCallbacks(expires);
        try{
            if(session.window!=null)measureScreen();
            if(!unlocked() || display!=null)throw new IOException();
            if(session.gestures && !GestureService.enabled()){gesturesStopped();return;}
            if(session.window!=null)foreground(session.stream.peer.name);
            double scale=Math.min(1.0,1440.0/Math.max(w,h));
            width=Math.max(2,((int)(w*scale))&~1);height=Math.max(2,((int)(h*scale))&~1);
            reader=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,3);
            display=projection.createVirtualDisplay("WebNet",width,height,density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,main);
            if(display==null)throw new IOException();
            changed();
            new Thread(this::share,"webnet-screen").start();
        }catch(Exception ex){error="屏幕共享未能开始，请解锁手机后重新授权。";finishSession();}
    }
    private boolean unlocked(){
        return session!=null && !session.ended && session.owner.ready() && active.get()==session &&
            screen!=null && (session.stream==null || screen.getRotation()==rotation) &&
            getSystemService(PowerManager.class).isInteractive() && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
    private void inputs(DataInputStream in){
        try {
            while(unlocked()){
                int[] cmd=RemoteWire.readCommand(in);
                if(cmd[0]!=RemoteWire.ALIVE && controllable(session) && unlocked()){
                    GestureService.deliver(session,cmd,w,h);
                    Thread.sleep(45);
                }
            }
        }catch(Exception ignored){}finally{main.post(this::finishSession);}
    }
    private void share(){
        Bitmap padded=null,frame=null;
        try {
            DataOutputStream out=new DataOutputStream(new BufferedOutputStream(session.stream.getOutputStream(),65536));
            DataInputStream input=new DataInputStream(new BufferedInputStream(session.stream.getInputStream()));
            out.writeByte(session.gestures?RemoteWire.TOUCH:RemoteWire.WATCH);out.flush();
            if(RemoteWire.readCommand(input)[0]!=RemoteWire.ALIVE || !unlocked())return;
            if(session.grant)session.stream.grant(!session.gestures);
            new Thread(()->inputs(input),"webnet-gestures").start();
            ByteArrayOutputStream jpeg=new ByteArrayOutputStream(160000);
            frame=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(frame);
            long last=SystemClock.elapsedRealtime(),start=last;
            while(unlocked()) {
                long now=SystemClock.elapsedRealtime();
                try(Image image=reader.acquireLatestImage()) {
                    if(image!=null){
                        Image.Plane plane=image.getPlanes()[0];
                        if(plane.getPixelStride()!=4 || plane.getRowStride()%4!=0)throw new IOException();
                        int stride=plane.getRowStride()/4;
                        if(padded==null || padded.getWidth()!=stride) {
                            if(padded!=null)padded.recycle();
                            padded=Bitmap.createBitmap(stride,height,Bitmap.Config.ARGB_8888);
                        }
                        java.nio.ByteBuffer buffer=plane.getBuffer();
                        if(buffer.remaining()>=padded.getByteCount()){
                            padded.copyPixelsFromBuffer(buffer);canvas.drawBitmap(padded,0,0,null);
                        } else {
                            java.nio.ByteBuffer packed=java.nio.ByteBuffer.allocate(width*height*4);
                            for(int y=0;y<height;y++){
                                buffer.limit(buffer.capacity());buffer.position(y*plane.getRowStride());
                                buffer.limit(buffer.position()+width*4);packed.put(buffer);
                            }
                            packed.rewind();frame.copyPixelsFromBuffer(packed);
                        }
                        jpeg.reset();
                        if(!frame.compress(Bitmap.CompressFormat.JPEG,65,jpeg))throw new IOException();
                        if(!unlocked())return;
                        RemoteWire.frame(out,jpeg.toByteArray());
                        session.ready=true;last=now;
                    }else if(!session.ready && now-start>13000)throw new IOException();
                    else if(now-last>4000){RemoteWire.frame(out,new byte[0]);last=now;}
                }
                Thread.sleep(135);
            }
        }catch(Exception ignored){}finally{
            if(frame!=null)frame.recycle();if(padded!=null)padded.recycle();
            main.post(this::finishSession);
        }
    }
    private void finishSession(){
        if(session!=null){
            session.ended=true;session.ready=false;
            if(session.window!=null)session.window.cancel();
            RemoteUi.close(session.stream);
        }
        stopSelf();
    }
    @Override public void onDestroy(){
        main.removeCallbacks(expires);
        if(watching)unregisterReceiver(screenOff);
        if(session!=null){
            session.ended=true;
            if(session.window!=null)session.window.cancel();
            session.ready=false;active.compareAndSet(session,null);RemoteUi.close(session.stream);
        }
        if(display!=null)display.release();
        if(reader!=null)reader.close();
        if(projection!=null){projection.unregisterCallback(callback);projection.stop();}
        stopForeground(STOP_FOREGROUND_REMOVE);
        changed();super.onDestroy();
    }
}
