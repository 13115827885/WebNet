package io.github.webnetapp;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.projection.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.Arrays;

abstract class RemoteUi extends FilesUi {
    private static final int CAPTURE=20,NOTICES=21;
    private Mesh.Listener host;
    private Mesh.SocketLink pending;
    private AlertDialog prompt;
    private boolean enabling,authorizing,grant,offerInput;
    boolean visible;
    abstract void refreshNetwork();
    boolean accepting(){return host!=null || enabling;}
    private void rendered(){if(!isDestroyed() && page==0 && !busy && visible)go(0);}
    private final Runnable expire=()->{if(pending!=null){decline();message("远控请求已过期。",false);}};
    void desktop(){
        try {
            Tunnel t=Tunnel.check(peer,peerId);
            if(ScreenService.running() || pending!=null)throw new IOException("请先结束正在进行的远控会话。");
            closeRequests();
            startActivity(new Intent(this,ViewerActivity.class).putExtra("peer",t.target.ip).putExtra("id",t.target.id));
        }catch(Exception e){fail(e);}
    }
    void remoteSettings(LinearLayout p){
        section(p,"允许控制本机");
        LinearLayout c=card(p),top=row();
        boolean active=ScreenService.running();
        Mesh.Device selected=Mesh.state.byId(peerId);
        boolean trusted=selected!=null && selected.trusted;
        top.addView(text(active?"●  正在共享屏幕":host!=null?"●  接入已开启":"接入已关闭",16,active||host!=null?GREEN:INK,true),weight());
        top.addView(button(active?"停止控制":host!=null?"关闭接入":"开启接入",active?3:0,this::toggleHost));
        c.addView(top);gap(c,7);
        c.addView(hint(active?"可从系统通知结束远控。":trusted?(selected.viewOnly?"已信任此设备观看屏幕。首次操作仍需确认。":"已信任所选设备。安卓系统仍会询问录屏权限。"):
            "默认每次询问。可在收到请求时信任此设备，后续免去应用内确认。"));
        if(trusted){gap(c,5);c.addView(button("撤销所选设备的信任",2,()->revoke(false)),FILL,WRAP);}
        gap(c,12);rule(c);gap(c,10);
        LinearLayout access=row();
        access.addView(hint(GestureService.enabled()?"远程手势已开启":"手势未开启，仅可观看"),weight());
        access.addView(button("手势设置",2,this::gestureSettings));c.addView(access);
    }
    private void gestureSettings() {
        if(ScreenService.running()){message("请先停止远控，再更改手势权限。",true);return;}
        new AlertDialog.Builder(this).setTitle("远程手势")
            .setMessage("允许已授权的对方在共享屏幕时点击、滑动、返回和回到主屏幕。WebNet 不读取界面文字。需要时，请在系统无障碍设置里手动开启「WebNet 远程手势」。")
            .setPositiveButton("打开系统设置",(d,i)->{try{startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}catch(Exception e){fail(e);}})
            .setNegativeButton("取消",null).show();
    }
    void revoke(boolean all){
        if(!all) {
            Mesh.Device d=Mesh.state.byId(peerId);
            if(d==null || !d.trusted){message("此设备尚未获得免确认权限。",false);return;}
        }
        String id=all?"":peerId;
        new AlertDialog.Builder(this).setTitle(all?"撤销全部信任？":"撤销所选设备的信任？")
            .setMessage("当前接入会关闭。下次请求时，将重新询问你。")
            .setNegativeButton("取消",null).setPositiveButton("撤销",(d,i)->{
                stopService(new Intent(this,ScreenService.class));closeRequests();
                Mesh.network.execute(()->{
                    try {Mesh.revoke(id);Mesh.refresh();runOnUiThread(()->{rendered();notifyUser("已撤销信任");});}
                    catch(Exception e){runOnUiThread(()->fail(e));}
                });
            }).show();
    }
    private void toggleHost(){
        if(enabling)return;
        if(host!=null || ScreenService.running()){
            stopService(new Intent(this,ScreenService.class));closeRequests();rendered();return;
        }
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTICES);return;
        }
        enableHost();
    }
    private void enableHost() {
        if(!getSystemService(NotificationManager.class).areNotificationsEnabled()){
            message("接收远控时需要显示停止按钮，请先允许 WebNet 通知。",true);return;
        }
        final Mesh.Device self=Mesh.state.self;
        if(self==null){message("请先连接网络。",true);return;}
        enabling=true;
        Mesh.network.execute(()->{
            try{
                Mesh.Listener listener=new Mesh.Listener(self.ip,null,RemoteWire.PORT);
                runOnUiThread(()->{
                    if(!enabling || !visible || isDestroyed()){close(listener);return;}
                    enabling=false;host=listener;
                    rendered();message("请保持 WebNet 在前台等待请求。",false);
                    new Thread(()->listen(listener),"webnet-requests").start();
                });
            }catch(Exception e){runOnUiThread(()->{enabling=false;fail(e);});}
        });
    }
    private void listen(Mesh.Listener listener){
        try {
            for(;;) {
                Mesh.SocketLink io=listener.accept();
                try {
                    byte[] hello=new byte[4];
                    new DataInputStream(io.getInputStream()).readFully(hello);
                    if(!Arrays.equals(hello,RemoteWire.HELLO)){close(io);continue;}
                    runOnUiThread(()->request(listener,io));
                }catch(IOException e){close(io);}
            }
        }catch(IOException e){
            runOnUiThread(()->{if(host==listener){closeRequests();rendered();}});
        }
    }
    private void request(Mesh.Listener listener,Mesh.SocketLink io) {
        if(listener!=host || !visible || pending!=null || !hasWindowFocus() || authorizing ||
                ScreenService.running() || getSystemService(KeyguardManager.class).isKeyguardLocked()){
            close(io);return;
        }
        pending=io;grant=false;
        handler.postDelayed(expire,70000);
        offerInput=GestureService.enabled();
        if(io.peer.trusted && (!offerInput || !io.peer.viewOnly)){project(false);return;}
        prompt=new AlertDialog.Builder(this).setTitle("允许共享手机屏幕？")
            .setMessage(io.peer.name+"  ·  "+io.peer.ip+"\n\n对方将看到屏幕内容。"+(offerInput?"远程手势已开启，对方也能操作手机。":"当前仅可观看。")+
                "选择信任后，下次只需确认安卓录屏授权。")
            .setNeutralButton("信任并允许",(d,i)->project(true))
            .setPositiveButton("仅本次",(d,i)->project(false))
            .setNegativeButton("拒绝",(d,i)->decline()).setOnCancelListener(d->decline()).show();
        prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void project(boolean remember) {
        if(pending==null || !visible){decline();return;}
        prompt=null;authorizing=true;grant=remember;
        try {
            MediaProjectionManager mgr=getSystemService(MediaProjectionManager.class);
            Intent request=Build.VERSION.SDK_INT>=34?
                mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()):mgr.createScreenCaptureIntent();
            startActivityForResult(request,CAPTURE);
        }catch(Exception e){decline();fail(e);}
    }
    static void close(Closeable value){if(value!=null)try{value.close();}catch(IOException ignored){}}
    private void decline(){
        handler.removeCallbacks(expire);
        authorizing=false;
        if(prompt!=null){prompt.dismiss();prompt=null;}
        if(pending!=null){close(pending);pending=null;}
    }
    void pauseRequests(){
        if(!authorizing && !ScreenService.running())closeRequests();
    }
    void closeRequests(){
        enabling=false;decline();
        if(host!=null){close(host);host=null;}
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        if(request==NOTICES && results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED)enableHost();
        else if(request==NOTICES)message("已取消开启接入。远控期间需要显示停止通知。",true);
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=CAPTURE)return;
        authorizing=false;handler.removeCallbacks(expire);
        if(pending==null || result!=RESULT_OK || data==null){decline();return;}
        try {
            if(getSystemService(KeyguardManager.class).isKeyguardLocked())throw new IOException("请解锁后重试。");
            ScreenService.begin(this,pending,grant,offerInput,data);
            pending=null;rendered();
        }catch(Exception e){decline();fail(e);}
    }
}
