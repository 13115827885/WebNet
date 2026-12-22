using System;
using System.Linq;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;
using Microsoft.Win32;

namespace WebNet {
    internal sealed partial class App {
        MeshListener host;
        MeshStream incoming;
        RemoteViewer viewer;
        Window prompt,indicator;
        CancellationTokenSource session;
        bool calling,locked;
        int callVersion;
        void RemoteControls() {
            bool ready=here!=null, enabled=host!=null;
            var p=Peer;
            Btn("Host").IsEnabled=ready && !calling && viewer==null && !locked;
            bool phone=p!=null && p.Android;
            Btn("Remote").IsEnabled=ready && p!=null && !calling && viewer==null && incoming==null && !locked;
            Btn("Remote").Content=calling?"正在连接…":phone?"连接手机":"请求控制";
            Btn("Host").Content=incoming!=null?"停止控制":enabled?"关闭接入":"开启接入";
            Btn("Revoke").Visibility=p!=null && p.Trusted?Visibility.Visible:Visibility.Collapsed;
            Label("TargetTitle").Text=p==null?"控制另一台设备":"控制 "+p.Name;
            Label("TargetTitle").TextTrimming=TextTrimming.CharacterEllipsis;
            Label("RemoteInfo").Text=phone?
                (!p.Online?"手机离线。请检查 WebNet 后台运行权限和手机网络。":
                "手机开启接入后会收到通知。提前授权一次后可直接连接。"):
                "对方开启接入后，可查看画面、点击和拖动。";
            Label("HostTitle").Text=incoming!=null?"接入设备  ·  "+incoming.Peer.Name:enabled?"●   接入已开启":"允许控制本机";
            Label("HostTitle").Foreground=Color(enabled?"#0B7A40":"#1A1A1A");
            Label("HostTitle").TextTrimming=TextTrimming.CharacterEllipsis;
            Label("HostInfo").Text=p!=null && p.Trusted?"已信任所选设备，开启接入后免确认。":
                enabled?"等待请求，每次询问。只对已信任的设备免确认。":"默认每次询问，首次允许时可选择信任该设备。";
        }
        void CloseRemote() {
            callVersion++;
            if(viewer!=null)viewer.Close();
            StopHost();
        }
        void StopHost() {
            var old=host;
            host=null;
            if(session!=null)session.Cancel();
            if(prompt!=null){var dialog=prompt;prompt=null;dialog.Close();}
            if(indicator!=null){var bar=indicator;indicator=null;bar.Close();}
            if(incoming!=null){incoming.Dispose();incoming=null;}
            if(old!=null)old.Dispose();
            RemoteControls();
        }
        void OnSessionSwitch(object sender,SessionSwitchEventArgs args) {
            bool isLocked=args.Reason==SessionSwitchReason.SessionLock || args.Reason==SessionSwitchReason.ConsoleDisconnect || args.Reason==SessionSwitchReason.RemoteDisconnect;
            bool unlocked=args.Reason==SessionSwitchReason.SessionUnlock || args.Reason==SessionSwitchReason.ConsoleConnect || args.Reason==SessionSwitchReason.RemoteConnect;
            window.Dispatcher.BeginInvoke(new Action(()=>{
                if(isLocked){locked=true;CloseRemote();}
                if(unlocked){locked=false;RemoteControls();}
            }));
        }
        void Revoke(bool all) {
            try {
                if(!all && !RequirePeer().Trusted){Say("此设备尚未获得免确认权限。");return;}
                string id=all?"":Peer.ID;
                if(all && MessageBox.Show(window,"撤销这台电脑记住的所有免确认授权？","撤销全部信任",
                    MessageBoxButton.OKCancel,MessageBoxImage.Question,MessageBoxResult.Cancel)!=MessageBoxResult.OK)return;
                StopHost();
                Mesh.Call(new{Op="revoke",ID=id});
                if(status!=null)foreach(var p in status.Devices)if(all || p.ID==id)p.Trusted=false;
                RemoteControls();Say("信任已撤销，已关闭接入。下次请求需要重新确认。");
            } catch(Exception ex){Error(ex);}
        }
        async void Remote() {
            if(viewer!=null || calling || incoming!=null || locked)return;
            calling=true;
            int version=++callVersion;
            bool phone=false;
            RemoteControls();
            try {
                var device=RequirePeer();string local=here;phone=device.Android;
                Say(phone?"正在连接手机。有提前授权时直接进入，否则请在手机通知中同意。":"正在向 "+device.Name+" 请求远程控制…");
                using(var io=await Task.Run(()=>Mesh.Dial(local,device,RemoteWire.Port))) {
                    if(closed || version!=callVersion || here!=local || Peer==null || Peer.ID!=device.ID)return;
                    viewer=new RemoteViewer(window,io);
                    await viewer.Show();
                }
                Say("远控已结束。");
            } catch(Exception ex){
                if(closed)return;
                if(phone && viewer==null && ex is IOException)
                    Say("无法连接手机。请在手机选中本机，点「开启接入」并允许通知。若通知已关闭，在「系统后台设置」检查通知和后台活动。",true);
                else Error(ex);
            } finally {calling=false;viewer=null;RemoteControls();}
        }
        void ToggleHost() {
            if(host!=null){StopHost();Say("接入已关闭。");return;}
            if(here==null || viewer!=null || calling || locked)return;
            host=new MeshListener(here,null,RemoteWire.Port);
            RemoteControls();
            Say("本次运行允许接收远控请求。关闭接入或退出 WebNet 即可停止。");
            Listen(host);
        }
        async void Listen(MeshListener source) {
            while(!closed && host==source) {
                MeshStream io;
                try {io=await Task.Run(()=>source.Accept());}
                catch(Exception ex) {if(host==source){StopHost();Error(ex);}return;}
                if(source!=host || closed || viewer!=null || calling || incoming!=null || locked){io.Dispose();continue;}
                incoming=io;RemoteControls();
                Serve(source,io);
            }
        }
        async void Serve(MeshListener source,MeshStream io) {
            CancellationTokenSource lifetime=null;
            try {
                byte[] request=await Task.Run(()=>RemoteWire.Take(io,4));
                if(!request.SequenceEqual(RemoteWire.Hello) || host!=source || closed || calling || locked)return;
                int answer=io.Peer.Trusted?1:Confirm(io.Peer);
                if(host!=source || closed || locked)return;
                if(answer==0){io.WriteByte(RemoteWire.Decline);Say("已拒绝远程请求。");return;}
                lifetime=new CancellationTokenSource();session=lifetime;
                ShowIndicator(io.Peer);
                await Task.Run(()=>{
                    io.WriteByte(RemoteWire.Mouse);
                    if(RemoteWire.ReadCommand(io)[0]!=RemoteWire.Alive)throw new InvalidDataException();
                });
                if(host!=source || closed || lifetime.IsCancellationRequested)return;
                if(answer==2) {
                    io.Grant();
                    var item=status.Devices.FirstOrDefault(d=>d.ID==io.Peer.ID);
                    if(item!=null)item.Trusted=true;
                }
                Say(io.Peer.Name+" 正在控制主屏幕。点击「停止控制」立即断开。");
                RemoteControls();
                await Task.Run(()=>DesktopHost.Run(io,lifetime));
            } catch(Exception ex) {
                if(!closed && source==host && lifetime==null)Error(ex);
            } finally {
                io.Dispose();
                if(incoming==io) {
                    incoming=null;session=null;
                    if(indicator!=null){var bar=indicator;indicator=null;bar.Close();}
                    if(lifetime!=null)Say("远控已结束。");
                }
                if(session==lifetime)session=null;
                if(lifetime!=null)lifetime.Dispose();
                RemoteControls();
            }
        }
        Button DialogButton(string label,bool primary,Action action) {
            var b=new Button{Content=label,Padding=new Thickness(13,8,13,8),Margin=new Thickness(0,0,9,0),
                Style=(Style)window.FindResource(primary?(object)typeof(Button):"soft")};
            b.Click+=(s,e)=>action();return b;
        }
        int Confirm(Device peer) {
            int choice=0,seconds=35;
            var panel=new StackPanel{Margin=new Thickness(22)};
            var dialog=new Window{Title="WebNet · 远程请求",Content=panel,Width=502,SizeToContent=SizeToContent.Height,
                WindowStartupLocation=WindowStartupLocation.CenterScreen,ResizeMode=ResizeMode.NoResize,Topmost=true,
                Background=Color("#F7F9FC"),FontSize=14,ShowInTaskbar=true};
            prompt=dialog;
            panel.Children.Add(new TextBlock{Text="允许此设备控制你的主屏幕？",FontSize=20,FontWeight=FontWeights.SemiBold});
            panel.Children.Add(new TextBlock{Text=peer.Name+"   ·   "+peer.Address,Margin=new Thickness(0,14,0,7),TextWrapping=TextWrapping.Wrap,FontWeight=FontWeights.SemiBold});
            panel.Children.Add(new TextBlock{Text="对方将看到屏幕内容并能操作鼠标。选「信任并允许」后，开启接入时将不再询问此设备。可在设备概览撤销。",TextWrapping=TextWrapping.Wrap,LineHeight=23});
            var timerLabel=new TextBlock{Text="35 秒后自动拒绝",Margin=new Thickness(0,10,0,18),Foreground=Color("#606974")};
            panel.Children.Add(timerLabel);
            var actions=new StackPanel{Orientation=Orientation.Horizontal};
            var reject=DialogButton("拒绝",false,()=>dialog.Close());reject.IsCancel=true;
            actions.Children.Add(DialogButton("仅允许本次",true,()=>{choice=1;dialog.Close();}));
            actions.Children.Add(DialogButton("信任并允许",false,()=>{choice=2;dialog.Close();}));
            actions.Children.Add(reject);panel.Children.Add(actions);
            var timer=new DispatcherTimer{Interval=TimeSpan.FromSeconds(1)};
            timer.Tick+=(s,e)=>{if(--seconds==0)dialog.Close();else timerLabel.Text=seconds+" 秒后自动拒绝";};
            dialog.Loaded+=(s,e)=>reject.Focus();
            try {timer.Start();dialog.ShowDialog();}
            finally {timer.Stop();prompt=null;}
            return choice;
        }
        void ShowIndicator(Device peer) {
            var panel=new DockPanel{Margin=new Thickness(14,7,5,7)};
            var bar=new Window{Title="WebNet · 正在被控制",Content=panel,Width=410,Height=53,Topmost=true,
                WindowStyle=WindowStyle.None,ResizeMode=ResizeMode.NoResize,ShowInTaskbar=true,
                Background=Color("#17354E"),Left=Math.Max(0,(SystemParameters.PrimaryScreenWidth-410)/2),Top=4};
            indicator=bar;
            var stop=DialogButton("停止控制",false,StopHost);
            DockPanel.SetDock(stop,Dock.Right);panel.Children.Add(stop);
            var text=new TextBlock{Text="●  "+peer.Name+" 正在控制",Foreground=Brushes.White,VerticalAlignment=VerticalAlignment.Center,
                FontWeight=FontWeights.SemiBold,TextTrimming=TextTrimming.CharacterEllipsis,FontSize=14};
            panel.Children.Add(text);
            text.MouseLeftButtonDown+=(s,e)=>bar.DragMove();
            bar.Closed+=(s,e)=>{if(indicator==bar){indicator=null;StopHost();}};
            bar.Show();
        }
    }
}
