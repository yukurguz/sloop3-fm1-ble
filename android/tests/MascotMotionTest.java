// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;

/** Host JDK 17. The optional argument is the TSV output of live_mix.c --tsv. */
public final class MascotMotionTest {
    static int checks;
    static void check(boolean pass,String reason){
        checks++;
        if(!pass)throw new AssertionError(reason);
    }
    static byte[] packet(int ms,int flags,int phase,int left,int right,int level,int vel){
        byte[] b={(byte)ms,(byte)(ms>>8),120,(byte)phase,(byte)flags,(byte)left,(byte)right,
                0,0,0,0,0,0,0,0,0,0};
        for(int t=0;t<5;t++){
            b[7+t]=(byte)level;b[12+t]=(byte)vel;
        }
        return b;
    }
    static void allTracks(){
        MascotMotion motion=new MascotMotion();
        for(int mask=0;mask<32;mask++){
            int at=mask*50;
            motion.accept(packet(at,1|(mask<<3),20,112,29,80,77),at);
            for(int i=0;i<5;i++){
                boolean audible=(mask&(1<<i))!=0;
                check(audible==(motion.meter[i]>0),"solo/mute meter "+mask);
                check(audible==(motion.hit[i]>0),"solo/mute hit "+mask);
            }
            for(int actor=0;actor<2;actor++){
                check((mask!=0)==(motion.drive[actor]>0),"every track drives both actors");
                check((mask!=0)==(motion.accent[actor]>0),"every attack moves both actors");
                check((mask!=0)==(motion.pose(actor,4,at)!=0),"silent cast for all mute");
                check(motion.pose(actor,4,at+MascotMotion.TIMEOUT)==0,"timeout returns to rest");
            }
        }
        motion.clear();
        motion.accept(packet(0,249,0,250,220,0,0),0);
        check(motion.pose(0,4,100)==0,"metronome or tails without dry signal");
        motion.accept(packet(90,251,20,0,0,200,127),90);
        check(!motion.animating(90) && motion.kick==0,"silent DAC trumps stale meters");
        motion.accept(packet(180,251,35,230,100,170,120),180);
        check(motion.pose(1,4,180)==65 && motion.kick>0,"kick and loud accents jump");
        motion.accept(packet(260,249,47,230,100,170,0),260);
        check(motion.accent[0]==0 && motion.accent[1]==0 && motion.kick==0,"no repeated accent");
        motion.accept(packet(310,249,55,3,1,6,1),310);
        check(motion.pose(0,4,310)>=66 && motion.pose(1,4,310)>=66,"quiet skeleton");
        motion.accept(packet(380,249,60,255,0,88,0),380);
        check(motion.drive[0]>motion.drive[1],"left stereo");
        motion.accept(packet(440,249,68,0,255,88,0),440);
        check(motion.drive[1]>motion.drive[0],"right stereo");
        System.out.println("PASS 32 mute/solo masks, both actors, all five attacks, stereo, quiet and loud poses");
    }
    static void timing(){
        MascotMotion motion=new MascotMotion();
        check(!motion.accept(null,0) && !motion.accept(new byte[16],0),"malformed");
        check(motion.accept(packet(65500,249,250,99,99,100,15),0),"start");
        check(motion.accept(packet(70,249,6,90,90,90,0),106),"ms16 rollover");
        check(motion.beat(106)==4+6/64f,"measured bar rollover");
        check(motion.beat(306)==motion.beat(476),"no indefinite tempo extrapolation");
        check(!motion.accept(packet(70,251,6,255,118,106,126),151),"duplicate");
        check(!motion.accept(packet(69,251,6,250,109,100,127),200),"out of order");
        check(motion.kick==0 && motion.hit[0]==0,"no stale attack");
        check(motion.accept(packet(140,253,0,95,95,75,0),230),"project switch");
        check(motion.beat(230)==0 && motion.hit[0]==0,"fresh bar");
        check(motion.accept(packet(200,252,0,92,90,55,0),290),"stop");
        check(motion.pose(0,4,290)==0 && motion.pose(1,8,290)==0,"tails do not dance");
        check(motion.accept(packet(300,252,0,96,92,99,90),390),"live note with transport stopped");
        check(motion.pose(0,4,390)!=0 && motion.beat(390)==motion.beat(432),"manual onset");
        check(!motion.touch(14,true,400),"screen blocked with active BLE visualizer");
        check(!motion.animating(800) && motion.pose(1,8,800)==0,"stale link");
        check(!motion.accept(packet(300,254,0,99,99,99,127),805),"delayed duplicate");
        motion.clear();
        check(motion.touch(14,true,870) && motion.pose(1,8,870)!=0,"local practice");
        check(motion.meter[0]==0 && motion.left==0 && motion.right==0,"no mock PCM");
        check(!motion.touch(14,true,881),"held key");
        motion.touch(14,false,890);
        check(motion.touch(14,true,901),"next note");
        motion.clear();
        check(!motion.animating(910),"explicit reset");
        System.out.println("PASS device clock and bar rollover, STOP, manual playing, project change, stale/duplicate frames, disconnect");
    }
    static void firmware(Path source)throws Exception{
        MascotMotion motion=new MascotMotion();
        int frames=0, attacks=0, animated=0, stopped=0;
        int[] counts=new int[5];
        for(String row:Files.readAllLines(source)){
            String[] fields=row.split("\\t");
            long ms=Long.parseLong(fields[0]);
            byte[] b=HexFormat.of().parseHex(fields[1]);
            byte[] original=b.clone();
            check(motion.accept(b,ms),"real op15 frame");
            check(java.util.Arrays.equals(b,original),"immutable packet");
            if(ms==2400)check(motion.beat(ms)==0,"project bar restart");
            for(int t=0;t<5;t++){
                if(ms>=1800 && ms<2400 && t!=2)
                    check(motion.meter[t]==0 && motion.hit[t]==0,"T3 solo");
                if(ms>=3300 && ms<4200 && t==4)
                    check(motion.meter[t]==0 && motion.hit[t]==0,"T5 mute");
                if(motion.hit[t]!=0){counts[t]++;attacks++;}
            }
            for(int i=0;i<2;i++){
                int pose=motion.pose(i,4,ms);
                check(pose>=0 && pose<98,"pose bounds");
                if(ms>=4800)check(pose==0,"STOP blocks dancing on lingering sound");
                if(ms<4800)check(pose>0,"sequencer alone drives both actors");
            }
            if(ms<4800)animated++;else stopped++;
            frames++;
        }
        for(int t=0;t<5;t++)check(counts[t]>0,"missing track "+t);
        check(frames==85 && animated==80 && stopped==5,"test trace completeness");
        System.out.println("PASS firmware → Android animation: "+frames+" frames, "+attacks+
                " attacks "+java.util.Arrays.toString(counts)+", "+animated+" animated, "+stopped+" STOP");
    }
    // Optional host/twin train-demo output. Each row has a stereo sample
    // offset then the exact BLE payload, captured together with audio.wav.
    static void composition(Path csv)throws Exception{
        MascotMotion m=new MascotMotion();
        int[] hits=new int[5];
        int play=0,stop=0,jump=0,normal=0,quiet=0;
        for(String row:Files.readAllLines(csv)){
            if(row.startsWith("frame") || row.isBlank())continue;
            String[] fields=row.split(",");
            long ms=Long.parseLong(fields[0])*1000/44118;
            byte[] b=new byte[17];
            for(int i=0;i<17;i++)b[i]=(byte)Integer.parseInt(fields[1+i]);
            check(m.accept(b,ms),"twin frame");
            boolean running=(b[4]&1)!=0;
            if(running)play++;else stop++;
            for(int t=0;t<hits.length;t++)if(m.hit[t]>0)hits[t]++;
            for(int i=0;i<2;i++){
                int pose=m.pose(i,4,ms);
                if(!running)check(pose==0,"idle at STOP");
                if(pose==65)jump++;
                else if(pose>65)quiet++;
                else if(pose>0)normal++;
            }
        }
        for(int n:hits)check(n>0,"missing panel track");
        check(play>0 && stop>0 && jump>0 && normal>0 && quiet>0,"missing playback state");
        System.out.println("PASS PC twin: "+play+" PLAY, "+stop+" STOP, track hits "+java.util.Arrays.toString(hits)+
                ", actor poses "+quiet+" quiet, "+normal+" full, "+jump+" accent");
    }
    public static void main(String[] args)throws Exception{
        allTracks();
        timing();
        if(args.length>0)firmware(Path.of(args[0]));
        if(args.length>1)composition(Path.of(args[1]));
        System.out.println("PASS "+checks+" checks; host JVM, synthetic sound, no Bluetooth or hardware");
    }
}
