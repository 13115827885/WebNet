package io.github.webnetapp;

import java.io.*;

final class RemoteWire {
    static final int PORT=8790, LIMIT=2*1024*1024, MAX_EDGE=1920, SCALE=10000;
    static final int DECLINE=0,MOUSE=1,TOUCH=2,WATCH=3;
    static final int ALIVE=0,DRAG=1,RIGHT=2,UP=3,DOWN=4,BACK=5,HOME=6;
    static final byte[] HELLO={'W','N','R','2'};

    static void frame(DataOutputStream output,byte[] jpeg)throws IOException {
        if(jpeg.length>LIMIT)throw new IOException("画面数据超过限制。");
        output.writeInt(jpeg.length);
        output.write(jpeg);
        output.flush();
    }
    static byte[] frame(DataInputStream input)throws IOException {
        int n=input.readInt();
        if(n<0 || n>LIMIT)throw new IOException("无效的画面大小。");
        byte[] data=new byte[n];input.readFully(data);return data;
    }
    static byte[] command(int op,int x,int y,int endX,int endY,int duration){
        byte[] b=new byte[11];b[0]=(byte)op;
        int i=1;
        for(int v:new int[]{x,y,endX,endY,duration}){b[i++]=(byte)(v>>8);b[i++]=(byte)v;}
        return b;
    }
    static int[] readCommand(DataInputStream s)throws IOException {
        int[] a={s.readUnsignedByte(),s.readUnsignedShort(),s.readUnsignedShort(),
            s.readUnsignedShort(),s.readUnsignedShort(),s.readUnsignedShort()};
        if(a[0]>HOME || a[1]>SCALE || a[2]>SCALE || a[3]>SCALE || a[4]>SCALE || a[5]>1500)
            throw new IOException("无效的远程操作。");
        return a;
    }
    static int position(int v,int size){return (int)((long)v*(size-1)/SCALE);}
}
