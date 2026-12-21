package io.github.webnetapp;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.*;
import android.os.Build;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import org.json.JSONObject;

abstract class WakeUi extends RemoteUi {
    private static final int BOOT_ALERT=61, RELAY_ALERT=62;
    private EditText mac;
    private TextView via,viaDetail,relayState,relayHelp,startText;
    private Button loginNotice,sendLocal,query,sendVia,allow,save;
    private String draft;
    private boolean sending,startingRelay,stoppingRelay,savingNotice;
    void resetRelayProgress(){startingRelay=stoppingRelay=false;}
    private String normal()throws IOException {
        return Mesh.call("wake-check","MAC",value(mac)).optString("MAC");
    }
    void rememberDraft(){if(mac!=null)draft=value(mac);}
    void power(){
        LinearLayout p=scroll("启动与唤醒");
        gap(p,14);LinearLayout c=card(p),first=row();
        first.addView(text("开机提醒",16,INK,true),weight());
        loginNotice=button("开启",0,this::toggleBoot);
        first.addView(loginNotice);c.addView(first);gap(c,5);
        startText=hint("");c.addView(startText);
        section(p,"远程开机");
        c=card(p);
        c.addView(text("目标电脑的有线网卡 MAC",15,INK,true));gap(c,7);
        if(draft==null)draft=getSharedPreferences("wake",MODE_PRIVATE).getString("target","");
        mac=input("02:12:34:56:78:90",draft,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        mac.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        mac.setTypeface(android.graphics.Typeface.MONOSPACE);
        c.addView(mac,FILL,WRAP);gap(c,8);
        c.addView(hint("可在电脑的「启动与唤醒」查看。直发时手机要与电脑在同一局域网。"));gap(c,12);
        sendLocal=button("局域网唤醒",1,()->confirm("wake-local"));
        save=button("保存目标",0,this::saveTarget);
        pair(c,save,sendLocal);
        section(p,"跨网络唤醒");
        c=card(p);
        LinearLayout device=row(),names=column();
        via=text("选择转发设备",16,INK,true);line(via);
        viaDetail=hint("请先在设备页连接网络");
        names.addView(via);gap(names,4);names.addView(viaDetail);
        device.addView(names,weight());device.addView(button("切换",2,this::choosePeer));
        c.addView(device);gap(c,10);
        c.addView(hint("在外时，选择家里已开启转发的在线设备，读取目标后再唤醒。"));gap(c,12);
        query=button("读取目标",0,()->confirm("wake-target"));
        sendVia=button("通过对方唤醒",1,()->confirm("wake-via"));
        pair(c,query,sendVia);
        gap(c,14);rule(c);gap(c,12);
        LinearLayout relay=row();
        relayState=text("由本机转发",15,INK,true);
        relay.addView(relayState,weight());
        allow=button("开启转发",0,this::toggleRelay);relay.addView(allow);c.addView(relay);
        gap(c,5);relayHelp=hint("");c.addView(relayHelp);
        gap(p,13);p.addView(hint("需要目标电脑的固件和网卡支持网络唤醒。建议先测试从睡眠唤醒，完全关机后可能无法唤醒。"));gap(p,10);
        mac.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int i,int n,int next){}
            public void onTextChanged(CharSequence s,int i,int old,int n){updatePower();}
            public void afterTextChanged(Editable e){}
        });
        updatePower();
    }
    private void available(Button b,boolean ok){b.setEnabled(ok);b.setAlpha(ok?1f:.48f);}
    void updatePower(){
        if(page!=4 || mac==null || isDestroyed())return;
        boolean opted=BootNotice.enabled(this),active=WakeService.active;
        loginNotice.setText(savingNotice?"保存中…":opted?"关闭":"开启");
        available(loginNotice,!savingNotice);
        startText.setText(opted && !BootNotice.available(this)?"通知已被系统关闭，开机时可能无法收到提醒。":
            "重启解锁后只显示通知，点按才打开 WebNet。不会自动弹窗、共享或开启接入。");
        Mesh.State state=Mesh.state;
        Mesh.Device d=state.byId(peerId);
        via.setText(d==null?"选择转发设备":d.name);
        viaDetail.setText(d==null?"在设备页连接后选择对方":d.ip+"  ·  "+(d.online?"在线":"离线"));
        relayState.setText(active?"正在转发  ·  "+state.relayCount+" 次":"由本机转发");
        relayState.setTextColor(active?GREEN:INK);
        relayHelp.setText(active?(state.relayId.isEmpty()?"正在核对设备…":"仅允许 "+state.relayName+" 唤醒 "+state.relayMac+"。可从通知停止。"):
            "本机留在家中时，可为上方所选设备开启单个目标的转发。网络变化或退出后关闭。");
        allow.setText(active?"停止转发":"开启转发");
        if(active && !state.relayMac.isEmpty() && !value(mac).equals(state.relayMac))mac.setText(state.relayMac);
        boolean filled=!value(mac).isEmpty();
        boolean paired=d!=null && state.self!=null;
        mac.setEnabled(!sending && !active);
        boolean remembered=getSharedPreferences("wake",MODE_PRIVATE).contains("target");
        save.setText(!filled && remembered?"清除目标":"保存目标");
        available(save,!sending && (filled || remembered));
        available(sendLocal,!sending && filled);
        available(query,!sending && paired && !active);
        available(sendVia,!sending && filled && paired && !active);
        if(startingRelay && active && !state.relayId.isEmpty()){
            startingRelay=false;
            message("本次唤醒转发已开启。",false);
        }
        if(stoppingRelay && !active){
            stoppingRelay=false;
            message("唤醒转发已关闭。",false);
        }
        if(WakeService.error!=null)startingRelay=stoppingRelay=false;
        available(allow,!startingRelay && !stoppingRelay && (active || !sending && filled && paired));
    }
    private void saveTarget() {
        try {
            SharedPreferences.Editor edit=getSharedPreferences("wake",MODE_PRIVATE).edit();
            if(value(mac).isEmpty()){
                edit.remove("target").apply();draft="";
                message("已清除保存的唤醒目标。",false);
            }else {
                draft=normal();mac.setText(draft);edit.putString("target",draft).apply();
                message("已在本机保存唤醒目标。",false);
            }
            keyboard(null);updatePower();
        }catch(Exception e){fail(e);}
    }
    private boolean needsNotice(int request){
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},request);
            return true;
        }
        return false;
    }
    private void toggleBoot(){
        if(savingNotice)return;
        try{
            boolean enable=!BootNotice.enabled(this);
            if(enable && needsNotice(BOOT_ALERT))return;
            if(enable && !BootNotice.available(this)){message("请先在系统中允许开机提醒通知。",true);return;}
            savingNotice=true;updatePower();
            jobs.execute(()->{
                boolean success;
                try{BootNotice.set(getApplicationContext(),enable);success=true;}
                catch(Exception e){success=false;}
                final boolean saved=success;
                runOnUiThread(()->{
                    savingNotice=false;
                    if(isDestroyed() || page!=4)return;
                    updatePower();
                    if(saved)message(enable?"已开启开机提醒。系统可能限制后台通知。":"已关闭开机提醒。",false);
                    else message("开机提醒设置未能保存，请重试。",true);
                });
            });
        }catch(Exception e){savingNotice=false;updatePower();message("系统不允许修改开机提醒。",true);}
    }
    @Override public void onRequestPermissionsResult(int request,String[] names,int[] result){
        super.onRequestPermissionsResult(request,names,result);
        if(page!=4 || (request!=BOOT_ALERT && request!=RELAY_ALERT))return;
        if(result.length==0 || result[0]!=PackageManager.PERMISSION_GRANTED){
            message("未获通知权限，已保持关闭。",true);return;
        }
        if(request==BOOT_ALERT && !BootNotice.enabled(this))toggleBoot();
        if(request==RELAY_ALERT && !WakeService.active)confirm("relay-start");
    }
    private void toggleRelay(){
        if(WakeService.active){
            stoppingRelay=true;
            stopService(new Intent(this,WakeService.class));
            message("正在停止转发…",false);
            updatePower();
        }else if(!needsNotice(RELAY_ALERT))confirm("relay-start");
    }
    private void confirm(String operation) {
        if(sending)return;
        keyboard(null);
        try {
            boolean direct=operation.equals("wake-local"),read=operation.equals("wake-target"),setup=operation.equals("relay-start");
            Tunnel t=direct?null:Tunnel.check(peer,peerId);
            if(read){send(operation,t,"","");return;}
            String normalized=normal();mac.setText(normalized);
            String lan=direct||setup?WakeService.local(getSystemService(ConnectivityManager.class)):"";
            String text=setup?"仅允许 "+t.target.name+" ("+t.target.ip+") 读取目标地址并唤醒 "+normalized+"？\n\n仅本次运行有效，可以从通知停止。":
                (direct?"在当前局域网":("通过 "+t.target.name+" ("+t.target.ip+")"))+" 向 "+normalized+" 发送唤醒包？";
            new AlertDialog.Builder(this).setTitle(setup?"确认转发范围":"确认唤醒")
                .setMessage(text).setNegativeButton("取消",null).setPositiveButton(setup?"开启转发":"发送",(dlg,i)->{
                    try {
                        if(t!=null && !Tunnel.check(peer,peerId).network.equals(t.network))throw new IOException("设备已变化，请重新确认。");
                        if((direct||setup) && !lan.equals(WakeService.local(getSystemService(ConnectivityManager.class))))throw new IOException("局域网已变化，请重新确认。");
                        if(setup){
                            startForegroundService(new Intent(this,WakeService.class).putExtra("source",t.target.id)
                                .putExtra("address",t.target.ip).putExtra("localIp",t.local).putExtra("localId",Mesh.state.self.id)
                                .putExtra("lan",lan).putExtra("mac",normalized));
                            startingRelay=true;updatePower();message("正在开启唤醒转发…",false);
                        } else send(operation,t,normalized,lan);
                    }catch(Exception e){fail(e);}
                }).show();
        }catch(Exception e){fail(e);}
    }
    private void send(String op,Tunnel t,String target,String lan){
        if(sending)return;
        sending=true;updatePower();
        boolean read="wake-target".equals(op);
        message(read?"正在读取转发目标…":"正在请求唤醒…",false);
        jobs.execute(()->{
            try{
                JSONObject response=t==null?Mesh.call(op,"MAC",target,"LAN",lan):
                    Mesh.call(op,"MAC",target,"Local",t.local,"ID",t.target.id,"IP",t.target.ip);
                runOnUiThread(()->{
                    sending=false;
                    if(isDestroyed() || page!=4)return;
                    if(t!=null && (!t.target.id.equals(peerId) || Mesh.state.self==null || !t.local.equals(Mesh.state.self.ip))){
                        message("设备已切换，请核对当前状态。",true);
                    }else if(read) {
                        draft=response.optString("MAC");mac.setText(draft);
                        message("已读取目标，请核对后点击「通过对方唤醒」。",false);
                    }else message((t==null?"本机":"转发设备")+"已发送唤醒包。请在设备页确认电脑是否上线。",false);
                    updatePower();
                });
            }catch(Exception e){runOnUiThread(()->{
                sending=false;
                if(!isDestroyed() && page==4){updatePower();fail(e);}
            });}
        });
    }
}
