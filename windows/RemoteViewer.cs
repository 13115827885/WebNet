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
        volatile bool done;
        int mode,x,y;
        bool pressing;
        public RemoteViewer(Window owner,MeshStream io) {
            stream=io;
            var panel=new DockPanel();
            viewer=new Window{Owner=owner,Title="WebNet  ·  "+io.Peer.Name,Width=870,Height=680,MinWidth=560,MinHeight=420,
                WindowStartupLocation=WindowStartupLocation.CenterOwner,Background=Brushes.Black,Content=panel};
            var head=new DockPanel{Background=Brushes.White,LastChildFill=true};
            DockPanel.SetDock(head,Dock.Top);panel.Children.Add(head);
            Action<string,Action> add=(label,fn)=>{
                var b=new Button{Content=label,Padding=new Thickness(13,7,13,7),Margin=new Thickness(3,9,8,9),
                    Style=(Style)owner.FindResource(typeof(Button))};
                DockPanel.SetDock(b,Dock.Right);b.Click+=(s,e)=>fn();head.Children.Add(b);
            };
            add("结束控制",Close);
            add("主屏幕",()=>{if(mode==RemoteWire.Touch)Send(RemoteWire.Home);});
            add("返回",()=>{if(mode==RemoteWire.Touch)Send(RemoteWire.Back);});
            status=new TextBlock{Text="正在等待对方授权…",Foreground=Brushes.Black,Margin=new Thickness(16,0,6,0),VerticalAlignment=VerticalAlignment.Center,TextTrimming=TextTrimming.CharacterEllipsis};
            head.Children.Add(status);panel.Children.Add(canvas);
            viewer.KeyDown+=(s,e)=>{if(e.Key==Key.Escape)Close();};
            viewer.Closed+=(s,e)=>{done=true;commands.CompleteAdding();stream.Dispose();};
            canvas.MouseLeftButtonDown+=(s,e)=>{
                if(mode==RemoteWire.Watch || !Locate(e.GetPosition(canvas),out x,out y))return;
                pressing=true;canvas.CaptureMouse();clock.Restart();
            };
            canvas.MouseLeftButtonUp+=(s,e)=>{
                if(!pressing)return;
                pressing=false;canvas.ReleaseMouseCapture();
                int tx,ty;
                if(Locate(e.GetPosition(canvas),out tx,out ty))Send(RemoteWire.Drag,x,y,tx,ty,(int)Math.Min(1250,clock.ElapsedMilliseconds));
            };
            canvas.MouseRightButtonUp+=(s,e)=>{
                int tx,ty;
                if(mode==RemoteWire.Touch) Send(RemoteWire.Back);
                else if(mode==RemoteWire.Mouse && Locate(e.GetPosition(canvas),out tx,out ty))Send(RemoteWire.Right,tx,ty,tx,ty);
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
            x=(int)((p.X-(canvas.ActualWidth-w)/2)*RemoteWire.Scale/w);
            y=(int)((p.Y-(canvas.ActualHeight-h)/2)*RemoteWire.Scale/h);
            return x>=0 && x<=RemoteWire.Scale && y>=0 && y<=RemoteWire.Scale;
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
                if(reply<1 || reply>3)throw new IOException("对方未允许此次远控或请求已超时。");
                mode=reply;
                status.Text=mode==RemoteWire.Watch?"仅观看  ·  对方未开启手势权限":mode==RemoteWire.Touch?"手机控制  ·  单击、拖动或滚动":"桌面控制  ·  单击、拖动或滚动";
                var head=(DockPanel)((DockPanel)viewer.Content).Children[0];
                head.Children[1].Visibility=head.Children[2].Visibility=mode==RemoteWire.Touch?Visibility.Visible:Visibility.Collapsed;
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
