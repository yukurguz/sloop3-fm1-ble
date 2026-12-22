// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** SMK's free-play counter, fed only by live Note On edges. All state is
 * session-local. No Handler or polling on an audio/BLE thread. */
final class PracticeJam {
    private static final int TICK=83;
    private static final double[] GRID={.25,.5,1,1.5,2,3,4};
    private final int[] pitchClasses=new int[6],melody=new int[12],gridHits=new int[8];
    private final long[] onsets=new long[16],chordTimes=new long[8],pressed=new long[5];
    private final String[] chords=new String[8];
    private int rhythmCount,strikes,notes,voicings,chaos,wild,sameChord,grip,misses;
    private int lastPitch=-1;
    private String lastChord="";
    private boolean fined;
    private long last=-1,at=-1,melodic=-1,hands=-1,sour=-1,changed=-1,fadedUntil=-1;
    private double pulse,vibe,mastery;
    int combo,rank,skills,groove,mood,lastRhythm;
    // Break the timing link across a reconnect, never judge a radio pause.
    void reanchor(){at=-1;lastRhythm=0;}
    private static boolean recent(long now,long stamp,int ticks){
        return stamp>=0 && now-stamp<ticks*TICK;
    }
    // The visibility timer and a new attack can share the same clock stamp.
    // Advance a tick only once, independently of UI frame rate.
    void tick(long now){
        long before=Math.max(last,fadedUntil);
        if(last<0 || now<=before)return;
        long elapsed=now/TICK-last/TICK;
        int ticks=(int)Math.min(360,now/TICK-before/TICK);
        fadedUntil=now;
        if(elapsed>30)combo=0;
        for(int i=0;i<ticks;i++){
            long quiet=before/TICK-last/TICK+i;
            vibe*=quiet>=24?.97:vibe>.62?.986:.99;
            mastery*=mood<3?.9:quiet>=12?.97:.996;
            if(mastery<.01)mastery=0;
            if(Math.abs(vibe)<.01)vibe=0;
            feeling();
        }
        if(mood<3)rank=0;
        else if(rank==2 && mastery<.9)rank=1;
        else if(rank==1 && mastery<.42)rank=0;
        if(elapsed>96)skills=0;
    }
    private void feeling(){
        mood=vibe>=(mood>=3?.78:.86)?3:vibe>=(mood>=2?.54:.62)?2:vibe>=(mood>=1?.26:.34)?1:
                vibe<=(mood<=-2?-.55:-.65)?-2:vibe<=(mood<=-1?-.22:-.3)?-1:0;
    }
    int meter(){
        double value=vibe;
        if(mood>=3 && mastery>0){
            double up=mastery<.5?.86+.48*mastery:mastery<1?1.1+.5*(mastery-.5):1.35+.75*(mastery-1);
            value=Math.max(vibe,up);
        }
        return (int)Math.round(100*Math.max(0,Math.min(1,value/1.5)));
    }
    int multiplier(){return 1+Math.min(4,combo/16);}
    private int feel(long gap){
        if(gap>2500){pulse=0;groove=misses=chaos=0;wild/=2;return 0;}
        if(pulse==0){pulse=gap;return 0;}
        double best=1,error=9;
        for(double ratio:GRID){
            double off=Math.abs(gap/pulse-ratio)/ratio;
            if(off<error){error=off;best=ratio;}
        }
        if(error<=.12){
            pulse=.7*pulse+.3*gap/best;misses=0;groove++;return 1;
        }
        groove=Math.max(0,groove-2);
        if(++misses>=2){pulse=gap;misses=0;}
        return -1;
    }
    private double steady(){
        if(rhythmCount<4)return -1;
        int hits=0;
        for(int hit:gridHits)hits+=hit;
        return hits/(double)Math.min(8,rhythmCount);
    }
    private int distinctChords(long now){
        int count=0;
        for(int i=0;i<chords.length;i++){
            if(chords[i]==null || !recent(now,chordTimes[i],241))continue;
            boolean duplicate=false;
            for(int j=0;j<i;j++)if(chords[i].equals(chords[j]) && recent(now,chordTimes[j],241)){
                duplicate=true;break;
            }
            if(!duplicate)count++;
        }
        return count;
    }
    private void mastery(long now,int diversity){
        int low=128,high=0;
        for(int i=0;i<Math.min(melody.length,strikes);i++){
            low=Math.min(low,melody[i]);high=Math.max(high,melody[i]);
        }
        skills=(groove>=8?1:0)+(diversity>=5?1:0)+(high-low>=12?1:0)+(distinctChords(now)>=3?1:0)
                +(recent(now,hands,48)?1:0)+(strikes>=16 && now-onsets[strikes%16]<=4000?1:0)
                +(recent(now,sour,97)?0:1);
        if(mood==3)mastery=Math.min(skills>=6?1.2:.8,Math.max(0,mastery+(skills>=4?.012*(skills-3):-.02)));
        rank=mood<3?0:mastery>=(rank>=2?.9:1)?2:mastery>=(rank>=1?.42:.5)?1:0;
    }

    /** Return a signed delta. The caller caps fines at the last open stage.
     * A chord can have several Note On events but only one rhythmic onset. */
    int stroke(int pitch,int held,int base,int tier,boolean offBeat,int explicitMood,int externalGroove,
               String chord,long now,boolean lesson){
        lastRhythm=0;
        if(pitch<0 || pitch>127 || now<last)return 0;
        tick(now);last=now;
        boolean fresh=at<0 || now-at>=70;
        int rhythm=0;
        if(fresh){
            rhythm=feel(at<0?3000:now-at);
            boolean measured=rhythm!=0;
            if(externalGroove>=0)groove=externalGroove;
            if(offBeat)rhythm=-1;
            else if(externalGroove>0)rhythm=1;
            if(measured)lastRhythm=rhythm;
            if(rhythm!=0)gridHits[rhythmCount++%8]=rhythm==1?1:0;
            if(rhythm<0)chaos++;else if(rhythm>0)chaos=0;
            at=now;grip=1;
        }else grip++;
        pressed[notes%5]=now;
        pitchClasses[notes++%6]=pitch%12;
        int mask=0;
        for(int i=0;i<Math.min(6,notes);i++)mask|=1<<pitchClasses[i];
        int diversity=Integer.bitCount(mask);
        double variety=diversity<=1?0:diversity==2?.15:diversity==3?.4:1;
        int tight=0,previous=-100;
        for(int bits=held;bits!=0;bits&=bits-1){
            int key=Integer.numberOfTrailingZeros(bits);
            if(key-previous<=2)tight++;
            previous=key;
        }
        boolean clean=chord!=null && !chord.isEmpty() && tight<=(Integer.bitCount(held)>=5?2:1);
        boolean asked=lesson && tier>0;
        double gain=tier>0?.04:0,loss=tier==0?.15:0;
        for(int bits=held;bits!=0;bits&=bits-1){
            int d=Math.abs(pitch-base-Integer.numberOfTrailingZeros(bits));
            if(d==0)continue;
            int n=d%12;
            if(n==0 || n==3 || n==4 || n==5 || n==7 || n==8 || n==9)gain+=.03;
            else if(!clean && !asked)loss+=d==1?.25:d==2?(lesson?.06:.1):(n==1 || n==6 || n==11)?.08:0;
        }
        if(!asked && notes>=5 && now-pressed[notes%5]<=TICK*3 && tight>=3)loss+=.4;
        double hitShare=steady();
        if(fresh){
            if(lastPitch>=0 && pitch!=lastPitch){
                melodic=now;
                int leap=Math.abs(pitch-lastPitch);
                if(leap<=4)gain+=.03;
                boolean astray=hitShare>=0 && hitShare<.7;
                if(leap>7 && astray)wild++;
                else if(rhythm>0)wild=Math.max(0,wild-(astray?1:2));
                if(wild>=2 && astray && !lesson)loss+=Math.min(.2,.05*wild);
            }
            lastPitch=pitch;
            if(rhythm>0 && groove>=3)gain+=.02;
            else if(rhythm<0 && !asked)loss+=.02;
            if(!lesson && chaos>=4 && vibe>-.2)loss+=Math.min(.08,.02*(chaos-3));
        }
        if(clean){
            gain+=tier>0?.1:.03;
            if(grip==3){
                if(chord.equals(lastChord))sameChord++;
                else{sameChord=0;changed=now;}
                lastChord=chord;
                chords[voicings%8]=chord;chordTimes[voicings++%8]=now;
            }
        }
        double timing=lesson?(groove>=3?1:groove>0?.6:.3):
                hitShare<0?.3:hitShare>=.85?1:hitShare>=.7?.6:hitShare>=.55?.3:.12;
        gain*=variety*timing*(sameChord>=4?.15:1);
        if(!lesson && hitShare<.7)gain=Math.min(gain,Math.max(0,.32-vibe));
        vibe=Math.max(-1,Math.min(1,vibe+gain*(1-Math.max(0,vibe))-loss));
        if(!recent(now,melodic,36) || !recent(now,changed,120))vibe=Math.min(.85,vibe);
        feeling();
        if(explicitMood>=-2 && explicitMood<=3)mood=explicitMood;
        int delta=0;
        if(fresh){
            onsets[strikes%16]=now;melody[strikes++%12]=pitch;
            if(loss>0)sour=now;
            if(Integer.bitCount(held)>=4 && pitch-base==31-Integer.numberOfLeadingZeros(held))hands=now;
            mastery(now,diversity);
            if(!lesson){
                if(loss>0)combo=tier==0?0:combo/2;
                else if(++combo%16==0 && mood>=1)delta=((mood+rank)*multiplier()+1)/2;
            }
        }
        if(mood!=-2)fined=false;
        else if(!asked){
            if(!fined){fined=true;delta=-5;}
            else if(fresh)delta=-1;
        }
        return delta;
    }
}
