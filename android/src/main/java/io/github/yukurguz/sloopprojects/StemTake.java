// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** One timeline, five dry tracks and optionally two stereo FX returns. Only the directory rename publishes a
 * take. Recovery truncates all channels to the shortest complete frame. */
final class StemTake implements Closeable {
    private static final int DRY=5;
    private static final String[] RETURNS={"06_Delay_Wet.wav","07_Reverb_Wet.wav"};
    private static final int RATE=44118, HEADER=44, BYTES=4, CHUNK=1024;
    private static final long MAX_FRAMES=(0xffffffffL-36)/BYTES;
    private static final String PREFIX="FM1_[0-9]{8}_[0-9]{6}_[0-9]{3}_([0-9]{1,4})-([0-9])BPM_[a-f0-9]{12}(?:_wet(?:_S3M[34])?)?";
    private static final Pattern TEMP=Pattern.compile(PREFIX+"\\.stems\\.part");
    private static final Pattern DONE=Pattern.compile(PREFIX+"(?:_lost([0-9]{1,10}))?(_clip)?(_recovered)?\\.stems");
    private static final Pattern TRACK=Pattern.compile("0([1-5]) - [A-Z0-9-]{1,24}\\.wav");
    private static final String JOURNAL=".timeline", MANIFEST="manifest.txt";

    private final File part;
    private final WavTake.Lease lease;
    private final int channels;
    private final boolean exact;
    private final FileOutputStream[] outputs;
    private final byte[][] buffers;
    private final int[] peaks;
    private DataOutputStream events;
    private long frames,missing,budget;
    private boolean closed,clipped,failed;
    private File result;

    StemTake(File directory,int rate,int bpmTenths,String[] instruments) throws IOException {
        this(directory,rate,bpmTenths,instruments,false);
    }

    StemTake(File directory,int rate,int bpmTenths,String[] instruments,boolean wet) throws IOException {
        this(directory,rate,bpmTenths,instruments,wet,false);
    }

    StemTake(File directory,int rate,int bpmTenths,String[] instruments,boolean wet,boolean lossless)
            throws IOException {
        this(directory,rate,bpmTenths,instruments,wet,lossless,false);
    }

    StemTake(File directory,int rate,int bpmTenths,String[] instruments,boolean wet,boolean lossless,boolean side)
            throws IOException {
        if(lossless && !wet || side && !lossless)throw invalid();
        exact=lossless;
        if(rate!=RATE || bpmTenths<1 || bpmTenths>65535 || instruments==null || instruments.length!=DRY)
            throw invalid();
        int tracks=DRY+(wet?RETURNS.length:0);
        channels=tracks*2;
        outputs=new FileOutputStream[tracks];
        buffers=new byte[tracks][BYTES*CHUNK];
        peaks=new int[channels];
        String stamp=new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.ROOT).format(new Date());
        String id=UUID.randomUUID().toString().replace("-","").substring(0,12);
        String suffix=side?"_wet_S3M4":exact?"_wet_S3M3":wet?"_wet":"";
        part=new File(directory,"FM1_"+stamp+"_"+bpmTenths/10+"-"+bpmTenths%10+"BPM_"+id+suffix+".stems.part");
        lease=WavTake.acquire(directory);
        if(lease==null)throw new IOException("Уже идёт запись FM-1.");
        boolean ready=false;
        try{
            if(!part.mkdir())throw new IOException("Не удалось создать папку дорожек.");
            events=new DataOutputStream(new FileOutputStream(new File(part,JOURNAL)));
            byte[] header=WavTake.header(RATE,2,0);
            for(int i=0;i<tracks;i++){
                String name;
                if(i<DRY){
                    String label=instruments[i];
                    if(label==null || !label.matches("[A-Z0-9-]{1,24}"))label="TRACK";
                    name="0"+(i+1)+" - "+label+".wav";
                }else name=RETURNS[i-DRY];
                outputs[i]=new FileOutputStream(new File(part,name));
                outputs[i].write(header);
            }
            ready=true;
        }finally{
            if(!ready){
                try{closeStreams();}finally{lease.close();}
            }
        }
    }

    File file(){return result;}
    long frames(){return frames;}
    long missing(){return missing;}
    boolean clipped(){return clipped;}
    int peak(int channel){return peaks[channel];}

    private void check(long count) throws IOException {
        if(closed || failed)throw new IOException("Запись уже остановлена.");
        if(count<0 || count>MAX_FRAMES-frames)throw new IOException("Достигнут предел длины WAV.");
        long bytes=count*outputs.length*BYTES;
        if(budget<bytes){
            // Leave room for lengths, metadata and the filesystem journal.
            long free=part.getUsableSpace()-256*1024;
            if(free<bytes)throw new IOException("Недостаточно места для записи всех дорожек.");
            budget=Math.min(free,256*1024);
        }
        budget-=bytes;
    }

    // Write an event BEFORE its audio. Zero count denotes the first full-scale
    // sample. A partial last event after a crash has no corresponding PCM.
    private void event(long at,long count) throws IOException {
        events.writeInt((int)at);
        events.writeInt((int)count);
    }
    private void emit(int n) throws IOException {
        for(int t=0;t<outputs.length;t++)outputs[t].write(buffers[t],0,n*BYTES);
        frames+=n;
    }
    void write(short[] data,int offset,int count) throws IOException {
        if(data==null || offset<0 || count<0 || offset>data.length-count || count%channels!=0)
            throw new IOException("Неполный многоканальный кадр.");
        check(count/channels);
        Arrays.fill(peaks,0);
        try{
            while(count>0){
                int n=Math.min(count/channels,CHUNK);
                for(int i=0;i<n;i++){
                    for(int c=0;c<channels;c++){
                        int s=data[offset++],a=Math.abs(s);
                        peaks[c]=Math.max(peaks[c],a);
                        if(!clipped && a>=32767){event(frames+i,0);clipped=true;}
                        int p=i*BYTES+(c&1)*2;
                        byte[] pair=buffers[c/2];
                        pair[p]=(byte)s;pair[p+1]=(byte)(s>>8);
                    }
                }
                emit(n);count-=n*channels;
            }
        }catch(IOException e){failed=true;throw e;}
    }

    void gap(long count) throws IOException {
        if(exact && count>0){failed=true;throw new IOException("Запись PCM16 прервана. Обнаружен пропуск.");}
        check(count);
        if(count==0)return;
        try{
            event(frames,count);
            Arrays.fill(peaks,0);
            for(byte[] pair:buffers)Arrays.fill(pair,(byte)0);
            while(count>0){
                int n=(int)Math.min(CHUNK,count);
                emit(n);missing+=n;count-=n;
            }
        }catch(IOException e){failed=true;throw e;}
    }

    private void closeStreams() throws IOException {
        IOException error=null;
        for(FileOutputStream stream:outputs){
            if(stream!=null)try{stream.close();}catch(IOException e){error=e;}
        }
        if(events!=null)events.close();
        if(error!=null)throw error;
    }
    @Override public void close() throws IOException {finish(false);}
    void finish(boolean interrupted) throws IOException {
        if(closed)return;
        closed=true;
        try(lease){
            closeStreams();
            result=publish(part,failed || interrupted,frames);
        }
    }

    static boolean losslessMode(File dir){
        return DONE.matcher(dir.getName()).matches() && dir.getName().contains("_wet_S3M");
    }
    static String transport(File dir){
        String name=dir.getName();
        return name.contains("_wet_S3M4")?"S3M4":name.contains("_wet_S3M3")?"S3M3":
                name.contains("_wet")?"S3M2":"S3M1";
    }
    static boolean lossless(File dir){return losslessMode(dir) && !recovered(dir) && missing(dir)==0;}
    static long missing(File dir){
        Matcher m=DONE.matcher(dir.getName());
        return m.matches() && m.group(3)!=null?Long.parseLong(m.group(3)):0;
    }
    static boolean clipped(File dir){Matcher m=DONE.matcher(dir.getName());return m.matches() && m.group(4)!=null;}
    static boolean recovered(File dir){Matcher m=DONE.matcher(dir.getName());return m.matches() && m.group(5)!=null;}
    private static IOException invalid(){return new IOException("Неполный или повреждённый набор дорожек FM-1.");}
    private static boolean regular(File f){return Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS);}

    private static int trackIndex(String name){
        Matcher m=TRACK.matcher(name);
        if(m.matches())return Integer.parseInt(m.group(1))-1;
        for(int i=0;i<RETURNS.length;i++)if(RETURNS[i].equals(name))return DRY+i;
        return -1;
    }

    static File[] tracks(File dir) throws IOException {
        if(!Files.isDirectory(dir.toPath(),LinkOption.NOFOLLOW_LINKS))throw invalid();
        boolean wet=dir.getName().contains("_wet");
        File[] files=dir.listFiles(),result=new File[DRY+(wet?RETURNS.length:0)];
        if(files==null)throw invalid();
        int count=0;
        for(File f:files){
            int i=trackIndex(f.getName());
            if(i<0)continue;
            if(i>=result.length || result[i]!=null || !regular(f))throw invalid();
            result[i]=f;count++;
        }
        if(count!=result.length)throw invalid();
        return result;
    }

    static void recover(File directory) throws IOException {
        if(!directory.exists())return;
        try(WavTake.Lease lease=WavTake.acquire(directory)){
            if(lease==null)return;
            File[] dirs=directory.listFiles();
            if(dirs==null)throw new IOException("Не удалось прочитать папку записей.");
            IOException error=null;
            for(File dir:dirs){
                if(!TEMP.matcher(dir.getName()).matches() ||
                        !Files.isDirectory(dir.toPath(),LinkOption.NOFOLLOW_LINKS))continue;
                try{publish(dir,true,-1);}catch(IOException e){
                    if(error==null)error=e;else error.addSuppressed(e);
                }
            }
            if(error!=null)throw error;
        }
    }

    private static boolean discardEmpty(File dir) throws IOException {
        // A crash while opening the five files can leave fewer than five headers.
        File[] files=dir.listFiles();
        if(files==null)throw invalid();
        for(File f:files){
            if(!regular(f))throw invalid();
            if(f.getName().equals(JOURNAL))continue;
            if(trackIndex(f.getName())<0 || f.length()>HEADER)return false;
        }
        for(File f:files)Files.delete(f.toPath());
        Files.delete(dir.toPath());
        return true;
    }

    private static final class Timeline {
        long lost;
        boolean clip;
    }
    private static Timeline timeline(File dir,long frames,Writer csv) throws IOException {
        Timeline log=new Timeline();
        File journal=new File(dir,JOURNAL);
        if(!regular(journal))throw invalid();
        long entries=journal.length()/8,earliest=0;
        if(csv!=null)csv.write("start_frame,event,frames\r\n");
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(journal)))){
            while(entries-->0){
                int at=in.readInt(),n=in.readInt();
                if(at<earliest || n<0)throw invalid();
                if(at>=frames)break;
                long saved=Math.min(frames-at,n);
                if(n==0)log.clip=true;
                else log.lost+=saved;
                if(csv!=null)csv.write(at+(n==0?",peak,":",gap,")+saved+"\r\n");
                earliest=at+saved;
            }
        }
        return log;
    }

    private static File publish(File dir,boolean recovered,long expectedFrames) throws IOException {
        Matcher m=TEMP.matcher(dir.getName());
        if(!m.matches())throw invalid();
        if(discardEmpty(dir))return null;
        File[] tracks=tracks(dir);
        long count=Long.MAX_VALUE;
        for(File f:tracks)count=Math.min(count,(f.length()-HEADER)/BYTES);
        if(count<=0)throw invalid();
        Timeline log=timeline(dir,count,null);
        boolean exact=dir.getName().contains("_wet_S3M");
        if(exact){
            if(log.lost!=0 || count%64!=0 || count!=expectedFrames)recovered=true;
            for(File f:tracks)if(f.length()!=HEADER+count*BYTES)recovered=true;
        }
        try(RandomAccessFile journal=new RandomAccessFile(new File(dir,JOURNAL),"rw")){
            journal.getFD().sync();
        }
        byte[] header=WavTake.header(RATE,2,count);
        for(File f:tracks){
            try(RandomAccessFile out=new RandomAccessFile(f,"rw")){
                out.setLength(HEADER+count*BYTES);
                out.seek(0);out.write(header);out.getFD().sync();
            }
        }
        File manifest=new File(dir,MANIFEST);
        if(Files.isSymbolicLink(manifest.toPath()))throw invalid();
        try(FileOutputStream stream=new FileOutputStream(manifest)){
            boolean wet=tracks.length>DRY;
            StringBuilder info=new StringBuilder("SLOOP FM-1 / USB ").append(transport(dir)).append("\r\n")
                    .append("BPM at start = ").append(m.group(1)).append('.').append(m.group(2))
                    .append("\r\nStereo PCM16 LE, 44118 Hz (device clock 24000000/544 Hz, no resampling).")
                    .append("\r\nCommon start = frame 0. Frames per track = ").append(count)
                    .append("\r\nMissing frames filled with silence = ").append(log.lost)
                    .append("\r\nFull scale reached = ").append(log.clip)
                    .append("\r\nRecovered after interruption = ").append(recovered)
                    .append("\r\nSee events.csv for the first full-scale sample and each gap (zero-based).\r\n")
                    .append("Tracks 01-05 include level, pan and duck. Shared effects and master processing excluded.\r\n")
                    .append("Instrument names and BPM are snapshots taken at start.\r\n");
            if(exact){
                info.append(recovered?"INCOMPLETE: recording interrupted. Verified PCM prefix only.\r\n":
                        "COMPLETE: lossless PCM16 on all seven pairs.\r\n");
                info.append("06 and 07 contain only Delay and Reverb returns. CRC32 on each 64-frame block.\r\n")
                        .append(recovered?"Неполный дубль. Сохранена только проверенная часть.\r\n":
                                "Все семь стереопар записаны без потерь PCM16.\r\n");
            }else if(wet)info.append("06 and 07 contain only Delay and Reverb returns. Lossy IMA ADPCM decoded to PCM16.\r\n")
                    .append("No dry signal in the returns. Align the seven files by sample 0.\r\n")
                    .append("В дорожках 06 и 07 только эффекты Delay и Reverb. Возвраты сжаты с потерями IMA ADPCM.\r\n");
            for(int i=0;i<tracks.length;i++)info.append("USB ").append(2*i+1).append('/').append(2*i+2)
                    .append(" (L/R) = ").append(tracks[i].getName()).append("\r\n");
            info.append("In Ableton Live, import all WAVs on separate tracks at the same start time. ")
                    .append("Disable Warp and keep leading silence.\r\n")
                    .append("Для сведения разместите все WAV с одной позиции на отдельных дорожках. ")
                    .append("Выключите Warp и сохраните тишину в начале.\r\n");
            stream.write(info.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            stream.getFD().sync();
        }
        String name=dir.getName();
        name=name.substring(0,name.length()-".stems.part".length())+
                (log.lost==0?"":"_lost"+log.lost)+(log.clip?"_clip":"")+
                (recovered?"_recovered":"")+".stems";
        File result=new File(dir.getParentFile(),name);
        if(result.exists())throw new IOException("Такой набор дорожек уже есть.");
        Files.move(dir.toPath(),result.toPath(),StandardCopyOption.ATOMIC_MOVE);
        return result;
    }

    /** Stream directly to a user-selected document. The caller owns its stream. */
    static void export(File dir,OutputStream destination) throws IOException {
        if(destination==null || !DONE.matcher(dir.getName()).matches())throw invalid();
        File[] tracks=tracks(dir);
        long bytes=tracks[0].length(),frames=(bytes-HEADER)/BYTES;
        if(frames<=0 || bytes!=HEADER+frames*BYTES)throw invalid();
        byte[] expected=WavTake.header(RATE,2,frames);
        for(File f:tracks){
            byte[] head=new byte[HEADER];
            try(DataInputStream in=new DataInputStream(new FileInputStream(f))){in.readFully(head);}
            if(f.length()!=bytes || !Arrays.equals(head,expected))throw invalid();
        }
        try(ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(destination,65536){
            @Override public void close()throws IOException{flush();}
        })){
            zip.setLevel(Deflater.BEST_SPEED);
            byte[] chunk=new byte[65536];
            for(File f:tracks)entry(zip,f,chunk);
            entry(zip,new File(dir,MANIFEST),chunk);
            zip.putNextEntry(new ZipEntry("events.csv"));
            Writer csv=new BufferedWriter(new OutputStreamWriter(zip,java.nio.charset.StandardCharsets.UTF_8));
            timeline(dir,frames,csv);
            csv.flush();
            zip.closeEntry();
        }
    }

    private static void entry(ZipOutputStream zip,File file,byte[] bytes) throws IOException {
        if(!regular(file))throw invalid();
        zip.putNextEntry(new ZipEntry(file.getName()));
        long left=file.length();
        try(FileInputStream in=new FileInputStream(file)){
            int n;
            while((n=in.read(bytes))!=-1){zip.write(bytes,0,n);left-=n;}
        }
        if(left!=0)throw invalid();
        zip.closeEntry();
    }
}
