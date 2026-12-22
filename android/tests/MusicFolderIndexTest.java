// SPDX-License-Identifier: GPL-3.0-only
// JVM test using the Android org.json implementation, no device required.
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;
import io.github.yukurguz.sloopprojects.MusicFolderIndex.*;

public final class MusicFolderIndexTest {
    static int checks;
    static void check(boolean good,String why){
        checks++;
        if(!good)throw new AssertionError(why);
    }
    static InputStream bytes(String data){return new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8));}
    static final class Memory implements Source {
        final Map<String,List<Node>> dirs=new HashMap<>();
        final Map<String,String> indexes=new HashMap<>();
        final List<String> opened=new ArrayList<>();
        final List<String> listed=new ArrayList<>();
        void add(String parent,String id,String file,boolean directory){
            dirs.computeIfAbsent(parent,k->new ArrayList<>()).add(new Node(id,file,directory));
        }
        public List<Node> list(String id,int limit)throws IOException{
            listed.add(id);
            if(!dirs.containsKey(id))throw new FileNotFoundException();
            List<Node> files=dirs.get(id);
            return files.subList(0,Math.min(limit,files.size()));
        }
        public InputStream open(String id){
            opened.add(id);
            if(!indexes.containsKey(id))throw new AssertionError("Opened MIDI or unrelated file: "+id);
            return bytes(indexes.get(id));
        }
    }
    static Song only(MusicFolderIndex m,String query,String group){
        String[] terms=MusicFolderIndex.normalize(query).split(" ");
        Song hit=null;
        for(Song row:m.songs)if(row.matches(terms,group)){
            check(hit==null,"Duplicate query result "+query);
            hit=row;
        }
        check(hit!=null,"No result for "+query);
        return hit;
    }
    static void catalog()throws Exception{
        Memory fs=new Memory();
        fs.add("main","sub","smk_catalog",true);
        fs.add("main","rest","Другие",true);
        fs.add("main","lost","Удалённая папка",true);
        fs.add("main","ignore","smk_trainer_progress.json",false);
        fs.add("rest","main","loop",true);
        fs.add("rest","not_a_catalog","index.json",false);
        fs.add("rest","standalone","Новая импровизация.MIDI",false);
        fs.add("sub","meta","index.json",false);
        JSONArray rows=new JSONArray();
        for(int i=0;i<1331;i++){
            String stem="demo_"+i;
            JSONObject j=new JSONObject().put("id",stem).put("artist","Группа "+i)
                  .put("category",i%2==0?"Фанк":"Синт").put("name","Песня №"+i);
            if(i==1234)j.put("name","Озёрный этюд").put("nameEn","Lake Étude").put("artistEn","Café")
                    .put("aliases","Stellar Wave").put("alsoIn",new JSONObject()
                        .put("artist","Орбита").put("category","Фильмы").put("artistEn","Orbit"));
            rows.put(j);
            fs.add("sub","provider:"+i,stem+(i==1234?".MID":".mid"),false);
        }
        rows.put(new JSONObject().put("id","demo_1234").put("artist","duplicate")
                .put("category","duplicate").put("name","duplicate"));
        rows.put(new JSONObject().put("id","../not_inside").put("name","Invalid").put("category","invalid").put("artist","Invalid"));
        rows.put(new JSONObject().put("id","missing").put("name","Missing MIDI").put("category","Loose").put("artist","Invalid"));
        fs.indexes.put("meta","\ufeff"+rows);
        MusicFolderIndex m=MusicFolderIndex.scan(fs,"main");
        check(m.songs.size()==1332,"Number of tracks");
        check(fs.listed.size()==4,"Folder cycle prevention");
        check(fs.opened.equals(Collections.singletonList("meta")),"Only index read");
        check(m.unreadable && m.skippedIndices==0 && !m.truncated,"Missing directory flag");
        check(m.groups.size()==4 && m.groups.contains("Фильмы"),"Second listing");
        check(only(m,"stellar озер", "Фильмы").documentId.equals("provider:1234"),"Alias and Cyrillic");
        check(only(m,"etude cafe", "Фанк").id.equals("catalog/demo_1234"),"English and accents");
        check(only(m,"orbit этюд", "").title.equals("Озёрный этюд"),"Alternative artist");
        check(only(m,"импровиз","Другие").id.isEmpty(),"Loose MIDI");
        for(Song song:m.songs){
            check(!song.matches(new String[]{"impossible"},""),"Search all tracks");
            check(!song.matches(new String[]{""},"invalid"),"Ignore unmatched index entry");
        }
        check(fs.opened.size()==1,"Filtering does not open MIDI files");
        System.out.println("PASS 1331 catalog rows + 1 loose MIDI, 1 metadata read, 0 MIDI reads; aliases, categories, mixed scripts, lost directory and folder cycle");
        fs.indexes.put("meta","[broken");
        MusicFolderIndex bad=MusicFolderIndex.scan(fs,"sub");
        check(bad.skippedIndices==1 && bad.songs.size()==1331,"Damage fallback");
        fs.indexes.put("meta","x".repeat(4*1024*1024+1));
        check(MusicFolderIndex.scan(fs,"sub").skippedIndices==1,"Large metadata rejected");
        System.out.println("PASS incomplete and oversized index both fall back to loose MIDI files");
    }
    static void limits()throws Exception{
        Memory fs=new Memory();
        for(int i=0;i<=MusicFolderIndex.MAX_FILES;i++)fs.add("many","n"+i,i+".mid",false);
        MusicFolderIndex large=MusicFolderIndex.scan(fs,"many");
        check(large.songs.size()==MusicFolderIndex.MAX_FILES && large.truncated,"Track limit");
        for(int i=0;i<=MusicFolderIndex.MAX_DIRS;i++)fs.add("dirs","d"+i,"folder"+i,true);
        check(MusicFolderIndex.scan(fs,"dirs").truncated,"Directory limit");
        System.out.println("PASS bounded at "+MusicFolderIndex.MAX_FILES+" tracks and "+MusicFolderIndex.MAX_DIRS+" directories");
    }
    static void badBundle(String json,String[] names){
        try{MusicFolderIndex.bundled(bytes(json),names,false);throw new AssertionError("Bad bundle accepted");}
        catch(IOException expected){checks++;}
    }
    static void bundled()throws Exception{
        JSONArray rows=new JSONArray();
        String[] files=new String[15];files[14]="index.json";
        for(int i=0;i<13;i++){
            String id="original_"+i;
            files[i]=id+".mid";
            rows.put(new JSONObject().put("name","Этюд "+i).put("category","Первые 13")
                    .put("artist","Музыкант").put("id",id).put("stock",i));
        }
        files[13]="blue-7.mid";
        JSONObject extra=new JSONObject().put("id","blue-7").put("name","Кристалл").put("nameEn","Crystal")
                .put("category","Синтез").put("categoryEn","Synth").put("artist","Иней").put("artistEn","Frost")
                .put("study","Сохраняй пульс").put("studyEn","Keep the pulse").put("bpm",110.6).put("notes",101)
                .put("aliases","Emerald").put("alsoIn",new JSONObject().put("artist","Луна").put("artistEn","Moon")
                        .put("category","Игры").put("categoryEn","Games"));
        rows.put(extra);
        for(boolean en:new boolean[]{false,true}){
            MusicFolderIndex m=MusicFolderIndex.bundled(bytes(rows.toString()),files,en);
            check(m.songs.size()==14 && m.groups.size()==3,"One row in two categories");
            Song song=only(m,"кристалл frost emerald",en?"Games":"Игры");
            check(only(m,"crystal луна",en?"Synth":"Синтез")==song,"Both names searchable");
            check(song.id.equals("catalog/blue-7") && song.documentId.equals("blue-7.mid"),"Stable package ID");
            check(song.displayName().equals(en?"Frost · Crystal":"Иней · Кристалл"),"Localized song");
            check(song.altArtist.equals(en?"Moon":"Луна"),"Localized alternate performer");
            String group=en?"Synth":"Синтез",other=en?"Games":"Игры",artist=en?"Frost":"Иней",game=en?"Moon":"Луна";
            Catalog c=m.catalog;
            check(c.documents.size()==14 && c.documents.get("blue-7.mid")==song,"Resume document");
            check(c.categories.size()==3 && c.categories.get(group)==1 && c.categories.get(other)==1,"Group counts");
            check(c.artists(group).size()==1 && c.artists(group).get(artist)==1,"First artist");
            check(c.artists(other).size()==1 && c.artists(other).get(game)==1,"Game artist");
            check(c.artists("").size()==3 && c.artists("").get("Музыкант")==13,"Single artist counted per song");
            check(c.restoreCategory(en?"Игры":"Games").equals(other),"Restore category across language");
            check(c.restoreArtist(other,en?"Луна":"Moon").equals(game),"Restore game across language");
            check(c.restoreArtist(other,artist).isEmpty() && c.restoreCategory("Missing").isEmpty(),"Reject invalid saved filters");
            check(c.nameMatches(artist,new String[]{"ине","fros"}),"Artist picker supports both scripts");
            String[] terms={"emerald","луна","crystal","пульс","pulse"};
            check(song.matches(terms,group,artist) && song.matches(terms,other,game),"Match paired artists");
            check(!song.matches(terms,group,game) && !song.matches(terms,other,artist),"Never combine mismatched listings");
            check(song.matches(terms,"",game) && song.alternate("",game) && !song.alternate("",""),"Alt listing without a group");
            check(song.study.equals("Сохраняй пульс") && song.studyEn.equals("Keep the pulse")
                    && song.bpm==111 && song.notes==101,"Bilingual study and metrics");
            Set<String> ids=new HashSet<>();
            for(Song s:m.songs)if(!s.id.startsWith("catalog/")){
                check(s.category.equals(en?"Original 13":"Первые 13"),"Localized starter category");
                ids.add(s.id);
            }
            for(int i=0;i<13;i++)check(ids.contains("compositions/"+i),"Stable original ID");
            MusicFolderRecords r=new MusicFolderRecords(Collections.singletonMap("best/compositions/12",80));
            r.finish(m);
            check(r.rows.size()==1 && r.rows.get(0).title.equals("Этюд 12"),"Original score joins title");
        }
        JSONObject sample=new JSONObject().put("id","north").put("stock",3)
                .put("category","Первые 13").put("name","Юг").put("artist","Южный")
                .put("clipNames","Север: Заря | Порыв | Øxidée | North wind");
        for(boolean en:new boolean[]{false,true}){
            MusicFolderIndex m=MusicFolderIndex.bundled(bytes(new JSONArray().put(sample).toString()),new String[]{"north.mid"},en);
            Song s=only(m,"юг южный заря порыв oxidee northwind","");
            check(s.title.equals("Заря") && s.artist.equals(en?"Южный":"Север"),"Original title and alternate clip names");
            check(m.catalog.restoreArtist("",en?"Север":"Южный").equals(s.artist),"Restore stock artist across language");
        }
        for(String bad:new String[]{null,".mid","x.midi","X.mid","x.mid.mid","../x.mid","a/b.mid",
                "a\\b.mid","file:x.mid","x.mid\n","index.json","a".repeat(81)+".mid"})
            check(!MusicFolderIndex.midiAsset(bad),"Reject non-asset identifiers");
        badBundle("[",files);
        badBundle("{}",files);
        badBundle("[]",files);
        badBundle(rows.toString(),Arrays.copyOf(files,13));
        for(Object bad:new Object[]{0,12,13,-1,0.5,"1",JSONObject.NULL}){
            extra.put("stock",bad);badBundle(rows.toString(),files);
        }
        extra.remove("stock");
        for(String bad:new String[]{"original_0","../blue-7","blue-7 ","missing"}){
            extra.put("id",bad);badBundle(rows.toString(),files);
        }
        System.out.println("PASS bundled originals, alternate groups, bilingual search, mapped history, rejected unsafe names and inconsistent metadata");
    }
    static void rejects(String text)throws IOException{
        try{new History(bytes(text));throw new AssertionError("Invalid progress accepted");}
        catch(JSONException expected){checks++;}
    }
    static void history()throws Exception{
        JSONObject done=new JSONObject(),reps=new JSONObject();
        long points=0;
        for(int i=0;i<1331;i++){
            done.put("catalog/demo_"+i,120);
            reps.put("catalog/demo_"+i,i%5);
            points+=120+15*(i%5);
        }
        done.put("start/0",100).put("imported/3150-120",90);
        points+=100+90+28-17;
        JSONObject data=new JSONObject().put("done",done).put("reps",reps).put("points",points)
                .put("fines",17).put("jamPts",28).put("who","example");
        History h=new History(bytes(data.toString()));
        check(h.points==points && h.calculated==points && h.completed==1333,"Original points formula");
        for(int i=0;i<1331;i++){
            check(h.done.get("catalog/demo_"+i)==120,"SMK best above 100 stays intact");
            check(h.reps.get("catalog/demo_"+i)==i%5,"Repeat count");
        }
        History old=new History(bytes("{\"points\":30,\"done\":{\"drums/3\":30}}"));
        check(old.reps.isEmpty() && old.calculated==30,"Legacy without repeats");
        History mismatch=new History(bytes("{\"points\":29,\"done\":{\"drums/3\":30}}"));
        check(mismatch.calculated!=mismatch.points,"Differing saved total visible");
        rejects("[]");rejects("{}");rejects("{\"done\":{},\"points\":0}junk");
        rejects("{\"done\":{\"start/0\":-1},\"points\":0}");
        rejects("{\"done\":{\"start/0\":0.5},\"points\":0}");
        rejects("{\"done\":{\"start/0\":\"100\"},\"points\":0}");
        rejects("{\"done\":{\"../../bad\":5},\"points\":5}");
        rejects("{\"done\":{},\"points\":3000000000}");
        System.out.println("PASS 1333 synthetic results, repeats, jam points, penalties, older and inconsistent totals, invalid data");
    }
    static void records()throws Exception{
        Map<String,Integer> scores=new HashMap<>();
        scores.put("best/catalog/opal",120);scores.put("reps/catalog/opal",2);
        scores.put("best/start/0",180);
        scores.put("best/drums/3",181);
        scores.put("best/imported/999-350",59);
        scores.put("best/no/0",50);
        scores.put("points",620);
        MusicFolderRecords history=new MusicFolderRecords(scores);
        history.readTitles(bytes("[{\"id\":\"drums/3\",\"stage\":\"Ритм\",\"title\":\"Большой барабан\"}]"));
        history.readTitles(bytes("{\"missions\":[{\"id\":\"start/0\",\"section\":\"Старт\",\"title\":\"Темп\"}]}"));
        MusicFolderIndex library=new MusicFolderIndex();
        JSONObject meta=new JSONObject().put("id","opal").put("artist","Кристалл").put("name","Опал");
        library.songs.add(new Song(new Node("content-id","opal.mid",false),"",meta));
        history.finish(library);
        check(history.rows.size()==5,"Each score represented exactly once");
        check(history.rows.get(0).title.equals("Большой барабан"),"Lesson title");
        check(history.rows.get(1).section.equals("Старт"),"Mission title");
        check(history.rows.get(2).repeats==2 && history.rows.get(2).matches(new String[]{"опал","кристалл"}),"Song search");
        check(history.rows.get(3).title.equals("imported/999-350"),"Fallback custom song");
        check(history.rows.get(4).best==50 && history.rows.get(4).title.equals("no/0"),"Fallback lesson");
        System.out.println("PASS separate searchable SMK history includes lesson, mission, mapped song, independent MIDI and missing titles");
    }
    public static void main(String[] args)throws Exception{
        catalog();limits();bundled();history();records();
        System.out.println("PASS "+checks+" checks. In-memory fixtures only.");
    }
}
