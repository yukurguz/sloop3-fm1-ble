// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import io.github.yukurguz.sloopprojects.MusicFolderIndex.Catalog;
import io.github.yukurguz.sloopprojects.MusicFolderIndex.Song;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/**
 * Optional read-only check of a private SMK 0.14 trainer installation.
 * Args: source music folder, private_catalog.py output, [previous bundle].
 * Prints aggregate counts only. Never stage source files in the repository.
 */
public final class MusicCatalogParityTest {
    private static int checks;
    private static final String[] EMPTY={};
    private static void check(boolean condition,String problem){
        checks++;
        if(!condition)throw new AssertionError("Check "+checks+": "+problem);
    }
    private static JSONArray read(Path source)throws Exception{
        return (JSONArray)MusicFolderIndex.readJson(Files.newInputStream(source.resolve("index.json")));
    }
    private static MusicFolderIndex load(Path source,boolean english)throws Exception{
        return MusicFolderIndex.bundled(Files.newInputStream(source.resolve("index.json")),
                source.toFile().list(),english);
    }
    private static String label(JSONObject item,String field,boolean english)throws Exception{
        return english && item.has(field+"En")?item.getString(field+"En"):item.getString(field);
    }
    private static String[] query(String text){return MusicFolderIndex.normalize(text).split(" ");}
    private static void count(Map<String,Map<String,Integer>> names,String section,String artist){
        names.computeIfAbsent(section,k->new HashMap<>()).merge(artist,1,Integer::sum);
    }
    private static void verify(JSONArray original,JSONArray packed,MusicFolderIndex music,
                               MusicFolderIndex previous,boolean en)throws Exception{
        Catalog c=music.catalog;
        Map<String,Integer> sections=new LinkedHashMap<>();
        Map<String,Map<String,Integer>> artists=new HashMap<>();
        Set<String> scores=new HashSet<>();
        int stock=0,clips=0,aliases=0,studies=0,second=0,shorthand=0;
        check(c.documents.size()==1331 && music.songs.size()==1331,"Document count");
        for(int i=0;i<packed.length();i++){
            JSONObject entry=packed.getJSONObject(i);
            String id=entry.getString("id");
            Song song=c.documents.get(id+".mid");
            check(song!=null && scores.add(song.id),"Stable, unique progress and document IDs");
            check(music.songs.get(i)==song,"SMK menu order");
            if(previous!=null){
                Song old=previous.catalog.documents.get(song.documentId);
                check(old!=null && old.id.equals(song.id),"Existing progress key");
            }
            String category,artist,title;
            JSONObject alt=null;
            if(i<13){
                stock++;
                check(song.id.equals("compositions/"+i) && entry.getInt("stock")==i,"Original composition number");
                category=en?"Original 13":"Первые 13";
                artist=label(entry,"artist",en);
                title=label(entry,"name",en);
                if(i>0){
                    String[] clipNames=entry.getString("clipNames").split("\\s*\\|\\s*");
                    String[] first=clipNames[0].split(": ",2);
                    check(first.length==2,"Main clip");
                    if(!en)artist=first[0].equalsIgnoreCase("JMJ")?"Jean-Michel Jarre":first[0];
                    title=first[1];
                    for(String clip:clipNames){
                        clips++;
                        check(song.matches(query(clip),"",""),"Alternate clip");
                        check(song.matches(query(MusicFolderIndex.normalize(clip).replace(" ","")),"",""),"Joined clip spelling");
                        check(song.matches(query(clip.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9а-яё]","")),"",""),
                                "Legacy SMK normalized clip name");
                    }
                }
            }else{
                JSONObject src=original.getJSONObject(i-13);
                check(src.getString("id").equals(id) && song.id.equals("catalog/"+id),"Raw source order and ID");
                for(String key:new String[]{"artist","artistEn","category","categoryEn","name","nameEn",
                                           "study","studyEn","aliases"})
                    check(src.optString(key).equals(entry.optString(key)),"Source field "+key);
                category=label(src,"category",en);
                artist=label(src,"artist",en);
                title=label(src,"name",en);
                if(src.has("study")){
                    studies++;
                    check(song.study.equals(src.getString("study")) && song.studyEn.equals(src.getString("studyEn")),"Study translations");
                }
                if(src.has("aliases")){
                    aliases++;
                    check(song.matches(query(src.getString("aliases")),category,artist),"Complete alias text");
                }
                alt=src.optJSONObject("alsoIn");
            }
            check(song.artist.equals(artist) && song.title.equals(title) && song.category.equals(category),"Localized row");
            check(song.matches(query(artist+" "+title),category,artist),"Paired search");
            check(c.nameMatches(artist,query(artist)),"Artist picker");
            check(song.bpm==Math.round(entry.getDouble("bpm")) && song.notes==entry.getInt("notes") && song.notes>0,"Tempo and notes");
            if(artist.equalsIgnoreCase("Jean-Michel Jarre")){
                shorthand++;
                check(song.matches(query("JMJ"),category,artist) && c.nameMatches(artist,query("JMJ")),"SMK artist abbreviation");
            }
            sections.merge(category,1,Integer::sum);count(artists,category,artist);count(artists,"",artist);
            if(alt!=null){
                second++;
                String group=label(alt,"category",en),game=label(alt,"artist",en);
                check(song.matches(query(game),group,game) && song.alternate(group,game),"Secondary listing");
                check(!song.matches(EMPTY,group,artist) && !song.matches(EMPTY,category,game),"Prevent cross-joined listings");
                sections.merge(group,1,Integer::sum);count(artists,group,game);count(artists,"",game);
            }
        }
        check(stock==13 && aliases==594 && studies==15 && second==1 && shorthand>0,"Optional field totals");
        check(sections.size()==15 && c.categories.equals(sections),"All source category counts");
        check(new ArrayList<>(sections.keySet()).equals(new ArrayList<>(c.categories.keySet())),"SMK category order");
        for(Map.Entry<String,Map<String,Integer>> pair:artists.entrySet()){
            String group=pair.getKey();
            check(c.artists(group).equals(pair.getValue()),"Artists and games in each section");
            for(Map.Entry<String,Integer> choice:pair.getValue().entrySet()){
                int found=0;
                for(Song song:music.songs)if(song.matches(EMPTY,group,choice.getKey()))found++;
                check(found==choice.getValue(),"Selection returns expected number of unique songs");
            }
        }
        System.out.println("PASS "+(en?"EN":"RU")+" songs="+scores.size()+" stock="+stock+" stock_clips="+clips+
                " categories="+sections.size()+" artists/games="+artists.get("").size()+" aliases="+aliases+
                " studies="+studies+" secondary="+second+" JMJ="+shorthand);
    }
    private static void switching(Catalog before,Catalog after){
        for(Song song:before.documents.values()){
            Song target=after.documents.get(song.documentId);
            check(target!=null && target.id.equals(song.id),"Resume after locale change");
            String category=after.restoreCategory(song.category);
            check(category.equals(target.category),"Saved category");
            check(after.restoreArtist(category,song.artist).equals(target.artist),"Saved artist");
            if(!song.altCategory.isEmpty()){
                String group=after.restoreCategory(song.altCategory);
                check(group.equals(target.altCategory) && after.restoreArtist(group,song.altArtist).equals(target.altArtist),
                        "Saved game listing");
            }
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length<2 || args.length>3)throw new IllegalArgumentException("source output [previous]");
        Path output=Paths.get(args[1]);
        JSONArray original=read(Paths.get(args[0],"smk_catalog")),packed=read(output);
        check(original.length()==1318 && packed.length()==1331,"Expected SMK 0.14 inventory");
        MusicFolderIndex ru=load(output,false),en=load(output,true);
        verify(original,packed,ru,args.length>2?load(Paths.get(args[2]),false):null,false);
        verify(original,packed,en,args.length>2?load(Paths.get(args[2]),true):null,true);
        switching(ru.catalog,en.catalog);switching(en.catalog,ru.catalog);
        System.out.println("PASS "+checks+" checks, RU/EN localization and pairing, old progress IDs verified="+(args.length>2));
    }
}
