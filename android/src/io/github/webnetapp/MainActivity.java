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

public final class MainActivity extends WakeUi {
    private static final int PICK=10,PERMISSION=12;
    private Uri tree;
    private Tunnel approvedFolder;
    private Uri approvedUri;
    private String label;
    private boolean fetching,starting;
    private String rendered="";
    private volatile int loginPolls;
    private String measured="",latency="";
    private boolean probing;
    private final BroadcastReceiver changes=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent) {
            if(!busy && (page==2 || page==0))go(page);else navigation();
            if(page==4)updatePower();
            serviceError();handleRequests();
        }
    };
    private void serviceError(){
        if(AccessService.error!=null){message(AccessService.error,true);AccessService.error=null;}
        if(ShareService.error!=null){message(ShareService.error,true);ShareService.error=null;}
        if(ScreenService.error!=null){message(ScreenService.error,true);ScreenService.error=null;}
        if(WakeService.error!=null){resetRelayProgress();message(WakeService.error,true);WakeService.error=null;}
    }
    private final Runnable poll=new Runnable(){
        @Override public void run(){
            if(!visible)return;
            refreshNetwork();
            handler.postDelayed(this,loginPolls>0?600:3500);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setup();
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::onBackPressed);
        peerId=getPreferences(MODE_PRIVATE).getString("selected-node","");
        go(openWake(getIntent())?4:AccessService.OPEN.equals(getIntent().getAction())?0:ShareService.code==null?0:2);
        if(getPreferences(MODE_PRIVATE).getBoolean("connected",false) && Mesh.state.self==null)startNetwork(false);
    }
    private boolean openWake(Intent intent) {
        return WakeService.active && intent!=null && "io.github.webnetapp.OPEN_WAKE".equals(intent.getAction());
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if(openWake(intent) && !busy)go(4);
        else if(!busy && AccessService.OPEN.equals(intent.getAction()))go(0);
        else if(!busy && ShareService.OPEN.equals(intent.getAction()))go(2);
    }
    @Override public void onStart(){
        super.onStart();visible=true;
        getSystemService(NotificationManager.class).cancel(BootNotice.NOTICE);
        IntentFilter f=new IntentFilter(ShareService.UPDATE);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(changes,f,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(changes,f);
        if(!busy && (page==2 || page==0))go(page);else navigation();
        if(page==4)updatePower();
        serviceError();poll.run();handler.post(this::handleRequests);
    }
    @Override public void onStop(){
        visible=false;backgroundRequestUi();handler.removeCallbacks(poll);unregisterReceiver(changes);super.onStop();
    }
    @Override public void onDestroy(){
        releaseRequestUi();disconnect();jobs.shutdownNow();handler.removeCallbacksAndMessages(null);super.onDestroy();
    }
    @Override public void onBackPressed() {
        if(flyout!=null){hideMenu();return;}
        if(busy){cancel();return;}
        if(page==1 && client!=null && !path.equals("/")){up();return;}
        if(page!=0){go(0);return;}
        moveTaskToBack(true);
    }
    @Override void go(int index) {
        if(busy){message("正在传输，请等待或取消。",false);return;}
        if(page==4)rememberDraft();
        int scrollY=index==0 && page==0 && body.getChildCount()>0?body.getChildAt(0).getScrollY():0;
        hideMenu();keyboard(null);
        if(index==2 && ShareService.code!=null)getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if(index!=1 && client!=null)disconnect();
        body.removeAllViews();page=index;
        message(null,false);navigation();
        if(index==0)home();else if(index==1)files();else if(index==2)sharing();else if(index==4)power();else guide();
        body.setBackgroundColor(BG);
        if(scrollY>0 && body.getChildAt(0) instanceof ScrollView){
            View content=body.getChildAt(0);
            content.post(()->content.scrollTo(0,scrollY));
        }
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration cfg){
        super.onConfigurationChanged(cfg);
        if(page==0 && visible && !busy)go(0);
    }
    private void startNetwork(boolean interactive) {
        if(starting)return;
        starting=true;
        message("正在连接内置网络…",false);
        Mesh.network.execute(()->{
            try {
                Mesh.start(this,interactive);
                runOnUiThread(()->{
                    starting=false;
                    if(isDestroyed())return;
                    loginPolls=interactive?50:0;
                    handler.removeCallbacks(poll);poll.run();
                });
            }catch(Exception e){runOnUiThread(()->{starting=false;fail(e);});}
        });
    }
    @Override void refreshNetwork() {
        if(fetching || starting)return;
        fetching=true;
        Mesh.network.execute(()->{
            try {
                Mesh.State now=Mesh.refresh();
                String url=loginPolls>0 && now.self==null?Mesh.call("login").optString("AuthURL"):"";
                runOnUiThread(()->{
                    fetching=false;
                    if(!visible || isDestroyed() || starting)return;
                    if(now.self!=null){
                        loginPolls=0;
                        if(!getPreferences(MODE_PRIVATE).getBoolean("connected",false))
                            getPreferences(MODE_PRIVATE).edit().putBoolean("connected",true).apply();
                    }
                    if(client!=null) {
                        try{if(!Tunnel.check(peer,peerId).network.equals(sessionNetwork))throw new IOException();}
                        catch(Exception e){disconnect();go(1);message("设备身份已变化，请重新连接。",true);}
                    }
                    if(now.self==null){latency=measured="";if(accepting())closeRequests();}
                    // Android may bind the gesture service after the first Activity frame.
                    String uiState=now.toString()+"|"+GestureService.enabled();
                    if(flyout==null && !rendered.equals(uiState)) {
                        rendered=uiState;
                        Mesh.Device chosen=now.byId(peerId);
                        if(chosen==null && !now.peers.isEmpty() && peer.isEmpty() && peerId.isEmpty())chosen=now.peers.get(0);
                        if(chosen==null || !chosen.online || !chosen.ip.equals(peer))latency=measured="";
                        if(chosen!=null){peerId=chosen.id;peer=chosen.ip;}
                        else peer="";
                        if(page==0)go(0);
                        else if(!busy && client==null)navigation();
                        if(page==4)updatePower();
                    }
                    handleRequests();
                    if("NeedsMachineAuth".equals(now.status))loginPolls=0;
                    if(loginPolls>0) {
                        if(url.startsWith("https://login.tailscale.com/a/")){
                            loginPolls=0;
                            message("在浏览器里登录后返回 WebNet。",false);
                            browser(url);
                        }else if(--loginPolls==0)message("获取登录链接超时，请检查网络后重试。",true);
                    }
                });
            }catch(Exception e){runOnUiThread(()->{fetching=false;if(visible)fail(e);});}
        });
    }
    private void account(){
        if(Mesh.state.self==null){startNetwork(true);return;}
        new AlertDialog.Builder(this).setTitle("网络与登录").setMessage("断开会停止共享、远控和唤醒转发。退出账号还将清除此手机记住的免确认授权。")
            .setPositiveButton("断开网络",(d,i)->leave(false)).setNeutralButton("退出账号",(d,i)->leave(true))
            .setNegativeButton("取消",null).show();
    }
    private void leave(boolean logout) {
        starting=true;loginPolls=0;
        closeRequests();disconnect();
        stopService(new Intent(this,ScreenService.class));stopService(new Intent(this,ShareService.class));
        stopService(new Intent(this,WakeService.class));
        getPreferences(MODE_PRIVATE).edit().remove("selected-node").putBoolean("connected",false).apply();
        peer=peerId="";message("正在断开…",false);
        Mesh.network.execute(()->{
            try{Mesh.stop(logout);runOnUiThread(()->{starting=false;if(!isDestroyed()){go(0);message(logout?"已退出账号。":"已断开网络。",false);}});}
            catch(Exception e){runOnUiThread(()->{starting=false;go(0);fail(e);});}
        });
    }
    private void home() {
        Mesh.State net=Mesh.state;
        boolean ok=net.self!=null;
        LinearLayout content=scroll("我的设备");
        LinearLayout p=content,access=content;
        if(getResources().getConfiguration().screenWidthDp>=760){
            LinearLayout panels=row();panels.setGravity(Gravity.TOP);
            p=column();access=column();
            panels.addView(p,weight());gap(panels,18);panels.addView(access,weight());
            content.addView(panels,FILL,WRAP);
        }
        gap(p,14);
        LinearLayout c=card(p),info=row();
        ImageView device=icon(R.drawable.phone,BLUE,44);pad(device,10,10);device.setBackground(shape(SOFT,11,0));
        info.addView(device);gap(info,12);
        LinearLayout names=column();
        TextView name=text(ok?net.self.name:Build.MODEL,17,INK,true);line(name);names.addView(name);gap(names,5);
        names.addView(hint(ok?net.self.ip:"在另一台设备上使用同一个账号"));info.addView(names,weight());
        if(ok){
            ImageView copy=icon(R.drawable.copy,MUTED,44);pad(copy,12,12);copy.setContentDescription("复制本机 IP");
            copy.setBackground(ripple(WHITE,8,0));copy.setOnClickListener(v->{
                getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("WebNet IP",net.self.ip));notifyUser("已复制本机 IP");
            });info.addView(copy);
        }
        c.addView(info);gap(c,12);rule(c);gap(c,7);
        TextView local=hint(ok?"●  已连接":net.status.equals("NeedsLogin")?"○  等待网页登录":net.status.equals("NeedsMachineAuth")?"○  等待管理员批准":net.status.equals("Starting")?"○  正在连接":"○  未连接");
        local.setTextColor(ok?GREEN:MUTED);
        LinearLayout state=row();state.addView(local,weight());
        state.addView(button(ok?"管理网络":net.status.equals("NeedsLogin")?"打开登录页":"登录并连接",ok?2:1,this::account));c.addView(state);
        if(!ok) {
            section(access,"只需要 WebNet");c=card(access);
            c.addView(text("连接你的手机和电脑",17,INK,true));gap(c,8);
            c.addView(hint("登录会打开 Tailscale 官方网页。完成后返回，已连接的设备会出现在这里。"));gap(c,15);
            rule(c);gap(c,14);
            c.addView(text("远程控制",15,INK,true));gap(c,5);
            c.addView(hint("点击、拖动和滚动。每次询问，或仅对指定设备免确认。"));gap(c,15);
            c.addView(text("文件互访",15,INK,true));gap(c,5);c.addView(hint("只读分享选定的文件夹，浏览图片和保存文件。"));
            gap(c,12);c.addView(button("系统后台设置",0,this::backgroundSettings),FILL,WRAP);
            return;
        }
        section(p,"目标设备   ·   "+net.peers.size());c=card(p);
        target(c);gap(c,8);
        LinearLayout probe=row();
        probe.addView(hint(probing?"正在测试…":peerId.equals(measured) && !latency.isEmpty()?latency:"连接方式与延迟"),weight());
        probe.addView(button("测试连接",2,this::probe));c.addView(probe);
        gap(c,8);
        pair(c,button("浏览文件",0,()->go(1)),button("请求控制",1,this::desktop));
        remoteSettings(access);
        gap(content,12);
    }
    private void probe(){
        if(probing)return;
        try{
            Tunnel t=Tunnel.check(peer,peerId);
            probing=true;go(0);
            new Thread(()->{
                try {
                    String label=Mesh.call("probe","ID",t.target.id,"Local",t.local,"IP",t.target.ip).optString("Probe");
                    runOnUiThread(()->{
                        measured=t.target.id;latency=label;probing=false;
                        if(page==0 && !isDestroyed() && !busy)go(0);
                    });
                }catch(Exception e){runOnUiThread(()->{
                    measured="";probing=false;
                    if(page==0 && !isDestroyed() && !busy){go(0);fail(e);}
                });}
            },"webnet-latency").start();
        }catch(Exception e){fail(e);}
    }
    @Override void remember(String ip) {
        Mesh.Device p=Mesh.state.byAddress(ip);
        if(p!=null)getPreferences(MODE_PRIVATE).edit().putString("selected-node",p.id).apply();
    }
    @Override void choosePeer() {
        Mesh.State net=Mesh.state;
        if(net.self==null){message("请先在设备页登录并连接。",true);return;}
        if(net.peers.isEmpty()){message("还没有其他设备。请在另一端登录 WebNet。",false);refreshNetwork();return;}
        if(page==4)rememberDraft();
        LinearLayout layout=column();pad(layout,16,12);
        EditText search=input("搜索名称或 IP","",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        layout.addView(search,FILL,WRAP);gap(layout,10);
        ListView list=new ListView(this);list.setDividerHeight(0);
        layout.addView(list,FILL,Math.min(dp(355),Math.max(dp(94),net.peers.size()*dp(70))));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("选择设备").setView(layout).setNegativeButton("取消",null).create();
        ArrayList<Mesh.Device> filtered=new ArrayList<>(net.peers);
        BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){return filtered.size();}
            public Object getItem(int index){return filtered.get(index);}
            public long getItemId(int index){return index;}
            public View getView(int i,View recycled,ViewGroup parent){
                Mesh.Device device=filtered.get(i);
                LinearLayout item=row();pad(item,9,10);item.setBackground(ripple(device.id.equals(peerId)?SOFT:WHITE,8,0));
                item.addView(icon("android".equals(device.os)?R.drawable.phone:R.drawable.remote,MUTED,23));gap(item,10);
                LinearLayout details=column();
                TextView title=text(device.name,15,INK,true);line(title);details.addView(title);gap(details,4);
                details.addView(hint(device.ip+(device.route.isEmpty()?"":"   ·   "+device.route)));item.addView(details,weight());
                item.addView(text(device.online?"在线":"离线",12,device.online?GREEN:MUTED,false));
                return item;
            }
        };
        list.setAdapter(adapter);
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void afterTextChanged(Editable s){}
            public void onTextChanged(CharSequence s,int start,int before,int count){
                String q=s.toString().trim().toLowerCase(Locale.ROOT);
                filtered.clear();
                for(Mesh.Device d:net.peers)if(d.description().toLowerCase(Locale.ROOT).contains(q))filtered.add(d);
                adapter.notifyDataSetChanged();
            }
        });
        list.setOnItemClickListener((parent,v,i,id)->{
            Mesh.Device chosen=filtered.get(i);
            peerId=chosen.id;peer=chosen.ip;remember(peer);
            disconnect();dialog.dismiss();go(page);
        });
        dialog.show();
    }
    private void browser(String url) {
        try {startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
        catch(Exception e){message("未找到可打开网页的浏览器。",true);}
    }
    @Override void menuAction(int group,int action) {
        if(busy)return;
        if(group==0){
            if(action==0)desktop();
            else if(action==1)go(0);
            else revoke(false);
        }else if(group==1) {
            if(action==2)choosePeer();else go(action+1);
        }else if(action==2)go(3);else if(action==1){refreshNetwork();notifyUser("正在刷新设备");}else account();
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
            gap(p,12);p.addView(hint(ShareService.direct?
                "指定电脑可在「远程文件」直接点「连接」，访问码留空。旧版仍可输入上方访问码。":
                "电脑选中这部手机，打开「远程文件」，填入访问码后点「连接」。"));
            gap(p,9);p.addView(hint("切到后台或划掉界面仍会共享，可从通知栏停止。"));
        } else {
            section(p,"允许访问的设备");
            LinearLayout c=card(p);target(c);gap(c,9);
            c.addView(hint("仅向这台设备只读共享一个文件夹。切到后台或划掉应用后，通知栏可停止共享。"));
            section(p,"共享范围");c=card(p);
            c.addView(text(tree==null?"尚未选择文件夹":label,16,INK,true));gap(c,8);
            c.addView(hint("请在系统选择器中选择本地子文件夹。隐藏项将被跳过。"));gap(c,13);
            pair(c,button("选择文件夹",0,this::pick),button("开启只读共享",1,this::confirmShare));
            gap(p,14);p.addView(hint("连接电脑时可选「仅凭设备连接」，只对本次共享生效。远控权限不能用于读取文件。"));
        }
    }
    private void pick(){
        try{
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),PICK);
        }catch(Exception e){fail(e);}
    }
    private boolean grantDirect;
    private void confirmShare(){
        try {
            Tunnel t=Tunnel.check(peer,peerId);
            if(tree==null){pick();return;}
            Uri folder=tree;
            CheckBox direct=new CheckBox(this);direct.setText("仅凭设备连接（指定电脑可免填访问码）");
            direct.setTextSize(14);direct.setTextColor(INK);direct.setChecked(false);
            LinearLayout settings=column();pad(settings,16,6);settings.addView(direct);
            new AlertDialog.Builder(this).setTitle("确认只读共享")
                .setMessage("允许 "+t.target.name+" ("+peer+") 读取「"+label+"」及其子目录？\n\n划掉 WebNet 后仍会共享，点通知中的「停止共享」可立即关闭。")
                .setView(settings).setPositiveButton("开启",(d,i)->{
                    approvedFolder=t;approvedUri=folder;grantDirect=direct.isChecked();
                    if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},PERMISSION);
                    else startSharing();
                }).setNegativeButton("取消",null).show();
        }catch(Exception e){fail(e);}
    }
    private void startSharing(){
        Tunnel t=approvedFolder;Uri folder=approvedUri;
        approvedFolder=null;approvedUri=null;
        try{
            if(t==null || !t.network.equals(Tunnel.check(peer,peerId).network) || !t.target.ip.equals(peer) ||
               folder==null || !folder.equals(tree))throw new IOException("设备或目录已变化，请重新确认。");
            if(!getSystemService(NotificationManager.class).areNotificationsEnabled())throw new IOException("请允许共享通知，方便随时停止。");
            // The service needs a temporary read grant for the selected tree and
            // its children when Android removes the picker Activity's task.
            Intent start=new Intent(this,ShareService.class).setData(folder)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
                .putExtra("peerId",peerId).putExtra("peer",peer).putExtra("label",label)
                .putExtra("network",t.network).putExtra("direct",grantDirect);
            startForegroundService(start);remember(peer);
        }catch(Exception ex){fail(ex);}
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] result) {
        super.onRequestPermissionsResult(request,permissions,result);
        if(request!=PERMISSION)return;
        if(result.length>0 && result[0]==PackageManager.PERMISSION_GRANTED)startSharing();
        else {approvedFolder=null;approvedUri=null;message("未开启共享，需要先允许通知。",true);}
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
        section(p,"01   连接设备");
        LinearLayout c=card(p);c.addView(hint("在手机和电脑的 WebNet 中登录同一 Tailscale 账号。内置网络只供 WebNet 使用，选择以 webnet- 开头的设备即可。"));
        gap(c,9);c.addView(button("网络与登录",0,this::account),FILL,WRAP);
        section(p,"02   远控与信任");c=card(p);
        c.addView(hint("选择电脑并开启后台接入，再从通知查看请求。提前授权可让指定电脑在 10 分钟内直接连一次，锁屏或断开后需重新授权。手动开启远程手势后才能操作。控制电脑时点「全屏」收起工具栏，点顶部手柄恢复。"));
        gap(c,9);c.addView(button("撤销全部信任",0,()->revoke(true)),FILL,WRAP);
        section(p,"03   访问共享文件");c=card(p);
        c.addView(hint("选定一台设备和一个文件夹，向对方提供本次访问码。仅凭设备连接需单独确认。后台接入与文件共享权限独立，通知栏可分别关闭。支持现有 Twig WebDAV 共享。"));
        section(p,"04   启动与唤醒");c=card(p);
        c.addView(hint("开机提醒只显示通知。唤醒电脑需要有线网卡支持网络唤醒。手机在外网时，请在家中另一台在线设备上为本机开启唤醒转发。"));
        gap(c,8);c.addView(button("启动与唤醒",0,()->go(4)),FILL,WRAP);
        gap(p,16);p.addView(button("WebNet  2.2.0    ·    GitHub",2,()->browser("https://github.com/13115827885/WebNet")),FILL,WRAP);
    }
}
