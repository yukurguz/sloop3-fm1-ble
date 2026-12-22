// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Context;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.zip.*;

/**
 * Offline copies of the user's selected ZIP. No archive path becomes a
 * filesystem path. Only a fully checked, closed and synced sibling file can
 * replace music.zip. Keeping the exact archive also avoids thousands of
 * persistent files on flash. No account tokens, history or scores live here.
 */
final class DriveCatalog {
    private static final String ACTIVE="music.zip", PART="music.part", INDEX="index.json";
    private static final int MAX_SONGS=5000, MIB=1024*1024, MAX_ZIP=32*MIB, MAX_RAW=64*MIB;
    private static final Object COMMIT=new Object();
    private static boolean writing;
    private static volatile long generation;
    private DriveCatalog(){}

    private static File dir(Context c){return new File(c.getNoBackupFilesDir(),"drive-catalog");}
    static int count(Context c){return count(dir(c));}
    static boolean available(Context c){return count(c)>0;}
    static void clear(Context c)throws IOException{clear(dir(c));}
    static MusicFolderIndex load(Context c,boolean en)throws IOException{return load(dir(c),en);}
    static InputStream open(Context c,String id)throws IOException{return open(dir(c),id);}
    static int install(Context c,InputStream in,IntConsumer progress)throws IOException{
        return install(c,in,null,progress);
    }
    static int install(Context c,InputStream in,BooleanSupplier cancelled,IntConsumer progress)throws IOException{
        return install(dir(c),in,cancelled,progress);
    }

    private static void check(boolean ok)throws IOException{
        if(!ok)throw new IOException("Повреждённый или неподдерживаемый архив композиций.");
    }
    private static void interrupt(BooleanSupplier cancelled)throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted() || cancelled!=null && cancelled.getAsBoolean())
            throw new InterruptedIOException("Загрузка отменена.");
    }
    private static long uint(byte[] b,int i){
        return (b[i]&255L) | (b[i+1]&255L)<<8 | (b[i+2]&255L)<<16 | (b[i+3]&255L)<<24;
    }

    // ZIP32 without a comment. The menu reads only the fixed 22-byte trailer,
    // not the central directory, the JSON index or any MIDI data.
    private static int trailer(File file)throws IOException{
        check(Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS));
        try(RandomAccessFile f=new RandomAccessFile(file,"r")){
            long end=f.length()-22;
            check(end>=0 && end<=MAX_ZIP-22);
            f.seek(end);
            byte[] b=new byte[22];
            f.readFully(b);
            check(uint(b,0)==0x06054b50L && uint(b,4)==0 && b[20]==0 && b[21]==0);
            int entries=(int)(uint(b,8)&65535);
            check(entries>=2 && entries<=MAX_SONGS+1 && uint(b,8)>>>16==entries);
            check(uint(b,12)+uint(b,16)==end && uint(b,12)>=46L*entries);
            return entries-1;
        }
    }
    static int count(File dir){
        try{
            if(Files.isSymbolicLink(dir.toPath()))return 0;
            return trailer(new File(dir,ACTIVE));
        }catch(IOException | SecurityException ignored){return 0;}
    }

    static void clear(File dir)throws IOException{
        synchronized(COMMIT){
            check(!Files.isSymbolicLink(dir.toPath()));
            // A previous import cannot reappear after the user disconnects.
            generation++;
            Files.deleteIfExists(new File(dir,ACTIVE).toPath());
            if(!writing)Files.deleteIfExists(new File(dir,PART).toPath());
        }
    }

    static int install(File dir,InputStream in,BooleanSupplier cancelled,IntConsumer progress)throws IOException{
        if(in==null)throw new IOException("Не удалось открыть архив.");
        boolean started=false;
        File tmp=new File(dir,PART);
        long initial=generation;
        BooleanSupplier stopped=()->generation!=initial || cancelled!=null && cancelled.getAsBoolean();
        try{
            try(InputStream source=in){
                synchronized(COMMIT){
                    if(writing)throw new IOException("Загрузка уже идёт.");
                    check(!Files.isSymbolicLink(dir.toPath()));
                    Files.createDirectories(dir.toPath());
                    Files.deleteIfExists(tmp.toPath()); // stale download after process death
                    Files.createFile(tmp.toPath());
                    writing=started=true;
                }
                byte[] buffer=new byte[32768];
                int size=0;
                try(FileOutputStream out=new FileOutputStream(tmp)){
                    for(;;){
                        interrupt(stopped);
                        int n=source.read(buffer);
                        if(n<0)break;
                        check(n>0 && n<=MAX_ZIP-size);
                        out.write(buffer,0,n);
                        size+=n;
                    }
                    out.getFD().sync();
                }
            }
            interrupt(stopped);
            int count=verify(tmp,stopped,progress);
            synchronized(COMMIT){
                interrupt(stopped);
                Files.move(tmp.toPath(),new File(dir,ACTIVE).toPath(),
                        StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }
            return count;
        }catch(IOException error){
            interrupt(stopped);
            throw error;
        }finally{
            if(started)synchronized(COMMIT){
                writing=false;
                Files.deleteIfExists(tmp.toPath());
            }
        }
    }

    private static String[] names(ZipFile zip,int count)throws IOException{
        check(zip.size()==count+1);
        Enumeration<? extends ZipEntry> entries=zip.entries();
        String[] names=new String[count+1];
        Set<String> seen=new HashSet<>();
        long total=0;
        for(int i=0;i<names.length;i++){
            check(entries.hasMoreElements());
            ZipEntry e=entries.nextElement();
            String name=names[i]=e.getName();
            check(i==0?INDEX.equals(name):MusicFolderIndex.midiAsset(name));
            check(seen.add(name) && !e.isDirectory() && e.getCrc()>=0);
            check(e.getMethod()==ZipEntry.DEFLATED || e.getMethod()==ZipEntry.STORED);
            check(e.getSize()>0 && e.getSize()<=(i==0?2*MIB:MIB));
            check(e.getCompressedSize()>0 && e.getCompressedSize()<=MAX_ZIP);
            total+=e.getSize();
            check(total<=MAX_RAW);
        }
        check(!entries.hasMoreElements());
        return names;
    }

    // ZipFile on Android need not verify the data CRC when a stream closes.
    private static byte[] bytes(ZipFile zip,String name,BooleanSupplier stopped)throws IOException{
        ZipEntry entry=zip.getEntry(name);
        check(entry!=null && entry.getSize()>0 && entry.getSize()<=(INDEX.equals(name)?2*MIB:MIB));
        byte[] data=new byte[(int)entry.getSize()];
        try(InputStream stream=zip.getInputStream(entry)){
            check(stream!=null);
            for(int pos=0;pos<data.length;){
                interrupt(stopped);
                int n=stream.read(data,pos,Math.min(32768,data.length-pos));
                check(n>0);pos+=n;
            }
            check(stream.read()==-1);
        }
        CRC32 crc=new CRC32();crc.update(data);
        check(crc.getValue()==entry.getCrc());
        return data;
    }

    private static int verify(File tmp,BooleanSupplier stopped,IntConsumer progress)throws IOException{
        int count=trailer(tmp);
        try(ZipFile zip=new ZipFile(tmp);
            ZipInputStream local=new ZipInputStream(new BufferedInputStream(new FileInputStream(tmp)))){
            String[] names=names(zip,count);
            byte[] buf=new byte[8192];
            for(int i=0;i<names.length;i++){
                interrupt(stopped);
                // Compare sequential and random-access readers. A malformed
                // offset or a name hidden solely in a local header is invalid.
                ZipEntry e=local.getNextEntry();
                check(e!=null && names[i].equals(e.getName()));
                byte[] data=bytes(zip,names[i],stopped);
                int pos=0;
                for(int n;(n=local.read(buf))!=-1;){
                    interrupt(stopped);
                    check(n>0 && n<=data.length-pos);
                    for(int j=0;j<n;j++)check(buf[j]==data[pos++]);
                }
                check(pos==data.length);
                if(i==0){
                    MusicFolderIndex.bundled(new ByteArrayInputStream(data),names,false);
                }else{
                    TrainerMidi.parse(data,names[i]);
                    if(progress!=null)progress.accept(i);
                }
            }
            check(local.getNextEntry()==null);
            return count;
        }catch(IllegalArgumentException e){
            throw new IOException("Неверный формат ZIP.",e);
        }
    }

    static MusicFolderIndex load(File dir,boolean english)throws IOException{
        String[] list;
        byte[] index;
        synchronized(COMMIT){
            File file=new File(dir,ACTIVE);
            if(!file.exists())return null;
            check(!Files.isSymbolicLink(dir.toPath()));
            int count=trailer(file);
            try(ZipFile zip=new ZipFile(file)){
                list=names(zip,count);
                index=bytes(zip,INDEX,null);
            }
        }
        return MusicFolderIndex.bundled(new ByteArrayInputStream(index),list,english);
    }
    static InputStream open(File dir,String id)throws IOException{
        check(MusicFolderIndex.midiAsset(id));
        synchronized(COMMIT){
            File file=new File(dir,ACTIVE);
            if(!file.exists())return null;
            check(!Files.isSymbolicLink(dir.toPath()));
            trailer(file);
            try(ZipFile zip=new ZipFile(file)){
                return new ByteArrayInputStream(bytes(zip,id,null));
            }
        }
    }
}
