package io.github.webnetapp;

import android.graphics.*;
import android.view.*;

/** Remote input is committed on release, so a second finger can always
 * change a pending click into a local zoom or toolbar gesture. */
final class RemoteCanvas extends View {
    private final ViewerActivity ui;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF image=new RectF();
    private final Viewport viewport=new Viewport();
    private final Path arrow=new Path();
    private final int slop;
    private Bitmap frame;
    private boolean pad,tracking,direct,margin,moved,right,dragging;
    private int mode,cx=5000,cy=5000,sx,sy;
    private float downX,downY,fingerX,fingerY;
    private long pressed,lastTap;
    private static final int IDLE=0,PAIR=1,ZOOM=2,SCROLL=3,BLOCKED=4;
    private int multi;
    private float span,midX,midY,remainder;

    RemoteCanvas(ViewerActivity ui){
        super(ui);
        this.ui=ui;
        slop=ViewConfiguration.get(ui).getScaledTouchSlop();
        setContentDescription("远程屏幕");
        setFocusable(true);
        arrow.moveTo(0,0);arrow.lineTo(0,ui.dp(21));arrow.lineTo(ui.dp(6),ui.dp(16));
        arrow.lineTo(ui.dp(10),ui.dp(24));arrow.lineTo(ui.dp(14),ui.dp(22));
        arrow.lineTo(ui.dp(10),ui.dp(14));arrow.lineTo(ui.dp(18),ui.dp(14));arrow.close();
    }
    void connected(int mode){this.mode=mode;}
    void setPad(boolean enabled){
        pad=enabled && mode==RemoteWire.MOUSE;
        cancelGesture();lastTap=0;
        if(pad)viewport.reveal(cx,cy,ui.dp(20));
        invalidate();
    }
    void fit(boolean fill){
        if(fill)viewport.fill();else viewport.fit();
        if(pad){cx=5000;cy=5000;}
        invalidate();
    }
    void frame(Bitmap next){
        if(next==null || frame==null || frame.getWidth()!=next.getWidth() || frame.getHeight()!=next.getHeight()){
            cancelGesture();cx=cy=5000;lastTap=0;
            if(next!=null)viewport.resize(getWidth(),getHeight(),next.getWidth(),next.getHeight());
        }
        frame=next;invalidate();
    }
    void scroll(boolean up){ui.send(up?RemoteWire.UP:RemoteWire.DOWN,cx,cy,cx,cy,0);}
    void rightClick(){if(frame!=null)ui.send(RemoteWire.RIGHT,cx,cy,cx,cy,50);}
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        cancelGesture();
        if(frame!=null)viewport.resize(w,h,frame.getWidth(),frame.getHeight());
    }
    @Override protected void onDraw(Canvas canvas){
        if(frame==null)return;
        image.set(viewport.left,viewport.top,viewport.left+viewport.width(),viewport.top+viewport.height());
        canvas.drawBitmap(frame,null,image,paint);
        if(pad){
            canvas.save();canvas.translate(viewport.screenX(cx),viewport.screenY(cy));
            paint.setColor(0xff172438);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(ui.dp(3));
            paint.setStrokeJoin(Paint.Join.ROUND);canvas.drawPath(arrow,paint);
            paint.setStyle(Paint.Style.FILL);paint.setColor(Color.WHITE);canvas.drawPath(arrow,paint);
            canvas.restore();
        }
    }
    private void cancelGesture(){tracking=false;multi=IDLE;}
    private void cursor(float x,float y){
        cx=viewport.mapX(x);cy=viewport.mapY(y);
    }
    private void movePad(float x,float y){
        cx=Viewport.unit(cx+(x-fingerX)*13500f/Math.max(1,viewport.width()));
        cy=Viewport.unit(cy+(y-fingerY)*13500f/Math.max(1,viewport.height()));
        fingerX=x;fingerY=y;
        viewport.reveal(cx,cy,ui.dp(20));invalidate();
    }
    private void fingers(MotionEvent e){
        tracking=false;lastTap=0;
        if(e.getPointerCount()!=2 || multi==BLOCKED){multi=BLOCKED;return;}
        float x=(e.getX(0)+e.getX(1))/2f,y=(e.getY(0)+e.getY(1))/2f;
        float distance=(float)Math.hypot(e.getX(0)-e.getX(1),e.getY(0)-e.getY(1));
        if(e.getActionMasked()==MotionEvent.ACTION_POINTER_DOWN){
            multi=PAIR;span=distance;midX=x;midY=y;remainder=0;
            return;
        }
        if(e.getActionMasked()==MotionEvent.ACTION_POINTER_UP){
            if(multi==PAIR && !moved && e.getEventTime()-pressed<310)ui.toggleTools();
            multi=BLOCKED;return;
        }
        if(e.getActionMasked()!=MotionEvent.ACTION_MOVE || multi==IDLE)return;
        float dx=x-midX,dy=y-midY;
        if(multi==PAIR){
            if(Math.abs(distance-span)>slop)multi=ZOOM;
            else if(Math.hypot(dx,dy)>slop){
                multi=mode==RemoteWire.MOUSE && viewport.zoom<=1.001f && Math.abs(dy)>Math.abs(dx)?SCROLL:ZOOM;
                if(multi==SCROLL && !pad)cursor(x,y);
            }else return;
        }
        if(multi==SCROLL){
            remainder+=dy;
            int step=ui.dp(28);
            if(Math.abs(remainder)>=step){
                scroll(remainder>0);remainder%=step;
            }
        }else{
            viewport.pinch(midX,midY,x,y,span<1?1:distance/span);
            if(pad){
                cx=viewport.mapX(Math.max(0,Math.min(getWidth(),viewport.screenX(cx))));
                cy=viewport.mapY(Math.max(0,Math.min(getHeight(),viewport.screenY(cy))));
            }
            invalidate();
        }
        midX=x;midY=y;span=distance;
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        int action=e.getActionMasked();
        if(frame==null || action==MotionEvent.ACTION_CANCEL){cancelGesture();return true;}
        if(e.getPointerCount()>1){fingers(e);return true;}
        float x=e.getX(),y=e.getY();
        if(action==MotionEvent.ACTION_DOWN){
            cancelGesture();tracking=true;moved=false;
            downX=fingerX=x;downY=fingerY=y;pressed=e.getEventTime();
            direct=!pad || e.getToolType(0)==MotionEvent.TOOL_TYPE_MOUSE || e.getToolType(0)==MotionEvent.TOOL_TYPE_STYLUS;
            margin=direct && !viewport.contains(x,y);
            right=mode==RemoteWire.MOUSE && (e.getButtonState()&MotionEvent.BUTTON_SECONDARY)!=0;
            dragging=!direct && lastTap!=0 && pressed-lastTap<=ViewConfiguration.getDoubleTapTimeout();
            lastTap=0;
            sx=direct?viewport.mapX(x):cx;sy=direct?viewport.mapY(y):cy;
            return true;
        }
        if(!tracking || multi!=IDLE)return true;
        if(!moved && Math.hypot(x-downX,y-downY)>slop)moved=true;
        if(!direct && moved)movePad(x,y);
        if(action!=MotionEvent.ACTION_UP)return true;
        tracking=false;
        if(margin){if(!moved)ui.toggleTools();return true;}
        if(mode==RemoteWire.WATCH){if(!moved)ui.toggleTools();return true;}
        int ms=(int)Math.max(40,Math.min(1250,e.getEventTime()-pressed));
        if(direct){
            if(!viewport.contains(x,y))return true;
            if(moved)cursor(x,y);else {cx=sx;cy=sy;}
        }else{
            if(moved && !dragging)return true;
            if(!moved && ms<500)lastTap=e.getEventTime();
        }
        if(mode==RemoteWire.MOUSE && (right || (!moved && ms>=ViewConfiguration.getLongPressTimeout())))rightClick();
        else ui.send(RemoteWire.DRAG,sx,sy,cx,cy,ms);
        return true;
    }
    @Override public boolean onGenericMotionEvent(MotionEvent e){
        if(frame!=null && mode==RemoteWire.MOUSE && e.getActionMasked()==MotionEvent.ACTION_SCROLL &&
            viewport.contains(e.getX(),e.getY()) && e.getAxisValue(MotionEvent.AXIS_VSCROLL)!=0){
            cursor(e.getX(),e.getY());scroll(e.getAxisValue(MotionEvent.AXIS_VSCROLL)>0);invalidate();
            return true;
        }
        return super.onGenericMotionEvent(e);
    }
}
