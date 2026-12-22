// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.FileInputStream;
import org.json.JSONObject;

/** JVM only. Use the same classpath as SloopCourseTest. */
public final class MascotGradeTest {
    private static int checks,practices;
    private static void check(boolean ok,String detail){
        if(!ok)throw new AssertionError(detail);
        checks++;
    }
    private static TrainerPractice phrase(int... masks){
        int[][] steps=new int[masks.length][3];
        for(int i=0;i<masks.length;i++)steps[i]=new int[]{masks[i],500,0};
        return new TrainerPractice(new Lesson("midi/test","Test","Demo","","melody",120,steps));
    }
    private static void clean(Lesson lesson){
        TrainerPractice p=new TrainerPractice(lesson);
        MascotGrade g=new MascotGrade();
        int time=65000;
        for(int[] row:lesson.steps){
            int release=p.held&~row[2];
            while(release!=0){
                check(!g.edge(p,Integer.numberOfTrailingZeros(release),false,(time-1)&65535),"release");
                release&=release-1;
            }
            int press=row[0]&~row[2],chord=0;
            while(press!=0){
                int k=Integer.numberOfTrailingZeros(press);
                press&=press-1;
                check(g.edge(p,k,true,(time+chord*7)&65535)==(press==0),"only full grip");
                check(!g.edge(p,k,true,time&65535),"duplicate");
                chord++;
            }
            check(g.streak==p.step,"one combo per step");
            if(p.step==1)check(g.notes(false)==-1 && g.rhythm(false)==-1,"no instant perfect");
            time+=row[1];
        }
        check(p.done() && p.score()==100 && p.errors==0 && g.resultCue()==MascotGrade.WIN,"finish "+lesson.id);
        check(g.notes(true)==100 && g.rhythm(true)==(p.step==1?-1:100),"final "+lesson.id);
        practices++;
    }
    private static void corrections(){
        TrainerPractice p=phrase(3,4,8,16);
        MascotGrade g=new MascotGrade();
        check(!g.edge(p,0,true,65400) && !g.edge(p,0,true,65401),"partial and duplicate");
        check(g.edge(p,6,true,65406) && g.cue==MascotGrade.MISS && g.notes(false)==0,"wrong note");
        check(!g.edge(p,1,true,65412),"still held");
        check(g.edge(p,6,false,65430) && g.cue==MascotGrade.RECOVER && g.streak==1,"repaired chord");
        check(g.notes(false)==50 && g.rhythm(false)==-1,"one error then right");
        g.edge(p,1,false,65435);
        g.edge(p,0,false,65438);
        check(g.edge(p,2,true,264) && g.cue==MascotGrade.EARLY && p.lastDelay==-100,"clock wrap");
        check(g.rhythm(false)==0 && g.streak==0,"early and pitch are distinct");
        g.edge(p,2,false,280);
        check(g.edge(p,3,true,864) && g.cue==MascotGrade.LATE,"late");
        g.edge(p,3,false,875);
        check(g.edge(p,4,true,1364) && g.cue==MascotGrade.RECOVER && g.streak==1,"timing recovered");
        check(g.notes(true)==80 && g.rhythm(true)==33 && g.resultCue()==MascotGrade.FINISH,"imperfect result");
        for(int delta=-63;delta<=63;delta++){
            p=phrase(1,2);
            g=new MascotGrade();
            g.edge(p,0,true,10000);g.edge(p,0,false,10100);
            g.edge(p,1,true,10500+delta);
            check(g.resultCue()==(delta < -62?MascotGrade.EARLY:delta>62?MascotGrade.LATE:MascotGrade.WIN),
                    "tolerance "+delta);
        }
    }
    private static void reconnect(){
        TrainerPractice p=phrase(1,2,4);
        MascotGrade g=new MascotGrade();
        g.edge(p,0,true,65534);
        p.snapshot(2);
        check(!g.edge(p,1,true,3000) && !g.edge(p,1,false,3010),"snapshot held");
        check(g.streak==1 && g.rhythm(true)==-1 && p.errors==0,"restore without penalty");
        g.edge(p,1,true,8000);g.edge(p,1,false,8021);
        check(g.cue==MascotGrade.HIT && g.rhythm(true)==-1,"no timing across break");
        g.edge(p,2,true,8500);
        check(p.done() && g.resultCue()!=MascotGrade.WIN && g.rhythm(true)==100,"partial clock history");
    }
    private static void recent(){
        TrainerPractice p=phrase(1,1,1,1,1,1,1,1,1);
        MascotGrade g=new MascotGrade();
        g.edge(p,1,true,0);g.edge(p,1,false,1);
        for(int i=1;i<=9;i++){
            g.edge(p,0,true,500*i);g.edge(p,0,false,500*i+5);
        }
        check(g.notes(false)==100 && g.notes(true)==90 && g.rhythm(true)==100,"recent vs history");
        check(g.resultCue()==MascotGrade.FINISH,"imperfect overall");
    }
    private static void free(){
        PracticeJam j=new PracticeJam();
        MascotGrade g=new MascotGrade();
        int[] gaps={0,20,40,500,1000,1500,2000,2600};
        for(int i=0;i<gaps.length;i++){
            j.stroke(53+i,1<<i,53,1,false,-3,-1,"",gaps[i],false);
            g.jam(-1,j.lastRhythm,j.combo);
            if(i<4)check(g.rhythm(true)==-1,"no premature timing");
        }
        check(g.notes(true)==-1 && g.rhythm(true)==75 && g.cue==MascotGrade.OFF_BEAT,"no free pitch target");
        j.reanchor();
        j.stroke(60,128,53,1,false,-3,-1,"",42000,false);
        check(j.lastRhythm==0,"free reset");
        g.jam(0,0,0);
        check(g.cue==MascotGrade.MISS && g.streak==0,"scale");
        g.jam(2,1,1);
        check(g.cue==MascotGrade.RECOVER && g.notes(false)==50,"scale recovery");
    }
    public static void main(String[] args)throws Exception{
        String src=args.length>0?args[0]:"android/src/main/assets/sloop-course.json";
        try(FileInputStream in=new FileInputStream(src)){
            for(SloopCourse.Unit unit:new SloopCourse(in).units)if(unit.playable())
                for(boolean en:new boolean[]{false,true})
                    for(int speed:new int[]{25,50,75,100,125})
                        clean(LessonIO.from(new JSONObject(unit.practice()),en).atSpeed(speed));
        }
        corrections();reconnect();recent();free();
        System.out.println("PASS MascotGrade "+checks+" checks. "+practices+" clean practices, chord correction, 16-bit wrap, off-beat, reconnect, history, free/jam.");
    }
}
