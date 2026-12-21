using System;
using System.Text;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.IO;
using System.Xml;
using System.Globalization;
using System.Collections.Generic;
using System.Threading;
using System.Threading.Tasks;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace WebNet {
    internal sealed class Share : IDisposable {
        readonly string root, peer, auth, host;
        readonly TcpListener listener;
        readonly MeshListener mesh;
        readonly HashSet<IDisposable> active=new HashSet<IDisposable>();
        volatile bool stopped;
        public int Port { get; private set; }
        public Share(string folder,string local,string allowed,int port,string code,Device target=null) {
            if (String.IsNullOrEmpty(code) || !Directory.Exists(folder)) throw new IOException("请选择有效的共享目录。");
            root=Path.GetFullPath(folder).TrimEnd('\\')+"\\";
            if (root.StartsWith(@"\\") || root.Length<=3 || !Visible(new DirectoryInfo(root)))
                throw new IOException("请选择本地普通子目录，不能共享整个磁盘、隐藏目录、系统目录或链接。");
            peer=allowed;
            auth="Basic "+Convert.ToBase64String(Encoding.UTF8.GetBytes("webnet:"+code));
            if(target!=null) {
                mesh=new MeshListener(local,target,port);Port=port;
            } else {
                if(!IPAddress.IsLoopback(IPAddress.Parse(local)))throw new IOException("测试监听仅支持本机回环地址。");
                listener=new TcpListener(IPAddress.Parse(local),port);
                listener.ExclusiveAddressUse=true;
                listener.Start(8);
                Port=((IPEndPoint)listener.LocalEndpoint).Port;
            }
            host=local+":"+Port;
            Task.Run((Func<Task>)Accept);
        }
        async Task Accept() {
            while (!stopped) {
                IDisposable client;
                Stream io;
                string addr;
                try {
                    if(mesh!=null) {
                        var stream=mesh.Accept();
                        client=stream;io=stream;addr=stream.Peer.Address;
                    } else {
                        var tcp=await listener.AcceptTcpClientAsync().ConfigureAwait(false);
                        tcp.ReceiveTimeout=12000;tcp.SendTimeout=20000;
                        addr=((IPEndPoint)tcp.Client.RemoteEndPoint).Address.ToString();
                        io=tcp.GetStream();client=tcp;
                    }
                } catch (Exception) { if (!stopped) Thread.Sleep(150); continue; }
                lock(active) {
                    if (stopped || active.Count>=6 || addr!=peer) {
                        client.Dispose(); continue;
                    }
                    active.Add(client);
                }
                ThreadPool.QueueUserWorkItem(_=> {
                    try { Handle(io); } catch { /* disconnected or malformed request */ }
                    finally { lock(active) active.Remove(client); client.Dispose(); }
                });
            }
        }
        public void Dispose() {
            stopped=true;
            if(mesh!=null)mesh.Dispose();else listener.Stop();
            lock(active) foreach (var c in active) c.Dispose();
        }
        static bool Visible(FileSystemInfo f) {
            return (f.Attributes & (FileAttributes.ReparsePoint | FileAttributes.Hidden | FileAttributes.System))==0;
        }
        static bool Same(string s,string secret) {
            if (s==null || s.Length!=secret.Length) return false;
            int diff=0; for(int i=0;i<s.Length;i++) diff |= s[i]^secret[i];
            return diff==0;
        }
        static string ReadLine(Stream input,ref int budget) {
            var line=new StringBuilder();
            while(--budget>=0) {
                int b=input.ReadByte();
                if (b<0 || b>126 || (b<32 && b!=13 && b!=10 && b!=9)) throw new InvalidDataException();
                if (b==10) return line.ToString().TrimEnd('\r');
                line.Append((char)b);
            }
            throw new InvalidDataException();
        }
        static void Send(Stream s,string status,long size=0,string extra="") {
            var b=Encoding.ASCII.GetBytes("HTTP/1.1 "+status+"\r\nConnection: close\r\nCache-Control: no-store\r\nContent-Length: "+size+"\r\n"+extra+"\r\n");
            s.Write(b,0,b.Length);
        }
        static void Deny(Stream s) { Send(s,"404 Not Found"); }
        // Resolve one filesystem entry at a time. Never treat a DAV href as an OS path.
        FileSystemInfo Resolve(string path) {
            if (!path.StartsWith("/") || path.Contains("?") || path.Contains("#") || path.Contains("//")) return null;
            FileSystemInfo item=new DirectoryInfo(root);
            if (!Visible(item)) return null;
            foreach(string raw in path.Split(new[]{'/'},StringSplitOptions.RemoveEmptyEntries)) {
                string part=Uri.UnescapeDataString(raw);
                var dir=item as DirectoryInfo;
                if (dir==null || !Dav.SafeName(part)) return null;
                var next=dir.GetFileSystemInfos(part);
                item=next.FirstOrDefault(x=>x.Name==part);
                if (item==null || !Visible(item)) return null;
            }
            return item;
        }
        [DllImport("kernel32.dll",CharSet=CharSet.Unicode,SetLastError=true)]
        static extern uint GetFinalPathNameByHandle(SafeFileHandle h,StringBuilder result,uint n,uint flags);
        bool Inside(FileStream file) {
            var path=new StringBuilder(32768);
            uint n=GetFinalPathNameByHandle(file.SafeFileHandle,path,(uint)path.Capacity,0);
            return n>0 && n<path.Capacity && path.ToString().StartsWith(@"\\?\"+root,StringComparison.OrdinalIgnoreCase);
        }
        void Handle(Stream output) {
            var input=new BufferedStream(output,8192);
            int budget=16384;
            string[] req=ReadLine(input,ref budget).Split(' ');
            if (req.Length!=3 || !req[2].StartsWith("HTTP/1.")) return;
            var h=new Dictionary<string,string>(StringComparer.OrdinalIgnoreCase);
            for (;;) {
                string line=ReadLine(input,ref budget);
                if (line.Length==0) break;
                int i=line.IndexOf(':');
                if (i<1) return;
                h.Add(line.Substring(0,i),line.Substring(i+1).Trim());
            }
            if (!h.ContainsKey("Host") || h["Host"]!=host || h.ContainsKey("Transfer-Encoding")) {
                Send(output,"400 Bad Request"); return;
            }
            const string allowed="Allow: OPTIONS, PROPFIND, GET, HEAD\r\nDAV: 1\r\n";
            if (req[0]=="OPTIONS") { Send(output,"200 OK",0,allowed); return; }
            if (!h.ContainsKey("Authorization") || !Same(h["Authorization"],auth)) {
                Send(output,"401 Unauthorized",0,"WWW-Authenticate: Basic realm=\"WebNet\", charset=\"UTF-8\"\r\n"); return;
            }
            if (req[0]!="PROPFIND" && req[0]!="HEAD" && req[0]!="GET") { Send(output,"405 Method Not Allowed",0,allowed); return; }
            int length=0;
            if (h.ContainsKey("Content-Length") && (!Int32.TryParse(h["Content-Length"],out length) || length<0 || length>65536)) {
                Send(output,"413 Payload Too Large"); return;
            }
            if (h.ContainsKey("Expect")) { var cont=Encoding.ASCII.GetBytes("HTTP/1.1 100 Continue\r\n\r\n"); output.Write(cont,0,cont.Length); }
            for(int i=0;i<length;i++) if(input.ReadByte()<0) return;
            FileSystemInfo entry;
            try { entry=Resolve(req[1]); } catch { entry=null; }
            if (entry==null) { Deny(output); return; }
            if (req[0]=="PROPFIND") {
                string depth;
                if (!h.TryGetValue("Depth",out depth)) depth="1";
                if (depth!="0" && depth!="1") { Send(output,"403 Forbidden"); return; }
                byte[] xml;
                try { xml=Listing(entry,req[1].TrimEnd('/'),depth=="1"); }
                catch(InvalidDataException) { Send(output,"507 Insufficient Storage"); return; }
                catch { Deny(output); return; }
                Send(output,"207 Multi-Status",xml.Length,"Content-Type: application/xml; charset=utf-8\r\n");
                output.Write(xml,0,xml.Length);
            } else {
                if (!(entry is FileInfo)) { Deny(output); return; }
                FileStream data;
                try { data=File.Open(entry.FullName,FileMode.Open,FileAccess.Read,FileShare.Read); }
                catch { Deny(output); return; }
                using(data) {
                    if (!Inside(data)) { Deny(output); return; }
                    Send(output,"200 OK",data.Length,"Content-Type: application/octet-stream\r\n");
                    if(req[0]=="GET") data.CopyTo(output);
                }
            }
        }
        byte[] Listing(FileSystemInfo item,string path,bool children) {
            using(var data=new MemoryStream()) {
                using(var xml=XmlWriter.Create(data,new XmlWriterSettings{ Encoding=new UTF8Encoding(false) })) {
                    xml.WriteStartElement("D","multistatus","DAV:");
                    Property(xml,item,path);
                    if (children && item is DirectoryInfo) {
                        int count=0;
                        foreach(var child in ((DirectoryInfo)item).EnumerateFileSystemInfos()) {
                            if (stopped || ++count>10000 || data.Length>8*1024*1024) throw new InvalidDataException();
                            if (Visible(child) && Dav.SafeName(child.Name)) Property(xml,child,path+"/"+Uri.EscapeDataString(child.Name));
                        }
                    }
                    xml.WriteEndElement();
                }
                return data.ToArray();
            }
        }
        static void Property(XmlWriter xml,FileSystemInfo item,string path) {
            const string ns="DAV:";
            xml.WriteStartElement("response",ns);
            xml.WriteElementString("href",ns,path+(item is DirectoryInfo?"/":""));
            xml.WriteStartElement("propstat",ns);
            xml.WriteStartElement("prop",ns);
            xml.WriteElementString("displayname",ns,item.Name);
            xml.WriteStartElement("resourcetype",ns);
            if(item is DirectoryInfo) xml.WriteElementString("collection",ns,"");
            xml.WriteEndElement();
            if(item is FileInfo) xml.WriteElementString("getcontentlength",ns,((FileInfo)item).Length.ToString(CultureInfo.InvariantCulture));
            xml.WriteElementString("getlastmodified",ns,item.LastWriteTimeUtc.ToString("R",CultureInfo.InvariantCulture));
            xml.WriteEndElement();
            xml.WriteElementString("status",ns,"HTTP/1.1 200 OK");
            xml.WriteEndElement();
            xml.WriteEndElement();
        }
    }
}
