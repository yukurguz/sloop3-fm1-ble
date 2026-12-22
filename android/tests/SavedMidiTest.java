// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.*;

/** Plain JDK 17, synthetic SMFs only. Compile with SavedMidiStore, TrainerMidi and Lesson. */
public final class SavedMidiTest {
    private static int checks;
    private interface Action { void run()throws IOException; }
    private static void check(boolean ok,String label){
        if(!ok)throw new AssertionError(label);
        checks++;
    }
    private static void reject(Action action,String label){
        try{action.run();throw new AssertionError(label);}
        catch(IOException expected){checks++;}
    }
    private static byte[] tune(int pitch,int length)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(bytes);
        out.writeBytes("MThd");out.writeInt(6);out.writeShort(0);out.writeShort(1);out.writeShort(480);
        out.writeBytes("MTrk");out.writeInt(length*9+4);
        for(int i=0;i<length;i++){
            out.writeByte(0);out.writeByte(144);out.writeByte(pitch+i%7);out.writeByte(89);
            out.writeByte(131);out.writeByte(96);out.writeByte(128);out.writeByte(pitch+i%7);out.writeByte(0);
        }
        out.writeInt(0x00ff2f00);
        return bytes.toByteArray();
    }
    private static String keep(SavedMidiStore store,byte[] data,String name)throws IOException{
        return store.keep(data,name,TrainerMidi.study(data,name,true));
    }
    private static byte[] open(SavedMidiStore store,String id)throws IOException{
        try(InputStream file=store.open(id)){return file.readAllBytes();}
    }
    public static void main(String[] args)throws Exception{
        Path scratch=Files.createTempDirectory(Path.of(args[0]),"mine-");
        Path files=Files.createDirectory(scratch.resolve("files"));
        Path library=files.resolve("saved-midi");
        Path outside=scratch.resolve("original.mid");
        byte[] a=tune(60,40),b=tune(61,40);
        Files.write(outside,a);
        Files.writeString(files.resolve("scores"),"best 92");
        SavedMidiStore first=new SavedMidiStore(files.toFile());
        check(first.list().isEmpty(),"first launch");
        String id=keep(first,a,"  Лёд\u202e —   TRANCE.MiDi  ");
        check(id.matches("[0-9a-f]{64}"),"stable content key");
        SavedMidiStore store=new SavedMidiStore(files.toFile());
        check(keep(store,a,"renamed.mid").equals(id),"rename");
        check(store.list().size()==1,"deduplicated");
        SavedMidiStore.Song item=store.list().get(0);
        check(item.id.equals(id) && item.title.equals("Лёд — TRANCE"),"safe display name");
        check(item.query.equals(SavedMidiStore.key("ЛЕД TRANCE")),"RU/EN search");
        check(item.bpm==120 && item.tracks==1 && item.phrases==3 && item.size==a.length,"card metadata");
        check(Arrays.equals(open(store,id),a),"exact reopen following app restart");
        check(TrainerMidi.study(open(store,id),item.title,false).whole.id.equals(
                TrainerMidi.study(a,"alias",true).whole.id),"same lesson score key");
        String id2=keep(store,b,item.title);
        check(!id2.equals(id) && store.list().size()==2,"same title different content");
        byte[] raw=Files.readAllBytes(library.resolve(id+".song"));
        Files.write(library.resolve("ignored.part"),raw);
        Files.write(library.resolve("invalid.song"),raw);
        check(store.list().size()==2,"temporary and unrelated files ignored");
        for(String bad:new String[]{"../original.mid","",null,"..",id.toUpperCase(),id+"x","/tmp/unsafe",id+".song"}){
            reject(()->store.open(bad),"invalid key open");
            reject(()->store.remove(bad),"invalid key remove");
        }
        TrainerMidi.Study study=TrainerMidi.study(a,"A",false);
        reject(()->store.keep(b,"Other.mid",study),"mismatched parsed study");
        reject(()->store.keep(new byte[TrainerMidi.MAX_BYTES+1],"long.mid",study),"size limit");
        reject(()->keep(store,new byte[18],"broken.mid"),"unplayable MIDI");
        check(store.list().size()==2,"rejects left index intact");

        Path file=library.resolve(id+".song");
        for(int n=0;n<raw.length;n++){
            Files.write(file,Arrays.copyOf(raw,n));
            reject(()->store.open(id),"truncated payload");
        }
        check(store.list().stream().anyMatch(s->s.id.equals(id)&&!s.valid()),"broken copy can be removed");
        for(int i=0;i<raw.length;i++){
            byte[] damaged=raw.clone();damaged[i]^=1;
            Files.write(file,damaged);reject(()->store.open(id),"damaged header or payload");
        }
        Files.write(file,Arrays.copyOf(raw,raw.length+1));
        reject(()->store.open(id),"trailing byte");
        Files.write(file,Files.readAllBytes(library.resolve(id2+".song")));
        reject(()->store.open(id),"incorrect bytes under correct id");
        check(keep(store,a,"Recovered.mid").equals(id),"repair");
        check(Arrays.equals(open(store,id),a),"repair exact");
        check(Arrays.equals(open(store,id2),b),"other song intact");
        System.out.println("PASS every prefix and one corrupt bit in each of "+raw.length+" bytes rejected; reimport repaired local copy");

        store.remove(id);
        check(Arrays.equals(a,Files.readAllBytes(outside)) && Files.readString(files.resolve("scores")).equals("best 92"),
                "only removed private copy");
        reject(()->store.open(id),"deleted");
        check(store.list().size()==1,"no stale index");
        Files.delete(outside);
        ExecutorService pool=Executors.newFixedThreadPool(4);
        try{
            List<Future<String>> jobs=new java.util.ArrayList<>();
            for(int i=0;i<12;i++)jobs.add(pool.submit(()->keep(new SavedMidiStore(files.toFile()),a,"Parallel")));
            for(Future<String> job:jobs)check(job.get().equals(id),"parallel key");
        }finally{pool.shutdownNow();}
        check(store.list().size()==2,"single shared copy");
        check(Arrays.equals(open(new SavedMidiStore(files.toFile()),id),a),"offline after original removed");
        String id3=keep(store,tune(55,3),"🎵".repeat(200));
        SavedMidiStore.Song clipped=store.list().stream().filter(s->s.id.equals(id3)).findFirst().orElseThrow();
        check(clipped.title.codePointCount(0,clipped.title.length())==100,"safe title clipping");
        check(Arrays.equals(open(store,id3),tune(55,3)),"long title intact");
        Path busy=Files.createDirectory(scratch.resolve("busy"));
        Files.writeString(busy.resolve("saved-midi"),"unrelated");
        SavedMidiStore blocked=new SavedMidiStore(busy.toFile());
        reject(()->keep(blocked,b,"B.mid"),"directory unavailable");
        check(Files.readString(busy.resolve("saved-midi")).equals("unrelated"),"no overwrite");
        System.out.println("PASS restart, RU/EN filter, duplicates, exact SMF, card metadata, limits, failed writes, local removal, 12 parallel imports");
        System.out.println("PASS "+checks+" checks, synthetic MIDI only");
    }
}
