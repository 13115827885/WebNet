using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using Forms=System.Windows.Forms;

namespace WebNet {
    internal static class DesktopHost {
        [DllImport("user32.dll")]static extern IntPtr OpenInputDesktop(uint flags,bool inherit,uint access);
        [DllImport("user32.dll")]static extern bool CloseDesktop(IntPtr desktop);
        [DllImport("user32.dll")]static extern bool SetCursorPos(int x,int y);
        [DllImport("user32.dll")]static extern void mouse_event(uint flags,uint dx,uint dy,int delta,UIntPtr extra);
        [DllImport("user32.dll")]static extern IntPtr WindowFromPoint(Point point);
        [DllImport("user32.dll")]static extern uint GetWindowThreadProcessId(IntPtr window,out uint process);

        static readonly uint localProcess=(uint)Process.GetCurrentProcess().Id;
        static bool LocalWindow(Point pt) {
            uint pid;
            GetWindowThreadProcessId(WindowFromPoint(pt),out pid);
            return pid==localProcess;
        }
        static bool Interactive() {
            IntPtr handle=OpenInputDesktop(0,false,1);
            if(handle==IntPtr.Zero)return false;
            CloseDesktop(handle);return true;
        }
        static void Mouse(uint flags,int delta=0){mouse_event(flags,0,0,delta,UIntPtr.Zero);}
        static Point Pixel(int x,int y,Rectangle bounds) {
            return new Point(bounds.Left+RemoteWire.Position(x,bounds.Width),bounds.Top+RemoteWire.Position(y,bounds.Height));
        }
        static void Gestures(Stream stream,Rectangle bounds,CancellationToken cancel) {
            while(!cancel.IsCancellationRequested) {
                var a=RemoteWire.ReadCommand(stream);
                if(a[0]==RemoteWire.Alive || a[0]>RemoteWire.Down)continue;
                if(cancel.IsCancellationRequested || !Interactive() || Forms.Screen.PrimaryScreen.Bounds!=bounds)return;
                Point from=Pixel(a[1],a[2],bounds),to=Pixel(a[3],a[4],bounds);
                // The remote pointer must not operate WebNet's own consent,
                // trust, file-sharing or stop controls.
                if(LocalWindow(from) || LocalWindow(to) || !SetCursorPos(from.X,from.Y))continue;
                if(a[0]==RemoteWire.Up || a[0]==RemoteWire.Down)Mouse(0x0800,a[0]==RemoteWire.Up?240:-240);
                else if(a[0]==RemoteWire.Right) {Mouse(8);Mouse(16);}
                else {
                    bool drag=Math.Abs(to.X-from.X)+Math.Abs(to.Y-from.Y)>5;
                    int duration=Math.Max(32,Math.Min(1250,a[5]));
                    int steps=drag?Math.Max(2,duration/16):1;
                    Mouse(2);
                    try {
                        for(int i=1;i<=steps;i++) {
                            if(cancel.WaitHandle.WaitOne(duration/steps))return;
                            if(drag) {
                                Point p=new Point(from.X+(to.X-from.X)*i/steps,from.Y+(to.Y-from.Y)*i/steps);
                                if(LocalWindow(p))break;
                                SetCursorPos(p.X,p.Y);
                            }
                        }
                    } finally {Mouse(4);}
                }
                if(cancel.WaitHandle.WaitOne(20))return;
            }
        }
        internal static byte[] Encode(Bitmap raw,Bitmap preview,ImageCodecInfo codec,EncoderParameters options) {
            using(var g=Graphics.FromImage(preview)) {
                g.InterpolationMode=InterpolationMode.Bilinear;
                g.DrawImage(raw,new Rectangle(0,0,preview.Width,preview.Height));
            }
            using(var buf=new MemoryStream()) {
                preview.Save(buf,codec,options);
                return buf.ToArray();
            }
        }
        internal static ImageCodecInfo Codec() {return ImageCodecInfo.GetImageEncoders().First(c=>c.MimeType=="image/jpeg");}
        internal static EncoderParameters Options() {
            var p=new EncoderParameters(1);
            p.Param[0]=new EncoderParameter(Encoder.Quality,64L);
            return p;
        }
        // Called only after a verified incoming request is allowed and the
        // on-screen stop bar has been shown. Never starts at login or boot.
        public static void Run(MeshStream stream,CancellationTokenSource session) {
            var bounds=Forms.Screen.PrimaryScreen.Bounds;
            if(!Interactive())throw new IOException("仅支持已解锁的桌面。");
            double k=Math.Min(1.0,1440.0/Math.Max(bounds.Width,bounds.Height));
            int width=Math.Max(1,(int)(bounds.Width*k)),height=Math.Max(1,(int)(bounds.Height*k));
            var token=session.Token;
            var codec=Codec();
            var reader=Task.Run(()=>{
                try { Gestures(stream,bounds,token); }
                catch(Exception) {}
                finally {session.Cancel();stream.Dispose();}
            });
            try {
                using(var raw=new Bitmap(bounds.Width,bounds.Height,PixelFormat.Format24bppRgb))
                using(var preview=new Bitmap(width,height,PixelFormat.Format24bppRgb))
                using(var options=Options())
                using(var g=Graphics.FromImage(raw)) {
                    while(!token.IsCancellationRequested && Forms.Screen.PrimaryScreen.Bounds==bounds && Interactive()) {
                        g.CopyFromScreen(bounds.Location,Point.Empty,bounds.Size,CopyPixelOperation.SourceCopy);
                        var cursor=Forms.Cursor.Position;
                        if(bounds.Contains(cursor)) {
                            cursor.Offset(-bounds.X,-bounds.Y);
                            Forms.Cursors.Default.Draw(g,new Rectangle(cursor,Forms.Cursors.Default.Size));
                        }
                        var jpeg=Encode(raw,preview,codec,options);
                        if(token.IsCancellationRequested)return;
                        RemoteWire.Frame(stream,jpeg);
                        if(token.WaitHandle.WaitOne(120))return;
                    }
                }
            } finally {
                session.Cancel();stream.Dispose();
                reader.Wait(2000);
            }
        }
    }
}
