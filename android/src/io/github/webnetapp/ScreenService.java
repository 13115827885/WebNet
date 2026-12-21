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
    static final String CHANNEL="webnet_screen";
    static volatile String error;
    static final class Session {
        final Mesh.SocketLink stream;
        final boolean grant,gestures;
        volatile boolean ready;
        Session(Mesh.SocketLink s,boolean trust,boolean allowInput){stream=s;grant=trust;gestures=allowInput && GestureService.enabled();}
    }
    private static final AtomicReference<Session> active=new AtomicReference<>();
    static boolean running(){return active.get()!=null;}
    static boolean controllable(Session session){return session!=null && session==active.get() && session.gestures && session.ready;}
    static void begin(Context c,Mesh.SocketLink stream,boolean grant,boolean allowInput,Intent token)throws IOException {
        Session next=new Session(stream,grant,allowInput);
        if(!active.compareAndSet(null,next))throw new IOException("已有进行中的会话。");
        error=null;
        try{c.startForegroundService(new Intent(c,ScreenService.class).putExtra("approval",token));}
        catch(RuntimeException e){active.compareAndSet(next,null);throw e;}
    }
    private Session session;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private final Handler main=new Handler(Looper.getMainLooper());
    private int w,h,width,height,rotation;
    private Display screen;
    private final MediaProjection.Callback callback=new MediaProjection.Callback(){
        @Override public void onStop(){finishSession();}
        @Override public void onCapturedContentResize(int x,int y) {
            if(Math.abs(x-w)>2 || Math.abs(y-h)>2){
                error="共享范围或屏幕方向发生变化，请使用全屏重新连接。";finishSession();
            }
        }
    };
    @Override public IBinder onBind(Intent i){return null;}
    private void changed(){sendBroadcast(new Intent(ShareService.UPDATE).setPackage(getPackageName()));}
    private void foreground(String name) {
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"远程控制",NotificationManager.IMPORTANCE_DEFAULT));
        int opts=PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE;
        PendingIntent stop=PendingIntent.getService(this,81,new Intent(this,ScreenService.class).setAction(STOP),opts);
        PendingIntent open=PendingIntent.getActivity(this,82,new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),opts);
        Notification.Builder builder=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notice)
            .setContentTitle(session.gestures?"WebNet · 对方正在控制手机":"WebNet · 正在共享屏幕")
            .setContentText("已连接 "+name+"，点按可返回 WebNet。")
            .setContentIntent(open).setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(new Notification.Action.Builder(null,"停止控制",stop).build()).setOngoing(true);
        if(Build.VERSION.SDK_INT>=31)builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if(Build.VERSION.SDK_INT>=29)startForeground(18,builder.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(18,builder.build());
    }
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if(intent==null || STOP.equals(intent.getAction())){finishSession();return START_NOT_STICKY;}
        if(session!=null)return START_NOT_STICKY;
        session=active.get();
        if(session==null){stopSelf();return START_NOT_STICKY;}
        try {
            foreground(session.stream.peer.name);
            Intent approval=intent.getParcelableExtra("approval");
            if(approval==null)throw new IOException();
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,approval);
            if(projection==null)throw new IOException();
            projection.registerCallback(callback,main);
            screen=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            rotation=screen.getRotation();
            DisplayMetrics metrics=new DisplayMetrics();
            screen.getRealMetrics(metrics);w=metrics.widthPixels;h=metrics.heightPixels;
            if(Build.VERSION.SDK_INT>=30){
                Rect bounds=getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
                w=bounds.width();h=bounds.height();
            }
            double scale=Math.min(1.0,1440.0/Math.max(w,h));
            width=Math.max(2,((int)(w*scale))&~1);height=Math.max(2,((int)(h*scale))&~1);
            reader=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,3);
            display=projection.createVirtualDisplay("WebNet",width,height,metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,main);
            if(display==null)throw new IOException();
            changed();
            new Thread(this::share,"webnet-screen").start();
        }catch(Exception ex){error="无法共享屏幕，请解锁手机后重新允许共享整个屏幕。";finishSession();}
        return START_NOT_STICKY;
    }
    private boolean unlocked(){
        return active.get()==session && screen.getRotation()==rotation &&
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
        if(session!=null){session.ready=false;RemoteUi.close(session.stream);}
        stopSelf();
    }
    @Override public void onDestroy(){
        if(session!=null){
            session.ready=false;active.compareAndSet(session,null);RemoteUi.close(session.stream);
        }
        if(display!=null)display.release();
        if(reader!=null)reader.close();
        if(projection!=null){projection.unregisterCallback(callback);projection.stop();}
        stopForeground(STOP_FOREGROUND_REMOVE);
        changed();super.onDestroy();
    }
}
