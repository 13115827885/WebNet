using System;
using System.IO;
using System.Text;

namespace WebNet {
    // WebNet/2, inside the authenticated tsnet connection. All unsigned fields
    // are big-endian. Host sends bounded JPEG frames. Client sends one completed
    // gesture at a time. No raw key codes, clipboard, file or shell commands.
    internal static class RemoteWire {
        internal const int Port=8790, Limit=2*1024*1024, MaxEdge=1920, Scale=10000;
        internal const byte Decline=0,Mouse=1,Touch=2,Watch=3;
        internal const byte Alive=0,Drag=1,Right=2,Up=3,Down=4,Back=5,Home=6;
        internal static readonly byte[] Hello=Encoding.ASCII.GetBytes("WNR2");

        internal static byte[] Take(Stream input,int n) {
            if(n<0 || n>Limit)throw new InvalidDataException("无效的画面大小。");
            byte[] buf=new byte[n];
            int offset=0;
            while(offset<n) {
                int read=input.Read(buf,offset,n-offset);
                if(read<1)throw new EndOfStreamException("远控已结束。");
                offset+=read;
            }
            return buf;
        }
        internal static void Frame(Stream s,byte[] b) {
            if(b.Length>Limit)throw new IOException("画面数据超过限制。");
            int n=b.Length;
            s.Write(new byte[]{(byte)(n>>24),(byte)(n>>16),(byte)(n>>8),(byte)n},0,4);
            if(n!=0)s.Write(b,0,n);
        }
        internal static byte[] Frame(Stream s) {
            byte[] b=Take(s,4);
            int n=(b[0]<<24)|(b[1]<<16)|(b[2]<<8)|b[3];
            var jpeg=Take(s,n);
            if(n>0 && !ValidJpeg(jpeg))throw new InvalidDataException("画面格式或分辨率无效。");
            return jpeg;
        }
        static int U16(byte[] b,int i){return (b[i]<<8)|b[i+1];}
        // Bound dimensions before WPF asks the image codec to allocate a bitmap.
        internal static bool ValidJpeg(byte[] b) {
            if(b.Length<12 || b[0]!=255 || b[1]!=216)return false;
            for(int i=2;i+8<b.Length;) {
                if(b[i++]!=255)return false;
                byte tag=b[i++];
                int n=U16(b,i);
                if(n<2 || n>b.Length-i || tag==218)return false;
                if(tag==192 || tag==194) {
                    int h=U16(b,i+3),w=U16(b,i+5);
                    return n>=8 && h>=1 && w>=1 && h<=MaxEdge && w<=MaxEdge;
                }
                i+=n;
            }
            return false;
        }
        internal static byte[] Command(int op,int x=0,int y=0,int ex=0,int ey=0,int duration=0) {
            var b=new byte[11];b[0]=(byte)op;
            int i=1;
            foreach(var v in new[]{x,y,ex,ey,duration}){b[i++]=(byte)(v>>8);b[i++]=(byte)v;}
            return b;
        }
        internal static int[] ReadCommand(Stream s) {
            var b=Take(s,11);
            int[] a={b[0],U16(b,1),U16(b,3),U16(b,5),U16(b,7),U16(b,9)};
            if(a[0]>Home || a[1]>Scale || a[2]>Scale || a[3]>Scale || a[4]>Scale || a[5]>1500)
                throw new InvalidDataException("远程操作超出范围。");
            return a;
        }
        internal static int Position(int v,int size) {return (int)((long)v*(size-1)/Scale);}
    }
}
