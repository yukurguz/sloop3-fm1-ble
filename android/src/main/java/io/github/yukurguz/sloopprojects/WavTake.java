// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/** PCM16 in a private recording directory. A .wav only appears once the
 * complete data length has been synchronized with the RIFF header. */
final class WavTake implements Closeable {
    private static final int HEADER=44, RESERVE=128*1024;
    private static final long MAX_DATA=0xffffffffL-36;
    private static final String STEM="FM1_[0-9]{8}_[0-9]{6}_[0-9]{3}_([a-zA-Z0-9-]{1,24})_[0-9a-f]{12}";
    private static final Pattern TEMP=Pattern.compile(STEM+"\\.part");
    private static final Pattern DONE=Pattern.compile(STEM+"(?:_lost([0-9]{1,10}))?(_clip)?(_recovered)?\\.wav");
    private static final Set<File> OWNERS=new HashSet<>();

    // Keep one stable inode across sessions. Deleting a lock path can give a
    // second process a different inode while the first lock is still live.
    static final class Lease implements Closeable {
        private final File folder;
        private final FileLock lock;
        private boolean closed;
        private Lease(File d,FileLock m){folder=d;lock=m;}
        @Override public void close() throws IOException {
            synchronized(OWNERS){
                if(closed)return;
                closed=true;
                try{lock.channel().close();}finally{OWNERS.remove(folder);}
            }
        }
    }
    static Lease acquire(File directory) throws IOException {
        File folder=directory.getCanonicalFile();
        synchronized(OWNERS){
            if(!OWNERS.add(folder))return null;
            FileChannel channel=null;
            boolean acquired=false;
            try{
                if(!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory())
                    throw new IOException("Не удалось создать папку записей.");
                channel=FileChannel.open(new File(folder,".fm1-audio.lock").toPath(),
                        StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                FileLock lock=channel.tryLock();
                if(lock==null)return null;
                acquired=true;
                return new Lease(folder,lock);
            }catch(OverlappingFileLockException busy){
                return null;
            }finally{
                if(!acquired){
                    OWNERS.remove(folder);
                    if(channel!=null)channel.close();
                }
            }
        }
    }

    /** 16-bit integer PCM, little endian. RIFF's length field excludes 8 bytes. */
    static byte[] header(int sampleRate,int channels,long frames) throws IOException {
        if(sampleRate<1 || sampleRate>384000 || (channels!=1 && channels!=2))
            throw new IOException("Неподдерживаемый формат WAV.");
        int align=channels*2;
        if(frames<0 || frames>MAX_DATA/align)throw tooLong();
        int size=(int)(frames*align);
        return ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x46464952).putInt(36+size).putInt(0x45564157)
                .putInt(0x20746d66).putInt(16).putShort((short)1).putShort((short)channels)
                .putInt(sampleRate).putInt(sampleRate*align).putShort((short)align).putShort((short)16)
                .putInt(0x61746164).putInt(size).array();
    }
    private static IOException tooLong(){return new IOException("Достигнут предел размера WAV. Начни новую запись.");}
    private static Matcher metadata(File wav){return DONE.matcher(wav.getName());}
    static String source(File wav){Matcher m=metadata(wav);return m.matches()?m.group(1):"";}
    static long missing(File wav){
        Matcher m=metadata(wav);
        return m.matches() && m.group(2)!=null?Long.parseLong(m.group(2)):0;
    }
    static boolean clipped(File wav){Matcher m=metadata(wav);return m.matches() && m.group(3)!=null;}
    static boolean recovered(File wav){Matcher m=metadata(wav);return m.matches() && m.group(4)!=null;}

    private final File directory,part;
    private final Lease lease;
    private final RandomAccessFile output;
    private final int rate,channels,align;
    private final byte[] bytes=new byte[8192];
    private volatile long frames,missing;
    private volatile int left,right;
    private volatile boolean clipped;
    private volatile File result;
    private boolean closed,failed;
    private long space;
    private int serial,clipAt;
    private RandomAccessFile journal;

    WavTake(File directory,String source,int sampleRate,int channels) throws IOException {
        byte[] head=header(sampleRate,channels,0);
        this.directory=directory;this.channels=channels;this.rate=sampleRate;align=channels*2;
        String name=source==null?"":source.replaceAll("[^a-zA-Z0-9-]+","-");
        if(name.isEmpty())name="PCM";
        if(name.length()>24)name=name.substring(0,24);
        String stamp=new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date());
        String nonce=UUID.randomUUID().toString().replace("-","").substring(0,12);
        part=new File(directory,"FM1_"+stamp+"_"+name+"_"+nonce+".part");
        lease=acquire(directory);
        if(lease==null)throw new IOException("Запись уже идёт или ещё сохраняется.");
        boolean created=false,ready=false;
        try{
            reserve(HEADER);
            if(!part.createNewFile())throw new IOException("Имя записи занято.");
            created=true;
            output=new RandomAccessFile(part,"rw");
            try{output.write(head);ready=true;}
            finally{if(!ready)output.close();}
        }finally{
            if(!ready){
                try{if(created)Files.deleteIfExists(part.toPath());}
                finally{lease.close();}
            }
        }
    }
    File file(){return result;}
    long frames(){return frames;}
    long missing(){return missing;}
    int left(){return left;}
    int right(){return right;}
    boolean clipped(){return clipped;}

    private void reserve(long bytes) throws IOException {
        // Avoid querying the filesystem at the audio callback frequency.
        if(space<bytes){
            long free=directory.getUsableSpace()-RESERVE;
            if(free<bytes)throw new IOException("Недостаточно свободного места для записи WAV.");
            space=Math.max(bytes,Math.min(free,65536L));
        }
        space-=bytes;
    }
    private void check(long n) throws IOException {
        if(closed || failed)throw new IOException("Запись уже остановлена.");
        if(n<0 || n>MAX_DATA/align-frames)throw tooLong();
        reserve(n*align);
    }
    synchronized void write(short[] pcm,int offset,int count) throws IOException {
        if(pcm==null || offset<0 || count<0 || offset>pcm.length-count || count%channels!=0)
            throw new IOException("Неполный кадр звука.");
        check(count/channels);
        if(count==0)return;
        int l=0,r=0;
        try{
            while(count>0){
                int n=Math.min(count,bytes.length/2);
                for(int i=0;i<n;i++){
                    int s=pcm[offset+i],a=Math.abs(s);
                    if(channels==1 || (i&1)==0)l=Math.max(l,a);
                    else r=Math.max(r,a);
                    if((s==Short.MAX_VALUE || s==Short.MIN_VALUE) && clipAt==0){
                        clipAt=(int)(frames+i/channels+1);
                        remember(0);
                    }
                    bytes[2*i]=(byte)s;bytes[2*i+1]=(byte)(s>>8);
                }
                output.write(bytes,0,n*2);
                frames+=n/channels;
                if(clipAt>0 && frames>=clipAt)clipped=true;
                offset+=n;count-=n;
            }
            left=l;right=channels==1?l:r;
        }catch(IOException e){failed=true;throw e;}
    }
    synchronized void gap(long n) throws IOException {
        if(n<0)throw new IOException("Некорректная длина пропуска.");
        check(n);
        if(n==0)return;
        try{
            remember((int)n);
            Arrays.fill(bytes,(byte)0);
            while(n>0){
                int chunk=(int)Math.min(n,bytes.length/align);
                output.write(bytes,0,chunk*align);
                frames+=chunk;missing+=chunk;n-=chunk;
            }
            left=right=0;
        }catch(IOException e){failed=true;throw e;}
    }

    // Two fixed-size checkpoints, only changed for a gap or the first peak.
    // If writing zeros is interrupted the actual complete frames determine
    // how much of that gap landed on disk. A torn checkpoint leaves its
    // predecessor readable. All counters fit signed int even for mono RIFF.
    private static final int SLOT=24;
    private static File side(File part){return new File(part.getParentFile(),part.getName()+".state");}
    private static int checksum(byte[] b){
        CRC32 crc=new CRC32();crc.update(b,0,SLOT-4);return (int)crc.getValue();
    }
    private void remember(int gap) throws IOException {
        if(journal==null)journal=new RandomAccessFile(side(part),"rw");
        ByteBuffer b=ByteBuffer.allocate(SLOT);
        b.putInt(++serial).putInt((int)frames).putInt((int)missing).putInt(gap).putInt(clipAt);
        b.putInt(checksum(b.array()));
        journal.seek((long)((serial-1)&1)*SLOT);
        journal.write(b.array());
    }

    @Override public void close() throws IOException { finish(false); }
    /** Preserve the complete prefix and mark a transport interruption in
     * the same way as a take recovered from a previous app process. */
    synchronized void finish(boolean interrupted) throws IOException {
        if(closed)return;
        closed=true;
        try(lease){
            try{output.close();}finally{if(journal!=null)journal.close();}
            result=finish(part,rate,channels,frames,missing,clipped,interrupted || failed);
        }
    }
    private static File finish(File part,int rate,int channels,long frames,long lost,
                               boolean clipped,boolean restored) throws IOException {
        File wav=null;
        if(frames>0){
            byte[] head=header(rate,channels,frames);
            try(RandomAccessFile f=new RandomAccessFile(part,"rw")){
                long length=HEADER+frames*channels*2;
                if(f.length()<length)throw new IOException("Не все кадры записи доступны.");
                f.setLength(length);
                f.seek(0);f.write(head);f.getFD().sync();
            }
            String name=part.getName();
            name=name.substring(0,name.length()-5)+(lost==0?"":"_lost"+lost)
                    +(clipped?"_clip":"")+(restored?"_recovered":"")+".wav";
            wav=new File(part.getParentFile(),name);
            if(wav.exists())throw new IOException("WAV с таким именем уже существует.");
            Files.move(part.toPath(),wav.toPath(),StandardCopyOption.ATOMIC_MOVE);
        }else Files.deleteIfExists(part.toPath());
        // A committed WAV is already usable, even if the temporary checkpoint
        // cannot be removed. The next recovery pass also handles this window.
        try{Files.deleteIfExists(side(part).toPath());}
        catch(IOException e){if(wav==null)throw e;}
        return wav;
    }

    /** Only our own partial files are considered. Another active writer is
     * left undisturbed, even if it belongs to another app process. */
    static void recover(File directory) throws IOException {
        if(!directory.exists())return;
        try(Lease lease=acquire(directory)){
            if(lease==null)return;
            File[] list=directory.listFiles();
            if(list==null)throw new IOException("Не удалось прочитать папку записей.");
            IOException error=null;
            for(File part:list){
                if(!Files.isRegularFile(part.toPath(),LinkOption.NOFOLLOW_LINKS))continue;
                String name=part.getName();
                try{
                    if(TEMP.matcher(name).matches())recoverPart(part);
                    else if(name.endsWith(".part.state")){
                        String stem=name.substring(0,name.length()-6);
                        if(TEMP.matcher(stem).matches() && Files.notExists(
                                new File(directory,stem).toPath(),LinkOption.NOFOLLOW_LINKS))
                            Files.deleteIfExists(part.toPath());
                    }
                }catch(IOException e){
                    if(error==null)error=e;else error.addSuppressed(e);
                }
            }
            if(error!=null)throw error;
        }
    }
    private static void recoverPart(File part) throws IOException {
        long bytes=Files.size(part.toPath())-HEADER;
        if(bytes<=0){finish(part,0,0,0,0,false,true);return;}
        byte[] b=new byte[HEADER];
        try(DataInputStream in=new DataInputStream(new FileInputStream(part))){in.readFully(b);}
        ByteBuffer head=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        int rate=head.getInt(24),channels=head.getShort(22);
        // Size fields may have been interrupted. No other field may differ.
        head.putInt(4,36).putInt(40,0);
        if(!Arrays.equals(b,header(rate,channels,0)))throw new IOException("Повреждён заголовок записи WAV.");
        long frames=bytes/(2*channels),lost=0;
        int latest=0;
        boolean clipped=false;
        File state=side(part);
        if(Files.isRegularFile(state.toPath(),LinkOption.NOFOLLOW_LINKS)){
            try(RandomAccessFile f=new RandomAccessFile(state,"r")){
                for(int i=0;i<2 && f.length()>=(i+1)*SLOT;i++){
                    byte[] row=new byte[SLOT];
                    f.readFully(row);
                    ByteBuffer r=ByteBuffer.wrap(row);
                    int seq=r.getInt(),before=r.getInt(),missing=r.getInt(),gap=r.getInt(),clip=r.getInt();
                    if(r.getInt()!=checksum(row) || seq<=latest || before<0 || before>frames ||
                            missing<0 || missing>before || gap<0 || clip<0)continue;
                    latest=seq;lost=missing+Math.min(gap,frames-before);
                    clipped=clip>0 && clip<=frames;
                }
            }
        }
        finish(part,rate,channels,frames,lost,clipped,true);
    }
}
