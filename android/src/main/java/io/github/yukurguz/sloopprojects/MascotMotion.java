// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.util.Arrays;

/** Read-only visualization of firmware op 15. Never emits a learner event.
 * The sequencer position is measured on the synth. Interpolation is allowed
 * only briefly between observations, and never through a silence or a STOP. */
final class MascotMotion {
    static final int TIMEOUT=380, INTERPOLATE=155;
    final float[] meter=new float[5], hit=new float[5];
    final float[] drive=new float[2], accent=new float[2];
    float left,right,kick;
    private long arrival=-1, manual=-1000;
    private final long[] jumpUntil=new long[2], strongUntil=new long[2];
    private int clock,bar,phase,bpm,project,keys,active;
    private boolean playing,screen,moving;

    void clear(){
        arrival=-1; manual=-1000; playing=screen=false;
        phase=bar=clock=bpm=project=keys=active=0;
        Arrays.fill(jumpUntil,0); Arrays.fill(strongUntil,0);
        silence();
    }
    private void silence(){
        left=right=kick=0; moving=false;
        Arrays.fill(meter,0); Arrays.fill(hit,0);
        Arrays.fill(drive,0); Arrays.fill(accent,0);
    }
    private static float amplitude(byte x){
        return (float)Math.sqrt((x&255)/255f);
    }
    boolean accept(byte[] b,long now){
        if(b==null || b.length!=17)return false;
        int ms=(b[0]&255)|((b[1]&255)<<8), flags=b[4]&255;
        int enabled=flags>>3, generation=flags&4, pos=b[3]&255;
        boolean running=(flags&1)!=0;
        int dt=(ms-clock)&65535;
        boolean prior=!screen && arrival>=0;
        if(prior && now-arrival<32768 && (dt==0 || dt>=32768))return false;
        if(!prior || now-arrival>=TIMEOUT || dt>=TIMEOUT || generation!=project || running!=playing)clear();
        if(playing && phase-pos>128)bar=(bar+1)%24;
        arrival=now; clock=ms; project=generation; bpm=b[2]&255;
        playing=running;
        if(playing)phase=pos;
        silence();
        // The stereo peak is after the DAC processing. A playing transport,
        // old per-track envelopes or a metronome alone cannot drive the cast.
        left=amplitude(b[5]); right=amplitude(b[6]);
        float master=Math.max(left,right);
        if(enabled!=active || master==0){
            Arrays.fill(jumpUntil,0); Arrays.fill(strongUntil,0);
            active=enabled;
        }
        if(master==0 || enabled==0)return true;
        float sum=0,peak=0;
        boolean onset=false;
        for(int i=0;i<5;i++){
            if((enabled&(1<<i))==0)continue;
            float m=amplitude(b[7+i]);
            float v=Math.min(127,b[12+i]&255)/127f;
            onset|=v>0;
            meter[i]=m;
            hit[i]=v*(.3f+.7f*m);
            sum+=m; peak=Math.max(peak,m);
        }
        if(!playing && onset){manual=now;nextStep();}
        // At STOP a live keyboard attack can still make the pair jump.
        // Only fresh attacks, not reverb tails, count as live playing here.
        if(!playing && now-manual>220 || peak==0 && !onset)return true;
        moving=true;
        kick=(flags&2)!=0 ? master:0;
        for(int i=0;i<2;i++){
            // Both actors feel the entire mix, with different emphasis on
            // panel tracks 1+3 and 2+4. The drum role need not be on track 5.
            float side=i==0?left:right;
            float weight=.3f*peak+.12f*sum+.22f*meter[i]+.16f*meter[i+2]+.2f*meter[4];
            drive[i]=(.6f*master+.4f*side)*Math.min(1,.24f+1.65f*weight);
            float impulse=0;
            for(int t=0;t<5;t++)impulse+=hit[t]*(t==i || t==i+2 || t==4 ? .94f:.52f);
            accent[i]=Math.min(1,master*impulse+.42f*kick);
            // A loud beat can be shorter than two phone frames. Hold its
            // pose briefly across a fresh meter update with no new hit.
            if(onset && accent[i]>=.49f)jumpUntil[i]=now+83;
            if(drive[i]>=.24f)strongUntil[i]=now+118;
            if(drive[i]<.075f)strongUntil[i]=jumpUntil[i]=0;
        }
        return true;
    }
    /** Screen-only practice. No invented mixer values and no BLE feedback. */
    boolean touch(int key,boolean down,long now){
        if(key<0 || key>26 || !screen && arrival>=0 && now-arrival<TIMEOUT)return false;
        if(!screen){clear();screen=true;}
        int bit=1<<key;
        if(((keys&bit)!=0)==down)return false;
        keys^=bit;
        if(down){
            silence(); moving=true; arrival=now;
            nextStep();
            drive[0]=drive[1]=.7f;
            accent[0]=key<13?.92f:.58f; accent[1]=key<13?.58f:.92f;
        }
        return down;
    }
    // 24 bars cover every 4/8/16/24-beat choreography, including half time.
    private void nextStep(){
        phase=(phase+32)&255;
        if(phase==0)bar=(bar+1)%24;
    }
    boolean animating(long now){
        long age=now-arrival;
        return arrival>=0 && age>=0 && age<TIMEOUT &&
                (moving || left>0 || right>0);
    }
    float fade(long now){
        return !animating(now)?0:Math.min(1f,(TIMEOUT-(now-arrival))/(float)(TIMEOUT-INTERPOLATE));
    }
    float attack(long now){
        return moving && animating(now)?Math.max(0,1-(now-arrival)/181f):0;
    }
    float beat(long now){
        float observed=bar*4+phase/64f;
        if(!moving || !playing || !animating(now))return observed;
        return observed+Math.min(INTERPOLATE,now-arrival)*bpm/60000f;
    }
    float danceBeat(long now){
        return beat(now)*(playing && bpm>150 ? .5f:1f);
    }
    int pose(int actor,int cycleBeats,long now){
        if(!moving || !animating(now))return 0;
        if(now<jumpUntil[actor] || screen && accent[actor]*attack(now)>.73f)return 65;
        int frame=(int)(danceBeat(now)*64/cycleBeats)&63;
        // The low-energy animation was rasterized from the same skeletons
        // marking half a move. Its joints stay aligned with the full dance.
        return now>=strongUntil[actor] && drive[actor]*fade(now)<.24f ? 66+frame/2:1+frame;
    }
}
