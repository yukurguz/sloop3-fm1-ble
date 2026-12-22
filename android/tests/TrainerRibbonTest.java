// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import org.json.JSONArray;

public final class TrainerRibbonTest {
    private static int checks;
    private static void yes(boolean ok){
        checks++;
        if(!ok)throw new AssertionError("check "+checks);
    }
    private static void eq(double want,double actual){yes(Math.abs(actual-want)<1e-6);}
    private static void checkGeometry(Lesson lesson){
        RibbonModel map=new RibbonModel(lesson,null,-1);
        for(int i=0;i<map.notes.length;i++){
            int[] row=map.notes[i];
            eq(i,map.first(map.beat[i]));
            eq(i+1,map.first(map.beat[i+1]));
            eq(map.beat[i],map.position(i,true,0));
            eq(map.beat[i],map.position(i+1,false,0));
            eq(map.beat[i+1],map.position(i+1,false,row[1]*2L));
            eq(row[1],map.ms[i+1]-map.ms[i]);
            int hand=RibbonModel.left(lesson.kind,row[0]);
            yes((hand&~row[0])==0 && (hand==0 || hand!=row[0]));
            for(int keys=row[0];keys!=0;keys&=keys-1){
                double end=map.end(i,Integer.lowestOneBit(keys));
                yes(end>map.beat[i] && end<=map.beat[i+1]);
            }
        }
        // Small portrait, landscape and large portrait. The entire
        // 27-note range must keep distinct rows even in a dense voicing.
        for(int height:new int[]{27,31,47,56,98,148}){
            int prior=height;
            for(int key=map.low;key<=map.high;key++){
                int y=map.y(key,height);
                yes(y>=0 && y<prior);
                prior=y;
            }
        }
    }
    private static void midi()throws Exception{
        // 96 PPQ. The second attack runs at 60 BPM, the first at 120.
        byte[] body={0,(byte)0x90,60,90,96,(byte)0x80,60,0,
               0,(byte)0xff,81,3,15,66,64,
               0,(byte)0x90,62,90,96,(byte)0x80,62,0,
               0,(byte)0x90,64,90,96,(byte)0x80,64,0,0,(byte)0xff,47,0};
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(DataOutputStream w=new DataOutputStream(bytes)){
            w.writeInt(0x4D546864);w.writeInt(6);w.writeShort(0);w.writeShort(1);
            w.writeShort(96);w.writeInt(0x4D54726b);w.writeInt(body.length);w.write(body);
        }
        TrainerMidi.Study study=TrainerMidi.study(bytes.toByteArray(),"clock",true);
        RibbonModel m=new RibbonModel(study.whole.atSpeed(50),study,0);
        yes(m.sourceGrid);eq(3,m.notes.length);
        eq(1,m.beat[1]);eq(2,m.beat[2]);eq(3,m.beat[3]);
        eq(1000,m.ms[1]);eq(3000,m.ms[2]);
        Lesson cut=new Lesson("cut","","","","melody",60,new int[][]{m.notes[1],m.notes[2]});
        m=new RibbonModel(cut,study,1);
        eq(1,m.beat[0]);eq(2,m.beat[1]);eq(3,m.beat[2]);
        yes(!new RibbonModel(cut,study,2).sourceGrid);
        eq(.5,m.bound(-3,.5));eq(2.5,m.bound(4,.5));
    }
    public static void main(String[] args)throws Exception{
        int c=1<<7,e=1<<11,g=1<<14;
        Lesson held=new Lesson("demo","","","","hold",120,new int[][]{
                {c|e|g,500,0,175},{c|e|1<<17,1000,c|e,750}});
        RibbonModel map=new RibbonModel(held,null,-1);
        checkGeometry(held);
        eq(1,map.end(0,c));eq(.35,map.end(0,g));eq(2.5,map.end(1,e));
        eq(.5,map.position(1,false,250));eq(1.5,map.position(1,true,250));
        yes(RibbonModel.left("hold",c|e|g)==(c|e));
        yes(RibbonModel.left("walk",c|e|g)==c);
        yes(RibbonModel.chord(53,c|e|g).equals("C"));
        yes(RibbonModel.chord(53,(1<<19)|e|g).equals("C/E"));
        yes(RibbonModel.chord(53,c|(1<<10)|g).equals("Cm"));
        yes(RibbonModel.chord(53,c|e|g|(1<<18)).equals("Cmaj7"));
        yes(RibbonModel.chord(255,c|e|g).isEmpty());
        for(float z:RibbonModel.ZOOM){
            int div=RibbonModel.divisions(z*36);
            yes(div<=8 && div>=0 && z*36/Math.max(1,div)>=8);
        }
        int[][] full=new int[16384][];
        for(int i=0;i<full.length;i++)full[i]=new int[]{i%2==0?1:1<<26,30000,0};
        checkGeometry(new Lesson("long","","","","melody",400,full).atSpeed(50));
        midi();
        System.out.println("PASS gate, hold, chord, left/right, pitch lanes, all zoom levels, 16384 steps, tempo map and A/B offset");
        if(args.length>0){
            JSONArray data=new JSONArray(Files.readString(Paths.get(args[0])));
            for(int i=0;i<data.length();i++){
                Lesson l=LessonIO.from(data.getJSONObject(i),i%2==0);
                for(int speed:new int[]{25,50,75,100,125})checkGeometry(l.atSpeed(speed));
            }
            System.out.println("PASS "+data.length()+" lessons x 5 speeds");
        }
        System.out.println("PASS "+checks+" checks");
    }
}
