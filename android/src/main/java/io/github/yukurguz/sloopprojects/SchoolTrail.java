// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;
import static io.github.yukurguz.sloopprojects.Studio.*;

/** A tiny musical score. Every crystal is an actual stage, from left to right. */
final class SchoolTrail extends View {
    private static final int[] NOTES={0,1,2,1,0,-1,-2,-2,-1,0,1,2,2,1,0,-1,-2,-3,-2,-1,0,
            0,1,1,2,2,1,0,-1,-2,-1,0,0,1,2,1,0,-1,-1,0,1,2};
    private final SchoolMap map;
    private final Paint brush=new Paint();
    SchoolTrail(Context context,SchoolMap m){
        super(context);map=m;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    private void block(Canvas c,int x,int y,int w,int h,int ink){
        brush.setColor(ink);c.drawRect(x,y,x+w,y+h,brush);
    }
    @Override protected void onDraw(Canvas c){
        int w=getWidth(),h=getHeight();
        int u=Math.max(1,Math.min(w/(NOTES.length*4),h/25));
        if(h<12 || w<NOTES.length*2 || map.next==null)return;
        boolean motion=isShown() && getWindowVisibility()==VISIBLE && ValueAnimator.areAnimatorsEnabled();
        int clock=motion?(int)(SystemClock.uptimeMillis()/180):1;
        int center=h/2+u;
        block(c,0,0,w,h,DARK);
        for(int i=0;i<31;i++){
            int x=(i*103+13)%139*w/139,y=(i*13+3)%23*h/23;
            block(c,x,y,u,u,(clock+i)%13==0?GOLD:LINE);
        }
        int beforeY=center,beforeX=0;
        for(int i=0;i<NOTES.length;i++){
            SchoolMap.Stage stage=map.stages.get(i);
            int x=(2*i+1)*(w-6*u)/(2*NOTES.length)+3*u;
            int y=center-NOTES[i]*2*u;
            boolean active=map.next.stage==i;
            boolean locked=map.byLevel && stage.need>map.points && stage.completed==0;
            int ink=stage.complete()?MINT:stage.completed>0?CYAN:locked?LINE:VIOLET;
            int pad=Math.max(1,u/2);
            block(c,beforeX,beforeY,x-beforeX,pad,LINE);
            block(c,x,Math.min(beforeY,y),pad,Math.abs(beforeY-y),LINE);
            block(c,x,y+u,pad,Math.max(0,h-y-u),PANEL);
            block(c,x-u,y-u,2*u,2*u,active?GOLD:ink);
            if(stage.complete())block(c,x-u,y-u,u,u,INK);
            if(active){
                int a=y-5*u-((clock&3)==0?u:0);
                block(c,x-3*u,a-2*u,6*u,u,PINK);
                block(c,x-2*u,a-u,4*u,u,GOLD);
                block(c,x-u,a,2*u,u,INK);
                block(c,x-2*u,y-u,4*u,2*u,GOLD);
                block(c,x-u,y-2*u,2*u,4*u,INK);
            }
            beforeX=x;beforeY=y;
        }
        if(motion)postInvalidateDelayed(180);
    }
}
