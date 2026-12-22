package io.github.webnetapp;

/** All transformations use the actual view bounds, never the physical screen. */
final class Viewport {
    private int viewWidth,viewHeight,frameWidth,frameHeight;
    private float baseW,baseH;
    float left,top,zoom=1;
    void resize(int w,int h,int fw,int fh){
        if(w<=0 || h<=0 || fw<=0 || fh<=0)return;
        if(viewWidth==w && viewHeight==h && frameWidth==fw && frameHeight==fh)return;
        boolean fresh=frameWidth!=fw || frameHeight!=fh;
        float cx=fresh?.5f:(viewWidth/2f-left)/width();
        float cy=fresh?.5f:(viewHeight/2f-top)/height();
        viewWidth=w;viewHeight=h;frameWidth=fw;frameHeight=fh;
        float fit=Math.min(w/(float)fw,h/(float)fh);
        baseW=fit*fw;baseH=fit*fh;
        if(fresh)zoom=1;
        place(w/2f-cx*width(),h/2f-cy*height());
    }
    float width(){return baseW*zoom;}
    float height(){return baseH*zoom;}
    private static float bound(float x,float lo,float hi){return Math.max(lo,Math.min(x,hi));}
    private void place(float x,float y){
        float dx=viewWidth-width(),dy=viewHeight-height();
        left=dx>=0?dx/2:bound(x,dx,0);
        top=dy>=0?dy/2:bound(y,dy,0);
    }
    void fit(){zoom=1;place(0,0);}
    void fill(){
        if(baseW<=0 || baseH<=0)return;
        zoom=bound(Math.max(viewWidth/baseW,viewHeight/baseH),1,5);
        place((viewWidth-width())/2,(viewHeight-height())/2);
    }
    void pinch(float prevX,float prevY,float midX,float midY,float factor){
        if(!(factor>0))return;
        float next=bound(zoom*factor,1,5);
        float ratio=next/zoom;
        zoom=next;
        place(midX-(prevX-left)*ratio,midY-(prevY-top)*ratio);
    }
    boolean contains(float x,float y){return x>=left && y>=top && x<left+width() && y<top+height();}
    static int unit(float value){return Math.round(bound(value,0,10000));}
    int mapX(float x){return unit((x-left)*10000/Math.max(1,width()));}
    int mapY(float y){return unit((y-top)*10000/Math.max(1,height()));}
    float screenX(int x){return left+width()*x/10000f;}
    float screenY(int y){return top+height()*y/10000f;}
    void reveal(int x,int y,float inset){
        float dx=screenX(x),dy=screenY(y);
        place(left+bound(dx,inset,viewWidth-inset)-dx,top+bound(dy,inset,viewHeight-inset)-dy);
    }
}
