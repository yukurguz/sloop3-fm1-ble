// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Runs on the capture worker. The UI never reads mutable sample arrays
 * or closes a take while another buffer is still being written. */
final class RecordLibrarySink implements CaptureSource.Sink {
    static final String USB="USB",BLE="BLE",STEMS="STEMS",STEMS_FX="STEMS_FX",STEMS_LL="STEMS_LL";
    static final class Status {
        final int rate,channels;
        final long frames,missing;
        final boolean clipped,done;
        final int[] peaks;
        final File result;
        final String details,error;

        Status(RecordLibrarySink sink,boolean done,String error){
            rate=sink.rate;channels=sink.channels;this.done=done;this.error=error;
            details=sink.details;peaks=sink.peaks.clone();
            WavTake wav=sink.wav;
            StemTake stems=sink.stems;
            frames=wav!=null?wav.frames():stems!=null?stems.frames():0;
            missing=wav!=null?wav.missing():stems!=null?stems.missing():0;
            clipped=wav!=null?wav.clipped():stems!=null && stems.clipped();
            result=done?(wav!=null?wav.file():stems!=null?stems.file():null):null;
        }
    }
    private final File directory;
    private final String mode;
    private final IntSupplier bpm;
    private final Supplier<String[]> instruments;
    private final Consumer<Status> status;
    private final int[] peaks=new int[14];
    private int rate,channels;
    private long last;
    private boolean done,interrupted;
    private String details="";
    private WavTake wav;
    private StemTake stems;

    RecordLibrarySink(File directory,String mode,IntSupplier bpm,Supplier<String[]> instruments,
            Consumer<Status> status){
        this.directory=directory;this.mode=mode;this.bpm=bpm;
        this.instruments=instruments;this.status=status;
    }
    @Override public void format(int rate,int channels,String details)throws IOException{
        if(done || wav!=null || stems!=null)throw new IOException("Формат записи изменился.");
        boolean ll=STEMS_LL.equals(mode);
        if(rate<4000 || rate>192000 || !(USB.equals(mode) && channels==2
                || BLE.equals(mode) && (channels==1 || channels==2)
                || STEMS.equals(mode) && channels==10 || (STEMS_FX.equals(mode) || ll) && channels==14))
            throw new IOException("Проверь частоту и каналы входа FM-1.");
        // StemProtocol validates the wire version before format(). Keep the
        // sink paired with that version too. Both FX transports have 14 channels.
        boolean side=details!=null && details.startsWith("S3M4 · ");
        if(channels==14 && ll!=(side || details!=null && details.startsWith("S3M3 · ")))
            throw new IOException("FM-1 не подтвердил выбранный формат записи эффектов.");
        if(channels>2)stems=new StemTake(directory,rate,bpm.getAsInt(),instruments.get(),channels==14,ll,side);
        else wav=new WavTake(directory,mode,rate,channels);
        this.rate=rate;this.channels=channels;this.details=details==null?"":details;
        last=System.nanoTime();
        status.accept(new Status(this,false,""));
    }
    private void requireOpen()throws IOException{
        if(done || interrupted || wav==null && stems==null)throw new IOException("Нет открытой записи.");
    }
    @Override public void pcm(short[] data,int offset,int count)throws IOException{
        requireOpen();
        if(wav!=null)wav.write(data,offset,count);
        else stems.write(data,offset,count);
        if(count>0){
            for(int i=0;i<channels;i++){
                int peak=wav==null?stems.peak(i):i==0?wav.left():wav.right();
                peaks[i]=Math.max(peaks[i],peak);
            }
            tick();
        }
    }
    @Override public void gap(long frames)throws IOException{
        requireOpen();
        if(STEMS_LL.equals(mode) && frames!=0){
            interrupted=true;
            throw new IOException("Потеряны кадры PCM16. Запись остановлена.");
        }
        if(wav!=null)wav.gap(frames);
        else stems.gap(frames);
        tick();
    }
    private void tick(){
        long now=System.nanoTime();
        if(now-last<66_000_000L)return;
        last=now;
        status.accept(new Status(this,false,""));
        Arrays.fill(peaks,0);
    }
    @Override public void ended(String error){
        if(done)return;
        done=true;
        if(error==null)error="";
        if(interrupted && error.isEmpty())error="Потеряны кадры PCM16.";
        try{
            if(wav!=null)wav.finish(!error.isEmpty());
            if(stems!=null)stems.finish(!error.isEmpty());
        }catch(IOException | RuntimeException e){
            String message=e.getMessage();
            error=(error.isEmpty()?"":error+" ")+"Не удалось завершить запись."+
                    (message==null?"":" "+message);
        }
        Arrays.fill(peaks,0);
        status.accept(new Status(this,true,error));
    }
}
