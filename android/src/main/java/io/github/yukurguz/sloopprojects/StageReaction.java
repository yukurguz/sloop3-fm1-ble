// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Score cues are deliberately separate from the input mixer. A judgement
 * may arrive before or after the matching BLE packet, or with no sound at
 * all. A cue alone is never a reason to start a dance or light a VU. */
final class StageReaction {
    static final int WAIT=420;
    private int rating, panel;
    private long changed=-1000, sampled=-1000;

    void clear(){
        rating=panel=0;
        changed=sampled=-1000;
    }
    void feedback(boolean correct,int combo,long now){
        rating=!correct ? -1 : combo>=8 ? 3 : combo>=4 ? 2 : 1;
        changed=now;
    }
    int cue(long now){
        return elapsed(now)<1 ? rating:0;
    }
    float elapsed(long now){
        long age=now-changed;
        int duration=rating<0 ? 360 : 300+120*rating;
        return rating==0 || age<0 ? 1:Math.min(1,age/(float)duration);
    }
    int pose(int base,long now,boolean expanded){
        if(base==0)return 0;
        int cue=cue(now);
        if(cue<0)return expanded ? 98+(elapsed(now)<.5f?0:1):0;
        if(cue>0 && elapsed(now)<(cue==1?.19f:.32f))return 65;
        return base;
    }
    // The original scene atlas has four moods and four sampled frames
    // each. Limit even bright palettes to slow, beat-driven changes.
    int panel(MascotMotion music,long now,boolean animate){
        if(!animate || music.pose(0,4,now)==0){
            panel=0;sampled=-1000;
        }else if(now-sampled>=WAIT){
            int cue=cue(now);
            int level=Math.max(music.drive[0]+music.drive[1]>=1 ? 2:1,cue);
            if(cue<0)level=0;
            panel=level*4+((int)(music.danceBeat(now)*2)&3);
            sampled=now;
        }
        return panel;
    }
}
