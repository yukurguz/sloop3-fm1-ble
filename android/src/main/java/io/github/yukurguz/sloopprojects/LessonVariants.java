// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Regenerate the keyboard part of SMK's drill shelf on the FM-1.
 * The remaining three drills are SLOOP missions, not keyboard lessons.
 * A seed describes a full attempt, independent of language or speed. */
final class LessonVariants {
    private static final int LOW=53,HIGH=79;
    private static final String[] KINDS={
        "notes","notes","notes","chords","chords","chords","chords","bass","chords","notes","drums"
    };
    private static final String[] PITCH={"C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B"};
    private static final int[] WHITE={0,2,4,5,7,9,11};
    private static final int[] SKIPS={2,4,5,7}; // diatonic third, fifth, sixth, octave
    private static final int[] TONICS={0,7,2,9,5,10};
    private static final int[] DEGREE={0,5,7,9,2,4};
    private static final String[] ROMAN={"I","IV","V","vi","ii","iii"};
    private static final int[][] LOOPS={
        {0,2,3,1},{3,1,0,2},{0,3,1,2},{4,2,0,3},{0,1,3,2},{3,4,2,0},
        {0,5,1,2},{1,2,5,3},{0,2,1,2},{3,2,1,2},{0,1,0,2},{4,1,0,2}
    };
    private static final int[][] SCALES={
        {0,2,4,5,7,9,11,12}, {0,2,3,5,7,8,10,12}, {0,2,4,7,9,12},
        {0,3,5,7,10,12}, {0,3,5,6,7,10,12}, {0,2,3,5,7,9,10,12}, {0,2,4,5,7,9,10,12}
    };
    private static final int[] SCALE_TYPES={0,0,0,0,1,1,1,2,3,3,4,5,6};
    private static final int[] SCALE_STARTS={60,55,53,62,57,64,62,60,57,64,57,62,55};
    private static final String[] SCALE_RU={
        "До мажор","Соль мажор","Фа мажор","Ре мажор","Ля минор","Ми минор","Ре минор",
        "Мажорная пентатоника от C","Минорная пентатоника от A","Минорная пентатоника от E",
        "Блюзовая гамма от A","Дорийский лад от D","Миксолидийский лад от G"
    };
    private static final String[] SCALE_EN={
        "C major","G major","F major","D major","A minor","E minor","D minor",
        "C major pentatonic","A minor pentatonic","E minor pentatonic","A blues","D Dorian","G Mixolydian"
    };
    // One symbol per eighth note. Lowercase and X are simultaneous hits.
    private static final String[] BEATS={
        "kHsHkHsHkHsHkHsH","kHsHHksHkHsHHksH","kOXOkOXOkOXOkOXO","kHsHkksHkHsHkksH",
        "kHskHksHkHskHksH","kHHHsHHHkHkHsHHH","kHsHHkskkHsHHksH","kksHkHsHkksHkHsT",
        "kHcHkHcHkHcHkkcH","kHHkHHsHkHHkHsHH","HHHHrHHHHHHHrHHH","kHaHHkaHkHakHHaH"
    };

    private static int number(Lesson l){
        if(l!=null)for(int i=0;i<KINDS.length;i++)
            if(KINDS[i].equals(l.kind) && ("drill/"+i).equals(l.id))return i;
        return -1;
    }
    static boolean supports(Lesson l){return number(l)>=0;}

    static Lesson generate(Lesson l,boolean en,long seed){
        int n=number(l);
        if(n<0)return l;
        LessonVariants v=new LessonVariants(seed,en);
        int[] masks;
        switch(n){
            case 0:case 1:masks=v.singleNotes(n==0);break;
            case 2:masks=v.intervals();break;
            case 9:masks=v.scale();break;
            case 10:masks=v.drums();break;
            default:masks=v.harmony(n);
        }
        int[][] steps=new int[masks.length][3];
        int elapsed=0;
        double unit=60000.0/(l.bpm*(n>=9?2:1));
        for(int i=0;i<masks.length;i++){
            int next=(int)Math.round(unit*(i+1));
            steps[i][0]=masks[i];steps[i][1]=next-elapsed;
            elapsed=next;
        }
        int bassSteps=n==6?(1<<steps.length)-1:("chords".equals(l.kind)?0:-1);
        Lesson out=new Lesson(l.id,l.stage,l.title,v.hint,l.kind,l.bpm,steps,bassSteps,l.rhythm);
        out.best=l.best;
        return out;
    }

    private long state;
    private final boolean en;
    private String hint;

    private LessonVariants(long seed,boolean en){
        state=Math.floorMod(seed,2147483647L);
        if(state==0)state=1;
        this.en=en;
    }

    // Park–Miller, as used by the source drills. The RNG is local to one
    // attempt so previewing a lesson cannot consume another lesson's seed.
    private int roll(int size){
        state=state*16807%2147483647;
        return (int)(state%size);
    }
    private int[] choose(int size,int count){
        int[] picks=new int[count];
        for(int i=0;i<count;i++){
            do{picks[i]=roll(size);}while(i>0 && picks[i]==picks[i-1]);
        }
        return picks;
    }

    private static int key(int midi){
        if(midi<LOW || midi>HIGH)throw new IllegalArgumentException("FM-1 key");
        return 1<<(midi-LOW);
    }
    private static String notes(int mask){
        StringBuilder result=new StringBuilder();
        for(int m=LOW;m<=HIGH;m++)if((mask&key(m))!=0){
            if(result.length()>0)result.append(" + ");
            result.append(PITCH[m%12]);
        }
        return result.toString();
    }

    private int[] singleNotes(boolean white){
        int[] seq=choose(white?7:12,12);
        for(int i=0;i<seq.length;i++)seq[i]=key(60+(white?WHITE[seq[i]]:seq[i]));
        String start=notes(seq[0])+" → "+notes(seq[1])+" → "+notes(seq[2]);
        hint=start+(white?(en?". Use the white keys. Play one note on each beat.":". Играй по одной белой клавише на каждую долю.")
                         :(en?". Use both black and white keys. Keep QNT off.":". Играй и на чёрных, и на белых клавишах. Выключи QNT."));
        return seq;
    }

    private int[] intervals(){
        int[] a=new int[10],b=new int[10];
        int low=HIGH,high=LOW;
        for(int i=0;i<a.length;i++){
            do{
                int from=roll(7),to=from+SKIPS[roll(4)];
                a[i]=60+WHITE[from];b[i]=60+WHITE[to%7]+12*(to/7);
            }while(i>0 && a[i]==a[i-1] && b[i]==b[i-1]);
            low=Math.min(low,a[i]);high=Math.max(high,b[i]);
        }
        // Shift the phrase as one when possible, otherwise shift complete
        // pairs only. An octave must never collapse to a single key.
        int[] seq=new int[a.length];
        for(int i=0;i<a.length;i++){
            int shift=high>HIGH && (low-12>=LOW || b[i]>HIGH)?-12:0;
            seq[i]=key(a[i]+shift)|key(b[i]+shift);
        }
        hint=notes(seq[0])+(en?". Play each pair together. Use both hands for octaves."
                :". Бери каждую пару вместе. Октавы удобно играть двумя руками.");
        return seq;
    }

    private int[] scale(){
        int pick=roll(SCALE_TYPES.length);
        int[] shape=SCALES[SCALE_TYPES[pick]];
        int[] seq=new int[2*shape.length-1];
        for(int i=0;i<shape.length;i++)seq[i]=seq[seq.length-1-i]=key(SCALE_STARTS[pick]+shape[i]);
        hint=(en?SCALE_EN:SCALE_RU)[pick]+(en?". Play up and back in eighth notes. Play the top key once."
                :". Играй вверх и обратно восьмыми. Верхнюю ноту сыграй один раз.");
        return seq;
    }

    private static String name(int pitch){
        return pitch==10?"B♭":pitch==3?"E♭":PITCH[pitch];
    }

    private static int voicing(int root,boolean minor,int inversion,boolean bass,int seventh){
        int[] pcs={root,(root+(minor?3:4))%12,(root+7)%12};
        if(inversion>0){
            int bottom=pcs[inversion],top=0,mask=0;
            for(int pc:pcs)top=Math.max(top,(pc-bottom+12)%12);
            int base=(60+bottom+top<=HIGH?60:48)+bottom;
            for(int pc:pcs)mask|=key(base+(pc-bottom+12)%12);
            return mask;
        }
        int offset=60+root;
        if(offset+(seventh==0?7:seventh)>HIGH)offset-=12;
        if(bass && offset-12<LOW){
            if(offset+19<=HIGH)offset+=12;
            else return key(offset)|key(offset+(minor?3:4))|key(offset+7)|key(offset+12);
        }
        int mask=key(offset)|key(offset+(minor?3:4))|key(offset+7);
        if(bass)mask|=key(offset-12);
        if(seventh!=0)mask|=key(offset+seventh);
        return mask;
    }

    // F and G allow a higher bass while retaining the complete chord on
    // the right hand. Minimize leaps over the entire eight-chord sequence,
    // with the same cost and tie-breaking as the offline course exporter.
    private static void connectBass(int[] seq){
        int[][] cost=new int[seq.length][2],parent=new int[seq.length][2];
        int[] low=new int[seq.length];
        for(int i=0;i<seq.length;i++){
            low[i]=Integer.numberOfTrailingZeros(seq[i])+LOW;
            for(int octave=0;octave<2;octave++){
                int pitch=low[i]+12*octave;
                cost[i][octave]=Integer.MAX_VALUE;
                if(pitch+12>HIGH)continue;
                if(i==0){cost[i][octave]=0;continue;}
                for(int prev=0;prev<2;prev++){
                    if(cost[i-1][prev]==Integer.MAX_VALUE)continue;
                    int leap=Math.abs(pitch-low[i-1]-12*prev),large=Math.max(0,leap-7);
                    int score=cost[i-1][prev]+leap*leap+20*large*large;
                    if(score<cost[i][octave]){
                        cost[i][octave]=score;
                        parent[i][octave]=prev;
                    }
                }
            }
        }
        int last=seq.length-1,octave=cost[last][1]<cost[last][0]?1:0;
        for(int i=last;i>=0;i--){
            if(octave==1)seq[i]=(seq[i]^key(low[i]))|key(low[i]+24);
            octave=parent[i][octave];
        }
    }

    private int[] harmony(int drill){
        int tonic=0;
        int[] degrees;
        if(drill==4){
            tonic=TONICS[1+roll(TONICS.length-1)];
            degrees=new int[8];
            int[] middle=choose(5,6);
            for(int i=0;i<middle.length;i++)degrees[i+1]=middle[i]+1;
        }else if(drill==5){
            tonic=TONICS[roll(TONICS.length)];
            int[] loop=LOOPS[roll(LOOPS.length)];
            degrees=new int[8];
            for(int i=0;i<degrees.length;i++)degrees[i]=loop[i%4];
        }else degrees=choose(drill==6?12:6,drill==6||drill==7?8:10);

        int[] seq=new int[degrees.length];
        String[] chord=new String[degrees.length];
        for(int i=0;i<degrees.length;i++){
            int pick=degrees[i];
            int d=drill==6?pick/2:pick;
            int root=(tonic+DEGREE[d])%12;
            boolean minor=d>=3;
            int seventh=0,inv=drill==6?1+pick%2:0;
            if(drill==8){
                root=WHITE[d];minor=d==1||d==2||d==5;
                seventh=d==0||d==3?11:10;
            }
            seq[i]=voicing(root,minor,inv,drill==7,seventh);
            chord[i]=name(root)+(minor?"m":"")+(seventh==11?"maj7":seventh==10?"7":"");
            if(inv!=0)chord[i]+="/"+PITCH[(LOW+Integer.numberOfTrailingZeros(seq[i]))%12];
        }
        if(drill==4){
            hint=name(tonic)+(en?" major. Begin and end on the tonic. ":" мажор. Начни и закончи тоникой. ")+String.join(" → ",chord);
        }else if(drill==5){
            StringBuilder stages=new StringBuilder(),line=new StringBuilder();
            for(int i=0;i<4;i++){
                if(i>0){stages.append(' ');line.append(" → ");}
                stages.append(ROMAN[degrees[i]]);line.append(chord[i]);
            }
            hint=name(tonic)+(en?" major · ":" мажор · ")+stages+". "+line+(en?". Play twice.":". Сыграй дважды.");
        }else if(drill==6){
            hint=chord[0]+" · "+notes(seq[0])+(en?". Keep the note after / lowest.":". Внизу всегда нота после /.");
        }else if(drill==7){
            connectBass(seq);
            hint=chord[0]+(en?". Left hand on the lowest note, right hand on the three higher ones."
                    :". Левой рукой бери нижнюю ноту, правой — три верхние одновременно.");
        }else{
            hint=chord[0]+" · "+notes(seq[0])+(drill==8?(en?". Press all four keys together.":". Играй четыре ноты вместе.")
                    :(en?". Press all three keys together.":". Играй три ноты вместе."));
        }
        return seq;
    }

    private int[] drums(){
        // Pad positions follow app/harmony.c WKEY and app/midi.c GM_OUT.
        final int kick=1,snare=1<<4,clap=1<<6,hat=1<<7,open=1<<9,rim=1<<12,tom=1<<16;
        String pattern=BEATS[roll(BEATS.length)];
        int[] seq=new int[pattern.length()];
        int used=0;
        for(int i=0;i<seq.length;i++){
            switch(pattern.charAt(i)){
                case 'k':seq[i]=kick|hat;break;
                case 's':seq[i]=snare|hat;break;
                case 'c':seq[i]=kick|clap;break;
                case 'r':seq[i]=kick|rim;break;
                case 'a':seq[i]=clap|hat;break;
                case 'X':seq[i]=kick|snare;break;
                case 'H':seq[i]=hat;break;
                case 'O':seq[i]=open;break;
                case 'T':seq[i]=tom;break;
                default:throw new AssertionError("Invalid beat");
            }
            used|=seq[i];
        }
        int[] parts={kick,snare,clap,hat,open,rim,tom};
        String[] labels={"1 KICK","3 SNARE","4 CLAP","5 HAT","6 OPEN","8 RIM","10 TOM L"};
        StringBuilder keys=new StringBuilder();
        for(int i=0;i<parts.length;i++)if((parts[i]&used)!=0){
            if(keys.length()>0)keys.append(", ");
            keys.append(labels[i]);
        }
        hint=(en?"Track 5. White keys from the left — ":"Дорожка 5. Белые клавиши слева — ")+keys+
                (en?". Strike pairs together.":". Бери пары вместе.");
        return seq;
    }
}
