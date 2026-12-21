package io.github.webnetapp;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.SocketFactory;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import org.xml.sax.InputSource;

/** Small read-only DAV client for WebNet and Twig. A single request per socket,
 * no DNS, proxy, redirect, retry or credential persistence. */
final class DavClient {
    static final int MAX_XML=8*1024*1024;
    static final class Entry {
        String name, path;
        boolean directory;
        long size=-1;
    }
    interface Progress {void update(long received,long total);}
    private final String ip,authorization,local;
    private final int port;
    interface Source {Socket createSocket()throws IOException;}
    private final Source factory;
    private volatile Socket active;
    private volatile boolean cancelled;
    DavClient(SocketFactory factory,String ip,int port,String user,String password) {
        this(factory,null,ip,port,user,password);
    }
    DavClient(SocketFactory factory,String local,String ip,int port,String user,String password) {
        this(factory::createSocket,local,ip,port,user,password);
    }
    DavClient(Source factory,String local,String ip,int port,String user,String password) {
        this.local=local;
        if(port<1 || port>65535)throw new IllegalArgumentException("端口范围为 1–65535。");
        if(user.trim().isEmpty() || user.contains(":") || password.isEmpty())throw new IllegalArgumentException("请填写账号和访问码。");
        this.factory=factory;this.ip=ip;this.port=port;
        authorization=basic(user,password);
    }
    static String basic(String user,String pass) {
        return "Basic "+Base64.getEncoder().encodeToString((user+":"+pass).getBytes(StandardCharsets.UTF_8));
    }
    static boolean tailIP(String s) {
        if(s==null || !s.matches("100\\.[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}") || s.equals("100.100.100.100"))return false;
        String[] parts=s.split("\\.");
        for(String p:parts) if((p.startsWith("0") && p.length()>1) || Integer.parseInt(p)>255)return false;
        return Integer.parseInt(parts[1])>=64 && Integer.parseInt(parts[1])<=127;
    }
    static String encode(String part) throws IOException {
        return URLEncoder.encode(part,"UTF-8").replace("+","%20").replace("*","%2A");
    }
    static String decode(String part) throws IOException {
        try { return URLDecoder.decode(part.replace("+","%2B"),"UTF-8"); }
        catch(IllegalArgumentException e) {throw new IOException("文件路径编码错误。");}
    }
    static boolean safe(String name) {
        if(name==null || name.length()==0 || name.length()>255 || name.equals(".") || name.equals(".."))return false;
        for(char c:name.toCharArray())if(c=='/' || c=='\\' || Character.isISOControl(c))return false;
        return true;
    }
    static String line(InputStream in,int[] left) throws IOException {
        StringBuilder b=new StringBuilder();
        while(--left[0]>=0) {
            int c=in.read();
            if(c==-1)throw new EOFException("连接已中断。");
            if(c=='\n')return b.toString();
            if(c=='\r')continue;
            if((c<32 && c!=9) || c>126)throw new IOException("响应头无效。");
            b.append((char)c);
        }
        throw new IOException("响应头太长。");
    }
    static Map<String,String> headers(InputStream in,int[] budget) throws IOException {
        Map<String,String> result=new HashMap<>();
        while(true) {
            String l=line(in,budget);
            if(l.isEmpty())return result;
            int i=l.indexOf(':');
            if(i<1)throw new IOException("协议错误。");
            String key=l.substring(0,i).trim().toLowerCase(Locale.ROOT);
            String previous=result.put(key,l.substring(i+1).trim());
            if(previous!=null && !key.equals("set-cookie"))throw new IOException("重复的响应头。");
        }
    }
    void cancel() {
        cancelled=true;
        Socket s=active;
        if(s!=null)try{s.close();}catch(IOException ignored){}
    }
    private void fetch(String path,boolean listing,OutputStream out,long max,Progress progress)throws IOException {
        if(!path.startsWith("/") || path.contains("//") || path.contains("\\") || path.contains("?") || path.contains("#")
                || path.indexOf('\n')>=0 || path.indexOf('\r')>=0)throw new IOException("无效的文件路径。");
        try(Socket s=factory.createSocket()) {
            active=s;
            if(cancelled)throw new IOException("已取消。");
            if(local!=null)s.bind(new InetSocketAddress(InetAddress.getByName(local),0));
            s.connect(new InetSocketAddress(InetAddress.getByName(ip),port),12000);
            s.setSoTimeout(20000);
            String request=(listing?"PROPFIND ":"GET ")+path+" HTTP/1.1\r\nHost: "+ip+":"+port+
                "\r\nAuthorization: "+authorization+"\r\nConnection: close\r\nAccept-Encoding: identity\r\n"+
                (listing?"Depth: 1\r\nContent-Length: 0\r\n":"")+"\r\n";
            s.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            InputStream in=new BufferedInputStream(s.getInputStream(),32768);
            int[] remaining={16384};
            String[] status=line(in,remaining).split(" ",3);
            if(status.length<2 || !status[0].startsWith("HTTP/1."))throw new IOException("对方未返回 HTTP 响应。");
            if(status[1].equals("401"))throw new IOException("账号或访问码错误，请核对共享端设置。");
            if(status[1].equals("404"))throw new IOException("没有找到该文件或目录。");
            if(status[1].equals("507"))throw new IOException("目录过大，请改选较小的文件夹。");
            if(!status[1].equals(listing?"207":"200"))throw new IOException("无法访问，对端返回 HTTP "+status[1]+"。");
            Map<String,String> h=headers(in,remaining);
            boolean chunked="chunked".equalsIgnoreCase(h.get("transfer-encoding"));
            long total=chunked?-1:Long.parseLong(h.getOrDefault("content-length","-1"));
            if(total>max || total< -1)throw new IOException("内容太大，请改选较小的目录或直接下载。");
            long count=0;
            byte[] buf=new byte[65536];
            do {
                long bytes=total;
                if(chunked) {
                    bytes=Long.parseLong(line(in,new int[]{128}).split(";",2)[0],16);
                    if(bytes<0)throw new IOException("传输分段无效。");
                    if(bytes==0)break;
                }
                while(bytes!=0) {
                    if(cancelled)throw new IOException("已取消。");
                    int n=in.read(buf,0,bytes<0?buf.length:(int)Math.min(bytes,buf.length));
                    if(n<0) {
                        if(bytes>0)throw new EOFException("文件传输中断。");
                        break;
                    }
                    if(bytes>0)bytes-=n;
                    count+=n;
                    if(count>max)throw new IOException("内容超过限制。");
                    out.write(buf,0,n);
                    if(progress!=null)progress.update(count,total);
                }
                if(chunked && !line(in,new int[]{4}).isEmpty())throw new IOException("传输分段无效。");
            } while(chunked);
        } catch(SocketTimeoutException|SocketException e) {
            throw new IOException(cancelled?"已取消。":"无法连接，请检查两端网络、共享状态和端口。",e);
        } finally {active=null;}
    }
    void save(Entry file,OutputStream output,Progress progress)throws IOException {
        fetch(file.path,false,output,Long.MAX_VALUE,progress);
    }
    byte[] preview(Entry file)throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        fetch(file.path,false,out,16*1024*1024,null);return out.toByteArray();
    }
    static String prop(Element root,String key) {
        NodeList nodes=root.getElementsByTagNameNS("DAV:",key);
        return nodes.getLength()==0?"":nodes.item(0).getTextContent();
    }
    List<Entry> list(String path)throws Exception {
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        fetch(path,true,data,MAX_XML,null);
        String raw=data.toString("UTF-8");
        // Always parse characters from UTF-8 so a different declared encoding cannot hide a DTD.
        if(raw.contains("<!DOCTYPE") || raw.contains("<!ENTITY"))throw new IOException("不允许包含 DTD 的目录。");
        DocumentBuilderFactory db=DocumentBuilderFactory.newInstance();
        db.setNamespaceAware(true);db.setExpandEntityReferences(false);
        Element root=db.newDocumentBuilder().parse(new InputSource(new StringReader(raw))).getDocumentElement();
        if(!"multistatus".equals(root.getLocalName()) || !"DAV:".equals(root.getNamespaceURI()))throw new IOException("无法识别 WebDAV 目录。");
        List<Entry> items=new ArrayList<>();
        NodeList nodes=root.getElementsByTagNameNS("DAV:","response");
        String parent=decode(path);
        for(int i=0;i<nodes.getLength();i++) {
            Element node=(Element)nodes.item(i);
            String href=prop(node,"href");
            if(!href.startsWith("/") || href.contains("?") || href.contains("#") || href.contains("//"))continue;
            if(href.endsWith("/"))href=href.substring(0,href.length()-1);
            int slash=href.lastIndexOf('/');
            if(slash<0 || !decode(href.substring(0,slash+1)).equals(parent))continue;
            String name=decode(href.substring(slash+1));
            if(!safe(name) || !prop(node,"status").contains(" 200 "))continue;
            Entry item=new Entry();
            item.name=name;item.directory=node.getElementsByTagNameNS("DAV:","collection").getLength()>0;
            item.path=path+encode(name)+(item.directory?"/":"");
            try {item.size=Long.parseLong(prop(node,"getcontentlength"));}catch(NumberFormatException ignored){}
            items.add(item);
        }
        items.sort((a,b)->a.directory==b.directory?a.name.compareToIgnoreCase(b.name):(a.directory?-1:1));
        return items;
    }
}
