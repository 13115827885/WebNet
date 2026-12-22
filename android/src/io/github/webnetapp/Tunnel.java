package io.github.webnetapp;

import java.io.IOException;

final class Tunnel {
    final String local,network,identity;
    final Mesh.Device target;
    private Tunnel(Mesh.Device self,Mesh.Device target) {
        local=self.ip;identity=self.id;
        network=self.id+"/"+local+"/"+target.id;
        this.target=target;
    }
    static Tunnel check(String peer,String id)throws IOException {
        Mesh.State state=Mesh.state;
        if(state.self==null)throw new IOException("请先在 WebNet 登录并连接。");
        Mesh.Device target=state.byId(id);
        if(target==null || !target.ip.equals(peer) || !DavClient.tailIP(peer))
            throw new IOException("请从当前设备列表重新选择对方。");
        return new Tunnel(state.self,target);
    }
}
