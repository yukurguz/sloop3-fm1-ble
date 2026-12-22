// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/** Private files only. Each entry is a small, checksummed index card followed
 * by the original SMF. Publishing the two together needs one atomic rename.
 * Listing reads just the headers. Playback always verifies the whole SMF. */
final class SavedMidiStore {
    private static final String SUFFIX=".song";
    private static final int MAGIC=0x53334d01, MAX_HEADER=1024;
    private static final Pattern ID=Pattern.compile("[a-f0-9]{64}");
    // Imports and removals may originate from different Activity instances.
    private static final Object MUTATION=new Object();
    private final File folder;
    SavedMidiStore(File files){folder=new File(files,"saved-midi");}

    static final class Song {
        final String id,title,query;
        final int size,bpm,phrases,tracks;
        final long added;
        Song(String id,String title,int size,int bpm,int phrases,int tracks,long added){
            this.id=id;this.title=title;this.size=size;this.bpm=bpm;
            this.phrases=phrases;this.tracks=tracks;this.added=added;
            query=key(title);
        }
        boolean valid(){return size>0;}
    }
    static String key(String s){
        return s.toLowerCase(Locale.ROOT).replace('ё','е')
                .replaceAll("[\\s_.\\p{Pd}]+"," ").trim();
    }
    private static String title(String label){
        if(label==null)return "MIDI";
        String s=label.replaceAll("[\\p{Cc}\\p{Cf}\\p{Z}]+"," ").trim()
                .replaceFirst("(?i)\\.midi?$","").trim();
        if(s.isEmpty())return "MIDI";
        return s.codePointCount(0,s.length())>100?s.substring(0,s.offsetByCodePoints(0,100)):s;
    }
    private static String digest(byte[] data){
        try{
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder id=new StringBuilder(64);
            for(byte b:hash)id.append(Character.forDigit((b&255)>>4,16)).append(Character.forDigit(b&15,16));
            return id.toString();
        }catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static void check(boolean ok)throws IOException{
        if(!ok)throw new IOException("Invalid local MIDI copy");
    }
    private File target(String id)throws IOException{
        check(id!=null && ID.matcher(id).matches() && !Files.isSymbolicLink(folder.toPath()));
        File f=new File(folder,id+SUFFIX);
        check(!Files.isSymbolicLink(f.toPath()));
        return f;
    }
    private static long crc(byte[] value){
        CRC32 check=new CRC32();check.update(value);return check.getValue();
    }
    private static byte[] header(String name,int size,TrainerMidi.Study study)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(bytes)){
            out.writeInt(size);
            out.writeInt(study.bpm(0));out.writeInt(study.phrases.size());out.writeInt(study.trackCount());
            out.writeUTF(title(name));
        }
        return bytes.toByteArray();
    }
    private static Song readCard(DataInputStream file,File f,String id)throws IOException{
        check(file.readInt()==MAGIC);
        int n=file.readUnsignedShort();
        check(n>0 && n<=MAX_HEADER);
        byte[] header=new byte[n];
        file.readFully(header);check(file.readInt()==(int)crc(header));
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(header))){
            int size=in.readInt(),bpm=in.readInt(),phrases=in.readInt(),tracks=in.readInt();
            check(size>=14 && size<=TrainerMidi.MAX_BYTES && f.length()==10L+n+size);
            check(bpm>=1 && bpm<=400 && phrases>0 && tracks>0);
            String title=in.readUTF();check(!title.isEmpty() && in.read()==-1);
            return new Song(id,title,size,bpm,phrases,tracks,f.lastModified());
        }
    }

    String keep(byte[] data,String name,TrainerMidi.Study study)throws IOException{
        check(data!=null && data.length>=14 && data.length<=TrainerMidi.MAX_BYTES && study!=null);
        // The caller can reuse a parsed Study only for the same MIDI input.
        check(study.storageKey().equals("midi/"+Long.toHexString(crc(data))+"-"+data.length+"/"));
        String id=digest(data);
        synchronized(MUTATION){return publish(id,data,name,study);}
    }
    private String publish(String id,byte[] data,String name,TrainerMidi.Study study)throws IOException{
        File song=target(id);
        Files.createDirectories(folder.toPath());
        // An intact duplicate needs no free space or rewritten metadata.
        if(song.isFile()){
            try{verified(id);return id;}
            catch(IOException damaged){/* A successful reimport repairs a damaged copy. */}
        }
        byte[] card=header(name,data.length,study);
        check(card.length<=MAX_HEADER);
        File tmp=File.createTempFile("midi-", ".part",folder);
        try{
            try(FileOutputStream stream=new FileOutputStream(tmp);DataOutputStream out=new DataOutputStream(stream)){
                out.writeInt(MAGIC);out.writeShort(card.length);out.write(card);out.writeInt((int)crc(card));
                out.write(data);out.flush();stream.getFD().sync();
            }
            Files.move(tmp.toPath(),song.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp.toPath());}
        return id;
    }

    List<Song> list()throws IOException{
        List<Song> songs=new ArrayList<>();
        if(!folder.exists())return songs;
        check(!Files.isSymbolicLink(folder.toPath()));
        File[] files=folder.listFiles();
        check(files!=null);
        for(File f:files){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            String name=f.getName();
            if(!name.endsWith(SUFFIX))continue;
            String id=name.substring(0,name.length()-SUFFIX.length());
            if(!ID.matcher(id).matches() || !Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS))continue;
            try(DataInputStream in=new DataInputStream(new FileInputStream(f))){
                songs.add(readCard(in,f,id));
            }catch(IOException bad){
                if(f.exists())songs.add(new Song(id,id.substring(0,8),0,0,0,0,f.lastModified()));
            }
        }
        songs.sort(Comparator.comparingLong((Song s)->s.added).reversed().thenComparing(s->s.id));
        return songs;
    }
    private byte[] verified(String id)throws IOException{
        File f=target(id);
        try(DataInputStream in=new DataInputStream(new FileInputStream(f))){
            Song song=readCard(in,f,id);
            byte[] data=new byte[song.size];
            in.readFully(data);
            check(in.read()==-1 && digest(data).equals(id));
            return data;
        }
    }
    InputStream open(String id)throws IOException{return new ByteArrayInputStream(verified(id));}
    void remove(String id)throws IOException{
        synchronized(MUTATION){
            File f=target(id);
            check(Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS));
            Files.delete(f.toPath());
        }
    }
}
