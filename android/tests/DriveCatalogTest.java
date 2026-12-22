// SPDX-License-Identifier: GPL-3.0-only
// Local JVM checks. Synthetic fixtures by default. Pass an optional verified
// SLOOP-Music.zip to repeat using a temporary directory beside the archive.
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.*;

public final class DriveCatalogTest {
    private static int checks,rejections;
    private static final int MiB=1<<20;
    private static final byte[] MIDI={77,84,104,100,0,0,0,6,0,0,0,1,1,(byte)224,
            77,84,114,107,0,0,0,12,0,(byte)144,60,100,120,(byte)128,60,0,0,(byte)255,47,0};
    private static void check(boolean ok,String why){
        if(!ok)throw new AssertionError(why);
        checks++;
    }
    private static byte[] utf(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static String row(String key){
        return "{\"id\":\""+key+"\",\"name\":\"Урок\",\"nameEn\":\"Study\",\"artist\":\"A\",\"category\":\"B\"}";
    }
    private static String label(String... names){
        StringJoiner rows=new StringJoiner(",","[","]");
        for(String name:names)rows.add(row(name));
        return rows.toString();
    }
    private static void put(ZipOutputStream z,String name,byte[] contents)throws IOException{
        z.putNextEntry(new ZipEntry(name));z.write(contents);z.closeEntry();
    }
    private static byte[] pack(String index,byte[] data,String... files)throws IOException{
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        try(ZipOutputStream z=new ZipOutputStream(buf)){
            put(z,"index.json",utf(index));
            for(String file:files)put(z,file,data);
        }
        return buf.toByteArray();
    }
    private static byte[] catalog(int n,byte[] data)throws IOException{
        String[] names=new String[n],files=new String[n];
        for(int i=0;i<n;i++){names[i]="t"+i;files[i]=names[i]+".mid";}
        return pack(label(names),data,files);
    }
    // The extra, harmless SMF extension chunk keeps even a large entry playable.
    private static byte[] padded(int bytes){
        byte[] b=Arrays.copyOf(MIDI,bytes);
        java.nio.ByteBuffer.wrap(b).position(MIDI.length).putInt(0x58444154).putInt(bytes-MIDI.length-8);
        return b;
    }
    private static int at(byte[] data,String marker,int start){
        byte[] match=marker.getBytes(StandardCharsets.ISO_8859_1);
        next:for(int i=start;i<=data.length-match.length;i++){
            for(int j=0;j<match.length;j++)if(data[i+j]!=match[j])continue next;
            return i;
        }
        throw new AssertionError("fixture marker not found");
    }
    private static class Stream extends FilterInputStream {
        boolean closed;
        int budget=Integer.MAX_VALUE;
        boolean closeFails;
        Stream(byte[] bytes){super(new ByteArrayInputStream(bytes));}
        @Override public int read(byte[] bytes,int off,int len)throws IOException{
            if(budget<=0)throw new IOException("interrupted transport");
            int n=super.read(bytes,off,Math.min(Math.min(budget,17),len));
            if(n>0)budget-=n;
            return n;
        }
        @Override public void close()throws IOException{
            closed=true;super.close();
            if(closeFails)throw new IOException("provider failed to finish");
        }
    }
    private static byte[] read(File dir,String id)throws IOException{
        try(InputStream input=DriveCatalog.open(dir,id)){
            check(input!=null,"missing track");return input.readAllBytes();
        }
    }
    private static void retained(File dir,byte[] prior)throws IOException{
        check(Arrays.equals(prior,Files.readAllBytes(dir.toPath().resolve("music.zip"))),"previous ZIP changed");
        check(!Files.exists(dir.toPath().resolve("music.part")),"abandoned partial download");
        check(DriveCatalog.count(dir)==1,"previous count changed");
        check(Arrays.equals(MIDI,read(dir,"a.mid")),"previous notes changed");
    }
    private static void fail(File dir,String reason,Stream input,int cancelAt)throws Exception{
        byte[] prior=Files.readAllBytes(dir.toPath().resolve("music.zip"));
        AtomicInteger progress=new AtomicInteger();
        try{
            DriveCatalog.install(dir,input,()->cancelAt>=0 && progress.get()>=cancelAt,progress::set);
            throw new AssertionError("Accepted "+reason);
        }catch(IOException expected){
            if(cancelAt>=0)check(expected instanceof InterruptedIOException,"cancel did not report interruption");
            rejections++;
        }
        check(input.closed,"source left open on "+reason);
        retained(dir,prior);
    }
    private static void reject(File dir,String reason,byte[] zip)throws Exception{
        fail(dir,reason,new Stream(zip),-1);
    }
    private static void empty(File dir)throws IOException{
        check(DriveCatalog.count(dir)==0,"expected empty cache");
        check(DriveCatalog.load(dir,true)==null,"no asset fallback");
        check(DriveCatalog.open(dir,"a.mid")==null,"missing cache shadowed assets");
    }
    private static void synthetic(File dir)throws Exception{
        empty(dir);
        // A network failure during the first sync must not create a header-only catalog.
        Stream truncated=new Stream(new byte[]{'P','K'});
        try{
            DriveCatalog.install(dir,truncated,()->false,n->{});
            throw new AssertionError("accepted interrupted first sync");
        }catch(IOException ok){check(truncated.closed,"stream leak on first sync");}
        empty(dir);
        byte[] first=pack(label("a"),MIDI,"a.mid");
        byte[] second=catalog(2,MIDI);
        Stream input=new Stream(first);
        check(DriveCatalog.install(dir,input,()->false,n->check(n==1,"progress"))==1,"install 1");
        check(input.closed,"source left open on install");
        check(DriveCatalog.load(dir,false).songs.get(0).title.equals("Урок"),"RU");
        check(DriveCatalog.load(dir,true).songs.get(0).title.equals("Study"),"EN");
        check(DriveCatalog.load(dir,true).songs.get(0).id.equals("catalog/a"),"score id");
        reject(dir,"empty upload",new byte[0]);
        for(int cut:new int[]{1,22,second.length/2,second.length-22,second.length-1})
            reject(dir,"truncated "+cut,Arrays.copyOf(second,cut));
        reject(dir,"extra trailer",Arrays.copyOf(second,second.length+1));
        byte[] damaged=second.clone();
        damaged[at(second,"t0.mid",0)+7]^=0x5a;
        reject(dir,"corrupt compressed bytes",damaged);
        damaged=second.clone();
        int central=at(second,"PK\001\002",0);
        damaged[central+16]^=1;
        reject(dir,"central CRC",damaged);
        damaged=second.clone();
        int local=at(second,"t0.mid",0);
        damaged[local]='z';
        reject(dir,"mismatched local filename",damaged);
        damaged=second.clone();
        int name=at(second,"t1.mid",0);
        damaged[name+1]='0';damaged[at(second,"t1.mid",name+1)+1]='0';
        reject(dir,"duplicate member",damaged);
        byte[] misplaced=second.clone();
        int indexOffset=at(second,"index.json",0);
        misplaced[indexOffset]='X';misplaced[at(second,"index.json",indexOffset+1)]='X';
        reject(dir,"wrong index name",misplaced);
        reject(dir,"no rows",pack("[]",MIDI));
        reject(dir,"malformed JSON",pack("[",MIDI,"x.mid"));
        reject(dir,"duplicate id",pack(label("x","x"),MIDI,"x.mid","y.mid"));
        reject(dir,"duplicate score",pack(label("x","y").replace("\"artist\"","\"stock\":1,\"artist\""),MIDI,"x.mid","y.mid"));
        reject(dir,"missing MIDI",pack(label("x","y"),MIDI,"x.mid"));
        reject(dir,"extra MIDI",pack(label("x"),MIDI,"x.mid","y.mid"));
        reject(dir,"renamed MIDI",pack(label("x"),MIDI,"y.mid"));
        reject(dir,"truncated MIDI",pack(label("x"),Arrays.copyOf(MIDI,21),"x.mid"));
        reject(dir,"no notes MIDI",pack(label("x"),new byte[MIDI.length],"x.mid"));
        for(String path:new String[]{"../outside.mid","x/y.mid","x\\y.mid","/root.mid","X.mid","x.mp3","sub/","x.mid.exe"}){
            reject(dir,"invalid entry",pack(label("x"),MIDI,path));
            try(InputStream ignored=DriveCatalog.open(dir,path)){
                throw new AssertionError("opened path outside catalog");
            }catch(IOException expected){checks++;}
        }
        try(InputStream ignored=DriveCatalog.open(dir,"missing.mid")){
            throw new AssertionError("unknown ID opened while private cache active");
        }catch(IOException expected){checks++;}
        byte[] limit=padded(MiB);
        check(!TrainerMidi.parse(limit,"large").isEmpty(),"large MIDI fixture");
        reject(dir,"large entry",catalog(1,padded(MiB+1)));
        reject(dir,"large uncompressed total",catalog(65,limit));
        reject(dir,"index size",pack(label("x")+" ".repeat(2*MiB),MIDI,"x.mid"));
        reject(dir,"member count",catalog(5001,MIDI));
        // Reject archives between advertised entry limits and the network cap.
        // Use an anonymous stream to exercise the cap without a huge fixture.
        Stream excessive=new Stream(second){
            int left=32*MiB+1;
            @Override public int read(byte[] buf,int off,int length){
                if(left==0)return -1;
                int n=Math.min(length,left);
                Arrays.fill(buf,off,off+n,(byte)0);
                left-=n;return n;
            }
        };
        fail(dir,"download size",excessive,-1);
        Stream broken=new Stream(second);broken.budget=second.length/2;
        fail(dir,"broken stream",broken,-1);
        Stream flush=new Stream(second);flush.closeFails=true;
        fail(dir,"close error",flush,-1);
        for(int at=0;at<=2;at++)fail(dir,"cancel "+at,new Stream(second),at);
        AtomicInteger seen=new AtomicInteger();
        byte[] unordered=pack(label("t0","t1"),MIDI,"t1.mid","t0.mid");
        check(DriveCatalog.install(dir,new Stream(unordered),()->false,n->{
            check(n==seen.incrementAndGet(),"progress order");
            check(DriveCatalog.count(dir)==1,"partial data visible");
        })==2,"replace");
        check(seen.get()==2 && DriveCatalog.count(dir)==2,"published count");
        check(DriveCatalog.load(dir,false).songs.get(1).documentId.equals("t1.mid"),"ordered entries");
        check(Arrays.equals(read(dir,"t1.mid"),MIDI),"new file");
        DriveCatalog.clear(dir);DriveCatalog.clear(dir);empty(dir);
        Files.write(dir.toPath().resolve("music.part"),Arrays.copyOf(first,50));
        empty(dir);
        check(DriveCatalog.install(dir,new Stream(first),null,null)==1,"restart after interrupted write");
        check(!Files.exists(dir.toPath().resolve("music.part")),"stale partial remains");
        byte[] prior=Files.readAllBytes(dir.toPath().resolve("music.zip"));
        Stream nested=new Stream(second);
        check(DriveCatalog.install(dir,new Stream(first),null,n->{
            try{
                DriveCatalog.install(dir,nested,null,null);
                throw new AssertionError("two writers allowed");
            }catch(IOException expected){check(nested.closed,"competing upload not closed");}
        })==1,"first writer");
        retained(dir,prior);
        Stream interrupted=new Stream(second);
        try{
            DriveCatalog.install(dir,interrupted,null,n->Thread.currentThread().interrupt());
            throw new AssertionError("thread interrupt not honored");
        }catch(InterruptedIOException expected){check(interrupted.closed,"interrupted upload not closed");}
        finally{Thread.interrupted();}
        retained(dir,prior);
        try{
            DriveCatalog.install(dir,new Stream(second),null,n->{
                if(n!=2)return;
                try{DriveCatalog.clear(dir);}
                catch(IOException error){throw new UncheckedIOException(error);}
            });
            throw new AssertionError("disabled catalog revived on commit");
        }catch(InterruptedIOException expected){checks++;}
        empty(dir);
        check(!Files.exists(dir.toPath().resolve("music.part")),"abandoned download after disconnect");
        check(DriveCatalog.install(dir,new Stream(first),()->false,n->{})==1,"reinstall after clear");
        byte[] corrupt=first.clone();
        int centralSong=at(first,"PK\001\002",at(first,"PK\001\002",0)+1);
        corrupt[centralSong+16]^=1;
        Files.write(dir.toPath().resolve("music.zip"),corrupt);
        try(InputStream ignored=DriveCatalog.open(dir,"a.mid")){
            throw new AssertionError("corrupted on-disk song accepted");
        }catch(IOException expected){checks++;}
        check(DriveCatalog.install(dir,new Stream(first),null,null)==1,"recovery after corrupt active ZIP");
        retained(dir,prior);
        check(DriveCatalog.install(dir,new Stream(catalog(1,limit)),null,null)==1,"exact MIDI size limit");
        check(read(dir,"t0.mid").length==MiB,"maximum valid entry truncated");
        check(DriveCatalog.install(dir,new Stream(catalog(5000,MIDI)),null,null)==5000,"max member count");
        check(DriveCatalog.count(dir)==5000 && Arrays.equals(read(dir,"t4999.mid"),MIDI),"last maximum-size song");
        DriveCatalog.clear(dir);empty(dir);
        System.out.println("PASS synthetic, rejected transactions="+rejections+" checks="+checks);
    }
    private static void corpus(File dir,Path archive)throws Exception{
        AtomicInteger progress=new AtomicInteger();
        int n=DriveCatalog.install(dir,Files.newInputStream(archive),()->false,
                done->check(done==progress.incrementAndGet(),"progress out of sequence"));
        check(n==1331 && progress.get()==n && DriveCatalog.count(dir)==n,"personal catalog size");
        MusicFolderIndex ru=DriveCatalog.load(dir,false),en=DriveCatalog.load(dir,true);
        check(ru.songs.size()==n && en.songs.size()==n,"language counts");
        try(ZipFile expected=new ZipFile(archive.toFile())){
            for(int i=0;i<n;i++){
                MusicFolderIndex.Song song=ru.songs.get(i);
                check(song.id.equals(en.songs.get(i).id),"inconsistent progress key");
                check(song.documentId.equals(en.songs.get(i).documentId),"inconsistent document");
                try(InputStream in=expected.getInputStream(expected.getEntry(song.documentId))){
                    check(Arrays.equals(in.readAllBytes(),read(dir,song.documentId)),"changed song content");
                }
            }
        }
        DriveCatalog.clear(dir);empty(dir);
        System.out.println("PASS 1331 MIDI unchanged through install/open, RU/EN progress IDs, clear");
    }
    public static void main(String[] args)throws Exception{
        Path file=args.length==0?null:Path.of(args[0]).toRealPath();
        for(Path p=file==null?null:file.getParent();p!=null;p=p.getParent()){
            if(Files.exists(p.resolve(".git")))throw new IllegalArgumentException("Use a private, unversioned folder.");
        }
        Path work=file==null?Files.createTempDirectory("sloop-test-"):
                Files.createTempDirectory(file.getParent(),"sloop-verify-");
        try{
            File dir=Files.createDirectory(work.resolve("cache")).toFile();
            synthetic(dir);
            check(!Files.exists(work.resolve("outside.mid")),"ZIP escaped");
            if(file!=null)corpus(dir,file);
            System.out.println("PASS total checks="+checks);
        }finally{
            try(java.util.stream.Stream<Path> files=Files.walk(work)){
                for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);
            }
        }
    }
}
