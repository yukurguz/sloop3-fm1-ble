// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.Locale;
import java.util.zip.*;

/** The offline engine returns 8 stereo pairs on one timeline. Only expose
 * them to the document picker once every pair has the advertised length. */
final class RenderBundle implements NativeRender.Sink,Closeable {
    interface Progress {void update(long done,long total) throws IOException;}
    static final class Source {
        final String name,code;
        final byte[] project;
        Source(String name,byte[] bytes)throws IOException{
            Protocol.validate(bytes);
            String label=name==null?"":name.replaceFirst("(?i)\\.s3p$","")
                    .replaceAll("[^\\p{L}\\p{N} ._-]","_").trim();
            label=label.replaceFirst("^[. ]+","");
            if(label.matches("[. _-]*"))label="SLOOP";
            this.name=label.substring(0,label.offsetByCodePoints(0,Math.min(52,label.codePointCount(0,label.length()))));
            project=bytes.clone();code=Protocol.code(project);
        }
        static Source read(String name,InputStream in)throws IOException{
            if(in==null)throw new IOException("Не удалось открыть проект.");
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            byte[] buffer=new byte[4096];
            for(int n;(n=in.read(buffer))!=-1;){
                Protocol.check(n>0 && n<=Protocol.MAX-bytes.size(),"Некорректный размер .s3p.");
                bytes.write(buffer,0,n);
            }
            return new Source(name,bytes.toByteArray());
        }
    }

    // Front panel order, ENG_* in engine/engine.h.
    private static final String[] ENGINE={"ANALOG","DRUMS","DIGITAL","LOFI","PHASE","WHEEL","NOISE",
            "VOICE","TRIO","PHYS","FM6","SAMPLE","GRAIN","SLICE"};
    private static final int STEMS=7, PAIRS=8, BLOCK=1024;
    private static final long SESSION_START=System.currentTimeMillis();
    private final Source source;
    private final File staging;
    private final Progress progress;
    private final File[] files=new File[PAIRS];
    private final OutputStream[] outputs=new OutputStream[PAIRS];
    private final CRC32[] checksums=new CRC32[PAIRS];
    private final byte[][] data=new byte[PAIRS][BLOCK*4];
    private final int[] peaks=new int[PAIRS];
    private NativeRender.Info info;
    private long frames;
    private boolean ready,closed;

    RenderBundle(File cache,Source source,Progress progress)throws IOException{
        this.source=source;
        this.progress=progress;
        prune(cache);
        staging=Files.createTempDirectory(cache.toPath(),"sloop-render-").toFile();
    }
    // A process can be reclaimed while Android's document picker is open.
    // Ignore other caches, links and renders from this process.
    private static void prune(File cache){
        File[] old=cache.listFiles((dir,name)->name.matches("sloop-render-[0-9]+"));
        if(old==null)return;
        for(File dir:old){
            if(!Files.isDirectory(dir.toPath(),LinkOption.NOFOLLOW_LINKS) ||
                    dir.lastModified()>=SESSION_START)continue;
            File[] tracks=dir.listFiles();
            if(tracks==null)continue;
            for(File f:tracks)
                if(f.getName().matches("0([1-5] - [A-Z0-9-]+|6_Delay_Wet|7_Reverb_Wet|8_Master)\\.wav") &&
                        Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS))f.delete();
            dir.delete();
        }
    }
    @Override public void begin(NativeRender.Info meta)throws IOException{
        Protocol.check(!closed && info==null && meta!=null && meta.musicFrames>0 &&
                meta.totalFrames>=meta.musicFrames && meta.bars>0 && meta.bpm10>0 &&
                meta.engines!=null && meta.engines.length==5,"Не удалось прочитать параметры проекта.");
        info=meta;
        progress.update(0,info.totalFrames);
        long needed=wavSize()*PAIRS;
        Protocol.check(staging.getUsableSpace()>=needed+1024*1024,
                "Для рендера нужно "+mb(needed)+" свободного места в телефоне.");
        byte[] header=WavTake.header(NativeRender.RATE,2,info.totalFrames);
        for(int i=0;i<PAIRS;i++){
            String name;
            if(i<5){
                int id=meta.engines[i];
                String label=id>=0 && id<ENGINE.length?ENGINE[id]:"ENGINE-"+id;
                name="0"+(i+1)+" - "+label+".wav";
            }else name=i==5?"06_Delay_Wet.wav":i==6?"07_Reverb_Wet.wav":"08_Master.wav";
            files[i]=new File(staging,name);
            checksums[i]=new CRC32();
            outputs[i]=new BufferedOutputStream(new FileOutputStream(files[i]),32768);
            outputs[i].write(header);
            checksums[i].update(header);
        }
    }
    @Override public void write(short[] pcm,int count)throws IOException{
        Protocol.check(info!=null && !ready && !closed && pcm!=null && count>0 &&
                count<=pcm.length/NativeRender.CHANNELS && count<=info.totalFrames-frames,
                "Неверная длина звукового блока.");
        for(int offset=0;offset<count;offset+=BLOCK){
            int n=Math.min(count-offset,BLOCK);
            for(int pair=0;pair<PAIRS;pair++){
                byte[] bytes=data[pair];
                int peak=peaks[pair],p=offset*NativeRender.CHANNELS+pair*2;
                for(int j=0;j<4*n;j+=4,p+=NativeRender.CHANNELS){
                    int l=pcm[p],r=pcm[p+1];
                    bytes[j]=(byte)l;bytes[j+1]=(byte)(l>>8);
                    bytes[j+2]=(byte)r;bytes[j+3]=(byte)(r>>8);
                    peak=Math.max(peak,Math.max(Math.abs(l),Math.abs(r)));
                }
                peaks[pair]=peak;
                outputs[pair].write(bytes,0,n*4);
                checksums[pair].update(bytes,0,n*4);
            }
            frames+=n;
            progress.update(frames,info.totalFrames);
        }
    }
    void finish()throws IOException{
        Protocol.check(!closed && !ready && info!=null && frames==info.totalFrames,
                "Рендер прервался до завершения.");
        finishStreams();
        for(File f:files)Protocol.check(f.length()==wavSize(),"Записаны не все дорожки.");
        ready=true;
    }
    private void finishStreams()throws IOException{
        IOException failure=null;
        for(int i=0;i<PAIRS;i++){
            if(outputs[i]!=null)try{outputs[i].close();}catch(IOException e){failure=e;}
            outputs[i]=null;
        }
        if(failure!=null)throw failure;
    }
    /** Local staging lives for this screen only, never in the hardware takes library. */
    @Override public void close(){
        if(closed)return;
        closed=true;ready=false;
        try{finishStreams();}catch(IOException ignored){/* Discard an aborted render. */}
        for(File f:files)if(f!=null)f.delete();
        staging.delete();
    }
    private long wavSize(){return 44L+4L*info.totalFrames;}
    private static String mb(long bytes){return String.format(Locale.ROOT,"%.1f МБ",bytes/1_000_000d);}
    boolean clipped(){
        for(int peak:peaks)if(peak>=32767)return true;
        return false;
    }
    String size(boolean master){return mb(wavSize()*(master?1:STEMS));}
    String summary(){
        return (info.song?"SONG":"LOOP")+" · "+info.bars+" такт. · "+info.bpm10/10+","+info.bpm10%10+
                " BPM · "+RecordLibrary.time(frames*1000L/NativeRender.RATE,true);
    }
    String name(boolean master){
        return source.name+"_"+(info.song?"SONG":"LOOP")+"_"+info.bars+"_"+source.code+
                (master?"_Master.wav":"_7_WAV.zip");
    }
    private byte[] manifest(){
        StringBuilder s=new StringBuilder("SLOOP 3.4.4 · FM-1 · offline render\n")
                .append("Project: ").append(source.name).append(".s3p\n")
                .append("Source CRC32: ").append(source.code).append('\n')
                .append("Project format: ").append(source.project[4]&255).append('\n')
                .append("Mode: ").append(info.song?"SONG":"LOOP").append('\n')
                .append("Bars: ").append(info.bars).append('\n')
                .append("BPM: ").append(info.bpm10/10).append('.').append(info.bpm10%10).append('\n')
                .append("Stereo PCM16 LE · ").append(NativeRender.RATE).append(" Hz (clock 24000000/544)\n")
                .append("Music frames: ").append(info.musicFrames).append('\n')
                .append("Tail frames: ").append(info.totalFrames-info.musicFrames).append('\n')
                .append("Total frames per WAV: ").append(info.totalFrames).append('\n')
                .append("All tracks start at frame 0. 01-05 dry, 06-07 shared FX returns, wet only.\n")
                .append("Saved sequence and mute/solo states. No live playing or click.\n")
                .append("Track names indicate the initial engines.\n")
                .append("Processed USB MASTER reference (512/1023) available separately. Do not sum it with the stems.\n");
        for(int i=0;i<STEMS;i++)s.append(files[i].getName()).append(" · peak PCM16 ")
                .append(peaks[i]).append(peaks[i]>=32767?" (full scale)":"")
                .append(String.format(Locale.ROOT," · CRC32 %08X%n",checksums[i].getValue()));
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }
    /** The caller owns the destination stream. Re-read checksums even for
     * a single WAV so cache eviction can never look like a successful save. */
    void export(OutputStream out,boolean master,Progress observer)throws IOException{
        Protocol.check(ready && !closed && out!=null,"Повтори рендер перед сохранением.");
        long total=wavSize()*(master?1:STEMS);
        observer.update(0,total);
        byte[] buf=new byte[65536];
        if(master){
            copy(STEMS,out,buf,0,total,observer);
        }else try(ZipOutputStream zip=new ZipOutputStream(new FilterOutputStream(out){
            @Override public void write(byte[] b,int off,int len)throws IOException{out.write(b,off,len);}
            @Override public void close()throws IOException{flush();}
        })){
            zip.putNextEntry(new ZipEntry("manifest.txt"));
            zip.write(manifest());zip.closeEntry();
            for(int i=0;i<STEMS;i++){
                ZipEntry item=new ZipEntry(files[i].getName());
                item.setMethod(ZipEntry.STORED);item.setSize(wavSize());item.setCrc(checksums[i].getValue());
                zip.putNextEntry(item);
                copy(i,zip,buf,i*wavSize(),total,observer);
                zip.closeEntry();
            }
        }
        out.flush();
    }
    private void copy(int index,OutputStream out,byte[] buf,long offset,long total,Progress observer)throws IOException{
        CRC32 check=new CRC32();
        long bytes=0;
        try(InputStream in=new FileInputStream(files[index])){
            for(int n;(n=in.read(buf))!=-1;){
                check.update(buf,0,n);
                out.write(buf,0,n);
                bytes+=n;
                observer.update(offset+bytes,total);
            }
        }
        Protocol.check(bytes==wavSize() && check.getValue()==checksums[index].getValue(),
                "Временный WAV повреждён. Повтори рендер.");
    }
}
