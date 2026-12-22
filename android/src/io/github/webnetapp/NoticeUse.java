package io.github.webnetapp;

import java.util.function.Predicate;

/** Only gate a feature on the notifications used by that feature. */
enum NoticeUse {
    SETTINGS("",""),
    ACCESS("开启接入","在后台接收远控请求，并随时停止接入或屏幕共享",Channel.LISTENER,Channel.INCOMING,Channel.SCREEN),
    SHARE("开启只读共享","在通知栏查看并停止文件共享",Channel.SHARE),
    BOOT("开启开机提醒","在重启解锁后收到打开 WebNet 的提醒",Channel.BOOT),
    RELAY("开启转发","在通知栏查看并停止唤醒转发",Channel.RELAY);

    enum Channel {
        APP(null,"WebNet"),
        LISTENER("webnet_access","后台接入"),
        INCOMING("webnet_access_requests","远控请求"),
        SCREEN("webnet_screen","远程控制"),
        SHARE("webnet_sharing","只读共享"),
        BOOT("webnet_boot","开机提醒"),
        RELAY("webnet_wake","唤醒转发");

        final String id,title;
        Channel(String id,String title){this.id=id;this.title=title;}
    }
    final String action,reason;
    private final Channel[] channels;
    NoticeUse(String action,String reason,Channel... channels){
        this.action=action;this.reason=reason;this.channels=channels;
    }
    Channel blocked(boolean enabled,Predicate<Channel> allowed){
        if(!enabled)return Channel.APP;
        for(Channel channel:channels)if(!allowed.test(channel))return channel;
        return null;
    }
}
