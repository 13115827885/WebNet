using System;
using System.Collections.Concurrent;
using System.Diagnostics;
using System.IO;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace WebNet {
    internal sealed class RemoteViewer {
        readonly MeshStream stream;
        readonly Window viewer;
        readonly Image canvas=new Image{Stretch=Stretch.Uniform,Focusable=true};
        readonly BlockingCollection<byte[]> commands=new BlockingCollection<byte[]>(16);
        readonly Stopwatch clock=new Stopwatch();
        readonly TextBlock status;
        readonly Button home,back;
        volatile bool done;
        int mode,x,y;
        bool pressing;
        public RemoteViewer(Window owner,MeshStream io) {
            stream=io;
            var panel=new DockPanel();
            bool phone=io.Peer.Android;
            var area=SystemParameters.WorkArea;
            viewer=new Window{Owner=owner,Title="WebNet  ·  "+io.Peer.Name,
                Width=Math.Min(phone?560:930,area.Width),Height=Math.Min(phone?960:700,area.Height),
                MinWidth=Math.Min(420,area.Width),MinHeight=Math.Min(340,area.Height),
                WindowStartupLocation=phone?WindowStartupLocation.CenterScreen:WindowStartupLocation.CenterOwner,
                Background=new SolidColorBrush(Color.FromRgb(17,23,32)),Content=panel};
            var head=new DockPanel{Background=Brushes.White,LastChildFill=true};
            DockPanel.SetDock(head,Dock.Top);panel.Children.Add(head);
            Func<string,Action,Button> add=(label,fn)=>{
                var b=new Button{Content=label,Padding=new Thickness(13,7,13,7),Margin=new Thickness(3,9,8,9),
                    Style=(Style)owner.FindResource(typeof(Button))};
                DockPanel.SetDock(b,Dock.Right);b.Click+=(s,e)=>fn();head.Children.Add(b);return b;
            };
            add("断开",Close);
            home=add("主屏幕",()=>{if(mode==RemoteWire.Touch)Send(RemoteWire.Home);});
            back=add("返回",()=>{if(mode==RemoteWire.Touch)Send(RemoteWire.Back);});
            home.Visibility=back.Visibility=Visibility.Collapsed;
            status=new TextBlock{Text=phone?"正在连接手机。未提前授权时，请查看手机通知。":"正在等待对方授权…",
                Foreground=Brushes.Black,Margin=new Thickness(16,5,6,5),VerticalAlignment=VerticalAlignment.Center,
                TextWrapping=TextWrapping.Wrap};
            head.Children.Add(status);panel.Children.Add(canvas);
            viewer.KeyDown+=(s,e)=>{if(e.Key==Key.Escape)Close();};
            viewer.Closed+=(s,e)=>{done=true;commands.CompleteAdding();stream.Dispose();};
            canvas.MouseLeftButtonDown+=(s,e)=>{
                if(mode==0 || mode==RemoteWire.Watch || !Locate(e.GetPosition(canvas),out x,out y))return;
                pressing=true;canvas.CaptureMouse();clock.Restart();
            };
            canvas.LostMouseCapture+=(s,e)=>pressing=false;
            canvas.MouseLeftButtonUp+=(s,e)=>{
                if(!pressing)return;
                pressing=false;canvas.ReleaseMouseCapture();
                int tx,ty;
                if(Locate(e.GetPosition(canvas),out tx,out ty))Send(RemoteWire.Drag,x,y,tx,ty,(int)Math.Min(1250,clock.ElapsedMilliseconds));
            };
            canvas.MouseRightButtonUp+=(s,e)=>{
                int tx,ty;
                if(!Locate(e.GetPosition(canvas),out tx,out ty))return;
                if(mode==RemoteWire.Touch) Send(RemoteWire.Back);
                else if(mode==RemoteWire.Mouse)Send(RemoteWire.Right,tx,ty,tx,ty);
            };
            canvas.MouseWheel+=(s,e)=>{
                int tx,ty;
                if(!Locate(e.GetPosition(canvas),out tx,out ty))return;
                if(mode==RemoteWire.Mouse)Send(e.Delta>0?RemoteWire.Up:RemoteWire.Down,tx,ty,tx,ty);
                if(mode==RemoteWire.Touch)Send(RemoteWire.Drag,tx,5000,tx,e.Delta>0?7650:2350,260);
            };
        }
        bool Locate(Point p,out int x,out int y) {
            x=y=0;
            var src=canvas.Source as BitmapSource;
            if(src==null)return false;
            double k=Math.Min(canvas.ActualWidth/src.PixelWidth,canvas.ActualHeight/src.PixelHeight);
            if(k<=0)return false;
            double w=src.PixelWidth*k,h=src.PixelHeight*k;
            double px=p.X-(canvas.ActualWidth-w)/2,py=p.Y-(canvas.ActualHeight-h)/2;
            if(px<0 || py<0 || px>=w || py>=h)return false;
            x=(int)Math.Round(px*RemoteWire.Scale/w);y=(int)Math.Round(py*RemoteWire.Scale/h);
            return true;
        }
        void Send(int action,int x1=0,int y1=0,int x2=0,int y2=0,int ms=0) {
            if(!done && mode>0 && mode!=RemoteWire.Watch)commands.TryAdd(RemoteWire.Command(action,x1,y1,x2,y2,ms));
        }
        void Transmit() {
            try {
                while(!done) {
                    byte[] data;
                    if(!commands.TryTake(out data,4500))data=RemoteWire.Command(0);
                    if(done)return;
                    stream.Write(data,0,data.Length);
                }
            } catch(Exception){stream.Dispose();}
        }
        internal async Task Show() {
            viewer.Show();
            try {
                int reply=await Task.Run(()=>{
                    stream.Write(RemoteWire.Hello,0,4);
                    return stream.ReadByte();
                });
                if(done)return;
                if(reply<1 || reply>3)throw new IOException(stream.Peer.Android?
                    "手机未授权、请求已过期或正在共享。请检查手机通知，保持解锁并允许共享整个屏幕。":"对方未允许此次远控或请求已超时。");
                mode=reply;
                status.Text=mode==RemoteWire.Watch?"仅观看  ·  请断开，在手机开启「远程手势」后重新授权控制":
                    mode==RemoteWire.Touch?"手机控制  ·  点「主屏幕」离开 WebNet，右键返回，滚轮滑动":"桌面控制  ·  单击、拖动或滚动";
                home.Visibility=back.Visibility=mode==RemoteWire.Touch?Visibility.Visible:Visibility.Collapsed;
                commands.Add(RemoteWire.Command(RemoteWire.Alive));
                var sender=Task.Run((Action)Transmit);
                await Task.Run(()=>{
                    while(!done) {
                        var jpeg=RemoteWire.Frame(stream);
                        if(jpeg.Length==0)continue;
                        using(var memory=new MemoryStream(jpeg)) {
                            var bitmap=new JpegBitmapDecoder(memory,BitmapCreateOptions.IgnoreColorProfile,BitmapCacheOption.OnLoad).Frames[0];
                            bitmap.Freeze();
                            viewer.Dispatcher.Invoke(new Action(()=>{if(!done)canvas.Source=bitmap;}));
                        }
                    }
                });
                await sender;
            } finally { Close(); }
        }
        internal void Close(){if(!done)viewer.Close();}
    }
}
