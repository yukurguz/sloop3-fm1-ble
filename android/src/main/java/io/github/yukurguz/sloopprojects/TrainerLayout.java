// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Physical keys are indexed in semitones, even when octave or sound changes. */
final class TrainerLayout {
    static final int[] WHITE={0,2,4,6,7,9,11,12,14,16,18,19,21,23,24,26};
    static final String[] NOTES={"C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B"};
    static final String[] PADS={"KICK","KICK 2","SNARE","CLAP","HAT","OPEN","PEDAL","RIM",
            "SNR 2","TOM L","TOM H","CRASH","RIDE","SHAKE","CONGA","BELL"};
    // FM-1 has two separate rows of pads. Each upper pad is centred between
    // two lower ones. Empty spots in the upper row must stay silent.
    static final float ROW_SPLIT=.5f;

    static boolean sharpAfter(int white){
        return white>=0 && white<15 && WHITE[white+1]==WHITE[white]+2;
    }
    static int hit(float x,float y,float width,float height){
        if(x<0 || y<0 || x>=width || y>=height)return -1;
        float key=x*WHITE.length/width;
        if(y<ROW_SPLIT*height){
            int left=Math.round(key)-1;
            return sharpAfter(left)?WHITE[left]+1:-1;
        }
        return WHITE[Math.min(WHITE.length-1,(int)key)];
    }
    private static int pad(int key){
        int w=0;
        while(w<15 && WHITE[w+1]<=key)w++;
        return w;
    }
    /** Put the pitch on every key. Mark the edges and each octave change
     * without shrinking every accidental to a three-character caption. */
    static String legend(int base,int key){
        if(base==255)return Integer.toString(pad(key)+1);
        int pitch=(base+key)%12;
        return key==0 || key==26 || pitch==0 ? name(base,key) : NOTES[pitch];
    }
    static String name(int base,int key){
        if(base==255)return PADS[pad(key)];
        int note=base+key;
        return NOTES[note%12]+(note/12-1);
    }
    static String names(int base,int mask){
        StringBuilder s=new StringBuilder();
        for(int i=0;i<27;i++)if((mask & (1<<i))!=0){
            if(s.length()>0)s.append("  ");
            s.append(name(base,i));
        }
        return s.toString();
    }
}
