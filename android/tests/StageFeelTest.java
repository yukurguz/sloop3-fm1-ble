// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Host JDK test. No android.jar, private assets, radio, or synthesizer. */
public final class StageFeelTest {
    static int checks;
    private static void check(boolean yes){
        checks++;
        if(!yes)throw new AssertionError("stage check "+checks);
    }
    public static void main(String[] args){
        StageFeel f=new StageFeel();
        check(!f.visible);
        f.judge(-1,-1,1,StageFeel.HIT,false,20);
        check(f.mood==0 && f.visible && f.note.equals("—") && f.beat.equals("—"));
        check(f.event(769)==StageFeel.HIT && f.event(770)==0);
        f.judge(100,-1,2,StageFeel.HIT,false,800);
        check(f.mood==1 && f.expression(0,800)>0 && f.expression(1,800)==0);
        f.judge(100,82,4,StageFeel.HIT,false,910);
        check(f.mood==2 && f.title.contains("×4"));
        f.judge(100,91,20,StageFeel.HIT,true,975);
        check(f.mood==2 && f.left.equals("Notes 100%"));
        f.judge(100,92,8,StageFeel.HIT,true,1010);
        check(f.mood==3 && f.expression(0,1010)==3);
        f.judge(100,87,0,StageFeel.EARLY,true,1300);
        check(f.mood==0 && f.flash.equals("Early") && f.expression(0,1300)>0 && f.expression(1,1300)<0);
        f.judge(100,80,0,StageFeel.LATE,false,1450);
        check(f.flash.equals("Поздно") && f.expression(0,1450)>0 && f.expression(1,1450)<0);
        for(int i=1;i<=3;i++){
            f.judge(100-i*12,95,0,StageFeel.MISS,false,1450+i);
            check(f.mood==(i<3?-1:-2) && f.expression(0,1455)<0 && f.expression(1,1455)>0);
        }
        f.judge(75,95,1,StageFeel.BACK,false,1500);
        check(f.mood==0 && f.expression(0,1500)>0);
        f.judge(-1,-1,0,StageFeel.NONE,false,1500);
        check(!f.visible && f.event(1500)==0 && !f.jam(3,2));
        f.judge(-1,-1,2,StageFeel.HIT,false,1510);
        for(int mood=-2;mood<=3;mood++){
            f.jam(mood,2);check(f.mood==(mood==3?5:mood));
        }
        check(f.label.equals("Легенда") && f.note.equals("—"));
        f.jam(3,1);check(f.mood==4 && f.label.equals("Виртуоз"));
        f.judge(100,100,8,StageFeel.WIN,false,3200);
        check(f.event(4449)==StageFeel.WIN && f.event(4450)==0);
        f.judge(90,90,5,StageFeel.END,true,5600);
        check(f.flash.equals("Result") && f.mood==2);
        f.clear();
        check(!f.visible && f.expression(0,5600)==0 && f.title.isEmpty());
        for(int n=-1;n<=100;n++)for(int r=-1;r<=100;r++){
            f.judge(n,r,400,StageFeel.HIT,false,1);
            check(f.mood>=0 && f.mood<=3);
            check(f.mood!=3 || n>=92 && r>=92);
        }
        System.out.println("PASS "+checks+" checks, reactions to notes and rhythm, rank, reset and thresholds");
    }
}
