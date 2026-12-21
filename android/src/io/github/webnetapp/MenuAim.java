package io.github.webnetapp;

final class MenuAim {
    // Coordinates in density-independent pixels. Reflect around the apex for a left-opening flyout.
    static boolean protect(float ax,float ay,float x,float y,float lastX,float edge,float top,float bottom,long age) {
        if(age<0 || age>=330 || bottom<=top)return false;
        float dx=edge-ax;
        if(Math.abs(dx)<2 || (x-lastX)*Math.signum(dx)<-1)return false;
        float t=(x-ax)/dx;
        return t>0 && t<=1 && y>=ay+(top-10-ay)*t && y<=ay+(bottom+10-ay)*t;
    }
}
