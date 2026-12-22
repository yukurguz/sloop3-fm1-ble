// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.*;

/** Host JVM. android.jar supplies only the SharedPreferences interfaces.
 * All score writes use the same editor calls as production. */
public final class PracticeStatsTest {
    private static int checks;
    private static void check(boolean ok,String why){
        checks++;
        if(!ok)throw new AssertionError(why);
    }
    static final class Memory {
        final Map<String,Object> db=new HashMap<>(),edits=new HashMap<>();
        final Set<String> removed=new HashSet<>();
        final SharedPreferences.Editor editor=(SharedPreferences.Editor)Proxy.newProxyInstance(
                getClass().getClassLoader(),new Class<?>[]{SharedPreferences.Editor.class},(proxy,method,args)->{
                    if(method.getName().startsWith("put")){edits.put((String)args[0],args[1]);return proxy;}
                    if(method.getName().equals("remove")){removed.add((String)args[0]);return proxy;}
                    if(method.getName().equals("apply")){
                        for(String key:removed)db.remove(key);
                        removed.clear();db.putAll(edits);edits.clear();return null;
                    }
                    throw new AssertionError(method);
                });
        final SharedPreferences prefs=(SharedPreferences)Proxy.newProxyInstance(
                getClass().getClassLoader(),new Class<?>[]{SharedPreferences.class},(proxy,method,args)->{
                    if(method.getName().equals("edit"))return editor;
                    if(method.getName().equals("getAll"))return new HashMap<>(db);
                    if(method.getName().startsWith("get"))return db.getOrDefault(args[0],args[1]);
                    throw new AssertionError(method);
                });
        long n(String key){return PracticeReport.number(db,key);}
    }
    static Lesson lesson(String id){
        return new Lesson(id,"C","Test","","notes",120,new int[][]{{1,500,0},{2,250,0},{4,250,0},{8,500,0}});
    }
    private static PracticeStats.Reward complete(Memory memory,String id,int errors,boolean uneven){
        PracticeStats.Run run=new PracticeStats.Run(memory.prefs,lesson(id),false);
        int time=65300;
        for(int i=0;i<4;i++){
            run.key(i,1<<i,false,time);
            run.step(i,time&65535);
            time+=i==0?500:i==1 && uneven?1100:250;
        }
        PracticeStats.Reward r=run.finish(90,errors,50);
        check(run.finish(90,errors,50).gain==0,"no payout on repeated callbacks");
        run.close();return r;
    }
    private static void practice(){
        Memory m=new Memory();
        PracticeStats.Run run=new PracticeStats.Run(m.prefs,lesson("notes/1"),false);
        for(int i=0;i<4;i++)run.step(i,i*400);
        check(run.finish(100,0,0).gain==0 && m.db.isEmpty(),"demo never earns points");
        run.key(0,1,false,2000);
        run.step(3,2000);
        check(run.finish(100,0,0).gain==0 && m.db.isEmpty(),"one real edge cannot complete a demo");
        run.close();
        run=new PracticeStats.Run(m.prefs,lesson("notes/2"),true);
        run.key(0,1,false,200);
        run.step(0,200);
        run.close();
        check(run.finish(100,0,0).points==0 && m.db.isEmpty(),"exit/reset leaves results intact");
        check(complete(m,"midi/32ff/ab3-8",0,false).points==0 && m.db.isEmpty(),"A/B loops do not earn points");
        PracticeStats.Reward r=complete(m,"notes/1",0,false);
        check(r.gain==90 && r.evenness==100 && r.base==50,"span-normalized rhythm at timestamp rollover");
        check(complete(m,"notes/1",1,true).gain==0,"weaker replay of a fixed lesson");
        check(complete(m,"drill/0",2,true).gain==50,"drill first pass");
        check(complete(m,"drill/0",0,false).gain==55,"drill improvement and one repeat");
        check(complete(m,"drill/0",2,true).gain==15,"drill repeat below best");
        check(m.n("sum")==180 && m.n("reps")==2,"only best scores in subtotal");
        check(complete(m,"midi/32ff/bars2",0,false).gain==90,"first clip pass");
        check(complete(m,"midi/32ff/bars2",0,false).gain==15,"repeat clip");
        r=complete(m,"mission-knobs/1",0,false);
        check(r.gain==0 && r.points==90,"outer mission owns its reward");
        check(m.n("attempts")==8 && m.n("hits")==32,"attempt and hit counters");
        check(PracticeRules.bonus(55,0,85)==45 && PracticeRules.bonus(55,1,84)==0,"JS round and 85% threshold");
        check(PracticeRules.fine(100,5)==0 && PracticeRules.fine(103,5)==3,"protect unlocked stage");
        check(PracticeRules.next(500)==600 && PracticeRules.next(5500)==0,"group floors");
    }
    static void tour(){
        Memory m=new Memory();
        check(PracticeStats.mission(m.prefs,"start/0","Intro",0)==0 && m.db.isEmpty(),"manual does not award tour XP");
        PracticeStats.Reward first=complete(m,"mission-start-0-0",1,true);
        PracticeStats.Reward second=complete(m,"mission-start-0-1",1,true);
        check(first.gain==0 && second.gain==0 && m.n("sum")==0,"practice is not paid twice");
        check(PracticeStats.mission(m.prefs,"start/0","Intro",first.points+second.points)==100 &&
                PracticeRules.level(m.n("sum"))==1,"start/0 opens the first 100-point stage");
        check(PracticeStats.mission(m.prefs,"start/0","Intro",100)==0,"repeat tour cannot double pay");
        check(PracticeStats.mission(m.prefs,"start/0","Intro",150)==50,"better performance replaces best");
        check(PracticeStats.mission(m.prefs,"drill/12","Knobs",54)==54 &&
                PracticeStats.mission(m.prefs,"drill/12","Knobs",54)==15,"generated mission bonus");
        Memory resumed=new Memory();
        check(PracticeStats.mission(resumed.prefs,"start/0","Intro",50)==100,"resume older checkpoint at stage one");
    }
    static void jam(){
        Memory m=new Memory();
        PracticeStats.Jam j=new PracticeStats.Jam(m.prefs);
        j.select("psy",2,1,"home");
        check(j.complete("home",10)==0,"no points without a real key");
        for(int i=0;i<16;i++){
            int k=new int[]{0,4,7,9,12}[i%5];
            j.stroke(60+k,1<<k,60,1,false,2,8,"",i*250L);
        }
        check(j.combo()==16 && j.points()==2,"sixteen strokes at mood 2");
        check(j.complete("wrong",10)==0 && j.complete("home",10)==10 && j.complete("home",10)==0,
                "task ID, real input and one reward per task");
        j.stroke(64,16,60,1,true,2,4,"",4050);
        check(j.combo()==8,"timing slip halves combo");
        j.stroke(61,2,60,0,false,1,4,"",4300);
        check(j.combo()==0,"outside scale clears combo");
        j.close();j.close();
        check(m.n("jamKeys")==18 && m.n("jams")==1 && m.n("coach")==1,"flush held counters exactly once");
        j=new PracticeStats.Jam(m.prefs);
        check(j.style().equals("psy") && j.tonic()==2 && j.mode()==1 && j.task().equals("home"),"jam settings");
        m.db.put("sum",91L);
        int cost=j.stroke(61,2,60,0,false,-2,0,"",0);
        check(cost==-3 && j.points()==100,"storm cannot close a stage");
        check(j.stroke(62,6,60,0,false,-2,0,"",10)==0,"same chord not charged twice");
        j.close();
        PracticeJam judge=new PracticeJam();
        int[] chord={0,4,7};
        long now=0;
        for(int i=0;i<300;i++){
            int root=new int[]{0,2,4,7}[i%4];
            int held=0;
            for(int q:chord){
                int k=root+q-(root==4 && q==4?1:0);
                held|=1<<k;
                judge.stroke(53+k,held,53,3,false,-3,12,"C"+root,now++,false);
            }
            now+=140;
            int k=root+12+(i%2==0?(root==4?3:4):7);
            judge.stroke(53+k,held|(1<<k),53,3,false,-3,12,"",now,false);now+=140;
        }
        check(judge.rank==2 && judge.meter()>=90,"rich two-handed play reaches Legend");
        judge.tick(now+10000);
        check(judge.rank==0 && judge.combo==0 && judge.mood==0,"silence resets mastery and streak");
        int meter=judge.meter();
        judge.tick(now+10000);
        check(judge.meter()==meter,"same idle timestamp cannot apply twice");
        PracticeJam noise=new PracticeJam();
        boolean storm=false;
        for(int i=0;i<24;i++)if(noise.stroke(61,2,60,0,false,-3,-1,"",i*200,false)<0)storm=true;
        check(storm,"sustained noise incurs a fine");
    }
    static void migrate(){
        Map<String,Object> game=new HashMap<>(),smk=new HashMap<>(),mobile=new HashMap<>();
        game.put("sum",120L);game.put("best/drill/0",120);game.put("reps/drill/0",2);game.put("reps",2L);
        smk.put("best/drill/0",80);smk.put("best/drill/1",92);smk.put("reps/drill/0",3);smk.put("count",2);
        mobile.put("best/ownmelody/8",70);mobile.put("best/midi/x/whole",70);mobile.put("best/midi/x/ab5-9",80);mobile.put("best/notes/1",96);
        PracticeReport view=new PracticeReport(game,mobile,smk,Map.of("checked/a",true,"manual/a",true),
                Map.of("done/c",true),LocalDate.now());
        check(view.local==150 && view.combined()==257 && view.combined()==257,"comparison is idempotent");
        check(game.size()==4 && smk.size()==4 && mobile.size()==4,"no migration writes");
        check(view.exercises==1 && view.tracks.size()==1 && view.full==1 && view.fragments==1,"personal composition scopes");
        check(view.missions==1 && view.self==0 && view.verified==1,"manual and verified deduplication");
        smk.put("mismatch",true);
        try{
            new PracticeReport(game,mobile,smk,Map.of(),Map.of(),LocalDate.now()).combined();
            throw new AssertionError("inconsistent archive accepted");
        }catch(IllegalStateException expected){checks++;}
    }
    static void schoolLink(){
        Memory archive=new Memory();
        check(!PracticeReport.canLink(archive.db),"no archive, no grant");
        archive.db.put("count",2);archive.db.put("points",810L);
        archive.db.put("best/a/0",600);archive.db.put("best/a/1",140);
        archive.db.put("jam",50L);archive.db.put("fines",10L);
        archive.db.put("reps/a/0",2);archive.db.put("mismatch",false);
        Map<String,Object> shown=new HashMap<>(archive.db);
        check(PracticeReport.canLink(shown),"verified positive SMK score");
        check(PracticeStats.schoolPoints(105,archive.prefs)==105,"archived points never apply automatically");
        check(PracticeStats.schoolLink(archive.prefs,shown,true),"explicit consent");
        check(PracticeStats.schoolPoints(105,archive.prefs)==810,"only the higher score counts");
        check(PracticeStats.schoolPoints(1200,archive.prefs)==1200,"higher phone points preserved");
        check(PracticeStats.schoolLink(archive.prefs,archive.prefs.getAll(),true)
                && PracticeStats.schoolPoints(105,archive.prefs)==810,"relink cannot credit points twice");
        check(PracticeStats.schoolLink(archive.prefs,shown,false),"disconnect");
        check(archive.db.equals(shown) && PracticeStats.schoolPoints(105,archive.prefs)==105,
                "disconnect restores the unmodified archive and original phone threshold");
        archive.db.put("best/a/0",590);archive.db.put("best/a/1",150);
        check(!PracticeStats.schoolLink(archive.prefs,shown,true),"archive changed since preview despite same total");
        check(PracticeStats.schoolLink(archive.prefs,archive.prefs.getAll(),true),"replacement can be linked explicitly");
        archive.db.clear();archive.db.putAll(shown);
        check(PracticeStats.schoolPoints(0,archive.prefs)==0,"reimport revokes the previous grant");
        archive.db.put("mismatch",true);
        check(!PracticeStats.schoolLink(archive.prefs,archive.prefs.getAll(),true),"mismatch rejected");
        archive.db.put("mismatch",false);archive.db.put("points",811L);
        check(!PracticeReport.canLink(archive.db),"incorrect total rejected independently of mismatch flag");
        archive.db.remove("points");
        check(!PracticeReport.canLink(archive.db),"no guessed score from percentage or completion count");
        archive.db.clear();archive.db.put("points",100L);archive.db.put("count",1);archive.db.put("best/start/0",100);
        check(PracticeReport.canLink(archive.db),"older archive without optional jam and repeat fields");
        archive.db.put("jam",-1L);archive.db.put("points",99L);
        check(!PracticeReport.canLink(archive.db),"negative total component rejected");
        archive.db.clear();archive.db.put("count",0);archive.db.put("points",0L);
        check(!PracticeReport.canLink(archive.db),"no benefit from empty history");
    }
    public static void main(String[] args){
        practice();tour();jam();migrate();schoolLink();
        System.out.println("PracticeStats: "+checks+" checks passed");
    }
}
