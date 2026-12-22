// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/**
 * A short memory for the dancers. Grade only completed grips and wrong attacks.
 * Rhythm uses the exact same clock, first attack and tolerance as TrainerPractice.
 * A physical release can finish a grip, but cannot create an extra attack.
 * The lesson score and personal records remain the trainer's responsibility.
 */
final class MascotGrade {
    static final int NONE=0,HIT=1,MISS=2,EARLY=3,LATE=4,WIN=5,RECOVER=6,OFF_BEAT=7,FINISH=8;
    private static final class Recent {
        int bits,total,hits;
        void put(boolean good){
            bits=((bits<<1)|(good?1:0))&255;
            total++;
            if(good)hits++;
        }
        int percent(boolean finalResult){
            if(total==0)return -1;
            if(finalResult)return 100*hits/total;
            // Avoid a perfect grade on a single note or an isolated interval.
            if(total<2 && hits==total)return -1;
            return 100*Integer.bitCount(bits)/Math.min(total,8);
        }
    }
    private final Recent pitch=new Recent(),time=new Recent();
    private boolean correcting;
    int streak,cue;
    int notes(boolean result){return pitch.percent(result);}
    int rhythm(boolean result){return time.percent(result);}
    private void react(int next){
        if(next==HIT){
            streak++;
            cue=correcting?RECOVER:HIT;
            correcting=false;
        }else{
            streak=0;
            cue=next;
            correcting=true;
        }
    }
    // Neither snapshots, examples, mixer packets nor repeated edge states
    // can advance the grade. Compare counters from one real input edge.
    boolean edge(TrainerPractice run,int key,boolean down,int when){
        int before=run.step,errors=run.errors;
        run.edge(key,down,when);
        if(run.errors>errors){
            pitch.put(false);
            react(MISS);
            return true;
        }
        if(run.step==before)return false;
        pitch.put(true);
        int feedback=HIT;
        if(run.lastWindow>0){
            if(run.lastDelay < -run.lastWindow)feedback=EARLY;
            if(run.lastDelay > run.lastWindow)feedback=LATE;
            time.put(feedback==HIT);
        }
        react(feedback);
        return true;
    }
    // Preserve the last useful hint on an imperfect ending.
    int resultCue(){
        if(cue==LATE || cue==EARLY)return cue;
        return cue==HIT && pitch.total==pitch.hits && time.total==time.hits
                && time.total==pitch.hits-1 ? WIN:FINISH;
    }
    // Jam has no written melody. Judge the selected scale only when one
    // exists. Several Note Ons can share the same measured rhythmic onset.
    void jam(int tier,int rhythm,int combo){
        if(tier>=0)pitch.put(tier>0);
        if(rhythm!=0)time.put(rhythm>0);
        react(tier==0?MISS:rhythm<0?OFF_BEAT:HIT);
        streak=combo;
    }
}
