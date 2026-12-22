package io.github.webnetapp;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Read-only, single peer, single tree. The root resolves children by listing,
 * never by joining untrusted href text to a filesystem or provider URI. */
final class DavServer implements Closeable {
    interface Node {
        String name();
        boolean folder();
        long size();
        InputStream open() throws IOException;
        List<? extends Node> children() throws IOException;
    }
    private final ServerSocket listener;
    private final Node root;
    private final String peer,auth,host;
    private final java.util.function.Predicate<Socket> verified;
    private final Set<Socket> active=Collections.synchronizedSet(new HashSet<>());
    private final ExecutorService workers=Executors.newFixedThreadPool(4);
    private volatile boolean closed;
    DavServer(Node root,String address,String peer,int port,String code)throws IOException {
        this(root,address,peer,code,loopback(address,port));
    }
    private static ServerSocket loopback(String address,int port)throws IOException {
        InetAddress ip=InetAddress.getByName(address);
        if(!ip.isLoopbackAddress())throw new IOException("测试监听仅支持回环地址。");
        return new ServerSocket(port,6,ip);
    }
    DavServer(Node root,String address,String peer,String code,ServerSocket endpoint)throws IOException {
        this(root,address,peer,code,endpoint,s->false);
    }
    DavServer(Node root,String address,String peer,String code,ServerSocket endpoint,java.util.function.Predicate<Socket> verified)throws IOException {
        this.verified=verified;
        this.root=root;this.peer=peer;
        auth=DavClient.basic("webnet",code);
        listener=endpoint;
        host=address+":"+listener.getLocalPort();
        new Thread(this::accept,"webnet-listener").start();
    }
    int port(){return listener.getLocalPort();}
    private void accept() {
        while(!closed) {
            try {
                Socket s=listener.accept();
                synchronized(active) {
                    if(closed || !peer.equals(s.getInetAddress().getHostAddress()) || active.size()>=4){s.close();continue;}
                    active.add(s);
                    workers.execute(()->{
                        try(Socket socket=s) {handle(socket);}
                        catch(Exception ignored){} finally {active.remove(s);}
                    });
                }
            } catch(IOException e) {close();}
        }
    }
    public void close() {
        closed=true;
        try {listener.close();}catch(IOException ignored){}
        synchronized(active) {
            for(Socket s:active)try{s.close();}catch(IOException ignored){}
            workers.shutdownNow();
        }
    }
    private Node resolve(String path)throws IOException {
        if(!path.startsWith("/") || path.contains("//") || path.contains("?") || path.contains("#"))return null;
        Node current=root;
        for(String raw:path.substring(1).split("/")) {
            if(raw.isEmpty())continue;
            String part=DavClient.decode(raw);
            if(!DavClient.safe(part) || !current.folder())return null;
            Node found=null;
            for(Node item:current.children())if(part.equals(item.name())){found=item;break;}
            if(found==null)return null;
            current=found;
        }
        return current;
    }
    private void handle(Socket s)throws Exception {
        s.setSoTimeout(12000);
        InputStream in=new BufferedInputStream(s.getInputStream());
        OutputStream out=s.getOutputStream();
        int[] budget={16384};
        String[] req=DavClient.line(in,budget).split(" ");
        if(req.length!=3 || !req[2].startsWith("HTTP/1."))return;
        Map<String,String> h=DavClient.headers(in,budget);
        if(!host.equals(h.get("host")) || h.containsKey("transfer-encoding")){status(out,"400 Bad Request",0,"");return;}
        String allowed="Allow: OPTIONS, HEAD, GET, PROPFIND\r\nDAV: 1\r\n";
        if("OPTIONS".equals(req[0])){status(out,"200 OK",0,allowed);return;}
        String method=h.getOrDefault("authorization","");
        boolean byDevice="WebNet-Device".equals(method) && verified.test(s);
        if(!byDevice && !MessageDigest.isEqual(auth.getBytes(StandardCharsets.UTF_8),method.getBytes(StandardCharsets.UTF_8))) {
            status(out,"401 Unauthorized",0,"WWW-Authenticate: Basic realm=\"WebNet\", charset=\"UTF-8\"\r\n");return;
        }
        if(!"PROPFIND".equals(req[0]) && !"GET".equals(req[0]) && !"HEAD".equals(req[0])) {
            status(out,"405 Method Not Allowed",0,allowed);return;
        }
        int len=Integer.parseInt(h.getOrDefault("content-length","0"));
        if(len<0 || len>65536){status(out,"413 Payload Too Large",0,"");return;}
        if(h.containsKey("expect"))out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        for(int i=0;i<len;i++)if(in.read()<0)return;
        try { serve(out,req,h); }
        catch(SecurityException e){status(out,"403 Forbidden",0,"");}
    }
    private void serve(OutputStream out,String[] req,Map<String,String> h)throws IOException {
        Node node=resolve(req[1]);
        if(node==null){status(out,"404 Not Found",0,"");return;}
        if("PROPFIND".equals(req[0])) {
            String depth=h.getOrDefault("depth","1");
            if(!"0".equals(depth) && !"1".equals(depth)){status(out,"403 Forbidden",0,"");return;}
            String path=req[1].endsWith("/")?req[1].substring(0,req[1].length()-1):req[1];
            StringBuilder body=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><D:multistatus xmlns:D=\"DAV:\">");
            props(body,node,path);
            if("1".equals(depth) && node.folder()) {
                int count=0;
                for(Node child:node.children()) {
                    if(closed)return;
                    if(!DavClient.safe(child.name()))continue;
                    if(++count>10000 || body.length()>DavClient.MAX_XML){status(out,"507 Insufficient Storage",0,"");return;}
                    props(body,child,path+"/"+DavClient.encode(child.name()));
                }
            }
            byte[] data=body.append("</D:multistatus>").toString().getBytes(StandardCharsets.UTF_8);
            if(data.length>DavClient.MAX_XML){status(out,"507 Insufficient Storage",0,"");return;}
            status(out,"207 Multi-Status",data.length,"Content-Type: application/xml; charset=utf-8\r\n");
            out.write(data);
        } else {
            if(node.folder()){status(out,"404 Not Found",0,"");return;}
            try(InputStream data=node.open()) {
                if(data==null){status(out,"404 Not Found",0,"");return;}
                status(out,"200 OK",node.size(),"Content-Type: application/octet-stream\r\n");
                if("HEAD".equals(req[0]))return;
                byte[] buf=new byte[65536];
                int n;
                while(!closed && (n=data.read(buf))>=0)out.write(buf,0,n);
            }
        }
    }
    private static void status(OutputStream out,String text,long size,String extra)throws IOException {
        out.write(("HTTP/1.1 "+text+"\r\nConnection: close\r\nCache-Control: no-store\r\n"+
            (size<0?"":"Content-Length: "+size+"\r\n")+extra+"\r\n").getBytes(StandardCharsets.US_ASCII));
    }
    private static String xml(String value){return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");}
    private static void props(StringBuilder b,Node n,String path) {
        b.append("<D:response><D:href>").append(xml(path)).append(n.folder()?"/":"").append("</D:href>")
         .append("<D:propstat><D:prop><D:displayname>").append(xml(n.name())).append("</D:displayname><D:resourcetype>")
         .append(n.folder()?"<D:collection/>":"").append("</D:resourcetype>");
        if(!n.folder() && n.size()>=0)b.append("<D:getcontentlength>").append(n.size()).append("</D:getcontentlength>");
        b.append("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>");
    }
}
