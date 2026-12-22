// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import static io.github.yukurguz.sloopprojects.LiveTransfer.Phase.*;

/** Production Java and firmware LIVE C over a host-only serial bridge. */
public final class SetTransferTest implements Protocol.Wire,AutoCloseable {
    private static final String SET="./build/live/continuous/android/set/peer";
    private final Process peer;
    private final BufferedReader in;
    private final PrintStream out;
    private final File backups;
    private final int[] sent=new int[19];
    private Protocol p;
    private byte[] reply;
    private boolean drop,flagOff,malformed,select;
    private int setStarts,normalStarts,reads,offset,backupCount;
    private enum Mode { OK, CANCEL, REC, BAD_BYTE, SHORT, LOST_ACK, BAD_CRC, DISK, LATE, NO_FLAG,
        POWER, REJECT, BUSY_BEGIN, REORDER, LOST_CONFIRM, LOST_ARMED, LOST_COMMITTED,
        DROP_ARMED, DROP_BETWEEN, DROP_DONE, DROP_VERIFY }
    private Mode mode=Mode.OK;
    private SetTransferTest(String path,File backups)throws Exception{
        this.backups=backups;
        String[] cmd=File.separatorChar=='\\'?new String[]{"wsl.exe","-d","Ubuntu-22.04","--",path}:new String[]{path};
        peer=new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        in=peer.inputReader();out=new PrintStream(peer.getOutputStream(),true);
    }
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void equal(byte[] a,byte[] b){check(Arrays.equals(a,b));}
    private String panel(String command){
        out.println(command);
        try{return Objects.requireNonNull(in.readLine(),command);}
        catch(IOException e){throw new UncheckedIOException(e);}
    }
    @Override public void close()throws Exception{out.close();check(peer.waitFor()==0);}
    @Override public void write(byte[] q){
        check(reply==null && q.length>=2 && q.length<=20);
        int op=q[1];sent[op]++;
        if(op==4){
            if(q.length==9){check(q[8]==1);setStarts++;}
            else {check(q.length==8);normalStarts++;}
            offset=0;
        }
        if(op==18 && q.length==4)check(Protocol.u16(q,2)==offset);
        reply=HexFormat.of().parseHex(panel(HexFormat.of().formatHex(q)));
        if(op==10 && select){panel("!l");select=false;}
        if(op==6 && reply[2]==0 && (mode==Mode.LOST_CONFIRM || mode==Mode.LOST_ARMED || mode==Mode.LOST_COMMITTED)){
            check(panel("!v").startsWith(mode==Mode.LOST_CONFIRM?"4 ":"10 "));
            if(mode==Mode.LOST_COMMITTED){panel("!b");check(panel("!v").startsWith("6 "));}
            panel("!d");drop=true; // FINISH made it to the synth, but ACK never reached the client
        }
        if(op==18 && reply[2]==0){
            if(q.length==2){
                if(flagOff){reply[6]=0;flagOff=false;}
                if(malformed){reply[6]=2;malformed=false;}
            }else{
                reads++;
                if(offset==17){
                    if(mode==Mode.BAD_BYTE)reply[5]^=1;
                    if(mode==Mode.SHORT)reply=Arrays.copyOf(reply,reply.length-1);
                    if(mode==Mode.LOST_ACK)drop=true;
                    if(mode==Mode.POWER)panel("!d");
                }
                offset+=reply.length-3;
            }
        }
    }
    @Override public byte[] read()throws Exception{
        byte[] b=Objects.requireNonNull(reply);reply=null;
        if(drop){drop=false;throw new IOException("unconfirmed read");}
        return b;
    }
    private interface Action {void run()throws Exception;}
    private static void denied(Class<? extends Exception> kind,Action action)throws Exception{
        try{action.run();throw new AssertionError("expected "+kind.getName());}
        catch(Exception e){if(!kind.isInstance(e))throw e;}
    }
    private static void fault(int expected,Action action)throws Exception{
        try{action.run();throw new AssertionError("expected fault "+expected);}
        catch(Protocol.Fault e){check(e.code==expected);}
    }
    private void login()throws Exception{
        p=new Protocol(this);p.auth("123456");p.probeExtras();
    }
    private byte[] snapshot()throws Exception{return p.get(n->{});}
    private void reconnect()throws Exception{panel("!d");login();check(p.probeSet()==8704);}
    private void original(byte[] file,String ops)throws Exception{
        check(panel("!nor").equals(ops) && panel("!flashcrc").equals(Protocol.code(file)));
    }
    private void legacy()throws Exception{
        login();check(p.probeSet()==0 && !p.setActive());
        byte[] file=new byte[16];Protocol.put(file,0,0x4a504247,4);file[4]=17;
        denied(Protocol.SetRejected.class,()->replace(null,file,true,true,Mode.OK));
        check(sent[2]==0 && sent[4]==0 && normalStarts==0 && setStarts==0);
        panel("!p44");Protocol.validate(snapshot());
    }
    private boolean replace(byte[] current,byte[] file,boolean quick,boolean set,Mode test)throws Exception{
        mode=test;
        List<LiveTransfer.Phase> phases=new ArrayList<>();
        int info=sent[2],begin=sent[4],finished=sent[6],checks=reads;
        LiveTransfer job=new LiveTransfer(p);
        boolean ok=job.replace(file,new LiveTransfer.Ui(){
            LiveTransfer.Phase phase;
            boolean action;
            @Override public void phase(LiveTransfer.Phase step){
                phase=step;phases.add(step);
                if(step==UPLOAD && test==Mode.BUSY_BEGIN)panel("!g9");
                if(step==CHECK_SET){
                    check(set && sent[4]==begin+1);
                    if(test==Mode.REORDER){
                        // Extra raw requests before echo 0. The real peer must
                        // reject FINISH and any read skipping its next offset.
                        check(panel("c106").equalsIgnoreCase("c10603"));
                        check(panel("c2121100").equalsIgnoreCase("c21205"));
                    }
                }
                if(step==APPROVE){check(!quick && panel("!v").startsWith("4 "));panel("!s");}
                if(step==ARMED){
                    if(test==Mode.LATE)job.cancel();
                    if(test==Mode.DROP_ARMED)panel("!d");
                    if(test==Mode.DROP_BETWEEN)panel("!mid");
                    panel("!b");
                    if(test==Mode.DROP_DONE){check(panel("!v").startsWith("6 "));panel("!d");}
                }
                if(step==VERIFY && test==Mode.DROP_VERIFY)panel("!d");
                if(step==VERIFY && test==Mode.NO_FLAG)flagOff=true;
            }
            @Override public void backup(byte[] candidate)throws IOException{
                check(sent[4]==begin);equal(candidate,current);
                if(test==Mode.DISK)throw new IOException("disk full");
                LiveFiles.keep(backups,"Auto"+(++backupCount),candidate);
            }
            @Override public void show(int percent){
                if(phase!=CHECK_SET)return;
                if(!action && percent>=4){
                    if(test==Mode.CANCEL || test==Mode.REORDER)job.cancel();
                    if(test==Mode.REC)panel("!x");
                    action=true;
                }
                if(test==Mode.BAD_CRC && percent==100)panel("!corrupt");
            }
        },quick,set);
        if(ok){
            check(sent[2]==info+(set?1:2) && sent[4]==begin+1 && sent[6]==finished+1);
            check(phases.contains(CHECK_SET)==set && phases.contains(APPROVE)!=quick && phases.contains(VERIFY));
            check(set==p.setActive() && phases.contains(ARMED));
            if(set)check(offset==file.length && reads-checks==(file.length+16)/17);
            else check(reads==checks);
        }
        return ok;
    }
    private void interrupted(byte[] current,byte[] next,byte[] expected,Mode scenario,boolean ram)throws Exception{
        int finish=sent[6],begin=sent[4],read=sent[2],ordinary=normalStarts;
        boolean lostReply=scenario==Mode.LOST_CONFIRM || scenario==Mode.LOST_ARMED || scenario==Mode.LOST_COMMITTED;
        try{
            replace(current,next,scenario!=Mode.LOST_CONFIRM,true,scenario);
            throw new AssertionError("lost session reported a definitive outcome");
        }catch(Protocol.Fault e){
            check(!lostReply && e.code==1); // requires fresh authentication, not a known cancellation
        }catch(IOException e){
            check(lostReply && e.getClass()==IOException.class && e.getMessage().equals("unconfirmed read"));
        }
        check(sent[6]==finish+1 && sent[4]==begin+1 && sent[2]==read+1 && normalStarts==ordinary);
        panel("!b"); // stale panel events after disconnect must not commit a cancelled transfer
        login();check(p.probeSet()==8704 && p.setActive()==ram);
        equal(snapshot(),expected);
        check(p.status().phase==Protocol.READY && panel("!quick").equals("0"));
        System.out.println("PASS "+scenario+" "+(lostReply?"missing ACK":"session expired")+
                ", one FINISH, "+(ram?"RAM=":"flash=")+Protocol.code(expected));
    }
    private void dense(byte[] prior,String nor)throws Exception{
        byte[] a=HexFormat.of().parseHex(panel("!dense 1"));
        byte[] b=HexFormat.of().parseHex(panel("!dense 2"));
        check(a.length==8704 && b.length==8704 && !Arrays.equals(a,b));
        interrupted(prior,a,prior,Mode.DROP_ARMED,false);
        check(replace(prior,a,false,true,Mode.OK));
        byte[] aa=snapshot();
        check(replace(aa,b,true,true,Mode.OK));
        byte[] bb=snapshot();
        check(aa.length>8100 && bb.length>8100 && !Arrays.equals(aa,bb));
        System.out.println("PASS 8704-byte SET x2: current patterns first, all 40 patterns, locks, songs and stored sounds match ordinary load");
        interrupted(bb,a,bb,Mode.LOST_CONFIRM,true);
        interrupted(bb,a,bb,Mode.LOST_ARMED,true);
        interrupted(bb,a,bb,Mode.DROP_ARMED,true);
        interrupted(bb,a,aa,Mode.LOST_COMMITTED,true);
        interrupted(aa,b,bb,Mode.DROP_BETWEEN,true);
        interrupted(bb,a,aa,Mode.DROP_DONE,true);
        interrupted(aa,b,bb,Mode.DROP_VERIFY,true);
        original(prior,nor);
        check(replace(bb,prior,false,false,Mode.OK));
        check(!p.setActive());equal(prior,snapshot());
    }
    private void run()throws Exception{
        login();check(p.probeSet()==8704 && !p.setActive());
        panel("!p45");byte[] a=snapshot();
        panel("!p50");byte[] b=snapshot();
        String nor=panel("!nor");original(b,nor);
        int info=sent[2],start=sent[4],opts=sent[14],probes=sent[18];
        denied(Protocol.SetRejected.class,()->replace(b,Arrays.copyOf(a,8705),true,true,Mode.OK));
        check(sent[18]==probes);
        malformed=true;denied(Protocol.SetRejected.class,()->replace(b,a,true,true,Mode.OK));
        check(sent[2]==info && sent[4]==start && sent[14]==opts);
        denied(IOException.class,()->replace(b,a,true,true,Mode.DISK));
        check(sent[4]==start && p.status().phase==Protocol.READY);
        fault(Protocol.BUSY,()->replace(b,a,true,true,Mode.BUSY_BEGIN));
        panel("!g0");check(sent[4]==start+1 && normalStarts==0 && p.status().phase==Protocol.READY);
        original(b,nor);
        System.out.println("PASS oversized or unsupported SET, local backup failure and explicit BUSY on one-tap BEGIN without fallback");
        int finish=sent[6];
        for(Mode test:List.of(Mode.BAD_BYTE,Mode.SHORT,Mode.CANCEL,Mode.REC,Mode.REORDER)){
            if(test==Mode.BAD_BYTE || test==Mode.SHORT)
                denied(Protocol.SetRejected.class,()->replace(b,a,true,true,test));
            else check(!replace(b,a,true,true,test));
            check(sent[6]==finish && p.status().phase==Protocol.READY && panel("!quick").equals("0"));
            equal(b,snapshot());original(b,nor);
        }
        int before=reads;
        denied(IOException.class,()->replace(b,a,false,true,Mode.LOST_ACK));
        check(reads==before+2 && sent[6]==finish);reconnect();original(b,nor);
        fault(1,()->replace(b,a,true,true,Mode.POWER));reconnect();equal(b,snapshot());original(b,nor);
        System.out.println("PASS wrong/short/out-of-order echo, early FINISH, cancel, panel REC, lost ACK and link loss");
        fault(Protocol.BAD_CRC,()->replace(b,a,true,true,Mode.BAD_CRC));
        // The full allowed length traverses 512 echoes, then fails the file parser.
        byte[] junk=Arrays.copyOf(a,8704);Arrays.fill(junk,9,junk.length,(byte)0xff);
        before=reads;
        fault(Protocol.BAD_FILE,()->replace(b,junk,false,true,Mode.REJECT));
        check(reads==before+512 && normalStarts==0);
        original(b,nor);equal(b,snapshot());
        System.out.println("PASS device CRC and project validation after bit-exact readback, 8704-byte limit");
        select=true;check(p.browse(new String[]{"A"},()->false,i->{})==0);
        check(replace(b,a,false,true,Mode.OK));
        byte[] aa=snapshot();check(!Arrays.equals(aa,a));original(b,nor);
        denied(Protocol.SetRejected.class,()->replace(aa,b,true,true,Mode.BAD_BYTE));
        equal(aa,snapshot());check(p.probeSet()==8704 && p.setActive());original(b,nor);
        check(replace(aa,b,true,true,Mode.LATE));
        byte[] bb=snapshot();check(!Arrays.equals(bb,b));original(b,nor);
        check(replace(bb,a,true,true,Mode.OK));equal(aa,snapshot());original(b,nor);
        reconnect();check(p.setActive());equal(aa,snapshot());
        System.out.println("PASS panel SAVE and one tap, canonical RAM snapshots, late cancellation, reconnect, no NOR operations");
        denied(LiveTransfer.Unverified.class,()->replace(aa,b,true,true,Mode.NO_FLAG));
        check(!p.setActive() && p.probeSet()==8704 && p.setActive());equal(bb,snapshot());
        original(b,nor);check(normalStarts==0);
        panel("!persist");check(p.probeSet()==8704 && !p.setActive());
        check(!nor.equals(panel("!nor")) && panel("!flashcrc").equals(Protocol.code(bb)));
        check(replace(bb,a,true,true,Mode.OK));equal(aa,snapshot());
        check(replace(aa,b,false,false,Mode.OK));equal(b,snapshot());
        check(normalStarts==1 && !p.setActive() && panel("!flashcrc").equals(Protocol.code(b)));
        System.out.println("PASS missing DONE flag cannot claim success, physical save, explicit ordinary BEGIN and normal GET verification");
        dense(b,panel("!nor"));
        File[] copies=backups.listFiles((d,n)->n.endsWith(".s3p"));
        check(copies!=null && copies.length==backupCount);
        for(File f:copies)Protocol.validate(LiveFiles.read(f));
        System.out.println("PASS "+backupCount+" actual backup files, "+setStarts+" temporary BEGINs and "+reads+" staged reads");
        System.out.println("PASS "+Arrays.stream(sent).sum()+" Java requests through the C SET peer");
    }
    public static void main(String[] args)throws Exception{
        File backups=Files.createTempDirectory(Path.of("build/live/continuous/android"),"backups-").toFile();
        for(String path:List.of("./build/ble/sim_peer","./build/live/protocol/peer","./build/train/protocol/peer"))
            try(SetTransferTest old=new SetTransferTest(path,backups)){old.legacy();}
        System.out.println("PASS test.2, old LIVE and TRAIN lack SET and stay usable for normal reads");
        try(SetTransferTest test=new SetTransferTest(SET,backups)){test.run();}
    }
}
