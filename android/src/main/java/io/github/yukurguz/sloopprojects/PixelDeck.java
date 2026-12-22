// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

import static io.github.yukurguz.sloopprojects.Studio.*;

/** A small mechanical transport. Winding during capture follows committed PCM
 * frames, so a stalled source cannot leave the machine spinning indefinitely. */
final class PixelDeck extends View {
    static final int ROSE=0xffff79b5;
    private static final int BLACK=0xff0b0720,LILAC=0xffad77f4,PURPLE=0xff512f93,
            PLUM=0xff371e62,WINE=0xffa53680,HONEY=0xffff995e,AQUA=0xff298da2;
    private final Rect visible=new Rect();
    private final Paint pen=new Paint();
    private int captureFrame=-1;
    private long playingAt=-1;
    private boolean shown,queued;
    private final Runnable spin=()->{
        queued=false;
        if(playingAt>=0 && canAnimate())invalidate();
    };

    PixelDeck(Context context){
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void recording(long millis){
        int frame=millis<0?-1:(int)(millis/72);
        if(frame==captureFrame)return;
        boolean changed=(frame<0)!=(captureFrame<0);
        captureFrame=frame;
        if(changed || canAnimate())invalidate();
    }
    void playback(boolean on){
        playingAt=on?SystemClock.uptimeMillis():-1;
        if(!on)cancelSpin();
        invalidate();
    }
    private void cancelSpin(){
        removeCallbacks(spin);queued=false;
    }
    @Override protected void onDetachedFromWindow(){
        cancelSpin();super.onDetachedFromWindow();
    }
    @Override public void onVisibilityAggregated(boolean shown){
        super.onVisibilityAggregated(shown);
        this.shown=shown;
        if(shown)invalidate();else cancelSpin();
    }
    private boolean canAnimate(){
        return shown && isAttachedToWindow() && getWindowVisibility()==VISIBLE &&
                ValueAnimator.areAnimatorsEnabled() && getLocalVisibleRect(visible);
    }
    void scrolled(){if(playingAt>=0 || captureFrame>=0)invalidate();}
    private void r(Canvas canvas,int x,int y,int w,int h,int tint){
        pen.setColor(tint);canvas.drawRect(x,y,x+w,y+h,pen);
    }
    private void disc(Canvas c,int x,int y,int radius,int color){
        for(int row=-radius;row<=radius;row++){
            int reach=(int)Math.sqrt(radius*radius+radius/2.0-row*row);
            r(c,x-reach,y+row,1+2*reach,1,color);
        }
    }
    private void sparkle(Canvas c,int x,int y,int color,int phase){
        int radius=phase%12<3?2:phase%12<9?1:0;
        r(c,x-radius,y,2*radius+1,1,color);
        r(c,x,y-radius,1,2*radius+1,color);
        if(radius>0)r(c,x,y,1,1,INK);
    }
    private void spool(Canvas c,int center,int frame,int color){
        int y=19;
        disc(c,center,y,9,BLACK);disc(c,center,y,8,PURPLE);
        disc(c,center,y,7,BLACK);disc(c,center,y,6,color);
        disc(c,center,y,4,PLUM);disc(c,center,y,2,INK);disc(c,center,y,1,BLACK);
        for(int i=0;i<5;i++){
            double a=(frame%48)*Math.PI/24+i*(Math.PI*2/5);
            int x=center+(int)Math.round(4.6*Math.cos(a));
            int py=y+(int)Math.round(4.6*Math.sin(a));
            r(c,x-1,py-1,2,2,BLACK);
            if(i==0)r(c,x+1,py-1,1,2,INK);
        }
        r(c,center-3,11,6,1,color);
    }
    @Override protected void onDraw(Canvas c){
        boolean animating=(captureFrame>=0 || playingAt>=0) && canAnimate();
        int phase=!animating?0:captureFrame>=0?captureFrame:(int)((SystemClock.uptimeMillis()-playingAt)/72);
        float scale=Math.min(getWidth()/80f,getHeight()/42f);
        if(scale<=0)return;
        int save=c.save();
        c.translate(Math.round((getWidth()-80*scale)*.5f),Math.round((getHeight()-42*scale)*.5f));
        c.scale(scale,scale);
        // Translucent grape shell, stepped corners and two tape guides.
        r(c,9,5,62,32,BLACK);r(c,11,3,58,36,BLACK);r(c,13,2,54,38,BLACK);
        r(c,10,6,60,29,PURPLE);r(c,12,4,56,33,LILAC);
        r(c,13,3,54,1,INK);r(c,14,5,52,31,PURPLE);
        r(c,11,7,1,25,VIOLET);r(c,68,6,1,28,PLUM);
        r(c,13,34,54,3,PLUM);r(c,13,36,54,1,WINE);
        r(c,15,6,50,23,WINE);r(c,14,7,52,20,ROSE);
        r(c,14,9,52,4,GOLD);r(c,14,13,52,3,HONEY);r(c,14,16,52,3,WINE);
        r(c,14,19,52,7,AQUA);r(c,15,25,50,3,MINT);
        r(c,15,28,50,1,VIOLET);
        // A miniature night sky in the magnetic tape window.
        r(c,18,13,44,12,BLACK);r(c,32,11,16,15,BLACK);
        r(c,33,12,14,13,PLUM);r(c,34,13,12,11,BLACK);
        disc(c,39,18,4,GOLD);disc(c,41,16,4,BLACK);
        sparkle(c,43,17,MINT,phase+3);sparkle(c,36,14,VIOLET,phase+7);
        r(c,36,23,8,1,captureFrame>=0?ROSE:playingAt>=0?MINT:PURPLE);
        spool(c,24,phase,MINT);spool(c,56,phase+9,ROSE);
        // Sloped front lip and the pair of pressure rollers.
        for(int i=0;i<4;i++){
            r(c,24-i,30+2*i,32+2*i,2,BLACK);
            r(c,25-i,30+2*i,30+2*i,2,i==0?VIOLET:PLUM);
        }
        r(c,25,37,30,1,PURPLE);r(c,32,34,16,2,BLACK);
        for(int x=34;x<=46;x+=3)r(c,x,34,1,2,LILAC);
        for(int x=28;x<=52;x+=24){disc(c,x,34,2,BLACK);r(c,x-1,33,2,2,GOLD);}
        for(int x=12;x<=67;x+=55){
            for(int y=6;y<=33;y+=27){
                r(c,x-1,y-1,3,3,PLUM);r(c,x,y,1,1,INK);
            }
        }
        for(int x=34;x<48;x+=3)r(c,x,7,2,1,PLUM);
        sparkle(c,7,10,GOLD,phase);sparkle(c,71,7,MINT,phase+2);
        sparkle(c,4,24,ROSE,phase+4);sparkle(c,75,18,VIOLET,phase+6);
        sparkle(c,72,33,GOLD,phase+1);sparkle(c,8,36,MINT,phase+8);
        c.restoreToCount(save);
        if(animating && playingAt>=0 && !queued)queued=postDelayed(spin,72);
    }

    static final int REC=1,STOP=2,PLAY=3,EJECT=4,TAPE=5;
    static Drawable glyph(int kind,int color,int size){
        Drawable sprite=new Drawable(){
            final Paint paint=new Paint();
            private void block(Canvas c,int x,int y,int w,int h,int tint){
                paint.setColor(tint);c.drawRect(x,y,x+w,y+h,paint);
            }
            @Override public void draw(Canvas c){
                Rect b=getBounds();int save=c.save();c.translate(b.left,b.top);
                c.scale(b.width()/16f,b.height()/16f);
                if(kind==STOP){
                    block(c,2,2,12,12,color);block(c,4,3,8,1,0x60ffffff);
                }else if(kind==REC){
                    block(c,5,1,6,14,color);block(c,3,2,10,12,color);
                    block(c,2,3,12,10,color);block(c,1,5,14,6,color);block(c,4,4,3,2,INK);
                }else if(kind==PLAY){
                    for(int i=0;i<6;i++)block(c,3+i*2,2+i,2,12-i*2,color);
                }else if(kind==EJECT){
                    block(c,7,1,2,10,color);
                    for(int i=1;i<5;i++)block(c,7-i,1+i,2+2*i,2,color);
                    block(c,1,10,2,4,color);block(c,13,10,2,4,color);block(c,3,13,10,2,color);
                }else{
                    block(c,0,3,16,10,PURPLE);block(c,1,2,14,11,color);
                    block(c,1,4,14,2,ROSE);block(c,2,5,12,5,BLACK);
                    block(c,3,6,3,3,MINT);block(c,10,6,3,3,GOLD);
                    block(c,4,11,8,2,PLUM);block(c,6,11,4,1,LILAC);
                }
                c.restoreToCount(save);
            }
            @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
            @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
            @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        };
        sprite.setBounds(0,0,size,size);return sprite;
    }
    /** Bevels drawn with square pixels. The center stays dark under the text. */
    static Drawable chassis(float density,boolean full){
        int p=Math.max(1,Math.round(density*(full?2:1.5f)));
        return new Drawable(){
            private final Paint brush=new Paint();
            private void plate(Canvas c,int inset,int color){
                Rect b=getBounds();int d=inset*p;
                int l=b.left+d,t=b.top+d,r=b.right-d,bot=b.bottom-d;
                brush.setColor(color);
                c.drawRect(l+3*p,t,r-3*p,bot,brush);
                c.drawRect(l+p,t+p,r-p,bot-p,brush);
                c.drawRect(l,t+3*p,r,bot-3*p,brush);
            }
            @Override public void draw(Canvas c){
                Rect b=getBounds();
                plate(c,0,full?0xffa16ee9:0xff55427e);
                plate(c,1,full?0xff452774:PANEL);
                if(!full)return;
                plate(c,3,0xff261947);
                brush.setColor(0xff6849a6);
                c.drawRect(b.left+5*p,b.top+2*p,b.right-5*p,b.top+3*p,brush);
                for(int i=0;i<2;i++){
                    int x=i==0?b.left+3*p:b.right-5*p;
                    for(int j=0;j<2;j++){
                        int y=j==0?b.top+3*p:b.bottom-5*p;
                        brush.setColor(BLACK);c.drawRect(x,y,x+2*p,y+2*p,brush);
                        brush.setColor(VIOLET);c.drawRect(x,y,x+p,y+p,brush);
                    }
                }
            }
            @Override public void setAlpha(int a){brush.setAlpha(a);}
            @Override public void setColorFilter(ColorFilter f){brush.setColorFilter(f);}
            @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        };
    }
}
