package io.github.webnetapp;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.*;
import android.net.*;
import android.provider.DocumentsContract;
import android.text.*;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

abstract class FilesUi extends Ui {
    static final int SAVE=11;
    final ExecutorService jobs=Executors.newSingleThreadExecutor();
    EditText port,user,password;
    String peerId="";
    String peer="",path="/";
    DavClient client;
    String sessionNetwork;
    boolean busy;
    private DavClient.Entry pendingFile;
    private final List<DavClient.Entry> files=new ArrayList<>(),shown=new ArrayList<>();
    private int epoch;
    private long lastProgress;
    private boolean twig;
    abstract void remember(String ip);
    abstract void choosePeer();
    void target(LinearLayout parent){
        Mesh.Device selected=Mesh.state.byId(peerId);
        LinearLayout row=row(),names=column();
        TextView title=text(selected==null?"选择设备":selected.name,16,INK,true);
        line(title);names.addView(title);gap(names,4);
        names.addView(hint(selected==null?"从已连接的网络中选择":selected.ip+"  ·  "+(selected.online?"在线":"离线")));
        row.addView(names,weight());row.addView(button(selected==null?"选择":"切换",2,this::choosePeer));
        parent.addView(row,FILL,WRAP);
    }
    void files() {
        if(client!=null){browse();return;}
        LinearLayout p=scroll("远程文件");section(p,"访问只读共享");
        LinearLayout c=card(p);target(c);gap(c,12);
        port=input("端口",twig?"8080":"8787",InputType.TYPE_CLASS_NUMBER);
        user=input("账号",twig?"photo":"webnet",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        pair(c,user,port);gap(c,12);
        password=input("访问码或 Twig 密码","",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        password.setOnEditorActionListener((v,i,e)->{if(i==android.view.inputmethod.EditorInfo.IME_ACTION_DONE){login();return true;}return false;});
        c.addView(password,FILL,WRAP);gap(c,14);
        pair(c,button(twig?"切换 WebNet":"切换 Twig",0,()->{twig=!twig;go(1);}),button("连接文件夹",1,this::login));
        gap(p,12);
        p.addView(hint(twig?"请核对 Twig 中设置的账号和端口。远程访问需要设置独立密码。":"默认账号 webnet，端口 8787。请向共享方获取本次访问码。"));
        section(p,"访问方式");c=card(p);
        c.addView(hint("在另一台设备上打开 WebNet 的「本机共享」，选择设备和共享目录，或使用 Twig 共享。连接后可以搜索、预览图片、另存文件。"));
    }
    void disconnect() {
        epoch++;busy=false;
        if(client!=null)client.cancel();
        client=null;sessionNetwork=null;pendingFile=null;files.clear();shown.clear();path="/";
        if(password!=null)password.setText("");
    }
    void cancel() {
        disconnect();go(1);message("已取消并断开连接。",false);
    }
    void up() {
        String parent=path.substring(0,path.substring(0,path.length()-1).lastIndexOf('/')+1);
        load(parent);
    }
    private void login(){
        if(busy)return;
        try {
            Tunnel tunnel=Tunnel.check(peer,peerId);
            int number;
            try {number=Integer.parseInt(value(port));}catch(NumberFormatException e){throw new IOException("请输入有效端口。");}
            client=new DavClient(()->new Mesh.SocketLink(tunnel.local,tunnel.target),null,peer,number,value(user),password.getText().toString());
            sessionNetwork=tunnel.network;
            password.setText("");load("/");
        }catch(Exception ex){fail(ex);}
    }
    private void progress(String text) {
        busy=true;keyboard(null);body.removeAllViews();message(null,false);
        LinearLayout box=column();pad(box,20,24);box.setGravity(Gravity.CENTER);box.addView(new ProgressBar(this));gap(box,18);
        box.addView(text(text,16,INK,true));gap(box,12);box.addView(button("取消并断开",0,this::cancel));
        body.addView(box,FILL,FILL);
    }
    interface Task {Runnable run(DavClient session)throws Exception;}
    private void work(String title,Task job) {
        if(busy || client==null)return;
        final int token=++epoch;
        final DavClient session=client;
        progress(title);
        jobs.execute(()->{
            try{
                if(!Tunnel.check(peer,peerId).network.equals(sessionNetwork))throw new IOException("网络已变化，请重新连接。");
                Runnable success=job.run(session);
                runOnUiThread(()->{if(token==epoch && !isDestroyed()){busy=false;success.run();}});
            }catch(Exception e) {
                runOnUiThread(()->{if(token==epoch && !isDestroyed()){disconnect();go(1);fail(e);}});
            }
        });
    }
    private void load(String target) {
        work("正在读取目录…",session->{
            List<DavClient.Entry> result=session.list(target);
            return ()->{remember(peer);path=target;files.clear();files.addAll(result);go(1);};
        });
    }
    private void browse() {
        LinearLayout p=column();pad(p,16,12);body.addView(p,FILL,FILL);
        LinearLayout top=row();LinearLayout name=column();
        name.addView(text("远程文件",22,INK,true));gap(name,4);name.addView(hint(peer+"   ·   只读"));
        top.addView(name,weight());top.addView(button("断开",0,()->{disconnect();go(1);}));p.addView(top);
        gap(p,14);LinearLayout bar=row();
        if(!path.equals("/")){bar.addView(button("上一级",2,this::up));gap(bar,4);}
        TextView where=text(Uri.decode(path),14,INK,true);line(where);where.setEllipsize(TextUtils.TruncateAt.START);
        bar.addView(where,weight());bar.addView(button("刷新",2,()->load(path)));p.addView(bar);
        EditText query=input("筛选当前目录","",InputType.TYPE_CLASS_TEXT);p.addView(query,FILL,WRAP);gap(p,8);
        ListView list=new ListView(this);list.setDividerHeight(0);
        list.setBackground(shape(WHITE,9,LINE));list.setPadding(dp(1),dp(3),dp(1),dp(3));
        shown.clear();shown.addAll(files);
        BaseAdapter adapter=new BaseAdapter() {
            public int getCount(){return shown.size();}
            public Object getItem(int pos){return shown.get(pos);}
            public long getItemId(int pos){return pos;}
            public View getView(int pos,View old,ViewGroup parent){
                DavClient.Entry file=shown.get(pos);
                LinearLayout r=row();pad(r,14,13);
                r.addView(icon(file.directory?R.drawable.folder:R.drawable.file,file.directory?BLUE:MUTED,22));gap(r,13);
                LinearLayout names=column();TextView title=text(file.name,15,INK,false);line(title);names.addView(title);
                gap(names,4);names.addView(hint(file.directory?"文件夹":file.size<0?"文件":Formatter.formatFileSize(FilesUi.this,file.size)));
                r.addView(names,weight());r.addView(icon(R.drawable.arrow,MUTED,16));return r;
            }
        };
        list.setAdapter(adapter);list.setOnItemClickListener((parent,v,pos,id)->{
            DavClient.Entry item=shown.get(pos);if(item.directory)load(item.path);else options(item);
        });
        TextView count=hint(files.size()+" 项");p.addView(count);gap(p,7);p.addView(list,new LinearLayout.LayoutParams(FILL,0,1));
        query.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){
                String q=s.toString().toLowerCase(Locale.ROOT).trim();shown.clear();
                for(DavClient.Entry file:files)if(file.name.toLowerCase(Locale.ROOT).contains(q))shown.add(file);
                count.setText(shown.size()+" 项");adapter.notifyDataSetChanged();
            }
        });
        p.setDefaultFocusHighlightEnabled(false);p.setFocusableInTouchMode(true);p.requestFocus();
    }
    private void options(DavClient.Entry file) {
        boolean image=file.name.toLowerCase(Locale.ROOT).matches(".*\\.(jpg|jpeg|png|gif|webp|bmp)") && file.size<=16777216;
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(file.name).setNegativeButton("取消",null)
            .setPositiveButton("另存到手机",(d,i)->{
                pendingFile=file;
                try{
                    startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,file.name),SAVE);
                }catch(Exception ex){pendingFile=null;fail(ex);}
            });
        if(image)dialog.setNeutralButton("预览",(d,i)->preview(file));
        dialog.show();
    }
    private void preview(DavClient.Entry file) {
        work("正在载入图片…",session->{
            byte[] data=session.preview(file);
            BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(data,0,data.length,opts);
            opts.inSampleSize=1;
            while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>1920)opts.inSampleSize*=2;
            opts.inJustDecodeBounds=false;
            Bitmap bitmap=BitmapFactory.decodeByteArray(data,0,data.length,opts);
            if(bitmap==null)throw new IOException("图片格式不支持，请直接保存。");
            return ()->{
                go(1);
                ImageView photo=new ImageView(this);photo.setAdjustViewBounds(true);photo.setImageBitmap(bitmap);
                new AlertDialog.Builder(this).setTitle(file.name).setView(photo).setPositiveButton("关闭",null).show();
            };
        });
    }
    void saveTo(Uri uri) {
        final DavClient.Entry selected=pendingFile;pendingFile=null;
        if(selected==null || client==null)return;
        work("正在保存…",session->{
            try(OutputStream out=getContentResolver().openOutputStream(uri,"w")) {
                if(out==null)throw new IOException("无法创建文件。");
                session.save(selected,out,(n,total)->{
                    long now=android.os.SystemClock.uptimeMillis();
                    if(now-lastProgress>=160) {
                        lastProgress=now;
                        runOnUiThread(()->{if(client==session && busy)message(Formatter.formatFileSize(this,n)+
                            (total>0?" / "+Formatter.formatFileSize(this,total):""),false);});
                    }
                });
            } catch(Exception e) {
                try {DocumentsContract.deleteDocument(getContentResolver(),uri);}catch(Exception ignored){}
                throw e;
            }
            return ()->{go(1);message("已保存 "+selected.name,false);};
        });
    }
}
