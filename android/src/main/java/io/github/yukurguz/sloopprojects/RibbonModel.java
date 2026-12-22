// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Time and pitch geometry for the 27-key practice roll. All durations are
 * taken from the lesson actually playing, including speed and note gates. */
final class RibbonModel {
    static final float[] ZOOM={.25f,.5f,.75f,1,1.5f,2,3,4};
    static final int NORMAL=3;
    final int[][] notes;
    final double[] beat;
    final long[] ms;
    final int low,high;
    final boolean sourceGrid;

    RibbonModel(Lesson lesson,TrainerMidi.Study song,int start){
        notes=lesson.steps;
        int n=notes.length;
        beat=new double[n+1];
        ms=new long[n+1];
        int mask=0;
        boolean mapped=song!=null && start>=0 && n>0 && start<=song.whole.steps.length-n;
        long previous=-1;
        for(int i=0;i<n;i++){
            int[] step=notes[i];
            mask|=step[0];
            ms[i+1]=ms[i]+step[1];
            if(mapped){
                long tick=song.units(start+i);
                if(tick<=previous)mapped=false; // Two distinct onsets in one 1/12-beat slot
                beat[i]=tick/12d;
                previous=tick;
            }
        }
        sourceGrid=mapped;
        if(mapped){
            int last=start+n-1;
            int original=song.whole.steps[last][1];
            beat[n]=beat[n-1]+original*song.bpm(last)/60000d;
        }else{
            for(int i=0;i<=n;i++)beat[i]=ms[i]*Math.max(1,lesson.bpm)/60000d;
        }
        low=mask==0?0:Integer.numberOfTrailingZeros(mask);
        high=mask==0?0:31-Integer.numberOfLeadingZeros(mask);
    }

    double end(int row,int bit){
        int[] step=notes[row];
        // Only fingers carried into the NEXT step skip the current gate,
        // exactly as in TrainerMidi.Example.
        boolean tied=row+1<notes.length && (notes[row+1][2]&bit)!=0;
        if(step.length<4 || tied)return beat[row+1];
        return beat[row]+(beat[row+1]-beat[row])*Math.min(1,step[3]/(double)step[1]);
    }
    int first(double left){
        int a=0,b=notes.length;
        while(a<b){
            int mid=(a+b)>>>1;
            if(beat[mid+1]<=left)a=mid+1;else b=mid;
        }
        return a;
    }
    // Roll the last attack towards the next expected one. During a demo
    // the supplied index is the attack being played, not the upcoming one.
    double position(int step,boolean preview,long elapsed){
        if(notes.length==0)return 0;
        int from=preview?step:step-1;
        if(from<0)return beat[0];
        if(from>=notes.length)return beat[notes.length];
        double part=Math.min(1,Math.max(0,elapsed)/(double)notes[from][1]);
        return beat[from]+(beat[from+1]-beat[from])*part;
    }
    int y(int key,int height){
        return Math.round((height-1)*(.5f+(low+high-2*key)*.5f/Math.max(5,high-low+1)));
    }
    static int divisions(float dp){
        return dp<8?0:dp<16?1:dp<32?2:dp<64?4:8;
    }
    double bound(double origin,double lead){
        return Math.max(beat[0]-lead,Math.min(beat[notes.length]-lead,origin));
    }

    /** Fingering suggestions only. Never inferred for drums, or used to
     * grade the player. Honour either hand holding a chord over a moving part. */
    static int left(String kind,int mask){
        if("drums".equals(kind))return 0;
        int n=Integer.bitCount(mask);
        if(n<2)return 0;
        int first=Integer.lowestOneBit(mask),last=Integer.highestOneBit(mask);
        if("hold".equals(kind))return mask&~last;
        if("walk".equals(kind))return first;
        int span=Integer.numberOfTrailingZeros(last)-Integer.numberOfTrailingZeros(first);
        if("bass".equals(kind))return first;
        if(n>=5)return first|Integer.lowestOneBit(mask^first);
        if(span>=12)return first;
        return 0;
    }
    private static final int[] SHAPES={
        0x091,0x089,0x049,0x111,0x085,0x0a1,0x491,0x891,0x489,0x449,0x249,0x081
    };
    private static final String[] SUFFIX={"","m","dim","aug","sus2","sus4","7","maj7","m7","m7♭5","dim7","5"};
    static String chord(int root,int mask){
        if(root==255 || Integer.bitCount(mask)<2)return "";
        int bass=(root+Integer.numberOfTrailingZeros(mask))%12,pcs=0;
        while(mask!=0){
            pcs|=1<<((root+Integer.numberOfTrailingZeros(mask))%12);mask&=mask-1;
        }
        for(int k=0;k<12;k++){
            int note=(bass+k)%12;
            if((pcs&(1<<note))==0)continue;
            int form=((pcs|pcs<<12)>>>note)&4095;
            for(int i=0;i<SHAPES.length;i++)if(form==SHAPES[i])
                return TrainerLayout.NOTES[note]+SUFFIX[i]+(k==0?"":"/"+TrainerLayout.NOTES[bass]);
        }
        return "";
    }
}
