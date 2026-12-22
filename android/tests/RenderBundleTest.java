// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Run on a desktop JVM, no Activity, permission or attached device required. */
public final class RenderBundleTest {
    private static int checks;
    private static final int N=4137;
    private static final NativeRender.Info EXAMPLE=new NativeRender.Info(
            1015,2,true,N-64,N,new int[]{1,0,2,3,4});
    private static void check(boolean condition){
        checks++;
        if(!condition)throw new AssertionError("check "+checks);
    }
    interface Step{void tryIt()throws IOException;}
    private static void rejected(Step step)throws IOException{
        try{step.tryIt();throw new AssertionError("accepted bad data");}
        catch(IOException expected){checks++;}
    }
    private static byte[] project(int size){
        byte[] b=new byte[size];b[0]='G';b[1]='B';b[2]='P';b[3]='J';b[4]=17;return b;
    }
    private static final RenderBundle.Progress QUIET=(a,b)->{};
    private static final class Meter implements RenderBundle.Progress {
        int updates;
        long prev,total;
        public void update(long at,long all){
            check(all>0 && at>=prev && at<=all && (total==0?at==0:all==total));
            prev=at;total=all;updates++;
        }
        void done(){check(prev==total && updates>1);}
    }
    private static void wave(byte[] wav,short[] input,int pair)throws IOException{
        check(wav.length==44+4*N);
        check(Arrays.equals(Arrays.copyOf(wav,44),WavTake.header(44118,2,N)));
        for(int frame=0;frame<N;frame++)for(int side=0;side<=1;side++){
            int offset=44+frame*4+side*2;
            if((short)Protocol.u16(wav,offset)!=input[frame*16+pair*2+side])
                throw new AssertionError("wrong channel "+pair+" side "+side+" frame "+frame);
        }
        checks++;
    }
    private static void empty(File dir){
        File[] files=dir.listFiles();
        check(files!=null && files.length==0);
    }
    private static void synthetic(File root)throws IOException{
        byte[] bytes=project(100);
        RenderBundle.Source src=RenderBundle.Source.read("Песня.S3P",new ByteArrayInputStream(bytes));
        check(src.name.equals("Песня") && Arrays.equals(src.project,bytes));
        check(new RenderBundle.Source(" ../A/B\r\n.s3p",bytes).name.equals("_A_B__"));
        check(new RenderBundle.Source(" .s3p",bytes).name.equals("SLOOP"));
        check(RenderBundle.Source.read(null,new ByteArrayInputStream(project(Protocol.MAX))).project.length==Protocol.MAX);
        rejected(()->RenderBundle.Source.read(null,new ByteArrayInputStream(project(Protocol.MAX+1))));
        rejected(()->RenderBundle.Source.read(null,new ByteArrayInputStream(project(9))));
        rejected(()->RenderBundle.Source.read("wrong.s3p",new ByteArrayInputStream(new byte[500])));
        rejected(()->RenderBundle.Source.read("wrong.s3p",null));
        short[] pcm=new short[16*N];
        Random r=new Random(27);
        for(int i=0;i<pcm.length;i++)pcm[i]=(short)r.nextInt();
        pcm[17]=Short.MIN_VALUE;
        Meter render=new Meter();
        File old=Files.createTempDirectory(root.toPath(),"sloop-render-").toFile();
        check(new File(old,"08_Master.wav").createNewFile() && old.setLastModified(1000));
        try(RenderBundle job=new RenderBundle(root,src,render)){
            check(!old.exists());
            rejected(()->job.write(pcm,N));
            job.begin(EXAMPLE);
            rejected(()->job.begin(EXAMPLE));
            rejected(()->job.write(pcm,-1));
            rejected(()->job.write(pcm,N+1));
            rejected(()->job.write(new short[15],1));
            rejected(()->job.export(new ByteArrayOutputStream(),true,QUIET));
            job.write(pcm,N);
            rejected(()->job.write(pcm,1));
            job.finish();render.done();
            check(job.clipped() && job.summary().contains("101,5 BPM"));
            check(job.name(false).startsWith("Песня_SONG_2_") && job.name(true).endsWith("_Master.wav"));
            rejected(()->job.finish());
            rejected(()->job.export(null,false,QUIET));
            rejected(()->job.export(new OutputStream(){
                @Override public void write(int value)throws IOException{throw new IOException("no space");}
            },true,QUIET));
            ByteArrayOutputStream mix=new ByteArrayOutputStream();
            Meter master=new Meter();
            job.export(mix,true,master);master.done();wave(mix.toByteArray(),pcm,7);
            ByteArrayOutputStream archive=new ByteArrayOutputStream();
            Meter export=new Meter();
            job.export(archive,false,export);export.done();
            try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(archive.toByteArray()))){
                check(zip.getNextEntry().getName().equals("manifest.txt"));
                String info=new String(zip.readAllBytes(),StandardCharsets.UTF_8);
                check(info.contains("Песня.s3p") && info.contains("BPM: 101.5") && info.contains("Tail frames: 64") &&
                        info.contains("Total frames per WAV: "+N) && info.contains("Mode: SONG") && info.contains(src.code));
                String[] names={"01 - DRUMS.wav","02 - ANALOG.wav","03 - DIGITAL.wav",
                        "04 - LOFI.wav","05 - PHASE.wav","06_Delay_Wet.wav","07_Reverb_Wet.wav"};
                for(int i=0;i<7;i++){
                    ZipEntry entry=zip.getNextEntry();
                    check(entry.getName().equals(names[i]) && entry.getMethod()==ZipEntry.STORED);
                    wave(zip.readAllBytes(),pcm,i);
                }
                check(zip.getNextEntry()==null);
            }
            File dir=Objects.requireNonNull(root.listFiles())[0];
            Files.write(new File(dir,"08_Master.wav").toPath(),new byte[]{1});
            rejected(()->job.export(new ByteArrayOutputStream(),true,QUIET));
            Files.write(new File(dir,"03 - DIGITAL.wav").toPath(),new byte[]{1});
            rejected(()->job.export(new ByteArrayOutputStream(),false,QUIET));
        }
        empty(root);
        try(RenderBundle job=new RenderBundle(root,src,(done,total)->{
            if(done>0)throw new InterruptedIOException("cancel");
        })){
            job.begin(EXAMPLE);
            rejected(()->job.write(pcm,N));
            rejected(job::finish);
        }
        empty(root);
        try(RenderBundle job=new RenderBundle(root,src,QUIET)){
            rejected(()->job.begin(new NativeRender.Info(1015,2,true,N,N-1,new int[5])));
            job.begin(EXAMPLE);job.write(pcm,N-1);rejected(job::finish);
            rejected(()->job.export(new ByteArrayOutputStream(),false,QUIET));
        }
        empty(root);
    }
    /** Optional JVM/JNI fixture. args are project, factory bank and test output directory. */
    private static void integrated(File root,String[] args)throws IOException{
        check(NativeRender.available());
        NativeRender.loadFactory(new FileInputStream(args[1]));
        RenderBundle.Source src=new RenderBundle.Source("Test-song",Files.readAllBytes(Paths.get(args[0])));
        try(RenderBundle job=new RenderBundle(root,src,(at,total)->{
            if(at>0)throw new InterruptedIOException("cancel");
        })){
            rejected(()->NativeRender.render(src.project,1,0,false,job));
        }
        empty(root);
        File dir=Files.createDirectory(Paths.get(args[2])).toFile();
        Meter timeline=new Meter();
        try(RenderBundle job=new RenderBundle(root,src,timeline)){
            NativeRender.render(src.project,0,(int)Math.round(5.942*24000000/544),false,job);
            job.finish();timeline.done();
            try(OutputStream zip=new FileOutputStream(new File(dir,"stems.zip"));
                OutputStream master=new FileOutputStream(new File(dir,"master.wav"))){
                job.export(zip,false,QUIET);job.export(master,true,QUIET);
            }
            System.out.println(job.summary());
        }
        empty(root);
        for(boolean song:new boolean[]{true,false}){
            int tail=song?0:NativeRender.MAX_TAIL_FRAMES;
            NativeRender.loadFactory(new FileInputStream(args[1]));
            try(RenderBundle job=new RenderBundle(root,src,QUIET)){
                NativeRender.Info params=NativeRender.render(src.project,2,tail,song,job);
                job.finish();
                check(params.song==song && params.bars==2);
                check(params.totalFrames-params.musicFrames==(tail+63)/64*64);
                check(job.name(false).contains(song?"_SONG_2_":"_LOOP_2_"));
                ByteArrayOutputStream mix=new ByteArrayOutputStream();
                job.export(mix,true,QUIET);
                check(mix.size()==44L+4L*params.totalFrames);
                System.out.println(job.summary()+" · tail "+(params.totalFrames-params.musicFrames));
            }
            empty(root);
        }
        // A different arrangement and a long FX tail must not bleed into the next project.
        try(RenderBundle job=new RenderBundle(root,src,QUIET)){
            NativeRender.loadFactory(new FileInputStream(args[1]));
            NativeRender.render(src.project,0,(int)Math.round(5.942*24000000/544),false,job);
            job.finish();
            try(ZipFile first=new ZipFile(new File(dir,"stems.zip"))){
                ByteArrayOutputStream again=new ByteArrayOutputStream();
                job.export(again,false,QUIET);
                try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(again.toByteArray()))){
                    int entries=0;
                    for(ZipEntry e;(e=zip.getNextEntry())!=null;){
                        try(InputStream reference=first.getInputStream(first.getEntry(e.getName()))){
                            check(Arrays.equals(zip.readAllBytes(),reference.readAllBytes()));
                        }
                        entries++;
                    }
                    check(entries==8);
                }
                again.reset();job.export(again,true,QUIET);
                check(Arrays.equals(again.toByteArray(),Files.readAllBytes(new File(dir,"master.wav").toPath())));
            }
            System.out.println("PASS repeated auto after manual SONG and LOOP, 8 WAV + manifest byte-identical");
        }
        empty(root);
    }
    public static void main(String[] args)throws IOException{
        File root=Files.createTempDirectory("render-test").toFile();
        try{
            synthetic(root);
            if(args.length>0)integrated(root,args);
            System.out.println("RenderBundleTest PASS · "+checks+" checks · "+
                    "16 channels, PCM16 stereo, ZIP metadata, bounds, interruption, corruption, cleanup"+
                    (args.length>0?", JNI render":""));
        }finally{root.delete();}
    }
}
