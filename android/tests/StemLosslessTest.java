// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

import static io.github.yukurguz.sloopprojects.StemProtocol.*;

/** PC CLI: StemLosslessTest <lossless build folder> [<twin folder> ...].
 * Checks real firmware packets through the worker, private WAV files and ZIP.
 * C fixtures are raw PCM16 little endian in FM-1 panel order. */
public final class StemLosslessTest {
    private static Path root;
    private static int assertions;
    private static final int FRAME=28, GROUP=64;
    private static final int[] SPLIT={1,2,5,23,1,8,64,4000,4096,7,11,4095,1856};
    private static void check(boolean ok,String why){
        if(!ok)throw new AssertionError(why);
        assertions++;
    }
    private static ByteBuffer little(byte[] b){return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);}
    private static byte[] response(int state,int frames){
        return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x334d3353).put((byte)state).put(new byte[]{0,2,4,7,1})
                .putShort((short)960).putInt(frames).putInt(44117647).array();
    }

    private static final class Replay implements Link {
        final byte[] wire;
        int pos,reads,starts,stops;
        int[] split=SPLIT;
        byte[] idle=response(IDLE,0),start=response(ACTIVE,0),active=response(ACTIVE,0),end;
        boolean timeout,unplug;
        long ms;
        RecordLibrarySink.Status result;
        Replay(byte[] packets,int frames){wire=packets;end=response(DRAINING,frames);}
        Replay side(){
            for(byte[] status:new byte[][]{idle,start,active,end})status[3]='4';
            return this;
        }
        @Override public byte[] control(int cmd){
            if(cmd==STATUS)return starts==0?idle:active;
            if(cmd==START){starts++;return start;}
            if(cmd==STOP)return ++stops==1?end:idle;
            throw new AssertionError(cmd);
        }
        @Override public void prepare(){}
        @Override public ByteBuffer read(int timeoutMs)throws IOException{
            if(pos==wire.length){
                if(unplug)throw new IOException("USB detached");
                if(timeout){ms+=timeoutMs;return null;}
                return ByteBuffer.allocate(0);
            }
            int n=Math.min(wire.length-pos,split[reads++%split.length]);
            ByteBuffer b=ByteBuffer.wrap(wire,pos,n);pos+=n;
            return b;
        }
        File run(String name,boolean success)throws Exception{
            StemProtocol protocol=new StemProtocol(()->ms,true,true);
            RecordLibrarySink sink=new RecordLibrarySink(root.resolve(name).toFile(),
                    RecordLibrarySink.STEMS_LL,protocol::bpm,protocol::instruments,r->result=r);
            String err="";
            try{protocol.capture(this,sink,()->pos>0 && pos>=wire.length-2048);}
            catch(IOException e){err=e.getMessage();}
            sink.ended(err);
            check(result.done && success==result.error.isEmpty(),name+" "+result.error);
            check(starts==0 || stops>0,"missing STOP");
            check(result.missing==0,"lossless mode synthesized silence");
            if(result.result!=null){
                File set=result.result;
                String version=idle[3]=='4'?"S3M4":"S3M3";
                check(result.channels==14 && result.details.startsWith(version+" · "),"format");
                check(StemTake.transport(set).equals(version),"library version");
                check(StemTake.losslessMode(set) && StemTake.lossless(set)==success &&
                        StemTake.recovered(set)!=success && StemTake.missing(set)==0,"library state");
                String info=Files.readString(set.toPath().resolve("manifest.txt"));
                check(info.contains("USB "+version) && !info.contains("IMA") &&
                        info.contains(success?"COMPLETE: lossless PCM16":"INCOMPLETE:") &&
                        (success || !info.toLowerCase(Locale.ROOT).contains("lossless")),"metadata");
            }
            return result.result;
        }
    }

    private static void pcm(InputStream input,byte[] reference,int frames,int track)throws Exception{
        DataInputStream in=new DataInputStream(new BufferedInputStream(input));
        byte[] header=new byte[44];
        in.readFully(header);
        ByteBuffer h=little(header);
        check(h.getInt(0)==0x46464952 && h.getInt(4)==frames*4+36 && h.getShort(20)==1 &&
                h.getShort(22)==2 && h.getInt(24)==44118 && h.getShort(34)==16 &&
                h.getInt(40)==frames*4,"PCM16 WAV header");
        byte[] data=new byte[65536];
        for(int frame=0;frame<frames;){
            int size=Math.min(frames-frame,data.length/4);
            in.readFully(data,0,size*4);
            for(int i=0;i<size;i++){
                int ref=(frame+i)*FRAME+4*track;
                for(int k=0;k<4;k++)if(reference[ref+k]!=data[i*4+k])
                    throw new AssertionError("PCM mismatch track "+(track+1)+" frame "+(frame+i));
            }
            frame+=size;
        }
        check(in.read()==-1,"untracked tail");
    }

    private static void verify(File dir,byte[] expected,int frames,String zipName)throws Exception{
        File[] files=StemTake.tracks(dir);
        check(expected.length>=frames*FRAME && files.length==7,"shape");
        check(files[5].getName().equals("06_Delay_Wet.wav") && files[6].getName().equals("07_Reverb_Wet.wav"),"return order");
        RecordLibrary.Item item=RecordLibrary.open(dir.getParentFile(),dir.getName(),StemTake::tracks);
        check(item.frames==frames && item.channels==14,"library length");
        for(int t=0;t<7;t++)try(InputStream in=new FileInputStream(files[t])){pcm(in,expected,frames,t);}
        if(zipName==null)return;
        Path archive=root.resolve(zipName+".zip");
        try(OutputStream stream=Files.newOutputStream(archive)){StemTake.export(dir,stream);}
        try(ZipFile zip=new ZipFile(archive.toFile())){
            check(zip.size()==9,"ZIP track count");
            for(int t=0;t<7;t++)try(InputStream in=zip.getInputStream(zip.getEntry(files[t].getName()))){
                pcm(in,expected,frames,t);
            }
            byte[] meta=zip.getInputStream(zip.getEntry("manifest.txt")).readAllBytes();
            check(Arrays.equals(meta,Files.readAllBytes(dir.toPath().resolve("manifest.txt"))),"manifest");
            check(!new String(zip.getInputStream(zip.getEntry("events.csv")).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8).contains(",gap,"),"no padding");
        }
        System.out.println("PASS "+zipName+" all "+frames*14+" PCM16 samples bit exact in 7 WAV and ZIP ("+frames+" frames)");
    }

    private static void fixCrc(byte[] b,int base){
        int n=(b[base+8]&255)*64;
        CRC32 crc=new CRC32();little(b).putInt(base+28,0);
        crc.update(b,base,n);little(b).putInt(base+28,(int)crc.getValue());
    }
    private static void fails(Replay bad,byte[] expected,int frames,String name)throws Exception{
        File prefix=bad.run(name,false);
        check(bad.result.frames==frames && (frames==0)==(prefix==null),"valid prefix "+name+" actual "+bad.result.frames);
        if(prefix!=null)verify(prefix,expected,frames,name.equals("lost")?"interrupted":null);
    }
    private static void everySplit(byte[] wire,byte[] expected)throws Exception{
        // First constant group, then a group of full-width PCM.
        byte[] bytes=Arrays.copyOf(wire,30*64);
        ByteBuffer pcm=little(expected);
        int[] count=new int[1];
        CaptureSource.Sink sink=new CaptureSource.Sink(){
            @Override public void format(int rate,int channels,String text){
                if(rate!=RATE || channels!=14 || !text.startsWith("S3M3 · "))throw new AssertionError("format");
            }
            @Override public void pcm(short[] samples,int offset,int n){
                for(int i=0;i<n;i++)
                    if(samples[offset+i]!=pcm.getShort(2*count[0]++))throw new AssertionError("split PCM");
            }
            @Override public void gap(long frames){throw new AssertionError("gap");}
            @Override public void ended(String message){throw new AssertionError("outside protocol");}
        };
        for(int cut=1;cut<bytes.length;cut++){
            Replay r=new Replay(bytes,128);
            r.split=new int[]{cut,BLOCK};
            count[0]=0;
            new StemProtocol(()->r.ms,true,true).capture(r,sink,()->r.reads==1);
            check(count[0]==128*14,"split length");
        }
        // Corrupt every byte in turn, including CRC, magic, padding and data.
        for(int i=0;i<bytes.length;i++){
            bytes[i]^=1;
            Replay r=new Replay(bytes,128);
            r.split=new int[]{BLOCK};count[0]=0;
            try{
                new StemProtocol(()->r.ms,true,true).capture(r,sink,()->r.reads>0);
                throw new AssertionError("undetected bit change "+i);
            }catch(IOException expectedFailure){
                check(count[0]==(i<64?0:64*14),"unverified group escaped");
            }
            bytes[i]^=1;
        }
        System.out.println("PASS 1919 split positions across STOP and 1920 single-byte corruptions");
    }

    private static void recovery(byte[] expected,boolean side)throws Exception{
        File writer=root.resolve(side?"side-writer":"writer").toFile();
        File snapshot=Files.createDirectory(root.resolve(side?"side-snapshot":"snapshot")).toFile();
        short[] samples=new short[128*14];
        little(expected).asShortBuffer().get(samples);
        try(StemTake take=new StemTake(writer,RATE,960,new String[]{"A","B","C","D","E"},true,true,side)){
            take.write(samples,0,samples.length);
            File part=Objects.requireNonNull(writer.listFiles(File::isDirectory))[0];
            Path copied=Files.createDirectory(snapshot.toPath().resolve(part.getName()));
            for(File f:Objects.requireNonNull(part.listFiles()))Files.copy(f.toPath(),copied.resolve(f.getName()));
            try(RandomAccessFile file=new RandomAccessFile(copied.resolve("06_Delay_Wet.wav").toFile(),"rw")){
                file.setLength(44+4*69+2);
            }
        }
        StemTake.recover(snapshot);
        File recovered=Objects.requireNonNull(snapshot.listFiles(File::isDirectory))[0];
        check(StemTake.losslessMode(recovered) && !StemTake.lossless(recovered) && StemTake.recovered(recovered),
                "torn writer marked complete");
        check(StemTake.transport(recovered).equals(side?"S3M4":"S3M3"),"recovered protocol");
        verify(recovered,expected,69,side?"side-recovered":"recovered");
        String manifest=Files.readString(recovered.toPath().resolve("manifest.txt"));
        check(manifest.contains("INCOMPLETE") && !manifest.contains("lossless"),"mislabelled recovered file");
        System.out.println("PASS interrupted disk write trimmed to 69 common complete frames and marked incomplete");
    }

    private static void codec(Path path)throws Exception{
        byte[] wire=Files.readAllBytes(path.resolve("fixture.bin"));
        byte[] reference=Files.readAllBytes(path.resolve("fixture.pcm"));
        int frames=reference.length/FRAME;
        int widths=0,groups=0,min=30,max=0;
        for(int p=0;p<wire.length;p+=(wire[p+8]&255)*64){
            int packets=wire[p+8]&255;
            check(packets>0 && packets<=29,"size");
            min=Math.min(min,packets);max=Math.max(max,packets);
            for(int c=0;c<14;c++)widths|=1<<(wire[p+10+c]&255);
            groups++;
        }
        check(widths==0x1ffff && min==1 && max==29 && groups*64==frames,"all widths, min/max sizes");
        for(int[] split:new int[][]{SPLIT,{1},{64},{4096}}){
            Replay r=new Replay(wire,frames);r.split=split;
            File f=r.run("codec",true);
            verify(f,reference,frames,split==SPLIT?"codec":null);
        }
        check((wire[8]&255)==1 && (wire[72]&255)==29,"expected test vector order");
        // The first block is a constant. Force high expansion and multiple
        // bounded writes from a single 4096-byte Android completion.
        byte[] burst=new byte[64*64];
        for(int group=0;group<64;group++){
            System.arraycopy(wire,0,burst,64*group,64);
            little(burst).putInt(64*group,64*group);fixCrc(burst,64*group);
        }
        Replay packed=new Replay(burst,4096);packed.split=new int[]{4096};
        verify(packed.run("burst",true),new byte[4096*FRAME],4096,null);
        System.out.println("PASS widths 0..16, 1..29 packet bounds, 64 compressed groups in a single read");
        everySplit(wire,reference);
        recovery(reference,false);
        // Width two, initial +32767, then zigzag(1). The predictor wraps
        // exactly to -32768, without saturating or changing adjacent lanes.
        byte[] wrap=new byte[128],decoded=new byte[64*28];
        System.arraycopy(wire,0,wrap,0,32);
        wrap[8]=2;wrap[10]=2;wrap[34]=2;
        little(wrap).putShort(32,Short.MAX_VALUE);fixCrc(wrap,0);
        for(int i=0;i<64;i++)little(decoded).putShort(28*i,i==0?Short.MAX_VALUE:Short.MIN_VALUE);
        verify(new Replay(wrap,64).run("wrap",true),decoded,64,null);

        for(int off:new int[]{0,4,8,9,10,23,24,27,28,31,32,1855}){
            byte[] b=wire.clone();b[64+off]^=(byte)255;
            if(off==4 || off==9 || off==24 || off==27)fixCrc(b,64);
            fails(new Replay(b,frames),reference,64,"bad-"+off);
        }
        byte[] padded=wire.clone();
        padded[63]=1;fixCrc(padded,0);
        fails(new Replay(padded,frames),reference,0,"packet-pad");
        // A width of one uses only 63 bits. The unused highest bit must
        // be zero even when the transport CRC is otherwise valid.
        byte[] stray=new byte[128];
        System.arraycopy(wire,0,stray,0,32);
        stray[8]=2;stray[10]=1;stray[41]=(byte)128;
        fixCrc(stray,0);fails(new Replay(stray,64),reference,0,"field-pad");

        byte[] skip=new byte[wire.length-29*64];
        System.arraycopy(wire,0,skip,0,64);
        System.arraycopy(wire,30*64,skip,64,skip.length-64);
        fails(new Replay(skip,frames),reference,64,"lost");
        byte[] repeat=wire.clone();System.arraycopy(wire,0,repeat,64,64);
        fails(new Replay(repeat,frames),reference,64,"duplicate");
        byte[] last=Arrays.copyOf(wire,wire.length-1);
        fails(new Replay(last,frames),reference,frames-64,"short");
        Replay timeout=new Replay(last,frames);timeout.timeout=true;
        fails(timeout,reference,frames-64,"timeout");
        check(timeout.ms>=450 && timeout.ms<550,"bounded drain");
        Replay unplug=new Replay(last,frames);unplug.unplug=true;
        fails(unplug,reference,frames-64,"detached");
        Replay missingTail=new Replay(wire,frames+64);
        fails(missingTail,reference,frames,"missing-stop");
        Replay legacy=new Replay(wire,frames);legacy.idle[3]='2';
        fails(legacy,reference,0,"unsupported");
        check(legacy.starts==0,"old firmware received START");
        Replay switched=new Replay(wire,frames);switched.start[3]='2';
        fails(switched,reference,0,"unexpected IMA");
        System.out.println("PASS CRC, padding, counters, missing/truncated/duplicate groups, disconnect, no hidden fallback or silence");
    }

    private static void controls()throws Exception{
        for(boolean modern:new boolean[]{true,false}){
            List<Integer> sent=new ArrayList<>();
            Controls link=new Controls((req,cmd,b)->{
                sent.add(req*16+cmd);
                if(!modern && req==SIDE_REQUEST)return -1;
                System.arraycopy(response(IDLE,0),0,b,0,STATUS_BYTES);
                if(modern)b[3]='4';
                return STATUS_BYTES;
            },true,true);
            int active=modern?SIDE_REQUEST:LOSSLESS_REQUEST;
            for(int cmd:new int[]{STATUS,START,STATUS,STOP})link.control(cmd);
            List<Integer> wanted=new ArrayList<>();
            if(!modern)wanted.add(SIDE_REQUEST*16);
            for(int cmd:new int[]{STATUS,START,STATUS,STOP})wanted.add(active*16+cmd);
            check(sent.equals(wanted),"one read-only S3M4 probe, one pinned request");
        }
        for(int n:new int[]{0,19,20}){
            int[] count={0};
            Controls link=new Controls((req,cmd,b)->{
                count[0]++;
                System.arraycopy(response(IDLE,0),0,b,0,STATUS_BYTES); // wrong magic for 0x56
                return n;
            },true,true);
            try{link.control(STATUS);throw new AssertionError("short/wrong-version probe");}
            catch(IOException ok){check(count[0]==1,"malformed reply must not trigger fallback");}
        }
        Controls pinned=new Controls((req,cmd,b)->{
            check(req==SIDE_REQUEST,"re-probed S3M3 after START");
            System.arraycopy(response(IDLE,0),0,b,0,STATUS_BYTES);b[3]='4';
            return cmd==STATUS?STATUS_BYTES:-1;
        },true,true);
        pinned.control(STATUS);
        for(int cmd:new int[]{START,STOP}){
            try{pinned.control(cmd);throw new AssertionError("failed command accepted");}
            catch(IOException ok){check(true,"no retry");}
        }
        System.out.println("PASS S3M4 negotiation, legacy S3M3, malformed control and no in-session fallback");
    }

    private static void side()throws Exception{
        byte[] wire=new byte[64*256],pcm=new byte[256*GROUP*FRAME];
        ByteBuffer data=little(wire),reference=little(pcm);
        for(int g=0;g<256;g++){
            int p=g*64;
            data.putInt(p,g*GROUP).putInt(p+4,0x344d3353);
            wire[p+8]=1;
            for(int pair=0;pair<7;pair++){
                int gain=pair<5?(g+pair*43)&255:0;
                if(pair<5)wire[p+(pair==0?9:23+pair)]=(byte)gain;
                short left=(short)(pair%2==0?-32767:32767),residual=(short)(30000+pair*2345);
                data.putShort(p+32+4*pair,left).putShort(p+34+4*pair,residual);
                short right=(short)(residual+Math.floorDiv(left*gain,128));
                for(int f=0;f<GROUP;f++){
                    int sample=(g*GROUP+f)*FRAME+pair*4;
                    reference.putShort(sample,left).putShort(sample+2,right);
                }
            }
            fixCrc(wire,p);
        }
        Replay side=new Replay(wire,256*GROUP).side();
        side.split=new int[]{4096,1,47,256};
        verify(side.run("side",true),pcm,256*GROUP,"side");
        recovery(pcm,true);
        for(int index:new int[]{9,24,25,26,27}){
            byte[] bad=wire.clone();bad[64+index]^=64;
            fails(new Replay(bad,256*GROUP).side(),pcm,GROUP,"side-crc-"+index);
        }
        byte[] wrong=wire.clone();wrong[64+7]='3';fixCrc(wrong,64);
        fails(new Replay(wrong,256*GROUP).side(),pcm,GROUP,"side-switched");
        fails(new Replay(wire,256*GROUP),pcm,0,"legacy-reject-side");
        Replay start=new Replay(wire,256*GROUP).side();start.start[3]='3';
        fails(start,pcm,0,"switched-version");
        System.out.println("PASS S3M4 all Q7 gains, negative odd products, wrap, effects, CRC and pinned protocol");
    }

    private static void firmware(Path folder)throws Exception{
        byte[] pcm=Files.readAllBytes(folder.resolve("lossless-expected.pcm"));
        Replay r=new Replay(Files.readAllBytes(folder.resolve("lossless-packets.bin")),0);
        r.start=Files.readAllBytes(folder.resolve("lossless-start.bin"));
        r.active=Files.readAllBytes(folder.resolve("lossless-status.bin"));
        r.end=Files.readAllBytes(folder.resolve("lossless-stop.bin"));
        int frames=(int)new Status(r.end,true,true).frames;
        check(pcm.length==frames*FRAME,"C endpoint length");
        verify(r.run("firmware",true),pcm,frames,"firmware");
    }

    /** Optional actual EP2 traces from intentionally starved simulated USB.
     * The C probe keeps running for measurement. Android stops at the first gap. */
    private static void overrun(Path input,String name,String reference)throws Exception{
        Path usb=input.resolve("usb");
        Path source=usb.resolve(name+"-packets.bin");
        if(!Files.exists(source))return;
        byte[] expected=Files.readAllBytes(input.resolve("codec").resolve(reference+".pcm"));
        byte[] wire=Files.readAllBytes(source);
        Replay r=new Replay(wire,0);
        r.start=Files.readAllBytes(usb.resolve(name+"-start.bin"));
        r.active=Files.readAllBytes(usb.resolve(name+"-status.bin"));
        r.end=Files.readAllBytes(usb.resolve(name+"-stop.bin"));
        int frames=(int)new Status(r.end,true,true).frames;
        check(expected.length==frames*FRAME,"overrun source size");
        int received=0,prefix=-1;
        ByteBuffer b=little(wire);
        while(b.hasRemaining()){
            int p=b.position(),first=b.getInt(),size=64*(wire[p+8]&255);
            if(received!=first && prefix<0)prefix=received;
            if(size<64 || size>1856)throw new AssertionError("invalid C trace");
            b.position(p+size);
            received+=64;
        }
        check(prefix>0 && prefix<received && received<frames,"expected overflow");
        fails(r,expected,prefix,name);
        check(r.pos<wire.length,"continued after discontinuity");
        System.out.println("PASS simulated EP2 "+name+" kept "+prefix+" exact frames before first gap, "+
                (frames-received)+" missing over the full C probe. Marked INCOMPLETE, no padding.");
    }

    private static void twin(Path folder)throws Exception{
        byte[] control=Files.readAllBytes(folder.resolve("status.bin"));
        byte[] pcm=Files.readAllBytes(folder.resolve("reference.pcm"));
        Replay r=new Replay(Files.readAllBytes(folder.resolve("stems.usb")),0);
        r.start=Arrays.copyOfRange(control,0,20);
        r.end=Arrays.copyOfRange(control,20,40);
        r.idle=Arrays.copyOfRange(control,40,60);
        int frames=(int)new Status(r.end,true,true).frames;
        check(pcm.length==frames*FRAME,"twin complete reference");
        String name=folder.getFileName().toString();
        if(name.matches("ll[12]"))name=folder.toAbsolutePath().getParent().getFileName()+"-"+name;
        long start=System.nanoTime();
        File take=r.run(name,true);
        long millis=(System.nanoTime()-start)/1_000_000;
        verify(take,pcm,frames,name);
        System.out.println("PASS "+name+" "+r.wire.length+" bytes -> "+pcm.length+" PCM bytes, JVM replay and fsync "+millis+
                " ms, excludes USB timing and ZIP compression.");
    }

    public static void main(String[] args)throws Exception{
        Path input=Path.of(args.length>0?args[0]:"build/live/continuous/lossless");
        root=Files.createTempDirectory(Files.createDirectories(input.resolve("android")),"run-");
        System.out.println("JVM artifacts "+root.toAbsolutePath());
        codec(input.resolve("codec"));
        controls();
        side();
        for(int i=1;i<args.length;i++)twin(Path.of(args[i]));
        firmware(input.resolve("usb"));
        overrun(input,"noisy16","noisy");
        overrun(input,"noise19","noise");
        System.out.println("PASS "+assertions+" S3M3/S3M4 assertions");
    }
}
