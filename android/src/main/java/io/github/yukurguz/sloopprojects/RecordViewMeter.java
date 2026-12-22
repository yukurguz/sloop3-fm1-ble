// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Short peak windows of the samples actually written to disk.
 * The USB stem view shares a time axis and a scale across tracks and effects. */
final class RecordViewMeter extends View {
    static final int CORAL=0xffff79a7;
    private static final int BARS=32;
    private static final String[] DB={"−48","−36","−24","−12","0"};
    private static final String[] PAIR={"L","R"}, TRACKS={"1","2","3","4","5","DL","RV"};
    private final Paint ink=new Paint();
    private final float dp;
    private final int[] peaks=new int[14];
    private int channels;
    private boolean compact;
    RecordViewMeter(Context context){
        super(context);
        dp=getResources().getDisplayMetrics().density;
        ink.setTypeface(Studio.pixel(context));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void compact(boolean small){
        if(compact==small)return;
        compact=small;
        height();
    }
    private void height(){
        getLayoutParams().height=Math.round(dp*(channels>2?23+(channels/2)*(compact?14:24):70));
        requestLayout();
    }
    void levels(int n,int[] sample){
        if(channels!=n){channels=n;height();}
        for(int i=0;i<n;i++)peaks[i]=sample==null?0:sample[i];
        invalidate();
    }
    private void bar(Canvas c,int peak,float left,float right,float center,float height){
        float width=(right-left)/BARS;
        int bars=peak<=0?0:(int)Math.ceil(BARS*(1+20*Math.log10(peak/32768d)/48));
        float inset=Math.min(dp,width*.13f);
        for(int i=0;i<BARS;i++){
            int color=i>=31?CORAL:i>=27?Studio.GOLD:i>=20?0xffa8f5ae:i>=10?Studio.MINT:0xff58c7f0;
            int h=Math.max(2,Math.round(height*(.60f+(i/8)*.135f)));
            int x=Math.round(left+i*width+inset),y=Math.round(center-h*.5f);
            int end=Math.round(left+(i+1)*width-inset);
            ink.setColor(i>=bars?(i>=27?0xff673967:0xff493671):color);
            c.drawRect(x,y,end,y+h,ink);
            if(i<bars){
                ink.setColor(0x99ffffff);
                c.drawRect(x,y,end,y+Math.max(1,Math.round(h*.19f)),ink);
            }
        }
    }
    @Override protected void onDraw(Canvas c){
        float left=22*dp,right=getWidth()-2*dp;
        if(right<=left || channels==0)return;
        int rows=channels>2?channels/2:channels;
        float stride=(getHeight()-23*dp)/rows;
        ink.setTextSize(12*dp);
        ink.setTextAlign(Paint.Align.CENTER);
        for(int row=0;row<rows;row++){
            float center=(row+.5f)*stride;
            ink.setColor(row>=5?Studio.VIOLET:Studio.INK);
            String name=channels>2?TRACKS[row]:channels==1?"M":PAIR[row];
            c.drawText(name,8*dp,center+4*dp,ink);
            if(channels>2){
                float offset=(compact?3:4)*dp,h=(compact?4:6)*dp;
                bar(c,peaks[2*row],left,right,center-offset,h);
                bar(c,peaks[2*row+1],left,right,center+offset,h);
            }else bar(c,peaks[row],left,right,center,(channels==1?18:13)*dp);
        }
        ink.setTextSize(11*dp);ink.setColor(Studio.SUB);
        ink.setTextAlign(Paint.Align.LEFT);
        float base=getHeight()-4*dp;
        for(int i=0;i<DB.length;i++){
            if(i==DB.length-1)ink.setTextAlign(Paint.Align.RIGHT);
            c.drawText(DB[i],left+(right-left)*i/(DB.length-1),base,ink);
            ink.setTextAlign(Paint.Align.CENTER);
        }
    }
}
