// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.util.*;
import static io.github.yukurguz.sloopprojects.UsbKeysMidi.*;

/** Run as a plain JVM main, no BLE/MIDI device, Android APIs or privileges. */
public final class UsbKeysTest {
    private static int tests;
    private static void check(boolean b){tests++;if(!b)throw new AssertionError("check "+tests);}
    private static byte[] packet(int... data){
        byte[] b=new byte[data.length];
        for(int i=0;i<data.length;i++)b[i]=(byte)data[i];
        return b;
    }
    private static String note(int ch,int p,boolean down,long t){return ch+":"+p+":"+down+":"+t;}
    private static void decode(){
        byte[] wire=packet(0x11,0x01,0x90,53,0xf8,1,57,91,0xfe,60,64,53,0,
                0x80,57,62,60,64,0x90,62,0x90,63,61,63,80,63,0,
                0xf0,0x7d,0x10,0x20,0xf8,0xf7,64,127,0xc0,55,66,1,0xe0,62,45,70,1,
                0xb0,64,127,0x92,63,90,0xf1,5,35,67,0x82,63,55,
                0x99,36,127,0xb9,123,0,0x99,35,64,0xb9,120,0,0xff,36,80);
        List<String> expect=Arrays.asList("0:53:true:1","0:57:true:1","0:60:true:1",
                "0:53:false:1","0:57:false:1","0:60:false:1","0:63:true:1","0:63:false:1",
                "2:63:true:1","2:63:false:1","9:36:true:1","9:-1:false:1","9:35:true:1",
                "9:-1:false:1","-1:-1:false:1");
        for(int chunk=1;chunk<=wire.length;chunk++){
            List<String> out=new ArrayList<>();
            Stream parser=new Stream((ch,p,d,t)->out.add(note(ch,p,d,t)));
            for(int i=0;i<wire.length;i+=chunk){
                int n=Math.min(chunk,wire.length-i);
                byte[] slice=new byte[n+11];
                System.arraycopy(wire,i,slice,6,n);parser.read(slice,6,n,1);
            }
            check(out.equals(expect));
            check(parser.snapshot(new Setup())==0);
        }
        ArrayList<String> ticks=new ArrayList<>();
        Stream parser=new Stream((ch,p,d,t)->ticks.add(note(ch,p,d,t)));
        parser.read(packet(0x90,53),0,2,65535);
        parser.read(packet(0xf8,99,53,0),0,4,65541);
        check(ticks.equals(Arrays.asList("0:53:true:65535","0:53:false:65541")));
        System.out.println("PASS fragmented wire, offsets, running status, duplicates, Note On 0, release, realtime interleave, SysEx, timestamps, CC panic");
    }
    private static void ranges(){
        Setup k=new Setup();
        int[] sizes={12,13,25,27,32,37,49,61,73,76,85,88,97};
        int[] starts={60,60,48,53,53,48,36,36,24,28,24,21,12};
        for(int i=0;i<sizes.length;i++){
            k.preset(i);check(k.size()==sizes[i] && k.low==starts[i] && k.zone(k.origin));
        }
        k.preset(3);check(k.origin==53 && k.high==79);
        k.learn();k.press(79);k.press(53);check(!k.learning && k.low==53 && k.high==79);
        k.learn();k.press(21);k.press(31);check(k.tooShort && k.learning && k.first==-1);
        k.press(21);k.press(108);check(k.size()==88 && k.origin==53);
        k.learn();k.press(48);k.cancelLearn();check(k.low==21 && k.high==108);
        check(k.shift(1) && k.shift(-1) && k.shift(12) && k.shift(-12));
        check(!k.range(0,128) && !k.range(-1,10) && !k.range(78,88));
        check(!k.range(79,53) && !k.zone(102));
        check(k.range(0,127) && !k.shift(-1) && !k.shift(1));
        int total=0;
        for(int lo=0;lo<128;lo++)for(int hi=lo+11;hi<128;hi++){
            total++;
            check(k.range(lo,hi) && k.zone(k.origin) && k.origin%12==5 && k.base()==k.origin);
            for(int i=0;i<27;i++){
                int pitch=k.base()+i,oct=k.octave(1<<i);
                check(oct!=UNREACHABLE);
                check(lo+12*oct<=pitch && hi+12*oct>=pitch);
                check(k.index(0,pitch)==i);
            }
        }
        k.preset(0);
        check(k.octave(1)==-1 && k.octave(1<<7)==0 && k.octave(1<<26)==1);
        check(k.octave((1<<26)|1)==UNREACHABLE);
        Lesson chord=new Lesson("usb","","","","chords",100,new int[][]{{(1<<26)|1,400,0}});
        check(!k.possible(chord));k.preset(3);check(k.possible(chord));
        for(int c=0;c<16;c++)for(int p=0;p<128;p++)
            check(k.index(c,p)==(c==0 && p>=53 && p<=79?p-53:-1));
        int[] gm={36,35,38,39,42,46,44,37,40,41,48,49,51,70,63,56};
        k.channel=9;
        for(int mode:new int[]{GM,PADS}){
            k.mode=mode;check(k.base()==255);
            for(int n=0;n<128;n++){
                int expected=-1;
                for(int i=0;i<16;i++)if(n==(mode==GM?gm[i]:36+i))expected=TrainerLayout.WHITE[i];
                check(k.index(9,n)==expected && k.index(1,n)==-1);
            }
        }
        System.out.println("PASS all "+total+" valid endpoint pairs, 12 SMK presets + FM-1, either direction, OCT +/- including unreachable chords, all 16 channels, exact GM + PADS");
    }
    private static void fences(){
        Setup k=new Setup();
        ArrayDeque<Runnable> main=new ArrayDeque<>();
        List<String> events=new ArrayList<>();
        int[] fail={0};
        Gate g=new Gate(main::add,(ch,p,d,t)->events.add(note(ch,p,d,t)),()->fail[0]++);
        g.read(packet(0x90,53,64,57,64,60,64),0,7,5);
        check(g.fence(k,7)==(1|16|128));
        while(!main.isEmpty())main.remove().run();
        check(events.isEmpty());
        for(int i=0;i<400;i++)g.read(packet(0x91,60,127,60,0,0x99,36,80,36,0),0,10,7);
        check(main.isEmpty() && fail[0]==0);
        g.read(packet(0x80,53,0,57,0,60,0),0,7,8);
        while(!main.isEmpty())main.remove().run();
        check(events.size()==3 && g.fence(k,9)==0);
        // A data byte arrived before a lesson switch. Don't credit its attack.
        g.read(packet(0x90,53),0,2,10);
        check(g.fence(k,11)==0);
        g.read(packet(77),0,1,12);
        main.remove().run();
        check(events.get(3).equals("0:-1:true:10"));
        check(g.fence(k,13)==1);g.flush(14);
        check(g.fence(k,15)==0);
        g.read(packet(0x90,53,127,53,0),0,5,16);
        g.close();
        while(!main.isEmpty())main.remove().run();
        check(events.size()==4 && fail[0]==0);
        Gate hot=new Gate(main::add,(ch,p,d,t)->events.add(note(ch,p,d,t)),()->fail[0]++);
        byte[] notes=packet(0x90,53,127,53,0);
        for(int i=0;i<500;i++)hot.read(notes,0,5,19);
        check(main.size()==129);
        while(!main.isEmpty())main.remove().run();
        check(fail[0]==1 && events.size()==4);
        System.out.println("PASS input fences for calibration, held keys, subsequent lessons, in-flight fragments, flush, disconnect, overload");
    }
    private static void score(){
        Setup k=new Setup();
        ArrayDeque<Runnable> main=new ArrayDeque<>();
        Lesson item=new Lesson("test","","","","chords",120,new int[][]{
                {1|16|128,500,0},{1<<26,500,0}});
        TrainerPractice run=new TrainerPractice(item);
        Gate g=new Gate(main::add,(ch,n,down,when)->{
            int key=k.index(ch,n);
            if(key>=0)run.edge(key,down,(int)(when/1000000L));
        },()->{throw new AssertionError();});
        g.read(packet(0x90,53,120),0,3,65000000000L);
        run.snapshot(g.fence(k,65001000000L));
        while(!main.isEmpty())main.remove().run();
        check(run.waiting() && run.step==0 && run.held==1);
        g.read(packet(0x90,53,0),0,3,65002000000L);
        // Ignore an entire chord on another channel, a SysEx message and a key
        // outside the selected 27. Simulate scheduling jitter by processing
        // the actual two attacks together after time wraps at 65536 ms.
        byte[] foreign=packet(0x91,53,120,57,120,60,120,0xf0,0x7d,53,120,0xf7,0x90,52,100);
        g.read(foreign,0,foreign.length,65100000000L);
        g.read(packet(0x90,53,120,57,120,60,120),0,7,65200000000L);
        g.read(packet(0x80,53,60,57,60,60,60),0,7,65400000000L);
        g.read(packet(0x90,79,127),0,3,65700000000L);
        while(!main.isEmpty())main.remove().run();
        check(run.done() && run.score()==100 && run.errors==0 && run.timing()==0);
        TrainerPractice next=new TrainerPractice(item);
        next.snapshot(g.fence(k,65900000000L));
        check(next.held==(1<<26) && next.waiting() && next.step==0);
        g.close();
        System.out.println("PASS USB -> TrainerPractice chord, timing across wrap, no calibration score, next lesson release fence");
    }
    public static void main(String[] args){decode();ranges();fences();score();System.out.println("PASS "+tests+" checks without any device");}
}
