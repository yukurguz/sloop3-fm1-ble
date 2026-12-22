// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Pure lesson logic. The seed survives recreation, so a new set only
 * replaces an unfinished one when the musician explicitly asks for it. */
final class MissionPlan {
    final String action;
    final JSONArray checks;
    final ArrayList<Integer> draw=new ArrayList<>();
    final boolean dynamic;
    static String field(JSONObject row,String key,boolean en){
        return en?row.optString(key+"En",row.optString(key)):row.optString(key);
    }
    MissionPlan(JSONObject row,long seed,boolean en) throws JSONException {
        StringBuilder text=new StringBuilder(field(row,"action",en));
        JSONArray fixed=row.optJSONArray("checks");
        checks=new JSONArray();
        if(fixed!=null)for(int i=0;i<fixed.length();i++)checks.put(fixed.getJSONObject(i));
        JSONObject drill=row.optJSONObject("drill");
        dynamic=drill!=null;
        if(dynamic){
            Random random=new Random(seed);
            JSONArray pool=drill.getJSONArray("pool");
            int count=drill.getInt("take"),low=0,high=0;
            for(int i=0;i<count;i++){
                ArrayList<Integer> candidates=new ArrayList<>();
                for(int j=0;j<pool.length();j++){
                    JSONObject item=pool.getJSONObject(j);
                    if(item.has("lo")?item.getInt("lo")>high+2 || item.getInt("hi")<low-2:!draw.contains(j))
                        candidates.add(j);
                }
                if(candidates.isEmpty())throw new JSONException("No drill candidates");
                int choice=candidates.get(random.nextInt(candidates.size()));
                draw.add(choice);
                JSONObject task=pool.getJSONObject(choice);
                text.append(i==0?"\n\n":"\n").append(i+1).append(". ").append(field(task,"action",en));
                if(task.has("lo")){
                    low=task.getInt("lo");high=task.getInt("hi");
                    text.append(" · ").append(low).append("–").append(high).append(" BPM");
                }
                if(task.has("check"))checks.put(task.getJSONObject("check"));
            }
        }
        action=text.toString();
    }

    static int selected(byte[] global) throws JSONException {
        // Reuse OP17 page validation even when only the selector is needed.
        JSONObject selector=new JSONObject().put("track",255).put("min",new JSONObject().put("track",1));
        if(!SloopCheck.test(selector,global))throw new JSONException("Selected track");
        return (global[11]&255)-1;
    }
    static JSONObject resolve(JSONObject step,int selected) throws JSONException {
        int page=step.getInt("track");
        JSONObject result=new JSONObject().put("track",page<0?selected:page);
        for(String key:new String[]{"eq","min","max","grid"})if(step.has(key))result.put(key,step.get(key));
        SloopCheck.track(result);
        return result;
    }
    static boolean compatible(JSONObject step,int row,int used){
        if(step.optInt("track",-2)!=-1)return true;
        if(row<0||row>4||row==4&&step.has("grid"))return false;
        // Steps that build layers need separate tracks. Ordinary A/B moves
        // should be on the same source throughout the sequence.
        if(step.optBoolean("different"))return row<4&&(used&(1<<row))==0;
        return used==0 || (used&(1<<row))!=0;
    }
    static boolean matches(JSONObject step,JSONObject rule,byte[] reply) throws JSONException {
        return SloopCheck.test(rule,reply) && (!step.optBoolean("spread") ||
                (reply[10]&255)<(reply[11]&255));
    }
    private static final String[] ENGINES={"ANALOG","DRUMS","DIGITAL","LOFI","PHASE","WHEEL","NOISE",
            "VOICE","TRIO","PHYS","FM6","SAMPLE","GRAIN","SLICE"};
    private static String label(String key,boolean en){
        switch(key){
            case "playing":return "PLAY";
            case "bpm":return "BPM";
            case "songBars":return "SONG · BARS";
            case "songLines":return "SONG · LINES";
            case "songPlay":return "SONG";
            case "songRec":return "SONG REC";
            case "recording":return "REC";
            case "steps":return "LEN";
            case "swing":return "SWG";
            case "pattern":return "PAT";
            case "delay":return "DLY";
            case "reverb":return "REV";
            case "chorus":return "CHO";
            case "track":return en?"Track":"Дорожка";
            case "tracks":return en?"Tracks with notes":"Дорожек с нотами";
            case "notes":return en?"Notes":"Нот";
            case "locks":return "LOCK";
            case "engine":return "";
            default:return key.toUpperCase(java.util.Locale.ROOT);
        }
    }
    private static String value(String key,int v){
        switch(key){
            case "div":return v==2?"1/16":v==3?"8T":""+v;
            case "engine":return v>=0&&v<ENGINES.length?ENGINES[v]:"?";
            case "recording":case "playing":case "mute":case "arp":case "songPlay":case "songRec":
                return v==1?"ON":"OFF";
            default:return ""+v;
        }
    }
    static String target(JSONObject step,boolean en){
        int row=step.optInt("track");
        ArrayList<String> labels=new ArrayList<>();
        if(row<0)labels.add(step.optBoolean("different")?(en?"Another track":"Другая дорожка"):
                (en?"Selected track":"Выбранная дорожка"));
        else if(row!=255)labels.add((en?"Track ":"Дорожка ")+(row+1));
        for(String op:new String[]{"eq","min","max"}){
            JSONObject fields=step.optJSONObject(op);
            if(fields==null)continue;
            for(Iterator<String> it=fields.keys();it.hasNext();){
                String key=it.next();
                String sign=op.equals("min")?" ≥ ":op.equals("max")?" ≤ ":" ";
                labels.add((label(key,en)+sign+value(key,fields.optInt(key))).trim());
            }
        }
        if(step.has("grid"))labels.add(en?"Exact pattern":"Рисунок по шагам");
        if(step.optBoolean("spread"))labels.add(en?"Different velocities":"Разная сила нот");
        return String.join(" · ",labels);
    }
}
