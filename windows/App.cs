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
[assembly: AssemblyVersion("1.0.0.0")]
[assembly: AssemblyFileVersion("1.0.0.0")]

namespace WebNet {
    internal sealed class App {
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
        readonly DispatcherTimer ticker=new DispatcherTimer{ Interval=TimeSpan.FromSeconds(8) };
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
            for(int i=0;i<4;i++) {
                Get<FrameworkElement>("Page"+i).Visibility=i==index?Visibility.Visible:Visibility.Collapsed;
                Btn("Nav"+i).Tag=i==index?"active":"";
            }
            Btn("Nav3").Background=Color(index==3?"#DFE7F1":"Transparent");
        }
        void Detail() {
            var p=Peer;
            Label("Title").Text=page==3?"使用指南":p==null?"选择设备":p.Name;
            Label("PeerIcon").Text=page==3?"\uE897":p==null?"\uE772":p.Symbol;
            Label("PeerState").Text=page==3?"WebNet   /   1.0.0":p==null?"在左侧选择设备，或使用 RustDesk 数字 ID。":p.Online?"●  在线":"●  离线";
            Label("PeerState").Foreground=Color(page!=3 && p!=null && p.Online?"#0B7A40":"#59626D");
            Label("PeerInfo").Text=page==3 || p==null?"":"     ·     "+p.Platform+"     ·     "+p.Address;
            Btn("CopyPeer").Visibility=page==3?Visibility.Collapsed:Visibility.Visible;
            Label("PeerIP").Text=p==null?"—":p.Address;
            Label("Dns").Text=p==null || String.IsNullOrEmpty(p.DNSName)?"—":p.DNSName.TrimEnd('.');
            Label("Dns").ToolTip=Label("Dns").Text;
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
            for(int i=0;i<4;i++) {int index=i; Click("Nav"+i,()=>Page(index));}
            Click("ToFiles",()=>Page(1)); Click("ToShare",()=>Page(2));
            Click("CopyLocal",()=>Copy(here)); Click("CopyPeer",()=>Copy(RequirePeer().Address));
            Click("GetTS",()=>Net.Open(Net.TSUrl)); Click("GetRD",()=>Net.Open(Net.RDUrl)); Click("GetTwig",()=>Net.Open(Net.TwigUrl));
            Click("ManageTS",Net.OpenTailscale); Click("OpenRD",()=>Remote(false)); Click("Remote",()=>Remote(true));
            Box("RemoteID").TextChanged+=(s,e)=>Label("RemoteHint").Visibility=Box("RemoteID").Text.Length>0?Visibility.Hidden:Visibility.Visible;
            Click("Connect",Connect); Click("Refresh",()=>Refresh(false));
            Click("Choose",Pick); Click("StartShare",BeginShare); Click("StopShare",()=>Stop("已停止共享，原访问码已失效。"));
            Click("Preset",Preset); Click("Login",Login);
            Secret.KeyDown+=(s,e)=>{if(e.Key==Key.Enter && pending==null && dav==null) Login();};
            Click("Up",()=>Navigate(current.Substring(0,current.TrimEnd('/').LastIndexOf('/')+1)));
            Click("Save",Save); Click("View",View);
            Click("Cancel",()=>{if(pending!=null)pending.Cancel();});
            Grid.MouseDoubleClick+=(s,e)=>{if(Selected!=null && pending==null && ItemsControl.ContainerFromElement(Grid,e.OriginalSource as DependencyObject) is DataGridRow)View();};
            Grid.PreviewKeyDown+=(s,e)=>{if(e.Key==Key.Enter){e.Handled=true;View();}};
            Grid.SelectionChanged+=(s,e)=>Controls();
            Box("Find").TextChanged+=(s,e)=>Filter();
            Box("Search").TextChanged+=(s,e)=>Search();
            Peers.SelectionChanged+=(s,e)=>{if(!changing){Reset();Box("RemoteID").Clear();if(page==3)Page(0);Detail();Controls();}};
            ticker.Tick+=(s,e)=>Refresh(true);
            window.Closed+=(s,e)=>{ closed=true;ticker.Stop();if(pending!=null)pending.Cancel();if(share!=null)share.Dispose();};
            new Flyout(window,Get<Canvas>("FlyoutLayer"),Btn("More"),(group,row)=>{
                if(group==0) {
                    Page(0);
                    if(row==0){Box("RemoteID").Clear();Remote(true);}
                    if(row==1){Box("RemoteID").Focus();Box("RemoteID").SelectAll();}
                    if(row==2)Remote(false);
                } else if(group==1 && row!=2) Page(row+1);
                else if(group==2 && row==2) Page(3);
                else try {if(group==1)Copy(RequirePeer().Address);else if(row==0)Net.OpenTailscale();else Net.Open(Net.TwigUrl);}
                catch(Exception ex){Error(ex);}
            });
            Page(0); Reset(); Controls();
        }
        void Controls() {
            bool free=pending==null, target=Peer!=null && here!=null;
            bool browsing=dav!=null, sharing=share!=null;
            Peers.IsEnabled=Box("Search").IsEnabled=free && !sharing && here!=null;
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
            if(here==null || Peer==null)throw new InvalidOperationException("请先连接 Tailscale 并选择目标设备。");
            return Peer;
        }
        internal void Update(Status fresh) {
            var old=Peer;
            var ip=fresh!=null && fresh.Connected ? fresh.Self.Address : null;
            var list=ip==null?new List<Device>():fresh.Devices;
            var next=list.FirstOrDefault(p=>old!=null && old.ID==p.ID && old.Address==p.Address);
            if (here!=ip || (old!=null && next==null)) {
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
            Label("Network").Text=here==null?"○   Tailscale 未连接":"●   Tailscale 已连接";
            Label("Network").Foreground=Color(here==null?"#925100":"#0B7A40");
            Label("Address").Text=here??"—";
            Label("Local").Text=here==null?Environment.MachineName:fresh.Self.Name;
            Btn("Connect").Content=here==null?(File.Exists(Net.Tailscale)?"连接网络":"安装 Tailscale"):"打开 Tailscale";
            Controls();
        }
        async void Refresh(bool quiet) {
            if(refreshing || closed) return;
            refreshing=true;
            Btn("Refresh").IsEnabled=false;
            try {
                var fresh=await Net.Read();
                if (closed) return;
                if (!quiet || here==null || share!=null || dav!=null || pending==null) {
                    bool changed=here!=null && !fresh.Connected;
                    if(!quiet || changed || !fresh.Connected || fresh.Self.Address!=here || Peer==null ||
                       !fresh.Has(here,Peer) || !fresh.Devices.Select(d=>d.ToString()).SequenceEqual(status.Devices.Select(d=>d.ToString())))
                        Update(fresh);
                    if(!quiet) Say(here==null?"请打开 Tailscale 完成登录，再刷新设备。":Peer==null?"请选择同一网络中的另一台设备。":"已刷新设备列表。");
                }
            } catch(Exception ex) {
                if(!closed) { bool lost=share!=null || here!=null; Update(null); if(!quiet || lost)Error(ex); }
            } finally {refreshing=false;Btn("Refresh").IsEnabled=true;}
        }
        async void Connect() {
            Btn("Connect").IsEnabled=false;
            try {
                if (here!=null || !File.Exists(Net.Tailscale) || status==null || status.BackendState!="Stopped") {
                    Net.OpenTailscale(); Say("请在官方客户端中完成登录或管理网络连接。"); return;
                }
                Say("正在请求 Tailscale 连接…");
                await Net.Connect(); Refresh(false);
            } catch(Exception ex){Error(ex);}
            finally {Btn("Connect").IsEnabled=true;}
        }
        async void Remote(bool connect) {
            try {
                string id="";
                if(connect) {
                    id=Box("RemoteID").Text.Replace(" ","").Trim();
                    if(id.Length==0) {
                        var device=RequirePeer();
                        await Net.Verify(here,device);
                        if(closed || Peer==null || Peer.ID!=device.ID)return;
                        id=device.Address;
                    } else if(!System.Text.RegularExpressions.Regex.IsMatch(id,@"\A[0-9]{6,16}\z"))
                        throw new ArgumentException("此处请填数字 ID。使用所选设备的地址时请留空。");
                }
                Net.Desktop(id);
                Say(connect?"已向 RustDesk 发送连接请求，请在官方客户端完成授权。":"已启动 RustDesk。");
            } catch(FileNotFoundException ex) {
                if (MessageBox.Show(window,ex.Message+"\n是否打开官网下载页？","RustDesk",MessageBoxButton.YesNo)==MessageBoxResult.Yes) {
                    try { Net.Open(Net.RDUrl); } catch(Exception err){Error(err);}
                }
            } catch(Exception ex){Error(ex);}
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
                share=new Share(dir,local,p.Address,8787,code);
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
            Label("ShareAddress").Text="开启后，在另一台设备的 WebNet 或 Twig 中填写这里的连接信息。";
            Controls();Say(msg);
        }
        void Preset() {
            bool twig=Box("Port").Text!="8080";
            Box("User").Text=twig?"photo":"webnet"; Box("Port").Text=twig?"8080":"8787";
            Btn("Preset").Content=twig?"填入 WebNet 配置":"填入 Twig 配置";
            Secret.Clear();Secret.Focus();
        }
        void Reset() {
            current="/"; items=null;dav=null;Secret.Clear();Box("Find").Clear();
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
                return OpenFolder(new Dav(here,RequirePeer().Address,port,Box("User").Text.Trim(),Secret.Password),"/",ct);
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
        [STAThread]
        static void Main() {
            var application=new Application();
            var app=new App();
            app.window.Loaded+=(s,e)=>{app.Refresh(false);app.ticker.Start();};
            application.Run(app.window);
        }
    }
}
