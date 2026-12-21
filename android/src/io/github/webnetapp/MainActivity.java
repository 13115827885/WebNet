package io.github.webnetapp;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public final class MainActivity extends FilesUi {
    private static final int PICK=10,PERMISSION=12;
    private static final String TS_URL="https://pkgs.tailscale.com/stable/#android";
    private static final String RD_URL="https://github.com/rustdesk/rustdesk/releases/latest";
    private static final String TWIG_URL="https://github.com/dev2ex/twig/releases/latest";
    private EditText remoteId;
    private TextView localIp,localStatus;
    private Button connect;
    private Uri tree;
    private String label;
    private boolean visible;
    private final BroadcastReceiver changes=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent) {if(page==2)go(2);else navigation();serviceError();}
    };
    private void serviceError() {
        if(ShareService.error!=null){message(ShareService.error,true);ShareService.error=null;}
    }
    private final Runnable poll=new Runnable(){
        @Override public void run(){
            if(!visible)return;
            refreshNetwork();
            handler.postDelayed(this,3500);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setup();
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::onBackPressed);
        peer=getPreferences(MODE_PRIVATE).getString("last-peer","");
        go(ShareService.code==null?0:2);
    }
    @Override public void onStart(){
        super.onStart();visible=true;
        IntentFilter f=new IntentFilter(ShareService.UPDATE);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(changes,f,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(changes,f);
        if(page==2)go(2);else navigation();
        serviceError();poll.run();
    }
    @Override public void onStop(){
        visible=false;handler.removeCallbacks(poll);unregisterReceiver(changes);super.onStop();
    }
    @Override public void onDestroy(){
        disconnect();jobs.shutdownNow();handler.removeCallbacksAndMessages(null);super.onDestroy();
    }
    @Override public void onBackPressed() {
        if(flyout!=null){hideMenu();return;}
        if(busy){cancel();return;}
        if(page==1 && client!=null && !path.equals("/")){up();return;}
        if(page!=0){go(0);return;}
        if(Build.VERSION.SDK_INT>=33)moveTaskToBack(true);else super.onBackPressed();
    }
    @Override void go(int index) {
        if(busy){message("正在传输，请等待或取消。",false);return;}
        hideMenu();keyboard(null);
        if(peerInput!=null)peer=value(peerInput);
        if(index!=1 && client!=null)disconnect();
        peerInput=null;body.removeAllViews();page=index;
        message(null,false);navigation();
        if(index==0)home();else if(index==1)files();else if(index==2)sharing();else guide();
        body.setAlpha(.75f);body.animate().alpha(1f).setDuration(125).start();
    }
    void refreshNetwork() {
        Tunnel net=Tunnel.find(this);
        if(client!=null && (net==null || !net.network.equals(sessionNetwork))) {
            disconnect();if(page==1)go(1);
            message("组网连接已变化，请重新连接共享。",true);
        }
        if(page!=0)return;
        boolean ok=net!=null;
        localStatus.setText(ok?"●  Tailscale 已连接":"○  未检测到组网连接");
        localStatus.setTextColor(ok?GREEN:MUTED);
        localIp.setText(ok?net.local:"登录后显示本机 IP");
        connect.setText(ok?"管理网络":"连接网络");
    }
    private void home() {
        LinearLayout p=scroll("我的设备");gap(p,16);
        LinearLayout c=card(p),info=row();
        ImageView device=icon(R.drawable.phone,BLUE,44);pad(device,10,10);device.setBackground(shape(SOFT,11,0));
        info.addView(device);gap(info,12);
        LinearLayout names=column();
        TextView name=text(Build.MODEL,17,INK,true);line(name);names.addView(name);gap(names,5);
        localIp=hint("");names.addView(localIp);info.addView(names,weight());
        ImageView copy=icon(R.drawable.copy,MUTED,44);pad(copy,12,12);copy.setContentDescription("复制本机 IP");
        copy.setBackground(ripple(WHITE,8,0));copy.setOnClickListener(v->{
            Tunnel net=Tunnel.find(this);
            if(net==null){message("请先连接 Tailscale。",true);return;}
            getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("WebNet IP",net.local));notifyUser("已复制本机 IP");
        });
        info.addView(copy);c.addView(info);gap(c,12);rule(c);gap(c,8);
        localStatus=hint("");connect=button("连接网络",2,()->tailscale(Tunnel.find(this)==null));
        LinearLayout state=row();state.addView(localStatus,weight());state.addView(connect);c.addView(state);
        section(p,"目标设备");c=card(p);
        target(c);gap(c,8);c.addView(hint("在 Tailscale 设备列表中复制对方的 IPv4 地址。"));
        gap(c,12);pair(c,button("选择设备",0,this::choosePeer),button("浏览文件",1,()->go(1)));
        section(p,"远程桌面");c=card(p);
        remoteId=input("RustDesk 数字 ID（选填）","",InputType.TYPE_CLASS_NUMBER);
        remoteId.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        remoteId.setOnEditorActionListener((v,i,e)->{if(i==android.view.inputmethod.EditorInfo.IME_ACTION_DONE){desktop(false);return true;}return false;});
        c.addView(remoteId,FILL,WRAP);gap(c,9);
        c.addView(hint("留空时使用上面的设备 IP，对方需开启直接 IP 访问。"));
        gap(c,13);pair(c,button("打开 RustDesk",0,()->launch(Tunnel.RD)),button("连接桌面",1,()->desktop(false)));
        gap(p,12);refreshNetwork();
    }
    void remember(String ip) {
        if(!DavClient.tailIP(ip))return;
        SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        ArrayList<String> addresses=new ArrayList<>(Arrays.asList(prefs.getString("recent","").split(",")));
        addresses.remove(ip);addresses.remove("");addresses.add(0,ip);
        prefs.edit().putString("recent",TextUtils.join(",",addresses.subList(0,Math.min(addresses.size(),6)))).putString("last-peer",ip).apply();
    }
    private void choosePeer() {
        String recent=getPreferences(MODE_PRIVATE).getString("recent","");
        if(recent.isEmpty()){launch(Tunnel.TS);return;}
        String[] ips=recent.split(",");
        new AlertDialog.Builder(this).setTitle("最近使用的地址").setItems(ips,(d,i)->peerInput.setText(ips[i]))
            .setPositiveButton("打开 Tailscale",(d,i)->launch(Tunnel.TS))
            .setNeutralButton("清空记录",(d,i)->{getPreferences(MODE_PRIVATE).edit().clear().apply();peerInput.setText("");peer="";}).show();
    }
    private void browser(String url) {
        try {startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
        catch(ActivityNotFoundException e) {
            getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("WebNet",url));message("未找到浏览器，已复制官方下载链接。",false);
        }
    }
    private void install(String pkg){
        String name=pkg.equals(Tunnel.TS)?"Tailscale":pkg.equals(Tunnel.RD)?"RustDesk":"Twig";
        String url=pkg.equals(Tunnel.TS)?TS_URL:pkg.equals(Tunnel.RD)?RD_URL:TWIG_URL;
        new AlertDialog.Builder(this).setTitle("安装 "+name).setMessage("此功能需要 "+name+"。是否打开官方下载页面？")
            .setPositiveButton("前往下载",(d,i)->browser(url)).setNegativeButton("取消",null).show();
    }
    private void launch(String pkg) {
        Intent app=getPackageManager().getLaunchIntentForPackage(pkg);
        if(app==null){install(pkg);return;}
        try{startActivity(app);}catch(Exception e){fail(e);}
    }
    private void tailscale(boolean connect) {
        if(!connect || getPackageManager().getLaunchIntentForPackage(Tunnel.TS)==null){launch(Tunnel.TS);return;}
        try{
            startActivity(new Intent("com.tailscale.ipn.CONNECT_VPN").setPackage(Tunnel.TS));
            message("已请求连接。首次使用请在 Tailscale 中登录并允许 VPN。",false);
        }catch(ActivityNotFoundException e){launch(Tunnel.TS);}
    }
    private void desktop(boolean direct) {
        try {
            String id=!direct && page==0?value(remoteId):"";
            if(getPackageManager().getLaunchIntentForPackage(Tunnel.RD)==null){install(Tunnel.RD);return;}
            if(id.isEmpty()){id=peerInput==null?peer:value(peerInput);Tunnel.check(this,id);remember(id);}
            else if(!id.matches("[0-9]{6,16}"))throw new IOException("RustDesk ID 需要 6–16 位数字。");
            Intent open=new Intent(Intent.ACTION_VIEW,Uri.parse("rustdesk://connection/new/"+id)).setPackage(Tunnel.RD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(open);
        }catch(ActivityNotFoundException e){launch(Tunnel.RD);}
        catch(Exception e){fail(e);}
    }
    @Override void menuAction(int group,int action) {
        if(busy)return;
        if(group==0){
            if(action==0)desktop(true);
            else if(action==1){go(0);keyboard(remoteId);}
            else launch(Tunnel.RD);
        }else if(group==1) {
            if(action==2)launch(Tunnel.TWIG);else go(action+1);
        }else if(action==2)go(3);else tailscale(action==0);
    }
    private void sharing() {
        LinearLayout p=scroll("本机共享");
        String code=ShareService.code;
        if(code!=null) {
            gap(p,16);LinearLayout c=card(p);
            c.addView(text("●  正在只读共享",16,GREEN,true));gap(c,12);
            c.addView(hint("文件夹    "+ShareService.label+"\n允许设备    "+ShareService.peer));
            gap(c,14);rule(c);gap(c,14);
            c.addView(text(ShareService.ip+"  ·  8787",18,INK,true));
            gap(c,8);c.addView(hint("账号  webnet     /     本次访问码"));gap(c,6);
            TextView secret=text(code,24,BLUE,true);secret.setTypeface(android.graphics.Typeface.MONOSPACE);c.addView(secret);
            gap(c,16);c.addView(button("停止共享",3,()->stopService(new Intent(this,ShareService.class))),FILL,WRAP);
            gap(p,15);p.addView(hint("在对方 WebNet 或 Twig 中填写以上信息。请只把访问码告诉对方，使用后及时停止共享。"));
        } else {
            section(p,"允许访问的设备");
            LinearLayout c=card(p);target(c);gap(c,9);
            c.addView(hint("只允许这个 Tailscale IP 读取所选文件夹及其子目录，访问码每次重新生成。"));
            section(p,"共享范围");c=card(p);
            c.addView(text(tree==null?"尚未选择文件夹":label,16,INK,true));gap(c,8);
            c.addView(hint("请在系统选择器中选择本地子文件夹。隐藏项将被跳过。"));gap(c,13);
            pair(c,button("选择文件夹",0,this::pick),button("开启只读共享",1,this::confirmShare));
        }
        section(p,"使用 Twig");LinearLayout c=card(p);
        c.addView(hint("也可以在 Twig 里打开指定目录，点按 WiFi 共享并设置只读和强密码。结束后请在 Twig 中停止。"));
        gap(c,12);c.addView(button("打开 Twig",0,()->launch(Tunnel.TWIG)),FILL,WRAP);
    }
    private void pick(){
        try{
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),PICK);
        }catch(Exception e){fail(e);}
    }
    private void confirmShare(){
        try {
            peer=value(peerInput);Tunnel.check(this,peer);
            if(tree==null){pick();return;}
            new AlertDialog.Builder(this).setTitle("确认只读共享")
                .setMessage("允许 "+peer+" 读取「"+label+"」及其子目录？\n请确认这是受信任设备。")
                .setPositiveButton("开启",(d,i)->{
                    if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},PERMISSION);
                    else startSharing();
                }).setNegativeButton("取消",null).show();
        }catch(Exception e){fail(e);}
    }
    private void startSharing(){
        try{
            Tunnel.check(this,peer);
            Intent start=new Intent(this,ShareService.class).setData(tree).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra("peer",peer).putExtra("label",label);
            startForegroundService(start);remember(peer);
        }catch(Exception ex){fail(ex);}
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] result) {
        super.onRequestPermissionsResult(request,permissions,result);
        if(request==PERMISSION && tree!=null)startSharing();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null)return;
        Uri uri=data.getData();
        if(request==PICK) {
            try {
                String id=DocumentsContract.getTreeDocumentId(uri);
                if(id.endsWith(":") || id.equals("/") || !DocumentsContract.isTreeUri(uri))throw new IOException("请选一个子文件夹。");
                tree=uri;label=id.substring(Math.max(id.lastIndexOf('/'),id.lastIndexOf(':'))+1);
                go(2);
            }catch(Exception e){fail(e);}
        }else if(request==SAVE)saveTo(uri);
    }
    private void guide(){
        LinearLayout p=scroll("使用指南");
        section(p,"01   添加设备");
        LinearLayout c=card(p);c.addView(hint("两端在 Tailscale 登录同一网络。复制另一台设备的 IPv4 地址，粘贴到 WebNet。最近使用的地址仅保存在本机。"));
        gap(c,9);c.addView(button("打开 Tailscale",0,()->launch(Tunnel.TS)),FILL,WRAP);
        section(p,"02   连接远程桌面");c=card(p);
        c.addView(hint("IP 直连需对方在 RustDesk 设置中启用直接 IP 访问，默认端口 21118。数字 ID 使用 RustDesk 自身的连接路径。安卓作为被控端需手动启动屏幕共享并授权。"));
        gap(c,9);c.addView(button("打开 RustDesk",0,()->launch(Tunnel.RD)),FILL,WRAP);
        section(p,"03   访问共享文件");c=card(p);
        c.addView(hint("共享端选择允许访问的设备 IP 和文件夹，开启共享。在另一端的「文件」中使用 webnet、端口 8787 和访问码。使用 Twig 时按它的实际配置填写，注意局域网也可能访问 Twig。"));
        gap(c,9);c.addView(button("打开 Twig",0,()->launch(Tunnel.TWIG)),FILL,WRAP);
        gap(p,16);p.addView(button("WebNet  1.0.0    ·    GitHub",2,()->browser("https://github.com/13115827885/WebNet")),FILL,WRAP);
    }
}
