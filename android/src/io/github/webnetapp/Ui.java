package io.github.webnetapp;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import android.os.*;
import java.util.*;

abstract class Ui extends Activity {
    static final int BLUE=0xff0067c0, INK=0xff1b1e22, MUTED=0xff586371, GREEN=0xff107c41,
        WHITE=0xffffffff, LINE=0xffdfe3ea, BG=0xfff5f7fa, ERROR=0xffab2838, SOFT=0xffe5f1fc;
    static final int WRAP=-2,FILL=-1;
    final Handler handler=new Handler(Looper.getMainLooper());
    FrameLayout root,body;
    LinearLayout nav,header;
    TextView status;
    ImageView more;
    View flyout;
    int page;
    int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    LinearLayout.LayoutParams params(int w,int h){return new LinearLayout.LayoutParams(w,h);}
    LinearLayout.LayoutParams weight(){return new LinearLayout.LayoutParams(0,WRAP,1);}
    GradientDrawable shape(int color,int radius,int stroke) {
        GradientDrawable bg=new GradientDrawable();bg.setColor(color);bg.setCornerRadius(dp(radius));
        if(stroke!=0)bg.setStroke(Math.max(1,dp(.7f)),stroke);
        return bg;
    }
    RippleDrawable ripple(int color,int radius,int stroke) {
        return new RippleDrawable(ColorStateList.valueOf(0x280067c0),shape(color,radius,stroke),shape(WHITE,radius,0));
    }
    void pad(View v,int x,int y) {v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    void gap(LinearLayout p,int n){p.addView(new Space(this),p.getOrientation()==0?params(dp(n),1):params(1,dp(n)));}
    void rule(LinearLayout p){View v=new View(this);v.setBackgroundColor(LINE);p.addView(v,FILL,Math.max(1,dp(.6f)));}
    TextView text(String value,int size,int color,boolean bold) {
        TextView t=new TextView(this);t.setText(value);t.setTextColor(color);t.setTextSize(size);
        t.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        t.setIncludeFontPadding(false);t.setLineSpacing(dp(2),1);return t;
    }
    void line(TextView t){t.setSingleLine(true);t.setEllipsize(TextUtils.TruncateAt.END);}
    TextView hint(String message){return text(message,13,MUTED,false);}
    void section(LinearLayout p,String title) {
        gap(p,18);TextView t=text(title,15,INK,true);p.addView(t);gap(p,9);
    }
    LinearLayout card(LinearLayout p) {
        LinearLayout c=column();c.setBackground(shape(WHITE,10,LINE));pad(c,16,15);
        p.addView(c,FILL,WRAP);return c;
    }
    ImageView icon(int resource,int color,int size) {
        ImageView v=new ImageView(this);v.setImageResource(resource);if(color!=0)v.setColorFilter(color);
        v.setLayoutParams(params(dp(size),dp(size)));return v;
    }
    Button button(String label,int style,Runnable action) {
        Button b=new Button(this);b.setAllCaps(false);b.setText(label);b.setTextSize(14);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setTextColor(style==1||style==3?WHITE:style==0?INK:BLUE);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(dp(44));b.setMinimumHeight(dp(44));
        b.setStateListAnimator(null);b.setBackground(ripple(style==1?BLUE:style==3?ERROR:style==0?WHITE:Color.TRANSPARENT,7,style==0?0xffcfd6df:0));
        pad(b,9,8);b.setOnClickListener(v->action.run());return b;
    }
    void pair(LinearLayout p,View a,View b){LinearLayout r=row();r.addView(a,weight());gap(r,9);r.addView(b,weight());p.addView(r,FILL,WRAP);}
    EditText input(String label,String value,int type) {
        EditText e=new EditText(this);e.setHint(label);e.setSingleLine(true);e.setTextSize(15);e.setTextColor(INK);
        e.setHintTextColor(0xff68717c);e.setInputType(type);e.setText(value);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(256)});e.setMinimumHeight(dp(46));
        e.setBackground(shape(WHITE,7,0xffc7ced8));pad(e,11,8);
        e.setOnFocusChangeListener((v,focus)->v.setBackground(shape(WHITE,7,focus?BLUE:0xffc7ced8)));
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        e.setSaveEnabled(false);return e;
    }
    static String value(EditText e){return e.getText().toString().trim();}
    LinearLayout scroll(String title) {
        ScrollView sc=new ScrollView(this);LinearLayout p=column();pad(p,18,14);
        p.setDefaultFocusHighlightEnabled(false);p.setFocusableInTouchMode(true);p.setFocusable(true);p.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        sc.addView(p,FILL,WRAP);body.addView(sc,FILL,FILL);
        p.addView(text(title,25,INK,true));p.requestFocus();return p;
    }
    void message(String value,boolean error) {
        if(isDestroyed())return;
        status.setVisibility(value==null||value.isEmpty()?View.GONE:View.VISIBLE);
        status.setText(value);status.setTextColor(error?ERROR:MUTED);
        status.setBackgroundColor(error?0xfffdf0f1:0xffecf2fa);
    }
    void notifyUser(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    void fail(Throwable ex){message(ex.getMessage()==null?"操作失败，请检查网络和访问权限。":ex.getMessage(),true);}
    void keyboard(EditText e) {
        InputMethodManager im=getSystemService(InputMethodManager.class);
        if(e==null)im.hideSoftInputFromWindow(root.getWindowToken(),0);
        else {e.requestFocus();e.post(()->im.showSoftInput(e,InputMethodManager.SHOW_IMPLICIT));}
    }
    void setup() {
        root=new FrameLayout(this) {
            final Paint bar=new Paint();
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if(Build.VERSION.SDK_INT>=30 && getPaddingBottom()>0) {
                    bar.setColor(0xff202124);
                    canvas.drawRect(0,getHeight()-getPaddingBottom(),getWidth(),getHeight(),bar);
                }
            }
        };
        root.setBackgroundColor(BG);
        if(Build.VERSION.SDK_INT>=30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setNavigationBarContrastEnforced(false);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
        }
        if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener((v,insets)->{
            Insets i=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(i.left,i.top,i.right,i.bottom);
            boolean typing=insets.isVisible(WindowInsets.Type.ime());
            if(nav!=null)nav.setVisibility(typing?View.GONE:View.VISIBLE);
            if(header!=null)header.setVisibility(typing && getResources().getConfiguration().screenHeightDp<460?View.GONE:View.VISIBLE);
            if(typing)v.post(()->{
                View field=getCurrentFocus();
                if(field instanceof EditText)field.requestRectangleOnScreen(new Rect(0,0,field.getWidth(),field.getHeight()+dp(70)),false);
            });
            return WindowInsets.CONSUMED;
        });
        LinearLayout base=column();root.addView(base,FILL,FILL);
        header=row();header.setPadding(dp(18),dp(8),dp(10),dp(4));
        header.addView(icon(R.drawable.logo,0,30));gap(header,9);header.addView(text("WebNet",20,INK,true),weight());
        header.addView(button("使用指南",2,()->go(3)));
        more=icon(R.drawable.more,INK,44);pad(more,11,11);more.setContentDescription("更多操作");more.setBackground(ripple(Color.TRANSPARENT,8,0));
        more.setOnClickListener(v->openMenu());header.addView(more);base.addView(header,FILL,WRAP);
        body=new FrameLayout(this);base.addView(body,new LinearLayout.LayoutParams(FILL,0,1));
        status=hint("");pad(status,16,10);status.setVisibility(View.GONE);base.addView(status,FILL,WRAP);
        rule(base);
        nav=row();nav.setBackgroundColor(WHITE);base.addView(nav,FILL,WRAP);
        setContentView(root);
        if(Build.VERSION.SDK_INT>=30) {
            int light=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,light);
        }
    }
    void navigation() {
        nav.removeAllViews();
        int[] icons={R.drawable.devices,R.drawable.folder,R.drawable.share,R.drawable.power};
        String[] labels={"设备","文件",ShareService.code==null?"共享":"共享中",WakeService.active?"转发中":"唤醒"};
        for(int i=0;i<icons.length;i++) {
            int index=i==3?4:i;boolean selected=index==page;
            LinearLayout slot=column();slot.setGravity(Gravity.CENTER);pad(slot,0,7);
            slot.setOnClickListener(v->go(index));slot.setBackground(ripple(WHITE,6,0));slot.setFocusable(true);
            ImageView image=icon(icons[i],selected?BLUE:MUTED,23);image.setLayoutParams(params(dp(58),dp(31)));pad(image,16,4);
            if(selected)image.setBackground(shape(SOFT,14,0));
            slot.addView(image);gap(slot,3);
            TextView caption=text(labels[i],12,selected?BLUE:(i==2&&ShareService.code!=null || i==3&&WakeService.active)?GREEN:MUTED,selected);
            caption.setGravity(Gravity.CENTER);slot.addView(caption);
            slot.setSelected(selected);nav.addView(slot,weight());
        }
    }
    abstract void go(int i);
    abstract void menuAction(int group,int action);
    void openMenu(){if(flyout==null){keyboard(null);flyout=new Cascade(this);root.addView(flyout,FILL,FILL);}}
    void hideMenu(){if(flyout!=null){root.removeView(flyout);flyout=null;}}
    @Override public void onConfigurationChanged(android.content.res.Configuration cfg){super.onConfigurationChanged(cfg);hideMenu();}
}
