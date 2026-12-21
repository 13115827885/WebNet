using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using WebNet;

// Exercise both real wire implementations with synthetic frames only.
// Never capture a local screen or move a system pointer in a unit test.
class WireTests {
    static void Check(bool ok,string name){if(!ok)throw new Exception(name);Console.WriteLine("PASS  "+name);}
    static int Main(){
        var listener=new TcpListener(IPAddress.Loopback,0);
        try{
            bool blocked=false;
            try{RemoteWire.Frame(new MemoryStream(new byte[]{255,255,255,255}));}catch(InvalidDataException){blocked=true;}
            Check(blocked,"negative remote frame length");
            blocked=false;
            try{RemoteWire.ReadCommand(new MemoryStream(RemoteWire.Command(1,10001,0,1,1,1)));}catch(InvalidDataException){blocked=true;}
            Check(blocked,"out-of-range Windows pointer blocked");
            Check(!RemoteWire.ValidJpeg(new byte[]{255,216,255,192,0,8,8,32,32,0,1,1}),"oversized decoded image blocked");
            listener.Start();
            var accept=listener.AcceptTcpClientAsync();
            var proc=new System.Diagnostics.ProcessStartInfo(Path.Combine(Environment.GetEnvironmentVariable("JAVA_HOME"),@"bin\java.exe"),
                "-Djava.awt.headless=true -cp build/java-tests io.github.webnetapp.WireTests "+((IPEndPoint)listener.LocalEndpoint).Port){UseShellExecute=false};
            using(var java=System.Diagnostics.Process.Start(proc)){
                if(!accept.Wait(15000))throw new TimeoutException();
                using(var client=accept.Result){
                    client.ReceiveTimeout=13000;client.SendTimeout=13000;
                    var io=client.GetStream();
                    Check(RemoteWire.Take(io,4).SequenceEqual(RemoteWire.Hello),"mobile control request");
                    io.WriteByte(RemoteWire.Mouse);
                    Check(RemoteWire.ReadCommand(io)[0]==0,"mobile ready acknowledgment");
                    using(var raw=new Bitmap(1280,720))
                    using(var small=new Bitmap(640,360))
                    using(var settings=DesktopHost.Options()){
                        using(var g=Graphics.FromImage(raw))g.Clear(Color.RoyalBlue);
                        byte[] bytes=DesktopHost.Encode(raw,small,DesktopHost.Codec(),settings);
                        Check(RemoteWire.ValidJpeg(bytes),"Windows frame bounds");
                        RemoteWire.Frame(io,bytes);
                    }
                    var action=RemoteWire.ReadCommand(io);
                    Check(action.SequenceEqual(new[]{1,2500,4000,8500,7500,530}) && RemoteWire.Position(10000,1280)==1279,"mobile drag reaches Windows");
                    io.Write(RemoteWire.Hello,0,4);
                    Check(io.ReadByte()==RemoteWire.Touch,"Android control accepted");
                    io.Write(RemoteWire.Command(0),0,11);
                    using(var ms=new MemoryStream(RemoteWire.Frame(io)))
                    using(var image=new Bitmap(ms))Check(image.Width==360 && image.Height==720 && image.GetPixel(100,220).G>200,"Windows reads Android JPEG");
                    io.Write(RemoteWire.Command(1,5000,8500,5000,1500,300),0,11);
                    io.Write(RemoteWire.Command(RemoteWire.Back),0,11);
                }
                Check(java.WaitForExit(14000) && java.ExitCode==0,"desktop/phone remote wire compatibility");
            }
            return 0;
        }catch(Exception ex){Console.Error.WriteLine(ex);return 1;}
        finally{listener.Stop();}
    }
}
