using System;
using System.IO;
using System.Collections.Generic;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using WebNet;

class Render {
    [STAThread]
    static int Main() {
        try {
            var wpf=new Application();
            var app=new App();
            var window=app.window;
            var sandbox=Directory.CreateDirectory(Path.GetFullPath("build/login-test-"+Guid.NewGuid().ToString("N"))).FullName;
            app.LoginOption=()=>new LoginStartup(sandbox,typeof(Render).Assembly.Location);
            app.ListCards=()=>new List<WakeInterface>{ new WakeInterface {Id="ethernet",Name="以太网",MAC="02:12:34:56:78:90",Wired=true,LAN="192.168.1.12/24"} };
            app.TargetFile=Path.Combine(sandbox,"target.txt");
            if(LoginStartup.IsLogin(new[]{"--startup","other"}) || LoginStartup.IsLogin(new string[0]))throw new Exception("Invalid launch flag");
            app.ApplyLaunchMode(false);
            if(window.WindowState!=WindowState.Normal || !window.ShowActivated)throw new Exception("Manual launch must open normally");
            app.ApplyLaunchMode(LoginStartup.IsLogin(new[]{"--startup"}));
            if(window.WindowState!=WindowState.Minimized || !window.ShowInTaskbar || window.ShowActivated)
                throw new Exception("Startup must minimize to the taskbar without taking focus");
            window.WindowStartupLocation=WindowStartupLocation.Manual;
            window.ShowInTaskbar=false;
            window.Left=-16000;window.Top=-16000;
            window.Show();
            window.Dispatcher.Invoke(DispatcherPriority.ApplicationIdle,new Action(()=>{}));
            if(window.WindowState!=WindowState.Minimized || window.IsActive)throw new Exception("Startup window changed state at first show");
            window.WindowState=WindowState.Normal;
            var status=new Status{
                Self=new Device{ID="local", HostName="Studio PC",TailscaleIPs=new[]{"100.65.12.20"}},BackendState="Running",
                Peer=new Dictionary<string,Device>{{"mobile",new Device{HostName="Pixel 9",OS="android",DNSName="pixel-9.example.ts.net.",ID="mobile",TailscaleIPs=new[]{"100.65.12.21"},Online=true}},
                    {"pc",new Device{HostName="Studio Laptop",OS="windows",ID="pc",TailscaleIPs=new[]{"100.65.12.22"},Online=true}},
                    {"office",new Device{HostName="Office NAS",OS="linux",ID="nas",TailscaleIPs=new[]{"100.65.12.23"},Online=false}}}
            };
            app.Update(status);
            if(app.Get<Button>("Remote").Content.ToString()!="连接手机" ||
                !app.Get<TextBlock>("RemoteInfo").Text.Contains("提前授权") ||
                !app.Get<TextBlock>("FileHint").Text.Contains("留空"))throw new Exception("Phone control or file instructions unavailable");
            app.Get<Button>("Preset").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            if(app.Get<TextBlock>("FileHint").Text.Contains("留空") || !app.Get<TextBlock>("FileHint").Text.Contains("Twig"))
                throw new Exception("Twig needs credentials");
            app.Get<Button>("Preset").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            var mobile=status.Peer["mobile"];
            app.Get<TextBlock>("Latency").Text="48 ms";mobile.Online=false;
            app.Update(status);
            if(app.Get<TextBlock>("Latency").Text!="" || !app.Get<TextBlock>("RemoteInfo").Text.Contains("离线"))
                throw new Exception("Stale phone online indicator");
            mobile.Online=true;
            app.Update(status);
            Console.WriteLine("PASS  Android background control, offline hints and device-only file access hints");
            for(int i=0;i<6;i++) {
                app.Page(i==5?0:i);
                if(i==4) {
                    var start=app.Get<Button>("RunAtLogin");
                    if(app.LoginOption().Enabled || !start.IsEnabled)throw new Exception("Autostart must be opt-in");
                    start.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                    if(!app.LoginOption().Enabled)throw new Exception("Could not add test shortcut");
                    app.LoginOption().Set(true);
                    if(Directory.GetFiles(sandbox,"*.lnk").Length!=1)throw new Exception("Duplicate shortcut");
                    start.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                    if(app.LoginOption().Enabled || File.Exists(Path.Combine(sandbox,LoginStartup.LinkName)))throw new Exception("Shortcut not removed");
                    var foreign=new LoginStartup(sandbox,Path.Combine(Environment.SystemDirectory,"notepad.exe"));
                    foreign.Set(true);
                    bool rejected=false;
                    try{app.LoginOption().Set(false);}catch(IOException){rejected=true;}
                    if(!rejected || !foreign.Enabled)throw new Exception("Unrelated shortcut was overwritten");
                    foreign.Set(false);
                    app.Get<TextBox>("WakeMac").Text="02:34:56:78:90:AB";
                    if(!app.Get<Button>("WakeLocal").IsEnabled || !app.Get<Button>("RelayToggle").IsEnabled)throw new Exception("Wake controls unavailable");
                    if(app.Get<Button>("Host").Content.ToString()!="开启接入" || app.Get<Button>("RelayToggle").Content.ToString()!="开启转发")
                        throw new Exception("Startup should not start remote control or wake relay");
                    app.Get<TextBlock>("Notice").Text="可直接唤醒局域网中的设备，或让在线设备代为转发。";
                    Console.WriteLine("PASS  minimized startup and opt-in shortcut in temporary folder, disabled services");
                }
                if(i==5) {
                    app.Get<TextBlock>("Notice").Text="已连接。请选择另一台安装了 WebNet 的设备。";
                    app.Get<Button>("More").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                    var fly=app.Get<Canvas>("FlyoutLayer");
                    if(!fly.IsVisible)throw new Exception("Options menu didn't open");
                    var rows=(StackPanel)((Border)fly.Children[0]).Child;
                    ((Button)rows.Children[1]).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                    if(!fly.Children[1].IsVisible)throw new Exception("Submenu didn't open");
                }
                window.UpdateLayout();
                window.Dispatcher.Invoke(DispatcherPriority.ApplicationIdle,new Action(()=>{}));
                var content=(FrameworkElement)window.Content;
                var bmp=new RenderTargetBitmap((int)content.ActualWidth,(int)content.ActualHeight,96,96,PixelFormats.Pbgra32);
                bmp.Render(content);
                var enc=new PngBitmapEncoder();
                enc.Frames.Add(BitmapFrame.Create(bmp));
                using(var file=File.Create(i==4?"build/screen-power.png":"build/screen-"+(i==5?4:i)+".png"))enc.Save(file);
            }
            var menu=app.Get<Canvas>("FlyoutLayer");
            var submenu=(StackPanel)((Border)menu.Children[1]).Child;
            ((Button)submenu.Children[0]).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            if(menu.IsVisible || !app.Get<Grid>("Page1").IsVisible)throw new Exception("Unexpected submenu action");
            app.Get<PasswordBox>("Secret").Password="fixture";
            app.Get<ListBox>("Peer").SelectedIndex=1;
            if(app.Get<PasswordBox>("Secret").Password!="")throw new Exception("Previous peer password retained");
            if(app.Get<Button>("Remote").Content.ToString()!="请求控制" || app.Get<TextBlock>("FileHint").Text.Contains("留空"))
                throw new Exception("Previous phone controls retained on switching to a PC");
            app.Get<TextBox>("Search").Text="pixel";
            if(app.Get<ListBox>("Peer").Items.Count!=1)throw new Exception("Search filter failed");
            Console.WriteLine("PASS  search, device switch reset, submenu rendering and command");
            var notice=app.Get<TextBlock>("Notice");
            notice.Text="已连接。请选择另一台安装了 WebNet 的设备。";
            app.Update(new Status { BackendState="NeedsLogin" });
            if(!notice.Text.Contains("登录") || notice.Text.Contains("已连接") ||
                app.Get<Button>("StartShare").IsEnabled || app.Get<Button>("Remote").IsEnabled ||
                app.Get<ListBox>("Peer").Items.Count!=0)throw new Exception("Stale session after authentication lost");
            app.Update(new Status { BackendState="NeedsMachineAuth" });
            if(!notice.Text.Contains("管理员批准"))throw new Exception("Machine approval notice missing");
            app.Update(status);
            if(!notice.Text.Contains("已连接"))throw new Exception("Reconnect notice missing");
            notice.Text="已保存到测试目录。";
            app.Update(status);
            if(notice.Text!="已保存到测试目录。")throw new Exception("Polling lost action results");
            Console.WriteLine("PASS  login loss, administrator approval, reconnect and periodic refresh");
            window.Close();
            Directory.Delete(sandbox);
            Console.WriteLine("PASS  WPF rendered all five views");
            return 0;
        } catch(Exception ex) {Console.WriteLine(ex.ToString());return 1;}
    }
}
