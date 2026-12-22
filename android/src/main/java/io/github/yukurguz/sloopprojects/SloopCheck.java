// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.util.Iterator;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Read-only OP17 lesson checks, paired with fw/course.inc.
 * "track" selects the page (zero-based panel row or 255). A global
 * condition on "track" uses the selected row as displayed, 1 through 5.
 * All eq, min and max predicates must hold in the same reply. A "grid"
 * adds a second page for exact step-entry lessons. Each string lists
 * white keys 1 through 7 (drums 1 through 8) on that step, with
 * "" marking a rest. 0xff is reserved for extra notes. */
final class SloopCheck {
    private SloopCheck() {}

    private static final String[] ENGINES={"ANALOG","DRUMS","DIGITAL","LOFI","PHASE","WHEEL","NOISE",
            "VOICE","TRIO","PHYS","FM6","SAMPLE","GRAIN","SLICE"};
    private static final String[] DIVS={"1/32","16T","1/16","8T","1/8","4T","1/4","1/2","1BAR","2BAR"};
    private static final String[] RATES={"AUTO","44.1k","48k"};
    private static final class Field {
        final String key, ru, en;
        final int offset, low, high;
        Field(String key, int offset, int low, int high, String ru, String en) {
            this.key=key;
            this.offset=offset;
            this.low=low;
            this.high=high;
            this.ru=ru;
            this.en=en;
        }

        int read(byte[] wire) throws JSONException {
            int v=wire[offset]&255;
            if(high>255) v|=(wire[offset+1]&255)<<8;
            if(offset==6) { // Only the per-track page has a field at byte 6.
                if(v>3) throw new JSONException("OP17 flags");
                v=key.equals("mute") ? v&1 : v>>1;
            }
            if(v<low || v>high) throw new JSONException("OP17 "+key);
            return v;
        }

        String value(int v) {
            switch(key) {
                case "engine": return ENGINES[v];
                case "div": return DIVS[v];
                case "usbRate": return RATES[v];
                case "usbFull": return v==1 ? "FULL" : "MASTER";
                default:
                    if(high==1) return v==1 ? "ON" : "OFF";
                    return high==100 ? v+"%" : Integer.toString(v);
            }
        }
    }

    private static final Field[] GLOBAL={
        new Field("playing",1,0,1,"Воспроизведение","Playback"),
        new Field("bpm",2,30,300,"BPM","BPM"),
        new Field("swing",4,0,100,"SWING","SWING"),
        new Field("songBars",5,0,65535,"Такты SONG","Song bars"),
        new Field("songLines",7,0,96,"Строки SONG","Song lines"),
        new Field("songPlay",8,0,1,"SONG","SONG"),
        new Field("songRec",9,0,1,"SONG REC","SONG REC"),
        new Field("arp",10,0,1,"ARP","ARP"),
        new Field("track",11,1,5,"Дорожка","Track"),
        new Field("recording",12,0,1,"REC","REC"),
        new Field("usbFull",13,0,1,"USB AUDIO","USB AUDIO"),
        new Field("usbRate",14,0,2,"USB RATE","USB RATE"),
        new Field("tracks",15,0,5,"Дорожки с нотами","Tracks with notes"),
        new Field("switchNow",16,0,1,"Смена по длине","Change at pattern end")
    };
    private static final Field[] TRACK={
        new Field("notes",1,0,128,"Ноты","Notes"),
        new Field("locks",2,0,32,"Блокировки","Locks"),
        new Field("steps",3,1,128,"Шаги","Steps"),
        new Field("pattern",4,1,8,"Паттерн","Pattern"),
        new Field("engine",5,0,ENGINES.length-1,"Движок","Engine"),
        new Field("mute",6,0,1,"MUTE","MUTE"),
        new Field("arp",6,0,1,"ARP","ARP"),
        new Field("swing",7,0,100,"SWING","SWING"),
        new Field("quant",8,0,100,"QUANT","QUANT"),
        new Field("div",9,0,DIVS.length-1,"DIV","DIV"),
        new Field("velocityMin",10,0,127,"Мин. VEL","Min VEL"),
        new Field("velocityMax",11,0,127,"Макс. VEL","Max VEL"),
        new Field("level",12,0,100,"LEVEL","LEVEL"),
        new Field("pan",13,0,100,"PAN","PAN"),
        new Field("chorus",14,0,100,"CHO","CHO"),
        new Field("delay",15,0,100,"DLY","DLY"),
        new Field("reverb",16,0,100,"REV","REV")
    };

    private static int integer(JSONObject object,String key,int low,int high) throws JSONException {
        Object n=object.get(key);
        if(n instanceof Integer || n instanceof Long) {
            long v=((Number)n).longValue();
            if(v>=low && v<=high) return (int)v;
        }
        throw new JSONException("OP17 "+key);
    }

    static int track(JSONObject verify) throws JSONException {
        int page=integer(verify,"track",0,255);
        if(page>4 && page!=255) throw new JSONException("OP17 track");
        if(verify.has("grid")) {
            int size=verify.getJSONArray("grid").length();
            if(page==255 || size<1 || size>16) throw new JSONException("OP17 grid");
            return page|128;
        }
        return page;
    }

    static boolean test(JSONObject verify,byte[] wire) throws JSONException {
        return evaluate(verify,wire,null,false);
    }

    static String detail(JSONObject verify,byte[] wire,boolean ru) throws JSONException {
        StringBuilder description=new StringBuilder();
        evaluate(verify,wire,description,ru);
        return description.toString();
    }

    private static int mask(JSONArray grid,int step,boolean drum) throws JSONException {
        Object value=grid.get(step);
        if(!(value instanceof String)) throw new JSONException("OP17 step");
        String keys=(String)value;
        int result=0;
        for(int i=0;i<keys.length();i++) {
            int n=keys.charAt(i)-'1';
            if(n<0 || n>(drum?7:6) || (result&(1<<n))!=0) throw new JSONException("OP17 key");
            result|=1<<n;
        }
        if(result==255) throw new JSONException("OP17 chord");
        return result;
    }

    private static String keys(int mask,boolean ru) {
        if(mask==0) return ru?"пауза":"rest";
        if(mask==255) return ru?"лишняя нота":"extra note";
        StringBuilder keys=new StringBuilder();
        for(int i=0;i<8;i++) if((mask&(1<<i))!=0) {
            if(keys.length()>0) keys.append('+');
            keys.append(i+1);
        }
        return keys.toString();
    }

    private static boolean checkGrid(JSONArray grid,byte[] wire,StringBuilder out,boolean ru) throws JSONException {
        int row=wire[0]&255;
        boolean drum=wire[5]==1;
        int header=128|(drum?64:0)|((wire[4]-1)<<3)|row;
        if((wire[17]&255)!=header) throw new JSONException("OP17 pattern changed");
        int first=-1, attacks=0;
        for(int i=0;i<16;i++) {
            int wanted=i<grid.length() ? mask(grid,i,row==4) : 0;
            int got=wire[18+i]&255;
            if(first<0 && got!=wanted) first=i;
            attacks+=Integer.bitCount(got);
        }
        int steps=wire[3]&255;
        boolean instrument=drum==(row==4) && wire[5]!=13; // Slice triggers are not keyboard pitches.
        boolean ok=steps==grid.length() && instrument && first<0 && attacks==(wire[1]&255);
        if(out!=null) {
            out.append(" · ");
            if(!instrument) out.append(row==4 ? "DRUMS" : ru?"Нужна мелодическая дорожка":"Use a melodic track");
            else if(steps!=grid.length()) out.append("STEPS ").append(steps).append(" → ").append(grid.length());
            else if(first>=0) {
                int wanted=first<grid.length() ? mask(grid,first,row==4) : 0;
                out.append(ru?"Шаг ":"Step ").append(first+1).append(" · ")
                        .append(keys(wire[18+first]&255,ru)).append(" → ").append(keys(wanted,ru));
            } else if(!ok) out.append(ru?"Сетка изменилась. Проверь ещё раз.":"Grid changed. Check again.");
            else out.append(ru?"Рисунок совпал":"Grid matches");
        }
        return ok;
    }

    private static boolean evaluate(JSONObject verify,byte[] wire,StringBuilder out,boolean ru) throws JSONException {
        int selector=track(verify);
        boolean grid=verify.has("grid");
        int page=grid ? selector&127 : selector;
        if(wire==null || wire.length!=(grid?34:17) || (wire[0]&255)!=page)
            throw new JSONException("OP17 reply");
        Field[] schema=page==255 ? GLOBAL : TRACK;
        for(Field f:schema) f.read(wire); // Reject malformed snapshots, including unused fields.
        JSONObject eq=verify.optJSONObject("eq"), min=verify.optJSONObject("min"), max=verify.optJSONObject("max");
        int count=0;
        for(Iterator<String> it=verify.keys();it.hasNext();) {
            String key=it.next();
            if(key.equals("track") || key.equals("grid")) continue;
            if(!key.equals("eq") && !key.equals("min") && !key.equals("max"))
                throw new JSONException("OP17 "+key);
            count+=verify.getJSONObject(key).length();
        }
        if(count==0) throw new JSONException("OP17 empty");
        boolean pass=true;
        for(Field f:schema) {
            boolean exact=eq!=null && eq.has(f.key);
            boolean lower=min!=null && min.has(f.key);
            boolean upper=max!=null && max.has(f.key);
            if(!exact && !lower && !upper) continue;
            if(exact && (lower || upper)) throw new JSONException("OP17 duplicate "+f.key);
            count-=(exact?1:0)+(lower?1:0)+(upper?1:0);
            int lo=exact ? integer(eq,f.key,f.low,f.high) : lower ? integer(min,f.key,f.low,f.high) : f.low;
            int hi=exact ? lo : upper ? integer(max,f.key,f.low,f.high) : f.high;
            if(lo>hi) throw new JSONException("OP17 range "+f.key);
            int v=f.read(wire);
            boolean ok=v>=lo && v<=hi;
            pass&=ok;
            if(out!=null) {
                if(out.length()>0) out.append(" · ");
                out.append(ru?f.ru:f.en).append(' ').append(f.value(v));
                if(!ok) {
                    out.append(ru?" (нужно ":" (target ");
                    if(lo==hi) out.append(f.value(lo));
                    else if(lower && upper) out.append(f.value(lo)).append('–').append(f.value(hi));
                    else if(lower) out.append("≥ ").append(f.value(lo));
                    else out.append("≤ ").append(f.value(hi));
                    out.append(')');
                }
            }
        }
        if(count!=0) throw new JSONException("OP17 unknown field");
        if(grid) pass&=checkGrid(verify.getJSONArray("grid"),wire,out,ru);
        return pass;
    }
}
