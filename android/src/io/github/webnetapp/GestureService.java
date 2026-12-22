package io.github.webnetapp;

import android.accessibilityservice.*;
import android.app.KeyguardManager;
import android.graphics.Path;
import android.os.*;
import android.view.accessibility.AccessibilityEvent;
import java.util.Locale;

/** Receives only a foreground package name to suppress gestures in system and
 * permission UI. It has no view-tree access, no text access and no network. */
public final class GestureService extends AccessibilityService {
    private static volatile GestureService instance;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private String foreground="";
    private long last;
    @Override protected void onServiceConnected(){instance=this;}
    @Override public void onAccessibilityEvent(AccessibilityEvent event){
        if(event.getEventType()==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED){
            CharSequence pkg=event.getPackageName();
            foreground=pkg==null?"":pkg.toString().toLowerCase(Locale.ROOT);
        }
    }
    @Override public void onInterrupt(){handler.removeCallbacksAndMessages(null);}
    @Override public void onDestroy(){
        if(instance==this){
            instance=null;
            ScreenService.gesturesStopped();
        }
        onInterrupt();super.onDestroy();
    }
    static boolean enabled(){return instance!=null;}
    private boolean protectedUi(){
        return foreground.isEmpty() || foreground.equals("android") || foreground.contains("permissioncontroller") ||
            foreground.contains("packageinstaller") || foreground.contains("systemui") || foreground.contains("settings") ||
            foreground.contains("securitycenter") || foreground.contains("keyguard");
    }
    static void deliver(ScreenService.Session session,int[] a,int w,int h) {
        GestureService service=instance;
        if(service==null)return;
        service.handler.post(()->service.perform(session,a,w,h));
    }
    private void perform(ScreenService.Session session,int[] a,int w,int h){
        long now=SystemClock.elapsedRealtime();
        if(instance!=this || !ScreenService.controllable(session) || now-last<55 ||
                getSystemService(KeyguardManager.class).isKeyguardLocked() || protectedUi())return;
        last=now;
        if(a[0]==RemoteWire.HOME){performGlobalAction(GLOBAL_ACTION_HOME);return;}
        if(foreground.equals(getPackageName()))return;
        if(a[0]==RemoteWire.BACK){performGlobalAction(GLOBAL_ACTION_BACK);return;}
        if(a[0]!=RemoteWire.DRAG)return;
        int x=RemoteWire.position(a[1],w),y=RemoteWire.position(a[2],h);
        int tx=RemoteWire.position(a[3],w),ty=RemoteWire.position(a[4],h);
        int margin=(int)(24*getResources().getDisplayMetrics().density);
        if(y<margin || ty<margin || y>=h-margin || ty>=h-margin)return;
        Path path=new Path();path.moveTo(x,y);
        if(x!=tx || y!=ty)path.lineTo(tx,ty);
        try {
            GestureDescription.StrokeDescription stroke=new GestureDescription.StrokeDescription(path,0,Math.max(50,Math.min(1250,a[5])));
            dispatchGesture(new GestureDescription.Builder().addStroke(stroke).build(),null,handler);
        }catch(IllegalArgumentException ignored){}
    }
}
