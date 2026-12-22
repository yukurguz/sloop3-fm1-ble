// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Uses the Android JSON parser on the JVM. Play both language variants
 * through the same lesson decoder and scorer as the exercise activity. */
public final class SloopCourseTest {
    private static int checks;
    private static void require(boolean ok,String field){
        checks++;
        if(!ok)throw new AssertionError(field);
    }
    private static void reject(String data)throws Exception{
        try{
            new SloopCourse(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
            throw new AssertionError("accepted "+data);
        }catch(JSONException expected){checks++;}
    }
    private static void play(Lesson lesson){
        TrainerPractice run=new TrainerPractice(lesson);
        int clock=65000;
        for(int[] notes:lesson.steps){
            int release=run.held & ~notes[2];
            while(release!=0){
                run.edge(Integer.numberOfTrailingZeros(release),false,clock-1);
                release&=release-1;
            }
            int press=notes[0] & ~notes[2];
            while(press!=0){
                run.edge(Integer.numberOfTrailingZeros(press),true,clock);
                press&=press-1;
            }
            clock+=notes[1];
        }
        require(run.done() && run.errors==0 && run.score()==100,lesson.id);
    }
    public static void main(String[] args)throws Exception{
        String path=args.length==0?"android/src/main/assets/sloop-course.json":args[0];
        SloopCourse c=new SloopCourse(new FileInputStream(path));
        int practice=0,verify=0,record=0;
        Set<String> ids=new HashSet<>();
        for(SloopCourse.Unit unit:c.units){
            require(c.find(unit.id)==unit,unit.id);
            require(c.chapters.get(unit.chapter).index<=unit.index,unit.id);
            if(unit.verify!=null){
                verify++;
                int track=SloopCheck.track(unit.verify);
                require(track==255 || track>=0 && track<5 || track>=128 && track<=132,unit.id);
            }
            if(!unit.source.isEmpty()){
                record++;
                require(Arrays.asList("USB","BLE","STEMS","STEMS_FX").contains(unit.source),unit.id);
            }
            for(boolean en:new boolean[]{false,true}){
                require(!unit.chapter(en).isEmpty(),unit.id);
                for(String field:new String[]{"title","setup","action","check"})
                    require(!unit.text(field,en).isEmpty(),unit.id+" "+field);
                require(unit.search(en).contains(SloopCourse.normalized(unit.title(en))),unit.id);
                if(unit.playable()){
                    Lesson exercise=LessonIO.from(new JSONObject(unit.practice()),en);
                    require(!exercise.title.isEmpty() && !exercise.hint.isEmpty(),unit.id);
                    require(unit.chapter(en).equals(exercise.stage),unit.id);
                    if(!en){practice++;require(ids.add(exercise.id),exercise.id);}
                    play(exercise);
                }
            }
        }
        require(SloopCourse.normalized("  Ё FM‑1 ").equals("е fm-1"),"search");
        reject("{\"version\":0}");
        reject("{\"version\":1,\"chapters\":[]}");
        reject("{\"version\":1,\"chapters\":[{\"lessons\":[{\"id\":\"a\"},{\"id\":\"a\"}]}]}");
        System.out.printf(Locale.ROOT,
                "PASS RU + EN, %d chapters / %d lessons / %d FM-1 checks / %d exercises / %d record links / %d assertions%n",
                c.chapters.size(),c.units.size(),verify,practice,record,checks);
    }
}
