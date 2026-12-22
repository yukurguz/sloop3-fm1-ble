// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.util.*;
import org.json.*;

/** Join the imported SMK scores against the optional course, missions and
 * catalogue. Unavailable content keeps its original, unambiguous ID. */
final class MusicFolderRecords {
    static final class Record {
        final String id,title,section,key;
        final int best,repeats;
        Record(String id,String title,String section,int best,int repeats){
            this.id=id;this.title=title;this.section=section;this.best=best;this.repeats=repeats;
            key=MusicFolderIndex.normalize(id+" "+title+" "+section);
        }
        boolean matches(String[] words){
            for(String part:words)if(!key.contains(part))return false;
            return true;
        }
    }
    private final Map<String,?> prefs;
    private final SortedSet<String> pending=new TreeSet<>();
    final List<Record> rows=new ArrayList<>();
    MusicFolderRecords(Map<String,?> prefs){
        this.prefs=prefs;
        for(String key:prefs.keySet())if(key.startsWith("best/")||key.startsWith("reps/"))pending.add(key.substring(5));
    }
    private int score(String key){return prefs.get(key) instanceof Integer?(Integer)prefs.get(key):0;}
    private void add(String id,String title,String section){
        if(!pending.remove(id))return;
        rows.add(new Record(id,title.isEmpty()?id:title,section,score("best/"+id),score("reps/"+id)));
    }
    void readTitles(InputStream stream)throws IOException,JSONException{
        Object obj=MusicFolderIndex.readJson(stream);
        JSONArray items=obj instanceof JSONObject?((JSONObject)obj).getJSONArray("missions"):(JSONArray)obj;
        for(int i=0; i<items.length() && !pending.isEmpty();i++){
            JSONObject item=items.optJSONObject(i);
            if(item!=null)add(item.optString("id"),item.optString("title"),
                    item.optString("stage",item.optString("section","SMK")));
        }
    }
    void finish(MusicFolderIndex library){
        if(library!=null)for(MusicFolderIndex.Song s:library.songs)
            if(!s.id.isEmpty())add(s.id,s.title,s.artist);
        for(String id:new ArrayList<>(pending))add(id,id,
                id.startsWith("catalog/")?"Каталог SMK":id.startsWith("imported/")?"Свой MIDI":"SMK Trainer");
    }
}
