// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.util.*;
import static io.github.yukurguz.sloopprojects.LiveTransfer.Phase.*;

/** Java client + firmware C simulator. No Android device, MIDI or Bluetooth. */
public final class TrainerWireTest implements Protocol.Wire, AutoCloseable {
    private static final String TRAIN="./build/train/protocol/peer";
    private static final String LIVE="./build/live/protocol/peer";
    private static final String PHONE="./build/ble/sim_peer";
    private static final byte[] MIX=HexFormat.of().parseHex("feff7cc80180810807060504f1f2f3f4f5");
    private final Process peer;
    private final BufferedReader in;
    private final PrintStream out;
    private final int[] ops=new int[16];
    private Protocol link=new Protocol(this);
    private long phone=900_000L;
    private byte[] reply;
    private int lag,busyPut,busyFinish,dropMixAfter,skipAck;
    private boolean gap,loseQuick,stopAfterQuick,expireQuick,retryVerify,missingMix;
    private LiveTransfer job;

    private TrainerWireTest(String path)throws Exception{
        String[] cmd=File.separatorChar=='\\'?new String[]{"wsl.exe","-d","Ubuntu-22.04","--",path}:new String[]{path};
        peer=new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        in=peer.inputReader();out=new PrintStream(peer.getOutputStream(),true);
    }
    private static void check(boolean condition){if(!condition)throw new AssertionError();}
    private static void same(byte[] a,byte[] b){check(Arrays.equals(a,b));}
    private String panel(String s){
        out.println(s);
        try{return Objects.requireNonNull(in.readLine(),s);}
        catch(IOException e){throw new UncheckedIOException(e);}
    }
    private void advance(int ms){panel("!advance "+ms);phone+=ms;}
    private void lights(String s){
        String r=panel("!lights");
        if(!s.equals(r))throw new AssertionError(r+" expected "+s);
    }
    @Override public void close()throws Exception{out.close();check(peer.waitFor()==0);}
    @Override public void write(byte[] bytes){
        check(reply==null && bytes.length>=2 && bytes.length<=20);
        int op=bytes[1];ops[op]++;
        if(op==13 && bytes[2]==2 && skipAck!=0){bytes[3]+=skipAck;skipAck=0;}
        reply=HexFormat.of().parseHex(panel(HexFormat.of().formatHex(bytes)));
        if(op==13 && bytes[2]==2 && gap){reply[4]++;gap=false;}
        if(op==14 && bytes[2]==1 && stopAfterQuick){job.cancel();stopAfterQuick=false;}
        if(op==14 && bytes[2]==1 && expireQuick){advance(10000);expireQuick=false;}
        if(op==2 && retryVerify){check(reply[2]==Protocol.BUSY);panel("!g0");retryVerify=false;}
        if(op==15 && missingMix){reply=new byte[]{bytes[0],15,Protocol.INVALID};missingMix=false;}
        if(op==5 && reply[2]==Protocol.BUSY){busyPut++;panel("!h0");}
        if(op==6 && reply[2]==Protocol.BUSY){busyFinish++;panel("!h0");}
    }
    @Override public byte[] read()throws IOException{
        byte[] r=Objects.requireNonNull(reply);reply=null;
        if(lag!=0){advance(lag);lag=0;}
        if(r[1]==14 && loseQuick){loseQuick=false;throw new IOException("lost quick ACK");}
        if(r[1]==15 && dropMixAfter>0 && --dropMixAfter==0)throw new IOException("lost mix ACK");
        return r;
    }
    private interface Run {void run()throws Exception;}
    private void failure(Run op,Class<? extends Exception> type)throws Exception{
        try{op.run();throw new AssertionError("expected "+type.getSimpleName());}
        catch(Exception e){if(!type.isInstance(e))throw e;}
    }
    private void fault(int code,Run op)throws Exception{
        try{op.run();throw new AssertionError("expected "+code);}
        catch(Protocol.Fault e){if(e.code!=code)throw e;}
    }
    private TrainerLink trainer(){return new TrainerLink(link,()->phone);}
    private void old(boolean isLive)throws Exception{
        link.auth("123456");
        check(link.live()==isLive && !link.probeExtras());
        int before=ops[13];
        failure(()->trainer().start(),TrainerLink.Unavailable.class);
        check(ops[13]==before+(isLive?1:0) && ops[14]==(isLive?1:0));
        check(link.mix()==null && ops[15]==0);
        failure(()->link.readForReplacement(n->{},()->false,true),IOException.class);
        check(ops[2]==0);
        panel("!p");Protocol.validate(link.get(n->{}));
        System.out.println("PASS "+(isLive?"older LIVE":"test.2")+" fallback without quick, mix, TRAIN or link loss");
    }
    private void keyboard()throws Exception{
        advance(65520);
        TrainerLink t=trainer();
        failure(t::start,TrainerLink.Unavailable.class);
        check(ops[13]==0);
        link.auth("123456");
        check(link.probeExtras());
        panel("!mix "+HexFormat.of().formatHex(MIX));
        same(MIX,link.mix());
        panel("!context 0 53 0 0");
        failure(t::start,TrainerLink.Unavailable.class);
        check(link.status().phase==Protocol.READY);
        panel("!context 1 53 2 67108868");
        TrainerLink.Frame f=t.start();
        check(f.snapshot && f.cue==-1 && f.baseNote==53 && f.track==2 && f.held==67108868 && f.now==65520);
        check(f.deviceNow(phone+24)==8);
        int first=f.ack;
        lights("1 0 0 0");
        int requests=Arrays.stream(ops).sum();
        failure(()->link.get(n->{}),IOException.class);
        failure(()->link.browse(new String[]{"A"},()->true,i->{}),IOException.class);
        failure(()->link.readForReplacement(n->{},()->false,true),IOException.class);
        check(requests==Arrays.stream(ops).sum());
        check(link.status().phase==Protocol.READY);
        same(link.mix(),MIX);
        System.out.println("PASS authenticated TRAIN support, unsafe context, no file/list/quick commands and live mix");
        t.cue(254,8,1,3,2);f=t.tick();
        check(f.cue==254 && f.edges.length==0);lights("1 0 0 0");
        advance(2);panel("!keys 3 67108868");advance(20);lag=1;
        f=t.tick();
        check(f.now==6 && f.edges.length==4 && f.held==3 && f.ack==((first+4)&65535));
        check(f.rtt==1 && f.edges[0].down && !f.edges[3].down && f.edges[3].key==26);
        for(int i=0;i<4;i++)check(f.edges[i].seq==((first+i)&65535) && f.edges[i].when==65522);
        lights("1 0 0 0");advance(1);lights("1 1 2 2");
        t.cue(254,0,12,0,0);
        check(t.tick().edges.length==0);lights("1 1 2 2");
        t.cue(255,0,1<<26,1<<25,1);t.tick();lights("1 67108864 33554432 1");
        t.cue(256,0,2,0,0);
        panel("!keys 0 3");panel("!keys 7 7");lag=110;
        f=t.tick();check(f.cue==0 && f.edges.length==4 && f.rtt==110 && f.phoneMs==phone-55);
        check(f.deviceNow(phone)==118);
        int next=f.ack;
        f=t.tick();
        check(f.edges.length==4 && f.edges[0].seq==next && f.held==0);
        check(f.edges[3].when==8 && f.now==118);
        check(t.tick().edges.length==0);
        System.out.println("PASS scheduled cues across ms16 wrap, bright priority, octaves, immutable cue, 4-edge batches and delayed delivery");
        panel("!keys 4 0");skipAck=7;
        f=t.tick();check(f.snapshot && f.held==4 && f.edges.length==0);lights("1 0 0 0");
        t.cue(1,0,6,8,0);t.tick();lights("1 6 8 0");
        panel("!keys 0 4");gap=true;f=t.tick();
        check(f.snapshot && f.held==0 && f.edges.length==0);lights("1 0 0 0");
        for(int i=0;i<960;i++)panel("!overflow");
        f=t.tick();check(f.snapshot && f.edges.length==0 && f.ack>65000);
        if((f.ack&1)!=0){panel("!keys 1 0");f=t.tick();}
        while(f.ack<65534){panel("!keys 2 2");f=t.tick();check(f.edges.length==2);}
        panel("!keys 6 6");f=t.tick();
        check(f.edges.length==4 && f.edges[0].seq==65534 && f.edges[2].seq==0 && f.ack==2);
        check(t.tick().edges.length==0);
        System.out.println("PASS invalid ACK, sequence gap and FIFO overflow yield clean snapshots, no scoring, edge sequence wrap");
        t.cue(3,(f.now+1001)&65535,1,3,0);
        failure(t::tick,TrainerLink.Unavailable.class);
        t.end();lights("0 0 0 0");
        panel("!context 1 255 4 0");
        f=t.start();check(f.baseNote==255 && f.track==4);
        t.cue(2,0,8,4,1);t.tick();lights("1 8 4 1");
        panel("!context 1 255 3 0");
        failure(t::tick,TrainerLink.Unavailable.class);t.end();lights("0 0 0 0");
        panel("!context 1 53 0 0");
        t.start();advance(1499);same(MIX,link.mix());advance(1);
        lights("0 0 0 0");failure(t::tick,TrainerLink.Unavailable.class);t.end();
        t.start();lag=1500;failure(t::tick,TrainerLink.Unavailable.class);t.end();
        t.start();t.cue(1,0,1,2,0);t.tick();panel("!d");lights("0 0 0 0");
        fault(1,t::tick);
        link=new Protocol(this);link.auth("123456");check(link.probeExtras());
        System.out.println("PASS drums, track change, stale tick, delayed reply, explicit END, link loss and new PIN");
    }

    private enum Mode { QUICK, MANUAL, STOP_BEFORE_INFO, EXPIRED, BUSY_INFO, BUSY_BEGIN, BUSY_PUT, BUSY_FINISH, BUSY_VERIFY,
        EMPTY, SAVE_FAILED, CANCEL_UPLOAD, CANCEL_ARMED, REC_ARMED, DIRTY_ARMED, LATE, CORRUPT, DISCONNECT, LOST_FLAG, LOST_MIX }
    private boolean swap(byte[] before,byte[] file,Mode mode)throws Exception{
        job=new LiveTransfer(link);
        List<LiveTransfer.Phase> stages=new ArrayList<>();
        int sent=ops[4];
        boolean quick=mode!=Mode.MANUAL;
        boolean done=job.replace(file,new LiveTransfer.Ui(){
            LiveTransfer.Phase current;
            boolean paused;
            @Override public void phase(LiveTransfer.Phase phase){
                current=phase;stages.add(phase);
                switch(phase){
                    case BACKUP:
                        if(mode==Mode.STOP_BEFORE_INFO)stopAfterQuick=true;
                        if(mode==Mode.EXPIRED)expireQuick=true;
                        if(mode==Mode.BUSY_INFO)panel("!g9");
                        if(mode==Mode.LOST_FLAG)loseQuick=true;
                        break;
                    case UPLOAD:
                        if(mode==Mode.BUSY_BEGIN)panel("!g9");
                        if(mode==Mode.BUSY_PUT)panel("!h1");
                        if(mode==Mode.LOST_MIX)dropMixAfter=1;
                        break;
                    case APPROVE:
                        check(!quick && panel("!quick").equals("0") && panel("!v").startsWith(Protocol.APPROVE+" "));
                        panel("!s");break;
                    case ARMED:
                        if(mode==Mode.CANCEL_ARMED){job.cancel();break;}
                        if(mode==Mode.REC_ARMED){panel("!x");break;}
                        if(mode==Mode.DIRTY_ARMED)panel("!g10");
                        if(mode==Mode.LATE)job.cancel();
                        panel("!b");break;
                    case VERIFY:
                        if(mode==Mode.BUSY_VERIFY){panel("!g9");retryVerify=true;}
                        break;
                    default:break;
                }
            }
            @Override public void backup(byte[] bytes)throws IOException{
                same(bytes,before);check(ops[4]==sent);
                if(mode==Mode.SAVE_FAILED)throw new IOException("full disk");
            }
            @Override public void show(int n){
                if(current!=UPLOAD)return;
                if(mode==Mode.CANCEL_UPLOAD)job.cancel();
                if(mode==Mode.DISCONNECT && !paused){paused=true;panel("!d");}
                if(mode==Mode.BUSY_FINISH && n>=98 && !paused){paused=true;panel("!h1");}
            }
        },quick);
        if(done)check(stages.contains(VERIFY) && stages.contains(ARMED) && stages.contains(APPROVE)!=quick);
        check(panel("!quick").equals("0"));
        return done;
    }
    private void saved(byte[] expected)throws Exception{
        check(panel("!quick").equals("0"));
        same(expected,link.get(n->{}));check(link.status().phase==Protocol.READY);
    }
    private void reconnect()throws Exception{
        panel("!d");link=new Protocol(this);link.auth("123456");check(link.probeExtras());
    }
    private void quick()throws Exception{
        byte[] stub=new byte[16];Protocol.put(stub,0,0x4a504247,4);stub[4]=17;
        fault(Protocol.EMPTY,()->swap(null,stub,Mode.EMPTY));check(panel("!quick").equals("0"));
        panel("!p45");byte[] a=link.get(n->{});
        panel("!p56");byte[] b=link.get(n->{});
        int info=ops[2],opts=ops[14];
        check(!swap(b,a,Mode.STOP_BEFORE_INFO));check(ops[2]==info && ops[14]==opts+2);saved(b);
        check(!swap(b,a,Mode.EXPIRED));saved(b);
        int starts=ops[4];
        failure(()->swap(b,a,Mode.SAVE_FAILED),IOException.class);check(ops[4]==starts);saved(b);
        for(Mode mode:List.of(Mode.BUSY_INFO,Mode.BUSY_BEGIN)){
            int before=ops[2];starts=ops[4];
            fault(Protocol.BUSY,()->swap(b,a,mode));
            check(ops[2]==before+1 && ops[4]==starts+(mode==Mode.BUSY_BEGIN?1:0));
            panel("!g0");saved(b);
        }
        for(Mode mode:List.of(Mode.CANCEL_UPLOAD,Mode.CANCEL_ARMED,Mode.REC_ARMED)){
            check(!swap(b,a,mode));saved(b);
        }
        fault(Protocol.DIRTY,()->swap(b,a,Mode.DIRTY_ARMED));panel("!g0");saved(b);
        fault(Protocol.BAD_FILE,()->swap(b,stub,Mode.CORRUPT));saved(b);
        System.out.println("PASS quick empty bank, pre-INFO opt-out, required local backup, no INFO/BEGIN retry, cancel, REC, DIRTY and malformed file");
        int mix=ops[15];
        link.betweenPackets(()->same(MIX,link.mix()));
        check(swap(b,a,Mode.BUSY_PUT));saved(a);
        check(swap(a,b,Mode.BUSY_FINISH));saved(b);
        check(busyPut==1 && busyFinish==1 && ops[15]>mix+500);
        check(swap(b,a,Mode.QUICK));saved(a);
        check(swap(a,b,Mode.MANUAL));saved(b);
        check(swap(b,a,Mode.LATE));saved(a);
        System.out.println("PASS one-shot quick handoff, manual SAVE restored, BUSY PUT/FINISH, late cancel, byte-exact transfers with mix");
        int previous=ops[5];
        failure(()->swap(a,b,Mode.LOST_MIX),IOException.class);
        check(ops[5]==previous+1);reconnect();saved(a);
        opts=ops[14];info=ops[2];
        failure(()->swap(a,b,Mode.LOST_FLAG),IOException.class);
        check(ops[14]==opts+1 && ops[2]==info && panel("!quick").equals("1"));
        // The Android service disconnects on a missing ACK. Also exercise
        // the much stricter case where a client keeps using the same link.
        check(swap(a,b,Mode.MANUAL));check(ops[14]==opts+2);saved(b);
        info=ops[2];opts=ops[14];
        check(swap(b,a,Mode.BUSY_VERIFY) && !retryVerify);
        check(ops[2]==info+3 && ops[14]==opts+1);saved(a);
        System.out.println("PASS expired one-tap, stale one-tap cleared before manual SAVE, brief VERIFY BUSY after DONE");
        failure(()->swap(a,b,Mode.LOST_FLAG),IOException.class);reconnect();saved(a);
        fault(1,()->swap(a,b,Mode.DISCONNECT));reconnect();saved(a);
        check(swap(a,b,Mode.MANUAL));saved(b);
        System.out.println("PASS no duplicate write after lost meter or quick ACK, disconnect clears one-shot approval");
        link.betweenPackets(null);
        mix=ops[15];missingMix=true;
        check(link.mix()==null && link.mix()==null && ops[15]==mix+1);saved(b);
        System.out.println("PASS INVALID mix response disables polling without closing the project session");
    }
    public static void main(String[] args)throws Exception{
        try(TrainerWireTest old=new TrainerWireTest(PHONE)){old.old(false);}
        try(TrainerWireTest old=new TrainerWireTest(LIVE)){old.old(true);}
        try(TrainerWireTest test=new TrainerWireTest(TRAIN)){
            test.keyboard();test.quick();
            System.out.println("PASS "+Arrays.stream(test.ops).sum()+" Java client requests through the TRAIN C peer");
        }
    }
}
