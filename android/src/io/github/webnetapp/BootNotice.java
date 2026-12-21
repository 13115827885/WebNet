package io.github.webnetapp;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import java.io.IOException;

// Explicitly opted in. Never start an Activity, VPN, projection, share or
// foreground server at boot. Only a tap on the notification opens WebNet.
public final class BootNotice extends BroadcastReceiver {
    static final int NOTICE=41;
    private static final String CHANNEL="webnet_boot";
    private static ComponentName name(Context context){return new ComponentName(context,BootNotice.class);}
    static boolean enabled(Context context){
        return context.getSharedPreferences("startup",Context.MODE_PRIVATE).getBoolean("opted",false)
                && context.getPackageManager().getComponentEnabledSetting(name(context))==PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
    }
    static boolean available(Context context){
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        NotificationChannel channel=manager.getNotificationChannel(CHANNEL);
        return manager.areNotificationsEnabled() && (channel==null || channel.getImportance()!=NotificationManager.IMPORTANCE_NONE);
    }
    private static int boot(Context context){
        return Settings.Global.getInt(context.getContentResolver(),Settings.Global.BOOT_COUNT,-1);
    }
    // Called off the UI thread. A reboot just after toggling can otherwise
    // restore the old component state. Require both records to opt in.
    static synchronized void set(Context context,boolean on)throws IOException {
        int flags=PackageManager.DONT_KILL_APP;
        if(Build.VERSION.SDK_INT>=30)flags|=PackageManager.SYNCHRONOUS;
        SharedPreferences.Editor edit=context.getSharedPreferences("startup",Context.MODE_PRIVATE)
                .edit().putBoolean("opted",on).putInt("last",boot(context));
        if(!on){
            context.getSystemService(NotificationManager.class).cancel(NOTICE);
            if(!edit.commit())throw new IOException("无法保存提醒设置。");
        }
        context.getPackageManager().setComponentEnabledSetting(name(context),on?PackageManager.COMPONENT_ENABLED_STATE_ENABLED:
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,flags);
        if(on && !edit.commit())throw new IOException("无法保存提醒设置。");
        if(enabled(context)!=on)throw new IOException("未能确认提醒设置。");
    }
    @Override public void onReceive(Context context,Intent intent) {
        if(!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) || !enabled(context) || !available(context))return;
        SharedPreferences prefs=context.getSharedPreferences("startup",Context.MODE_PRIVATE);
        int count=boot(context);
        if(count>=0 && count==prefs.getInt("last",-1))return;
        NotificationManager nm=context.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"开机提醒",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open=PendingIntent.getActivity(context,NOTICE,new Intent(context,MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification note=new Notification.Builder(context,CHANNEL)
            .setSmallIcon(R.drawable.notice).setContentTitle("WebNet 开机提醒")
            .setContentText("点按打开 WebNet，恢复之前的网络连接。")
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build();
        try{
            nm.notify(NOTICE,note);
            prefs.edit().putInt("last",count).apply();
        }catch(SecurityException ignored){}
    }
}
