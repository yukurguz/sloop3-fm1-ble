// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static io.github.yukurguz.sloopprojects.StemProtocol.*;

/** JVM / simulated USB only. Optional second argument: firmware packet fixtures. */
public final class StemTest {
    private static final String[] LABELS={"ANALOG","DIGITAL","PHASE","VOICE","DRUMS"};
    private static int checks;
    private static Path root;

    private static void require(boolean ok,String why) {
        if(!ok)throw new AssertionError(why);
        checks++;
    }
    interface Task { void run() throws Exception; }
    private static void fails(Task action,String why)throws Exception{
        try{action.run();throw new AssertionError("Accepted "+why);}
        catch(IOException expected){checks++;}
    }

    private static byte[] status(int state,int frames){
        return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x314D3353).put((byte)state).put(new byte[]{0,2,4,7,1})
                .putShort((short)960).putInt(frames).putInt(44117647).array();
    }
    private static short value(int frame,int c){
        return (short)((c%2==0?1:-1)*(1000*(c+1)+frame));
    }
    private static short sample(int frame,int c){
        if(frame<6 || frame>=9 && frame<12 && c/2==2)return 0;
        if(frame==8)return (short)((c&1)==0?19000:-19000);
        if(frame==18 && c==9)return Short.MIN_VALUE;
        return value(frame,c);
    }
    private static ByteBuffer packets(int... firsts){
        ByteBuffer b=ByteBuffer.allocateDirect(firsts.length*64).order(ByteOrder.LITTLE_ENDIAN);
        for(int first:firsts){
            b.putInt(first);
            for(int f=first;f<first+3;f++)for(int c=0;c<10;c++)b.putShort(sample(f,c));
        }
        b.flip();
        return b;
    }

    private static final class Fake implements StemProtocol.Link {
        int starts,stops,prepares,reads,stopAfter=Integer.MAX_VALUE;
        long time;
        boolean disconnect;
        final ArrayDeque<ByteBuffer> blocks=new ArrayDeque<>();
        byte[] idle=status(IDLE,0),start=status(PENDING,0),active=status(ACTIVE,0),end=status(DRAINING,0);
        @Override public void prepare(){prepares++;}
        @Override public byte[] control(int command){
            switch(command){
                case STATUS:
                    if(starts>0 && active[4]==PENDING)time+=500;
                    return starts==0?idle:active;
                case START:starts++;return start;
                case STOP:return ++stops==1?end:idle;
                default:throw new AssertionError("command");
            }
        }
        @Override public ByteBuffer read(int timeout)throws IOException{
            reads++;
            if(disconnect && blocks.isEmpty())throw new IOException("USB detached");
            time+=blocks.isEmpty()?timeout:1;
            return blocks.pollFirst();
        }
    }

    private static final class Session {
        RecordLibrarySink.Status latest;
        final RecordLibrarySink sink;
        final StemProtocol protocol;
        Session(Fake usb,String id)throws IOException{
            protocol=new StemProtocol(()->usb.time);
            sink=new RecordLibrarySink(root.resolve(id).toFile(),RecordLibrarySink.STEMS,
                    protocol::bpm,protocol::instruments,s->latest=s);
        }
        void run(Fake usb)throws Exception{
            try{protocol.capture(usb,sink,()->usb.reads>=usb.stopAfter);}
            catch(Exception e){sink.ended(e.getMessage());throw e;}
            sink.ended("");
            require(latest.done && latest.error.isEmpty(),"completion");
        }
    }

    private static short[][] verify(File set,long frames)throws IOException{
        File[] files=StemTake.tracks(set);
        short[][] channels=new short[10][(int)frames];
        for(int t=0;t<5;t++){
            require(files[t].getName().equals("0"+(t+1)+" - "+LABELS[t]+".wav"),"track label "+t);
            byte[] raw=Files.readAllBytes(files[t].toPath());
            require(raw.length==44+frames*4,"equal lengths");
            ByteBuffer b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            require(b.getInt(0)==0x46464952 && b.getInt(4)==raw.length-8 && b.getInt(8)==0x45564157 &&
                    b.getShort(20)==1 && b.getShort(22)==2 && b.getInt(24)==44118 &&
                    b.getInt(28)==44118*4 && b.getShort(32)==4 && b.getShort(34)==16 &&
                    b.getInt(36)==0x61746164 && b.getInt(40)==frames*4,"RIFF PCM16");
            b.position(44);
            for(int f=0;f<frames;f++){
                channels[t*2][f]=b.getShort();
                channels[t*2+1][f]=b.getShort();
            }
        }
        return channels;
    }

    private static String zip(File dir,String filename)throws Exception{
        Path target=root.resolve(filename);
        try(OutputStream out=Files.newOutputStream(target)){StemTake.export(dir,out);}
        try(ZipFile zip=new ZipFile(target.toFile())){
            require(zip.size()==7,"ZIP file count");
            for(File f:StemTake.tracks(dir)){
                ZipEntry entry=zip.getEntry(f.getName());
                require(entry!=null && Arrays.equals(zip.getInputStream(entry).readAllBytes(),
                        Files.readAllBytes(f.toPath())),"identical ZIP PCM "+f.getName());
            }
            String manifest=new String(zip.getInputStream(zip.getEntry("manifest.txt")).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            require(manifest.contains("96.0") && manifest.contains("USB 9/10 (L/R) = 05 - DRUMS.wav")
                    && manifest.contains("44118") && manifest.contains("Warp"),"manifest");
            return new String(zip.getInputStream(zip.getEntry("events.csv")).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static void fixture(Path input)throws Exception{
        Fake usb=new Fake();
        usb.start=Files.readAllBytes(input.resolve("start.bin"));
        usb.active=Files.readAllBytes(input.resolve("status.bin"));
        usb.end=Files.readAllBytes(input.resolve("stop.bin"));
        usb.blocks.add(ByteBuffer.wrap(Files.readAllBytes(input.resolve("packets.bin"))));
        usb.stopAfter=1;
        Session session=new Session(usb,"c-firmware");
        session.run(usb);
        require(session.latest.frames==192 && session.latest.missing==0,"C status/tail");
        short[][] wave=verify(session.latest.result,192);
        for(int f=0;f<192;f++)for(int c=0;c<10;c++)require(wave[c][f]==value(f,c),"C packet order");
        require(zip(session.latest.result,"c-firmware.zip").equals("start_frame,event,frames\r\n"),"no fake events");
        System.out.println("PASS cross-language C S3M1 -> Android -> 5 WAV -> ZIP: 1920 exact channel values");
    }

    private static void gaps()throws Exception{
        Fake usb=new Fake();
        usb.blocks.add(packets(3,6,9)); // initial packet missing
        usb.blocks.add(packets(15,18)); // missing frame 12..14
        usb.blocks.add(packets(21));    // already queued in Android when STOP returns
        usb.blocks.add(packets());      // final ZLP, 24..26 did not arrive
        usb.end=status(DRAINING,27);
        usb.stopAfter=2;
        Session s=new Session(usb,"gaps");
        s.run(usb);
        File set=s.latest.result;
        require(usb.starts==1 && usb.stops>=1 && usb.prepares==1 && usb.reads==4,"ownership and stop drain");
        require(s.latest.rate==44118 && s.latest.channels==10 && s.latest.details.contains("96,0"),"UI format");
        require(s.latest.frames==27 && s.latest.clipped && s.latest.missing==9,"sink totals");
        require(StemTake.missing(set)==9 && StemTake.clipped(set) && !StemTake.recovered(set),"library flags");
        RecordLibrary library=RecordLibrary.scan(set.getParentFile(),StemTake::tracks);
        require(library.items.size()==1 && library.items.get(0).stems() &&
                library.items.get(0).frames==27 && library.unreadable==0,"library");
        short[][] wave=verify(set,27);
        for(int f=0;f<27;f++)for(int c=0;c<10;c++){
            int want=f<3 || f>=12 && f<15 || f>=24?0:sample(f,c);
            require(wave[c][f]==want,"common silence/impulse/mute/clip "+f+" "+c);
        }
        String csv=zip(set,"gaps.zip");
        require(csv.equals("start_frame,event,frames\r\n0,gap,3\r\n12,gap,3\r\n18,peak,0\r\n24,gap,3\r\n"),"gap marks");
        OutputStream full=new OutputStream(){@Override public void write(int b)throws IOException{throw new IOException("disk full");}};
        fails(()->StemTake.export(set,full),"export disk full");
        require(StemTake.tracks(set)[0].length()==44+27*4,"failed export preserved original");
        System.out.println("PASS first/middle/tail gaps, simultaneous impulse, silence, mute, clipping, UI library, ZIP and failed export");
    }

    private static void interruption()throws Exception{
        Fake usb=new Fake();
        usb.blocks.add(packets(0,3,6));
        usb.disconnect=true;
        Session s=new Session(usb,"detach");
        fails(()->s.run(usb),"unplug");
        require(s.latest.done && !s.latest.error.isEmpty() && s.latest.frames==9,"USB detached");
        verify(s.latest.result,9);
        require(StemTake.recovered(s.latest.result),"disconnection survives reopening the library");
        Fake timeout=new Fake();
        timeout.blocks.add(packets(0,3));
        Session stalled=new Session(timeout,"stall");
        fails(()->stalled.run(timeout),"stalled link");
        require(stalled.latest.frames==6 && timeout.stops>=1 && timeout.time>=600,"dead link releases");
        Fake trailing=new Fake();
        trailing.blocks.add(packets(0,3));
        trailing.stopAfter=1;
        trailing.end=status(DRAINING,9);
        Session missed=new Session(trailing,"tail");
        missed.run(trailing);
        require(missed.latest.missing==3 && trailing.time>=450 && trailing.time<600,"bounded STOP timeout");

        Fake refused=new Fake();
        refused.idle=status(ACTIVE,15);
        Session live=new Session(refused,"busy");
        fails(()->live.run(refused),"foreign active stream");
        require(refused.starts==0 && refused.prepares==0 && refused.stops==0,"do not stop foreign stream");
        Fake stereo=new Fake();
        stereo.start=status(BUSY,0);
        Session denied=new Session(stereo,"busy");
        fails(()->denied.run(stereo),"stereo UAC active");
        require(denied.latest.result==null && stereo.stops>0,"refusal cleared without output");
        Fake delayed=new Fake();
        delayed.active=status(PENDING,0);
        Session tardy=new Session(delayed,"pending");
        fails(()->tardy.run(delayed),"START never becomes active");
        require(delayed.stops>0 && delayed.reads==0 && delayed.time==1000,"pending timeout releases device");
        Fake retry=new Fake();
        retry.idle=status(BUSY,0);retry.blocks.add(packets(0));
        retry.end=status(DRAINING,3);retry.stopAfter=1;
        Session restarted=new Session(retry,"busy");
        restarted.run(retry);
        require(restarted.latest.frames==3 && retry.starts==1,"restart following old UAC refusal");
        Fake cancelled=new Fake();
        Session cancel=new Session(cancelled,"cancelled");
        cancel.protocol.capture(cancelled,cancel.sink,()->cancelled.starts!=0);
        require(cancelled.stops>0 && cancelled.reads==0,"cancel pending START");

        for(ByteBuffer bad:new ByteBuffer[]{packets(1),packets(-3),packets(44121),packets(0,0),
                packets(0,6,3),ByteBuffer.allocate(63),ByteBuffer.allocate(BLOCK+64)}){
            Fake packet=new Fake();
            packet.blocks.add(bad);packet.stopAfter=1;
            Session broken=new Session(packet,"bad");
            fails(()->broken.run(packet),"malformed USB data");
            require(packet.stops>0 && !broken.latest.error.isEmpty(),"bad packet stops");
        }
        byte[] wrong=status(ACTIVE,0);
        wrong[0]='X';fails(()->new Status(wrong),"wrong protocol");
        wrong[0]='S';wrong[16]++;fails(()->new Status(wrong),"wrong device clock");
        fails(()->new Status(new byte[19]),"short control reply");
        Fake full=new Fake();
        full.blocks.add(packets(0));
        CaptureSource.Sink sink=new CaptureSource.Sink(){
            @Override public void pcm(short[] p,int off,int count)throws IOException{throw new IOException("disk full");}
            @Override public void gap(long frames){}
            @Override public void format(int r,int c,String s){}
            @Override public void ended(String e){}
        };
        fails(()->new StemProtocol(()->full.time).capture(full,sink,()->false),"disk full");
        require(full.stops>0,"failed write stops transmitter");
        System.out.println("PASS detach, stalled link, bounded STOP, foreign/busy ownership, cancellation, bad frames/rate/header, disk full");
    }

    private static void recovery()throws Exception{
        File dir=root.resolve("writer").toFile();
        Path copy=Files.createDirectory(root.resolve("snapshot"));
        StemTake take=new StemTake(dir,RATE,960,LABELS);
        try(take){
            short[] pcm=new short[10*6+4];
            pcm[3+9]=Short.MIN_VALUE;
            take.write(pcm,3,60);
            require(take.peak(9)==32768 && take.peak(0)==0 && take.clipped(),"offset and peak");
            take.gap(15);
            require(take.peak(9)==0,"silence peak");
            take.write(pcm,3,60);
            fails(()->take.write(pcm,0,11),"half stereo frame");
            fails(()->take.gap(1L<<30),"RIFF overflow");
            fails(()->new WavTake(dir,"USB",44100,2),"overlapping stereo writer");
            fails(()->new StemTake(dir,RATE,960,LABELS),"parallel writer");
            StemTake.recover(dir);
            require(RecordLibrary.scan(dir,StemTake::tracks).items.isEmpty(),"no open take listed");
            File part=Objects.requireNonNull(dir.listFiles(File::isDirectory))[0];
            Path other=Files.createDirectory(copy.resolve(part.getName()));
            for(File f:Objects.requireNonNull(part.listFiles()))Files.copy(f.toPath(),other.resolve(f.getName()));
            // A torn write in T4 leaves only 11 complete frames plus two bytes.
            try(RandomAccessFile torn=new RandomAccessFile(StemTake.tracks(other.toFile())[3],"rw")){
                torn.setLength(44+11*4+2);
            }
            Files.write(other.resolve(".timeline"),new byte[]{1,2,3},StandardOpenOption.APPEND);
        }
        require(!StemTake.recovered(take.file()) && take.frames()==27,"original completes");
        StemTake.recover(copy.toFile());
        StemTake.recover(copy.toFile());
        File set=Objects.requireNonNull(copy.toFile().listFiles(File::isDirectory))[0];
        require(StemTake.missing(set)==5 && StemTake.clipped(set) && StemTake.recovered(set),"partial gap recovered");
        verify(set,11);
        require(zip(set,"recovery.zip").contains("6,gap,5"),"recovery log trimmed");
        try(WavTake stereo=new WavTake(dir,"USB",44100,2)){
            stereo.write(new short[]{5,-5},0,2);
            fails(()->new StemTake(dir,RATE,960,LABELS),"stereo held lease");
        }
        try(StemTake empty=new StemTake(dir,RATE,960,LABELS)){require(empty.frames()==0,"zero frames");}
        require(RecordLibrary.scan(dir,StemTake::tracks).items.size()==2,"restart and empty capture cleanup");
        System.out.println("PASS five-file crash recovery, torn frame/journal, trimmed gap, exclusive writer, RIFF cap and restart");
    }

    private static void throughput()throws Exception{
        Fake usb=new Fake();
        int[] positions=new int[64];
        final int blocks=2300;
        for(int b=0;b<blocks;b++){
            for(int p=0;p<64;p++)positions[p]=b*192+p*3;
            usb.blocks.add(packets(positions));
        }
        usb.start=status(ACTIVE,0);
        usb.stopAfter=blocks;
        usb.end=status(DRAINING,blocks*192);
        Session session=new Session(usb,"burst");
        long before=System.nanoTime();
        session.run(usb);
        long ms=(System.nanoTime()-before)/1_000_000;
        require(session.latest.frames==blocks*192 && session.latest.missing==0,"burst length");
        require(RecordLibrary.scan(session.latest.result.getParentFile(),StemTake::tracks).bytes==
                (long)blocks*192*20+5*44,"burst exact bytes");
        System.out.println("PASS desktop JVM replay of 10 s synthetic USB ("+blocks+" x 4096 B) to 5 WAV and sync in "+ms+
                " ms. Excludes USB transport, Android scheduling and real flash.");
    }

    public static void main(String[] args)throws Exception{
        Path parent=Path.of(args.length==0?"build/live/recording/stems-android":args[0]);
        Files.createDirectories(parent);
        root=Files.createTempDirectory(parent,"test-");
        System.out.println("JVM artifacts "+root.toAbsolutePath());
        gaps();
        interruption();
        recovery();
        throughput();
        if(args.length>=2)fixture(Path.of(args[1]));
        System.out.println("PASS "+checks+" assertions");
    }
}
