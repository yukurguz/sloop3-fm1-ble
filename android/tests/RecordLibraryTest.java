// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static io.github.yukurguz.sloopprojects.RecordLibrarySink.*;

/** JVM integration of the recorder screen's worker, disk library and export. */
public final class RecordLibraryTest {
    private static final String[] LABELS={"DRUMS","ANALOG","FM6","SLICE","WHEEL"};
    private static int checks;
    private static void check(boolean ok,String detail){
        if(!ok)throw new AssertionError(detail);
        checks++;
    }
    private interface IO { void run()throws IOException; }
    private static void fails(IO task,String name)throws IOException{
        try{task.run();}catch(IOException e){checks++;return;}
        throw new AssertionError(name);
    }
    private static RecordLibrarySink recorder(File dir,String source,List<Status> status){
        return new RecordLibrarySink(dir,source,()->1234,()->LABELS,status::add);
    }
    private static byte[] bytes(File file)throws IOException{return Files.readAllBytes(file.toPath());}
    private static RecordLibrary.Item open(File dir,String name)throws IOException{
        return RecordLibrary.open(dir,name,StemTake::tracks);
    }
    private static File stereo(File dir)throws Exception{
        List<Status> status=new ArrayList<>();
        RecordLibrarySink sink=recorder(dir,USB,status);
        fails(()->sink.pcm(new short[0],0,0),"PCM before format");
        fails(()->sink.format(44100,1,""),"USB mono fallback");
        sink.format(44100,2,"USB");
        fails(()->sink.format(48000,2,""),"format change");
        int samples=44100*2;
        short[] pcm=new short[samples+2];
        for(int i=0;i<samples;i+=2){
            pcm[i+1]=(short)(2200*Math.sin(2*Math.PI*220*i/88200));
            pcm[i+2]=(short)(3400*Math.sin(2*Math.PI*330*i/88200));
        }
        sink.pcm(pcm,1,samples);Thread.sleep(75);
        sink.pcm(new short[]{-32768,7900},0,2);
        Status active=status.get(status.size()-1);
        check(!active.done && active.peaks[0]==32768 && active.peaks[1]==7900,"L/R peak windows");
        check(active.clipped && active.frames==44101,"clipping and stereo frames");
        check(RecordLibrary.scan(dir,StemTake::tracks).items.isEmpty(),"hidden while writing");
        sink.gap(441);sink.ended("USB disconnected");sink.ended("");
        Status end=status.get(status.size()-1);
        check(end.done && end.error.contains("disconnected") && end.result!=null,"disconnect persists once");
        check(end.frames==44542 && end.missing==441 && end.peaks[0]==0,"complete frame counters");
        File f=end.result;
        RecordLibrary.Item item=open(dir,f.getName());
        check(item.channels==2 && item.rate==44100 && item.millis()==1010 && !item.stems(),"WAV metadata");
        check(WavTake.source(f).equals(USB) && WavTake.missing(f)==441 && WavTake.clipped(f),"WAV warnings");
        check(WavTake.recovered(f),"interrupted USB marked after restart");
        byte[] data=bytes(f);
        ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        b.position(44);
        for(int i=1;i<=samples;i++)if(b.getShort()!=pcm[i])throw new AssertionError("PCM order "+i);
        check(b.getShort()==-32768 && b.getShort()==7900,"ordered channels after block");
        while(b.hasRemaining())if(b.get()!=0)throw new AssertionError("gap was not silent");
        ByteArrayOutputStream copy=new ByteArrayOutputStream();
        RecordLibrary.copy(item,copy);
        check(Arrays.equals(data,copy.toByteArray()) && item.exportName().equals(f.getName()),"WAV export bytes");
        fails(()->RecordLibrary.copy(item,null),"null provider");
        fails(()->RecordLibrary.copy(item,new OutputStream(){
            @Override public void write(int n)throws IOException{throw new IOException("Disk full");}
        }),"full destination");
        check(Arrays.equals(data,bytes(f)),"failed export left master intact");
        return f;
    }
    private static void mono(File dir)throws Exception{
        List<Status> status=new ArrayList<>();
        RecordLibrarySink sink=recorder(dir,BLE,status);
        sink.format(14706,1,"Bluetooth · IMA ADPCM");
        short[] samples=new short[14706*2];
        for(int i=0;i<samples.length;i++)samples[i]=(short)(4200*Math.sin(2*Math.PI*440*i/14706));
        sink.pcm(samples,0,samples.length);sink.gap(209);sink.ended("");
        File file=status.get(status.size()-1).result;
        RecordLibrary.Item item=open(dir,file.getName());
        check(item.channels==1 && item.rate==14706 && item.frames==29621,"mono draft");
        check(!WavTake.clipped(file) && WavTake.source(file).equals(BLE) && WavTake.missing(file)==209,"mono metadata");
        check("14 мс".equals(RecordLibrary.gap(209,item.rate)),"gap duration");
    }
    private static void tracks(File dir,boolean wet)throws Exception{
        List<Status> status=new ArrayList<>();
        int pairs=wet?7:5,channels=pairs*2;
        RecordLibrarySink sink=recorder(dir,wet?STEMS_FX:STEMS,status);
        fails(()->sink.format(44118,2,""),"stereo stem fallback");
        fails(()->sink.format(44118,wet?10:14,""),"wrong FX selection");
        sink.format(44118,channels,"USB");
        short[] block=new short[44118*channels];
        for(int i=0;i<block.length;i++)block[i]=(short)(i%channels+1);
        Thread.sleep(75);
        sink.pcm(block,0,block.length);
        Status active=status.get(status.size()-1);
        check(active.channels==channels && active.peaks[0]==1 && active.peaks[9]==10,"ten peak windows");
        if(wet){
            check(active.peaks[10]==11 && active.peaks[11]==12 && active.peaks[12]==13 && active.peaks[13]==14,
                    "four FX peak windows");
            // The recording must keep effect tails after the dry tracks go silent.
            short[] tail=new short[14*100];
            for(int i=0;i<100;i++){tail[14*i+10]=(short)(200-i);tail[14*i+13]=(short)(100-i);}
            sink.pcm(tail,0,tail.length);
        }
        sink.gap(5);sink.ended(wet?"USB disconnected":"");
        File set=status.get(status.size()-1).result;
        RecordLibrary.Item item=open(dir,set.getName());
        check(item.stems() && item.channels==channels && item.frames==(wet?44223:44123) &&
                item.exportName().endsWith(".zip"),"one set");
        check(StemTake.missing(set)==5 && !StemTake.clipped(set) && StemTake.recovered(set)==wet,"stem metadata");
        for(int n=0;n<pairs;n++){
            byte[] track=bytes(item.tracks[n]);
            check(track.length==44+4*item.frames && track[44]==2*n+1 && track[46]==2*n+2,"stem "+n+" order");
            if(wet){
                ByteBuffer b=ByteBuffer.wrap(track).order(ByteOrder.LITTLE_ENDIAN);
                b.position(44+44118*4);
                check(b.getShort()==(n==5?200:0) && b.getShort()==(n==6?100:0),"tail channel "+n);
            }
        }
        ByteArrayOutputStream zip=new ByteArrayOutputStream();
        StemTake.export(set,zip);
        int wav=0;
        try(ZipInputStream in=new ZipInputStream(new ByteArrayInputStream(zip.toByteArray()))){
            ZipEntry e;
            while((e=in.getNextEntry())!=null)if(e.getName().endsWith(".wav")){
                check(Arrays.equals(in.readAllBytes(),bytes(new File(set,e.getName()))),"zip intact "+e.getName());wav++;
            }
        }
        check(wav==pairs,"zip track count");
        fails(()->RecordLibrary.open(dir,set.getName(),s->new File[]{item.tracks[0]}),"incomplete set");
    }
    private static void malformed(File dir,File stereo)throws Exception{
        for(String name:new String[]{"",".foo.wav","../t.wav","t\\x.wav","live.part","bad.zip","../x.stems"})
            fails(()->open(dir,name),"unsafe name "+name);
        File broken=new File(dir,"truncated.wav");
        Files.write(broken.toPath(),WavTake.header(44100,2,5));
        fails(()->open(dir,broken.getName()),"truncated");
        Files.write(new File(dir,"active.part").toPath(),new byte[1]);
        Files.write(new File(dir,".hidden.wav").toPath(),new byte[1]);
        RecordLibrary found=RecordLibrary.scan(dir,StemTake::tracks);
        check(found.unreadable==1 && found.items.size()==4,"list visible files only");
        check(found.bytes>stereo.length(),"library total");
        for(int i=1;i<found.items.size();i++)
            check(found.items.get(i-1).created>=found.items.get(i).created,"date order");
        byte[] data=bytes(stereo);
        ByteBuffer metadata=ByteBuffer.allocate(data.length+10).order(ByteOrder.LITTLE_ENDIAN);
        metadata.put(data,0,36).putInt(0x4b4e554a).putInt(1).put((byte)42).put((byte)0)
                .put(data,36,data.length-36).putInt(4,data.length+2);
        File tagged=new File(dir,"tagged.wav");
        Files.write(tagged.toPath(),metadata.array());
        check(open(dir,tagged.getName()).frames==44542,"odd RIFF metadata with padding");
        Files.delete(tagged.toPath());Files.delete(broken.toPath());
    }
    private static void exact(File dir,int fault)throws Exception{
        List<Status> logs=new ArrayList<>();
        RecordLibrarySink sink=recorder(dir,STEMS_LL,logs);
        fails(()->sink.format(44118,10,"S3M1"),"no S3M1 fallback");
        fails(()->sink.format(44118,14,"S3M2 · IMA ADPCM"),"no S3M2 fallback");
        fails(()->sink.format(44118,14,null),"unconfirmed format");
        fails(()->recorder(dir,STEMS_FX,logs).format(44118,14,"S3M3 · PCM16"),"no implicit upgrade");
        sink.format(44118,14,"S3M3 · 7 × PCM16");
        int frames=64*690;
        short[] pcm=new short[frames*14];
        for(int i=0;i<frames;i++)for(int c=0;c<14;c++)
            pcm[14*i+c]=(short)(2800*Math.sin((c+3)*110*Math.PI*i/44118));
        if(fault==0)pcm[13]=Short.MIN_VALUE;
        sink.pcm(pcm,0,pcm.length);
        if(fault==1){
            fails(()->sink.gap(64),"S3M3 rejects transport gaps");
            fails(()->sink.pcm(pcm,0,14*64),"no more blocks after a gap");
        }
        sink.ended(fault==2?"USB disconnected":"");
        Status end=logs.get(logs.size()-1);
        File set=end.result;
        check(end.done && (fault==0)==end.error.isEmpty(),"interruption marker");
        check(StemTake.losslessMode(set) && StemTake.lossless(set)==(fault==0),"complete S3M3 only");
        check(StemTake.recovered(set)==(fault!=0) && StemTake.missing(set)==0,"no inserted silence");
        check(StemTake.clipped(set)==(fault==0),"signal peak independent of transport");
        RecordLibrary.Item item=open(dir,set.getName());
        check(item.stems() && item.tracks.length==7 && item.frames==frames,"complete PCM prefix");
        for(int n=0;n<7;n++){
            ByteBuffer b=ByteBuffer.wrap(bytes(item.tracks[n])).order(ByteOrder.LITTLE_ENDIAN);
            b.position(44);
            boolean same=true;
            for(int i=0;i<frames;i++)for(int c=0;c<2;c++)
                if(b.getShort()!=pcm[14*i+2*n+c])same=false;
            check(same && !b.hasRemaining(),"S3M3 exact samples track "+n);
        }
        ByteArrayOutputStream zip=new ByteArrayOutputStream();
        StemTake.export(set,zip);
        String manifest="";
        int wav=0;
        try(ZipInputStream in=new ZipInputStream(new ByteArrayInputStream(zip.toByteArray()))){
            ZipEntry e;
            while((e=in.getNextEntry())!=null){
                if(e.getName().equals("manifest.txt"))manifest=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                if(e.getName().endsWith(".wav")){
                    check(Arrays.equals(in.readAllBytes(),bytes(new File(set,e.getName()))),"S3M3 ZIP intact");wav++;
                }
            }
        }
        check(wav==7 && manifest.contains("S3M3") && !manifest.contains("IMA ADPCM"),"S3M3 export format");
        check(manifest.contains(fault==0?"COMPLETE: lossless":"INCOMPLETE:") &&
                (fault==0)==!manifest.contains("INCOMPLETE:"),"S3M3 export completion");
    }
    private static void recover(File dir)throws Exception{
        List<Status> done=new ArrayList<>();
        RecordLibrarySink sink=recorder(dir,USB,done);
        sink.format(48000,2,"USB");sink.ended("");
        check(done.get(1).result==null,"cancel before first frame");
        File crashed=new File(dir,"FM1_20261217_121314_111_USB_a1b2c3d4e5f6.part");
        try(OutputStream out=new FileOutputStream(crashed)){
            out.write(WavTake.header(48000,2,0));out.write(new byte[4*48000+3]);
        }
        WavTake.recover(dir);WavTake.recover(dir);
        RecordLibrary found=RecordLibrary.scan(dir,StemTake::tracks);
        check(found.items.size()==5,"single recovery");
        RecordLibrary.Item restored=found.items.stream().filter(i->i.rate==48000 && WavTake.recovered(i.file))
                .findFirst().orElseThrow();
        check(restored.frames==48000 && restored.rate==48000,"trim partial frame after interruption");
    }
    public static void main(String[] args)throws Exception{
        Path path=args.length==0?Files.createTempDirectory("record-library-"):
                Files.createTempDirectory(Path.of(args[0]),"test-");
        File dir=path.toFile();
        try{
            File wav=stereo(dir);mono(dir);tracks(dir,false);tracks(dir,true);
            malformed(dir,wav);recover(dir);
            exact(dir,0);exact(dir,1);exact(dir,2);
            check(RecordLibrary.scan(dir,StemTake::tracks).items.size()==8,"all sources visible together");
            check(RecordLibrary.time(3723150,true).equals("1:02:03.1"),"hour duration");
            check(RecordLibrary.frequency(44100).equals("44,1 кГц") &&
                    RecordLibrary.frequency(44118).equals("44118 Гц"),"rate labels");
            System.out.println("RecordLibraryTest OK · "+checks+" checks");
            System.out.println("PCM16 stereo 44100/48000, mono 14706, S3M1/S3M2/S3M3 44118, FX tails, gaps, clipping, disconnect, recovery, WAV/ZIP byte identity.");
            if(args.length>1)System.out.println("Synthetic recordings "+dir);
        }finally{
            if(args.length<=1)try(var tree=Files.walk(path)){
                for(Path p:tree.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
    }
}
