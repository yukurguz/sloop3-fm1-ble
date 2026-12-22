// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.content.Context;
import android.os.SystemClock;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import static io.github.yukurguz.sloopprojects.TrainerLayout.*;

/** Two staggered rows of FM-1 pads, with a lamp and pitch on each pad. */
final class TrainerKeys extends View {
    interface Listener {void change(int key,boolean down);}
    static final int TARGET=0xff64ffda, LATER=0xffc1a1ff, HIT=0xff7bed94, MISS=0xffff837e, HOLD=0xffffcf67;
    private static final int INK=0xff100b22;
    private Listener listener;
    private final Paint paint=new Paint(0);
    private final long[] strike=new long[27];
    private boolean pending;
    private boolean english;
    private final Runnable reflect=()->{pending=false;invalidate();};
    private final float d;
    private final String[] keys=new String[27];
    private int base=-1,now,next,held,wrong,hold,pressed;

    public TrainerKeys(Context context){
        super(context);
        d=getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }
    void onKey(Listener input){listener=input;setClickable(true);}
    void english(boolean en){english=en;}
    void display(int root,int current,int following,int active,int error,int sustained){
        if(root==base && now==current && next==following && held==active && wrong==error && hold==sustained)return;
        if(base!=root)for(int i=0;i<keys.length;i++)keys[i]=legend(root,i);
        for(int bits=(active&~held)&0x7ffffff;bits!=0;bits&=bits-1)
            strike[Integer.numberOfTrailingZeros(bits)]=SystemClock.uptimeMillis();
        base=root;now=current;next=following;held=active;wrong=error;hold=sustained;
        String label=getContext().getString(listener==null?R.string.trainer_keys_radio:R.string.trainer_keys_screen);
        if(english)label=listener==null?"FM-1 keyboard":"On-screen keyboard";
        if(current!=0)label=english?label+", play "+names(root,current):
                getContext().getString(R.string.trainer_keys_prompt,label,names(root,current));
        if(active!=0)label=english?label+", held "+names(root,active):
                getContext().getString(R.string.trainer_keys_held,label,names(root,active));
        setContentDescription(label);
        invalidate();
    }
    // Draw accidentals and octave markers on the same pixel grid as the LEDs.
    private static final int[][] GLYPHS={
        {14,17,19,21,25,17,14},{4,12,4,4,4,4,14},{14,17,1,6,8,16,31},{30,1,1,14,1,1,30},
        {2,6,10,18,31,2,2},{31,16,16,30,1,1,30},{6,8,16,30,17,17,14},{31,1,2,4,8,8,8},
        {14,17,17,14,17,17,14},{14,17,17,15,1,2,12},
        {14,17,17,31,17,17,17},{30,17,17,30,17,17,30},{15,16,16,16,16,16,15},
        {30,17,17,17,17,17,30},{31,16,16,30,16,16,31},{31,16,16,30,16,16,16},
        {15,16,16,23,17,17,15},{10,10,31,10,31,10,10},{0,0,0,31,0,0,0}
    };
    private static final String LEGEND="0123456789ABCDEFG♯-";
    private static final int[] ERROR={99,119,62,28,62,119,99}, TIE={54,54,54,54,54,54,54},
            CHECK={0,3,7,78,124,56,16}, CRYSTAL={8,28,62,127,62,28,8},
            OUTLINE={8,20,34,65,34,20,8};
    private void fill(Canvas c,int color,int x,int y,int right,int bottom){
        paint.setColor(color);
        c.drawRect(x,y,right,bottom,paint);
    }
    private void plate(Canvas c,int color,int x,int y,int right,int bottom,int p){
        fill(c,color,x+p,y,right-p,bottom);
        fill(c,color,x,y+p,x+p,bottom-p);
        fill(c,color,right-p,y+p,right,bottom-p);
    }
    private void glyph(Canvas c,int[] rows,int cols,int x,int y,float step,int dy,int color){
        paint.setColor(color);
        for(int j=0;j<7;j++){
            int bits=rows[j];
            for(int k=0;k<cols;){
                if((bits&(1<<(cols-1-k)))==0){k++;continue;}
                int from=k++;
                while(k<cols && (bits&(1<<(cols-1-k)))!=0)k++;
                c.drawRect(x+Math.round(from*step),y+j*dy,
                    x+Math.round(k*step),y+(j+1)*dy,paint);
            }
        }
    }
    private void caption(Canvas c,String label,int cx,int cy,int width,int height,int color){
        int cells=label.length()*6-1;
        int size=Math.max(1,Math.round(Math.min(1.95f*d,height/34f)));
        float step=Math.min(size,width/(float)cells);
        int x=cx-Math.round(cells*step*.5f),y=cy-7*size/2;
        for(int i=0;i<label.length();i++){
            int letter=LEGEND.indexOf(label.charAt(i));
            if(letter>=0)glyph(c,GLYPHS[letter],5,x+Math.round(6*i*step),y,step,size,color);
        }
    }
    // Three corner steps give the rubber cap and its front bevel the same
    // silhouette at portrait and landscape sizes. All coordinates are pixels.
    private void cap(Canvas c,int color,int l,int top,int r,int b,int p){
        fill(c,color,l+3*p,top,r-3*p,b);
        fill(c,color,l+p,top+p,l+3*p,b-p);
        fill(c,color,r-3*p,top+p,r-p,b-p);
        fill(c,color,l,top+3*p,l+p,b-3*p);
        fill(c,color,r-p,top+3*p,r,b-3*p);
    }
    private static final int[] RIM={0xff8b6ad4,0xff625082,0xff514165,0xff54405f,
                                    0xff734661,0xff9c586e,0xffe58582,0xffa55877};
    @Override protected void onDraw(Canvas c){
        if(base<0)return;
        int width=getWidth(),height=getHeight(),mid=Math.round(height*ROW_SPLIT);
        float w=width/(float)WHITE.length;
        if(w<12 || mid<28)return;
        int p=Math.max(1,Math.round(Math.min(Math.min(1.4f*d,w/15f),mid/36f)));
        c.drawColor(INK);
        // Recessed keybed in the two-colour anodised rim of the instrument.
        for(int i=0;i<RIM.length;i++){
            int x=i*width/RIM.length,r=(i+1)*width/RIM.length;
            fill(c,RIM[i],x,0,r,p);
            fill(c,0xff32233f,x,p,r,2*p);
            fill(c,RIM[i],x,height-2*p,r,height-p);
        }
        fill(c,0xff1e182f,0,2*p,width,height-2*p);
        long t=held!=0 && isShown() && hasWindowFocus() && ValueAnimator.areAnimatorsEnabled()
                ?SystemClock.uptimeMillis():-1;
        for(int i=0;i<WHITE.length;i++){
            pad(c,WHITE[i],Math.round(i*w),mid,Math.round((i+1)*w),height-2*p,p,false,t);
            if(sharpAfter(i)){
                pad(c,WHITE[i]+1,Math.round((i+.5f)*w),2*p,Math.round((i+1.5f)*w),mid,p,true,t);
            }else if(i<WHITE.length-1){
                // The small recessed screw between groups is not playable.
                int x=Math.round((i+1)*w),y=mid/2;
                plate(c,0xff53445d,x-3*p,y-3*p,x+3*p,y+4*p,p);
                plate(c,INK,x-3*p,y-3*p,x+3*p,y+3*p,p);
                fill(c,0xff665776,x-2*p,y-p,x+2*p,y);
            }
        }
    }
    private void pad(Canvas c,int index,int left,int top,int right,int bottom,int p,boolean upper,long t){
        int bit=1<<index;
        boolean down=(held&bit)!=0,bad=(wrong&bit)!=0,
                required=(now&bit)!=0,sustain=(hold&bit)!=0,later=(next&bit)!=0;
        int[] mark=bad?ERROR:sustain?TIE:down?CHECK:required?CRYSTAL:later?OUTLINE:null;
        int tone=bad?MISS:sustain?HOLD:down?HIT:required?TARGET:LATER;
        boolean bright=mark!=null && (bad || sustain || down || required);
        int l=left+p,r=right-p,cx=(left+right)/2;
        int y=top+(down?4:1)*p,b=bottom-(down?2:4)*p,h=b-y;
        int face=bright?tone:later?0xff51367d:upper?0xff272137:0xff383044;
        int edge=mark!=null?tone:upper?0xff564a6d:0xff6e607e;
        cap(c,0xff0c0817,l-p,top,r+p,bottom,p);
        cap(c,mark==null?0xff20172f:0xff332744,l,y,r,bottom-p,p);
        cap(c,edge,l,y,r,b,p);
        cap(c,face,l+p,y+p,r-p,b-p,p);
        fill(c,0x55ffffff,l+3*p,y,r-3*p,y+p);
        fill(c,0x400a081b,r-p,y+3*p,r,b-3*p);
        fill(c,0x660a081b,l+3*p,b-p,r-3*p,b);
        int lampTop=y+Math.round(h*.14f),lampEnd=y+Math.round(h*.57f);
        int radius=Math.max(p,Math.min((r-l)/9,Math.round(1.8f*d)));
        int lamp=bright?0xff163238:later?0xffe1cfff:upper?0xffc4b4db:0xffffeee5;
        // The FM-1's vertical diffuser also carries the cue shape, so colour
        // isn't the only way to tell a hold from a new note or a missed one.
        plate(c,bright?0x2c000000:0x20fff0ff,cx-radius-p,lampTop-p,cx+radius+p,lampEnd+p,p);
        plate(c,lamp,cx-radius,lampTop,cx+radius,lampEnd,Math.min(p,radius-1));
        if(mark!=null){
            int u=Math.max(1,Math.min(Math.round(1.5f*d),Math.min((r-l)/11,h/26)));
            int cy=(lampTop+lampEnd)/2;
            plate(c,face,cx-5*u,cy-5*u,cx+5*u,cy+5*u,u);
            glyph(c,mark,7,cx-7*u/2,cy-7*u/2,u,u,bright?INK:lamp);
        }
        if(down && t>=0 && t-strike[index]<375){
            int phase=(int)((t-strike[index])/125);
            int glint=lampEnd-Math.round((lampEnd-lampTop)*phase*.45f);
            fill(c,0x88ffffff,l+2*p,glint-p,r-2*p,glint);
            if(!pending)pending=postDelayed(reflect,125);
        }
        // Leave breathing room on both sides of two-character legends
        // (F♯, C4) even on the narrowest portrait screen.
        int captionWidth=Math.round((right-left)*.66f);
        caption(c,keys[index],cx,y+Math.round(h*.77f),captionWidth,h,bright?INK:0xfffff4e9);
    }
    private void setPressedKeys(int mask){
        int off=pressed & ~mask,on=mask & ~pressed;
        pressed=mask;
        // Drop outgoing notes first so a slide doesn't briefly become a chord.
        while(off!=0){listener.change(Integer.numberOfTrailingZeros(off),false);off&=off-1;}
        while(on!=0){listener.change(Integer.numberOfTrailingZeros(on),true);on&=on-1;}
    }
    void release(){setPressedKeys(0);}
    @Override protected void onDetachedFromWindow(){
        removeCallbacks(reflect);pending=false;
        release();super.onDetachedFromWindow();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);if(!focused)release();
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        if(listener==null || !isEnabled())return false;
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN)getParent().requestDisallowInterceptTouchEvent(true);
        if(action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_UP){
            release();if(action==MotionEvent.ACTION_UP)performClick();
            return true;
        }
        int mask=0;
        for(int i=0;i<e.getPointerCount();i++){
            if(action==MotionEvent.ACTION_POINTER_UP && i==e.getActionIndex())continue;
            int n=hit(e.getX(i),e.getY(i),getWidth(),getHeight());
            if(n>=0)mask|=1<<n;
        }
        // Multiple fingers on one physical key share a single note-on/off.
        setPressedKeys(mask);
        return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
}
