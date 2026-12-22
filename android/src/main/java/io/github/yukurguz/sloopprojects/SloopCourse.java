// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import org.json.*;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Stable lesson IDs keep manual, instrument and keyboard results independent
 * of the selected language, chapter positions or optional exercise packs. */
final class SloopCourse {
    final List<Unit> units=new ArrayList<>();
    final List<Unit> chapters=new ArrayList<>();

    static String label(JSONObject obj,String key,boolean en){
        JSONObject text=obj.optJSONObject(key);
        if(text==null)return obj.optString(key,"");
        String lang=en?"en":"ru";
        return text.optString(lang,text.optString("ru"));
    }

    static final class Unit {
        final int index,chapter;
        final String id,source;
        private final JSONObject section,data,exercise;
        final JSONObject verify;
        Unit(int index,int chapter,JSONObject section,JSONObject row)throws JSONException{
            this.index=index;this.chapter=chapter;
            this.section=section;data=row;
            id=row.getString("id");source=row.optString("source","");
            exercise=row.optJSONObject("exercise");
            verify=row.optJSONObject("verify");
        }
        String chapter(boolean en){return label(section,"title",en);}
        String text(String key,boolean en){return label(data,key,en);}
        String title(boolean en){return text("title",en);}
        boolean playable(){return exercise!=null;}
        String practice()throws JSONException{
            JSONObject entry=new JSONObject(exercise.toString());
            for(boolean en:new boolean[]{false,true}){
                String suffix=en?"En":"";
                entry.put("stage"+suffix,chapter(en));
                entry.put("title"+suffix,label(exercise,"title",en));
                entry.put("hint"+suffix,label(exercise,"hint",en));
            }
            return entry.toString();
        }
        String search(boolean en){
            return normalized(chapter(en)+" "+title(en)+" "+text("setup",en)+" "+
                    text("action",en)+" "+text("check",en)+" "+source);
        }
    }
    static String normalized(String s){
        return s.trim().toLowerCase(Locale.ROOT).replace('ё','е').replace('‑','-');
    }

    SloopCourse(InputStream in)throws Exception{
        JSONObject input=new JSONObject(new String(LessonIO.read(in,2<<20),StandardCharsets.UTF_8));
        if(input.getInt("version")!=1)throw new JSONException("version");
        JSONArray list=input.getJSONArray("chapters");
        Set<String> ids=new HashSet<>();
        for(int i=0;i<list.length();i++){
            JSONObject section=list.getJSONObject(i);
            JSONArray rows=section.getJSONArray("lessons");
            int chapter=chapters.size();
            for(int j=0;j<rows.length();j++){
                Unit item=new Unit(units.size(),chapter,section,rows.getJSONObject(j));
                if(item.id.isEmpty() || !ids.add(item.id))throw new JSONException("id");
                if(j==0)chapters.add(item);
                units.add(item);
            }
        }
        if(units.isEmpty())throw new JSONException("empty");
    }
    Unit find(String id){
        for(Unit item:units)if(item.id.equals(id))return item;
        return null;
    }
}
