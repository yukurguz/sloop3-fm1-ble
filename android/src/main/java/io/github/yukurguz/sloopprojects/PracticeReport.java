// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.time.LocalDate;
import java.util.*;

/** Read-only projection. Old percentages remain visible but never become
 * points. Comparing the same SMK save twice cannot credit the same task. */
final class PracticeReport {
    final Map<String,?> game,phone,smk;
    final List<String> recent=new ArrayList<>(),music=new ArrayList<>();
    final Set<String> tracks=new HashSet<>();
    int verified,self,missions,partial,exercises,fragments,full,used,days;
    long plays;
    final int[] week=new int[7];
    final boolean imported,mismatch;
    final long local;
    PracticeReport(Map<String,?> game,Map<String,?> phone,Map<String,?> smk,
                   Map<String,?> course,Map<String,?> tasks,LocalDate today){
        this.game=game;this.phone=phone;this.smk=smk;
        local=PracticeRules.net(n("sum"),n("reps"),n("jamPts"),n("fines"));
        imported=smk.get("count") instanceof Number;
        mismatch=Boolean.TRUE.equals(smk.get("mismatch"));
        Set<String> checks=new HashSet<>(),manual=new HashSet<>();
        for(String key:course.keySet()){
            if(key.startsWith("checked/") && Boolean.TRUE.equals(course.get(key)))checks.add(key.substring(8));
            if(key.startsWith("manual/") && Boolean.TRUE.equals(course.get(key)))manual.add(key.substring(7));
            if(key.startsWith("score/") && number(course,key)>=0)checks.add(key.substring(6));
        }
        manual.removeAll(checks);self=manual.size();verified=checks.size();
        for(String key:tasks.keySet()){
            if(key.startsWith("done/") && Boolean.TRUE.equals(tasks.get(key)))missions++;
            if(key.startsWith("part/") && number(tasks,key)>0 && !Boolean.TRUE.equals(tasks.get("done/"+key.substring(5))))partial++;
        }
        for(String key:phone.keySet()){
            if(key.startsWith("plays/"))plays+=number(phone,key);
            if(!key.startsWith("best/") || number(phone,key)<0)continue;
            String id=key.substring(5);
            // The melody editor mirrors a score under ownmelody/N for the
            // school map. That key is not another MIDI file or attempt.
            if(id.startsWith("ownmelody/") && !phone.containsKey("plays/"+id))continue;
            if(id.startsWith("midi/") || id.startsWith("ownmelody/")){
                if(id.matches(".*/ab[0-9]+-[0-9]+$")){fragments++;continue;}
                music.add(id);
                if(id.endsWith("/whole"))full++;
                int end=id.indexOf('/',5);
                tracks.add(id.startsWith("midi/") && end>5?id.substring(0,end):"ownmelody");
            }else if(!id.startsWith("mission-"))exercises++;
        }
        for(String key:game.keySet()){
            if(key.startsWith("date/"))recent.add(key.substring(5));
            if(key.startsWith("day/") && number(game,key)>0)days++;
            if(key.startsWith("task/") && number(game,key)>0)used++;
        }
        for(int i=0;i<7;i++)week[i]=(int)Math.min(Integer.MAX_VALUE,n("day/"+today.minusDays(6-i)));
        Comparator<String> order=Comparator.<String>comparingLong(id->n("date/"+id)).reversed()
                .thenComparing(Comparator.naturalOrder());
        recent.sort(order);music.sort(order);
    }
    /** Never infer access from old percentages, a lesson count or an
     * unverified total. Missing optional SMK fields default to zero. */
    static boolean canLink(Map<String,?> archive){
        if(archive==null || !(archive.get("points") instanceof Long)
                || !(archive.get("count") instanceof Integer)
                || (archive.containsKey("mismatch") && !Boolean.FALSE.equals(archive.get("mismatch"))))
            return false;
        long value=number(archive,"points"),best=0,repeats=0;
        if(value<=0 || value>Integer.MAX_VALUE)return false;
        int completed=0;
        for(Map.Entry<String,?> row:archive.entrySet()){
            String key=row.getKey();
            boolean score=key.startsWith("best/"),rep=key.startsWith("reps/");
            if(!score && !rep && !key.equals("jam") && !key.equals("fines"))continue;
            if(!(row.getValue() instanceof Integer || row.getValue() instanceof Long))return false;
            long n=((Number)row.getValue()).longValue();
            if(n<0 || n>Integer.MAX_VALUE)return false;
            if(score){best+=n;if(n>0)completed++;}
            if(rep)repeats+=n;
        }
        return completed==number(archive,"count") &&
                PracticeRules.net(best,repeats,number(archive,"jam"),number(archive,"fines"))==value;
    }
    static long number(Map<String,?> map,String key){
        Object v=map.get(key);
        return v instanceof Number?((Number)v).longValue():0;
    }
    long n(String key){return number(game,key);}
    long old(String key){return number(smk,key);}
    /** Preview only, never written back to either profile. */
    long combined(){
        if(!imported || mismatch)throw new IllegalStateException("No verified SMK totals");
        long best=n("sum"),rep=n("reps");
        for(String key:smk.keySet()){
            if(key.startsWith("best/"))best+=Math.max(0,old(key)-n(key));
            if(key.startsWith("reps/"))rep+=Math.max(0,old(key)-n(key));
        }
        return PracticeRules.net(best,rep,Math.max(old("jam"),n("jamPts")),Math.max(old("fines"),n("fines")));
    }
}
