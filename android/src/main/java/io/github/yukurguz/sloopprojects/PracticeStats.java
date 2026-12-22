// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import org.json.*;

/** Local scorebook. Game points, mobile percentages and SMK history are
 * separate ledgers. Only an explicit snapshot affects the combined profile. */
final class PracticeStats {
    static final String FILE="practice-game-v1";
    private static volatile Map<String,int[]> specs;
    private static volatile Map<String,String[]> purposes=Collections.emptyMap();
    private PracticeStats(){}
    static SharedPreferences prefs(Context c){return c.getSharedPreferences(FILE,Context.MODE_PRIVATE);}
    static long points(Context c){return points(prefs(c));}
    // This flag belongs to the imported snapshot. Its importer replaces the
    // entire file atomically, so reimport and deletion always revoke consent.
    private static final String SCHOOL_LINK="sloopSchoolLink.v1";
    private static SharedPreferences archive(Context c){return c.getSharedPreferences("smk_history",Context.MODE_PRIVATE);}
    static long schoolPoints(Context c){return schoolPoints(points(c),archive(c));}
    static boolean schoolLinked(Context c){return schoolPoints(0,archive(c))>0;}
    static long schoolPoints(long phone,SharedPreferences history){
        try{
            if(!history.getBoolean(SCHOOL_LINK,false) || history.getBoolean("mismatch",false)
                    || history.getInt("count",-1)<0)return phone;
            long saved=history.getLong("points",0);
            return saved>0 && saved<=Integer.MAX_VALUE?Math.max(phone,saved):phone;
        }catch(ClassCastException malformed){return phone;}
    }
    static boolean schoolLink(Context c,Map<String,?> shown,boolean enabled){
        return schoolLink(archive(c),shown,enabled);
    }
    static boolean schoolLink(SharedPreferences history,Map<String,?> shown,boolean enabled){
        if(enabled){
            // Consent applies to precisely the records displayed, even when
            // a replacement happens to have the same total as the preview.
            if(!PracticeReport.canLink(shown) || !history.getAll().equals(shown))return false;
            history.edit().putBoolean(SCHOOL_LINK,true).apply();
        }else history.edit().remove(SCHOOL_LINK).apply();
        return true;
    }
    private static long points(SharedPreferences p){
        return PracticeRules.net(p.getLong("sum",0),p.getLong("reps",0),p.getLong("jamPts",0),p.getLong("fines",0));
    }
    static String rank(Context c,boolean en){
        int best=prefs(c).getInt("rank",0);
        return best==2?(en?"Legend":"Легенда"):best==1?(en?"Virtuoso":"Виртуоз"):rank(points(c),en);
    }
    static String rank(long points,boolean en){
        return (en?"Stage ":"Ступень ")+(PracticeRules.level(points)+1);
    }
    static String hint(Context c,boolean en){
        long total=points(c);
        int next=PracticeRules.next(total);
        String count=total+(en?" pts":" очк.");
        return count+"  ·  "+(next>0?(en?"Next  +":"Далее  +")+(next-total):(en?"All stages":"Все ступени"));
    }
    static String why(String id,boolean english){
        String[] pair=purposes.get(id);
        return pair==null?"":pair[english?1:0];
    }
    /** Read bilingual lesson notes and scoring metadata in one worker pass. */
    static void preload(Context context){
        if(specs!=null)return;
        Map<String,int[]> result=new HashMap<>();
        Map<String,String[]> notes=new HashMap<>();
        try{
            byte[] bytes=LessonIO.read(context.getAssets().open("lessons.json"),8<<20);
            JSONArray a=new JSONArray(new String(bytes,StandardCharsets.UTF_8));
            for(int i=0;i<a.length();i++){
                JSONObject row=a.getJSONObject(i);
                String id=row.getString("id");
                result.put(id,new int[]{row.optInt("points",0),row.optInt("rhythm",0)});
                String ru=row.optString("why","").trim(),en=row.optString("whyEn","").trim();
                if(!ru.isEmpty() || !en.isEmpty())notes.put(id,new String[]{ru,en});
            }
        }catch(IOException|JSONException absent){
            // Builds without the optional SMK pack use the default scoring.
            result.clear();
            notes.clear();
        }
        purposes=notes;
        specs=result;
    }
    private static String shortTitle(String s){
        if(s==null)return "";
        return s.length()<=160?s:s.substring(0,s.offsetByCodePoints(0,80));
    }
    private static String day(){return "day/"+LocalDate.now();}
    static final class Reward {
        final int points,gain,evenness,repeat,base,fine;
        final boolean clean;
        Reward(int points,int gain,int evenness,int repeat,int base,boolean clean,int fine){
            this.points=points;this.gain=gain;this.evenness=evenness;this.repeat=repeat;this.base=base;
            this.clean=clean;this.fine=fine;
        }
        String label(boolean en){
            if(base==0)return "";
            StringBuilder b=new StringBuilder();
            if(gain>0)b.append('+');
            b.append(gain).append(en?" pts":" очк.");
            if(clean)b.append(en?"  ·  Clean":"  ·  Без ошибок");
            if(evenness>=0)b.append(en?"  ·  Even ":"  ·  Ровность ").append(evenness).append('%');
            if(repeat>0)b.append(en?"  ·  Repeat +":"  ·  Повтор +").append(PracticeRules.REPEAT);
            if(fine>0)b.append(en?"  ·  Noise −":"  ·  Шум −").append(fine);
            return b.toString();
        }
    }
    private static final Reward EMPTY=new Reward(0,0,-1,0,0,false,0);

    /** One transaction per actual finish. A replay earns only the improvement
     * in the best score, with a +15 stipend for generated drills and clips. */
    private static int record(SharedPreferences p,SharedPreferences.Editor e,String id,String title,
                              int total,boolean repeatable){
        int old=p.getInt("best/"+id,0);
        int improved=Math.max(0,total-old);
        e.putString("name/"+id,shortTitle(title)).putLong("date/"+id,System.currentTimeMillis());
        e.putInt("count/"+id,p.getInt("count/"+id,0)+1);
        if(improved>0)e.putInt("best/"+id,total).putLong("sum",p.getLong("sum",0)+improved);
        if(old>0 && repeatable){
            e.putInt("reps/"+id,p.getInt("reps/"+id,0)+1).putLong("reps",p.getLong("reps",0)+1);
            improved+=PracticeRules.REPEAT;
        }
        return improved;
    }
    static synchronized int mission(Context c,String id,String title,int points){
        return mission(prefs(c),id,title,points);
    }
    static int mission(SharedPreferences p,String id,String title,int points){
        // SMK's tour has an explicit base of 100. Its two keyboard exercises
        // share the same payout, including when resuming a saved first half.
        if("start/0".equals(id) && points>0)points=Math.max(100,points);
        return award(p,id,title,points,PracticeRules.missionRepeat(id));
    }
    static synchronized int course(Context c,String id,String title,int points){
        return award(prefs(c),"sloop/"+id,title,points,false);
    }
    private static int award(SharedPreferences p,String id,String title,int points,boolean repeatable){
        if(points<=0 || points>1000000 || id==null || id.isEmpty())return 0;
        SharedPreferences.Editor e=p.edit();
        int gain=record(p,e,id,title,points,repeatable);
        e.apply();
        return gain;
    }
    private static void add(SharedPreferences p,SharedPreferences.Editor e,String name,long amount){
        if(amount!=0)e.putLong(name,p.getLong(name,0)+amount);
    }
    static final class Run {
        private final SharedPreferences p;
        private final Lesson lesson;
        private final boolean wireless,free;
        private final PracticeRules.Rhythm rhythm=new PracticeRules.Rhythm();
        private final PracticeJam judge=new PracticeJam();
        private final Jam jam;
        private int steps,keys,atStep,fine,streak,peak;
        private long active,last=-1;
        private boolean closed,failed;
        Run(Context c,Lesson lesson,boolean wireless){this(prefs(c),lesson,wireless);}
        Run(SharedPreferences storage,Lesson lesson,boolean wireless){
            p=storage;
            this.lesson=lesson;this.wireless=wireless;
            free="free".equals(lesson.kind);
            jam=free?new Jam(p):null;
        }
        void key(int key,int heldMask,boolean wrong){key(key,heldMask,wrong,SystemClock.elapsedRealtime());}
        void key(int key,int heldMask,boolean wrong,long when){
            key(key,heldMask,wrong,when,"");
        }
        Jam freeJam(){return jam;}
        void key(int key,int heldMask,boolean wrong,long when,String chord){
            if(closed || key<0 || key>=27 || (heldMask&(1<<key))==0)return;
            // Phones and the trainer transmit the same 16-bit edge clock.
            long now=last<0?when&65535:last+((when-last)&65535);
            if(free){
                last=now;
                jam.stroke(53+key,heldMask,53,1,false,-3,-1,chord,now);
                return;
            }
            keys++;
            if(last>=0)active+=Math.min(5000,now-last);
            last=now;
            if(wrong){streak=0;failed=true;}
            int penalty=judge.stroke(53+key,heldMask,53,wrong?0:1,false,-3,-1,"",now,true);
            if(penalty<0)fine+=PracticeRules.fine(points(p)-fine,-penalty);
        }
        void step(int index,long nowMs){
            if(closed || free || steps!=index || index>=lesson.steps.length || keys==atStep)return;
            atStep=keys;
            rhythm.add(nowMs,index>0?lesson.steps[index-1][1]:1);
            if(!failed)peak=Math.max(peak,++streak);
            steps++;failed=false;
        }
        void close(){
            if(closed)return;
            closed=true;
            if(jam!=null)jam.close();
        }
        Reward finish(int score,int errors,int timing){
            if(closed || free || keys==0 || steps!=lesson.steps.length || score<0 || score>100 || errors<0)
                return EMPTY;
            closed=true;
            String id=lesson.id;
            if(id.matches(".*/ab[0-9]+-[0-9]+$"))return EMPTY;
            boolean clip=id.startsWith("midi/") || id.startsWith("ownmelody/");
            boolean mission=id.startsWith("mission-");
            int[] data=specs==null?null:specs.get(id);
            int base=data!=null && data[0]>0?data[0]:Math.max(50,steps*10);
            boolean timed=data!=null?data[1]>0:clip || "drums".equals(lesson.kind)
                    || "melody".equals(lesson.kind) || "notes".equals(lesson.kind);
            int even=timed?rhythm.score():-1;
            int total=base+PracticeRules.bonus(base,errors,even);
            synchronized(PracticeStats.class){
                SharedPreferences.Editor e=p.edit();
                int gain=0,rep=0;
                if(!mission){
                    boolean repeatable=clip || LessonVariants.supports(lesson);
                    if(repeatable && p.getInt("best/"+id,0)>0)rep=p.getInt("reps/"+id,0)+1;
                    String title=clip?lesson.stage+"  ·  "+lesson.title:lesson.title;
                    gain=record(p,e,id,title,total,repeatable);
                    e.putInt("accuracy/"+id,Math.max(score,p.getInt("accuracy/"+id,-1)));
                }
                int charge=PracticeRules.fine(points(p),fine);
                add(p,e,"fines",charge);add(p,e,"attempts",1);add(p,e,"clean",errors==0?1:0);
                add(p,e,day(),1);add(p,e,"ms",active);add(p,e,"hits",keys);add(p,e,"steps",steps);
                add(p,e,"errors",errors);add(p,e,"wireless",wireless?1:0);add(p,e,"grades",score);
                if(timing>=0){add(p,e,"timing",timing);add(p,e,"timed",1);}
                e.putInt("streak",Math.max(p.getInt("streak",0),peak));
                e.putString("last",shortTitle(lesson.title)).apply();
                return new Reward(total,gain-charge,even,rep,base,errors==0,charge);
            }
        }
    }

    static final class Jam {
        private final SharedPreferences p;
        private final PracticeJam judge=new PracticeJam();
        private String style,task;
        private int tonic,mode;
        private boolean closed,claimed,played;
        private int hits,pending,peak,highest;
        private long active,last=-1;
        Jam(Context c){this(prefs(c));}
        Jam(SharedPreferences storage){
            p=storage;
            style=p.getString("style","");task=p.getString("task","");
            mode=p.getInt("mode",-1);tonic=p.getInt("tonic",-1);
        }
        String style(){return style;}
        String task(){return task;}
        int tonic(){return tonic;}
        int mode(){return mode;}
        void tick(long nowMs){if(!closed)judge.tick(nowMs);}
        int combo(){return judge.combo;}
        int mood(){return judge.mood;}
        int rank(){return judge.rank;}
        int skills(){return judge.skills;}
        int groove(){return judge.groove;}
        int rhythmHit(){return judge.lastRhythm;}
        void reanchor(){judge.reanchor();}
        int meter(){return judge.meter();}
        long points(){return PracticeStats.points(p);}
        void select(String style,int tonic,int mode,String task){
            if(closed || style==null || task==null)return;
            if(hits>0)flush(0,false);
            this.style=style;this.tonic=tonic;this.mode=mode;this.task=task;
            pending=0;claimed=false;
            p.edit().putString("style",style).putInt("tonic",tonic).putInt("mode",mode)
                    .putString("task",task).apply();
        }
        int stroke(int pitch,int heldMask,int base,int tier,boolean offBeat,int mood,int groove,
                   String chord,long nowMs){
            if(closed || pitch<0 || pitch>127 || nowMs<0 || nowMs<last)return 0;
            if(last>=0)active+=Math.min(5000,nowMs-last);
            last=nowMs;hits++;pending++;
            int delta=judge.stroke(pitch,heldMask,base,tier,offBeat,mood,groove,chord,nowMs,false);
            peak=Math.max(peak,judge.combo);highest=Math.max(highest,judge.rank);
            return delta!=0 || hits>=16?flush(delta,false):0;
        }
        int complete(String id,int pay){
            if(closed || claimed || pending==0 || id==null || id.isEmpty() || !id.equals(task)
                    || pay<=0 || pay>10000)return 0;
            claimed=true;
            return flush(pay,true);
        }
        private int flush(int delta,boolean taskDone){
            synchronized(PracticeStats.class){
                SharedPreferences.Editor e=p.edit();
                if(!played){add(p,e,"jams",1);add(p,e,day(),1);played=true;}
                add(p,e,"jamMs",active);add(p,e,"jamKeys",hits);
                if(!style.isEmpty())add(p,e,"style/"+style,hits);
                active=hits=0;
                if(taskDone){add(p,e,"coach",1);add(p,e,"task/"+task,1);}
                if(delta<0){
                    delta=-PracticeRules.fine(points(),-delta);
                    if(delta!=0)judge.combo=0;
                    add(p,e,"fines",-delta);
                }else add(p,e,"jamPts",delta);
                e.putInt("combo",Math.max(p.getInt("combo",0),peak));
                e.putInt("rank",Math.max(p.getInt("rank",0),highest)).apply();
                return delta;
            }
        }
        void close(){
            if(!closed && hits>0)flush(0,false);
            closed=true;
        }
    }
}
