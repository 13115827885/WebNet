package io.github.webnetapp;

public final class MobileTests {
    private static void check(boolean ok,String reason){
        if(!ok)throw new AssertionError(reason);
        System.out.println("PASS  "+reason);
    }
    public static void main(String[] args) {
        check(NoticeUse.ACCESS.blocked(false,channel->true)==NoticeUse.Channel.APP,"global denial takes precedence over individual channels");
        check(NoticeUse.ACCESS.blocked(true,c->c!=NoticeUse.Channel.INCOMING)==NoticeUse.Channel.INCOMING,"disabled request notifications target the correct channel");
        check(NoticeUse.ACCESS.blocked(true,c->c!=NoticeUse.Channel.LISTENER)==NoticeUse.Channel.LISTENER,"disabled listener notifications target the correct channel");
        check(NoticeUse.ACCESS.blocked(true,c->c!=NoticeUse.Channel.SCREEN)==NoticeUse.Channel.SCREEN,"disabled screen notifications are caught before consent");
        check(NoticeUse.SHARE.blocked(true,c->c==NoticeUse.Channel.SHARE)==null,"file access is independent of remote control notifications");
        check(NoticeUse.SHARE.blocked(true,c->false)==NoticeUse.Channel.SHARE,"file sharing links to its own notification channel");
        check(NoticeUse.RELAY.blocked(true,c->false)==NoticeUse.Channel.RELAY,"wake relay links to its own notification channel");
        check(NoticeUse.BOOT.blocked(true,c->false)==NoticeUse.Channel.BOOT,"boot reminders link to their own notification channel");
        check(NoticeUse.ACCESS.blocked(true,c->true)==null,"return from settings rechecks the current state");
        Viewport v=new Viewport();
        v.resize(1280,680,1920,1080);
        float normal=v.width();
        check(!v.contains(0,200) && v.contains(640,340),"letterbox taps are not sent to the computer");
        check(v.mapX(640)==5000 && v.mapY(340)==5000,"landscape center maps to remote center");
        v.resize(1280,800,1920,1080);
        check(v.width()>normal && v.mapX(640)==5000 && v.mapY(400)==5000,"hiding bars expands the desktop and keeps coordinates aligned");
        int x=v.mapX(410),y=v.mapY(390);
        v.pinch(410,390,410,390,2f);
        check(Math.abs(v.mapX(410)-x)<2 && Math.abs(v.mapY(390)-y)<2,"pinch anchored at fingertips");
        v.pinch(0,0,9000,-9000,10);
        check(v.zoom<=5.001f && Math.abs(v.left)<0.1 && Math.abs(v.top+v.height()-800)<0.1,"panning clamps at both edges");
        v.resize(800,1200,1920,1080);
        v.fit();
        check(!v.contains(10,40) && v.mapY(600)==5000,"portrait keeps aspect and ignores black bars");
        v.fill();
        check(v.height()>=1199 && v.width()>=799,"fill makes the center usable on tall displays");
        v.fit();
        check(v.mapX(-900)==0 && v.mapX(1600)==10000,"normalized pointer clamped");
        AccessWindow window=new AccessWindow("me","100.64.0.1","pc","100.64.0.2",1000L);
        check(window.remaining(2500L)==598500 && window.remaining(700000L)==0,"countdown and expiry use the same monotonic deadline");
        check(!window.claim("me","100.64.0.1","other","100.64.0.2",1200L),"pre-approval is specific to a device");
        check(!window.claim("me","100.64.0.1","pc","100.64.0.3",1500L),"replaced device address is refused");
        check(!window.claim("new","100.64.0.1","pc","100.64.0.2",1600L),"a new local identity invalidates approval");
        check(window.claim("me","100.64.0.1","pc","100.64.0.2",1800L),"chosen peer may join once");
        check(window.remaining(1900L)==0 && !window.claim("me","100.64.0.1","pc","100.64.0.2",1900L),"completed approval cannot be reused");
        window=new AccessWindow("me","local","pc","target",2000L);
        check(!window.claim("me","local","pc","target",2000L+AccessWindow.LIFETIME),"expired pre-approval rejected");
        window=new AccessWindow("me","local","pc","target",2000L);
        window.cancel();
        check(!window.claim("me","local","pc","target",2001L),"cancelled pre-approval rejected");
        final AccessWindow simultaneous=new AccessWindow("me","local","pc","target",2000L);
        java.util.concurrent.atomic.AtomicInteger grants=new java.util.concurrent.atomic.AtomicInteger();
        Thread[] callers=new Thread[12];
        for(int i=0;i<callers.length;i++){
            callers[i]=new Thread(()->{if(simultaneous.claim("me","local","pc","target",2001L))grants.incrementAndGet();});
            callers[i].start();
        }
        for(Thread t:callers)try{t.join();}catch(InterruptedException ex){throw new AssertionError(ex);}
        check(grants.get()==1,"concurrent connections cannot reuse a single approval");
    }
}
