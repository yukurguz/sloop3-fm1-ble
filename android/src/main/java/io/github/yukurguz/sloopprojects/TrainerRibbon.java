// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import static io.github.yukurguz.sloopprojects.Studio.*;

/** A horizontally scrollable, pitch-accurate roll. Gestures affect the view
 * only. The player and the performance judge own their respective clocks. */
final class TrainerRibbon extends View {
    private final RibbonModel map;
    private final float density;
    private final boolean en;
    private final Paint pen=new Paint();
    private final int slop,px;
    private final ScaleGestureDetector pinch;
    private int current=-1,zoom=RibbonModel.NORMAL;
    private boolean preview,drag;
    private String label="";
    private long started;
    private double origin=Double.NaN;
    private float downX,previousX,factor;
    private final Runnable animate=()->{queued=false;invalidate();};
    private boolean queued;
    TrainerRibbon(TrainerActivity a,Lesson item){
        super(a);
        en=a.english();density=a.density();
        px=Math.max(1,a.dp(1));
        map=new RibbonModel(item,a.study(),a.fragmentStart());
        pen.setTypeface(Studio.pixel(a));
        pen.setTextSize(12*density);
        slop=ViewConfiguration.get(a).getScaledTouchSlop();
        pinch=new ScaleGestureDetector(a,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            @Override public boolean onScaleBegin(ScaleGestureDetector detector){
                drag=true;factor=1;return true;
            }
            @Override public boolean onScale(ScaleGestureDetector detector){
                factor*=detector.getScaleFactor();
                if(factor<.80f || factor>1.25f){
                    int level=Math.max(0,Math.min(RibbonModel.ZOOM.length-1,zoom+(factor>1?1:-1)));
                    double focus=detector.getFocusX();
                    double anchored=left()+focus/spacing();
                    zoom=level;
                    origin=map.bound(anchored-focus/spacing(),lead()/spacing());
                    factor=1;invalidate();
                }
                return true;
            }
        });
        setClickable(true);setFocusable(true);
        setTooltipText(en?"Tap to zoom • Swipe to pan • Tap to follow":
                "Касание меняет масштаб. Проведи для прокрутки и коснись для возврата.");
    }
    void move(int index,boolean demo){
        if(current==index && preview==demo)return;
        current=Math.max(0,Math.min(index,map.notes.length));preview=demo;
        started=SystemClock.uptimeMillis();origin=Double.NaN;
        if(current<map.notes.length){
            long at=Math.round(map.beat[current]*12);
            int[] row=map.notes[current];
            long seconds=map.ms[current]/1000;
            label=(en?"Bar ":"Такт ")+(at/48+1)+"."+(at/12%4+1)+"   ·   "+
                    (seconds/60)+(seconds%60<10?":0":":")+(seconds%60)+"   ·   "+
                    row[1]+(en?" ms":" мс");
            setContentDescription((en?"4/4 grid. ":"Сетка 4/4. ")+label+
                    (en?". Tap to zoom. Swipe to pan.":". Коснись для масштаба. Проведи для прокрутки."));
        }
        invalidate();
    }
    private float spacing(){return density*36*RibbonModel.ZOOM[zoom];}
    private float lead(){return Math.min(getWidth()*.22f,72*density);}
    private long elapsed(){return Math.max(0,SystemClock.uptimeMillis()-started);}
    private double position(){
        if(!ValueAnimator.areAnimatorsEnabled())return map.beat[current];
        return map.position(current,preview,elapsed());
    }
    private double left(){return Double.isNaN(origin)?position()-lead()/spacing():origin;}
    @Override public boolean performClick(){
        if(Double.isNaN(origin))zoom=(zoom+1)%RibbonModel.ZOOM.length;
        else origin=Double.NaN;
        invalidate();
        return super.performClick();
    }
    @Override public boolean onTouchEvent(MotionEvent event){
        if(current<0 || map.notes.length==0)return false;
        pinch.onTouchEvent(event);
        float x=event.getX();
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                downX=previousX=x;drag=false;break;
            case MotionEvent.ACTION_POINTER_DOWN:
                drag=true;break;
            case MotionEvent.ACTION_POINTER_UP:
                previousX=event.getX(event.getActionIndex()==0?1:0);break;
            case MotionEvent.ACTION_MOVE:
                if(event.getPointerCount()==1 && (drag || Math.abs(x-downX)>slop)){
                    drag=true;
                    origin=map.bound(left()+(previousX-x)/spacing(),lead()/spacing());
                    previousX=x;invalidate();
                }
                break;
            case MotionEvent.ACTION_UP:
                if(!drag)performClick();
                break;
        }
        return true;
    }
    private void box(Canvas c,int x,int y,int width,int height,int rgb){
        pen.setColor(rgb);c.drawRect(x,y,x+width,y+height,pen);
    }
    @Override protected void onDraw(Canvas c){
        if(current<0 || map.notes.length==0)return;
        int w=getWidth(),h=getHeight(),top=Math.round(20*density),bottom=h-3*px;
        if(w<=0 || bottom-top<2)return;
        boolean follow=Double.isNaN(origin);
        double pos=position(),left=follow?pos-lead()/spacing():origin;
        float unit=spacing();
        double right=left+w/unit;
        c.drawColor(0xf116102c);
        int title=Math.round(14*density),pad=9*px;
        String zoomLabel=follow?LEVELS[zoom]:en?"Follow":"К ноте";
        int end=w-pad-Math.round(pen.measureText(zoomLabel));
        pen.setColor(follow?VIOLET:GOLD);c.drawText(zoomLabel,end,title,pen);
        pen.setColor(SUB);
        if(pen.measureText(label)+2*pad<end)c.drawText(label,pad,title,pen);
        box(c,0,top-px,w,px,LINE);
        box(c,0,bottom,w,px,LINE);
        int subdivisions=RibbonModel.divisions(unit/density);
        double delta=subdivisions==0?4:1d/subdivisions;
        for(double at=Math.max(0,Math.ceil(left/delta)*delta);at<=right;at+=delta){
            int x=(int)Math.round((at-left)*unit);
            boolean bar=at%4==0,quarter=at%1==0;
            int length=quarter?bottom-top:3*px;
            box(c,x,bottom-length,px,length,bar?0xff8463ad:quarter?0xff4a3961:0xff614b83);
            if(bar)box(c,x,top,4*px,2*px,VIOLET);
        }
        int marker=(int)Math.round((pos-left)*unit);
        if(marker>=0 && marker<w){
            box(c,marker-px,top,px,bottom-top,GOLD);
            box(c,marker-2*px,top,4*px,2*px,GOLD);
        }
        int height=bottom-top-4*px;
        int dot=Math.max(1,Math.min(5*px,height/Math.max(5,map.high-map.low+1)));
        for(int i=map.first(left);i<map.notes.length && map.beat[i]<right;i++){
            int x=(int)Math.round((map.beat[i]-left)*unit);
            int[] step=map.notes[i];
            for(int mask=step[0];mask!=0;mask&=mask-1){
                int bit=Integer.lowestOneBit(mask);
                int y=top+2*px+map.y(Integer.numberOfTrailingZeros(bit),height)-dot/2;
                boolean tied=(step[2]&bit)!=0;
                boolean carries=i+1<map.notes.length && (map.notes[i+1][2]&bit)!=0;
                int stop=(int)Math.round((map.end(i,bit)-left)*unit);
                int length=Math.max(1,stop-x-(carries?0:px));
                int color=i<current?0xff409d96:i==current?(preview?CYAN:tied?GOLD:MINT):VIOLET;
                box(c,x,y,length,dot,color);
                if(length>=3*px && dot>=2*px)box(c,x,y,length,px,0x55ffffff);
                if(!tied && length>=2*px)box(c,x,y,px,dot,i==current?INK:0xffddd1ff);
            }
        }
        int limit=(int)Math.round((map.beat[map.notes.length]-left)*unit);
        if(limit>=0 && limit<w)box(c,limit,top,px,bottom-top,PINK);
        int interval=preview?current:current-1;
        if(follow && interval>=0 && interval<map.notes.length && elapsed()<map.notes[interval][1]
                && !queued && isShown() && hasWindowFocus() && ValueAnimator.areAnimatorsEnabled())
            queued=postDelayed(animate,33);
    }
    private static final String[] LEVELS={"×0.25","×0.5","×0.75","×1","×1.5","×2","×3","×4"};
    @Override protected void onDetachedFromWindow(){
        removeCallbacks(animate);queued=false;
        super.onDetachedFromWindow();
    }
}
