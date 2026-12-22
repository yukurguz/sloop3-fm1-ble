// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import static io.github.yukurguz.sloopprojects.Studio.*;

/** Equal-width attack columns allow selecting even very short notes. The
 * numerical controls next to this overview provide exact, accessible input. */
final class MelodyRoll extends View {
    private final Paint ink=new Paint();
    private final Runnable changed;
    private final int px,inset;
    private MelodyRange range;
    private boolean end,drag;
    MelodyRoll(Studio host,Runnable callback){
        super(host);changed=callback;px=Math.max(1,host.dp(1));inset=host.dp(11);
        ink.setTypeface(Studio.pixel(host));
        ink.setTextSize(host.dp(12));
        ink.setTextAlign(Paint.Align.CENTER);
        setBackground(host.frame(BG,DIM));
        setClickable(true);
    }
    void bind(MelodyRange value){
        range=value;
        setContentDescription("A "+(value.from+1)+" · B "+value.to);
        invalidate();
    }
    private int x(int index){
        return inset+Math.round((getWidth()-2*inset)*((float)index/range.size()));
    }
    @Override protected void onDraw(Canvas c){
        if(range==null || getWidth()<=2*inset)return;
        int h=getHeight(),left=x(range.from),right=x(range.to);
        ink.setColor(DIM);c.drawRect(left,px,Math.max(left+px,right),h-px,ink);
        int stride=Math.max(1,range.size()/(getWidth()-2*inset));
        int[][] rows=range.study.whole.steps;
        for(int i=0;i<rows.length;i+=stride){
            boolean selected=i>=range.from && i<range.to;
            int begin=x(i),width=Math.max(px,x(Math.min(rows.length,i+stride))-begin-px);
            int bits=rows[i][0];
            for(;bits!=0;bits&=bits-1){
                int key=Integer.numberOfTrailingZeros(bits);
                int y=inset+(26-key)*(h-2*inset)/27;
                ink.setColor(!selected?0xff746595:((rows[i][2]>>key)&1)==1?VIOLET:CYAN);
                c.drawRect(begin,y,begin+width,y+2*px,ink);
            }
        }
        handle(c,left,h,false);
        handle(c,right,h,true);
    }
    private void handle(Canvas c,int x,int h,boolean b){
        ink.setColor(b?PINK:MINT);
        int y=b?h-inset*3/2:0;
        c.drawRect(x-px,0,x+px,h,ink);
        c.drawRect(x-inset,y,x+inset,y+inset*3/2,ink);
        ink.setColor(DARK);c.drawText(b?"B":"A",x,y+inset*1.15f,ink);
    }
    @Override public boolean performClick(){super.performClick();return true;}
    @Override public boolean onTouchEvent(MotionEvent event){
        if(!isEnabled() || range==null || getWidth()<=2*inset)return false;
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            float at=event.getX();
            int left=x(range.from),right=x(range.to);
            end=right-left<2*inset?event.getY()>getHeight()*.5f:Math.abs(at-right)<Math.abs(at-left);
            getParent().requestDisallowInterceptTouchEvent(true);
            drag=true;
        }
        if(!drag)return false;
        if(action==MotionEvent.ACTION_MOVE || action==MotionEvent.ACTION_DOWN){
            int mark=Math.round(range.size()*(event.getX()-inset)/(getWidth()-2*inset));
            int a=end?range.from:Math.max(0,Math.min(range.to-1,mark));
            int b=end?Math.min(range.size(),Math.max(range.from+1,mark)):range.to;
            if(a!=range.from || b!=range.to){range.range(a,b);changed.run();}
        }
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL){
            drag=false;getParent().requestDisallowInterceptTouchEvent(false);
            if(action==MotionEvent.ACTION_UP)performClick();
        }
        return true;
    }
}
