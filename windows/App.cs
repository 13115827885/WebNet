using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using System.Collections.Generic;
using System.Reflection;
using System.Linq;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using Forms=System.Windows.Forms;

[assembly: AssemblyTitle("WebNet")]
[assembly: AssemblyDescription("WebNet 设备互联")]
[assembly: AssemblyVersion("2.2.1.0")]
[assembly: AssemblyFileVersion("2.2.1.0")]

namespace WebNet {
    internal sealed partial class App {
        internal Window window;
        internal T Get<T>(string name) where T:class { return (T)window.FindName(name); }
        TextBlock Label(string name) { return Get<TextBlock>(name); }
        TextBox Box(string name) { return Get<TextBox>(name); }
        Button Btn(string name) { return Get<Button>(name); }
        PasswordBox Secret { get {return Get<PasswordBox>("Secret");} }
        ListBox Peers { get {return Get<ListBox>("Peer");} }
        Device Peer { get {return Peers.SelectedItem as Device;} }
        DataGrid Grid { get {return Get<DataGrid>("Files");} }
        Entry Selected { get {return Grid.SelectedItem as Entry;} }
        Status status;
        Share share;
        string folder,here;
        Dav dav;
        List<Entry> items;
        string current="/";
        CancellationTokenSource pending;
        bool refreshing,changing,closed;
        readonly DispatcherTimer ticker=new DispatcherTimer{ Interval=TimeSpan.FromSeconds(4) };
        static Brush Color(string hex){return (Brush)new BrushConverter().ConvertFromString(hex);}
        void Say(string message,bool error=false) {
            Label("Notice").Text=message;
            Label("Notice").Foreground=Color(error?"#A33243":"#436369");
        }
        void Error(Exception ex) {
            if (ex is OperationCanceledException) Say("已取消操作。");
            else Say(ex.Message,true);
        }
        void Click(string name,Action action) {
            Btn(name).Click+=(s,e)=>{try {action();} catch(Exception ex){Error(ex);} };
        }
        int page;
        internal void Page(int index) {
            page=index; Detail();
            for(int i=0;i<5;i++) {
                Get<FrameworkElement>("Page"+i).Visibility=i==index?Visibility.Visible:Visibility.Collapsed;
                Btn("Nav"+i).Tag=i==index?"active":"";
            }
            Btn("Nav3").Background=Color(index==3?"#DFE7F1":"Transparent");
            if(index==4)LoadPower();
        }
        void Detail() {
            var p=Peer;
            Label("Title").Text=page==3?"使用指南":p==null?(here==null?"欢迎使用 WebNet":"选择设备"):p.Name;
            Label("PeerIcon").Text=page==3?"\uE897":p==null?"\uE772":p.Symbol;
            Label("PeerState").Text=page==3?"WebNet   /   2.2.1":p==null?(here==null?"一个应用，连接设备、远程控制和访问文件。":"选择左侧设备即可开始。"):p.Online?"●  在线":"●  离线";
            Label("PeerState").Foreground=Color(page!=3 && p!=null && p.Online?"#0B7A40":"#59626D");
            Label("PeerInfo").Text=page==3 || p==null?"":"     ·     "+p.Platform+"     ·     "+p.Address+(String.IsNullOrEmpty(p.Route)?"":"     ·     "+p.Route);
            Btn("CopyPeer").Visibility=page>=3?Visibility.Collapsed:Visibility.Visible;
            if(page==4) {
                Label("Title").Text="启动与唤醒";Label("PeerIcon").Text="\uE7E8";
                Label("PeerState").Text="管理本机启动方式和网络唤醒";Label("PeerInfo").Text="";
                Label("PeerState").Foreground=Color("#59626D");
            }
            Label("PeerIP").Text=p==null?"—":p.Address;
            Label("Dns").Text=p==null || String.IsNullOrEmpty(p.DNSName)?"—":p.DNSName.TrimEnd('.');
            Label("Dns").ToolTip=Label("Dns").Text;
            bool ready=p!=null && here!=null;
            Get<FrameworkElement>("Identity").Visibility=ready?Visibility.Visible:Visibility.Collapsed;
            Get<FrameworkElement>("Intro").Visibility=ready?Visibility.Collapsed:Visibility.Visible;
            Label("IntroTitle").Text=here==null?"连接你的设备":"等待另一台设备加入";
            Label("IntroText").Text=here==null?"首次使用将打开 Tailscale 官方登录页。无需安装其他应用。":"在另一台设备上打开 WebNet，使用同一账号登录。";
            Btn("Join").Content=here==null?"登录并连接":"刷新设备";
            if(!ready || !p.Online)Label("Latency").Text="";
            FileHelp();
            RemoteControls();
        }
        void Search() {
            string q=Box("Search").Text.Trim();
            Label("SearchHint").Visibility=q.Length==0?Visibility.Visible:Visibility.Collapsed;
            if(Peers.ItemsSource!=null) {
                Peers.Items.Filter=o=> {
                    var p=(Device)o;
                    return (p.Name+" "+p.Address+" "+p.DNSName).IndexOf(q,StringComparison.OrdinalIgnoreCase)>=0;
                };
                Label("Devices").Text="我的设备   "+Peers.Items.Count;
            }
        }
        void Copy(string value) {
            if (String.IsNullOrEmpty(value)) return;
            Clipboard.SetText(value); Say("地址已复制。");
        }
        internal App() {
            using(var stream=Assembly.GetExecutingAssembly().GetManifestResourceStream("Main.xaml"))
                window=(Window)XamlReader.Load(stream);
            for(int i=0;i<5;i++) {int index=i; Click("Nav"+i,()=>Page(index));}
            BindPower();
            Click("ToFiles",()=>Page(1)); Click("ToShare",()=>Page(2));
            Click("CopyLocal",()=>Copy(here)); Click("CopyPeer",()=>Copy(RequirePeer().Address));
            Click("Probe",Probe);Click("Manage",Connect);Click("Join",()=>{if(here==null)Connect();else Refresh(false);});
            Click("Logout",()=>Disconnect(true));Click("RevokeAll",()=>Revoke(true));
            Click("Remote",Remote);Click("Host",ToggleHost);Click("Revoke",()=>Revoke(false));
            Click("Connect",Connect); Click("Refresh",()=>Refresh(false));
            Click("Choose",Pick); Click("StartShare",BeginShare); Click("StopShare",()=>Stop("已停止共享，原访问码已失效。"));
            Click("Preset",Preset); Click("Login",Login);
            Box("Port").TextChanged+=(s,e)=>FileHelp();Box("User").TextChanged+=(s,e)=>FileHelp();
            Secret.KeyDown+=(s,e)=>{if(e.Key==Key.Enter && pending==null && dav==null) Login();};
            Click("Up",()=>Navigate(current.Substring(0,current.TrimEnd('/').LastIndexOf('/')+1)));
            Click("Save",Save); Click("View",View);
            Click("Cancel",()=>{if(pending!=null)pending.Cancel();});
            Grid.MouseDoubleClick+=(s,e)=>{if(Selected!=null && pending==null && ItemsControl.ContainerFromElement(Grid,e.OriginalSource as DependencyObject) is DataGridRow)View();};
            Grid.PreviewKeyDown+=(s,e)=>{if(e.Key==Key.Enter){e.Handled=true;View();}};
            Grid.SelectionChanged+=(s,e)=>Controls();
            Box("Find").TextChanged+=(s,e)=>Filter();
            Box("Search").TextChanged+=(s,e)=>Search();
            Peers.SelectionChanged+=(s,e)=>{if(!changing){Reset();if(page==3)Page(0);Detail();Controls();}};
            ticker.Tick+=(s,e)=>Refresh(true);
            window.Closed+=(s,e)=>{ closed=true;ticker.Stop();ClosePower();if(pending!=null)pending.Cancel();if(share!=null)share.Dispose();CloseRemote();};
            new Flyout(window,Get<Canvas>("FlyoutLayer"),Btn("More"),(group,row)=>{
                if(group==0) {
                    Page(0);
                    if(row==0)Remote();
                    if(row==1)Btn("Host").Focus();
                    if(row==2)Revoke(false);
                } else if(group==1 && row!=2) Page(row+1);
                else if(group==2 && row==2) Page(3);
                else try {if(group==1)Copy(RequirePeer().Address);else if(row==0)Connect();else Refresh(false);}
                catch(Exception ex){Error(ex);}
            });
            Page(0); Reset(); Controls();
        }
        void Controls() {
            bool free=pending==null, target=Peer!=null && here!=null;
            bool browsing=dav!=null, sharing=share!=null;
            Peers.IsEnabled=Box("Search").IsEnabled=free && !sharing && here!=null;
            RemoteControls();
            PowerControls();
            Btn("CopyLocal").IsEnabled=here!=null; Btn("CopyPeer").IsEnabled=target;
            Btn("StartShare").IsEnabled=free && target && folder!=null && !sharing;
            Btn("StopShare").IsEnabled=sharing; Btn("Choose").IsEnabled=!sharing;
            Btn("Login").Content=browsing?"断开":"连接";
            Btn("Login").IsEnabled=free && target;
            Btn("Up").IsEnabled=free && browsing && current!="/";
            Btn("View").IsEnabled=free && Selected!=null;
            Btn("Save").IsEnabled=free && Selected!=null && !Selected.Folder;
            Btn("Preset").IsEnabled=Box("Port").IsEnabled=Box("User").IsEnabled=Secret.IsEnabled=free && !browsing;
            Btn("Cancel").Visibility=free?Visibility.Collapsed:Visibility.Visible;
        }
        Device RequirePeer() {
            if(here==null || Peer==null)throw new InvalidOperationException("请先连接网络并选择目标设备。");
            return Peer;
        }
        void NetworkNotice(string state,bool lost=false) {
            if(here!=null)Say("已连接。请选择另一台安装了 WebNet 的设备。");
            else if(state=="NeedsLogin")Say(lost?"网络登录已失效，请点「打开登录页」重新登录。":"请在浏览器完成登录，或点「打开登录页」重试。",lost);
            else if(state=="NeedsMachineAuth")Say("正在等待网络管理员批准此设备。");
            else if(state=="Starting")Say("正在连接内置网络…");
            else Say(lost?"网络已断开，请重新连接。":"选择「登录并连接」，使用同一账号加入网络。",lost);
        }
        internal void Update(Status fresh) {
            var old=Peer;
            string previous=status==null?"Stopped":status.BackendState;
            bool wasConnected=here!=null;
            var ip=fresh!=null && fresh.Connected ? fresh.Self.Address : null;
            var list=ip==null?new List<Device>():fresh.Devices;
            var next=list.FirstOrDefault(p=>old!=null && old.ID==p.ID && old.Address==p.Address);
            bool localChanged=here!=ip || (ip!=null && status!=null && status.Self!=null && status.Self.ID!=fresh.Self.ID);
            if (localChanged)CloseRemote();
            if(Relay!=null && (localChanged || fresh==null || fresh.Peer==null || !fresh.Peer.ContainsKey(Relay.ID))){
                StopRelay();
                if(fresh!=null)fresh.Relay=null;
            }
            if (localChanged || (old!=null && next==null)) {
                if (pending!=null) pending.Cancel();
                Reset();
                if (share!=null) Stop("设备身份或组网状态发生变化，已停止共享。");
            }
            status=fresh; here=ip;
            changing=true;
            Peers.ItemsSource=list;
            Search();
            Peers.SelectedItem=next ?? (old==null && Peers.Items.Count>0 && Box("Search").Text.Length==0?Peers.Items[0]:null);
            changing=false;
            Detail();
            string state=status==null?"Stopped":status.BackendState;
            Label("Network").Text=here!=null?"●   已连接":state=="NeedsLogin"?"○   等待网页登录":state=="NeedsMachineAuth"?"○   等待管理员批准":state=="Starting"?"○   正在连接":"○   未连接";
            Label("Network").Foreground=Color(here==null?"#925100":"#0B7A40");
            Label("Address").Text=here??"—";
            Label("Local").Text=here==null?Environment.MachineName:fresh.Self.Name;
            Btn("Connect").Content=here==null?(state=="NeedsLogin"?"打开登录页":"登录并连接"):"断开网络";
            Btn("Logout").IsEnabled=here!=null;
            if(previous!=state || wasConnected!=(here!=null))NetworkNotice(state,wasConnected && here==null);
            Controls();
        }
        async void Refresh(bool quiet) {
            if(refreshing || closed || networkBusy) return;
            refreshing=true;
            Btn("Refresh").IsEnabled=false;
            try {
                var fresh=await Net.Read();
                if (closed || networkBusy) return;
                if(fresh.Connected)Net.Remember();
                bool relayChanged=(fresh.Relay==null)!=(Relay==null) || (fresh.Relay!=null && Relay!=null &&
                    (fresh.Relay.Count!=Relay.Count || fresh.Relay.ID!=Relay.ID || fresh.Relay.MAC!=Relay.MAC));
                if(!quiet || !fresh.Connected || fresh.Self.Address!=here || status.Self.ID!=fresh.Self.ID || relayChanged ||
                   (Peer!=null && !fresh.Has(here,Peer)) ||
                   !fresh.Devices.Select(d=>d.ToString()+d.ID+d.Trusted+d.Route).SequenceEqual(status.Devices.Select(d=>d.ToString()+d.ID+d.Trusted+d.Route)))
                    Update(fresh);
                if(!quiet && here==null)NetworkNotice(fresh.BackendState);
                else if(!quiet)Say(Peer==null?"请选择同一网络中的另一台设备。":"已刷新设备列表。");
            } catch(Exception ex) {
                if(!closed) { bool lost=share!=null || here!=null; Update(null); if(!quiet || lost)Error(ex); }
            } finally {refreshing=false;Btn("Refresh").IsEnabled=true;}
        }
        async void Probe() {
            if(!Btn("Probe").IsEnabled)return;
            try {
                var target=RequirePeer();string local=here;
                Btn("Probe").IsEnabled=false;Label("Latency").Text="测试中…";
                var res=await Task.Run(()=>Mesh.Call(new{Op="probe",Local=local,IP=target.Address,ID=target.ID}));
                if(!closed && here==local && Peer!=null && Peer.ID==target.ID) {
                    Label("Latency").Text=res.Probe;
                    Say("已收到 "+target.Name+" 的响应。");
                }
            } catch(Exception ex){Label("Latency").Text="";Error(ex);}
            finally {Btn("Probe").IsEnabled=true;}
        }
        bool networkBusy;
        void NetworkBusy(bool busy) {
            networkBusy=busy;
            Btn("Connect").IsEnabled=Btn("Manage").IsEnabled=Btn("Join").IsEnabled=!busy;
        }
        async void Initialize() {
            Update(null);
            if(Net.Remembered) {
                NetworkBusy(true);
                try {Say("正在恢复网络连接…");await Net.Start();}
                catch(Exception ex){Error(ex);ticker.Start();return;}
                finally {NetworkBusy(false);}
            }
            Refresh(false);ticker.Start();
        }
        async void Connect() {
            if(networkBusy)return;
            if(here!=null){Disconnect(false);return;}
            NetworkBusy(true);
            try {
                Say("正在连接内置网络…");
                await Net.Connect();
                if(closed)return;
                var fresh=await Net.Read();
                Update(fresh);
                if(fresh.Connected){Net.Remember();Say("网络已连接。");}
                else NetworkNotice(fresh.BackendState);
            } catch(Exception ex){Error(ex);}
            finally {NetworkBusy(false);}
        }
        async void Disconnect(bool logout) {
            if(networkBusy || here==null)return;
            if(MessageBox.Show(window,logout?"退出账号并清除本机的免确认列表？共享、远控和唤醒转发将停止。":"断开后，将停止本机的共享、远控和唤醒转发。",
                logout?"退出账号":"断开网络",MessageBoxButton.OKCancel,MessageBoxImage.Question,MessageBoxResult.Cancel)!=MessageBoxResult.OK)return;
            NetworkBusy(true);
            try {
                Update(null);await Net.Stop(logout);
                Say(logout?"已退出账号并清除信任。":"已断开。下次连接可继续使用当前账号。");
            } catch(Exception ex){Error(ex);}
            finally {NetworkBusy(false);}
        }
        void Pick() {
            using(var dialog=new Forms.FolderBrowserDialog{Description="选择一个要只读共享的本地子目录",ShowNewFolderButton=false}) {
                if(dialog.ShowDialog()!=Forms.DialogResult.OK)return;
                folder=dialog.SelectedPath;Box("Folder").Text=folder;Controls();
            }
        }
        async void BeginShare() {
            if(share!=null || pending!=null)return;
            try {
                var p=RequirePeer(); string dir=folder,local=here;
                if(MessageBox.Show(window,"允许 "+p.Name+" ("+p.Address+") 读取以下目录及子目录？\n\n"+dir+"\n\n仅本次开启，停止后访问码立即失效。","确认只读共享",MessageBoxButton.OKCancel,MessageBoxImage.Question)!=MessageBoxResult.OK)return;
                await Net.Verify(local,p);
                if(closed || share!=null || here!=local || Peer==null || Peer.ID!=p.ID || dir!=folder)return;
                string code=Net.Code();
                share=new Share(dir,local,p.Address,8787,code,p);
                Label("ShareBadge").Text="●   正在只读共享";Label("ShareBadge").Foreground=Color("#0B7A40");
                Label("Incoming").Text="正在共享给 "+p.Name;
                Label("ShareAddress").Text="地址  "+here+"      端口  8787      账号  webnet      访问码如下";
                Label("ShareCode").Text=code;
                Say("仅允许 "+p.Address+" 访问。结束时请停止共享。");Controls();
            } catch(Exception ex){Error(ex);}
        }
        void Stop(string msg) {
            if(share!=null)share.Dispose();share=null;
            Label("ShareBadge").Text="●   未开启共享";Label("ShareBadge").Foreground=Color("#5A6069");
            Label("Incoming").Text="共享已关闭";Label("ShareCode").Text="";
            Label("ShareAddress").Text="开启后，在另一台设备的 WebNet 中填写这里的连接信息。";
            Controls();Say(msg);
        }
        void FileHelp() {
            bool webnet=Box("Port").Text=="8787" && Box("User").Text.Trim()=="webnet";
            var p=Peer;
            Label("FileHint").Text=!webnet?"使用 Twig 时请核对对方设置的端口、账号和密码。":
                p!=null && p.Android?"先在手机「共享」选择这台电脑和文件夹。勾选「仅凭设备连接」后访问码可留空，否则请填本次访问码。":
                "先在对方开启只读共享，再填写本次访问码。WebNet 默认账号 webnet，端口 8787。";
        }
        void Preset() {
            bool twig=Box("Port").Text!="8080";
            Box("User").Text=twig?"photo":"webnet"; Box("Port").Text=twig?"8080":"8787";
            Btn("Preset").Content=twig?"填入 WebNet 配置":"填入 Twig 配置";
            Secret.Clear();Secret.Focus();
        }
        void Reset() {
            Label("Latency").Text="";current="/"; items=null;dav=null;Secret.Clear();Box("Find").Clear();
            Label("PathLabel").Text="未连接";Filter();Controls();
        }
        void Filter() {
            string q=Box("Find").Text.Trim();
            var shown=items==null?null:items.Where(i=>i.Name.IndexOf(q,StringComparison.CurrentCultureIgnoreCase)>=0).ToList();
            Grid.ItemsSource=shown;
            Label("FileCount").Text=shown==null?"双击进入目录或预览图片":shown.Count+" 项   ·   双击打开";
        }
        async Task Work(Func<CancellationToken,Task> action) {
            if (pending!=null) return;
            pending=new CancellationTokenSource(); Controls();
            try {
                Say("正在核对设备身份…");
                await Net.Verify(here,RequirePeer()); pending.Token.ThrowIfCancellationRequested();
                Say("正在读取，请稍候…"); await action(pending.Token);
            } catch(Exception ex) {if(pending.IsCancellationRequested)Say("已取消操作。");else Error(ex);}
            finally {pending.Dispose(); pending=null;Controls();}
        }
        async Task OpenFolder(Dav client,string path,CancellationToken token) {
            var entries=await Task.Run(()=>client.List(path,token));
            token.ThrowIfCancellationRequested();
            dav=client; current=path; items=entries; Secret.Clear(); Box("Find").Clear(); Filter();
            Label("PathLabel").Text=Uri.UnescapeDataString(path);Label("PathLabel").ToolTip=Label("PathLabel").Text;
            Say("已连接，可只读浏览或保存。");
        }
        async void Navigate(string path) {
            if (dav!=null && path.Length>0) await Work(ct=>OpenFolder(dav,path,ct));
        }
        async void Login() {
            if (dav!=null) {Reset();Say("已断开。对方的共享仍由对方控制。");return;}
            await Work(ct=>{
                int port;
                if(!Int32.TryParse(Box("Port").Text,out port))throw new ArgumentException("请输入数字端口。");
                return OpenFolder(new Dav(here,RequirePeer().Address,port,Box("User").Text.Trim(),Secret.Password,RequirePeer()),"/",ct);
            });
        }
        async void View() {
            var file=Selected; if (file==null || pending!=null)return;
            if(file.Folder){Navigate(file.Href);return;}
            if (!new[]{".png",".jpg",".jpeg",".bmp",".gif"}.Contains(Path.GetExtension(file.Name).ToLowerInvariant()) || file.Size>16777216) {
                Say("可预览 16 MB 以内的 JPG、PNG、GIF 和 BMP 图片。其他文件请先保存到电脑。");return;
            }
            await Work(async ct=>{
                var client=dav;
                var bytes=await Task.Run(()=>client.Preview(file,ct));ct.ThrowIfCancellationRequested();
                var photo=new BitmapImage();
                using(var input=new MemoryStream(bytes)) {
                    photo.BeginInit();photo.CacheOption=BitmapCacheOption.OnLoad;
                    photo.DecodePixelWidth=1500;photo.StreamSource=input;photo.EndInit();photo.Freeze();
                }
                var viewer=new Window{Owner=window,Title=file.Name,Width=840,Height=600,WindowStartupLocation=WindowStartupLocation.CenterOwner,
                    Background=Color("#102B32"),Content=new Image{Source=photo,Stretch=Stretch.Uniform}};
                viewer.KeyDown+=(s,e)=>{if(e.Key==Key.Escape)viewer.Close();};
                Say("图片已载入。");viewer.ShowDialog();
            });
        }
        async void Save() {
            var file=Selected; if (file==null || file.Folder || pending!=null)return;
            try {
                var picker=new Microsoft.Win32.SaveFileDialog{FileName=file.Name,Title="保存到新文件（不会覆盖同名文件）",OverwritePrompt=false,AddExtension=false};
                if(picker.ShowDialog(window)!=true)return;
                string target=picker.FileName;
                if(File.Exists(target))throw new IOException("该文件已存在，请换一个文件名。");
                await Work(async ct=>{
                    var client=dav;
                    await Task.Run(()=>client.Download(file,target,ct,(n,total)=>window.Dispatcher.BeginInvoke(new Action(()=>{
                        if(!ct.IsCancellationRequested)Say("正在下载  "+Entry.FormatSize(n)+(total>0?" / "+Entry.FormatSize(total):""));
                    }))));
                    Say("已保存到 "+target);
                });
            } catch(Exception ex) {Error(ex);}
        }
        internal void ApplyLaunchMode(bool startup) {
            if(!startup)return;
            window.ShowActivated=false;
            window.WindowState=WindowState.Minimized;
        }
        [STAThread]
        static void Main(string[] args) {
            bool first;
            bool startup=LoginStartup.IsLogin(args);
            string id=@"Local\WebNet-Desktop-v2-"+System.Security.Principal.WindowsIdentity.GetCurrent().User.Value;
            using(var single=new Mutex(true,id,out first))
            using(var show=new EventWaitHandle(false,EventResetMode.AutoReset,id+"-show")) {
            if(!first){if(!startup)show.Set();return;}
            var application=new Application();
            var app=new App();
            app.ApplyLaunchMode(startup);
            var reopen=ThreadPool.RegisterWaitForSingleObject(show,(arg,timeout)=>{
                app.window.Dispatcher.BeginInvoke(new Action(()=>{
                    if(app.closed)return;
                    if(app.window.WindowState==WindowState.Minimized)app.window.WindowState=WindowState.Normal;
                    app.window.Activate();
                }));
            },null,Timeout.Infinite,false);
            app.window.Loaded+=(s,e)=>{app.Initialize();};
            Microsoft.Win32.SystemEvents.SessionSwitch+=app.OnSessionSwitch;
            application.Run(app.window);
            reopen.Unregister(null);
            Microsoft.Win32.SystemEvents.SessionSwitch-=app.OnSessionSwitch;
            try{Mesh.Call(new{Op="stop"});}catch{}
            }
        }
    }
}
