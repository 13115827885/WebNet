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
            window.WindowStartupLocation=WindowStartupLocation.Manual;
            window.ShowInTaskbar=false;window.ShowActivated=false;
            window.Left=-16000;window.Top=-16000;
            window.Show();
            var status=new Status{
                Self=new Device{ID="local", HostName="Studio PC",TailscaleIPs=new[]{"100.65.12.20"}},BackendState="Running",
                Peer=new Dictionary<string,Device>{{"mobile",new Device{HostName="Pixel 9",OS="android",DNSName="pixel-9.example.ts.net.",ID="mobile",TailscaleIPs=new[]{"100.65.12.21"},Online=true}},
                    {"pc",new Device{HostName="Studio Laptop",OS="windows",ID="pc",TailscaleIPs=new[]{"100.65.12.22"},Online=true}},
                    {"office",new Device{HostName="Office NAS",OS="linux",ID="nas",TailscaleIPs=new[]{"100.65.12.23"},Online=false}}}
            };
            app.Update(status);
            for(int i=0;i<5;i++) {
                app.Page(i%4);
                if(i==4) {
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
                using(var file=File.Create("build/screen-"+i+".png"))enc.Save(file);
            }
            var menu=app.Get<Canvas>("FlyoutLayer");
            var submenu=(StackPanel)((Border)menu.Children[1]).Child;
            ((Button)submenu.Children[0]).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            if(menu.IsVisible || !app.Get<Grid>("Page1").IsVisible)throw new Exception("Unexpected submenu action");
            app.Get<PasswordBox>("Secret").Password="fixture";
            app.Get<ListBox>("Peer").SelectedIndex=1;
            if(app.Get<PasswordBox>("Secret").Password!="")throw new Exception("Previous peer password retained");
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
            Console.WriteLine("PASS  WPF rendered all four views");
            return 0;
        } catch(Exception ex) {Console.WriteLine(ex.ToString());return 1;}
    }
}
