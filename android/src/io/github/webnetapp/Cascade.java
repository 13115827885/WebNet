package io.github.webnetapp;

import android.graphics.Color;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;

final class Cascade extends FrameLayout {
    private final Ui ui;
    private final LinearLayout main,child;
    private final TextView[] rows=new TextView[3],items=new TextView[3];
    private final String[][] options={{"通过 IP 连接","输入数字 ID","打开 RustDesk"},{"远程文件","本机共享","打开 Twig"},{"连接 Tailscale","打开 Tailscale","使用指南"}};
    private int active=-1,candidate=-1;
    private float ax,ay,lastX;
    private long time;
    private final Runnable switchRow=()->{if(candidate>=0 && isAttachedToWindow())expand(candidate);};
    Cascade(Ui context) {
        super(context);ui=context;
        setBackgroundColor(0x14000000);setOnClickListener(v->ui.hideMenu());
        int width=Math.min(ui.dp(178),(ui.root.getWidth()-ui.dp(22))/2);
        main=panel(width,8);child=panel(width,12+Math.round(width/getResources().getDisplayMetrics().density));
        child.setVisibility(GONE);
        for(int i=0;i<3;i++) {
            final int row=i;
            rows[i]=item(main,"‹    "+new String[]{"远程桌面","文件访问","应用与帮助"}[i],()->expand(row));
            items[i]=item(child,"",()->{ui.hideMenu();ui.menuAction(active,row);});
        }
    }
    LinearLayout panel(int width,int right) {
        LinearLayout p=ui.column();p.setBackground(ui.shape(Ui.WHITE,10,Ui.LINE));ui.pad(p,4,4);
        LayoutParams lp=new LayoutParams(width,LayoutParams.WRAP_CONTENT,Gravity.TOP|Gravity.RIGHT);
        lp.topMargin=ui.dp(53);lp.rightMargin=ui.dp(right);p.setClickable(true);p.setElevation(ui.dp(7));addView(p,lp);
        return p;
    }
    TextView item(LinearLayout parent,String label,Runnable action) {
        TextView t=ui.text(label,14,Ui.INK,false);ui.pad(t,10,4);
        t.setGravity(Gravity.CENTER_VERTICAL);t.setFocusable(true);t.setOnClickListener(v->action.run());
        t.setBackground(ui.ripple(Ui.WHITE,6,0));parent.addView(t,Ui.FILL,ui.dp(48));return t;
    }
    void cancel(){candidate=-1;removeCallbacks(switchRow);}
    void expand(int i) {
        cancel();active=i;
        for(int j=0;j<3;j++) {
            rows[j].setBackground(ui.ripple(i==j?Ui.SOFT:Ui.WHITE,6,0));items[j].setText(options[i][j]);
        }
        child.setTranslationY(Math.min(ui.dp(48*i),Math.max(0,getHeight()-ui.dp(220))));
        child.setVisibility(VISIBLE);
    }
    @Override public boolean dispatchHoverEvent(MotionEvent e) {
        float density=getResources().getDisplayMetrics().density;
        float x=e.getX()/density,y=e.getY()/density;
        float start=main.getLeft()/density;
        int i=(int)Math.floor((e.getY()-main.getTop()-ui.dp(4))/ui.dp(48));
        if(e.getActionMasked()==MotionEvent.ACTION_HOVER_EXIT || x<start || x>main.getRight()/density || i<0 || i>=3)cancel();
        else {
            long now=SystemClock.uptimeMillis();
            float top=child.getY()/density;
            if(active>=0 && i!=active && MenuAim.protect(ax,ay,x,y,lastX,child.getRight()/density,top,top+child.getHeight()/density,now-time)) {
                if(candidate<0)postDelayed(switchRow,330-(now-time));
                candidate=i;
            } else {
                if(active!=i)expand(i);else cancel();
                ax=x;ay=y;time=now;
            }
            lastX=x;
        }
        return super.dispatchHoverEvent(e);
    }
    @Override protected void onDetachedFromWindow(){cancel();super.onDetachedFromWindow();}
}
