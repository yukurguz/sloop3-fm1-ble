// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;

/** Two original pixel puppets for the public build. Each shell is baked once.
 * The little mint synth plays pitch and the lilac frog keeps the beat. */
final class StagePair {
    private static final int INK=0xff110c28,DARK=0xff2c2054,MINT=0xff63ffdb,BLUE=0xff2372a3,
            TEAL=0xff209f9c,LILAC=0xffd5acff,PURPLE=0xff784fd7,VIOLET=0xffb774ec,
            ICE=0xffeafffb,PINK=0xffff75aa,GOLD=0xffffce62,ORANGE=0xffe8785c;
    private final Paint p=new Paint();
    private final Bitmap[] cap=new Bitmap[2];

    StagePair(){
        p.setFilterBitmap(false);
        for(int i=0;i<2;i++){
            cap[i]=Bitmap.createBitmap(40,40,Bitmap.Config.ARGB_8888);
            Canvas c=new Canvas(cap[i]);
            c.translate(20,40);
            if(i==0)synth(c);else frog(c);
        }
    }
    private void box(Canvas c,int x,int y,int w,int h,int color){
        p.setColor(color);c.drawRect(x,y,x+w,y+h,p);
    }
    // Layered octagonal forms with stair-stepped edges.
    private void shell(Canvas c,int x,int y,int w,int h,int cut,int ink){
        box(c,x+cut,y,w-2*cut,h,ink);
        box(c,x,y+cut,w,h-2*cut,ink);
        if(cut>=2)box(c,x+1,y+1,w-2,h-2,ink);
        if(cut>2){
            box(c,x+1,y+1,cut-2,1,INK);box(c,x+w+1-cut,y+1,cut-2,1,INK);
        }
    }
    private void synth(Canvas c){
        // Translucent mint dome, earcups and a stereo aerial.
        box(c,-5,-36,2,8,BLUE);box(c,3,-36,2,8,BLUE);
        box(c,-7,-37,4,4,GOLD);box(c,3,-37,4,4,PINK);
        box(c,-7,-37,2,2,ICE);box(c,3,-37,2,2,ICE);
        shell(c,-10,-32,20,9,2,INK);
        shell(c,-13,-29,26,21,2,INK);
        shell(c,-15,-24,30,17,2,INK);
        shell(c,-16,-14,32,10,2,INK);
        shell(c,-11,-6,22,4,1,INK);
        shell(c,-9,-31,18,10,2,MINT);
        shell(c,-12,-28,24,19,2,MINT);
        shell(c,-14,-24,28,14,2,TEAL);
        shell(c,-15,-12,30,7,2,TEAL);
        shell(c,-10,-8,20,4,1,BLUE);
        shell(c,-12,-26,24,16,2,MINT);
        box(c,-8,-29,6,2,ICE);box(c,-10,-27,3,2,ICE);box(c,3,-29,2,1,ICE);
        // Indigo visor with a reflection offset from the LEDs.
        shell(c,-12,-24,24,14,2,BLUE);
        shell(c,-11,-23,22,12,2,INK);
        box(c,-8,-22,8,1,DARK);box(c,-10,-21,3,1,DARK);
        for(int s=-1;s<=1;s+=2){
            int x=s==-1?-17:12;
            shell(c,x,-22,5,11,1,INK);
            box(c,x+1,-21,3,8,PURPLE);box(c,x+1,-20,3,4,LILAC);
            box(c,x+2,-20,1,2,ICE);
            box(c,11*s-1,-9,2,2,MINT);
        }
        box(c,-6,-9,12,3,INK);
        box(c,-5,-8,3,1,PINK);box(c,-1,-8,2,1,GOLD);box(c,2,-8,3,1,MINT);
    }
    private void frog(Canvas c){
        // A scarf with three strips and a bell. Eyes sit above the brow.
        shell(c,-10,-19,20,16,2,INK);
        shell(c,-8,-16,16,12,2,PURPLE);
        box(c,-5,-10,10,6,VIOLET);
        shell(c,-14,-26,28,14,2,INK);
        shell(c,-16,-22,32,9,2,INK);
        shell(c,-14,-24,28,10,2,VIOLET);
        shell(c,-15,-21,30,7,2,LILAC);
        box(c,-10,-21,20,7,0xffffdce4);
        for(int s=-1;s<=1;s+=2){
            int x=8*s-6;
            shell(c,x,-33,12,14,2,INK);
            shell(c,x+1,-32,10,13,2,PURPLE);
            shell(c,x+1,-32,9,11,2,LILAC);
            shell(c,x+2,-30,8,9,1,INK);
            box(c,x+3,-32,4,1,ICE);
            box(c,x+2,-18,4,2,PINK);
        }
        box(c,-2,-25,4,4,VIOLET);box(c,-2,-20,1,1,PURPLE);box(c,1,-20,1,1,PURPLE);
        box(c,-10,-13,20,3,ORANGE);box(c,-10,-13,20,2,GOLD);
        box(c,5,-11,4,5,ORANGE);box(c,6,-10,2,4,GOLD);
        shell(c,-3,-12,6,6,1,INK);box(c,-2,-11,4,4,GOLD);
        box(c,-1,-10,2,2,ICE);
    }
    private void heart(Canvas c,int x,int y){
        box(c,x-3,y,2,2,PINK);box(c,x+1,y,2,2,PINK);
        box(c,x-3,y+1,6,2,PINK);box(c,x-2,y+3,4,1,PINK);box(c,x-1,y+4,2,1,PINK);
        box(c,x-2,y+1,1,1,ICE);
    }
    private void star(Canvas c,int x,int y,int col){
        box(c,x-1,y-2,2,6,col);box(c,x-3,y,6,2,col);box(c,x-1,y,2,2,ICE);
    }
    private void face(Canvas c,int i,int mood,boolean blink){
        int tint=i==0?MINT:GOLD,y=i==0?-20:-29,dim=i==0?5:8;
        for(int s=-1;s<=1;s+=2){
            int x=dim*s;
            if(mood<0){
                box(c,x-2,y+(s<0?0:2),4,2,PINK);box(c,x-2,y+4,4,1,ICE);
            }else if(mood>=3)star(c,x,y+1,GOLD);
            else if(blink)box(c,x-2,y+2,4,1,tint);
            else if(mood>=1){
                box(c,x-2,y+1,1,3,tint);box(c,x+1,y+1,1,3,tint);box(c,x-1,y,2,2,tint);
            }else{
                box(c,x-2,y,4,5,tint);box(c,x-2,y,2,2,ICE);
            }
        }
        int lip=i==0?MINT:INK;
        int row=i==0?-14:-16;
        if(mood<0){
            box(c,-2,row-1,4,1,lip);box(c,-3,row,1,1,lip);box(c,2,row,1,1,lip);
        }else{
            box(c,-2,row,4,1,lip);
            if(mood>0 || i==1){box(c,-3,row-1,1,1,lip);box(c,2,row-1,1,1,lip);}
        }
    }
    void draw(Canvas c,int i,float x,float feet,float unit,int pose,int mood,long now,boolean animate){
        int save=c.save();
        c.translate(x,feet);c.scale(unit,unit);
        int step=pose==0?0:pose==65?2:(pose-1)/8%2==0?1:-1;
        int tone=i==0?MINT:LILAC,shade=i==0?BLUE:PURPLE;
        // Feet and gloves articulate to the transport. No musical pose
        // is inferred from a lesson score or the absence of BLE data.
        for(int side=-1;side<=1;side+=2){
            int lift=side*step>0?3:0;
            int foot=side*(8+Math.abs(step));
            shell(c,foot-5,-6-lift,10,6,1,INK);
            shell(c,foot-4,-5-lift,8,4,1,shade);
            box(c,foot-3,-5-lift,6,2,tone);
        }
        int y=step==0?0:-Math.abs(step);
        c.translate(step*(i==0?1:-1),y);
        if(mood>=3 && step!=0){
            for(int j=2;j>=1;j--){
                p.setAlpha(j==2?45:96);
                c.drawBitmap(cap[i],-20-(step>0?1:-1)*j*4,-40+j,p);
            }
            p.setAlpha(255);
        }
        c.drawBitmap(cap[i],-20,-40,p);
        for(int s=-1;s<=1;s+=2){
            int hand=step==2?-23:step*s>0?-19:-9;
            int hx=17*s;
            shell(c,hx-3,hand-3,7,7,1,INK);
            box(c,hx-2,hand-2,5,5,shade);
            box(c,hx-2,hand-2,5,3,tone);box(c,hx-2,hand-2,2,1,ICE);
        }
        face(c,i,mood,animate && (now+i*801)%4100<105);
        if(mood<0){
            box(c,-2,-43,4,2,GOLD);box(c,-2,-40,4,2,GOLD);
        }else if(mood>0){
            int pulse=animate?(int)Math.round(Math.sin(now*.006+i)):0;
            if(mood>=2)star(c,0,-41+pulse,GOLD);
            else heart(c,0,-43+pulse);
            if(mood>=3){
                star(c,-15,-35-pulse,tone);
                star(c,15,-35+pulse,PINK);
            }
        }
        c.restoreToCount(save);
    }
}
