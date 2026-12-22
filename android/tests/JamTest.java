// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.util.*;
import static io.github.yukurguz.sloopprojects.Jam.*;

/** Plain JVM test. Pass the generated jam.json on the command line. */
public final class JamTest {
    private static long cases,steps,takes,meters;
    private static int fire,space,virtuoso,legend;
    private static String context="";
    private static void check(boolean ok,String rule){
        if(!ok)throw new AssertionError(rule+" ["+context+"]");
    }
    private static Jam open(String path,boolean en) throws Exception {
        try(InputStream in=new FileInputStream(path)){return Jam.load(in,en);}
    }
    private static int index(Jam j,String id){
        for(int i=0;i<j.tasks.length;i++)if(j.tasks[i].id.equals(id))return i;
        throw new AssertionError(id);
    }
    private static boolean meter(String id){
        switch(id){
            case "fire":case "space":case "virtuoso":case "legend":return true;
            default:return id.startsWith("combo");
        }
    }
    private static void shape(Session s){
        int count=0;
        for(int p=0;p<12;p++){
            int keys=s.chordMasks[p];
            if(keys==0){check(s.chords[p].isEmpty(),"missing keys");continue;}
            count++;
            check(s.chords[p].startsWith(NOTES[p]),"chord root");
            check(Integer.bitCount(keys)==3&&(keys&~ALL)==0&&s.pc(low(keys))==p,"triad voicing");
            int third=low(keys&(keys-1))-low(keys),fifth=high(keys)-low(keys);
            check((third==3||third==4)&&fifth>=6&&fifth<=8,"spelling");
            for(int k=keys;k>0;k&=k-1){
                boolean found=false;
                for(int d:s.mood.chordScale)found|=s.pc(low(k))==(s.tonic+d)%12;
                check(found,"chord escaped parent scale");
            }
        }
        check(count==7&&s.progression.length>=2&&s.progressionText.length()>0,"seven sectors");
        for(int c:s.progression)check(s.triadRoot(c)>=0,"foreign progression chord");
        check(s.scaleMask==s.keys(s.mood.sets[s.tonic]),"scale");
        check(s.tier(s.root)==3&&s.nextMask!=0&&s.advice.length()>0,"opening hint");
        for(int k=0;k<27;k++)check((s.tier(k)>0)==((s.scaleMask&(1<<k))!=0),"tier");
    }
    private static void example(Session s,Lesson l){
        int prev=0;
        check(l.bpm>0&&l.bpm<=400&&l.steps.length>0,"tempo");
        check(!s.taskText.contains("%")&&!s.why.contains("%"),"unfilled placeholder");
        check(s.task==null||s.goalMask!=0,"first target");
        for(int[] row:l.steps){
            int mask=row[0],hold=row[2];
            check(mask!=0&&(mask&~ALL)==0&&hold!=mask,"playable new attack");
            check(hold==(hold&mask&prev),"tied notes");
            check(row[1]>0&&row[1]<=10000&&row[3]>0&&row[3]<=row[1],"gate");
            steps++;
            prev=mask;
        }
        cases++;
    }
    private static void perform(Session s,Lesson l,boolean edgeMode){
        long clock=6_500_000_000L;
        int held=0;
        TrainerPractice p=new TrainerPractice(l);
        PracticeJam judge=new PracticeJam();
        s.reset();
        for(int i=0;i<l.steps.length;i++){
            int[] e=l.steps[i];
            check(held==e[2],"test player tie");
            if(!edgeMode)s.update(e[0],clock);
            for(int keys=e[0]&~held;keys!=0;keys&=keys-1){
                int k=low(keys);held|=1<<k;
                p.edge(k,true,(int)clock);
                if(edgeMode)s.update(held,clock);
                judge.stroke(s.base+k,held,s.base,s.tier(k),s.offBeat,-3,s.groove,s.chord,clock,false);
                s.meter(judge.combo,judge.mood,judge.rank,judge.skills);
            }
            check((s.nextMask&~s.scaleMask)==0&&s.nextMask!=0,"suggestion outside mode");
            check((s.goalMask&~ALL)==0,"goal outside keyboard");
            int nextHold=i+1<l.steps.length?l.steps[i+1][2]:0;
            for(int off=held&~nextHold;off!=0;off&=off-1){
                int k=low(off);held&=~(1<<k);
                p.edge(k,false,(int)(clock+e[3]));
                if(edgeMode||held==nextHold)s.update(held,clock+e[3]);
            }
            clock+=e[1];
            s.update(held,clock);
        }
        check(p.done()&&p.errors==0&&p.score()==100,"TrainerPractice");
        if(meter(s.kind)){
            meters++;
            if(s.kind.startsWith("combo"))check(s.complete,"live combo");
            if(s.complete)switch(s.kind){case "fire":fire++;break;case "space":space++;break;case "virtuoso":virtuoso++;break;case "legend":legend++;break;}
            if(!s.complete){
                throw new AssertionError(context+" mood="+judge.mood+" count="+s.done+" rank="+judge.rank+
                        " skills="+judge.skills+" edgeMode="+edgeMode);
            }
        }else if(s.task!=null){
            if(!s.complete)throw new AssertionError(context+" progress "+s.done+"/"+s.total+
                    " edgeMode="+edgeMode+" "+Arrays.deepToString(l.steps));
            check(s.goalMask==0,"goal should clear");
        }else check(!s.complete&&s.goalMask==0,"unscored free mode");
        s.reset();
        s.meter(64,3,2,7);
        check(!s.complete&&s.done==0&&s.held==0,"unearned achievement after reset");
        takes++;
    }
    private static void exercise(Jam j,boolean full){
        check(j.styles.length==67&&j.moods.length==18&&j.tasks.length==27,"catalog size");
        for(int x=0;x<j.styles.length;x++){
            Style style=j.styles[x];
            check(style.name.length()>0&&style.play.length()>0&&style.guide.length()>0,"style hints");
            for(int m=0;m<18;m++)for(int t=0;t<12;t++){
                if(!full&&(m!=style.mood||t!=style.tonic))continue;
                int base=53;
                for(int g=-1;g<27;g++){
                    Session s=j.session(x,t,m,g,base);
                    Lesson l=s.lesson();context=l.id;
                    if(g<0)shape(s);
                    example(s,l);
                    if(x==(m*12+t)%67 || t==style.tonic&&m==style.mood){
                        perform(s,l,true);
                        perform(s,l,false);
                    }
                }
            }
        }
    }
    private static void boundary(Jam j){
        for(int b=36;b<48;b++)for(int m=0;m<18;m++)for(int t=0;t<12;t++){
            Session s=j.session(0,t,m,-1,b);
            context="base "+b+" m "+m+" tonic "+t;
            shape(s);
            long time=40000;
            for(int i=0;i<=s.mood.intervals.length;i++)s.update(1<<s.degree(i),time+=300);
            check(s.detected.equals(NOTES[t]+" · "+s.mood.scale),"mode recognition");
            s.reset();
            for(int k:new int[]{0,1,26,25,3,5,22}){
                s.update(1<<k,time+=300);
                check(s.nextMask!=0&&(s.nextMask&~s.scaleMask)==0,"edge pitch suggestion");
                s.update(0,time+=150);
            }
            s.update(0,time+6100);
            check(s.harmonyMask==s.home,"release harmony after pause");
        }
    }
    private static int key(int midi){return 1<<(midi-53);}
    private static void checks(Jam j){
        context="recognition";
        Session s=j.session(0,0,0,-1,53);
        int c=key(60)|key(64)|key(67),c6=c|key(69);
        s.update(c,0);check(s.chord.equals("C"),"C");
        s.update(key(64)|key(67)|key(72),10);check(s.chord.equals("C/E"),"C/E");
        s.update(c6,20);check(s.chord.equals("C6"),"C6");
        s.update(c|key(57),30);check(s.chord.equals("Am7"),"Am7");
        s.update(c|key(71),40);check(s.chord.equals("Cmaj7"),"Cmaj7");
        s.update(0,50);check(s.chord.isEmpty(),"stale chord");
        s.reset();
        for(int i=0;i<8;i++)s.update(1<<s.degree(i),300L*i);
        check(s.detected.equals("C · "+j.moods[0].scale),"C major");
        s.update(key(61),2600);
        check((s.nextMask&~(key(60)|key(62)))==0,"outside note");
        s.reset();s.update(key(60),0);s.update(key(72),400);check(s.nextMask==key(71),"after leap");
        s=j.session(0,0,0,index(j,"motif"),53);
        int i=0;for(int midi:new int[]{60,60,60,60,60,60})s.update(key(midi),100*i++);
        check(!s.complete,"polling is not playing");
        for(int midi:new int[]{64,67,65,64,67,65}){
            s.update(key(midi),400L*++i);s.update(0,400L*i+200);
        }
        check(s.complete,"improvised motif");
        s=j.session(0,0,0,index(j,"loud"),53);
        for(int n=0;n<10;n++){s.update(key(60),n*1000);s.update(0,n*1000+350);}
        check(s.done==0,"articulation rejects medium notes");
        s=j.session(0,0,0,index(j,"landing"),53);
        for(int n=0;n<4;n++){s.update(key(60),n*400);s.update(0,n*400+200);}
        s.update(0,2399);check(!s.complete,"early landing");
        s.update(0,2400);check(s.complete,"one second of silence");
        s=j.session(0,0,0,index(j,"steady"),53);
        for(int n=0;n<6;n++){s.update(key(60),n*400);s.update(0,n*400+200);}
        s.update(key(60),3000);check(s.offBeat&&s.done==0,"rhythmic break");
        s=j.session(0,0,0,index(j,"chord"),53);
        s.update(key(64)|key(67)|key(72),20);check(s.complete,"alternative voicing");
    }
    private static void advice(Jam j){
        Session s=j.session(0,0,0,-1,53);
        context="coach "+(j.en?"EN":"RU");
        int c=key(60)|key(64)|key(67);
        long t=1000;
        for(int midi:new int[]{61,63,66}){
            s.update(key(midi),t);s.update(0,t+110);t+=350;
        }
        check(s.advice.contains(j.en?"Outside":"вне лада"),"three misses");
        s.update(0,t+6500);
        check(s.advice.contains(j.en?"Start":"Начни")&&s.detected.isEmpty(),"expired history");
        s.reset();
        t=0;
        for(int gap:new int[]{400,860,200,690,420}){
            s.update(key(60),t);s.update(0,t+90);t+=gap;
        }
        check(s.advice.contains(j.en?"pulse":"Пульс"),"three timing slips");
        s.reset();t=0;
        for(int i=0;i<6;i++){
            s.update(key(i%2==0?60:62),t);s.update(0,t+120);t+=320;
        }
        check(s.advice.contains(j.en?"repeating":"по кругу"),"only two notes");
        check((s.nextMask&(key(60)|key(62)))==0,"suggest a third note");
        s.reset();t=0;
        for(int i=0;i<3;i++){
            s.update(c,t);s.update(0,t+120);t+=600;
        }
        check(s.advice.contains(j.en?"three times":"трижды")&&s.advice.contains("F"),"repeat triad");
        s.reset();t=0;
        for(int i=0;i<10;i++){
            s.update(key(60+(i%3)*2),t);s.update(0,t+110);t+=320;
        }
        check(s.advice.contains(j.en?"Narrow":"Узкий"),"narrow phrase");
        check(s.nextMask==key(67),"higher chord tone");
        s.reset();
        s.update(key(60),0);
        for(int i=0;i<40;i++)s.update(key(60),i*120L);
        check(!s.advice.contains(j.en?"repeating":"по кругу"),"polling should not fake repetition");
    }
    public static void main(String[] args) throws Exception {
        Jam ru=open(args[0],false),en=open(args[0],true);
        checks(ru);checks(en);advice(ru);advice(en);boundary(ru);
        exercise(ru,true);exercise(en,false);
        System.out.println("demo alone -> "+fire+" fire, "+space+" space, "+virtuoso+" virtuoso, "+legend+" legend");
        System.out.printf(Locale.ROOT,"PASS - 67 styles, 18 modes, 12 tonics, 27 tasks + free play, RU/EN%n"+
                "%d lessons, %d steps, %d replayed takes (%d shared meter cases), 2592 shifted layouts%n",
                cases,steps,takes,meters);
    }
}
