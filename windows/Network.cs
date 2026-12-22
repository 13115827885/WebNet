using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Text;
using System.Web.Script.Serialization;
using System.Security.Cryptography;
using System.Text.RegularExpressions;
using System.Threading.Tasks;

namespace WebNet {
    internal sealed class Device {
        public string ID, HostName, DNSName, OS;
        public string[] TailscaleIPs;
        public bool Online,Trusted;
        public string Route;
        public string Address { get { return (TailscaleIPs ?? new string[0]).FirstOrDefault(Net.IsTailIP); } }
        public string Name { get { return !string.IsNullOrWhiteSpace(HostName) ? HostName : Address; } }
        public bool Android { get { return String.Equals(OS,"android",StringComparison.OrdinalIgnoreCase); } }
        public bool WebNetName { get { return Name!=null && Name.StartsWith("webnet-",StringComparison.OrdinalIgnoreCase); } }
        public string Platform { get { return String.IsNullOrEmpty(OS)?"设备":
            (OS.ToLowerInvariant()=="ios"?"iOS":Char.ToUpperInvariant(OS[0])+OS.Substring(1)); } }
        public string Symbol { get { return Android || OS=="iOS" || OS=="ios" ? "\uE8EA" : "\uE7F8"; } }
        public string Dot { get {return Online?"#17884B":"#ADB4BC";} }
        public override string ToString() { return Name + "    " + Address + (Online ? "" : "    · 离线"); }
    }
    internal sealed class RelayInfo {
        public string ID,Name,MAC;
        public int Count;
    }
    internal sealed class Status {
        public string BackendState,Error,AuthURL,Probe;
        public string MAC;
        public RelayInfo Relay;
        public int Handle,Code;
        public long Length;
        public Device Remote;
        public Device Self;
        public Dictionary<string,Device> Peer;
        public bool Connected { get { return BackendState == "Running" && Self != null && Self.Address != null; } }
        public List<Device> Devices {
            get {
                return (Peer ?? new Dictionary<string,Device>()).Values.Where(d => d.Address != null)
                    .OrderByDescending(d => d.WebNetName).ThenByDescending(d=>d.Online).ThenBy(d => d.Name).ToList();
            }
        }
        public bool Has(string local, Device remote) {
            return Connected && Self.Address == local && remote != null && !String.IsNullOrEmpty(remote.ID)
                && Devices.Any(d => d.Address == remote.Address && d.ID == remote.ID);
        }
    }
    internal static class Net {
        static readonly string Home=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"WebNetData","network");
        static readonly string Marker=Path.Combine(Home,"connected");
        public static bool Remembered {get{return File.Exists(Marker);}}
        public static bool IsTailIP(string ip) {
            IPAddress address;
            if (!IPAddress.TryParse(ip,out address) || ip != address.ToString()) return false;
            var b = address.GetAddressBytes();
            return b.Length == 4 && b[0] == 100 && b[1] >= 64 && b[1] < 128 && ip != "100.100.100.100";
        }
        public static string Code() {
            const string letters = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
            byte[] data = new byte[12];
            using (var rand = RandomNumberGenerator.Create()) rand.GetBytes(data);
            return new string(data.Select(b => letters[b & 31]).ToArray());
        }
        static string NodeName() {
            string name=Regex.Replace(Environment.MachineName.ToLowerInvariant(),"[^a-z0-9-]","-").Trim('-');
            return "webnet-"+(name.Length==0?"windows":name);
        }
        public static Task<Status> Read() {
            return Task.Run(()=>Mesh.Call(new {Op="status"}));
        }
        public static Task Start(bool interactive=false) {
            return Task.Run(()=>{Mesh.Call(new {Op="start",Dir=Home,Name=NodeName(),Interactive=interactive});});
        }
        public static void Remember() {
            if(!Remembered && Directory.Exists(Home)) File.WriteAllText(Marker,"1");
        }
        public static async Task Connect() {
            await Start(true).ConfigureAwait(false);
            for(int i=0;i<60;i++) {
                var status=await Task.Run(()=>Mesh.Call(new {Op="login"})).ConfigureAwait(false);
                if(status.Connected || status.BackendState=="NeedsMachineAuth") return;
                if(!String.IsNullOrEmpty(status.AuthURL)) {
                    var uri=new Uri(status.AuthURL);
                    if(uri.Scheme!="https" || uri.Host!="login.tailscale.com" || !uri.AbsolutePath.StartsWith("/a/"))
                        throw new IOException("登录地址无效。");
                    Process.Start(new ProcessStartInfo(uri.AbsoluteUri){UseShellExecute=true});
                    return;
                }
                await Task.Delay(400).ConfigureAwait(false);
            }
            throw new TimeoutException("暂时无法获取登录链接，请检查网络后重试。");
        }
        public static Task Stop(bool logout) {
            return Task.Run(()=>{
                if(File.Exists(Marker)) File.Delete(Marker);
                Mesh.Call(new {Op=logout?"logout":"stop"});
            });
        }
        public static async Task Verify(string local,Device peer) {
            if (!(await Read().ConfigureAwait(false)).Has(local,peer))
                throw new IOException("设备身份或组网状态已变更。请刷新后重新选择设备。");
        }
    }
}
