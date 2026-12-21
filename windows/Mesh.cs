using System;
using System.IO;
using System.Text;
using System.Runtime.InteropServices;
using System.Threading;
using System.Web.Script.Serialization;

namespace WebNet {
    // The native module is bundled in the same MSI as the desktop executable.
    // There is no background daemon and no TCP endpoint on the LAN.
    internal static class Mesh {
        const string Library="webnetcore.dll";
        [DllImport(Library,CallingConvention=CallingConvention.Cdecl)]
        static extern IntPtr WNCall(byte[] data);
        [DllImport(Library,CallingConvention=CallingConvention.Cdecl)]
        static extern void WNFree(IntPtr data);
        [DllImport(Library,CallingConvention=CallingConvention.Cdecl)]
        internal static extern int WNRead(int handle,IntPtr buffer,int length);
        [DllImport(Library,CallingConvention=CallingConvention.Cdecl)]
        internal static extern int WNWrite(int handle,IntPtr buffer,int length);
        [DllImport("kernel32.dll",ExactSpelling=true)]
        static extern int lstrlenA(IntPtr data);

        public static Status Call(object request) {
            var json=new JavaScriptSerializer{MaxJsonLength=16*1024*1024};
            var ptr=WNCall(Encoding.UTF8.GetBytes(json.Serialize(request)+"\0"));
            if(ptr==IntPtr.Zero)throw new IOException("内置网络无响应。");
            try {
                int n=lstrlenA(ptr);
                if(n<=0 || n>16*1024*1024)throw new IOException("网络响应超出限制。");
                byte[] data=new byte[n];
                Marshal.Copy(ptr,data,0,n);
                var response=json.Deserialize<Status>(Encoding.UTF8.GetString(data));
                if(!String.IsNullOrEmpty(response.Error))throw new IOException(response.Error);
                return response;
            } finally { WNFree(ptr); }
        }
        public static void Close(int handle) {
            if(handle!=0)Call(new{Op="close",Handle=handle});
        }
        public static MeshStream Dial(string local,Device target,int port) {
            return new MeshStream(Call(new{Op="dial",Local=local,ID=target.ID,IP=target.Address,Port=port}));
        }
    }
    internal sealed class MeshListener : IDisposable {
        int handle;
        public MeshListener(string local,Device peer,int port) {
            handle=Mesh.Call(new{Op="listen",Local=local,ID=peer==null?"":peer.ID,IP=peer==null?"":peer.Address,Port=port}).Handle;
        }
        public MeshStream Accept() {
            return new MeshStream(Mesh.Call(new{Op="accept",Handle=handle}));
        }
        public void Dispose() { Mesh.Close(Interlocked.Exchange(ref handle,0)); }
    }
    internal sealed class MeshStream : Stream {
        int handle;
        internal readonly Device Peer;
        public MeshStream(Status s) {
            if(s.Handle==0)throw new IOException("未建立连接。");
            handle=s.Handle; Peer=s.Remote;
        }
        public void Grant() { Mesh.Call(new {Op="grant",Handle=handle}); }
        protected override void Dispose(bool disposing) {
            if(disposing)Mesh.Close(Interlocked.Exchange(ref handle,0));
            base.Dispose(disposing);
        }
        int Transfer(byte[] data,int offset,int count,bool write) {
            if(data==null || offset<0 || count<0 || offset>data.Length-count)throw new ArgumentOutOfRangeException();
            if(count==0)return 0;
            var pin=GCHandle.Alloc(data,GCHandleType.Pinned);
            try {
                var addr=IntPtr.Add(pin.AddrOfPinnedObject(),offset);
                int n=write?Mesh.WNWrite(handle,addr,count):Mesh.WNRead(handle,addr,count);
                if(n<0 || (write && n!=count))throw new IOException("连接中断，请检查对端是否仍在共享。");
                return n;
            } finally {pin.Free();}
        }
        public override int Read(byte[] data,int offset,int count){return Transfer(data,offset,count,false);}
        public override void Write(byte[] data,int offset,int count){Transfer(data,offset,count,true);}
        public override bool CanRead{get{return handle!=0;}}
        public override bool CanWrite{get{return handle!=0;}}
        public override bool CanSeek{get{return false;}}
        public override void Flush(){}
        public override long Length{get{throw new NotSupportedException();}}
        public override long Position{get{throw new NotSupportedException();}set{throw new NotSupportedException();}}
        public override long Seek(long offset,SeekOrigin origin){throw new NotSupportedException();}
        public override void SetLength(long length){throw new NotSupportedException();}
    }
}
