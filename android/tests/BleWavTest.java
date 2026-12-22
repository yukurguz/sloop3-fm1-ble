// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.Consumer;

/** Firmware codec fixture -> actual BLE client -> Android's recording library. */
public final class BleWavTest implements Protocol.Wire,Protocol.Audio {
    private final Protocol protocol=new Protocol(this);
    private final byte[] fixture,reference;
    private final boolean drops;
    private final int blocks;
    private BleCapture capture;
    private Consumer<byte[]> notify;
    private RecordLibrarySink.Status result;
    private byte[] reply;
    private int index,missing;
    private boolean active;
    private static void check(boolean b){if(!b)throw new AssertionError();}
    private BleWavTest(String prefix,boolean drops)throws Exception{
        this.drops=drops;
        fixture=Files.readAllBytes(Path.of(prefix+".bin"));
        reference=Files.readAllBytes(Path.of(prefix+".pcm"));
        blocks=fixture.length/BleIma.BYTES;
        check(blocks==256 && reference.length==blocks*418);
    }
    @Override public boolean audioPresent(){return true;}
    @Override public void subscribe(Consumer<byte[]> cb){notify=cb;}
    @Override public void unsubscribe(){check(!active);notify=null;}
    @Override public void write(byte[] q){
        check(reply==null);
        byte[] body;
        if(q[1]==1)body=new byte[]{1};
        else if(q[1]==12)body=new byte[]{1,1,0};
        else{
            check(q[1]==16);
            if(q.length==2)body=new byte[]{1,116,(byte)209,0};
            else if(q[2]==1){check(!active && notify!=null);active=true;body=new byte[]{1};}
            else{
                check(active && (q[2]==0 || q[2]==2));
                if(q[2]==0)active=false;
                body=new byte[4];Protocol.put(body,0,index,4);
            }
        }
        reply=new byte[3+body.length];reply[0]=q[0];reply[1]=q[1];
        System.arraycopy(body,0,reply,3,body.length);
    }
    @Override public byte[] read(){byte[] r=reply;reply=null;return r;}
    private long clock(){
        if(active && index<blocks){
            int i=index++;
            byte[] bytes=Arrays.copyOfRange(fixture,i*116,(i+1)*116);
            boolean lost=drops && (i==0 || i==117 || i==blocks-1),corrupt=drops && i==141;
            if(lost || corrupt){Arrays.fill(reference,i*418,(i+1)*418,(byte)0);missing+=209;}
            if(corrupt)bytes[57]^=4;
            if(!lost)notify.accept(bytes);
            if(index==blocks)capture.stop();
        }
        return index*14L;
    }
    private void verify(Path directory)throws Exception{
        protocol.auth("123456");check(protocol.probeAudio());
        RecordLibrarySink writer=new RecordLibrarySink(directory.toFile(),RecordLibrarySink.BLE,()->0,()->null,
                s->{if(s.done){check(result==null);result=s;}});
        capture=new BleCapture(writer,this::clock);
        capture.run(protocol,()->{});
        check(!active && notify==null && index==blocks && result!=null && result.error.isEmpty());
        check(result.channels==1 && result.rate==14706 && result.frames==blocks*209 && result.missing==missing);
        check(WavTake.missing(result.result)==missing && WavTake.source(result.result).equals("BLE"));
        byte[] b=Files.readAllBytes(result.result.toPath());
        check(b.length==44+reference.length && Protocol.u16(b,22)==1 && Protocol.u32(b,24)==14706);
        check(Protocol.u16(b,34)==16 && Protocol.u32(b,40)==reference.length);
        check(Arrays.equals(Arrays.copyOfRange(b,44,b.length),reference));
        System.out.println("PASS "+result.frames+" WAV frames, "+missing+" zero-filled, exact PCM: "+result.result);
    }
    public static void main(String[] args)throws Exception{
        for(boolean drops:new boolean[]{false,true})new BleWavTest(args[0],drops).verify(Path.of(args[1]));
    }
}
