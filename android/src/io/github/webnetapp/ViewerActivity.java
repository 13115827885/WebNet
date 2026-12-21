package io.github.webnetapp;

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
    private RemoteImage picture;
    private TextView info,name;
    private LinearLayout controls;
    private final Handler main=new Handler(Looper.getMainLooper());
    private int mode;

    @Override void go(int index){finish();}
    @Override void menuAction(int g,int a){}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout layout=column();
        layout.setBackgroundColor(0xff10191f);
        if(Build.VERSION.SDK_INT>=30)layout.setOnApplyWindowInsetsListener((v,insets)->{
            Insets i=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(i.left,i.top,i.right,i.bottom);return WindowInsets.CONSUMED;
        });
        LinearLayout top=row();pad(top,12,8);top.setBackgroundColor(WHITE);
        name=text("WebNet",17,INK,true);line(name);top.addView(name,weight());top.addView(button("断开",3,this::finish));
        layout.addView(top,FILL,WRAP);
        picture=new RemoteImage();layout.addView(picture,new LinearLayout.LayoutParams(FILL,0,1));
        info=text("正在连接…",14,WHITE,false);pad(info,15,9);layout.addView(info,FILL,WRAP);
        controls=row();pad(controls,10,7);controls.setBackgroundColor(WHITE);controls.setVisibility(View.GONE);
        layout.addView(controls,FILL,WRAP);setContentView(layout);
        try {
            Tunnel target=Tunnel.check(getIntent().getStringExtra("peer"),getIntent().getStringExtra("id"));
            name.setText(target.target.name);
            new Thread(()->request(target),"webnet-viewer").start();
        }catch(Exception ex){info.setText(ex.getMessage());}
    }
    private void toolbar(int reply){
        if(done)return;
        mode=reply;
        boolean pc=mode==RemoteWire.MOUSE;
        info.setText(mode==RemoteWire.WATCH?"仅观看  ·  对方尚未开启手势权限":pc?
            "单指点击或拖动，长按右键，双指缩放或移动":"点击或滑动，双指缩放或移动");
        controls.setVisibility(View.VISIBLE);
        if(pc){
            controls.addView(button("上滚",0,()->picture.scroll(true)),weight());gap(controls,7);
            controls.addView(button("下滚",0,()->picture.scroll(false)),weight());gap(controls,7);
        }else if(reply==RemoteWire.TOUCH) {
            controls.addView(button("返回",0,()->send(RemoteWire.BACK,0,0,0,0,0)),weight());gap(controls,7);
            controls.addView(button("主屏幕",0,()->send(RemoteWire.HOME,0,0,0,0,0)),weight());gap(controls,7);
        }
        controls.addView(button("适合屏幕",2,()->picture.reset()),weight());
    }
    private void send(int op,int x,int y,int tx,int ty,int ms){
        if(!done && mode!=0 && mode!=RemoteWire.WATCH)actions.offer(RemoteWire.command(op,x,y,tx,ty,ms));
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
            main.post(()->toolbar(reply));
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
                main.post(()->{if(!done)picture.frame(frame);rendered.countDown();});
                if(!rendered.await(4,TimeUnit.SECONDS))break;
            }
        }catch(EOFException ignored){}catch(Exception e){reason=e.getMessage()==null?"无法连接对方设备。":e.getMessage();}
        finally{
            final String message=reason;
            main.post(()->{if(!done){done=true;picture.frame(null);info.setText(message);controls.setVisibility(View.GONE);}});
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

    final class RemoteImage extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        final RectF dest=new RectF();
        private Bitmap frame;
        private float zoom=1,offsetX,offsetY,previousSpan,previousX,previousY;
        private int sx,sy,cx=5000,cy=5000;
        private long time;
        boolean pressing;
        RemoteImage(){super(ViewerActivity.this);setContentDescription("远程屏幕");}
        void reset(){zoom=1;offsetX=offsetY=0;invalidate();}
        void frame(Bitmap img){frame=img;invalidate();}
        void scroll(boolean up){send(up?RemoteWire.UP:RemoteWire.DOWN,cx,cy,cx,cy,0);}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){reset();}
        @Override protected void onDraw(Canvas canvas){
            if(frame==null)return;
            float fit=Math.min(getWidth()/(float)frame.getWidth(),getHeight()/(float)frame.getHeight());
            float w=fit*frame.getWidth()*zoom,h=fit*frame.getHeight()*zoom;
            float maxX=Math.max(0,(w-getWidth())/2),maxY=Math.max(0,(h-getHeight())/2);
            offsetX=Math.max(-maxX,Math.min(maxX,offsetX));offsetY=Math.max(-maxY,Math.min(maxY,offsetY));
            float left=(getWidth()-w)/2+offsetX,top=(getHeight()-h)/2+offsetY;
            dest.set(left,top,left+w,top+h);
            canvas.drawBitmap(frame,null,dest,paint);
        }
        int map(float coordinate,float start,float size){return Math.max(0,Math.min(RemoteWire.SCALE,Math.round((coordinate-start)*RemoteWire.SCALE/size)));}
        @Override public boolean onTouchEvent(MotionEvent e){
            if(frame==null)return true;
            int action=e.getActionMasked();
            if(e.getPointerCount()>1){
                pressing=false;
                float x=(e.getX(0)+e.getX(1))/2,y=(e.getY(0)+e.getY(1))/2;
                float span=(float)Math.hypot(e.getX(0)-e.getX(1),e.getY(0)-e.getY(1));
                if(action==MotionEvent.ACTION_MOVE && previousSpan>0){
                    float next=Math.min(5,Math.max(1,zoom*span/previousSpan));
                    offsetX=x-getWidth()/2f-(previousX-getWidth()/2f-offsetX)*next/zoom;
                    offsetY=y-getHeight()/2f-(previousY-getHeight()/2f-offsetY)*next/zoom;
                    zoom=next;invalidate();
                }
                previousSpan=span;previousX=x;previousY=y;return true;
            }
            if(action==MotionEvent.ACTION_CANCEL || !dest.contains(e.getX(),e.getY())){pressing=false;return true;}
            int x=map(e.getX(),dest.left,dest.width()),y=map(e.getY(),dest.top,dest.height());
            if(action==MotionEvent.ACTION_DOWN){sx=x;sy=y;pressing=true;time=e.getEventTime();}
            if(action==MotionEvent.ACTION_UP && pressing){
                pressing=false;cx=x;cy=y;
                int ms=(int)Math.max(40,Math.min(1250,e.getEventTime()-time));
                if(Math.abs(x-sx)+Math.abs(y-sy)<80){x=sx;y=sy;}
                send(mode==RemoteWire.MOUSE && ms>=570 && x==sx && y==sy?RemoteWire.RIGHT:RemoteWire.DRAG,sx,sy,x,y,ms);
            }
            return true;
        }
    }
}
