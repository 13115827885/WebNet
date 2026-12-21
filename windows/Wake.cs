using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;

namespace WebNet {
    internal sealed class WakeInterface {
        internal string Id, Name, MAC, LAN;
        internal bool Wired;
        public override string ToString() {
            return Name+"    "+MAC+(Wired?"    · 有线":"    · Wi-Fi");
        }
        static string Cidr(UnicastIPAddressInformation item) {
            var address=item.Address;
            if(address.AddressFamily!=AddressFamily.InterNetwork || item.IPv4Mask==null)return null;
            var b=address.GetAddressBytes();
            if(!(b[0]==10 || (b[0]==172 && b[1]>=16 && b[1]<32) || (b[0]==192 && b[1]==168)))return null;
            int n=0;
            foreach(byte mask in item.IPv4Mask.GetAddressBytes())for(int bit=7;bit>=0;bit--)if((mask&(1<<bit))!=0)n++;
            return n<8 || n>30?null:address.ToString()+"/"+n;
        }
        internal static List<WakeInterface> All() {
            var list=new List<WakeInterface>();
            foreach(var adapter in NetworkInterface.GetAllNetworkInterfaces()) {
                var kind=adapter.NetworkInterfaceType;
                if(adapter.OperationalStatus!=OperationalStatus.Up ||
                    !(kind==NetworkInterfaceType.Ethernet || kind==NetworkInterfaceType.Wireless80211 || kind==NetworkInterfaceType.GigabitEthernet))continue;
                try {
                    var a=adapter.GetPhysicalAddress().GetAddressBytes();
                    if(a.Length!=6 || (a[0]&1)!=0 || a.All(n=>n==0))continue;
                    var properties=adapter.GetIPProperties();
                    var lan=properties.UnicastAddresses.Select(Cidr).FirstOrDefault(x=>x!=null);
                    if(lan==null || !properties.GatewayAddresses.Any(g=>g.Address.AddressFamily==AddressFamily.InterNetwork))continue;
                    list.Add(new WakeInterface{Id=adapter.Id,Name=adapter.Name,MAC=BitConverter.ToString(a).Replace('-',':'),
                        LAN=lan,Wired=kind!=NetworkInterfaceType.Wireless80211});
                }catch(NetworkInformationException){}
            }
            return list.OrderByDescending(i=>i.Wired).ToList();
        }
    }

    internal sealed partial class App {
        internal string TargetFile=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"WebNetData","wake-target.txt");
        ComboBox Cards {get{return Get<ComboBox>("WakeInterface");}}
        WakeInterface Adapter {get{return Cards.SelectedItem as WakeInterface;}}
        RelayInfo Relay {get{return status==null?null:status.Relay;}}
        bool powerBusy,loadedTarget;
        int addressEpoch;
        internal Func<List<WakeInterface>> ListCards=WakeInterface.All;
        internal Func<LoginStartup> LoginOption=LoginStartup.Current;

        void BindPower() {
            Click("RunAtLogin",ToggleLogin);
            Click("RelayBadge",()=>Page(4));
            Click("SaveWake",SaveWake);
            Click("CopyMac",()=>{
                if(Adapter!=null){Clipboard.SetText(Adapter.MAC);Say("已复制本机网卡 MAC，请填入负责唤醒的设备。");}
            });
            Click("WakeLocal",()=>Wake("wake-local"));
            Click("ReadWake",()=>Wake("wake-target"));
            Click("WakeVia",()=>Wake("wake-via"));
            Click("RelayToggle",()=>{if(Relay!=null){StopRelay();Say("本机已停止转发唤醒请求。");}else Wake("relay-start");});
            Cards.SelectionChanged+=(s,e)=>PowerControls();
            Box("WakeMac").TextChanged+=(s,e)=>PowerControls();
            NetworkChange.NetworkAddressChanged+=OnNetworkAddress;
        }

        void ClosePower(){
            NetworkChange.NetworkAddressChanged-=OnNetworkAddress;
            if(Relay!=null)StopRelay();
        }
        void OnNetworkAddress(object sender,EventArgs args) {
            window.Dispatcher.BeginInvoke(new Action(()=>{
                if(closed)return;
                addressEpoch++;
                if(Relay!=null){StopRelay();Say("本机网络已变化，已停止唤醒转发。",true);}
                if(page==4)LoadPower();
            }));
        }
        void LoadPower(){
            try {
                if(!loadedTarget){
                    loadedTarget=true;
                    if(File.Exists(TargetFile) && new FileInfo(TargetFile).Length<=64)Box("WakeMac").Text=File.ReadAllText(TargetFile).Trim();
                }
                var old=Adapter;
                var list=ListCards();
                Cards.ItemsSource=list;
                Cards.SelectedItem=list.FirstOrDefault(i=>old!=null && old.Id==i.Id && old.LAN==i.LAN)??list.FirstOrDefault();
                bool enabled=LoginOption().Enabled;
                Btn("RunAtLogin").Content=enabled?"关闭自启动":"开启自启动";
                Btn("RunAtLogin").IsEnabled=true;
            } catch(Exception ex) {Btn("RunAtLogin").IsEnabled=false;Error(ex);}
            PowerControls();
        }
        void ToggleLogin() {
            var setting=LoginOption();
            bool desired=!setting.Enabled;
            setting.Set(desired);
            Btn("RunAtLogin").Content=desired?"关闭自启动":"开启自启动";
            Say(desired?"已添加到 Windows 启动文件夹。登录后 WebNet 会最小化到任务栏。":"已移除 WebNet 的启动快捷方式。");
        }
        void SaveWake(){
            if(Box("WakeMac").Text.Trim().Length==0){
                if(File.Exists(TargetFile))File.Delete(TargetFile);
                Say("已清除本机保存的唤醒目标。");PowerControls();return;
            }
            string mac=CheckMac();
            Directory.CreateDirectory(Path.GetDirectoryName(TargetFile));
            File.WriteAllText(TargetFile,mac);
            Say("已在本机保存目标网卡。");PowerControls();
        }
        string CheckMac(){
            var mac=Mesh.Call(new{Op="wake-check",MAC=Box("WakeMac").Text.Trim()}).MAC;
            Box("WakeMac").Text=mac;return mac;
        }
        void PowerControls(){
            Btn("RelayBadge").Visibility=Relay==null?Visibility.Collapsed:Visibility.Visible;
            if(Relay!=null)Btn("RelayBadge").Content="唤醒转发已开启   ·   "+Relay.Count+" 次";
            if(page!=4)return;
            bool idle=!powerBusy, paired=here!=null && Peer!=null;
            bool filled=!String.IsNullOrWhiteSpace(Box("WakeMac").Text);
            var relay=Relay;
            var card=Adapter;
            Btn("WakeLocal").IsEnabled=idle && filled && card!=null;
            Btn("CopyMac").IsEnabled=card!=null;
            bool remembered=File.Exists(TargetFile);
            Btn("SaveWake").IsEnabled=idle && (filled || remembered);
            Btn("SaveWake").Content=!filled && remembered?"清除目标":"保存目标";
            Box("WakeMac").IsEnabled=idle && relay==null;
            Cards.IsEnabled=idle && relay==null;
            Btn("WakeVia").IsEnabled=idle && paired && filled && relay==null;
            Btn("ReadWake").IsEnabled=idle && paired && relay==null;
            Btn("RelayToggle").IsEnabled=idle && (relay!=null || (paired && filled && card!=null));
            Btn("RelayToggle").Content=relay!=null?"停止转发":"开启转发";
            Label("InterfaceHint").Text=card==null?"未找到可用的家庭网络。请连接有线网络或 Wi-Fi。":
                card.Wired?"要唤醒本机，请把这里的 MAC 填到另一台设备。":"多数电脑需要有线网卡才能被唤醒。";
            Label("RelayPeer").Text=paired?"选中设备   ·   "+Peer.Name:"请在左侧选择一台在线转发设备";
            Label("RelayTitle").Text=relay==null?"由本机转发":"●   正在转发   ·   已发送 "+relay.Count+" 次";
            Label("RelayTitle").Foreground=Color(relay==null?"#1A1A1A":"#0B7A40");
            Label("RelayDetail").Text=relay==null?"仅允许所选设备唤醒上述目标电脑，退出后自动关闭。":"仅允许 "+relay.Name+" 唤醒 "+relay.MAC+"。";
        }
        void StopRelay(){
            try {
                Mesh.Call(new{Op="relay-stop"});
                if(status!=null)status.Relay=null;
                PowerControls();
            }catch(Exception ex){if(!closed)Error(ex);}
        }
        async void Wake(string op){
            if(powerBusy || closed)return;
            try {
                bool setup=op=="relay-start",read=op=="wake-target",onLan=op=="wake-local";
                var p=onLan?null:RequirePeer();
                string mac=read?"":CheckMac(),local=here;
                var card=Adapter;
                int epoch=addressEpoch;
                if((setup || onLan) && card==null)throw new IOException("请选择本地网卡。");
                string lan=card==null?"":card.LAN;
                if(!read) {
                    string detail=setup?"仅允许 "+p.Name+" ("+p.Address+") 读取目标地址并唤醒 "+mac+"？\n\n通过 "+card.Name+" 发送。关闭转发、断开或退出后失效。":
                        (onLan?"通过本机网卡 "+card.Name:"通过 "+p.Name+" ("+p.Address+")")+" 向 "+mac+" 发送唤醒包？";
                    if(MessageBox.Show(window,detail,setup?"确认转发范围":"确认唤醒",MessageBoxButton.OKCancel,MessageBoxImage.Question,MessageBoxResult.Cancel)!=MessageBoxResult.OK)return;
                }
                if(closed || addressEpoch!=epoch || (!onLan && (here!=local || Peer==null || p.ID!=Peer.ID)))throw new IOException("网络或设备有变化，请重试。");
                powerBusy=true;PowerControls();
                Say(setup?"正在开启唤醒转发…":read?"正在核对转发目标…":"正在请求唤醒…");
                var answer=await Task.Run(()=>Mesh.Call(new {Op=op,Local=local,ID=p==null?"":p.ID,IP=p==null?"":p.Address,MAC=mac,LAN=lan}));
                if(closed || epoch!=addressEpoch || (!onLan && (here!=local || Peer==null || Peer.ID!=p.ID))){
                    if(setup)StopRelay();
                    if(!closed)Say("网络或设备已切换，请确认当前状态。");
                    return;
                }
                if(setup){status.Relay=answer.Relay;Say("已开启本次转发，仅接受 "+p.Name+" 的唤醒请求。");}
                else if(read){Box("WakeMac").Text=answer.MAC;Say("已读取转发目标，请核对后点击「通过对方唤醒」。");}
                else Say((onLan?"本机":"转发设备")+"已发出唤醒包。请在设备列表确认电脑是否上线。");
            }catch(Exception ex){if(!closed)Error(ex);}
            finally{powerBusy=false;if(!closed)PowerControls();}
        }
    }
}
