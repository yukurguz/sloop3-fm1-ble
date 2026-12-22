// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Local JVM only. Files contain synthetic test tones and ramps. */
public final class WavTakeTest {
    private static int assertions;
    private interface IO { void run() throws IOException; }
    private static void check(boolean value,String what){
        if(!value)throw new AssertionError(what);
        assertions++;
    }
    private static void rejected(IO op,String what) throws Exception {
        try{op.run();}catch(IOException expected){assertions++;return;}
        throw new AssertionError(what);
    }
    private static File[] matching(File dir,String suffix){
        return Objects.requireNonNull(dir.listFiles(f->f.getName().startsWith("FM1_") && f.getName().endsWith(suffix)));
    }
    private static File one(File folder,String suffix){
        File[] files=matching(folder,suffix);
        check(files.length==1,"exactly one "+suffix+" in "+folder);
        return files[0];
    }
    private static short[] read(File file,int rate,int channels,int frames) throws Exception {
        check(file!=null && file.length()==44L+frames*channels*2L,"actual file length");
        ByteBuffer b=ByteBuffer.wrap(Files.readAllBytes(file.toPath())).order(ByteOrder.LITTLE_ENDIAN);
        check(b.getInt(4)==file.length()-8 && b.getInt(40)==file.length()-44,"both length fields");
        check(b.getInt(28)==rate*channels*2 && b.getShort(32)==2*channels,"byte rate and alignment");
        try(AudioInputStream audio=AudioSystem.getAudioInputStream(file)){
            AudioFormat f=audio.getFormat();
            check(audio.getFrameLength()==frames && f.getSampleRate()==rate && f.getChannels()==channels
                    && f.getSampleSizeInBits()==16 && !f.isBigEndian() &&
                    AudioFormat.Encoding.PCM_SIGNED.equals(f.getEncoding()),"standard WAV decoder");
            byte[] raw=audio.readAllBytes();
            check(raw.length==frames*channels*2,"all frames readable");
            short[] samples=new short[frames*channels];
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
            return samples;
        }
    }
    private static void stereo(File dir) throws Exception {
        WavTake t=new WavTake(dir,"USB",48000,2);
        check(t.file()==null && matching(dir,".wav").length==0,"hidden incomplete recording");
        rejected(()->new WavTake(new File(dir,"."),"BLE",8000,1),"concurrent writer");
        check(WavTake.acquire(dir)==null,"stem lock");
        WavTake.recover(dir);
        rejected(()->t.write(new short[3],0,3),"partial stereo frame");
        rejected(()->t.write(new short[4],-1,4),"negative offset");
        rejected(()->t.write(new short[4],0,Integer.MAX_VALUE),"oversized input");
        rejected(()->t.write(null,0,0),"null input");
        rejected(()->t.gap(-1),"negative gap");
        rejected(()->t.gap(Long.MAX_VALUE),"gap counter overflow");
        short[] pcm=new short[12288+10];
        Random rng=new Random(1702);
        for(int i=6;i<pcm.length-4;i++)pcm[i]=(short)(rng.nextInt(40001)-20000);
        pcm[6]=Short.MIN_VALUE;pcm[pcm.length-5]=Short.MAX_VALUE;
        t.write(pcm,6,12288);
        check(t.left()==32768 && t.right()==32767 && t.clipped(),"stereo peaks across blocks");
        t.gap(3007);
        check(t.missing()==3007 && t.frames()==9151 && t.left()==0 && t.right()==0,"gap and meters");
        t.write(new short[]{-100,200,300,-400},0,4);
        check(t.left()==300 && t.right()==400 && t.clipped(),"last independent stereo peaks and sticky clip");
        t.close();t.close();
        rejected(()->t.gap(0),"write after close");
        check(t.file().equals(one(dir,".wav")) && t.frames()==9153,"publish once");
        check(WavTake.source(t.file()).equals("USB") && WavTake.missing(t.file())==3007
                && WavTake.clipped(t.file()) && !WavTake.recovered(t.file()),"file metadata");
        short[] out=read(t.file(),48000,2,9153);
        check(Arrays.equals(out,0,12288,pcm,6,6+12288),"offset, interleave and block order");
        for(int i=12288;i<out.length-4;i++)check(out[i]==0,"zero-filled stereo gap");
        check(Arrays.equals(Arrays.copyOfRange(out,out.length-4,out.length),new short[]{-100,200,300,-400}),"last frame");
        check(matching(dir,".part").length==0 && matching(dir,".state").length==0,"no pending data");
        System.out.println("PASS USB stereo, 48 kHz, exact samples, 3007 missing frames, peaks, clipping, exclusive owner");
    }
    private static void mono(File dir) throws Exception {
        WavTake empty=new WavTake(dir,"BLE",8000,1);
        empty.write(new short[0],0,0);empty.gap(0);empty.close();
        check(empty.file()==null && matching(dir,".wav").length==0 && matching(dir,".part").length==0,"empty capture");
        byte[] head=WavTake.header(8000,1,0);
        check(head.length==44,"header length");
        WavTake t=new WavTake(dir,"BLE",8000,1);
        short[] pcm=new short[8000];
        for(int i=0;i<pcm.length;i++)pcm[i]=(short)Math.round(14000*Math.sin(2*Math.PI*i*440/8000));
        for(int i=0;i<100;i++)t.write(pcm,80*i,80);
        check(t.left()==t.right() && t.left()>13000 && !t.clipped(),"mono peak");
        t.gap(7);t.gap(6);t.close();
        check(WavTake.missing(t.file())==13 && WavTake.source(t.file()).equals("BLE") && !WavTake.clipped(t.file()),"BLE metadata");
        check(Arrays.equals(read(t.file(),8000,1,8013),Arrays.copyOf(pcm,8013)),"mono tone, no reordering");
        System.out.println("PASS BLE mono, 8 kHz, 100 x 80 frames, two gaps, empty take discarded");
    }
    private static void interrupted(File dir) throws Exception {
        WavTake empty=new WavTake(dir,"USB",44118,2);
        empty.finish(true);empty.close();
        check(empty.file()==null && matching(dir,".part").length==0,"disconnect before first frame");
        WavTake t=new WavTake(dir,"BLE",14706,1);
        t.write(new short[]{-12,32767,42},0,3);
        t.gap(2);
        t.finish(true);t.close();t.finish(false);
        WavTake.recover(dir);
        File file=one(dir,".wav");
        check(file.equals(t.file()) && WavTake.recovered(file) && WavTake.clipped(file)
                && WavTake.missing(file)==2 && WavTake.source(file).equals("BLE"),"disconnect metadata");
        check(Arrays.equals(read(file,14706,1,5),new short[]{-12,32767,42,0,0}),"disconnect PCM prefix");
        System.out.println("PASS disconnected take, preserved gap, clip and prefix, empty disconnect discarded");
    }
    private static final class Space extends File {
        private static final long serialVersionUID=1L;
        long usable;
        Space(File base,long bytes){super(base.getPath());usable=bytes;}
        @Override public long getUsableSpace(){return usable;}
    }
    private static void limits(File dir) throws Exception {
        for(int c=1;c<=2;c++){
            int channels=c;
            long max=(0xffffffffL-36)/(channels*2);
            ByteBuffer b=ByteBuffer.wrap(WavTake.header(44100,channels,max)).order(ByteOrder.LITTLE_ENDIAN);
            check(Integer.toUnsignedLong(b.getInt(4))==36+max*channels*2,"largest valid RIFF");
            rejected(()->WavTake.header(44100,channels,max+1),"RIFF overflow");
        }
        rejected(()->new WavTake(dir,"USB",0,1),"sample rate");
        rejected(()->new WavTake(dir,"BLE",8000,0),"channel count");
        rejected(()->new WavTake(new Space(dir,0),"USB",48000,2),"full directory");
        Space space=new Space(dir,131072+48);
        WavTake t=new WavTake(space,"USB",48000,2);
        t.write(new short[]{-32767,17},0,2);
        check(!t.clipped(),"negative one short of the rail");
        space.usable=0;
        rejected(()->t.write(new short[]{0,0},0,2),"low space in input");
        rejected(()->t.gap(50),"low space in gap");
        t.close();
        check(Arrays.equals(read(t.file(),48000,2,1),new short[]{-32767,17}),"low space preserves prefix");
        System.out.println("PASS RIFF32 exact mono/stereo boundaries and simulated low space at open, write and gap");
    }
    private static void writer(File dir) throws Exception {
        WavTake t=new WavTake(dir,"BLE",16000,1);
        t.write(new short[]{17,18,19,20},0,4);
        t.gap(3);
        t.write(new short[]{-32768,100,200},0,3);
        t.gap(25);
        System.out.println("pending");System.out.flush();
        int signal=System.in.read();
        Runtime.getRuntime().halt(signal==1?13:14); // Abrupt exit of this child only, no close or shutdown hooks.
    }
    private static void interruptedCopies(File dir,File original,File checkpoint) throws Exception {
        // Every possible incomplete frame position of the last gap, and a
        // one-byte failure at each position of the latest state checkpoint.
        for(int i=0;i<26+24;i++){
            File folder=new File(dir,"cut-"+i);
            Files.createDirectories(folder.toPath());
            File tmp=new File(folder,original.getName());
            byte[] state=Files.readAllBytes(checkpoint.toPath());
            int gap=i<26?i:0;
            if(i>=26)state[i-26]^=4;
            Files.write(new File(folder,checkpoint.getName()).toPath(),state);
            byte[] pcm=Files.readAllBytes(original.toPath());
            Files.write(tmp.toPath(),Arrays.copyOf(pcm,44+(10+gap)*2+1));
            WavTake.recover(folder);
            File wav=one(folder,".wav");
            check(WavTake.missing(wav)==3+gap && WavTake.clipped(wav) && WavTake.recovered(wav),
                    "truncated gap or state recovery "+i);
            read(wav,16000,1,10+gap);
        }
        System.out.println("PASS all 26 cut positions in a 25-frame gap and 24 damaged state bytes");
    }
    private static void recovery(File dir) throws Exception {
        String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
        Process child=new ProcessBuilder(java,"-cp",System.getProperty("java.class.path"),
                WavTakeTest.class.getName(),"child",dir.getAbsolutePath()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try{
            check("pending".equals(child.inputReader().readLine()),"second JVM opened");
            WavTake.recover(dir);
            rejected(()->new WavTake(dir,"USB",48000,2),"two JVMs wrote at once");
            check(matching(dir,".wav").length==0 && matching(dir,".part").length==1,"active packet untouched");
            child.getOutputStream().write(1);child.getOutputStream().flush();
            check(child.waitFor(15,TimeUnit.SECONDS) && child.exitValue()==13,"abrupt process exit");
        }finally{if(child.isAlive())child.destroyForcibly();}
        File temp=one(dir,".part");
        interruptedCopies(dir,temp,one(dir,".state"));
        try(RandomAccessFile r=new RandomAccessFile(temp,"rw")){
            r.setLength(44+2*14+1); // Only 4 frames of the latest gap made it to disk, plus half a frame.
            r.seek(4);r.writeInt(-1);r.seek(40);r.writeInt(-1);
        }
        File unrelated=new File(dir,"other.part");
        Files.write(unrelated.toPath(),new byte[]{7,8,9});
        WavTake.recover(dir);
        Files.write(new File(dir,temp.getName()+".state").toPath(),new byte[24]);
        WavTake.recover(dir);
        File wav=one(dir,".wav");
        short[] pcm=read(wav,16000,1,14);
        check(Arrays.equals(pcm,new short[]{17,18,19,20,0,0,0,-32768,100,200,0,0,0,0}),"recover exact prefix");
        check(WavTake.missing(wav)==7 && WavTake.clipped(wav) && WavTake.recovered(wav)
                && WavTake.source(wav).equals("BLE"),"recover checkpoint bounded by physical length");
        check(matching(dir,".part").length==0 && matching(dir,".state").length==0 && unrelated.length()==3,"ignore unrelated");
        System.out.println("PASS separate JVM lock, interrupted writer, half-frame truncation, interrupted gap, restored header and metadata");
    }
    public static void main(String[] args) throws Exception {
        if(args.length==2 && args[0].equals("child")){writer(new File(args[1]));return;}
        Path out=Path.of(args.length==0?"build/live/recording/wav":args[0]);
        Files.createDirectories(out);
        File base=Files.createTempDirectory(out,"pc-").toFile();
        stereo(new File(base,"stereo"));
        mono(new File(base,"mono"));
        limits(new File(base,"limits"));
        recovery(new File(base,"recovery"));
        interrupted(new File(base,"disconnected"));
        System.out.println("PASS "+assertions+" checks in "+base.getAbsolutePath());
    }
}
