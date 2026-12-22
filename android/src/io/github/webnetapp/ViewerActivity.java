package io.github.webnetapp;

import android.app.AlertDialog;
import android.content.pm.ActivityInfo;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;

public final class ViewerActivity extends Ui {
    private volatile Mesh.SocketLink stream;
    private volatile boolean done;
    private final BlockingQueue<byte[]> actions=new ArrayBlockingQueue<>(18);
    private RemoteCanvas picture;
    private TextView name,info,caption;
    private View indicator,handle,top,controls;
    private LinearLayout tools;
    private Button direct,track,rotate,full;
    private final Handler main=new Handler(Looper.getMainLooper());
    private int mode;
    private boolean fullscreen,landscape,hasFrame;

    @Override void go(int index){finish();}
    @Override void menuAction(int g,int a){}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        Window window=getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_SECURE);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::onBackPressed);
        root=new FrameLayout(this);
        root.setBackgroundColor(0xff111720);
        if(Build.VERSION.SDK_INT>=30){
            window.setDecorFitsSystemWindows(false);
            window.setNavigationBarContrastEnforced(false);
            root.setOnApplyWindowInsetsListener((v,insets)->{
                Insets i=insets.getInsets(WindowInsets.Type.displayCutout()|(fullscreen?0:WindowInsets.Type.systemBars()));
                v.setPadding(i.left,i.top,i.right,i.bottom);
                return WindowInsets.CONSUMED;
            });
        }else{
            window.setStatusBarColor(0xff111720);
            window.getDecorView().setSystemUiVisibility(0);
        }
        LinearLayout layout=column();
        root.addView(layout,FILL,FILL);
        top=titleBar();layout.addView(top,FILL,WRAP);
        FrameLayout stage=new FrameLayout(this);
        picture=new RemoteCanvas(this);stage.addView(picture,FILL,FILL);
        info=text("正在连接…",15,0xffe3eaf2,false);info.setGravity(Gravity.CENTER);pad(info,26,10);
        stage.addView(info,new FrameLayout.LayoutParams(FILL,WRAP,Gravity.CENTER));
        layout.addView(stage,new LinearLayout.LayoutParams(FILL,0,1));
        controls=controlBar();
        controls.setVisibility(View.GONE);
        layout.addView(controls,FILL,WRAP);
        handle=restoreHandle();
        root.addView(handle,new FrameLayout.LayoutParams(dp(76),dp(48),Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        handle.setVisibility(View.GONE);
        setContentView(root);
        if(Build.VERSION.SDK_INT>=30)window.getInsetsController().setSystemBarsAppearance(0,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        try {
            Tunnel target=Tunnel.check(getIntent().getStringExtra("peer"),getIntent().getStringExtra("id"));
            name.setText(target.target.name);
            new Thread(()->request(target),"webnet-viewer").start();
        }catch(Exception ex){ended(ex.getMessage());}
    }
    private View titleBar(){
        LinearLayout bar=row();pad(bar,12,4);bar.setBackgroundColor(WHITE);
        indicator=new View(this);indicator.setBackground(shape(0xff8797aa,5,0));
        bar.addView(indicator,dp(9),dp(9));gap(bar,10);
        LinearLayout titles=column();
        name=text("WebNet",15,INK,true);line(name);titles.addView(name);
        gap(titles,2);
        caption=text("等待连接",12,MUTED,false);line(caption);titles.addView(caption);
        bar.addView(titles,weight());gap(bar,5);
        full=tool("全屏",this::toggleTools);
        full.setVisibility(View.GONE);full.setTextColor(BLUE);
        full.setBackground(ripple(SOFT,8,0));
        android.graphics.drawable.Drawable glyph=getDrawable(R.drawable.full_screen).mutate();
        glyph.setBounds(0,0,dp(19),dp(19));glyph.setTint(BLUE);
        full.setCompoundDrawables(glyph,null,null,null);full.setCompoundDrawablePadding(dp(5));
        bar.addView(full);gap(bar,9);
        Button leave=tool("断开",this::finish);
        leave.setTextColor(ERROR);leave.setBackground(ripple(0xfffcecef,8,0));bar.addView(leave);
        return bar;
    }
    private View controlBar(){
        HorizontalScrollView sc=new HorizontalScrollView(this);
        sc.setFillViewport(true);sc.setHorizontalScrollBarEnabled(false);sc.setBackgroundColor(WHITE);
        tools=row();tools.setGravity(Gravity.CENTER);pad(tools,8,5);
        sc.addView(tools,WRAP,WRAP);return sc;
    }
    private View restoreHandle(){
        FrameLayout touch=new FrameLayout(this);touch.setContentDescription("展开工具栏");
        touch.setFocusable(true);touch.setOnClickListener(v->toggleTools());
        ImageView arrow=icon(R.drawable.expand_bar,WHITE,24);
        arrow.setBackground(shape(0xd524303e,14,0x55ffffff));pad(arrow,14,3);
        FrameLayout.LayoutParams position=new FrameLayout.LayoutParams(dp(56),dp(27),Gravity.CENTER_HORIZONTAL|Gravity.TOP);
        position.topMargin=dp(5);touch.addView(arrow,position);
        return touch;
    }
    private Button tool(String label,Runnable action){
        Button b=button(label,2,action);line(b);b.setTextColor(INK);
        b.setMinimumHeight(dp(48));b.setMinimumWidth(dp(48));pad(b,11,6);return b;
    }
    private void divider(){
        gap(tools,6);
        View line=new View(this);line.setBackgroundColor(LINE);
        tools.addView(line,Math.max(1,dp(.7f)),dp(23));gap(tools,6);
    }
    private void connection(int reply){
        if(done)return;
        mode=reply;picture.connected(reply);
        caption.setText("已连接 · 等待画面");info.setText("正在载入画面…");
        if(reply==RemoteWire.MOUSE){
            LinearLayout modes=row();modes.setBackground(shape(0xffeef1f5,9,0));pad(modes,2,2);
            direct=tool("触控",()->usePad(false));
            track=tool("触控板",()->usePad(true));
            modes.addView(direct);modes.addView(track);tools.addView(modes);usePad(false);
            divider();
        }else if(reply==RemoteWire.TOUCH){
            tools.addView(tool("返回",()->send(RemoteWire.BACK,0,0,0,0,0)));
            tools.addView(tool("主屏幕",()->send(RemoteWire.HOME,0,0,0,0,0)));
            divider();
        }
        tools.addView(tool("适应",()->picture.fit(false)));
        tools.addView(tool("铺满",()->picture.fit(true)));
        if(getResources().getConfiguration().smallestScreenWidthDp<600){
            rotate=tool("横屏",()->{
                landscape=!landscape;
                setRequestedOrientation(landscape?ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                rotate.setText(landscape?"自动":"横屏");
            });
            tools.addView(rotate);
        }
        if(mode==RemoteWire.MOUSE){
            divider();
            tools.addView(tool("右键",picture::rightClick));
            tools.addView(tool("上滚",()->picture.scroll(true)));
            tools.addView(tool("下滚",()->picture.scroll(false)));
        }
        divider();
        ImageView help=icon(R.drawable.help_outline,MUTED,48);
        help.setContentDescription("操作说明");pad(help,13,13);
        help.setBackground(ripple(WHITE,8,0));help.setOnClickListener(v->instructions());
        tools.addView(help);
    }
    private void usePad(boolean enabled){
        picture.setPad(enabled);
        for(Button b:new Button[]{direct,track}){
            boolean on=(b==track)==enabled;
            b.setSelected(on);b.setTextColor(on?BLUE:MUTED);
            b.setBackground(ripple(on?WHITE:Color.TRANSPARENT,7,on?LINE:0));
        }
        if(hasFrame)caption.setText(enabled?"触控板 · 滑动定位，轻点单击":"直接触控 · 双指轻点收放工具栏");
    }
    private void instructions(){
        String specific=mode==RemoteWire.MOUSE?
            "触控  ·  单指轻点、拖动，长按右键。适应时双指上下滑动可滚动页面。\n\n触控板  ·  滑动移动指针，轻点单击。轻点两次并在第二次按住拖动可拖拽。\n\n":
            mode==RemoteWire.WATCH?"仅观看  ·  对方尚未开放远程手势。\n\n":"单指轻点、滑动，底栏可返回或回到主屏幕。\n\n";
        new AlertDialog.Builder(this).setTitle("操作说明").setMessage(specific+
            "双指捏合缩放，放大后双指拖动画面。左右滑动底栏可查看更多操作。\n\n点「全屏」或双指轻点可隐藏两栏。点顶部浮标、画面外留白或按返回键可恢复。")
            .setPositiveButton("知道了",null).show();
    }
    private void showFrame(Bitmap frame){
        if(!hasFrame){
            hasFrame=true;info.setVisibility(View.GONE);
            caption.setText(mode==RemoteWire.MOUSE?"直接触控 · 双指轻点收放工具栏":
                mode==RemoteWire.WATCH?"仅观看 · 对方尚未开启手势":"触控 · 双指轻点收放工具栏");
            indicator.setBackground(shape(GREEN,5,0));controls.setVisibility(View.VISIBLE);full.setVisibility(View.VISIBLE);
        }
        picture.frame(frame);
    }
    void toggleTools(){if(hasFrame && !done)showTools(!fullscreen);}
    private void showTools(boolean hide){
        fullscreen=hide;
        top.setVisibility(hide?View.GONE:View.VISIBLE);
        controls.setVisibility(hide || !hasFrame?View.GONE:View.VISIBLE);
        handle.setVisibility(hide?View.VISIBLE:View.GONE);
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController c=getWindow().getInsetsController();
            if(c!=null){
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if(hide)c.hide(WindowInsets.Type.systemBars());else c.show(WindowInsets.Type.systemBars());
            }
            root.requestApplyInsets();
        }else{
            int flags=View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_STABLE|
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            getWindow().getDecorView().setSystemUiVisibility(hide?flags:0);
        }
    }
    @Override public void onBackPressed(){if(fullscreen)showTools(false);else finish();}
    private void ended(String reason){
        done=true;hasFrame=false;picture.frame(null);showTools(false);
        full.setVisibility(View.GONE);indicator.setBackground(shape(0xff8797aa,5,0));
        info.setText(reason==null?"连接已结束。":reason);info.setVisibility(View.VISIBLE);
        caption.setText("未连接");
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    void send(int op,int x,int y,int tx,int ty,int ms){
        if(!done && hasFrame && mode!=0 && mode!=RemoteWire.WATCH)actions.offer(RemoteWire.command(op,x,y,tx,ty,ms));
    }
    private void writer(Mesh.SocketLink io){
        try {
            OutputStream out=io.getOutputStream();
            out.write(RemoteWire.command(RemoteWire.ALIVE,0,0,0,0,0));
            while(!done){
                byte[] cmd=actions.poll(4,TimeUnit.SECONDS);
                if(done)return;
                out.write(cmd==null?RemoteWire.command(RemoteWire.ALIVE,0,0,0,0,0):cmd);
            }
        }catch(Exception ignored){RemoteUi.close(io);}
    }
    private void request(Tunnel target){
        String reason="远控已结束。";
        try(Mesh.SocketLink io=Mesh.dial(target.local,target.target,RemoteWire.PORT)){
            stream=io;
            if(done)return;
            main.post(()->info.setText("已请求控制，正在等待对方授权…"));
            io.getOutputStream().write(RemoteWire.HELLO);
            DataInputStream input=new DataInputStream(new BufferedInputStream(io.getInputStream(),65536));
            int reply=input.read();
            if(reply<1 || reply>3)throw new IOException("对方未允许此次控制或请求已超时。");
            main.post(()->connection(reply));
            new Thread(()->writer(io),"webnet-pointer").start();
            while(!done){
                byte[] jpeg=RemoteWire.frame(input);
                if(jpeg.length==0)continue;
                BitmapFactory.Options opts=new BitmapFactory.Options();
                opts.inJustDecodeBounds=true;
                BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,opts);
                if(!"image/jpeg".equals(opts.outMimeType) || opts.outWidth<1 || opts.outHeight<1 ||
                    opts.outHeight>RemoteWire.MAX_EDGE || opts.outWidth>RemoteWire.MAX_EDGE)throw new IOException("画面格式或分辨率无效。");
                opts.inJustDecodeBounds=false;
                Bitmap frame=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,opts);
                if(frame==null)throw new IOException("无法显示远程画面。");
                CountDownLatch rendered=new CountDownLatch(1);
                main.post(()->{try{if(!done)showFrame(frame);}finally{rendered.countDown();}});
                if(!rendered.await(4,TimeUnit.SECONDS))break;
            }
        }catch(EOFException ignored){}catch(Exception e){reason=e.getMessage()==null?"无法连接对方设备。":e.getMessage();}
        finally{
            final String message=reason;
            main.post(()->{if(!done)ended(message);});
        }
    }
    private void disconnect(){
        done=true;
        RemoteUi.close(stream);
        actions.clear();
        if(picture!=null)picture.frame(null);
    }
    @Override protected void onStop(){super.onStop();disconnect();if(!isFinishing())finish();}
    @Override protected void onDestroy(){disconnect();super.onDestroy();}
}
