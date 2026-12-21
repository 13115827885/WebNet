package io.github.webnetapp;

import java.io.*;
import java.net.*;
import java.util.Arrays;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

public final class WireTests {
    private static void check(boolean ok,String what) {
        if(!ok)throw new AssertionError(what);
        System.out.println("PASS  "+what);
    }
    public static void main(String[] args)throws Exception {
        boolean blocked=false;
        try{RemoteWire.frame(new DataInputStream(new ByteArrayInputStream(new byte[]{0,33,0,0})));}
        catch(IOException expected){blocked=true;}
        check(blocked,"oversized frame blocked");
        blocked=false;
        try{RemoteWire.readCommand(new DataInputStream(new ByteArrayInputStream(RemoteWire.command(1,10001,0,2,2,3))));}
        catch(IOException expected){blocked=true;}
        check(blocked,"out-of-range Android gesture blocked");
        try(Socket s=new Socket("127.0.0.1",Integer.parseInt(args[0]))){
            s.setSoTimeout(12000);
            DataOutputStream out=new DataOutputStream(s.getOutputStream());
            DataInputStream in=new DataInputStream(s.getInputStream());
            out.write(RemoteWire.HELLO);
            check(in.read()==RemoteWire.MOUSE,"Windows control accepted");
            out.write(RemoteWire.command(0,0,0,0,0,0));
            BufferedImage pic=ImageIO.read(new ByteArrayInputStream(RemoteWire.frame(in)));
            check(pic.getHeight()==360 && pic.getWidth()==640 && (pic.getRGB(300,200)&255)>170,"Android reads Windows JPEG");
            out.write(RemoteWire.command(1,2500,4000,8500,7500,530));
            byte[] hello=new byte[4];in.readFully(hello);
            check(Arrays.equals(hello,RemoteWire.HELLO),"Android control request");
            out.writeByte(RemoteWire.TOUCH);
            check(RemoteWire.readCommand(in)[0]==RemoteWire.ALIVE,"Windows ready acknowledgment");
            BufferedImage img=new BufferedImage(360,720,BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g=img.createGraphics();g.setColor(java.awt.Color.GREEN);g.fillRect(0,0,360,720);g.dispose();
            ByteArrayOutputStream jpeg=new ByteArrayOutputStream();ImageIO.write(img,"jpg",jpeg);
            RemoteWire.frame(out,jpeg.toByteArray());
            int[] swipe=RemoteWire.readCommand(in);
            check(swipe[0]==1 && swipe[1]==5000 && swipe[2]==8500 && swipe[4]==1500 && swipe[5]==300 &&
                RemoteWire.position(10000,720)==719,"Windows swipe reaches Android");
            check(RemoteWire.readCommand(in)[0]==RemoteWire.BACK,"Android navigation");
        }
    }
}
