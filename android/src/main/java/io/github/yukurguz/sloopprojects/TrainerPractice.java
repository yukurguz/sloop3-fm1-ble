// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Only physical edges (or, separately, taps in screen practice) enter here.
 * Device timestamps refer to the debounced edge, not the GATT callback. */
final class TrainerPractice {
    final Lesson lesson;
    final boolean free,adaptive;
    int step,held,wrong,errors,expected=-1;
    // Signed delay of the first attack in the most recently completed grip.
    // A zero window means the beat has not been established yet.
    int lastDelay,lastWindow;
    private int struck, onset=-1, times, totalDeviation, rhythmLoss;
    private boolean resync;
    private int carried;
    private int rawOnset,lastRaw;
    private long hostOnset,lastHost,beatTime,units;
    private boolean interrupted;

    TrainerPractice(Lesson l){this(l,false);}
    TrainerPractice(Lesson l,boolean anyOctave){
        lesson=l;
        free="free".equals(l.kind);
        adaptive=anyOctave && canAdapt(l);
    }
    /** Only the SMK keyboard shelf opts in. Exact pad positions, imported
     * songs, missions, the SLOOP course and arcade patterns stay literal. */
    static boolean canAdapt(Lesson l){
        if(l==null || l.id==null || l.steps.length==0)return false;
        int slash=l.id.indexOf('/');
        if(slash<1 || slash+1==l.id.length())return false;
        for(int i=slash+1;i<l.id.length();i++){
            char c=l.id.charAt(i);
            if(c<'0' || c>'9')return false;
        }
        String group=l.id.substring(0,slash);
        if("melody".equals(l.kind))return group.equals("melody") || l.id.equals("compositions/0");
        if(!"notes".equals(l.kind) && !"chords".equals(l.kind) && !"bass".equals(l.kind)
                && !"walk".equals(l.kind) && !"hold".equals(l.kind))return false;
        switch(group){
            case "novice":case "drill":case "c-notes":case "c-black":case "c-intervals":
            case "chords":case "c-chords":case "c-prog":case "c-inv":case "hands":
            case "c-bass":case "c-hands":case "scales":case "c-scales":case "c-keys":
            case "harmony":case "c-sevenths":case "c-colours":case "circle":case "c-chroma":
            case "poly":case "c-voices":case "virtuoso":return true;
            default:return false;
        }
    }
    void snapshot(int mask){
        // Never score keys held at entry, reconnect or overrun.
        if(step>0 && !done())interrupted=true;
        resync=mask!=0 && !free;
        held=mask;
        onset=expected=-1;
        lastDelay=lastWindow=0;
        struck=wrong=carried=0;
    }
    boolean waiting(){return resync;}
    boolean done(){return !free && step>=lesson.steps.length;}
    int current(){return free || done() || resync ? 0 : guide(step);}
    int next(){return resync || step+1>=lesson.steps.length ? 0 : guide(step+1);}
    /** Keys that really can remain down from the previous grip. A dropped
     * snapshot or an unreachable next note requires a fresh attack. */
    int sustain(){
        return (carried & current())==carried ? carried : 0;
    }
    int timing(){return times==0 ? -1 : totalDeviation/times;}
    /** Actual pulse from attacks, independent of the target speed and
     * regularity score. Undefined for unmetered work, rests with an
     * ambiguous clock wrap, a broken attempt or fewer than four hits. */
    int playedBpm(){
        if(lesson.rhythm==0 || interrupted || step<4 || beatTime==0)return -1;
        long result=Math.round(60000.0*units/(beatTime*lesson.rhythm));
        return result>0 && result<=400?(int)result:-1;
    }
    private void pulse(){
        if(lesson.rhythm==0 || interrupted)return;
        if(step>0){
            int gap=rawOnset-lastRaw;
            if(((rawOnset|lastRaw)&~65535)==0)gap&=65535;
            // Device edges only have 16 bits. A host pause that long can
            // alias to a plausible interval. Never use callback latency
            // for the measurement itself.
            int limit=Math.min(30000,Math.max(5000,4*lesson.steps[step-1][1]));
            if(gap<=0 || gap>limit || hostOnset-lastHost>30000000000L){
                interrupted=true;
                return;
            }
            beatTime+=gap;
            units+=lesson.span(step-1);
        }
        lastRaw=rawOnset;
        lastHost=hostOnset;
    }
    int score(){
        if(step==0)return 0;
        int accuracy=100*step/(step+errors);
        int rhythm=times==0?0:rhythmLoss/times;
        return accuracy*(100-rhythm)/100;
    }
    // Pitch classes relative to the lowest physical key. Octave offsets
    // from a preset or a calibrated controller cancel out on both sides.
    private static int pcs(int mask){return (mask | (mask>>>12) | (mask>>>24)) & 4095;}
    private static int pitches(int mask){
        int p=pcs(mask);
        return (p | (p<<12) | (p<<24)) & ((1<<27)-1);
    }
    private boolean twoHands(){return "hold".equals(lesson.kind) || "walk".equals(lesson.kind);}
    private int moving(int mask){
        return "walk".equals(lesson.kind)?Integer.lowestOneBit(mask):Integer.highestOneBit(mask);
    }
    private int stationary(int mask,int count){
        while(Integer.bitCount(mask)>count)mask^=moving(mask);
        return mask;
    }
    private boolean bassRequired(){
        if(!"chords".equals(lesson.kind))return true;
        if("drill/6".equals(lesson.id))return true; // regenerated inversions
        if(lesson.bassSteps>=0)return step<31 && (lesson.bassSteps & (1<<step))!=0;
        // Older packs mix root-position and slash symbols in these lessons.
        // Keep the illustrated bottom note in ambiguous rows.
        String id=lesson.id;
        return id.startsWith("c-inv/") || id.equals("chords/5") || id.equals("chords/6")
            || id.equals("c-colours/18") || id.equals("c-chroma/25") || id.equals("c-chroma/29")
            || id.equals("poly/6") || (id.startsWith("c-voices/3") && id.length()==11
            && id.charAt(10)<='4');
    }
    private boolean matches(int target){
        if(held!=struck || pcs(held)!=pcs(target) || Integer.bitCount(held)<Integer.bitCount(target))
            return false;
        if(twoHands()){
            int fixed=stationary(held,Integer.bitCount(target)-1);
            return pcs(fixed)==pcs(target^moving(target)) && pcs(held^fixed)==pcs(moving(target));
        }
        return !bassRequired() || pcs(Integer.lowestOneBit(target))==pcs(Integer.lowestOneBit(held));
    }
    // Keep the guide playable when the stationary hand chose a different
    // register. If the moving note will not fit, show the original grip so
    // both hands can be repositioned without changing the device octave.
    private int guide(int index){
        int[] row=lesson.steps[index];
        if(!adaptive || carried==0 || row[2]==0 || carried==row[2] || pcs(carried)!=pcs(row[2]))
            return row[0];
        int other=row[0]^row[2];
        if(!twoHands())return (other&carried)==0?other|carried:row[0];
        boolean below="walk".equals(lesson.kind);
        int options=pitches(other);
        if(below)options&=Integer.lowestOneBit(carried)-1;
        else options&=~((Integer.highestOneBit(carried)<<1)-1);
        return options==0?row[0]:carried|(below?Integer.highestOneBit(options):Integer.lowestOneBit(options));
    }
    private int continuation(){
        if(done())return 0;
        int fixed=lesson.steps[step][2];
        if(!adaptive || fixed==0)return held&fixed;
        if(twoHands())return stationary(held,Integer.bitCount(fixed));
        // The common C in c-chords can move to any octave. Carry one key.
        return Integer.lowestOneBit(held&pitches(fixed));
    }
    // Return true if this edge completed a step. Note Off is never a mistake.
    boolean edge(int key, boolean down, int when){
        if(key<0 || key>=27)return false;
        int bit=1<<key;
        if(((held&bit)!=0)==down)return false;
        if(down)held|=bit;
        else held&=~bit;
        if(free || done())return false;
        if(resync){if(held==0)resync=false;return false;}
        int target=lesson.steps[step][0];
        boolean melody=adaptive && "melody".equals(lesson.kind);
        if(down){
            if((bit&(adaptive?pitches(target):target))==0){errors++;wrong|=bit;return false;}
            if(onset<0){
                onset=when&65535;
                rawOnset=when;
                if(lesson.rhythm>0)hostOnset=System.nanoTime();
            }
            struck|=bit;
        }else{
            wrong&=~bit;
            struck&=~bit;
            carried&=~bit;
            if((struck&~(adaptive?carried:lesson.steps[step][2]))==0)onset=-1;
        }
        // A written tune advances at each new onset even in legato.
        // Every other grip needs all fresh attacks except explicit carries.
        if(onset<0)return false;
        if(adaptive){
            if(melody ? !down : !matches(target))return false;
        }else if(held!=target || struck!=target)return false;
        // The first attack establishes the beat. Sustained chord tones
        // count as continuations only when the exercise explicitly asks.
        pulse();
        lastDelay=lastWindow=0;
        if(expected>=0){
            lastDelay=(short)(onset-expected);
            int deviation=Math.abs(lastDelay);
            totalDeviation+=deviation;
            lastWindow=Math.max(55,lesson.steps[step-1][1]/8);
            rhythmLoss+=Math.min(25,Math.max(0,deviation-lastWindow)*25/(2*lastWindow));
            times++;
        }
        expected=(onset+lesson.steps[step][1])&65535;
        ++step;
        struck=carried=continuation();
        onset=-1;
        wrong=0;
        return true;
    }
}
