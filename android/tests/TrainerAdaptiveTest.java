// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.nio.file.Files;
import java.nio.file.Path;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** JDK 17. Pass lessons.json from the local keyboard export, as for TrainerPracticeTest. */
public final class TrainerAdaptiveTest {
    private static int checks,steps,shifted,carries,runs;
    private static void check(boolean ok,String where){
        if(!ok)throw new AssertionError(where);
        checks++;
    }
    private static int keys(int... positions){
        int mask=0;
        for(int key:positions)mask|=1<<key;
        return mask;
    }
    private static Lesson make(String id,String kind,int... grips){
        int[][] rows=new int[grips.length][];
        for(int i=0;i<grips.length;i++)rows[i]=new int[]{grips[i],500,0};
        return new Lesson(id,"","","",kind,120,rows);
    }
    private static void release(TrainerPractice p,int keep,int at){
        for(int bits=p.held&~keep;bits!=0;bits&=bits-1)
            check(!p.edge(Integer.numberOfTrailingZeros(bits),false,at),"unexpected release");
    }
    private static void play(TrainerPractice p,int mask,int at,boolean reverse){
        int before=p.step;
        for(int bits=mask&~p.held;bits!=0;){
            int key=reverse?31-Integer.numberOfLeadingZeros(bits):Integer.numberOfTrailingZeros(bits);
            bits^=1<<key;
            check(p.edge(key,true,at)==(bits==0),p.lesson.id+" step "+before+" key "+key);
            check(!p.edge(key,true,at),"injected duplicate");
        }
        check(p.step==before+1,p.lesson.id+" missed step "+before);
    }
    private static void one(Lesson lesson,boolean reverse){
        TrainerPractice p=new TrainerPractice(lesson,true);
        int at=65500;
        p.snapshot(0);
        for(int i=0;i<lesson.steps.length;){
            // Move a whole continuous phrase as one. A tied hand never
            // silently jumps register between successive notes.
            int j=i+1,occupied=lesson.steps[i][0];
            while(j<lesson.steps.length && lesson.steps[j][2]!=0)occupied|=lesson.steps[j++][0];
            int move=!p.adaptive?0:occupied<1<<15?12:(occupied&4095)==0?-12:0;
            for(;i<j;i++){
                int[] row=lesson.steps[i];
                int mask=move<0?row[0]>>>12:row[0]<<move;
                int keep=move<0?row[2]>>>12:row[2]<<move;
                release(p,keep,at-1);
                check(p.sustain()==keep && p.held==keep,"continuation "+lesson.id);
                check((p.current()&keep)==keep && p.current()!=0,"guide "+lesson.id);
                play(p,mask,at,reverse);
                at+=row[1];
                if(move!=0)shifted++;
                if(keep!=0)carries++;
                steps++;
            }
        }
        release(p,0,at);
        check(p.done() && p.score()==100 && p.errors==0 && p.sustain()==0,lesson.id);
        runs++;
    }
    private static void catalog(Path file)throws Exception{
        JSONArray data=new JSONArray(Files.readString(file));
        int eligible=0,bass=0,drills=0,rhythmic=0;
        for(int i=0;i<data.length();i++){
            JSONObject o=data.getJSONObject(i);
            Lesson l=LessonIO.from(o,false),slow=LessonIO.from(o,true).atSpeed(25);
            check(!new TrainerPractice(l).adaptive && !new TrainerPractice(l,false).adaptive,"default "+l.id);
            check(TrainerPractice.canAdapt(l)!=l.kind.equals("drums"),"eligibility "+l.id);
            if(TrainerPractice.canAdapt(l))eligible++;
            if(l.bassSteps>0)bass++;
            check(l.bassSteps==slow.bassSteps,"speed retained bass");
            if(l.rhythm>0){rhythmic++;meter(l);}
            one(l,false);
            one(slow,true);
            if(LessonVariants.supports(l)){
                drills++;
                for(int seed=0;seed<16;seed++)
                    one(LessonVariants.generate(l,(seed&1)!=0,seed),seed%3==0);
            }
        }
        check(data.length()==726 && eligible==656 && bass==52 && drills==11,"course coverage");
        check(rhythmic==243,"rhythmic coverage");
        System.out.println("PASS actual BPM for "+rhythmic+" metered lessons at 25/100/125%, wrapped clocks and interrupted attempts");
        check(shifted>0 && carries>0,"transpositions");
        System.out.printf("PASS %d eligible + %d literal, %d bass lessons, %d drills, %d runs, %d steps, %d shifted, %d ties%n",
                eligible,data.length()-eligible,bass,drills,runs,steps,shifted,carries);
    }
    private static int bpm(Lesson l,int... attacks){
        TrainerPractice p=new TrainerPractice(l);
        p.snapshot(0);
        for(int onset:attacks){
            int[] next=l.steps[p.step];
            release(p,next[2],onset-1);
            play(p,next[0],onset,true);
            if(p.step<4)check(p.playedBpm()==-1,"too few attacks");
        }
        return p.playedBpm();
    }
    private static void tempo(){
        int[][] rows={{1,250,0},{1,500,0},{2,250,0},{4,1000,0}};
        Lesson l=new Lesson("melody/1","","","","melody",120,rows,0,2);
        check(bpm(l,0,300,900,1200)==100,"variable note values");
        check(bpm(l.atSpeed(25),0,300,900,1200)==100,"selected speed independent");
        check(bpm(l.atSpeed(125),65400,164,764,1064)==100,"wire clock wrap");
        int max=Integer.MAX_VALUE;
        check(bpm(l,max-100,max+200,max+800,max+1100)==100,"32-bit host wrap");
        check(bpm(l,0,300,65536+900,65536+1200)==-1,"one hidden host wrap");
        check(bpm(l,0,300,300,1200)==-1,"zero gap");
        check(bpm(l,0,300,6090,6390)==-1,"large pause");
        check(bpm(l,0,30,90,120)==-1,"implausibly fast");
        check(bpm(make("midi/1","melody",1,1,2,4),0,300,900,1200)==-1,"no metrical source");
        TrainerPractice p=new TrainerPractice(l);
        play(p,1,0,false);
        p.snapshot(1);
        release(p,0,20);
        play(p,1,300,false);
        release(p,0,305);
        play(p,2,900,false);
        release(p,0,905);
        play(p,4,1200,false);
        check(p.done() && p.playedBpm()==-1,"interrupted metronome");
        Lesson chords=new Lesson("chords/1","","","","chords",120,new int[][]{
                {3,500,0},{3,500,0},{3,500,0},{3,500,0}},0,1);
        p=new TrainerPractice(chords);
        for(int i=0;i<4;i++){
            release(p,0,500*i-1);
            check(!p.edge(0,true,500*i),"chord first attack");
            check(p.edge(1,true,500*i+i*30),"chord completed");
        }
        check(p.playedBpm()==120,"chord finishing delays");
    }
    private static void meter(Lesson lesson){
        int[] attacks=new int[lesson.steps.length];
        int units=0;
        for(int i=0;i<attacks.length;i++){
            attacks[i]=(65000+(int)Math.round(units*60000.0/lesson.rhythm/111))&65535;
            units+=Math.round(lesson.steps[i][1]*lesson.bpm*lesson.rhythm/60000f);
        }
        for(int speed:new int[]{25,100,125})
            check(bpm(lesson.atSpeed(speed),attacks)==(attacks.length<4?-1:111),"meter "+lesson.id);
    }
    private static void safety(){
        for(String id:new String[]{"midi/0","mission-1","compositions/4","ownmelody/1","arcade/5",
                "sloop/0","start/1","jam/0","melody/0/part1","c-bass/invalid","drums/0"}){
            TrainerPractice p=new TrainerPractice(make(id,"melody",1),true);
            check(!p.adaptive && !p.edge(12,true,5) && p.errors==1,id);
        }
        TrainerPractice p=new TrainerPractice(make("drill/10","drums",1),true);
        check(!p.adaptive && !p.edge(12,true,0),"drum octave");
        p=new TrainerPractice(make("c-notes/0","notes",1,1),true);
        p.snapshot(keys(24));
        check(p.waiting() && p.sustain()==0 && p.current()==0 && p.next()==0,"initial snapshot");
        check(!p.edge(12,true,15) && !p.edge(24,false,16) && p.waiting(),"no stale auto-hit");
        release(p,0,17);
        check(!p.waiting() && p.step==0,"all up");
        check(p.edge(24,true,65530) && !p.edge(24,true,1),"repeat needs new attack");
        p.snapshot(keys(24));
        check(!p.edge(24,true,2) && p.step==1,"drop while held");
        release(p,0,4);
        check(p.edge(12,true,10000) && p.timing()==-1 && p.score()==100,"relock time");
        p=new TrainerPractice(make("melody/1","melody",1,4,4),true);
        check(p.edge(24,true,65535) && p.edge(14,true,499) && !p.edge(14,true,999),"legato");
        check(p.edge(2,true,999) && p.done() && p.score()==100,"legato fresh edge");
        p=new TrainerPractice(make("c-intervals/1","notes",keys(0,12)),true);
        check(!p.edge(12,true,0) && p.edge(24,true,0),"octave requires two keys");
        p=new TrainerPractice(make("c-intervals/1","notes",keys(0,4)),true);
        check(!p.edge(4,true,7) && !p.edge(12,true,8),"inverted interval");
        release(p,0,9);
        play(p,keys(12,16),10,true);
    }
    private static void harmony()throws Exception{
        int c=keys(7,11,14),inverted=keys(11,14,19);
        TrainerPractice p=new TrainerPractice(make("chords/0","chords",c),true);
        play(p,inverted,0,false);
        Lesson l=make("c-inv/1","chords",c,c);
        p=new TrainerPractice(l,true);
        for(int k:new int[]{11,14,19})check(!p.edge(k,true,0),"old pack bass");
        p=new TrainerPractice(new Lesson(l.id,"","","","chords",120,l.steps,2).atSpeed(25),true);
        play(p,inverted,0,false);
        release(p,0,10);
        for(int k:new int[]{11,14,19})check(!p.edge(k,true,1998),"missing slash bass");
        release(p,0,1999);
        play(p,c,2000,true);
        check(p.score()==100,"replay inversion");
        p=new TrainerPractice(make("c-bass/0","bass",keys(7,11,14,19)),true);
        for(int k:new int[]{7,11,14})check(!p.edge(k,true,1),"missing doubled bass");
        check(p.edge(19,true,1),"full bass chord");
        p=new TrainerPractice(make("c-chords/1","chords",c),true);
        check(!p.edge(11,true,8),"partial");
        p.snapshot(keys(11,14));
        check(!p.edge(7,true,9) && !p.done() && p.current()==0,"missing frame");
        release(p,0,10);
        check(!p.edge(13,true,11) && p.errors==1,"wrong pitch");
        release(p,0,12);
        play(p,inverted,13,true);
        JSONObject o=new JSONObject("{id:'chords/2',stage:'s',title:'t',hint:'h',kind:'chords',bpm:90,steps:[[1,30000,0,18000]]}");
        for(Object invalid:new Object[]{-1,2,1.5,"1",2147483648L,JSONObject.NULL}){
            try{LessonIO.from(o.put("bassSteps",invalid),false);throw new AssertionError("bad bit field");}
            catch(JSONException good){checks++;}
        }
        o.remove("bassSteps");
        l=LessonIO.from(o,false);
        check(l.bassSteps==-1 && l.atSpeed(50).steps[0][1]==60000,"compatibility");
        int[] slow=l.atSpeed(25).steps[0];
        check(slow[1]==30000 && slow[3]==30000,"quarter speed clamp");
    }
    private static void hands(){
        Lesson hold=make("hands/0","hold",keys(0,2),keys(0,7));
        hold.steps[1][2]=keys(0);
        TrainerPractice p=new TrainerPractice(hold,true);
        play(p,keys(12,14),0,true);
        release(p,keys(12),10);
        check(p.sustain()==keys(12) && p.current()==keys(12,19),"shifted hold");
        check(!p.edge(7,true,100),"moving hand below held bass");
        release(p,keys(12),140);
        check(p.edge(19,true,500) && p.score()==100,"retry over held bass");
        p=new TrainerPractice(hold,true);
        play(p,keys(24,26),10,false);
        check(p.current()==keys(0,7) && p.sustain()==0,"no space above");
        release(p,0,11);
        play(p,keys(0,7),510,false);
        Lesson walk=make("hands/1","walk",keys(24,26),keys(19,26));
        walk.steps[1][2]=keys(26);
        p=new TrainerPractice(walk,true);
        play(p,keys(0,2),0,false);
        check(p.current()==keys(19,26) && p.sustain()==0,"no space below");
        release(p,0,1);
        play(p,p.current(),500,true);
        p=new TrainerPractice(walk,true);
        play(p,keys(12,14),0,false);
        check(p.current()==keys(7,14) && p.sustain()==keys(14),"shifted walking bass");
        p.snapshot(keys(14));
        check(p.current()==0 && p.sustain()==0,"dropped tie");
        release(p,0,10);
        check(p.current()==keys(19,26) && p.sustain()==0,"reacquire");
        play(p,keys(7,14),900,true);
        Lesson common=make("c-chords/0","chords",keys(7,11,14),keys(7,12,16));
        common.steps[1][2]=keys(7);
        p=new TrainerPractice(common,true);
        play(p,keys(11,14,19),0,false);
        check(p.current()==keys(12,16,19) && p.sustain()==keys(19),"common note");
        release(p,keys(19),1);
        play(p,p.current(),500,true);
    }
    public static void main(String[] args)throws Exception{
        tempo();
        safety();
        harmony();
        hands();
        catalog(Path.of(args.length==0?"build/live/lessons/course/lessons.json":args[0]));
        System.out.println("PASS adaptive grips, bass, hand roles, edge cases, quarter speed, "+checks+" checks");
    }
}
