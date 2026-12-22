// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Visual interpretation only. No changes to the lesson, XP, synth, or audio meters.
 * Free play uses the original Jam judge's mood and mastery without inventing a
 * target melody. In drills, a streak builds confidence but cannot hide bad time. */
final class StageFeel {
    static final int NONE=0, HIT=1, MISS=2, EARLY=3, LATE=4, WIN=5, BACK=6, BEAT=7, END=8;
    private static final String[] RU={"Гроза","Сбой","Старт","Круто","Огонь","Космос","Виртуоз","Легенда"};
    private static final String[] EN={"Storm","Oops","Start","Nice","Fire","Cosmic","Virtuoso","Legend"};
    private static final String[] EVENT_RU={"","Точно","Мимо","Рано","Поздно","Чисто!","Снова в такт","Ритм","Итог"};
    private static final String[] EVENT_EN={"","Hit","Miss","Early","Late","Clean!","Back in","Timing","Result"};
    int notes=-1,rhythm=-1,combo,mood;
    private boolean english;
    private int event,errors;
    private long until;
    String left="",right="",label="",flash="",series="",title="",note="",beat="";
    boolean visible;

    void clear(){
        visible=false;notes=rhythm=-1;combo=mood=event=errors=0;until=0;
        left=right=label=flash=series=title=note=beat="";
    }
    void judge(int n,int r,int streak,int cue,boolean en,long now){
        if(n<0 && r<0 && streak==0 && cue==NONE){clear();return;}
        visible=true;
        notes=Math.max(-1,Math.min(100,n));
        rhythm=Math.max(-1,Math.min(100,r));
        combo=Math.max(0,streak);english=en;
        if(cue<NONE || cue>END)cue=NONE;
        if(cue!=NONE){
            event=cue;until=now+(cue==WIN?1250:750);
            if(cue==MISS)errors=Math.min(3,errors+1);
            else errors=0;
        }
        if(notes>=0 || rhythm>=0){
            int low=notes<0?rhythm:rhythm<0?notes:Math.min(notes,rhythm);
            int next=0;
            if(low>=70 && combo>=2)next=1;
            if(low>=82 && combo>=4)next=2;
            if(low>=92 && combo>=8 && notes>=0 && rhythm>=0)next=3;
            if(errors>0)next=errors>=3?-2:-1;
            mood=next;
        }
        note=percent(notes);beat=percent(rhythm);
        left=(en?"Notes ":"Ноты ")+note;
        right=(en?"Beat ":"Ритм ")+beat;
        series=combo>1?" ×"+combo:"";
        label=(en?EN:RU)[mood+2];
        title=label+series;
        flash=(en?EVENT_EN:EVENT_RU)[event];
    }
    private String percent(int n){return n<0?"—":n+"%";}
    boolean jam(int value,int rank){
        if(!visible)return false;
        int next=Math.min(3,Math.max(-2,value));
        if(next==3)next+=Math.max(0,Math.min(2,rank));
        if(mood==next)return false;
        mood=next;label=(english?EN:RU)[next+2];title=label+series;return true;
    }
    int event(long now){return now<until?event:NONE;}
    /** A mistake in one dimension does not scold the other actor.
     * The music may be silent. Expression and dance are independent. */
    int expression(int side,long now){
        if(!visible)return 0;
        int cue=event(now);
        int level=side==0?notes:rhythm;
        if(cue==MISS && side==0 || side==1 && (cue==EARLY || cue==LATE || cue==BEAT))return -1;
        if(level<0 && (notes>=0 || rhythm>=0))return 0;
        if(level>=0 && level<55 && cue!=BACK && cue!=HIT)return -1;
        if(cue==WIN && (level<0 || level>=80))return 3;
        if(cue==HIT || cue==BACK)return Math.max(1,mood);
        if(level<0)return mood;
        if(level>=85)return Math.max(1,mood);
        return 0;
    }
    String description(long now){
        return left+", "+right+", "+title+(event(now)==NONE?"":", "+flash);
    }
}
