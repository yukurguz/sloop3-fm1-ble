// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Each step holds physical keys, interval to next attack, continuation
 * from the previous step and, optionally, the gate of a preview note. */
final class Lesson {
    final String id,stage,title,hint,kind;
    final int bpm;
    final int[][] steps;
    // Bit i marks an explicit slash bass at chord step i. Older packs have
    // no metadata (-1), so inversion drills still require their shown bass.
    final int bassSteps;
    // SMK rhythm units per beat, or zero where a single tempo is undefined.
    final int rhythm;
    private final int[] spans;
    int best=-1;
    Lesson(String id,String stage,String title,String hint,String kind,int bpm,int[][] steps){
        this(id,stage,title,hint,kind,bpm,steps,-1);
    }
    Lesson(String id,String stage,String title,String hint,String kind,int bpm,int[][] steps,int bassSteps){
        this(id,stage,title,hint,kind,bpm,steps,bassSteps,0);
    }
    Lesson(String id,String stage,String title,String hint,String kind,int bpm,int[][] steps,int bassSteps,int rhythm){
        this(id,stage,title,hint,kind,bpm,steps,bassSteps,rhythm,null);
    }
    private Lesson(String id,String stage,String title,String hint,String kind,int bpm,int[][] steps,
                   int bassSteps,int rhythm,int[] spans){
        this.id=id;this.stage=stage;this.title=title;this.hint=hint;this.kind=kind;
        this.bpm=bpm;this.steps=steps;this.bassSteps=bassSteps;
        this.rhythm=rhythm;
        // Recover integer note lengths before selecting a playback speed.
        // A quarter-speed preview can round both BPM and durations.
        if(rhythm>0 && spans==null){
            spans=new int[steps.length];
            for(int i=0;i<steps.length;i++)
                spans[i]=Math.max(1,(int)Math.round(steps[i][1]*(double)bpm*rhythm/60000));
        }
        this.spans=spans;
    }
    int span(int step){return spans==null?0:spans[step];}
    private static int scaled(int ms,int percent){
        // Preserve existing half-speed clips. At quarter speed a 30 s
        // source gap would otherwise become longer than the device clock.
        return Math.max(1,Math.min(percent<50?30000:60000,ms*100/percent));
    }
    Lesson atSpeed(int percent){
        if(percent==100)return this;
        int[][] slow=new int[steps.length][];
        for(int i=0;i<steps.length;i++){
            slow[i]=steps[i].clone();
            slow[i][1]=scaled(slow[i][1],percent);
            if(slow[i].length>3)slow[i][3]=scaled(slow[i][3],percent);
        }
        Lesson l=new Lesson(id,stage,title,hint,kind,Math.max(1,bpm*percent/100),slow,bassSteps,rhythm,spans);
        l.best=best;
        return l;
    }
}
