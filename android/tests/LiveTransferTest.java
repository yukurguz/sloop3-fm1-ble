// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import static io.github.yukurguz.sloopprojects.LiveTransfer.Phase.*;

/** JVM client against the actual C LIVE transport and two-bank NOR simulator.
 * Only the peer's ! commands can press SAVE, PLAY or advance a bar. */
public final class LiveTransferTest implements Protocol.Wire,AutoCloseable {
    private final Process peer;
    private final BufferedReader in;
    private final PrintStream out;
    private final Protocol link=new Protocol(this);
    private final List<Integer> cursors=new ArrayList<>();
    private final Deque<String> moves=new ArrayDeque<>();
    private final File dir;
    private final int[] sent=new int[13];
    private byte[] reply;
    private int blocked,backupCount;
    private boolean loseAck,emptyChunk,playDuringPrefetch;
    private LiveTransferTest() throws IOException {
        String exe=System.getProperty("sloop.livePeer","./build/live/protocol/peer");
        String[] cmd=File.separatorChar=='\\'?new String[]{"wsl.exe","-d","Ubuntu-22.04","--",exe}:new String[]{exe};
        peer=new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        in=peer.inputReader();out=new PrintStream(peer.getOutputStream(),true);
        Path root=Files.createDirectories(Path.of(System.getProperty("sloop.output","build/live/android/protocol")));
        dir=Files.createTempDirectory(root,"synthetic-").toFile();
    }
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private String panel(String command){
        out.println(command);
        try{return Objects.requireNonNull(in.readLine(),command);}
        catch(IOException e){throw new UncheckedIOException(e);}
    }
    @Override public void write(byte[] q){
        check(reply==null && q.length>=2 && q.length<=20);
        int op=q[1];sent[op]++;
        if(op==9){check(q.length==6);cursors.add(Protocol.u16(q,4));}
        if(op==10 && playDuringPrefetch && Protocol.u16(q,2)==5){
            panel("!m-5");panel("!l");playDuringPrefetch=false;
        }
        if(op==11)panel(moves.remove());
        reply=HexFormat.of().parseHex(panel(HexFormat.of().formatHex(q)));
        if(op==5 && reply[2]==Protocol.BUSY){blocked++;panel("!h0");}
    }
    @Override public byte[] read()throws IOException{
        byte[] r=Objects.requireNonNull(reply);reply=null;
        if(loseAck && r[1]==5){loseAck=false;throw new IOException("Lost ACK");}
        if(emptyChunk && r[1]==3){emptyChunk=false;return new byte[]{r[0],r[1],Protocol.EMPTY};}
        return r;
    }
    @Override public void close()throws Exception{out.close();check(peer.waitFor()==0);}
    private void saved(byte[] bytes)throws Exception{
        check(Arrays.equals(bytes,link.get(n->{})));
        check(link.status().phase==Protocol.READY);
    }
    private interface Run {void run()throws Exception;}
    private void fault(int code,Run command)throws Exception{
        try{command.run();throw new AssertionError("Expected fault "+code);}
        catch(Protocol.Fault e){if(e.code!=code)throw e;}
    }
    private enum Mode { OK, FULL, FAIL_LOCAL, CANCEL_BACKUP, CANCEL_UPLOAD, CANCEL_APPROVE, CANCEL_ARMED,
        LATE_CANCEL, REC, TIMEOUT, DIRTY, STOP, LOST, FLASH, ARMED_TIMEOUT, POST_EDIT, CORRUPT,
        CANCEL_BY_PANEL, EMPTY_CHUNK, UNVERIFIED }
    private boolean run(byte[] previous,byte[] next,Mode mode)throws Exception{
        LiveTransfer task=new LiveTransfer(link);
        List<LiveTransfer.Phase> phases=new ArrayList<>();
        boolean done=task.replace(next,new LiveTransfer.Ui(){
            LiveTransfer.Phase current;
            @Override public void phase(LiveTransfer.Phase phase){
                phases.add(phase);current=phase;
                switch(phase){
                    case BACKUP:
                        if(mode==Mode.EMPTY_CHUNK)emptyChunk=true;
                        break;
                    case UPLOAD:
                        if(mode==Mode.FULL)panel("!h1");
                        if(mode==Mode.STOP)panel("!g11");
                        if(mode==Mode.LOST)loseAck=true;
                        break;
                    case APPROVE:
                        if(mode==Mode.REC)panel("!x");
                        else if(mode==Mode.TIMEOUT)panel("!a30");
                        else if(mode==Mode.CANCEL_APPROVE)task.cancel();
                        else if(mode==Mode.FLASH)panel("!f");
                        else {if(mode==Mode.DIRTY)panel("!g10");panel("!s");}
                        break;
                    case ARMED:
                        if(mode==Mode.CANCEL_ARMED){task.cancel();break;}
                        if(mode==Mode.ARMED_TIMEOUT){
                            for(int i=0;i<4;i++){panel("!a15");panel("010c");}
                            break;
                        }
                        if(mode==Mode.OK)panel("!h1");
                        if(mode==Mode.LATE_CANCEL)task.cancel();
                        if(mode==Mode.POST_EDIT)panel("!g10");
                        panel("!b");break;
                    case WRITING:
                        task.cancel(); // Cannot undo a write after the physical boundary.
                        panel("!h0");break;
                    case VERIFY:
                        if(mode==Mode.UNVERIFIED)panel("!g10");
                        break;
                    default:break;
                }
            }
            @Override public void backup(byte[] bytes)throws IOException{
                check(Arrays.equals(previous,bytes));
                if(mode==Mode.FAIL_LOCAL)throw new IOException("Storage full");
                LiveFiles.keep(dir,"Автокопия",bytes);
                boolean found=false;
                for(Library.Item item:Library.scan(dir,Map.of()))
                    if(item.copy && Arrays.equals(bytes,LiveFiles.read(item.file)))found=true;
                check(found);backupCount++;
            }
            @Override public void show(int percent){
                check(percent>=0 && percent<=100);
                if((current==BACKUP && mode==Mode.CANCEL_BACKUP) ||
                   (current==UPLOAD && mode==Mode.CANCEL_UPLOAD))task.cancel();
                if(current==UPLOAD && mode==Mode.CANCEL_BY_PANEL)panel("!x");
            }
        });
        if(mode==Mode.OK)check(phases.equals(List.of(BACKUP,UPLOAD,APPROVE,ARMED,WRITING,VERIFY)));
        check(done==phases.contains(VERIFY));
        return done;
    }
    private void suite()throws Exception{
        fault(1,()->link.auth("234567"));
        link.auth("123456");
        check(link.live() && link.savedCode().isEmpty() && link.status().phase==Protocol.READY);
        fault(Protocol.EMPTY,()->link.get(n->{}));
        check(link.status().phase==Protocol.READY);
        for(int i=0;i<90;i++){panel("!a10");check(link.status().phase==Protocol.READY);}
        panel("!p45");byte[] a=link.get(n->{});
        panel("!p57");byte[] b=link.get(n->{});
        check(!Arrays.equals(a,b) && link.savedCode().equals(Protocol.code(b)));
        System.out.println("PASS LIVE auth, empty bank release, 15 virtual minutes of idle heartbeats, saved CRC");
        LiveFiles.keep(dir,"Янтарь",a);LiveFiles.keep(dir,"Дождь",b);
        var list=Library.filter(Library.scan(dir,Map.of()),0,"","",true);
        check(list.size()==2 && Arrays.equals(LiveFiles.read(list.get(1).file),a));
        moves.addAll(List.of("!m1","!l","!m0","!m1","!l","!m0","!x"));
        List<Integer> seen=new ArrayList<>();
        LiveCatalog.run(link,list,()->false,new LiveCatalog.Actions(){
            @Override public void highlight(int i,Library.Item item,String last){seen.add(i);}
            @Override public String load(Library.Item item)throws Exception{
                boolean first=item==list.get(1);
                byte[] next=LiveFiles.read(item.file);
                check(run(first?b:a,next,first?Mode.FULL:Mode.OK));
                saved(next);
                return item.name;
            }
        });
        check(moves.isEmpty() && seen.equals(List.of(1,1,0,0)));
        check(cursors.equals(List.of(0,1,0)) && backupCount==2 && sent[1]==2 && blocked==1);
        moves.addAll(List.of("!m0","!m1","!l"));
        List<Integer> quick=new ArrayList<>();
        check(link.browse(new String[]{"A","B"},()->false,quick::add)==1);
        check(quick.equals(List.of(0,1)));
        moves.addAll(List.of("!m0","!m5","!m0"));
        playDuringPrefetch=true;
        check(link.browse(new String[]{"A","B","C","D","E","F"},()->false,i->{})==0);
        check(!playDuringPrefetch && moves.isEmpty());
        System.out.println("PASS physical PLAY during replacement of the same five-name cache slot");
        check(Integer.parseInt(panel("!r"))==b.length);
        System.out.println("PASS one session: 2 panel selections, auto-backups, BUSY, SAVE, bar, WRITING, verify, resume and REC");
        for(Mode mode:List.of(Mode.CANCEL_BACKUP,Mode.CANCEL_UPLOAD,Mode.CANCEL_APPROVE,Mode.CANCEL_ARMED,
                Mode.REC,Mode.TIMEOUT,Mode.ARMED_TIMEOUT,Mode.CANCEL_BY_PANEL)){
            check(!run(b,a,mode));saved(b);
        }
        check(run(b,a,Mode.LATE_CANCEL));saved(a);
        System.out.println("PASS phone cancellation at 4 stages, REC, approval and bar timeouts, late cancel loses safely");
        int starts=sent[4];
        try{run(a,b,Mode.FAIL_LOCAL);throw new AssertionError();}
        catch(IOException e){check(e.getMessage().equals("Storage full"));}
        check(starts==sent[4] && link.status().phase==Protocol.READY);
        fault(Protocol.EMPTY,()->run(a,b,Mode.EMPTY_CHUNK));
        check(starts==sent[4] && link.status().phase==Protocol.READY);
        fault(Protocol.NEED_STOP,()->run(a,b,Mode.STOP));panel("!g0");saved(a);
        for(Mode mode:List.of(Mode.DIRTY,Mode.POST_EDIT)){
            fault(Protocol.DIRTY,()->run(a,b,mode));panel("!g0");saved(a);
        }
        fault(7,()->run(a,Arrays.copyOf(b,16),Mode.CORRUPT));saved(a);
        fault(8,()->run(a,b,Mode.FLASH));saved(a);
        System.out.println("PASS failed local backup blocks BEGIN, STOP, edits before and after SAVE, bad format and failed commit");
        try{run(a,b,Mode.UNVERIFIED);throw new AssertionError();}
        catch(LiveTransfer.Unverified expected){panel("!g0");saved(b);}
        System.out.println("PASS revoked verification does not claim success and keeps authenticated link available");
        int chunks=sent[5];
        try{run(b,a,Mode.LOST);throw new AssertionError();}
        catch(IOException e){check(e.getMessage().equals("Lost ACK"));}
        check(sent[5]==chunks+1);panel("!d");
        fault(1,link::status);
        link.auth("123456");saved(b);
        System.out.println("PASS lost ACK has no duplicate PUT, disconnect, fresh PIN, original bank preserved");
        System.out.println("PASS "+Arrays.stream(sent).sum()+" Android client requests to C LIVE peer");
    }
    public static void main(String[] args)throws Exception{
        try(LiveTransferTest test=new LiveTransferTest()){test.suite();}
    }
}
