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
        public bool Online;
        public string Address { get { return (TailscaleIPs ?? new string[0]).FirstOrDefault(Net.IsTailIP); } }
        public string Name { get { return !string.IsNullOrWhiteSpace(HostName) ? HostName : Address; } }
        public string Platform { get { return String.IsNullOrEmpty(OS)?"设备":
            (OS.ToLowerInvariant()=="ios"?"iOS":Char.ToUpperInvariant(OS[0])+OS.Substring(1)); } }
        public string Symbol { get { return OS=="android" || OS=="iOS" || OS=="ios" ? "\uE8EA" : "\uE7F8"; } }
        public string Dot { get {return Online?"#17884B":"#ADB4BC";} }
        public override string ToString() { return Name + "    " + Address + (Online ? "" : "    · 离线"); }
    }
    internal sealed class Status {
        public string BackendState;
        public Device Self;
        public Dictionary<string,Device> Peer;
        public bool Connected { get { return BackendState == "Running" && Self != null && Self.Address != null; } }
        public List<Device> Devices {
            get {
                return (Peer ?? new Dictionary<string,Device>()).Values.Where(d => d.Address != null)
                    .OrderByDescending(d => d.Online).ThenBy(d => d.Name).ToList();
            }
        }
        public bool Has(string local, Device remote) {
            return Connected && Self.Address == local && remote != null && !String.IsNullOrEmpty(remote.ID)
                && Devices.Any(d => d.Address == remote.Address && d.ID == remote.ID);
        }
    }
    internal static class Net {
        public const string TSUrl = "https://tailscale.com/download/windows";
        public const string RDUrl = "https://github.com/rustdesk/rustdesk/releases/latest";
        public const string TwigUrl = "https://github.com/dev2ex/twig/releases/latest";
        static readonly string ProgramDir = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
        internal static readonly string Tailscale = Path.Combine(ProgramDir, @"Tailscale\tailscale.exe");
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
        public static string Target(string id) {
            string s = (id ?? "").Replace(" ","").Trim();
            if (!IsTailIP(s) && !Regex.IsMatch(s, @"\A[0-9]{6,16}\z"))
                throw new InvalidOperationException("请使用所选设备的 Tailscale 地址，或输入 6–16 位 RustDesk 数字 ID。");
            return s;
        }
        public static void Open(string url) {
            Process.Start(new ProcessStartInfo(url) { UseShellExecute=true });
        }
        public static void Desktop(string id) {
            var arg = String.IsNullOrEmpty(id) ? "" : "--connect " + Target(id);
            foreach (string dir in new[]{ProgramDir,Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86),
                     Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"Programs")}) {
                string exe=Path.Combine(dir,@"RustDesk\rustdesk.exe");
                if (File.Exists(exe)) {
                    Process.Start(new ProcessStartInfo(exe,arg){UseShellExecute=false,WorkingDirectory=Path.GetDirectoryName(exe)});
                    return;
                }
            }
            throw new FileNotFoundException("未找到已安装的 RustDesk。请安装官方 Windows 客户端。");
        }
        public static void OpenTailscale() {
            string ui=Path.Combine(ProgramDir,@"Tailscale\tailscale-ipn.exe");
            if (File.Exists(ui)) Process.Start(new ProcessStartInfo(ui){ UseShellExecute=false });
            else Open(TSUrl);
        }
        static async Task<string> Cli(string command, int limit) {
            if (!File.Exists(Tailscale)) throw new FileNotFoundException("请先安装 Tailscale。");
            using (var p=new Process()) {
                p.StartInfo = new ProcessStartInfo(Tailscale,command) {
                    CreateNoWindow=true, UseShellExecute=false, RedirectStandardOutput=true, RedirectStandardError=true,
                    StandardOutputEncoding=Encoding.UTF8, StandardErrorEncoding=Encoding.UTF8
                };
                p.Start();
                var output=p.StandardOutput.ReadToEndAsync();
                var errors=p.StandardError.ReadToEndAsync();
                if (!await Task.Run(()=>p.WaitForExit(limit)).ConfigureAwait(false)) {
                    try { p.Kill(); } catch {}
                    throw new TimeoutException("Tailscale 响应超时，请打开客户端检查登录或网络。");
                }
                await errors.ConfigureAwait(false);
                if (p.ExitCode!=0) throw new IOException("请在 Tailscale 客户端登录，检查服务与连接权限。");
                return await output.ConfigureAwait(false);
            }
        }
        public static async Task<Status> Read() {
            var json = await Cli("status --json",6000).ConfigureAwait(false);
            return new JavaScriptSerializer {MaxJsonLength=16*1024*1024}.Deserialize<Status>(json);
        }
        public static async Task Connect() { await Cli("up --timeout=15s",19000).ConfigureAwait(false); }
        public static async Task Verify(string local,Device peer) {
            if (!(await Read().ConfigureAwait(false)).Has(local,peer))
                throw new IOException("设备身份或组网状态已变更。请刷新后重新选择设备。");
        }
    }
}
