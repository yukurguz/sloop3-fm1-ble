// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Production packet decoder, command framing and capture loop on a host JVM. */
public final class BleCaptureTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void fix(byte[] p){Protocol.put(p,114,BleIma.crc(p),2);}
    private static byte[] packet(int block){
        byte[] p=new byte[116];
        Protocol.put(p,0,block,2);
        Protocol.put(p,2,block*209,4);
        Protocol.put(p,6,block,2);
        fix(p);return p;
    }
    private static void vectors(String file)throws Exception{
        byte[] packets=Files.readAllBytes(Path.of(file+".bin"));
        byte[] raw=Files.readAllBytes(Path.of(file+".pcm"));
        check(packets.length>0 && packets.length%116==0 && raw.length==packets.length/116*209*2);
        short[] pcm=new short[209];
        int count=0;
        for(int i=0;i<packets.length;i+=116){
            byte[] p=Arrays.copyOfRange(packets,i,i+116);
            check(BleIma.decode(p,pcm)==i/116);
            for(short sample:pcm)check(sample==(short)Protocol.u16(raw,2*count++));
        }
        System.out.println("PASS "+file+" "+count+" samples match the independent reference exactly");
    }
    private static void decoder(){
        short[] pcm=new short[209];
        byte[] p=packet(65536);
        check(BleIma.decode(p,pcm)==65536 && pcm[208]==0);
        for(int i=0;i<928;i++){
            p[i/8]^=(byte)(1<<(i%8));check(BleIma.decode(p,pcm)==-1);p[i/8]^=(byte)(1<<(i%8));
        }
        check(BleIma.decode(null,pcm)==-1 && BleIma.decode(new byte[115],pcm)==-1);
        for(int i:new int[]{0,2,8,9}){
            p=packet(1);p[i]=(byte)(i==8?89:2);fix(p);
            check(BleIma.decode(p,pcm)==-1);
        }
        p=packet(10);p[8]=88;p[9]=1;p[10]=(byte)0xf7;fix(p);
        check(BleIma.decode(p,pcm)==10 && pcm[1]==32767 && pcm[2]==-28669);
        System.out.println("PASS all 928 single-bit corruptions, malformed headers, saturation, flags and seq16 wrap");
    }
    private enum Scenario { STREAM, GAPS, QUEUE, INTERRUPT, EARLY_STOP, LINK, LOCAL, TIMEOUT, TOO_MANY,
        BUSY, NO_MTU, LOST_START, LOST_STOP, STUCK, IMPOSSIBLE, PING_FAIL }
    private static final class Peer implements Protocol.Wire,Protocol.Audio,CaptureSource.Sink {
        final Protocol p=new Protocol(this);
        final Scenario mode;
        Thread worker;
        long now,count;
        final BleCapture take=new BleCapture(this,()->now);
        byte[] reply;
        Consumer<byte[]> receive;
        boolean present=true,older,recording,badPage;
        int format,pcm,start,stop,ping,sub,unsub,done,terminal,commands;
        long missing;
        String reason;
        Peer(Scenario mode){this.mode=mode;}
        @Override public boolean audioPresent(){return present;}
        @Override public void subscribe(Consumer<byte[]> callback)throws Exception{
            check(receive==null && !recording);sub++;
            if(mode==Scenario.NO_MTU)throw new Protocol.NoAudio("MTU");
            receive=callback;
            if(mode==Scenario.EARLY_STOP)take.stop();
        }
        @Override public void unsubscribe(){
            check(receive!=null && !recording);unsub++;
            if(mode==Scenario.GAPS)receive.accept(packet(7)); // final packet during CCCD disable
            receive=null;
        }
        private void respond(byte[] q,int status,int... payload){
            reply=new byte[payload.length+3];
            reply[0]=q[0];reply[1]=q[1];reply[2]=(byte)status;
            for(int i=0;i<payload.length;i++)reply[i+3]=(byte)payload[i];
        }
        @Override public void write(byte[] q){
            check(reply==null && q.length<=20);
            commands++;
            if(recording)check(q[1]==16);
            switch(q[1]){
                case 1:respond(q,0,1);return;
                case 12:respond(q,0,1,1,0);return;
                case 14:respond(q,0,1);return;
                case 17:
                    check(q.length==3);
                    int selector=q[2]&255;
                    int header=(selector>=128 && selector!=255)?selector|0x58:selector;
                    respond(q,0,header^(badPage?1:0),1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16);
                    return;
                case 16:break;
                default:throw new AssertionError("unexpected "+q[1]);
            }
            if(q.length==2){
                check(present);
                if(older)respond(q,2);
                else respond(q,0,1,116,209,0);
                return;
            }
            check(q.length==3 && receive!=null);
            if(q[2]==1){
                start++;
                if(mode==Scenario.BUSY){respond(q,9);return;}
                recording=true;respond(q,0,1);return;
            }
            check(recording);
            if(q[2]==0){
                stop++;
                if(mode==Scenario.STUCK || (mode==Scenario.STREAM && stop<=2)){respond(q,9);return;}
                recording=false;
            }else{
                check(q[2]==2);ping++;
                if(mode==Scenario.PING_FAIL){respond(q,3);return;}
            }
            respond(q,0,0,0,0,0);
            Protocol.put(reply,3,(int)count,4);
        }
        @Override public byte[] read()throws Exception{
            byte[] r=reply;reply=null;
            if(r[1]==16 && ((mode==Scenario.LOST_START && start==1) ||
                    (mode==Scenario.LOST_STOP && stop==1)))throw new IOException("lost ACK");
            return r;
        }
        void next(){receive.accept(packet((int)count++));}
        void init()throws Exception{
            p.auth("123456");check(p.probeExtras() && p.probeAudio());
        }
        private void same(){check(Thread.currentThread()==worker && terminal==0);}
        @Override public void format(int rate,int channels,String details)throws IOException{
            same();check(++format==1 && rate==14706 && channels==1 && !details.isEmpty());
            int n=commands;
            try{p.status();throw new AssertionError();}catch(IOException good){}catch(Exception ex){throw new IOException(ex);}
            try{p.mix();throw new AssertionError();}catch(IOException good){}catch(Exception ex){throw new IOException(ex);}
            try{p.course(new byte[]{1});throw new AssertionError();}catch(IOException good){}catch(Exception ex){throw new IOException(ex);}
            check(commands==n);
            switch(mode){
                case GAPS:
                    receive.accept(packet(1));receive.accept(packet(1));
                    byte[] bad=packet(2);bad[13]++;receive.accept(bad);
                    receive.accept(packet(3));receive.accept(packet(4));
                    count=10;take.stop();return;
                case QUEUE:
                    for(int i=0;i<200;i++)next();
                    take.stop();return;
                case TIMEOUT:now+=3000;return;
                case TOO_MANY:count=43;next();return;
                case IMPOSSIBLE:count=0xffffffffL;take.stop();return;
                default:next();
            }
        }
        @Override public void pcm(short[] samples,int offset,int length)throws IOException{
            same();check(format==1 && offset==0 && length==209 && samples[0]==(short)(pcm+missing/209));
            pcm++;now+=14;
            switch(mode){
                case STREAM:if(pcm<65540)next();else take.stop();break;
                case PING_FAIL:next();break;
                case LINK:take.disconnect();break;
                case LOCAL:throw new IOException("disk full");
                default:take.stop();
            }
        }
        @Override public void gap(long frames){
            same();check(frames>0 && frames<=211*209 && frames%209==0);
            missing+=frames;
        }
        @Override public void ended(String error){same();reason=error;terminal++;}
        void checkTake(ExecutorService serial)throws Exception{
            init();
            if(mode==Scenario.INTERRUPT)take.disconnect();
            serial.submit(()->{worker=Thread.currentThread();take.run(p,()->done++);}).get(12,TimeUnit.SECONDS);
            check(worker!=Thread.currentThread() && take.ended && done==1 && terminal==1 && take.error.equals(reason));
            switch(mode){
                case STREAM:check(reason.isEmpty() && ping>220 && stop==3 && start==1 && pcm==65540 && missing==0);break;
                case GAPS:check(reason.isEmpty() && pcm==4 && missing==6*209);break;
                case QUEUE:check(reason.isEmpty() && pcm==192 && missing==8*209);break;
                case INTERRUPT:check(!reason.isEmpty() && sub==0 && format==0);break;
                case EARLY_STOP:check(start==0 && sub==1 && unsub==1 && format==0);break;
                case LINK:check(!reason.isEmpty() && pcm==1 && stop==0 && unsub==0);break;
                case LOCAL:check(reason.equals("disk full") && stop==1);break;
                case TIMEOUT:check(!reason.isEmpty() && pcm==0 && missing==0 && stop==1);break;
                case TOO_MANY:check(!reason.isEmpty() && missing==43*209 && pcm==0 && stop==1);break;
                case BUSY:check(!reason.isEmpty() && start==1 && stop==0 && format==0);break;
                case NO_MTU:check(reason.equals("MTU") && start==0 && unsub==0);break;
                case LOST_START:check(take.resetLink && start==1 && stop==0);break;
                case LOST_STOP:check(take.resetLink && start==1 && stop==1);break;
                case STUCK:check(take.resetLink && stop>=20 && stop<=65);break;
                case IMPOSSIBLE:check(!reason.isEmpty() && missing==0 && stop==1);break;
                case PING_FAIL:check(take.resetLink && ping==1 && stop==0 && pcm==287);break;
            }
            if(!take.resetLink && mode!=Scenario.LINK && mode!=Scenario.INTERRUPT){
                check(!recording && receive==null && p.status().phase==Protocol.READY);
                byte[] row=p.course(new byte[]{4});check(row.length==17 && row[0]==4);
            }
            System.out.println("PASS "+mode+" blocks="+pcm+" missingFrames="+missing+" start="+start+" stop="+stop+" ping="+ping);
        }
    }
    public static void main(String[] args)throws Exception{
        decoder();
        for(String file:args)vectors(file);
        Peer old=new Peer(Scenario.STREAM);
        old.present=false;old.p.auth("123456");
        int n=old.commands;
        check(!old.p.probeAudio() && old.commands==n);
        old.present=true;old.older=true;check(!old.p.probeAudio());
        byte[] global=old.p.course(new byte[]{-1});check(global.length==17 && global[0]==-1);
        n=old.commands;
        for(int i=0;i<5;i++){
            byte[] pages=old.p.course(new byte[]{(byte)(128+i)});
            check(pages.length==34 && pages[0]==i && pages[16]==16 && (pages[17]&255)==(i|0xd8) && pages[33]==16);
        }
        check(old.commands==n+10);
        for(int selector:new int[]{5,127,133,254}){
            try{old.p.course(new byte[]{(byte)selector});throw new AssertionError();}catch(IOException good){}
        }
        check(old.commands==n+10);
        old.badPage=true;
        try{old.p.course(new byte[]{(byte)128});throw new AssertionError();}catch(Protocol.Fault expected){}
        check(old.commands==n+11);
        System.out.println("PASS legacy without AUDIO, missing OP16, global/track OP17, ordered 34-byte grids and wrong-page rejection");
        ExecutorService serial=Executors.newSingleThreadExecutor();
        try{for(Scenario m:Scenario.values())new Peer(m).checkTake(serial);}
        finally{serial.shutdownNow();}
        System.out.println("PASS serial callbacks, bounded queue, clean STOP or forced reconnect and one terminal result per take");
    }
}
