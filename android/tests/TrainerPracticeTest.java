// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

/** JDK 17 with org.json before android.jar on the classpath. Pass the dev export's lessons.json as the first argument.
 * Exercises real Lesson and TrainerPractice with physical key edges and a 16-bit clock. */
public final class TrainerPracticeTest {
    private static int checks, runs, steps, downs, ups, continuations, wraps;
    private static final int ALL=(1<<27)-1;

    static void check(boolean ok,String where){
        if(!ok)throw new AssertionError(where);
        checks++;
    }

    static int key(int bits,boolean reverse){
        return reverse?31-Integer.numberOfLeadingZeros(bits):Integer.numberOfTrailingZeros(bits);
    }

    static void play(Lesson base,int percent,boolean reverse,boolean injectWrong){
        int[][] unchanged=Arrays.stream(base.steps).map(int[]::clone).toArray(int[][]::new);
        base.best=82;
        Lesson l=base.atSpeed(percent);
        check(l.best==82 && l.bpm==base.bpm*percent/100 && l.id.equals(base.id),"speed identity");
        TrainerPractice p=new TrainerPractice(l);
        int now=65529;
        p.snapshot(0);
        check(!p.waiting() && p.errors==0 && p.score()==0 && p.timing()==-1,"fresh");
        for(int i=0;i<l.steps.length;i++){
            String where=l.id+" at "+percent+"% step "+i;
            int[] row=l.steps[i], orig=unchanged[i];
            check(orig[0]==row[0] && orig[2]==row[2] && row[1]==orig[1]*100/percent,where);
            if(row.length==4)check(row[3]==orig[3]*100/percent,where);
            int next=i+1<l.steps.length?l.steps[i+1][0]:0;
            check(p.current()==row[0] && p.next()==next && p.step==i && !p.done(),where);
            check(p.held==row[2],"held before "+where);
            if(row[2]!=0)continuations++;
            if(i==0 && injectWrong){
                int stray=key(ALL^row[0],false);
                check(!p.edge(stray,true,now-40) && !p.edge(stray,true,now-39),where);
                check(p.errors==1 && p.wrong==(1<<stray),"stray press "+where);
                check(!p.edge(stray,false,now-30) && p.wrong==0 && p.step==0,where);
            }
            // A chord arrives key by key. The first fresh attack sets the time.
            int time=now;
            for(int bits=row[0]^row[2];bits!=0;){
                int k=key(bits,reverse);
                bits^=1<<k;
                check(p.edge(k,true,time&65535)==(bits==0),"attack "+where);
                check(!p.edge(k,true,time&65535),"duplicate "+where);
                time+=2;
                downs++;
            }
            check(p.step==i+1 && p.wrong==0 && p.errors==(injectWrong?1:0),where);
            int keep=i+1<l.steps.length?l.steps[i+1][2]:0;
            int release=now+Math.min(row[1]-12,row.length==4?row[3]:row[1]);
            for(int bits=row[0]^keep;bits!=0;){
                int k=key(bits,!reverse);
                bits^=1<<k;
                check(!p.edge(k,false,release&65535) && !p.edge(k,false,release&65535),"release "+where);
                check(p.errors==(injectWrong?1:0) && p.step==i+1,"release penalty "+where);
                ++release;
                ups++;
            }
            if((now&65535)+row[1]>65535)wraps++;
            now+=row[1];
            steps++;
        }
        check(p.done() && p.current()==0 && p.next()==0 && !p.waiting(),"completion "+l.id);
        check(p.held==0,"last release "+l.id);
        check(p.timing()==(l.steps.length>1?0:-1),"timing "+l.id);
        check(injectWrong?p.score()<100:p.score()==100,"score "+l.id);
        check(Arrays.deepEquals(unchanged,base.steps),"modified original "+l.id);
        runs++;
    }

    static void course(Path path) throws Exception {
        JSONArray all=new JSONArray(Files.readString(path));
        Set<String> ids=new HashSet<>(),stages=new HashSet<>();
        int sourceSteps=0,handLessons=0,sourceHolds=0,rests=0,keys=0;
        for(int i=0;i<all.length();i++){
            JSONObject json=all.getJSONObject(i);
            Lesson l=LessonIO.from(json,false),english=LessonIO.from(json,true);
            check(l.title.equals(json.getString("title")) && english.title.equals(json.getString("titleEn"))
                    && english.stage.equals(json.getString("stageEn")) && english.hint.equals(json.getString("hintEn")),
                    "locale "+l.id);
            check(Arrays.deepEquals(l.steps,english.steps),"localized notes "+l.id);
            check(ids.add(l.id) && english.id.equals(l.id) && !english.hint.isEmpty(),"id or translation");
            stages.add(l.stage);
            sourceSteps+=l.steps.length;
            for(int[] row:l.steps){
                if(row[2]!=0)sourceHolds++;
                if(row.length==4 && row[3]<row[1])rests++;
                keys|=row[0];
            }
            play(l,100,false,false);
            play(english,50,true,false);
            play(l,75,false,false);
            play(l,125,true,false);
            if(l.kind.equals("hold") || l.kind.equals("walk")){
                play(l,100,true,true);
                handLessons++;
            }
        }
        check(keys==ALL && ids.size()==726 && stages.size()==30 && handLessons==62,"course coverage");
        check(downs==ups && sourceHolds>0 && rests>0 && wraps>0,"edge coverage");
        System.out.printf("PASS course RU + EN, %d lessons, %d stages, %d steps, %d holds, %d rests, all 27 keys%n",
                ids.size(),stages.size(),sourceSteps,sourceHolds,rests);
        System.out.printf("PASS 50/75/100/125%%, %d completed runs, %d steps, %d downs, %d ups, %d carries, %d wraps%n",
                runs,steps,downs,ups,continuations,wraps);
        System.out.printf("PASS %d two-hand lessons with one deliberate mistake, no false release penalties%n",handLessons);
    }

    static TrainerPractice simple(int[]... rows){
        return new TrainerPractice(new Lesson("test","Test","Test","Test","notes",120,rows));
    }

    static void transport(){
        TrainerPractice p=simple(new int[]{3,500,0},new int[]{5,500,1});
        check(!p.edge(-1,true,0) && !p.edge(27,true,0) && p.held==0,"invalid physical key");
        p.snapshot(1<<26);
        check(p.waiting() && p.current()==0 && p.next()==0,"entry snapshot");
        p.edge(0,true,10);
        p.edge(26,false,14);
        check(p.waiting() && p.step==0 && p.errors==0,"key pressed during resync");
        p.edge(0,false,17);
        check(!p.waiting() && p.current()==3 && p.errors==0,"released after resync");
        p.edge(1,true,19);
        p.snapshot(2);
        p.edge(1,false,20);
        check(!p.edge(0,true,30) && p.edge(1,true,31),"old partial chord discarded");
        p.snapshot(1);
        check(p.waiting() && p.step==1 && p.expected==-1,"overrun after first chord");
        p.edge(0,false,33);
        check(!p.edge(2,true,34) && p.edge(0,true,35),"reacquire chord after resync");
        check(p.done() && p.errors==0 && p.timing()==-1 && p.score()==100,"resynced timing");
        p.edge(2,false,36);
        p.edge(0,false,37);
        check(!p.edge(0,true,38) && p.step==2 && p.errors==0,"late input after completion");
        System.out.println("PASS invalid indices, snapshots at entry/mid-chord/mid-hold, stale edges");
    }

    static void timing(){
        for(int first:new int[]{0,5,65530,Integer.MAX_VALUE-7}){
            for(int delta:new int[]{-32768,-500,-63,-62,-1,0,1,62,63,200,32767}){
                TrainerPractice p=simple(new int[]{1,500,0},new int[]{1,500,0});
                check(p.edge(0,true,first) && !p.edge(0,true,first+20),"no autorepeat");
                check(!p.edge(0,false,first+21) && p.edge(0,true,first+500+delta),"repeat needs new strike");
                check(p.timing()==Math.abs(delta),"signed clock deviation "+delta);
                check(p.score()>=75 && p.score()<=100,"score bounds");
                if(Math.abs(delta)<=62)check(p.score()==100,"in tolerance");
                if(Math.abs(delta)>=200)check(p.score()==75,"bounded penalty");
            }
        }
        TrainerPractice legato=simple(new int[]{1,500,0},new int[]{2,500,0});
        check(legato.edge(0,true,65000) && !legato.edge(1,true,65500),"overlap");
        check(legato.edge(0,false,10) && legato.score()==100 && legato.timing()==0,"overlap uses attack time");
        System.out.println("PASS signed 16-bit and host clock wrap, repeated notes, overlap, tolerance and score bounds");
    }

    static void holdRetry(){
        TrainerPractice p=simple(new int[]{3,500,0},new int[]{13,500,1});
        p.edge(0,true,65050);
        p.edge(1,true,65052);
        p.edge(1,false,65090);
        // A held key alone cannot time the next chord. An abandoned partial
        // attempt is lifted, then the actual moving notes arrive on the beat.
        p.edge(2,true,65150);
        p.edge(2,false,65180);
        p.edge(2,true,14);
        check(p.edge(3,true,16) && p.done(),"second chord");
        check(p.timing()==0 && p.score()==100,"stale onset after partial release during hold: "+p.timing());
        System.out.println("PASS released partial attack while holding bass, subsequent chord timed from fresh attack");
    }

    static void free(){
        for(int[][] rows:new int[][][]{new int[][]{{0,1000,0}},new int[0][]}){
            TrainerPractice p=new TrainerPractice(new Lesson("free","Test","Free","","free",100,rows));
            for(int k=0;k<27;k++)check(!p.edge(k,true,65530+k),"free pressed");
            check(p.held==ALL && p.wrong==0 && p.errors==0 && p.score()==0,"free tracks keys");
            for(int k=26;k>=0;k--)check(!p.edge(k,false,100),"free released");
            check(p.held==0 && p.step==0 && !p.done(),"free never advances");
            p.snapshot(1<<26);
            p.edge(26,false,101);
            check(!p.waiting() && p.held==0,"free clears resync");
        }
        System.out.println("PASS free play, all 27 keys, no grading");
    }

    static JSONObject row(int bpm,JSONArray steps) throws JSONException {
        return new JSONObject().put("id","edge").put("stage","Notes").put("title","One")
                .put("kind","notes").put("hint","Play").put("bpm",bpm).put("steps",steps);
    }
    static void reject(int bpm,String data) throws JSONException {
        JSONObject malformed=row(bpm,new JSONArray(data));
        try{LessonIO.from(malformed,false);}
        catch(JSONException expected){checks++;return;}
        throw new AssertionError("read invalid bpm="+bpm+" steps="+data);
    }
    static void limits() throws Exception {
        for(String data:new String[]{"[]","[[0,500]]","[[-1,500]]","[[134217728,500]]","[[1,0]]",
                "[[1,30001]]","[[3,500,2]]","[[1,500],[3,500,2]]","[[3,500],[1,500,1]]",
                "[[1,500,0,0]]","[[1,500,0,501]]"})reject(100,data);
        reject(0,"[[1,500]]");
        reject(401,"[[1,500]]");
        Lesson fast=LessonIO.from(row(400,new JSONArray("[[67108864,1,0,1]]")),false);
        check(fast.bpm==400 && fast.steps[0][0]==1<<26 && fast.steps[0][3]==1,"max tempo, shortest gate");
        JSONArray many=new JSONArray();
        for(int i=0;i<4096;i++)many.put(new JSONArray().put(1<<(i%27)).put(30000));
        Lesson large=LessonIO.from(row(1,many),true);
        check(large.title.equals("One") && large.steps[0][2]==0,"language and hold fallback");
        TrainerPractice p=new TrainerPractice(large.atSpeed(50));
        int tick=65530;
        for(int i=0;i<4096;i++){
            check(p.edge(i%27,true,tick) && !p.edge(i%27,false,tick+10),"max step "+i);
            tick=(tick+60000)&65535;
        }
        check(p.score()==100 && p.done() && p.timing()==0,"long slow exercise across rollovers");
        many.put(new JSONArray().put(1).put(1));
        try{LessonIO.from(row(100,many),false);throw new AssertionError("4097 steps");}
        catch(JSONException expected){checks++;}
        byte[] block=new byte[8193];
        check(LessonIO.read(new ByteArrayInputStream(block),block.length).length==block.length,"exact byte limit");
        try{LessonIO.read(new ByteArrayInputStream(block),8192);throw new AssertionError("oversize file");}
        catch(IOException expected){checks++;}
        System.out.println("PASS LessonIO malformed events, 4096-step limit, slowest intervals and byte limits");
    }

    public static void main(String[] args) throws Exception {
        course(Path.of(args.length==0?"build/live/lessons/course/lessons.json":args[0]));
        transport();
        timing();
        free();
        holdRetry();
        limits();
        System.out.println("PASS "+checks+" checks");
    }
}
