// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

import static io.github.yukurguz.sloopprojects.Studio.*;

/** Small orthogonal parts shared by the screens. All edges are whole device pixels. */
final class PixelSkin {
    private PixelSkin(){}
    static int blend(int a,int b,int k){
        return Color.rgb((Color.red(a)*(100-k)+Color.red(b)*k)/100,
                (Color.green(a)*(100-k)+Color.green(b)*k)/100,
                (Color.blue(a)*(100-k)+Color.blue(b)*k)/100);
    }
    abstract static class Part extends Drawable {
        final Paint pen=new Paint();
        final int pixel;
        private int alpha=255;
        Part(float density){pixel=Math.max(1,Math.round(density*1.5f));}
        void color(int c){pen.setColor(c);pen.setAlpha((Color.alpha(c)*alpha+127)/255);}
        void rect(Canvas c,int x,int y,int w,int h,int col){
            if(w<=0 || h<=0)return;
            color(col);c.drawRect(x,y,x+w,y+h,pen);
        }
        @Override public void setAlpha(int a){alpha=a;invalidateSelf();}
        @Override public int getAlpha(){return alpha;}
        @Override public void setColorFilter(ColorFilter cf){pen.setColorFilter(cf);invalidateSelf();}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    /** Three steps at each corner. Painted as runs to avoid antialiasing. */
    static final class Tile extends Part implements Runnable {
        final int fill,edge;
        final boolean interactive,bright;
        boolean pressed,focused;
        long began;
        Tile(float dp,int face,int border,boolean tap){
            super(dp);
            fill=face;edge=border;interactive=tap;
            bright=Color.alpha(face)>200 && Color.luminance(face)>.34;
        }
        @Override public boolean isStateful(){return interactive;}
        @Override protected boolean onStateChange(int[] states){
            boolean down=false,focus=false;
            for(int s:states){
                if(s==android.R.attr.state_pressed)down=true;
                if(s==android.R.attr.state_focused)focus=true;
            }
            if(down==pressed && focused==focus)return false;
            if(down && !pressed)began=SystemClock.uptimeMillis();
            pressed=down;focused=focus;invalidateSelf();return true;
        }
        @Override public void run(){invalidateSelf();}
        void face(Canvas c,int x,int y,int w,int h,int p,int col){
            if(w<6*p || h<4*p){rect(c,x,y,w,h,col);return;}
            rect(c,x+p*3,y,w-p*6,p,col);
            rect(c,x+p,y+p,w-p*2,p,col);
            rect(c,x,y+p*2,w,h-p*4,col);
            rect(c,x+p,y+h-2*p,w-p*2,p,col);
            rect(c,x+p*3,y+h-p,w-p*6,p,col);
        }
        @Override public void draw(Canvas c){
            Rect b=getBounds();
            int x=b.left,y=b.top,w=b.width(),h=b.height(),p=pixel;
            if(w<1||h<1)return;
            if(h<8*p || w<10*p){face(c,x,y,w,h,Math.min(p,Math.max(1,h/5)),fill);return;}
            int flash=0;
            if(interactive && began!=0){
                long ms=SystemClock.uptimeMillis()-began;
                if(ms<180 && ValueAnimator.areAnimatorsEnabled()){
                    flash=3-(int)(ms/60);
                    unscheduleSelf(this);scheduleSelf(this,SystemClock.uptimeMillis()+60);
                }else began=0;
            }
            if(fill==0 && !focused && !pressed && flash==0)return;
            int shade=pressed?28:flash*5;
            int base=fill==0?PANEL:Color.alpha(fill)<255?blend(PANEL,fill,Color.alpha(fill)*100/255):fill;
            int f=shade==0?base:blend(base,bright?VIOLET:MINT,shade);
            int outline=focused?GOLD:pressed?INK:edge!=0?edge:bright?blend(f,INK,50):0xff594585;
            int lift=interactive&&!pressed?p:0;
            if(lift!=0)face(c,x,y+p,w,h-p,p,bright?blend(f,BG,55):0xff090619);
            y+=pressed?p:0;h-=interactive?p:0;
            face(c,x,y,w,h,p,outline);
            face(c,x+p,y+p,w-2*p,h-2*p,p,f);
            int bevel=blend(f,INK,bright?33:9);
            if(!pressed){
                rect(c,x+4*p,y+p,w-8*p,p,bevel);
                rect(c,x+2*p,y+p*2,p*2,p,bevel);
                rect(c,x+4*p,y+h-2*p,w-8*p,p,blend(f,BG,bright?24:27));
            }
            if(interactive && (bright||edge!=0) && w>26*p){
                int gleam=blend(outline,INK,54);
                rect(c,x+4*p,y,p*4,p,gleam);
                rect(c,x+9*p,y,p,p,gleam);
            }
        }
    }
    static final class Check extends Part {
        final int size;
        boolean checked;
        Check(float dp){super(dp);size=Math.round(24*dp);}
        @Override public int getIntrinsicWidth(){return size;}
        @Override public int getIntrinsicHeight(){return size;}
        @Override public boolean isStateful(){return true;}
        @Override protected boolean onStateChange(int[] states){
            boolean on=false;
            for(int s:states)if(s==android.R.attr.state_checked)on=true;
            if(on==checked)return false;
            checked=on;invalidateSelf();return true;
        }
        @Override public void draw(Canvas c){
            int p=Math.max(1,size/12),x=getBounds().centerX()-p*5,y=getBounds().centerY()-p*5;
            int accent=checked?MINT:VIOLET;
            rect(c,x+p,y,p*8,p*10,accent);rect(c,x,y+p,p*10,p*8,accent);
            if(!checked){rect(c,x+p,y+p,p*8,p*8,BG);return;}
            for(int i=0;i<3;i++)rect(c,x+(1+i)*p,y+(4+i)*p,p*2,p*2,DARK);
            for(int i=0;i<5;i++)rect(c,x+(3+i)*p,y+(6-i)*p,p*2,p*2,DARK);
        }
    }
    static final class Wait extends Part implements android.graphics.drawable.Animatable, Runnable {
        boolean running;
        Wait(float dp){super(dp);}
        @Override public void start(){running=true;invalidateSelf();}
        @Override public void stop(){running=false;unscheduleSelf(this);}
        @Override public boolean isRunning(){return running;}
        @Override public void run(){invalidateSelf();}
        @Override public void draw(Canvas c){
            Rect b=getBounds();
            int p=pixel,step=p*6,period=b.width()/step+4;
            boolean moving=running && isVisible() && ValueAnimator.areAnimatorsEnabled();
            int at=moving?(int)((SystemClock.uptimeMillis()/96)%period):period/2;
            rect(c,b.left,b.top,b.width(),b.height(),DARK);
            for(int x=b.left,i=0;x<b.right;x+=step,i++){
                int d=at-i;
                int k=d==0?INK:d==1?MINT:d==2?CYAN:d==3?VIOLET:LINE;
                rect(c,x,b.top,Math.min(b.right-x,step-p),b.height(),k);
            }
            if(moving){unscheduleSelf(this);scheduleSelf(this,SystemClock.uptimeMillis()+96);}
        }
    }
    static final class Gauge extends Part {
        final boolean line;
        Gauge(float density,boolean separator){super(density);line=separator;}
        @Override protected boolean onLevelChange(int value){invalidateSelf();return true;}
        @Override public void draw(Canvas c){
            Rect b=getBounds();
            int x=b.left,y=b.top,h=b.height(),w=b.width(),p=pixel;
            if(line){
                rect(c,x,y,w,h,LINE);
                rect(c,x,y,p*4,h,0xff896ac7);rect(c,x+p*6,y,p,h,0xff6751aa);
                return;
            }
            rect(c,x,y,w,h,0xff0b081c);
            int lip=h>3*p?p:0;
            int step=6*p,filled=Math.round(w*(getLevel()/10000f));
            for(int i=0;i<w;i+=step){
                int cell=Math.min(w-i,step-p),on=Math.min(filled-i,cell);
                rect(c,x+i,y+lip,cell,h-2*lip,0xff463760);
                if(on>0){
                    int k=blend(CYAN,MINT,i*100/Math.max(w,1));
                    rect(c,x+i,y+lip,on,h-2*lip,k);
                    if(h>4*p)rect(c,x+i,y+lip,on,p,blend(k,INK,50));
                }
            }
        }
    }

    /** Small, static pixel tapestry. Animated artwork lives in the foreground views. */
    static final class Sky extends Part {
        private Bitmap map;
        private final int step;
        Sky(float dp){super(dp);step=Math.max(2,Math.round(dp*2));}
        @Override protected void onBoundsChange(Rect b){map=null;}
        private int rnd(int x){int a=x*0x1f123bb5+0x5ad13c27;return (a^(a>>>13))&0x7fffffff;}
        private void bake(int w,int h){
            map=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            Canvas s=new Canvas(map);
            s.drawColor(BG);
            int cut=Math.max(1,h/3);
            for(int i=0;i<16;i++){
                int y=i*cut/16;
                rect(s,0,y,w,(i+1)*cut/16-y,blend(0xff21143f,BG,i*100/15));
            }
            for(int i=0;i<w*h/100;i++){
                int x=rnd(i*419)%w,y=rnd(97*i+73)%h;
                int k=i%13==0?0xff6a548f:i%4==0?0xff423866:0xff30264e;
                rect(s,x,y,1,1,k);
                if(i%41==0){
                    rect(s,x-1,y,3,1,0xff553f7a);rect(s,x,y-1,1,3,0xff553f7a);
                    rect(s,x,y,1,1,0xffb095d2);
                }
            }
            // Irregular crystal ridges stay below the controls, with dark gaps for text.
            for(int j=0;j<3;j++)for(int x=0;x<w;x++){
                int u=x+j*29,dy=Math.abs(u%48-24);
                int top=h-5-(2-j)*9-dy/2-Math.abs(u%17-8)/2;
                rect(s,x,top,1,h-top,j==0?0xff20153d:j==1?0xff180f32:0xff0b081c);
                if(j==0 && u%4==1)rect(s,x,top,1,1,0xff49376d);
            }
        }
        @Override public void draw(Canvas c){
            Rect b=getBounds();
            if(b.isEmpty())return;
            if(map==null)bake((b.width()+step-1)/step,(b.height()+step-1)/step);
            pen.setFilterBitmap(false);pen.setAlpha(getAlpha());
            c.drawBitmap(map,null,b,pen);
        }
    }
}
