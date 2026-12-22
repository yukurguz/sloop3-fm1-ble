// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

import static io.github.yukurguz.sloopprojects.StemProtocol.*;

/** JVM-only. Generate C fixtures with ble/tests/usb_ima.mk and usb_stems.mk.
 * Optional additional arguments are twin output directories with status.bin. */
public final class StemWetTest {
    private static final int[] FRAGMENTED={1,8,62,64,65,767,4096,127,4096,256,3840,768};
    private static Path root;
    private static int checks;
    private static void check(boolean ok,String why){
        if(!ok)throw new AssertionError(why);
        checks++;
    }
    interface Test {void run()throws Exception;}
    private static void reject(Test test,String why)throws Exception{
        try{test.run();throw new AssertionError("Accepted "+why);}
        catch(IOException expected){checks++;}
    }
    private static byte[] status(boolean wet,int state,int frames){
        return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(wet?0x324d3353:0x314d3353).put((byte)state).put(new byte[]{0,2,4,7,1})
                .putShort((short)960).putInt(frames).putInt(44117647).array();
    }

    /** A stream independent of read boundaries. Final data can arrive AFTER STOP. */
    private static final class Replay implements Link {
        final byte[] wire;
        final boolean wet;
        int[] split;
        byte[] idle,start,active,end;
        int offset,reads,starts,stops;
        long time;
        Replay(byte[] wire,boolean wet,int frames){
            this.wire=wire;this.wet=wet;
            split=wet?FRAGMENTED:new int[]{BLOCK};
            idle=status(wet,IDLE,0);
            start=active=status(wet,ACTIVE,0);
            end=status(wet,DRAINING,frames);
        }
        @Override public void prepare(){}
        @Override public byte[] control(int command){
            if(command==STATUS)return starts==0?idle:active;
            if(command==START){starts++;return start;}
            if(command==STOP)return ++stops==1?end:idle;
            throw new AssertionError("command");
        }
        @Override public ByteBuffer read(int timeout){
            time++;
            if(offset==wire.length)return ByteBuffer.allocate(0);
            int n=Math.min(wire.length-offset,split[reads++%split.length]);
            ByteBuffer b=ByteBuffer.wrap(wire,offset,n);
            offset+=n;
            return b;
        }
        RecordLibrarySink.Status result;
        File capture(String name)throws Exception{
            StemProtocol protocol=new StemProtocol(()->time,wet);
            RecordLibrarySink sink=new RecordLibrarySink(root.resolve(name).toFile(),
                    wet?RecordLibrarySink.STEMS_FX:RecordLibrarySink.STEMS,protocol::bpm,
                    protocol::instruments,s->result=s);
            try{protocol.capture(this,sink,()->offset>=wire.length-(wet?1152:4096));}
            catch(Exception e){sink.ended(e.getMessage());throw e;}
            sink.ended("");
            check(result.done && result.result!=null && result.error.isEmpty(),"sink "+result.error);
            check(result.channels==(wet?14:10) && result.rate==RATE && starts==1 && stops>0,"mode");
            if(wet)check(result.details.contains("IMA"),"lossy notice");
            return result.result;
        }
    }

    private static short[][] read(File dir,int frames,boolean wet)throws IOException{
        File[] files=StemTake.tracks(dir);
        check(files.length==(wet?7:5),"track count");
        if(wet)check(files[5].getName().equals("06_Delay_Wet.wav") &&
                files[6].getName().equals("07_Reverb_Wet.wav"),"wet filenames");
        RecordLibrary.Item take=RecordLibrary.open(dir.getParentFile(),dir.getName(),StemTake::tracks);
        check(take.channels==files.length*2 && take.frames==frames && take.rate==RATE,"worker to library");
        short[][] channels=new short[files.length*2][frames];
        for(int t=0;t<files.length;t++){
            ByteBuffer b=ByteBuffer.wrap(Files.readAllBytes(files[t].toPath())).order(ByteOrder.LITTLE_ENDIAN);
            check(b.remaining()==frames*4+44 && b.getInt(24)==44118 && b.getInt(40)==frames*4 &&
                    b.getShort(22)==2 && b.getShort(34)==16,"stereo alignment");
            b.position(44);
            for(int f=0;f<frames;f++){
                channels[2*t][f]=b.getShort();
                channels[2*t+1][f]=b.getShort();
            }
        }
        return channels;
    }

    private static String zip(File dir,String name)throws Exception{
        Path target=root.resolve(name+".zip");
        try(OutputStream out=Files.newOutputStream(target)){StemTake.export(dir,out);}
        try(ZipFile zip=new ZipFile(target.toFile())){
            File[] files=StemTake.tracks(dir);
            check(zip.size()==files.length+2,"ZIP entry count");
            for(File f:files){
                ZipEntry entry=zip.getEntry(f.getName());
                check(entry!=null && Arrays.equals(Files.readAllBytes(f.toPath()),
                        zip.getInputStream(entry).readAllBytes()),"ZIP PCM "+f.getName());
            }
            String meta=new String(zip.getInputStream(zip.getEntry("manifest.txt")).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            if(files.length==7)check(meta.contains("S3M2") && meta.contains("Lossy IMA ADPCM") &&
                    meta.contains("USB 11/12 (L/R) = 06_Delay_Wet.wav") &&
                    meta.contains("USB 13/14 (L/R) = 07_Reverb_Wet.wav"),"manifest channels");
            check(meta.contains("BPM at start") && meta.contains("44118"),"tempo and rate");
            return new String(zip.getInputStream(zip.getEntry("events.csv")).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static void codec(Path fixture)throws Exception{
        byte[] wire=Files.readAllBytes(fixture.resolve("fixture.bin"));
        byte[] expected=Files.readAllBytes(fixture.resolve("fixture.pcm"));
        int packets=wire.length/768,frames=packets*34;
        check(packets==17 && expected.length==frames*8,"codec fixture size");
        for(int run=0;run<4;run++){
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            BitSet dropped=new BitSet();
            if(run==1)for(int n:new int[]{0,3,4,8,16})dropped.set(n);
            if(run==2)dropped.set(16);
            for(int p=0;p<packets;p++)if(!dropped.get(p))data.write(wire,768*p,768);
            if(run==2)data.write(wire,768*16,740); // truncated final packet
            Replay usb=new Replay(data.toByteArray(),true,frames);
            if(run==3)usb.split=new int[]{WET_BLOCK};
            File set=usb.capture("codec-"+run);
            short[][] wav=read(set,frames,true);
            ByteBuffer wet=ByteBuffer.wrap(expected).order(ByteOrder.LITTLE_ENDIAN);
            for(int f=0;f<frames;f++){
                boolean lost=dropped.get(f/34);
                for(int c=0;c<14;c++){
                    short s=c<10?(short)(f*31+c*3073):wet.getShort();
                    if(wav[c][f]!=(lost?0:s))throw new AssertionError("C mismatch run "+run+" frame "+f+" ch "+c);
                }
            }
            check(StemTake.missing(set)==dropped.cardinality()*34L,"common missing duration");
            if(run==0)zip(set,"codec");
            if(run==1){
                String csv=zip(set,"gaps");
                check(csv.contains("102,gap,68") && csv.contains("544,gap,34"),"timeline");
            }
        }
        System.out.println("PASS C IMA vectors and all 10 dry channels, "+frames+
                " frames x 14 channels x 4 replays. Splits, 3840-byte reads, dropped packets, independent restart, truncated tail.");
    }

    private static void errors(Path fixture)throws Exception{
        byte[] wire=Files.readAllBytes(fixture.resolve("fixture.bin"));
        Replay old=new Replay(wire,true,17*34);
        old.idle=status(false,IDLE,0);
        reject(()->old.capture("unsupported"),"M1 as M2");
        check(old.starts==0 && old.result.result==null,"old firmware never receives START");
        for(int offset:new int[]{6,9,12,15,764,765,766,767,0}){
            byte[] bad=wire.clone();
            bad[768+offset]=(byte)255;
            Replay broken=new Replay(bad,true,17*34);
            reject(()->broken.capture("broken"),"invalid index/reserved/counter "+offset);
            check(broken.stops>0 && broken.result.frames==34 &&
                    StemTake.recovered(broken.result.result),"keep complete first packet");
        }
        Replay drift=new Replay(wire,true,17*34-1);
        reject(()->drift.capture("drift"),"unaligned STOP");
        Replay inside=new Replay(Arrays.copyOf(wire,wire.length+1),true,17*34);
        reject(()->inside.capture("extra"),"trailing bytes beyond STOP");
        System.out.println("PASS M1/M2 mismatch, invalid predictor index, reserved bytes, counter, partial tail, unaligned STOP");
    }

    private static void recovery()throws Exception{
        File source=root.resolve("source").toFile();
        File restore=Files.createDirectory(root.resolve("recover")).toFile();
        try(StemTake out=new StemTake(source,RATE,1255,new String[]{"A","B","C","D","E"},true)){
            short[] fragment=new short[14*34];
            fragment[13]=Short.MIN_VALUE;
            out.write(fragment,0,fragment.length);
            check(out.peak(13)==32768 && out.peak(10)==0,"separate wet meters");
            out.gap(34);
            File part=Objects.requireNonNull(source.listFiles(File::isDirectory))[0];
            Path copied=Files.createDirectory(restore.toPath().resolve(part.getName()));
            for(File f:Objects.requireNonNull(part.listFiles()))Files.copy(f.toPath(),copied.resolve(f.getName()));
            try(RandomAccessFile f=new RandomAccessFile(copied.resolve("07_Reverb_Wet.wav").toFile(),"rw")){
                f.setLength(44+4*45+1);
            }
        }
        StemTake.recover(restore);
        File recovered=Objects.requireNonNull(restore.listFiles(File::isDirectory))[0];
        check(StemTake.recovered(recovered) && StemTake.missing(recovered)==11,"common recovered gap");
        check(read(recovered,45,true)[13][0]==-32768,"wet-only peak saved");
        // A damaged set must never silently turn into an ordinary 5-track take.
        Path delay=recovered.toPath().resolve("06_Delay_Wet.wav");
        Files.move(delay,recovered.toPath().resolve("missing.part"));
        reject(()->StemTake.tracks(recovered),"lost wet return");
        reject(()->StemTake.export(recovered,new ByteArrayOutputStream()),"incomplete wet ZIP");
        Files.move(recovered.toPath().resolve("missing.part"),delay);
        System.out.println("PASS 7-file recovery from torn wet frame, peak, common loss, incomplete-set rejection");
    }

    private static void firmware(Path dir)throws Exception{
        byte[] expected=Files.readAllBytes(dir.resolve("wet-expected.pcm"));
        Replay usb=new Replay(Files.readAllBytes(dir.resolve("wet-packets.bin")),true,0);
        usb.start=Files.readAllBytes(dir.resolve("wet-start.bin"));
        usb.active=Files.readAllBytes(dir.resolve("wet-status.bin"));
        usb.end=Files.readAllBytes(dir.resolve("wet-stop.bin"));
        int frames=(int)new Status(usb.end,true).frames;
        check(expected.length==frames*28,"firmware fixture size");
        File capture=usb.capture("firmware");
        short[][] wav=read(capture,frames,true);
        ByteBuffer pcm=ByteBuffer.wrap(expected).order(ByteOrder.LITTLE_ENDIAN);
        for(int f=0;f<frames;f++)for(int c=0;c<14;c++)check(wav[c][f]==pcm.getShort(),"C firmware channel order");
        zip(capture,"firmware");
        System.out.println("PASS C S3M2 firmware -> Android -> 7 stereo WAV -> ZIP, "+frames*14+" exact sample values");
    }

    private static void compareReturns(Path dir,short[][] wav,int frames)throws Exception{
        ByteBuffer pcm=ByteBuffer.wrap(Files.readAllBytes(dir.resolve("wet.pcm"))).order(ByteOrder.LITTLE_ENDIAN);
        String name=dir.getFileName().toString();
        StringJoiner report=new StringJoiner(" ");
        for(int c=0;c<4;c++){
            short[] decoded=wav[10+c];
            long power=0;
            long[] errors=new long[5];
            int rawStart=-1,decodedStart=-1;
            for(int i=0;i<frames;i++){
                int raw=pcm.getShort(i*8+c*2);
                if(raw!=0 && rawStart<0)rawStart=i;
                if(decoded[i]!=0 && decodedStart<0)decodedStart=i;
                power+=(long)raw*raw;
                if(i>=2 && i<frames-2)for(int k=0;k<5;k++){
                    long difference=decoded[i+k-2]-raw;
                    errors[k]+=difference*difference;
                }
            }
            check(rawStart==decodedStart,"wet onset or silence "+c);
            if(name.startsWith("iso-")){
                boolean expected=name.equals("iso-both") || name.equals(c<2?"iso-delay":"iso-reverb");
                check((power>0)==expected,"wet leakage "+c);
            }
            if(power==0){report.add("silent");continue;}
            for(int k=0;k<5;k++)check(errors[2]<=errors[k],"wet time shift "+c);
            double snr=10*Math.log10((double)power/Math.max(1L,errors[2]));
            check(snr>25,"large deviation from wet reference");
            report.add(String.format(Locale.ROOT,"%.2f",snr));
        }
        System.out.println("PASS "+name+" zero offset, wet SNR dB DL/DR/RL/RR "+report);
    }

    private static void twin(Path dir)throws Exception{
        byte[] statuses=Files.readAllBytes(dir.resolve("status.bin"));
        boolean wet=statuses[3]=='2';
        Replay usb=new Replay(Files.readAllBytes(dir.resolve("stems.usb")),wet,0);
        usb.start=Arrays.copyOfRange(statuses,0,20);
        usb.end=Arrays.copyOfRange(statuses,20,40);
        usb.idle=Arrays.copyOfRange(statuses,40,60);
        int frames=(int)new Status(usb.end,wet).frames;
        String name=dir.getFileName().toString();
        File capture=usb.capture(name);
        short[][] wav=read(capture,frames,wet);
        byte[] reference=Files.readAllBytes(dir.resolve("reference.pcm"));
        ByteBuffer pcm=ByteBuffer.wrap(reference).order(ByteOrder.LITTLE_ENDIAN);
        for(int f=0;f<frames;f++)for(int c=0;c<10;c++)if(wav[c][f]!=pcm.getShort())
            throw new AssertionError("Twin mismatch "+name+" frame "+f+" channel "+c);
        check(StemTake.missing(capture)==0,"unexpected twin gaps");
        if(wet)compareReturns(dir,wav,frames);
        zip(capture,name);
        System.out.println("PASS twin "+name+" -> "+wav.length/2+" stereo WAV, "+frames*10+
                " exact dry sample values, "+frames+" frames, zero missing");
    }

    public static void main(String[] args)throws Exception{
        Path input=Path.of(args.length>0?args[0]:"build/live/recording");
        root=Files.createTempDirectory(Files.createDirectories(input.resolve("stems-android")),"wet-");
        System.out.println("JVM artifacts "+root.toAbsolutePath());
        codec(input.resolve("wet-codec"));
        errors(input.resolve("wet-codec"));
        recovery();
        firmware(input.resolve("stems"));
        for(int n=1;n<args.length;n++)twin(Path.of(args[n]));
        System.out.println("PASS "+checks+" assertions");
    }
}
