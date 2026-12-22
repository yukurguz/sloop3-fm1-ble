// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.util.*;

/** Index completed PCM takes, never .part recordings or arbitrary paths.
 * File lengths, frame counts and export offsets can exceed signed 32 bits. */
final class RecordLibrary {
    interface Tracks { File[] list(File dir)throws IOException; }
    static final class Item {
        final File file;
        final File[] tracks;
        final long bytes,frames,created;
        final int rate,channels;
        Item(File file,long bytes,long frames,int rate,int channels,File[] tracks){
            this.file=file;this.bytes=bytes;this.frames=frames;this.tracks=tracks;
            this.rate=rate;this.channels=channels;created=file.lastModified();
        }
        boolean stems(){return tracks!=null;}
        String exportName(){
            String name=file.getName();
            return stems()?name.substring(0,name.length()-6)+".zip":name;
        }
        long millis(){return frames*1000L/rate;}
    }
    final List<Item> items=new ArrayList<>();
    int unreadable;
    long bytes;

    static RecordLibrary scan(File dir,Tracks stems)throws IOException{
        RecordLibrary result=new RecordLibrary();
        if(!dir.exists())return result;
        File[] files=dir.listFiles();
        if(files==null)throw new IOException("Не удалось прочитать список записей.");
        for(File file:files){
            if(!valid(file.getName(),".wav") && !valid(file.getName(),".stems"))continue;
            try{
                Item it=open(dir,file.getName(),stems);
                result.items.add(it);
                result.bytes+=it.bytes;
            }catch(IOException bad){result.unreadable++;}
        }
        result.items.sort(Comparator.<Item>comparingLong(it->it.created).reversed()
                .thenComparing(it->it.file.getName(),Comparator.reverseOrder()));
        return result;
    }
    private static boolean valid(String name,String ending){
        return name!=null && name.length()>ending.length() && name.endsWith(ending) && name.charAt(0)!='.'
                && name.indexOf('/')<0 && name.indexOf('\\')<0 && name.indexOf(0)<0;
    }
    static Item open(File dir,String name,Tracks stems)throws IOException{
        if(!valid(name,".stems"))return read(dir,name);
        File set=new File(dir,name);
        if(!dir.getCanonicalFile().equals(set.getCanonicalFile().getParentFile()) || !set.isDirectory())
            throw invalid();
        File[] tracks=stems.list(set);
        if(tracks==null || tracks.length!=5 && tracks.length!=7)throw invalid();
        long size=0;
        Item first=null;
        Set<File> used=new HashSet<>();
        for(File track:tracks){
            if(track==null || !set.equals(track.getParentFile()) || !used.add(track.getCanonicalFile()))
                throw invalid();
            Item part=read(set,track.getName());
            if(first==null)first=part;
            if(part.channels!=2 || part.frames!=first.frames || part.rate!=first.rate)throw invalid();
            size+=part.bytes;
        }
        return new Item(set,size,first.frames,first.rate,tracks.length*2,tracks);
    }
    private static long u32(RandomAccessFile in)throws IOException{
        return Integer.reverseBytes(in.readInt())&0xffffffffL;
    }
    private static int u16(RandomAccessFile in)throws IOException{
        return Short.reverseBytes(in.readShort())&0xffff;
    }
    private static Item read(File dir,String name)throws IOException{
        if(!valid(name,".wav"))throw new IOException("Неверное имя записи.");
        File file=new File(dir,name);
        if(!dir.getCanonicalFile().equals(file.getCanonicalFile().getParentFile()) || !file.isFile())
            throw new IOException("Файл записи не найден.");
        try(RandomAccessFile in=new RandomAccessFile(file,"r")){
            long size=in.length();
            if(size<44 || in.readInt()!=0x52494646 || u32(in)+8!=size || in.readInt()!=0x57415645)
                throw invalid();
            int rate=0,n=0;
            // The recorder writes a 44-byte header. Also accept metadata
            // chunks with the RIFF pad byte, without scanning PCM data.
            for(int i=0;i<64 && in.getFilePointer()+8<=size;i++){
                int id=in.readInt();
                long length=u32(in),end=in.getFilePointer()+length;
                if(end>size)throw invalid();
                if(id==0x666d7420){
                    if(length<16 || rate!=0 || u16(in)!=1)throw invalid();
                    n=u16(in);rate=(int)u32(in);
                    if(n<1 || n>2 || rate<4000 || rate>192000 ||
                            u32(in)!=(long)rate*2*n || u16(in)!=2*n || u16(in)!=16)throw invalid();
                }else if(id==0x64617461){
                    if(rate==0 || length==0 || length%(2*n)!=0)throw invalid();
                    return new Item(file,size,length/(2*n),rate,n,null);
                }
                in.seek(end+(length&1));
            }
            throw invalid();
        }
    }
    private static IOException invalid(){return new IOException("Запись WAV неполна или повреждена.");}

    /** The caller must close its document, including on a partial write. */
    static void copy(Item item,OutputStream out)throws IOException{
        if(out==null)throw new IOException("Нет доступа к выбранной папке.");
        try(FileInputStream in=new FileInputStream(item.file)){
            byte[] chunk=new byte[65536];
            long left=item.bytes;
            while(left>0){
                int n=in.read(chunk,0,(int)Math.min(left,chunk.length));
                if(n<=0)throw invalid();
                out.write(chunk,0,n);
                left-=n;
            }
            if(in.read()!=-1)throw invalid();
            out.flush();
        }
    }

    static String time(long ms,boolean tenths){
        long s=Math.max(0,ms)/1000;
        String clock=s>=3600 ? String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,(s/60)%60,s%60)
                : String.format(Locale.ROOT,"%02d:%02d",s/60,s%60);
        return tenths ? clock+"."+(Math.max(0,ms)/100)%10 : clock;
    }
    static String frequency(int rate){
        if(rate%100!=0)return rate+" Гц";
        return (rate%1000==0?Integer.toString(rate/1000):String.format(Locale.ROOT,"%.1f",rate/1000d).replace('.',','))+" кГц";
    }
    static String gap(long frames,int rate){
        if(frames==0)return "0 мс";
        long ms=Math.max(1,frames*1000L/rate);
        return ms<1000?ms+" мс":time(ms,true);
    }
}
