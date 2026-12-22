// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.util.Arrays;
import static io.github.yukurguz.sloopprojects.Jam.*;

/** A suggested take and a live judge are deliberately separate. A student
 * can use another octave, play a new motif, invert chords or set a tempo.
 * Only live edges (and for two tasks the silence after them) are graded. */
final class JamCoach {
    private final Jam.Session s;
    private final String id;
    private final int[][] demo;
    private int seen,lastKey,heldChord,writing;
    private long last,silence,down;
    private boolean played;
    private final int[] line=new int[16];
    private final long[] at=new long[16];

    JamCoach(Jam.Session session){
        s=session;id=s.kind;demo=makePhrase();
    }
    void reset(){
        seen=writing=0;
        lastKey=heldChord=-1;
        last=silence=down=-1;
        played=false;
        s.total=demo.length;
        switch(id){
            case "":s.total=0;break;
            case "over":s.total=4;break;
            case "fire":s.total=2;break;
            case "space":s.total=3;break;
            case "virtuoso":s.total=4;break;
            case "legend":s.total=6;break;
        }
        guide();
    }
    private int bass(){
        int notes=(1<<s.root)|(1<<(s.root+12));
        for(int k=s.home&(s.home-1);k!=0;k&=k-1){
            int key=low(k);
            notes|=1<<(key+12<27?key+12:key);
        }
        return notes;
    }
    private int[] run(int count){
        int[] keys=new int[count];
        int n=s.mood.intervals.length;
        for(int i=0;i<count;i++){
            int position=i%(2*n);
            keys[i]=1<<s.degree(position>n?2*n-position:position);
        }
        return keys;
    }
    private int[] hands(){
        // Invert the left chord into the lowest twelve keys. This leaves
        // room for four different upper notes even on a five-tone scale.
        int left=s.keys(s.pcs(s.home))&4095;
        int right=s.scaleMask&~4095;
        int[] keys=new int[5];keys[0]=left;
        for(int i=1;i<keys.length;i++){
            keys[i]=left|Integer.lowestOneBit(right);right&=right-1;
        }
        return keys;
    }
    private int[] band(){
        // Place the accompaniment on the lower octave, with the same
        // three pitches available an octave above for the right hand.
        int[] triads=new int[3];
        int count=0;
        for(int d:new int[]{0,3,4,5,2,1,6}){
            int shape=s.keys(s.pcs(s.triad(d)))&4095;
            int firstGap=low(shape&(shape-1))-low(shape);
            if((shape&~s.scaleMask)==0&&firstGap!=6)triads[count++]=shape;
            if(count==3)break;
        }
        // The pentatonic and whole tone scales contain fewer than three
        // parent triads. Fill the gaps with in-scale suspended or augmented
        // chords rather than treating notes outside the mode as mistakes.
        for(int shape:new int[]{0x0a1,0x111,0x085}){
            for(int k=0;k<12 && count<3;k++){
                int rotated=((shape<<k)|(shape>>(12-k)))&4095;
                if((rotated&~s.scaleMask)!=0||rotated==triads[0]||rotated==triads[1])continue;
                if(low(rotated&(rotated-1))-low(rotated)<3)
                    rotated=(rotated&(rotated-1))|(Integer.lowestOneBit(rotated)<<12);
                triads[count++]=rotated;
            }
        }
        if(count==2){
            int chord=low(triads[0])<=low(triads[1])?triads[0]:triads[1];
            triads[count++]=(chord&(chord-1))|(Integer.lowestOneBit(chord)<<12);
        }
        int length=id.equals("fire")?24:id.equals("space")?48:id.equals("virtuoso")?72:144;
        int[] keys=new int[length];
        for(int i=0;i<length;i+=4){
            int left=triads[(i/4)%count],lowest=Integer.lowestOneBit(left),highest=Integer.highestOneBit(left);
            int middle=left^lowest^highest;
            // An upper inversion may put one octave doubling beyond key 27.
            // In that case turn back to the lower note of the right hand.
            if((highest<<12 & ALL)==0)highest=lowest;
            keys[i]=left;
            keys[i+1]=((i&4)==0?lowest:highest)<<12;
            keys[i+2]=middle<<12;
            keys[i+3]=((i&4)==0?highest:lowest)<<12;
        }
        return keys;
    }
    private int[] arrangements(){
        int n=s.mood.intervals.length;
        int[] keys;
        int one=1<<s.root,two=1<<s.degree(1),three=1<<s.degree(2),four=1<<s.degree(3);
        switch(id){
            case "":return s.progression.clone();
            case "tonic":return new int[]{one};
            case "home":case "arp":
                int third=Integer.lowestOneBit(s.home&(s.home-1));
                int fifth=Integer.highestOneBit(s.home);
                return id.equals("home")?new int[]{one,third,fifth}:new int[]{one,third,fifth,third,one};
            case "up":return run(n+1);
            case "down":
                keys=new int[n+1];
                for(int i=0;i<=n;i++)keys[i]=1<<s.degree(n-i);
                return keys;
            case "chord":return new int[]{s.home};
            case "bass":return new int[]{bass()};
            case "cadence":return new int[]{s.triad(3),s.home};
            case "motif":return new int[]{one,three,two,one,three,two};
            case "sequence":return new int[]{one,three,two,two,four,three};
            case "landing":return new int[]{one,three,two,one};
            case "breath":case "loud":return new int[]{one,two,three,two,three,four,two,one};
            case "thirds":
                keys=new int[4];
                for(int i=0;i<4;i++)keys[i]=(1<<s.degree(i))|(1<<s.degree(i+2));
                return keys;
            case "chords3":return new int[]{s.home,s.triad(3),s.triad(4)};
            case "over":return hands();
            case "colour":return new int[]{1<<s.colour,1<<s.nearest(s.colour,s.keys(s.pcs(s.home)))};
            case "wide":
                keys=new int[8];
                for(int i=0;i<8;i++)keys[i]=1<<s.degree((i*n+3)/7);
                return keys;
            case "steady":return run(8);
            case "fast":case "combo":return run(16);
            case "combo2":return run(32);
            case "combo4":return run(64);
            case "fire":case "space":case "virtuoso":case "legend":
                return band();
            default:throw new IllegalArgumentException(id);
        }
    }
    private int[][] makePhrase(){
        int[] keys=arrangements();
        int[][] steps=new int[keys.length][4];
        int beat=Math.round(60000f/s.bpm);
        for(int i=0;i<keys.length;i++){
            int span=beat,hold=0,gate;
            switch(id){
                case "":case "cadence":case "chords3":case "chord":case "bass":span=2*beat;break;
                case "over":if(i>0)hold=keys[0];break;
                case "fast":span=beat/2;break;
                case "fire":case "space":case "virtuoso":case "legend":
                    span=Math.min(240,beat/2);
                    if(i%4!=0){hold=keys[i-i%4];keys[i]|=hold;}
                    break;
                case "loud":span=Math.max(beat,660);break;
                default:break;
            }
            gate=span*3/4;
            if(id.equals("loud"))gate=i<4?150:span-65;
            if((id.equals("breath")||id.equals("landing"))&&i==3)span=gate+1100;
            steps[i][0]=keys[i];steps[i][1]=span;steps[i][2]=hold;steps[i][3]=gate;
        }
        return steps;
    }
    Lesson example(String uid){
        String title=s.task==null?s.progressionText:s.task.name;
        String kind="notes";
        int[][] steps=new int[demo.length][];
        for(int i=0;i<demo.length;i++){
            steps[i]=demo[i].clone();
            if(demo[i][2]!=0)kind="hold";
            else if(Integer.bitCount(demo[i][0])>1&&!kind.equals("hold"))kind="chords";
        }
        return new Lesson(uid,s.style.name,title,s.task==null?s.style.play:s.taskText,kind,s.bpm,steps);
    }

    private void guide(){
        if(s.complete||s.task==null){s.goalMask=0;return;}
        int example=demo[Math.min(demo.length-1,s.done)][0];
        switch(id){
            case "home":
                int left=s.home&~s.keys(seen);
                s.goalMask=Integer.lowestOneBit(left);break;
            case "landing":s.goalMask=s.done>=3?1<<s.root:s.nextMask;break;
            case "colour":
                s.goalMask=s.done>0?1<<s.nearest(lastKey,s.keys(s.pcs(s.home))):1<<s.colour;break;
            case "over":
                if(heldChord<0){s.goalMask=demo[0][0];break;}
                int rights=s.scaleMask&~s.keys(seen)&~((1<<(high(heldChord)+1))-1);
                s.goalMask=heldChord|Integer.lowestOneBit(rights);break;
            case "thirds":case "chords3":
                s.goalMask=0;
                for(int[] step:demo){
                    int k=id.equals("thirds")?low(step[0]):s.triadRoot(step[0]);
                    if((seen&(1<<k))==0){s.goalMask=step[0];break;}
                }
                break;
            case "motif":case "sequence":
                if(writing>=3){
                    int next=line[writing-3];
                    if(id.equals("sequence"))next=s.neighbour(next,1);
                    s.goalMask=next<0?s.nextMask:1<<next;
                }else s.goalMask=example;
                break;
            case "virtuoso":case "legend":case "fire":case "space":
            case "combo":case "combo2":case "combo4":case "steady":
                s.goalMask=s.nextMask;break;
            default:s.goalMask=example;
        }
    }
    private void check(){
        if(s.done>=s.total&&s.total>0){s.done=s.total;s.complete=true;}
        guide();
    }

    // SMK's meter and rank already have a single owner in PracticeStats.Jam.
    // Use its results rather than keeping a second XP or mood calculation.
    void meter(int combo,int mood,int rank,int skills){
        if(!played||s.complete)return;
        switch(id){
            case "combo":case "combo2":case "combo4":s.done=Math.max(0,combo);break;
            case "fire":case "space":s.done=Math.max(0,mood);break;
            case "virtuoso":case "legend":
                int need=id.equals("legend")?2:1;
                s.done=rank>=need?s.total:Math.min(Math.max(0,skills),s.total-1);
                break;
            default:return;
        }
        check();
    }
    private void remember(int key,long now,int length){
        if(writing==length){
            System.arraycopy(line,1,line,0,length-1);
            System.arraycopy(at,1,at,0,length-1);writing--;
        }
        line[writing]=key;at[writing++]=now;
    }
    private void phrase(int key,long now,boolean valid){
        if(!valid){writing=s.done=0;return;}
        remember(key,now,6);
        s.done=Math.min(3,writing);
        if(writing<3 || (line[0]==line[1]&&line[1]==line[2]))return;
        for(int i=3;i<writing;i++){
            int target=id.equals("sequence")?s.neighbour(line[i-3],1):line[i-3];
            if(line[i]!=target)break;
            s.done++;
        }
    }
    private void clock(int release,long now){
        if(s.held==0&&release!=0)silence=now;
        if(id.equals("landing")&&s.held==0&&silence>=0&&now-silence>=1000&&s.done==3){
            if(lastKey>=0&&s.pc(lastKey)==s.tonic&&writing>=4)s.done=4;
            else s.done=writing=0;
        }
        if(id.equals("loud")&&down>=0&&release!=0&&s.held==0){
            long duration=now-down;
            if(s.done<4)s.done=duration>0&&duration<250?s.done+1:0;
            else s.done=duration>=500?s.done+1:4;
            down=-1;
        }
    }
    void accept(int attack,int release,long now){
        if(s.complete||s.task==null)return;
        clock(release,now);
        if(id.equals("over")&&heldChord>=0&&(heldChord&s.held)!=heldChord){
            heldChord=-1;seen=s.done=0;
        }
        if(attack==0){if(release!=0||s.done>=s.total)check();return;}
        played=true;
        int key=high(attack),pc=s.pc(key),held=s.held,pcs=s.pcs(held);
        int home=s.chordPcs[s.tonic];
        boolean valid=(attack&~s.scaleMask)==0 && Integer.bitCount(attack)==1;
        long gap=last<0?0:now-last;
        switch(id){
            case "tonic":if(pc==s.tonic&&valid)s.done=1;break;
            case "home":
                if(Integer.bitCount(held)==1&&(home&(1<<pc))!=0)seen|=1<<pc;
                s.done=Integer.bitCount(seen);break;
            case "up":case "down":case "arp":
                if(pc==s.pc(low(demo[s.done][0]))&&Integer.bitCount(attack)==1)s.done++;
                else s.done=pc==s.tonic?1:0;
                break;
            case "chord":if(pcs==home)s.done=1;break;
            case "bass":
                if(s.pc(low(held))==s.tonic && s.pcs(held&(held-1))==home
                        && low(held&(held-1))-low(held)>=Math.min(5,low(bass()&(bass()-1))-s.root))s.done=1;
                break;
            case "steady":s.done=valid&&!s.offBeat?Math.min(s.done+1,s.groove):0;break;
            case "motif":case "sequence":phrase(key,now,valid);break;
            case "landing":
                if(gap>1800)writing=0;
                writing=valid?writing+1:0;s.done=Math.min(3,writing);
                break;
            case "thirds":
                int lower=low(held);
                int adjacent=s.neighbour(lower,1);
                if(Integer.bitCount(held)==2&&(held&~s.scaleMask)==0&&adjacent>=0&&s.neighbour(adjacent,1)==high(held))
                    seen|=1<<lower;
                s.done=Integer.bitCount(seen);break;
            case "chords3":
                int root=s.triadRoot(held);
                if(root>=0)seen|=1<<root;
                s.done=Integer.bitCount(seen);break;
            case "over":
                int below=held&~(1<<key);
                if(s.triadRoot(held)>=0&&Integer.bitCount(held)==3)heldChord=held;
                if(valid&&high(held)==key&&s.triadRoot(below)>=0&&Integer.bitCount(below)==3){
                    heldChord=below;seen|=1<<pc;s.done=Integer.bitCount(seen);
                }
                break;
            case "colour":
                if(s.done==1&&(home&(1<<pc))!=0
                        &&Math.abs(key-lastKey)==Math.abs(s.nearest(lastKey,s.keys(home))-lastKey))s.done=2;
                else s.done=(s.colourMask&(1<<key))!=0?1:0;
                break;
            case "breath":
                if(s.done==4)s.done=silence>=0&&now-silence>=1000?5:4;
                else s.done++;
                break;
            case "loud":down=now;break;
            case "cadence":
                if(s.triadRoot(held)>=0){
                    if(pcs!=home){s.done=1;down=now;}
                    else s.done=s.done==1&&now-down<10000?2:0;
                }
                break;
            case "wide":case "fast":
                if(!valid){writing=s.done=0;break;}
                remember(key,now,s.total);
                s.done=Math.min(writing,s.total-1);
                if(writing==s.total){
                    int min=26,max=0;
                    for(int i=0;i<writing;i++){min=Math.min(min,line[i]);max=Math.max(max,line[i]);}
                    if(id.equals("wide")?max-min>=12:now-at[0]<=4000)s.done++;
                }
                break;
            default:break;  // shared meter tasks
        }
        lastKey=key;last=now;silence=-1;
        check();
    }
}
