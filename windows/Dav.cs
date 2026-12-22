using System;
using System.IO;
using System.Text;
using System.Net;
using System.Linq;
using System.Xml;
using System.Xml.Linq;
using System.Threading;
using System.Collections.Generic;
using System.Text.RegularExpressions;

namespace WebNet {
    internal sealed class Entry {
        public string Name { get; set; }
        public string Href { get; set; }
        public bool Folder { get; set; }
        public long Size { get; set; }
        public string Date { get; set; }
        public string Kind { get { return Folder ? "\uE8B7" : "\uE8A5"; } }
        public string Length { get { return Folder || Size<0 ? "—" : FormatSize(Size); } }
        public static string FormatSize(long n) {
            double size=n;
            string[] units={"B","KB","MB","GB","TB"};
            int i=0;
            while(size>=1024 && i<4) { size/=1024; i++; }
            return size.ToString("0.#")+" "+units[i];
        }
    }
    internal sealed class Dav {
        readonly string origin,auth;
        readonly IPAddress source;
        readonly Device peer;
        readonly int port;
        public Dav(string local,string address,int port,string user,string password,Device peer=null) {
            this.peer=peer;this.port=port;
            if(peer==null && (!IPAddress.IsLoopback(IPAddress.Parse(local)) || !IPAddress.IsLoopback(IPAddress.Parse(address))))
                throw new IOException("请从 WebNet 设备列表中选择文件来源。");
            if (port<1 || port>65535) throw new ArgumentException("端口应在 1 到 65535 之间。");
            bool byDevice=peer!=null && port==8787 && user=="webnet" && String.IsNullOrEmpty(password);
            if (String.IsNullOrWhiteSpace(user) || user.Contains(":") || (!byDevice && String.IsNullOrEmpty(password)))
                throw new ArgumentException("请填写有效账号和访问密码。");
            origin="http://"+IPAddress.Parse(address)+":"+port;
            source=IPAddress.Parse(local);
            auth=byDevice?"WebNet-Device":"Basic "+Convert.ToBase64String(Encoding.UTF8.GetBytes(user+":"+password));
        }
        internal static bool SafeName(string name) {
            return name.Length>0 && name.Length<=255 && !name.EndsWith(".") && !name.EndsWith(" ")
                && name.IndexOfAny(Path.GetInvalidFileNameChars())<0 && !name.Any(Char.IsControl)
                && !Regex.IsMatch(name,@"^(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]) *(\.|$)",RegexOptions.IgnoreCase);
        }
        // Credentials never follow an href, system proxy or redirect to a different host.
        void Fetch(string path,bool list,Stream sink,CancellationToken cancel,Action<long,long> progress,long max) {
            if (!path.StartsWith("/") || path.StartsWith("//") || path.Contains("\\") || path.Contains("?") || path.Contains("#"))
                throw new IOException("不支持的文件路径。");
            if(peer!=null) {
                cancel.ThrowIfCancellationRequested();
                Status res;
                try{res=Mesh.Call(new{Op="dav",ID=peer.ID,IP=peer.Address,Local=source.ToString(),Port=port,Path=path,Auth=auth,List=list});}
                catch(IOException ex){
                    if(!peer.Android || port!=8787 || !ex.Message.StartsWith("连接失败",StringComparison.Ordinal))throw;
                    throw new IOException("未连接手机共享。请在手机「共享」选中本机和文件夹，开启只读共享，并确认通知仍在。",ex);
                }
                using(var input=new MeshStream(res))
                using(cancel.Register(input.Dispose)) {
                    if(res.Code==401)throw new IOException(auth=="WebNet-Device"?"此共享需要访问码，请填写对方「共享」页的本次访问码。":"账号或密码错误，请核对共享端的访问码。");
                    if(res.Code==403)throw new IOException(peer.Android?"手机未开放此目录或读取权限已失效，请重新选择文件夹并确认共享。":"对方未向此设备开放文件。");
                    if(res.Code==404)throw new IOException("文件不存在，或共享范围已更改。");
                    if(res.Code==507)throw new IOException("目录过大，请改选较小的目录。");
                    if(res.Code!=(list?207:200))throw new IOException("对方返回 HTTP "+res.Code+"。");
                    Receive(input,res.Length,sink,max,cancel,progress);
                }
                return;
            }
            var r=(HttpWebRequest)WebRequest.Create(origin+path);
            r.Method=list?"PROPFIND":"GET";
            r.Proxy=null; r.AllowAutoRedirect=false; r.KeepAlive=false;
            r.ServicePoint.BindIPEndPointDelegate=(sp,end,retry)=> {
                if (retry!=0) throw new IOException("无法绑定本机 Tailscale 地址。");
                return new IPEndPoint(source,0);
            };
            r.Timeout=15000; r.ReadWriteTimeout=30000;
            r.Headers[HttpRequestHeader.Authorization]=auth;
            if (list) { r.ContentLength=0; r.Headers.Add("Depth","1"); }
            using(cancel.Register(r.Abort)) {
                try {
                    using(var response=(HttpWebResponse)r.GetResponse()) {
                        if((int)response.StatusCode!=(list?207:200)) throw new IOException("对方没有返回有效的 WebDAV 响应，已停止请求。");
                        using(var input=response.GetResponseStream()) Receive(input,response.ContentLength,sink,max,cancel,progress);
                    }
                } catch(WebException e) {
                    cancel.ThrowIfCancellationRequested();
                    using(var err=e.Response as HttpWebResponse) {
                        if (err!=null) {
                            if ((int)err.StatusCode==401) throw new IOException("账号或密码错误，请核对共享端的访问密码。");
                            if ((int)err.StatusCode==403) throw new IOException("没有读取权限，请检查允许访问的设备。");
                            if ((int)err.StatusCode==404) throw new IOException("文件不存在，或共享范围已更改。");
                            if ((int)err.StatusCode==507) throw new IOException("此目录文件过多，建议改选更小的目录。");
                            throw new IOException("对端返回 HTTP "+(int)err.StatusCode+"。");
                        }
                        throw new IOException("无法连接。请检查两端的 Tailscale、共享开关、端口及防火墙。");
                    }
                }
            }
        }
        static void Receive(Stream input,long total,Stream sink,long max,CancellationToken cancel,Action<long,long> progress) {
            if(total>max) throw new IOException("内容太大，请改选较小的目录或直接保存文件。");
            var buffer=new byte[65536]; int n; long received=0;
            var clock=System.Diagnostics.Stopwatch.StartNew();
            while((n=input.Read(buffer,0,buffer.Length))>0) {
                cancel.ThrowIfCancellationRequested();
                received+=n;
                if(received>max) throw new IOException("内容超过限制。");
                sink.Write(buffer,0,n);
                if (progress!=null && clock.ElapsedMilliseconds>120) { progress(received,total); clock.Restart(); }
            }
            if (total>=0 && received!=total) throw new IOException("文件传输中断，请重试。");
        }
        public List<Entry> List(string path,CancellationToken cancel) {
            using(var data=new MemoryStream()) {
                Fetch(path,true,data,cancel,null,8*1024*1024);
                data.Position=0;
                using(var reader=XmlReader.Create(data,new XmlReaderSettings{DtdProcessing=DtdProcessing.Prohibit,XmlResolver=null,MaxCharactersInDocument=8388608})) {
                    XNamespace ns="DAV:";
                    var root=XElement.Load(reader);
                    if(root.Name!=ns+"multistatus") throw new IOException("无法识别 WebDAV 目录。");
                    var entries=new List<Entry>();
                    string prefix=Uri.UnescapeDataString(path);
                    foreach(var x in root.Elements(ns+"response")) {
                        var href=(string)x.Element(ns+"href");
                        if(href==null || !href.StartsWith("/") || href.Contains("?") || href.Contains("#")) continue;
                        int slash=href.TrimEnd('/').LastIndexOf('/');
                        if (slash<0 || !String.Equals(Uri.UnescapeDataString(href.Substring(0,slash+1)),prefix,StringComparison.Ordinal)) continue;
                        string name=Uri.UnescapeDataString(href.TrimEnd('/').Substring(slash+1));
                        if (!SafeName(name)) continue;
                        var props=x.Elements(ns+"propstat").Where(p=>((string)p.Element(ns+"status")??"").Contains(" 200 ")).Elements(ns+"prop").ToList();
                        if(props.Count==0) continue;
                        bool folder=props.Descendants(ns+"collection").Any();
                        DateTimeOffset date; long size;
                        entries.Add(new Entry{Name=name,Href=path+Uri.EscapeDataString(name)+(folder?"/":""),Folder=folder,
                            Size=long.TryParse((string)props.Elements(ns+"getcontentlength").FirstOrDefault(),out size)?size:-1,
                            Date=DateTimeOffset.TryParse((string)props.Elements(ns+"getlastmodified").FirstOrDefault(),out date)?date.LocalDateTime.ToString("yyyy-MM-dd HH:mm"):"—"});
                    }
                    return entries.OrderByDescending(e=>e.Folder).ThenBy(e=>e.Name,StringComparer.CurrentCultureIgnoreCase).ToList();
                }
            }
        }
        public byte[] Preview(Entry item,CancellationToken cancel) {
            using(var data=new MemoryStream()) { Fetch(item.Href,false,data,cancel,null,16777216); return data.ToArray(); }
        }
        public void Download(Entry item,string target,CancellationToken cancel,Action<long,long> progress) {
            string tmp=Path.Combine(Path.GetDirectoryName(target),".webnet-"+Guid.NewGuid().ToString("N")+".part");
            try {
                using(var output=new FileStream(tmp,FileMode.CreateNew,FileAccess.Write,FileShare.None))
                    Fetch(item.Href,false,output,cancel,progress,long.MaxValue);
                cancel.ThrowIfCancellationRequested();
                File.Move(tmp,target);
            } finally { if(File.Exists(tmp)) File.Delete(tmp); }
        }
    }
}
