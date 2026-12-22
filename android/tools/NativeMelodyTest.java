// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import javax.sound.midi.*;

/** PC only. Run with the real JNI library and a JDK, using -Xcheck:jni. */
final class NativeMelodyTest {
    private static int checks;
    private static void require(boolean passed){
        if(!passed)throw new AssertionError("check "+(checks+1));
        checks++;
    }

    /** v1 fixture, two patterns per track. The second pattern is selected.
     * Internal slot 3 belongs to drums, so panel track 4 must use slot 4. */
    private static byte[] project(int notes){
        ByteBuffer b=ByteBuffer.allocate(16384).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x4a504247).put((byte)1).putFloat(120);
        for(int i=0;i<8;i++){
            b.position(b.position()+4+16*4+4*4+2);
            b.put((byte)1);
        }
        b.putShort((short)10);
        for(int slot=0;slot<5;slot++){
            for(int pattern=0;pattern<2;pattern++){
                int n=pattern==0?1:notes;
                b.put((byte)slot).put((byte)pattern).putShort((short)128).putShort((short)n);
                for(int j=0;j<n;j++){
                    int pitch=(pattern==0?40:60)+slot;
                    b.putShort((short)(j*96)).putShort((short)48).put((byte)pitch).put((byte)(95+slot));
                }
            }
        }
        return Arrays.copyOf(b.array(),b.position());
    }

    private static void reject(byte[] input,int track,boolean empty){
        try{NativeRender.melody(input,track);throw new AssertionError("Bad clip request accepted");}
        catch(IOException ex){require((ex instanceof NativeRender.Empty)==empty);}
    }

    private static void inspect(byte[] input,int track,int expected)throws Exception{
        byte[] before=input.clone();
        byte[] data=NativeRender.melody(input,track);
        require(Arrays.equals(before,input));
        require(data.length<=4096 && data.length>=26);
        require(Arrays.equals(data,NativeRender.melody(input,track)));
        require(MidiSystem.getMidiFileFormat(new ByteArrayInputStream(data)).getType()==0);
        Sequence seq=MidiSystem.getSequence(new ByteArrayInputStream(data));
        require(seq.getTracks().length==1 && seq.getDivisionType()==Sequence.PPQ && seq.getResolution()==384);
        Track events=seq.getTracks()[0];
        boolean tempo=false,signature=false;
        int notes=0, releases=0;
        int[] held=new int[128];
        for(int i=0;i<events.size();i++){
            MidiEvent event=events.get(i);
            MidiMessage msg=event.getMessage();
            if(msg instanceof MetaMessage){
                MetaMessage meta=(MetaMessage)msg;
                if(meta.getType()==0x51){
                    tempo=true;
                    if(expected>0)require(Arrays.equals(meta.getData(),new byte[]{7,(byte)161,32}));
                }
                if(meta.getType()==0x58)signature=true;
            }else if(msg instanceof ShortMessage){
                ShortMessage m=(ShortMessage)msg;
                require(m.getChannel()==0);
                boolean on=m.getCommand()==ShortMessage.NOTE_ON && m.getData2()>0;
                int pitch=m.getData1();
                if(expected>0){
                    int slot=track==4?4:track-1;
                    require(pitch==60+slot);
                    require(event.getTick()==(on?notes:releases)*96L+(on?0:48));
                    if(on)require(m.getData2()==95+slot);
                }
                if(on){
                    require(++held[pitch]==1);
                    notes++;
                }else{
                    require(m.getCommand()==ShortMessage.NOTE_OFF || m.getCommand()==ShortMessage.NOTE_ON);
                    require(--held[pitch]==0);
                    releases++;
                }
            }
        }
        require(tempo && signature && notes>0 && notes==releases);
        if(expected>0)require(notes==expected && seq.getTickLength()==128*96L);
        List<Lesson> lessons=TrainerMidi.parse(data,"Pattern "+track);
        require(!lessons.isEmpty());
        int steps=0;
        for(Lesson lesson:lessons)steps+=lesson.steps.length;
        require(steps>0);
        if(expected>0)require(steps==expected);
        System.out.printf("track=%d MIDI=%d ticks=%d notes=%d steps=%d phrases=%d%n",
                track,data.length,seq.getTickLength(),notes,steps,lessons.size());
    }

    public static void main(String[] args)throws Exception{
        require(NativeRender.available());
        byte[] p=project(4);
        reject(null,1,false);
        for(int track:new int[]{Integer.MIN_VALUE,-1,0,5,6,Integer.MAX_VALUE})reject(p,track,false);
        for(int i=0;i<5;i++){
            byte[] bogus=p.clone();
            bogus[i]=(byte)255;
            reject(bogus,1,false);
        }
        reject(Arrays.copyOf(p,52993),1,false);
        reject(Arrays.copyOf(p,1048576),1,false);
        reject(project(129),1,false);
        for(int i=0;i<p.length;i++)reject(Arrays.copyOf(p,i),1,false);
        for(int i=1;i<=4;i++){
            reject(project(0),i,true);
            inspect(p,i,4);
        }
        inspect(project(128),4,128);
        for(String path:args){
            byte[] file=Files.readAllBytes(Paths.get(path));
            System.out.println("Checking "+path);
            for(int i=1;i<=4;i++)inspect(file,i,0);
        }
        inspect(p,4,4);
        System.out.println("PASS "+checks+" JNI/SMF checks including "+p.length+" truncated prefixes, empty patterns, panel order, velocity, tempo and trainer import");
    }
}

