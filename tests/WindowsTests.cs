using System;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading;
using System.Net;
using WebNet;

class WindowsTests {
    static void Check(bool ok,string test) {
        if(!ok) throw new Exception(test);
        Console.WriteLine("PASS  "+test);
    }
    static int Request(int port,string method,string path,string key) {
        using(var c=new System.Net.Sockets.TcpClient("127.0.0.1",port)) {
            var io=c.GetStream();
            var msg=Encoding.ASCII.GetBytes(method+" "+path+" HTTP/1.1\r\nHost: 127.0.0.1:"+port+"\r\nAuthorization: Basic "+
                Convert.ToBase64String(Encoding.UTF8.GetBytes("webnet:"+key))+"\r\n\r\n");
            io.Write(msg,0,msg.Length);
            return int.Parse(new StreamReader(io).ReadLine().Split(' ')[1]);
        }
    }
    static void Browse(int port,string pass,string folder) {
        var client=new Dav("127.0.0.1","127.0.0.1",port,"webnet",pass);
        var ct=CancellationToken.None;
        var list=client.List("/",ct);
        Check(list.Count==2 && list[0].Name=="文档 + 100%" && list[0].Folder,"WebDAV folder names");
        var file=client.List(list[0].Href,ct).Single();
        Check(file.Name=="文件 #1.txt" && !file.Folder,"nested Unicode filename");
        Check(Encoding.UTF8.GetString(client.Preview(file,ct)).Trim()=="Twig","content byte check");
        var target=Path.Combine(folder,"result.txt");
        client.Download(list[1],target,ct,null);
        Check(File.ReadAllText(target).Trim()=="WebNet-test","download");
        bool failed=false;
        try {client.Download(file,target,ct,null);} catch(IOException){failed=true;}
        Check(failed && File.ReadAllText(target).Trim()=="WebNet-test" && Directory.GetFiles(folder,"*.part").Length==0,"no overwrite or partials");
        failed=false;
        try { new Dav("127.0.0.1","127.0.0.1",port,"webnet","wrong").List("/",ct); } catch(IOException ex){failed=ex.Message.Contains("密码");}
        Check(failed,"wrong password rejected");
    }
    static int Main(string[] args) {
        try { Run(args); return 0; } catch(Exception ex) { Console.Error.WriteLine(ex); return 1; }
    }
    static void Run(string[] args) {
        Check(MenuAim.Protect(20,20,70,55,50,120,0,120,100) && MenuAim.Protect(120,20,70,55,90,20,0,120,100),"menu diagonal aim in both directions");
        Check(!MenuAim.Protect(20,20,25,80,21,120,0,120,10) && !MenuAim.Protect(20,20,70,55,80,120,0,120,100)
            && !MenuAim.Protect(20,20,70,55,50,120,0,120,330),"menu exits, reversal and timeout");
        if(args.Length==1 && args[0]=="network") {
            var net=Net.Read().GetAwaiter().GetResult();
            Check(net.Connected,"embedded WebNet node");
            Check(net.Devices.All(d=>net.Has(net.Self.Address,d)),"peer status and stable IDs");
            return;
        }
        Check(Net.IsTailIP("100.64.0.1") && Net.IsTailIP("100.127.255.254") && !Net.IsTailIP("100.128.0.1") && !Net.IsTailIP("127.0.0.1") && !Net.IsTailIP("100.100.100.100"),"VPN address boundaries");
        var netStatus=new Status{BackendState="Running",Self=new Device{ID="me",TailscaleIPs=new[]{"100.72.1.1"}},
            Peer=new System.Collections.Generic.Dictionary<string,Device>{{"other",new Device{ID="other",TailscaleIPs=new[]{"100.72.1.2"}}}}};
        Check(!netStatus.Has("100.72.1.1",new Device{ID="new",TailscaleIPs=new[]{"100.72.1.2"}}),"device replacement does not inherit access");
        var temp=Path.Combine(Path.GetTempPath(),"webnet-tests-"+Guid.NewGuid().ToString("N"));
        var root=Path.Combine(temp,"root");
        var nested=Directory.CreateDirectory(Path.Combine(root,"文档 + 100%"));
        File.WriteAllText(Path.Combine(root,"hello.txt"),"WebNet-test");
        File.WriteAllText(Path.Combine(nested.FullName,"文件 #1.txt"),"Twig");
        try {
            var pass=Net.Code();
            using(var s=new Share(root,"127.0.0.1","127.0.0.1",0,pass)) {
                Browse(s.Port,pass,temp);
                Check(Request(s.Port,"DELETE","/hello.txt",pass)==405 && Request(s.Port,"PUT","/hello.txt",pass)==405,"read only");
                Check(Request(s.Port,"GET","/%2e%2e/result.txt",pass)==404 && Request(s.Port,"GET","/..%5Cresult.txt",pass)==404,"path boundaries");
            }
            if(args.Length==3 && args[0]=="java") {
                File.Delete(Path.Combine(temp,"result.txt"));Browse(int.Parse(args[1]),args[2],temp);
                using(var s=new Share(root,"127.0.0.1","127.0.0.1",0,"interop-only")) {
                    var info=new System.Diagnostics.ProcessStartInfo(
                        Path.Combine(Environment.GetEnvironmentVariable("JAVA_HOME"),@"bin\java.exe"),
                        "-cp build/java-tests io.github.webnetapp.DavTests windows "+s.Port){UseShellExecute=false};
                    using(var proc=System.Diagnostics.Process.Start(info)){
                        Check(proc.WaitForExit(20000) && proc.ExitCode==0,"Android client and Windows server");
                    }
                }
            }
            if(args.Length==2) { File.Delete(Path.Combine(temp,"result.txt")); Browse(int.Parse(args[0]),args[1],temp); }
        } finally { Directory.Delete(temp,true); }
    }
}
