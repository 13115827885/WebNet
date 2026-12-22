package io.github.webnetapp;

import android.content.Context;
import android.net.*;
import android.os.Build;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.*;

/** Embedded tsnet. Only the verified node and its private sockets are used.
 * No VPN service, localhost proxy, shared credentials or external client. */
final class Mesh {
    private static native byte[] callNative(byte[] json);
    private static native int transferNative(int id,byte[] b,int off,int n,boolean send);
    static { System.loadLibrary("webnet"); }
    static final ExecutorService network=Executors.newSingleThreadExecutor();
    private static boolean observing;
    static volatile State state=new State();
    static final class Device {
        final String id,name,ip,os,route;
        final boolean online,trusted,viewOnly;
        Device(JSONObject o){
            id=o.optString("ID");name=o.optString("HostName");ip=o.optString("Address");
            os=o.optString("OS");route=o.optString("Route");
            online=o.optBoolean("Online");trusted=o.optBoolean("Trusted");viewOnly=o.optBoolean("ViewOnly");
        }
        String description(){return name+"    "+ip;}
        @Override public String toString(){return id+name+ip+online+trusted+viewOnly+route;}
    }
    static final class State {
        Device self;
        String relayId="",relayName="",relayMac="";
        int relayCount;
        String status="Stopped";
        final List<Device> peers=new ArrayList<>();
        State(){}
        State(JSONObject o){
            status=o.optString("BackendState");
            JSONObject s=o.optJSONObject("Self");
            if(s==null || !"Running".equals(status))return;
            self=new Device(s);
            JSONObject relay=o.optJSONObject("Relay");
            if(relay!=null){
                relayId=relay.optString("ID");relayName=relay.optString("Name");
                relayMac=relay.optString("MAC");relayCount=relay.optInt("Count");
            }
            JSONObject remote=o.optJSONObject("Peer");
            if(remote!=null)for(Iterator<String> it=remote.keys();it.hasNext();){
                JSONObject p=remote.optJSONObject(it.next());
                if(p!=null)peers.add(new Device(p));
            }
            peers.sort((a,b)->{
                boolean x=a.name.regionMatches(true,0,"webnet-",0,7),y=b.name.regionMatches(true,0,"webnet-",0,7);
                if(x!=y)return x?-1:1;
                if(a.online!=b.online)return a.online?-1:1;
                return a.name.compareToIgnoreCase(b.name);
            });
        }
        Device byAddress(String ip){for(Device p:peers)if(p.ip.equals(ip))return p;return null;}
        Device byId(String id){for(Device p:peers)if(p.id.equals(id))return p;return null;}
        @Override public String toString(){return status+String.valueOf(self)+peers+relayId+relayMac+relayCount;}
    }
    static JSONObject call(String op,Object... fields)throws IOException {
        try {
            JSONObject r=new JSONObject().put("Op",op);
            for(int i=0;i<fields.length;i+=2)r.put((String)fields[i],fields[i+1]);
            byte[] data=callNative(r.toString().getBytes(StandardCharsets.UTF_8));
            if(data==null)throw new IOException("内置网络无响应。");
            JSONObject response=new JSONObject(new String(data,StandardCharsets.UTF_8));
            String message=response.optString("Error");
            if(!message.isEmpty())throw new IOException(message);
            return response;
        }catch(JSONException e){throw new IOException("无法读取网络状态。",e);}
    }
    private static void links(ConnectivityManager cm) {
        try {
            LinkProperties lp=cm.getLinkProperties(cm.getActiveNetwork());
            JSONArray links=new JSONArray();
            String name="",gateway="";
            if(lp!=null && lp.getInterfaceName()!=null){
                name=lp.getInterfaceName();
                int index=1,mtu=1500;
                try {
                    NetworkInterface it=NetworkInterface.getByName(name);
                    if(it!=null){index=it.getIndex();mtu=it.getMTU();}
                } catch(Exception ignored){}
                JSONArray addresses=new JSONArray();
                for(LinkAddress a:lp.getLinkAddresses()){
                    String ip=a.getAddress().getHostAddress().split("%")[0];
                    addresses.put(ip+"/"+a.getPrefixLength());
                }
                for(RouteInfo r:lp.getRoutes())if(r.isDefaultRoute() && r.getGateway() instanceof Inet4Address)gateway=r.getGateway().getHostAddress();
                links.put(new JSONObject().put("Name",name).put("Index",index).put("MTU",mtu).put("Addresses",addresses));
            }
            call("links","Links",links,"Default",name,"Gateway",gateway);
        }catch(Exception ignored){}
    }
    static void start(Context context,boolean interactive)throws IOException {
        Context app=context.getApplicationContext();
        ConnectivityManager cm=app.getSystemService(ConnectivityManager.class);
        if(!observing) {
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback(){
                @Override public void onLinkPropertiesChanged(Network n,LinkProperties lp){network.execute(()->links(cm));}
                @Override public void onLost(Network n){network.execute(()->links(cm));}
            });
            observing=true;
        }
        links(cm);
        String model=Build.MODEL.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+","-").replaceAll("^-|-$","");
        if(model.length()>52)model=model.substring(0,52);
        call("start","Dir",new File(app.getNoBackupFilesDir(),"network").getAbsolutePath(),"Name","webnet-"+(model.isEmpty()?"android":model),"Interactive",interactive);
    }
    static State refresh()throws IOException {return state=new State(call("status"));}
    static void stop(boolean logout)throws IOException {
        state=new State();
        call(logout?"logout":"stop");
    }
    static void close(int h){if(h!=0)try{call("close","Handle",h);}catch(IOException ignored){}}
    static void revoke(String id)throws IOException {call("revoke","ID",id);}
    static SocketLink dial(String local,Device peer,int port)throws IOException {
        SocketLink io=new SocketLink(local,peer);
        try {io.open(port);return io;}catch(IOException e){io.close();throw e;}
    }
    static final class Listener extends ServerSocket {
        private final AtomicInteger id;
        private final int port;
        Listener(String local,Device peer,int port)throws IOException {
            super();
            this.port=port;
            id=new AtomicInteger(call("listen","Local",local,"Port",port,"ID",peer==null?"":peer.id,
                "IP",peer==null?"":peer.ip).optInt("Handle"));
        }
        @Override public int getLocalPort(){return port;}
        @Override public SocketLink accept()throws IOException {
            JSONObject r=call("accept","Handle",id.get());
            return new SocketLink(r);
        }
        @Override public void close()throws IOException {
            if(id!=null)Mesh.close(id.getAndSet(0));
            super.close();
        }
    }

    static final class SocketLink extends Socket {
        private final AtomicInteger id=new AtomicInteger();
        private final String local;
        final Device peer;
        SocketLink(String local,Device peer){this.local=local;this.peer=peer;}
        SocketLink(JSONObject r)throws IOException {
            local="";
            JSONObject p=r.optJSONObject("Remote");
            if(p==null){Mesh.close(r.optInt("Handle"));throw new IOException("设备身份不可用。");}
            peer=new Device(p);id.set(r.optInt("Handle"));
        }
        void grant(boolean viewOnly)throws IOException {call("grant","Handle",id.get(),"ViewOnly",viewOnly);}
        @Override public InetAddress getInetAddress(){try{return InetAddress.getByName(peer.ip);}catch(Exception e){return null;}}
        void open(int port)throws IOException {
            if(isClosed() || id.get()!=0)throw new IOException("连接不可用。");
            int h=call("dial","ID",peer.id,"IP",peer.ip,"Local",local,"Port",port).optInt("Handle");
            id.set(h);
            if(isClosed()){Mesh.close(id.getAndSet(0));throw new IOException("已取消。");}
        }
        @Override public void connect(SocketAddress endpoint,int timeout)throws IOException {
            InetSocketAddress dest=(InetSocketAddress)endpoint;
            if(!dest.getAddress().getHostAddress().equals(peer.ip))throw new IOException("设备地址不匹配。");
            open(dest.getPort());
        }
        @Override public void setSoTimeout(int timeout){} // deadlines enforced by the native transport
        @Override public synchronized void close()throws IOException {
            super.close();
            Mesh.close(id.getAndSet(0));
        }
        private final InputStream in=new InputStream(){
            public int read()throws IOException{byte[] b=new byte[1];return read(b,0,1)<0?-1:b[0]&255;}
            public int read(byte[] b,int off,int count)throws IOException {
                if(count==0)return 0;
                int n=transferNative(id.get(),b,off,count,false);
                if(n<0)throw new EOFException("连接中断。");
                return n==0?-1:n;
            }
        };
        private final OutputStream out=new OutputStream(){
            public void write(int b)throws IOException{write(new byte[]{(byte)b},0,1);}
            public void write(byte[] b,int off,int count)throws IOException{
                if(count>0 && transferNative(id.get(),b,off,count,true)!=count)throw new EOFException("连接中断。");
            }
        };
        @Override public InputStream getInputStream(){return in;}
        @Override public OutputStream getOutputStream(){return out;}
    }
}
