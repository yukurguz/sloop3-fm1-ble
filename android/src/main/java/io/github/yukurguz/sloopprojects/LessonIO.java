// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.res.AssetManager;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

final class LessonIO {
    private static String field(JSONObject obj,String key,boolean en)throws JSONException{
        return en?obj.optString(key+"En",obj.getString(key)):obj.getString(key);
    }
    static Lesson from(JSONObject o,boolean en)throws JSONException{
        JSONArray data=o.getJSONArray("steps");
        if(data.length()==0 || data.length()>4096)throw new JSONException("steps");
        int[][] steps=new int[data.length()][];
        int bpm=o.getInt("bpm");
        if(bpm<1 || bpm>400)throw new JSONException("tempo");
        int rhythm=o.has("rhythm")?o.getInt("rhythm"):0;
        if(rhythm<0 || rhythm>64)throw new JSONException("rhythm");
        int bassSteps=-1;
        if(o.has("bassSteps")){
            Object value=o.get("bassSteps");
            if(!(value instanceof Integer) && !(value instanceof Long))
                throw new JSONException("bassSteps");
            long bits=((Number)value).longValue();
            if(bits<0 || bits>Integer.MAX_VALUE || (bits>>>Math.min(31,steps.length))!=0)
                throw new JSONException("bassSteps");
            bassSteps=(int)bits;
        }
        int last=0;
        for(int i=0;i<steps.length;i++){
            JSONArray a=data.getJSONArray(i);
            int mask=a.getInt(0),dur=a.getInt(1),hold=a.optInt(2,0);
            if(mask<=0 || mask>=(1<<27) || dur<1 || dur>30000 || hold==mask ||
                    (hold&last&mask)!=hold || (a.length()>3 && (a.getInt(3)<=0 || a.getInt(3)>dur)))
                throw new JSONException("step "+i);
            steps[i]=a.length()>3?new int[]{mask,dur,hold,a.getInt(3)}:new int[]{mask,dur,hold};
            last=mask;
        }
        return new Lesson(o.getString("id"),field(o,"stage",en),field(o,"title",en),field(o,"hint",en),
                o.getString("kind"),bpm,steps,bassSteps,rhythm);
    }
    static byte[] read(InputStream stream,int max)throws IOException{
        if(stream==null)throw new IOException("Не удалось открыть файл.");
        try(InputStream in=stream;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];
            int n;
            while((n=in.read(buf))>=0){
                if(n>max-out.size())throw new IOException("Слишком большой файл.");
                out.write(buf,0,n);
            }
            return out.toByteArray();
        }
    }
    static List<Lesson> course(AssetManager assets,boolean en)throws IOException,JSONException{
        List<Lesson> rows=new ArrayList<>();
        try{
            JSONArray a=new JSONArray(new String(read(assets.open("lessons.json"),8<<20),StandardCharsets.UTF_8));
            for(int i=0;i<a.length();i++)rows.add(from(a.getJSONObject(i),en));
            if(rows.isEmpty())throw new JSONException("empty course");
        }catch(FileNotFoundException absent){
            // Self-contained exercises for builds without a local SMK pack.
            rows.add(new Lesson("start/1","FM-1",en?"Three notes":"Три ноты",
                    en?"Play C, D, E and return.":"Сыграй до, ре, ми и вернись назад.","notes",100,
                    new int[][]{{128,600,0},{512,600,0},{2048,600,0},{512,600,0},{128,600,0}}));
            rows.add(new Lesson("start/2","FM-1",en?"Two triads":"Два трезвучия",
                    en?"Play C and F major.":"Сыграй до мажор и фа мажор.","chords",90,
                    new int[][]{{(1<<7)|(1<<11)|(1<<14),1333,0},{(1<<12)|(1<<16)|(1<<19),1333,0}}));
            rows.add(new Lesson("start/3","FM-1",en?"Kick and snare":"Бочка и малый",
                    en?"Alternate the two white pads.":"Чередуй два белых пэда.","drums",100,
                    new int[][]{{1,600,0},{16,600,0},{1,600,0},{16,600,0}}));
        }
        return rows;
    }
}
