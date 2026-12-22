// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;

/** Render the text at native density, independent of the pixel art zoom.
 * Labels remain legible in the narrow landscape pane. The seven segments
 * distinguish the three levels of practice and the two Jam ranks. */
final class StageReadout {
    private static final int NIGHT=0xff100b22, PANEL=0xff342658, INK=0xffecf4ff, AQUA=0xff64ffda,
            PINK=0xffff83ab, LILAC=0xffcfa8ff, GOLD=0xffffd56a;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    StageReadout(Context context){
        pen.setTextAlign(Paint.Align.CENTER);
        pen.setTypeface(context.getResources().getFont(R.font.pixel));
        dp=context.getResources().getDisplayMetrics().density;
    }
    int height(int h){return Math.min(Math.round(23*dp),h/4);}
    private void caption(Canvas c,String value,String compact,float x,float baseline,float span,int color,float size){
        pen.setColor(color);pen.setTextSize(size);
        float used=pen.measureText(value);
        if(used>span*1.17f){
            value=compact;used=pen.measureText(value);
        }
        if(used>span)pen.setTextSize(size*span/used);
        c.drawText(value,x,baseline,pen);
    }
    private void gauge(Canvas c,int v,int cap,float l,float r,float top,float bottom,int color){
        float size=(r-l)/cap,gap=Math.min(dp,size*.22f);
        for(int k=0;k<cap;k++){
            float x=l+k*size,fill=Math.min(1,Math.max(0,v*cap*.01f-k));
            pen.setColor(PANEL);
            c.drawRect(x,top,x+size-gap,bottom,pen);
            if(fill>0){
                pen.setColor(color);
                c.drawRect(x,top,x+(size-gap)*fill,bottom,pen);
            }
        }
    }
    void draw(Canvas c,int w,int h,int strip,StageFeel feel,long now){
        int cue=feel.event(now);
        boolean miss=cue==StageFeel.MISS;
        boolean rush=cue==StageFeel.EARLY || cue==StageFeel.LATE || cue==StageFeel.BEAT;
        int left=miss?PINK:AQUA,right=rush?PINK:LILAC;
        int centre=miss || rush || feel.mood<0?PINK:feel.mood>=2 || cue==StageFeel.WIN?GOLD:
                feel.mood>0 || cue==StageFeel.HIT || cue==StageFeel.BACK?AQUA:INK;
        pen.setColor(NIGHT);
        c.drawRect(0,h-strip,w,h,pen);
        float size=Math.min(dp*15,strip*.69f),margin=Math.min(w*.02f,7*dp);
        float y=h-strip*.425f;
        caption(c,feel.left,feel.note,w*.16f,y,w*.32f-margin*2,left,size);
        caption(c,feel.right,feel.beat,w*.84f,y,w*.32f-margin*2,right,size);
        boolean event=cue!=StageFeel.NONE && !(cue==StageFeel.HIT && feel.combo>1);
        caption(c,event?feel.flash:feel.title,event?feel.flash:feel.label,w*.5f,y,w*.36f-margin*2,centre,size);
        float top=h-Math.max(1,strip*.14f);
        gauge(c,feel.notes,10,margin,w*.32f-margin,top,h,left);
        gauge(c,feel.rhythm,10,w*.68f+margin,w-margin,top,h,right);
        gauge(c,Math.round((feel.mood+2)*100f/7),7,w*.32f+margin,w*.68f-margin,top,h,centre);
    }
}
