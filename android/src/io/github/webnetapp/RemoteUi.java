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

abstract class RemoteUi extends FilesUi {
    private static final int CAPTURE=20,NOTICES=21;
    private AlertDialog prompt;
    private AccessService.Request offered,authorizing;
    private AccessService authorizer;
    private Tunnel chosen;
    private boolean grant,offerInput;
    boolean visible;
    abstract void refreshNetwork();
    boolean accepting(){return AccessService.active()!=null;}
    private void rendered(){if(!isDestroyed() && page==0 && !busy && visible)go(0);}
    void desktop(){
        try {
            Tunnel t=Tunnel.check(peer,peerId);
            AccessService a=AccessService.active();
            if(ScreenService.running() || authorizer!=null || (a!=null && a.pending()!=null))
                throw new IOException("请先结束进行中的远控会话或处理收到的请求。");
            if(a!=null)closeRequests();
            startActivity(new Intent(this,ViewerActivity.class).putExtra("peer",t.target.ip).putExtra("id",t.target.id));
        }catch(Exception e){fail(e);}
    }
    void remoteSettings(LinearLayout p){
        section(p,"电脑连接本机");
        LinearLayout c=card(p),top=row();
        AccessService a=AccessService.active();
        boolean waiting=ScreenService.waiting(),active=ScreenService.running(),ready=a!=null && a.ready();
        Mesh.Device d=Mesh.state.byId(peerId);
        String state=a==null?"后台接入已关闭":!ready?"正在开启接入…":waiting?"已提前授权一次":
            active?(ScreenService.inputAllowed()?"正在被控制":"正在共享屏幕"):"后台接入已开启";
        top.addView(text(state,16,a==null?INK:GREEN,true),weight());
        top.addView(button(a==null?"开启接入":"关闭接入",a==null?0:3,this::toggleHost));c.addView(top);gap(c,7);
        c.addView(hint(a==null?"仅接收所选电脑的请求。切到后台或划掉界面后，可从通知栏关闭。":
            "仅允许 "+a.scope.target.name+"  ·  "+a.scope.target.ip));
        if(ready){
            gap(c,10);
            if(active){
                c.addView(hint(waiting?ScreenService.expiresAt()+" 前可直接"+(ScreenService.inputAllowed()?"控制":"观看")+"一次。锁屏或撤销后失效。":"停止本次共享后，电脑需再次获得授权。"));
                gap(c,8);
                c.addView(button(waiting?"撤销本次授权":"停止本次共享",0,()->ScreenService.stopFor(a)),FILL,WRAP);
            }else{
                c.addView(hint("普通请求会显示通知。提前授权后，指定电脑可直接连一次。"));
                gap(c,8);
                c.addView(button("提前授权一次",1,()->prepare(a)),FILL,WRAP);
            }
        }
        gap(c,12);rule(c);gap(c,8);
        LinearLayout access=row();
        access.addView(hint(GestureService.enabled()?"远程手势已开启":"仅观看 · 开启手势后可操作"),weight());
        access.addView(button("手势设置",2,this::gestureSettings));c.addView(access);
        if(d!=null && d.trusted){
            gap(c,8);c.addView(hint(d.viewOnly?"已信任所选设备观看屏幕。":"已信任所选设备，仍需安卓录屏授权。"));
            c.addView(button("撤销所选设备的信任",2,()->revoke(false)),FILL,WRAP);
        }
        gap(c,5);
        c.addView(button("系统后台设置",2,this::backgroundSettings),FILL,WRAP);
    }
    void backgroundSettings(){
        new AlertDialog.Builder(this).setTitle("允许 WebNet 在后台运行")
            .setMessage("请在应用信息中开启通知，并允许后台活动。如果手机仍会断开连接，请检查电池限制。返回后可分别开启接入或只读共享。\n\n强行停止应用或重启手机会结束本次接入和共享。")
            .setNegativeButton("取消",null).setPositiveButton("打开应用信息",(d,i)->{
                try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName())));}
                catch(Exception ex){fail(ex);}
            }).show();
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
        if(accepting()){closeRequests();rendered();return;}
        try{
            Tunnel t=Tunnel.check(peer,peerId);
            new AlertDialog.Builder(this).setTitle("允许这台设备在后台请求控制？")
                .setMessage(t.target.name+"  ·  "+t.target.ip+"\n\n划掉 WebNet 后仍可从通知栏查看或关闭接入。此操作不会共享屏幕或文件。")
                .setNegativeButton("取消",null).setPositiveButton("开启接入",(d,i)->{
                    chosen=t;
                    if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTICES);
                    else enableHost();
                }).show();
        }catch(Exception e){fail(e);}
    }
    private void enableHost(){
        Tunnel original=chosen;chosen=null;
        try{
            if(original==null || !original.network.equals(Tunnel.check(peer,peerId).network) || !original.target.ip.equals(peer))
                throw new IOException("设备已变化，请重新确认。");
            if(!getSystemService(NotificationManager.class).areNotificationsEnabled())
                throw new IOException("请允许 WebNet 通知，才能在后台接收和停止远控。");
            AccessService.begin(this,original);
            remember(peer);
        }catch(Exception e){fail(e);}
    }
    private void prepare(AccessService a){
        if(authorizer!=null || a.pending()!=null || !a.ready())return;
        boolean input=GestureService.enabled();
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(input?"允许电脑直连并操作一次？":"允许电脑直连观看一次？")
            .setMessage(a.scope.target.name+"  ·  "+a.scope.target.ip+"\n\n接下来 10 分钟内，这台设备可以在你使用其他应用时直接"+
                (input?"查看屏幕并执行点击、滑动。":"查看屏幕，不能操作。")+
                "请先确认环境安全，再在系统窗口授权整个屏幕。\n\n仅本次有效。可在通知栏撤销，锁屏或断开后失效。")
            .setNegativeButton("取消",null).setPositiveButton("继续授权",(d,i)->project(a,null,false,input)).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);dialog.show();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused && visible){handleRequests();}
    }
    void handleRequests(){
        AccessService a=AccessService.active();
        AccessService.Request q=a==null?null:a.pending();
        if(offered!=null && offered!=q)dismissRequest();
        if(q==null || !visible || isDestroyed() || busy || prompt!=null || !hasWindowFocus() ||
            authorizer!=null || getSystemService(KeyguardManager.class).isKeyguardLocked())return;
        a.viewing(q);
        Mesh.Device sender=q.io.peer;
        boolean input=GestureService.enabled();
        if(sender.trusted && (!input || !sender.viewOnly)){project(a,q,false,input);return;}
        offered=q;
        prompt=new AlertDialog.Builder(this).setTitle("允许共享手机屏幕？")
            .setMessage(sender.name+"  ·  "+sender.ip+"\n\n对方将看到屏幕内容。"+(input?"开启了远程手势，对方也能操作手机。":"当前仅可观看。")+
                "信任后，下次只需确认安卓录屏授权。")
            .setNeutralButton("信任并允许",(d,i)->project(a,q,true,input))
            .setPositiveButton("仅本次",(d,i)->project(a,q,false,input))
            .setNegativeButton("拒绝",(d,i)->a.reject(q)).setOnCancelListener(d->a.reject(q)).create();
        prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        prompt.show();
    }
    private void dismissRequest(){
        offered=null;
        if(prompt!=null){AlertDialog old=prompt;prompt=null;old.dismiss();}
    }
    private void project(AccessService a,AccessService.Request q,boolean remember,boolean input){
        if(authorizer!=null || !visible || !a.ready() || q!=a.pending() || ScreenService.running())return;
        authorizer=a;authorizing=q;offerInput=input;grant=remember;
        dismissRequest();
        try {
            MediaProjectionManager mgr=getSystemService(MediaProjectionManager.class);
            Intent request=Build.VERSION.SDK_INT>=34?
                mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()):mgr.createScreenCaptureIntent();
            startActivityForResult(request,CAPTURE);
        }catch(Exception e){authorizer=null;authorizing=null;a.reject(q);fail(e);}
    }
    static void close(Closeable value){if(value!=null)try{value.close();}catch(IOException ignored){}}
    void backgroundRequestUi(){
        AccessService a=AccessService.active();
        if(a!=null && offered!=null)a.background(offered);
        dismissRequest();
    }
    void releaseRequestUi(){
        dismissRequest();
        if(authorizer!=null)authorizer.reject(authorizing);
        authorizing=null;authorizer=null;chosen=null;
    }
    void closeRequests(){
        releaseRequestUi();AccessService.stop(this);
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        if(request==NOTICES && results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED)enableHost();
        else if(request==NOTICES){chosen=null;message("未开启后台接入，需先允许通知。",true);}
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=CAPTURE)return;
        AccessService a=authorizer;
        AccessService.Request q=authorizing;
        authorizing=null;authorizer=null;
        if(a==null)return;
        if(result!=RESULT_OK || data==null){a.reject(q);return;}
        Mesh.SocketLink stream=null;
        try {
            if(!a.ready() || q!=a.pending())throw new IOException("请求已过期，请重新确认。");
            if(getSystemService(KeyguardManager.class).isKeyguardLocked())throw new IOException("请解锁后重试。");
            if(q!=null)stream=a.take(q);
            ScreenService.begin(this,a,stream,grant,offerInput,data);
            rendered();
        }catch(Exception e){close(stream);a.reject(q);fail(e);}
    }
}
