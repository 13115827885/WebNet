package io.github.webnetapp;

import java.io.*;
import java.util.*;
import java.net.*;
import javax.net.SocketFactory;
import java.nio.charset.StandardCharsets;

public class DavTests {
    static class Entry implements DavServer.Node {
        String name,value;
        List<Entry> entries;
        Entry(String name,String value){this.name=name;this.value=value;}
        Entry(String name,Entry... items){this.name=name;entries=Arrays.asList(items);}
        public String name(){return name;}
        public boolean folder(){return entries!=null;}
        public long size(){return folder()?-1:value.getBytes(StandardCharsets.UTF_8).length;}
        public InputStream open(){return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));}
        public List<Entry> children(){return entries;}
    }
    static void check(boolean ok,String name) {
        if(!ok)throw new AssertionError(name);
        System.out.println("PASS  "+name);
    }
    static void read(int port,String pass)throws Exception {
        DavClient c=new DavClient(SocketFactory.getDefault(),"127.0.0.1",port,"webnet",pass);
        List<DavClient.Entry> list=c.list("/");
        check(list.size()==2 && list.get(0).directory && list.get(0).name.equals("文档 + 100%"),"directory and escaping");
        DavClient.Entry file=c.list(list.get(0).path).get(0);
        check(file.name.equals("文件 #1.txt"),"Unicode and #");
        check(new String(c.preview(file),StandardCharsets.UTF_8).trim().equals("Twig"),"nested GET");
        ByteArrayOutputStream out=new ByteArrayOutputStream();c.save(list.get(1),out,null);
        check(out.toString("UTF-8").trim().equals("WebNet-test"),"streamed file");
        boolean denied=false;
        try {new DavClient(SocketFactory.getDefault(),"127.0.0.1",port,"webnet","wrong").list("/");}
        catch(IOException e){denied=e.getMessage().contains("账号");}
        check(denied,"reject wrong password");
    }
    static void test(String[] args)throws Exception {
        check(MenuAim.protect(20,20,70,55,50,120,0,120,70) && MenuAim.protect(120,20,70,55,90,20,0,120,100),"diagonal menu intent");
        check(!MenuAim.protect(20,20,25,80,21,120,0,120,10) && !MenuAim.protect(20,20,70,55,80,120,0,120,50)
            && !MenuAim.protect(20,20,70,55,50,120,0,120,330),"exit, reversal and timeout");
        check(DavClient.tailIP("100.64.0.1") && DavClient.tailIP("100.127.255.254") && !DavClient.tailIP("100.128.0.1")
            && !DavClient.tailIP("100.100.100.100") && !DavClient.tailIP("127.0.0.1") && !DavClient.tailIP("100.099.0.1"),"IP policy");
        check(!DavClient.safe("..") && !DavClient.safe("a/b") && !DavClient.safe("\\root"),"name policy");
        String pass="test-only";
        Entry root=new Entry("root",new Entry("文档 + 100%",new Entry("文件 #1.txt","Twig")),new Entry("hello.txt","WebNet-test"));
        try(DavServer s=new DavServer(root,"127.0.0.1","127.0.0.1",0,pass)) {
            read(s.port(),pass);
            if(args.length>0) {
                Process p=new ProcessBuilder(args[0],"java",Integer.toString(s.port()),pass).inheritIO().start();
                check(p.waitFor()==0,"Windows client and Android server");
            }
        }
        if(args.length==3)read(Integer.parseInt(args[1]),args[2]);
    }
    public static void main(String[] args)throws Exception {
        if(args.length==2 && args[0].equals("windows"))read(Integer.parseInt(args[1]),"interop-only");
        else test(args);
    }
}
