// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/** Optional local renderer. The normal APK has no dependency on the NDK or a native library. */
final class NativeRender {
    static final int RATE=44118, CHANNELS=16, MAX_BARS=1024, MAX_TAIL_FRAMES=1323529;
    private static final int CHUNK=1024, MAX_PROJECT=52992, FACTORY_BYTES=191190;
    private static final int VERSION=2, MAX_MIDI=4096;
    private static final String FACTORY_SHA="9b75d8a68f010a6988c1f2d26bb4665ecfb8f00e5e3fe4d2fe32e7384e9777f0";
    // The engine has global state. Do not allow a callback to re-enter it on the same thread.
    private static final AtomicBoolean BUSY=new AtomicBoolean();
    private static final boolean PRESENT=load();
    private NativeRender(){}

    private static native int version();
    private static native int samples0(byte[] bank);
    private static native int melody0(byte[] project, int track, byte[] midi);
    private static native int render0(byte[] project, int bars, int tail, Bridge bridge, short[] pcm);

    private static boolean load(){
        try{
            System.loadLibrary("sloopstudio");
            return version()==VERSION;
        }catch(LinkageError | SecurityException unavailable){
            return false;
        }
    }

    static boolean available(){return PRESENT;}

    static final class Info {
        final int bpm10, bars, musicFrames, totalFrames;
        final boolean song;
        final int[] engines;
        Info(int bpm10,int bars,boolean song,int musicFrames,int totalFrames,int[] engines){
            this.bpm10=bpm10;
            this.bars=bars;
            this.song=song;
            this.musicFrames=musicFrames;
            this.totalFrames=totalFrames;
            this.engines=engines.clone();
        }
    }

    interface Sink {
        void begin(Info info) throws IOException;
        /** Consume frames * 16 samples before returning. The same array is reused. */
        void write(short[] pcm,int frames) throws IOException;
    }

    static final class Empty extends IOException {
        private static final long serialVersionUID=1L;
        Empty(){super("В выбранном паттерне нет нот. Попробуй другую дорожку.");}
    }

    private static void checkCode(int code) throws IOException {
        switch(code){
            case 0: return;
            case 1: throw new IOException("Не удалось прочитать проект SLOOP. Проверь файл .s3p.");
            case 2: throw new IOException("Проверь длину, хвост эффектов и наличие аранжировки SONG.");
            case 3: throw new IOException("Проекту нужен другой банк сэмплов или пользовательских звуков.");
            case 4: throw new InterruptedIOException("Экспорт остановлен.");
            case 5: throw new IOException("Другой экспорт уже выполняется.");
            case 6: throw new Empty();
            default: throw new IOException("Не удалось подготовить экспорт.");
        }
    }

    private static void claim() throws IOException {
        if(!available())throw new IOException("В этой сборке нет локального экспорта SLOOP.");
        if(!BUSY.compareAndSet(false,true))checkCode(5);
    }

    /** Accept only the bundled, unmodified CC0 factory bank. Takes ownership of the stream. */
    static void loadFactory(InputStream input) throws IOException {
        if(input==null)throw new IOException("Заводской банк сэмплов отсутствует.");
        byte[] bank=new byte[FACTORY_BYTES];
        try(InputStream in=input){
            for(int at=0;at<bank.length;){
                int read=in.read(bank,at,bank.length-at);
                if(read<=0)throw new IOException("Заводской банк сэмплов неполный.");
                at+=read;
            }
            if(in.read()!=-1)throw new IOException("Неверный размер заводского банка.");
        }
        try{
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(bank);
            for(int i=0;i<digest.length;i++){
                if((digest[i]&255)!=Integer.parseInt(FACTORY_SHA.substring(2*i,2*i+2),16))
                    throw new IOException("Заводской банк сэмплов повреждён.");
            }
        }catch(NoSuchAlgorithmException e){throw new IOException(e);}
        claim();
        try{checkCode(samples0(bank));}
        finally{BUSY.set(false);}
    }

    private static void checkProject(byte[] project) throws IOException {
        if(project==null || project.length<16 || project.length>MAX_PROJECT ||
                project[0]!='G' || project[1]!='B' || project[2]!='P' || project[3]!='J' ||
                project[4]<1 || project[4]>17)checkCode(1);
    }

    /** One saved melodic pattern as SMF type 0. Numbering follows FM-1 tracks 1–4.
     * No factory bank, MIDI device or running audio stream required. */
    static byte[] melody(byte[] project,int track) throws IOException {
        checkProject(project);
        if(track<1 || track>4)throw new IOException("Выбери мелодическую дорожку с 1 по 4.");
        claim();
        try{
            byte[] midi=new byte[MAX_MIDI];
            int size=melody0(project,track,midi);
            if(size<0)checkCode(-size);
            if(size<26 || size>midi.length)throw new IOException("Не удалось подготовить MIDI.");
            return Arrays.copyOf(midi,size);
        }finally{BUSY.set(false);}
    }

    /** Zero chooses automatic SONG or LOOP. A positive count renders LOOP for that many bars. */
    static Info render(byte[] project,int bars,int tailFrames,Sink sink) throws IOException {
        return render(project,bars,tailFrames,false,sink);
    }

    static Info render(byte[] project,int bars,int tailFrames,boolean forceSong,Sink sink) throws IOException {
        checkProject(project);
        if(bars<0 || bars>MAX_BARS || (forceSong && bars==0) ||
                tailFrames<0 || tailFrames>MAX_TAIL_FRAMES)checkCode(2);
        if(sink==null)throw new IllegalArgumentException("sink");
        claim();
        try{
            Bridge bridge=new Bridge(sink);
            checkCode(render0(project,bars|(forceSong?Integer.MIN_VALUE:0),tailFrames,bridge,bridge.pcm));
            if(bridge.info==null || bridge.written!=bridge.info.totalFrames)
                throw new IOException("Экспорт завершился раньше последнего кадра.");
            return bridge.info;
        }finally{BUSY.set(false);}
    }

    // The local debug library looks up these two methods by name. All calls are synchronous.
    private static final class Bridge {
        private final Sink sink;
        private final short[] pcm=new short[CHUNK*CHANNELS];
        private Info info;
        private int written;
        Bridge(Sink sink){this.sink=sink;}
        private void begin(int[] values) throws IOException {
            if(info!=null || values.length!=10 || values[0]<=0 || values[1]<=0 || values[1]>MAX_BARS ||
                    (values[2]&~1)!=0 || values[3]<=0 || values[4]<values[3] ||
                    values[4]>(0xffffffffL-36)/4)checkCode(2);
            if(Thread.currentThread().isInterrupted())checkCode(4);
            info=new Info(values[0],values[1],values[2]!=0,values[3],values[4],Arrays.copyOfRange(values,5,10));
            sink.begin(info);
        }
        private void write(int frames) throws IOException {
            if(info==null || frames<=0 || frames>CHUNK || frames>info.totalFrames-written)checkCode(2);
            if(Thread.currentThread().isInterrupted())checkCode(4);
            sink.write(pcm,frames);
            written+=frames;
        }
    }
}

