package io.github.webnetapp;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import io.github.webnetapp.NoticeUse.Channel;

/** Foreground only. Never replay an action on return from Settings. */
final class NotificationAccess {
    private static final int REQUEST=21;
    private static final String RETURNING="notification-settings";
    private final Ui ui;
    private NoticeUse pending,returning;
    private Runnable accepted;
    private AlertDialog explanation;

    NotificationAccess(Ui ui){this.ui=ui;}

    private static boolean allowed(NotificationManager manager,Channel item){
        NotificationChannel channel=manager.getNotificationChannel(item.id);
        // Channels are created by the corresponding service on first use.
        return channel==null || channel.getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }
    static Channel blocked(Context context,NoticeUse use){
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        return use.blocked(manager.areNotificationsEnabled() && !missingPermission(context),c->allowed(manager,c));
    }
    private static boolean missingPermission(Context context){
        return Build.VERSION.SDK_INT>=33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED;
    }

    void request(NoticeUse use,Runnable action){
        if(pending!=null || returning!=null || ui.isFinishing() || ui.isDestroyed())return;
        if(!missingPermission(ui)){
            if(check(use))action.run();
            return;
        }
        pending=use;accepted=action;
        try{ui.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},REQUEST);}
        catch(RuntimeException e){clear();explain(use,Channel.APP);}
    }
    void result(int request,int[] results){
        if(request!=REQUEST || pending==null)return;
        NoticeUse use=pending;
        Runnable action=accepted;
        clear();
        if(ui.isFinishing() || ui.isDestroyed())return;
        if(results.length==0 || results[0]!=PackageManager.PERMISSION_GRANTED)explain(use,Channel.APP);
        else if(check(use))action.run();
    }
    private void clear(){pending=null;accepted=null;}
    void destroy(){
        clear();
        if(explanation!=null)explanation.dismiss();
    }

    boolean check(NoticeUse use){
        Channel reason=blocked(ui,use);
        if(reason==null)return true;
        explain(use,reason);
        return false;
    }
    private String title(Channel channel){
        return channel==Channel.APP?"请允许 WebNet 通知":"请开启「"+channel.title+"」通知";
    }
    private void explain(NoticeUse use,Channel channel){
        if(ui.isFinishing() || ui.isDestroyed() || returning!=null || explanation!=null && explanation.isShowing())return;
        String target=channel==Channel.APP?"打开「允许通知」":"开启「"+channel.title+"」分类";
        explanation=new AlertDialog.Builder(ui).setTitle(title(channel))
            .setMessage("需要通知才能"+use.reason+"。\n\n请在系统设置中"+target+"，返回后再点「"+use.action+"」。")
            .setNegativeButton("暂不开启",null)
            .setPositiveButton("去通知设置",(d,i)->open(use,channel)).show();
    }
    private boolean launch(Intent intent){
        try{ui.startActivity(intent);return true;}
        catch(ActivityNotFoundException | SecurityException e){return false;}
    }
    private Intent details(){
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+ui.getPackageName()));
    }
    void appDetails(){
        returning=NoticeUse.SETTINGS;
        if(launch(details()))return;
        returning=null;
        ui.message("请在系统设置的应用列表中找到 WebNet，检查通知和后台活动。",true);
    }
    void settings(){open(NoticeUse.SETTINGS,Channel.APP);}
    private void open(NoticeUse use,Channel channel){
        returning=use;
        String pkg=ui.getPackageName();
        if(channel!=Channel.APP && launch(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE,pkg).putExtra(Settings.EXTRA_CHANNEL_ID,channel.id)))return;
        if(launch(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,pkg)))return;
        if(launch(details()))return;
        returning=null;
        ui.message("请在系统设置中打开「应用 → WebNet → 通知」，允许通知和所需分类。",true);
    }
    // Persist only which screen to explain, never a peer, folder, token or callback.
    void save(Bundle state){if(returning!=null)state.putString(RETURNING,returning.name());}
    void restore(Bundle state){
        if(state==null)return;
        for(NoticeUse use:NoticeUse.values())if(use.name().equals(state.getString(RETURNING)))returning=use;
    }
    void resumed(){
        if(returning==null)return;
        NoticeUse use=returning;returning=null;
        Channel reason=blocked(ui,use);
        String text=reason!=null?title(reason)+"，如需修改可再次打开通知设置。":
            use==NoticeUse.SETTINGS?"WebNet 通知已允许。":"已允许通知，请再次点「"+use.action+"」。";
        ui.message(text,reason!=null);
        ui.notifyUser(text);
    }
}
