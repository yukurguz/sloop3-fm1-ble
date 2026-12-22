// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;

/** Course artwork. Only light around the instrument moves, never its controls. */
final class SloopConsole extends View {
    private static final int W=112,H=80,NIGHT=0xff100b22,CREAM=0xfffff4de,
            JADE=0xff64ffda,PINK=0xffff79b5,BLUE=0xff61cfff,LILAC=0xffc1a1ff,GOLD=0xffffcf67;
    private static final int[] AURA={PINK,GOLD,JADE,BLUE,0xff9464ff};
    private static final int[] BOB={0,0,0,1,1,1,1,1,0,0,0,-1,-1,-1,-1,-1};
    private final Paint pen=new Paint(0);
    private final Rect visible=new Rect();
    private final Bitmap instrument=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
    private boolean pending;
    private final Runnable glimmer=()->{pending=false;invalidate();};

    public SloopConsole(Context context){
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        instrument.setDensity(Bitmap.DENSITY_NONE);
        drawConsole(new Canvas(instrument));
    }
    private void box(Canvas c,int color,int x,int y,int w,int h){
        pen.setColor(color);
        c.drawRect(x,y,x+w,y+h,pen);
    }
    private void bevel(Canvas c,int color,int x,int y,int w,int h,int cut){
        box(c,color,x+cut,y,w-2*cut,h);
        for(int n=0;n<cut;n++){
            int left=cut-n;
            box(c,color,x+n,y+left,1,h-left*2);
            box(c,color,x+w-1-n,y+left,1,h-left*2);
        }
    }
    private void dial(Canvas c,int x,int y,int size,int tint,boolean right){
        bevel(c,NIGHT,x,y+1,size,size+2,2);
        bevel(c,tint,x,y,size,size,2);
        bevel(c,0xff241945,x+1,y+1,size-2,size-2,1);
        box(c,0xff504184,x+2,y+1,size-4,2);
        box(c,tint,x+(right?size-4:2),y+2,2,2);
        box(c,CREAM,x+(right?size-3:2),y+1,1,1);
    }
    private void pad(Canvas c,int x,int y,boolean upper){
        bevel(c,upper?0xff665584:0xff8c739d,x,y,5,10,1);
        box(c,0xff302543,x+1,y+1,3,8);
        box(c,upper?LILAC:CREAM,x+2,y+2,1,5);
    }
    private void drawConsole(Canvas c){
        // Stepped violet case, anodised rim and a recessed keybed.
        bevel(c,NIGHT,3,15,106,56,4);
        bevel(c,0xff482171,4,15,104,55,3);
        bevel(c,0xffb460ff,4,14,104,53,3);
        bevel(c,0xff3b2a62,5,15,102,51,2);
        box(c,0xff574684,7,16,98,3);
        box(c,CREAM,9,14,29,1);
        box(c,LILAC,39,14,10,1);
        box(c,PINK,75,14,29,1);
        box(c,0xff85659d,5,20,1,17);
        box(c,0xff281739,106,21,1,41);
        for(int i=0;i<3;i++)dial(c,8+9*i,20,7,i==1?BLUE:LILAC,i==2);
        for(int i=0;i<4;i++)dial(c,61+11*i,18,9,AURA[i],(i&1)==0);
        // Engraved FM-1 badge. No mock levels or animated playback indicators.
        bevel(c,0xff9171c0,36,18,23,13,1);
        bevel(c,NIGHT,36,17,23,13,1);
        box(c,0xff133246,37,18,21,11);
        box(c,0xff225367,37,18,21,1);
        int[] badge={0b11110100010000010,0b10000110110000110,0b11100101010111010,
                0b10000100010000010,0b10000100010000111};
        for(int y=0;y<5;y++)for(int x=0;x<17;x++)if((badge[y]&(1<<(16-x)))!=0)
            box(c,JADE,39+x,21+y,1,1);
        box(c,0xff24183a,7,32,98,8);
        for(int n=0;n<14;n++){
            int x=8+n*7;
            int cap=n==13?PINK:n==12?JADE:n<2?LILAC:0xff8d80b4;
            bevel(c,NIGHT,x,33,6,6,1);
            bevel(c,cap,x,33,6,4,1);
            box(c,0xff423461,x+2,34,2,1);
        }
        box(c,NIGHT,7,41,98,24);
        for(int i=0;i<TrainerLayout.WHITE.length;i++){
            int x=8+i*6;
            pad(c,x,54,false);
            if(TrainerLayout.sharpAfter(i))pad(c,x+3,42,true);
        }
        box(c,0xff5c3a82,7,66,97,1);
        for(int i=0;i<5;i++)box(c,AURA[i],37+i*8,67,7,1);
        for(int x=9;x<100;x+=86)for(int n=0;n<3;n++)box(c,NIGHT,x+2*n,67,1,2);
    }
    private void sparkle(Canvas c,int x,int y,int tint,int phase){
        int r=(phase&15)/4;
        if(r>0){
            box(c,tint,x-r,y,1+r*2,1);
            box(c,tint,x,y-r,1,1+r*2);
        }
        box(c,CREAM,x,y,1,1);
    }
    @Override protected void onDraw(Canvas c){
        float scale=Math.min(getWidth()/(float)W,getHeight()/(float)H);
        boolean animate=ValueAnimator.areAnimatorsEnabled() && hasWindowFocus() && getLocalVisibleRect(visible);
        int frame=animate?(int)(SystemClock.uptimeMillis()/150)&31:0;
        c.save();
        c.translate(Math.round((getWidth()-W*scale)/2),Math.round((getHeight()-H*scale)/2));
        c.scale(scale,scale);
        for(int step=0;step<28;step++){
            int bend=Math.max(0,Math.abs(2*step-27)-4);
            int y=3+bend*bend/25;
            for(int i=0;i<AURA.length;i++)box(c,AURA[i],step*4,y+i*2,4,2);
            if(((step+frame)&15)==0)box(c,CREAM,step*4,y,3,1);
        }
        box(c,0x720d0826,18,73,76,3);
        box(c,0x4da14bff,30,76,52,1);
        pen.setColor(0xffffffff);
        c.drawBitmap(instrument,0,BOB[frame&15],pen);
        sparkle(c,10,11,GOLD,frame+14);
        sparkle(c,96,6,JADE,frame+5);
        sparkle(c,104,15,CREAM,frame+11);
        sparkle(c,2,49,BLUE,frame+1);
        sparkle(c,109,29,LILAC,frame+10);
        sparkle(c,89,73,PINK,frame+7);
        sparkle(c,23,70,JADE,frame+13);
        c.restore();
        if(animate && !pending)pending=postDelayed(glimmer,150);
    }
    @Override protected void onDetachedFromWindow(){
        removeCallbacks(glimmer);pending=false;
        super.onDetachedFromWindow();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)invalidate();
    }
}
