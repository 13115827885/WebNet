package io.github.webnetapp;

// A phone owner can arm just one new connection within the lifetime of one
// system-approved screen projection. Never serialized or restored after exit.
final class AccessWindow {
    static final long LIFETIME=10*60*1000L;
    private final String self,local,peer,remote;
    private final long from;
    private boolean closed;
    AccessWindow(String self,String local,String peer,String remote,long now){
        this.self=self;this.local=local;this.peer=peer;this.remote=remote;from=now;
    }
    synchronized long remaining(long now){
        return closed || now<from?0:Math.max(0L,LIFETIME-(now-from));
    }
    synchronized boolean claim(String id,String ip,String origin,String address,long now){
        if(remaining(now)==0 ||
            !self.equals(id) || !local.equals(ip) || !peer.equals(origin) || !remote.equals(address))return false;
        closed=true;
        return true;
    }
    synchronized void cancel(){closed=true;}
}
