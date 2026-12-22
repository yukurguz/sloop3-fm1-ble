// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

/** Tiny, cached landscapes. The moving lights are scenery, independent of audio. */
final class SignalArt extends Drawable {
    private final float dp;
    private final int header,seed;
    private final Paint ink=new Paint();
    private final Rect point=new Rect();
    private Bitmap layer;
    private int sky;
    private boolean pending;
    private final Runnable pulse=()->{pending=false;invalidateSelf();};

    static SignalArt panel(float dp,boolean small){return panel(dp,small,small?36:56);}
    static SignalArt panel(float dp,boolean small,int heightDp){
        return new SignalArt(dp,Math.max(1,heightDp),small?1:0);
    }
    static SignalArt cover(float dp,String code){return new SignalArt(dp,0,code.hashCode());}
    private SignalArt(float dp,int header,int seed){
        this.dp=dp;
        this.header=header;
        this.seed=seed;
        ink.setAntiAlias(false);
        ink.setFilterBitmap(false);
    }
    @Override protected void onBoundsChange(Rect b){
        if(b.isEmpty())return;
        if(header==0){
            if(layer==null)layer=PixelCovers.make(seed);
            return;
        }
        int step=Math.max(1,Math.round(dp*(seed==0?1.55f:1.25f)));
        int w=Math.max(1,b.width()/step),h=Math.max(1,b.height()/step);
        if(layer!=null && layer.getWidth()==w && layer.getHeight()==h)return;
        sky=Math.min(h,Math.round(header*dp/step));
        layer=new Landscape(w,h,sky).render();
    }
    @Override public void draw(Canvas c){
        Rect r=getBounds();
        if(r.isEmpty() || layer==null)return;
        c.drawBitmap(layer,null,r,ink);
        if(header==0 || sky<20 || layer.getWidth()<70 || !isVisible()
                || !ValueAnimator.areAnimatorsEnabled())return;
        Callback owner=getCallback();
        if(!(owner instanceof View))return;
        View parent=(View)owner;
        if(!parent.isShown() || parent.getWindowVisibility()!=View.VISIBLE)return;
        long now=SystemClock.uptimeMillis();
        int frame=(int)(now/160);
        int w=layer.getWidth();
        int alpha=ink.getAlpha();
        for(int n=0;n<10;n++){
            int age=(frame+n*13)&31;
            if(age>21)continue;
            int x=w*(63+n*7%34)/100;
            int y=4+(n*11%(sky/2))+((age>>2)-3);
            if(y<3 || x>=w-4 || (Math.abs(x-w*82/100)<sky/3 && y>sky/6))continue;
            ink.setColor(n%2==0?0xffb6fcff:0xffffe481);
            ink.setAlpha(alpha*Math.min(age,22-age)/12);
            dot(c,r,x,y,1,1);
            if(age>=9 && age<=13){
                dot(c,r,x-1,y,3,1);
                dot(c,r,x,y-1,1,3);
            }
        }
        // A brief glint travels along the ring toward the high side.
        int phase=frame&31;
        if(phase<18){
            int radius=Math.min(sky*30/100,w/12);
            int x=(phase*4-34)*radius/17;
            int y=sky*44/100-x/4+Math.round((float)Math.sqrt(4*radius*radius-x*x)/4);
            ink.setColor(0xfffff8e4);
            ink.setAlpha(alpha*Math.min(7,Math.min(phase+1,18-phase))/7);
            dot(c,r,w*82/100+x-1,y,3,1);
            if((phase&7)==2)dot(c,r,w*82/100+x,y-1,1,3);
        }
        ink.setAlpha(alpha);
        if(!pending){
            pending=true;
            scheduleSelf(pulse,now+160);
        }
    }
    private void dot(Canvas c,Rect r,int x,int y,int dx,int dy){
        int w=layer.getWidth(),h=layer.getHeight();
        point.set(r.left+x*r.width()/w,r.top+y*r.height()/h,
                r.left+(x+dx)*r.width()/w,r.top+(y+dy)*r.height()/h);
        c.drawRect(point,ink);
    }
    @Override public boolean setVisible(boolean visible,boolean restart){
        if(!visible){unscheduleSelf(pulse);pending=false;}
        return super.setVisible(visible,restart);
    }
    @Override public void getOutline(Outline outline){outline.setRect(getBounds());}
    @Override public void setAlpha(int alpha){ink.setAlpha(alpha);invalidateSelf();}
    @Override public void setColorFilter(ColorFilter filter){ink.setColorFilter(filter);invalidateSelf();}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}

    /** Rasterize once on the artwork’s own grid. Only moving lights use the view canvas. */
    private static final class Landscape {
        private static final int NIGHT=0xff221941, EDGE=0xff17102e;
        private final int w,h,top;
        private final int[] data;
        Landscape(int w,int h,int top){
            this.w=w;this.h=h;this.top=top;
            data=new int[w*h];
        }
        private void p(int x,int y,int rgb){if(x>=0 && x<w && y>=0 && y<h)data[y*w+x]=rgb;}
        private void bar(int x,int y,int n,int rgb){for(int j=0;j<n;j++)p(x+j,y,rgb);}
        private static int tint(int a,int b,int steps){
            int k=Math.max(0,Math.min(steps,32)),j=32-k;
            return 0xff000000|(((a&0xff00ff)*j+(b&0xff00ff)*k)>>5&0xff00ff)
                    |(((a&0xff00)*j+(b&0xff00)*k)>>5&0xff00);
        }
        private void terrain(int floor,int depth,int offset,int dark,int light,int crest){
            for(int x=w/3;x<w;x++){
                int phase=(x+offset)%37;
                int rise=Math.min(phase,37-phase);
                int ridge=floor-(rise*depth/18)+(x*23%5)/3;
                for(int y=ridge;y<top;y++){
                    int shade=phase>18 || (y-ridge)/2>rise/3 ? dark : light;
                    p(x,y,phase<=18 && y==ridge?crest:shade);
                }
            }
        }
        private void planet(int cx,int cy,int r){
            for(int y=-cy;y<top-cy;y++)for(int x=-2*r;x<=2*r;x++){
                int d=x*x+y*y;
                if(d<4*r*r){
                    int glow=d<r*r*15/10?20:d<r*r*22/10?13:d<r*r*3?6:2;
                    int i=(cy+y)*w+cx+x;
                    if(cx+x<0 || cx+x>=w)continue;
                    int rgb=tint(data[i],0xffdf51c7,glow);
                    if(d<=r*r){
                        rgb=tint(0xffffef9e,0xffff458a,(y+r)*16/r);
                        if(y>=0 && (y%4==1 || y>r/2 && y%4==2))
                            rgb=tint(0xffbc439d,0xff6b259c,y*32/r);
                        if(d>(r-1)*(r-1) && y<0)rgb=0xfffff6c6;
                    }
                    p(cx+x,cy+y,rgb);
                }
            }
            // A tilted ring passes behind the sun and glints along its near edge.
            for(int x=-2*r;x<=2*r;x++){
                int bend=(int)Math.round(Math.sqrt(4*r*r-x*x)/4);
                int y=cy-x/4;
                if(Math.abs(x)>=r) p(cx+x,y-bend,0xffc17cff);
                p(cx+x,y+bend+1,0xffb041a5);
                p(cx+x,y+bend,0xffffbbb2);
                if(x<0 && x%4!=0)p(cx+x,y+bend-1,0xffffecbd);
            }
        }
        private void mushroom(int x,int y,int size,boolean blue){
            int shadow=blue?0xff1f7197:0xff85246c;
            int cap=blue?0xff49ebd2:0xffff558d;
            int shine=blue?0xffccffff:0xffffe39d;
            for(int i=0;i<size;i++){
                p(x,y-i,0xffffbfcd);p(x+1,y-i,0xff9d67bc);
            }
            for(int i=0;i<size;i++){
                int n=(int)Math.round(Math.sqrt(size*size-i*i));
                bar(x-n,y-size-i,2*n+1,i==0?shadow:cap);
                if(i>0)p(x-n,y-size-i,shine);
            }
            p(x-1,y-2*size+1,shine);
            p(x+1,y-2*size+2,shine);
            if(size>3)p(x+3,y-size-1,shine);
        }
        private void grove(){
            int x=w*96/100;
            int ground=top-3;
            int size=Math.max(3,top/7);
            mushroom(x,ground,size,false);
            mushroom(x-size-3,ground+1,size-1,true);
            mushroom(w*62/100,ground,3,false);
            for(int i=w/2;i<w-2;i++){
                int leaf=(i*13%23)/6;
                for(int j=ground-leaf;j<top;j++)p(i,j,EDGE);
                if(leaf>1)p(i,ground-leaf+1,0xff346077);
            }
        }
        private void tower(int x,int foot,int size){
            for(int y=foot-size;y<=foot;y++){
                bar(x-2,y,5,0xff231548);p(x+2,y,0xff9161bd);
                if((foot-y)%4==1) p(x,y,0xffffb583);
            }
            int base=foot-size;
            for(int i=0;i<=4;i++){
                int n=4-i;
                bar(x-n,base-i,2*n+1,0xff392464);
                p(x+n,base-i,0xff70eadd);
            }
            p(x,base-5,0xff96eae4);
            p(x,base-6,0xffffedac);
            bar(x+1,base-6,3,0xffff75af);
        }
        Bitmap render(){
            for(int y=0;y<h;y++){
                int rgb=y>=top?NIGHT:tint(0xff21164d,0xff7e388b,32*y/Math.max(top,1));
                java.util.Arrays.fill(data,y*w,(y+1)*w,rgb);
            }
            if(top>=20 && w>=70){
                int cx=w*82/100;
                int r=Math.min(top*30/100,w/12);
                for(int x=w/3;x<w;x++){
                    int y=2+(x*x+23*x+7)%(top*3/5);
                    if(x%3==1)p(x,y,x%2==0?0xff8c84db:0xffffd1ee);
                }
                planet(cx,top*44/100,r);
                // Fine, horizontal wisps emphasize the long aspect ratio.
                for(int i=0;i<5;i++){
                    int x=w*(54+i*13%43)/100,y=top*(31+i*8)/100;
                    bar(x,y,8+i*2,0xffa854ba);
                    bar(x+4,y-1,3+i,0xffff8dba);
                }
                terrain(top*78/100,top/4,7,0xff524194,0xff8555b4,0xfff59bc9);
                terrain(top*89/100,top/4,21,0xff282460,0xff454494,0xff6e9de2);
                tower(w*70/100,top-4,top/4);
                tower(w*70/100-6,top-4,top/7);
                terrain(top,top/6,4,EDGE,0xff352364,0xff765aa3);
                grove();
                // Hide left-side detail and feather into the text-safe area below.
                for(int y=0;y<top;y++)for(int x=0;x<w;x++){
                    int amount=Math.min(x*100/w-40,(top-y)*5);
                    int idx=y*w+x;
                    data[idx]=tint(NIGHT,data[idx],amount);
                }
            }
            for(int y=0;y<h;y++){
                int dy=Math.min(y,h-1-y);
                int cut=dy==0?5:dy==1?3:dy==2?2:dy<5?1:0;
                int left=y<h-2?0xff71519d:0xff40296b;
                for(int i=0;i<cut;i++){p(i,y,0);p(w-1-i,y,0);}
                if(dy==0)bar(cut,y,w-2*cut,y==0?0xff9974d5:0xff4c316c);
                else {p(cut,y,left);p(w-cut-1,y,0xff53347c);}
            }
            if(w>40 && h>6){
                bar(8,0,7,0xff80f7e2);bar(16,0,2,0xff80f7e2);
                bar(w-17,h-1,8,0xffac72ec);bar(w-20,h-1,2,0xffff82bf);
            }
            return Bitmap.createBitmap(data,w,h,Bitmap.Config.ARGB_8888);
        }
    }
}
