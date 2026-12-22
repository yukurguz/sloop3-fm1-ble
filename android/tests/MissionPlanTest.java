// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.regex.Pattern;

public final class MissionPlanTest {
    private static int assertions;
    private static void expect(boolean ok,String id){
        assertions++;
        if(!ok)throw new AssertionError(id);
    }
    private static final Pattern CYR=Pattern.compile("[а-яё]",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    private static final String[] TRACK={"track","notes","locks","steps","pattern","engine","flags","swing","quant","div",
            "velocityMin","velocityMax","level","pan","chorus","delay","reverb"};
    private static final String[] GLOBAL={"id","playing","bpm","-","swing","songBars","-","songLines","songPlay",
            "songRec","arp","track","recording","usbFull","usbRate","tracks","switchNow"};
    private static void set(byte[] wire,String field,int value){
        if(field.equals("arp")||field.equals("mute")){
            int bit=field.equals("arp")?2:1;
            wire[6]=(byte)((wire[6]&~bit)|(value==1?bit:0));return;
        }
        int offset=Arrays.asList(wire[0]==-1?GLOBAL:TRACK).indexOf(field);
        if(offset<1)throw new AssertionError(field);
        wire[offset]=(byte)value;
        if(field.equals("bpm")||field.equals("songBars"))wire[offset+1]=(byte)(value>>8);
    }
    private static byte[] fixture(JSONObject rule) throws Exception {
        int page=rule.getInt("track");
        byte[] wire=new byte[rule.has("grid")?34:17];
        wire[0]=(byte)page;
        if(page==255){
            wire[2]=120;wire[11]=1;
        }else{
            wire[3]=16;wire[4]=1;wire[5]=(byte)(page==4?1:0);wire[10]=75;wire[11]=108;
        }
        for(String op:new String[]{"eq","min"}){
            JSONObject fields=rule.getJSONObject(op);
            for(Iterator<String> it=fields.keys();it.hasNext();){
                String name=it.next();set(wire,name,fields.getInt(name));
            }
        }
        if(rule.has("grid")){
            JSONArray grid=rule.getJSONArray("grid");
            wire[17]=(byte)(0x80|(page==4?64:0)|page);
            for(int i=0;i<grid.length();i++){
                for(char key:grid.getString(i).toCharArray()){
                    wire[18+i]|=(byte)(1<<(key-'1'));wire[1]++;
                }
            }
        }
        return wire;
    }
    static void challenge(String id,JSONObject step,int row) throws Exception {
        JSONObject rule=MissionPlan.resolve(step,row);
        byte[] wire=fixture(rule);
        expect(MissionPlan.matches(step,rule,wire),id+" success "+rule);
        expect(SloopCheck.detail(rule,wire,false).length()>0,id+" EN");
        expect(SloopCheck.detail(rule,wire,true).length()>0,id+" RU");
        for(String op:new String[]{"eq","min","max"}){
            JSONObject fields=rule.getJSONObject(op);
            for(Iterator<String> it=fields.keys();it.hasNext();){
                String name=it.next();
                int value=fields.getInt(name);
                byte[] wrong=wire.clone();
                set(wrong,name,op.equals("max")||value==0||value==1&&
                        Arrays.asList("track","steps","pattern").contains(name)?value+1:value-1);
                if(wrong.length==34 && name.equals("engine"))wrong[17]=(byte)(128|(wrong[5]==1?64:0)|row);
                expect(!MissionPlan.matches(step,rule,wrong),id+" "+name+" accepted wrong value");
                if(op.equals("max")){
                    set(wrong,name,value);
                    expect(MissionPlan.matches(step,rule,wrong),id+" upper bound");
                }
            }
        }
        if(step.optBoolean("spread")){
            wire[10]=wire[11];
            expect(!MissionPlan.matches(step,rule,wire),id+" same velocity");
        }
        if(rule.has("grid")){
            for(int i=0;i<16;i++){
                byte[] wrong=wire.clone();wrong[18+i]^=1;
                expect(!MissionPlan.matches(step,rule,wrong),id+" wrong step "+i);
            }
            wire[17]^=8;
            try{MissionPlan.matches(step,rule,wire);throw new AssertionError("Stale pattern");}
            catch(JSONException expected){assertions++;}
        }
    }
    private static void drills(JSONObject m) throws Exception {
        JSONObject type=m.getJSONObject("drill");
        String id=m.getString("id");
        int take=id.endsWith("11")?6:id.endsWith("12")?3:5;
        int size=take==6?14:take==3?7:12;
        Set<Integer> reached=new HashSet<>();
        Set<String> sequences=new HashSet<>();
        for(int seed=1;seed<=1000;seed++){
            MissionPlan a=new MissionPlan(m,seed,false);
            MissionPlan b=new MissionPlan(m,seed,true);
            expect(a.draw.equals(b.draw),id+" restart");
            expect(a.draw.size()==take,id+" task count");
            sequences.add(a.draw.toString());reached.addAll(a.draw);
            expect(!CYR.matcher(b.action).find(),id+" EN leaked Russian");
            if(take!=5)expect(new HashSet<>(a.draw).size()==take,id+" repeated task");
            else{
                int lo=0,hi=0;
                expect(a.checks.length()==5,id+" five BPM checks");
                for(int n:a.draw){
                    JSONObject task=type.getJSONArray("pool").getJSONObject(n);
                    int l=task.getInt("lo"),h=task.getInt("hi");
                    expect(l>hi+2||h<lo-2,id+" overlapping BPM");
                    lo=l;hi=h;
                }
            }
        }
        expect(reached.size()==size,id+" unreachable tasks");
        expect(sequences.size()>120,id+" poor variability");
        System.out.println(id+" · 1000 seeds · "+sequences.size()+" unique sets · "+reached.size()+" tasks");
        JSONArray pool=type.getJSONArray("pool");
        for(int i=0;i<pool.length();i++){
            JSONObject obj=pool.getJSONObject(i);
            if(obj.has("check")){
                JSONObject step=obj.getJSONObject("check");
                challenge(id,step,step.getInt("track")==255?255:0);
            }
        }
    }
    public static void main(String[] args) throws Exception {
        JSONObject root=new JSONObject(Files.readString(Paths.get(args[0])));
        JSONArray rows=root.getJSONArray("missions");
        Set<String> all=new HashSet<>(),exIds=new HashSet<>();
        int exercises=0,notes=0,drums=0,fixed=0,play=0,both=0,manual=0,grids=0,checks=0,dynamic=0;
        for(int i=0;i<rows.length();i++){
            JSONObject m=rows.getJSONObject(i);
            String id=m.getString("id");
            expect(all.add(id),id);
            for(String key:new String[]{"setup","title","section","action","check","notice"}){
                if(key.equals("notice")&&m.optString(key).isEmpty())continue;
                String ru=MissionPlan.field(m,key,false),en=MissionPlan.field(m,key,true);
                expect(!ru.isBlank()&&!en.isBlank()&&!CYR.matcher(en).find(),id+" "+key);
            }
            JSONArray list=m.getJSONArray("exercises");
            for(int j=0;j<list.length();j++){
                JSONObject ex=list.getJSONObject(j);
                expect(ex.getString("id").startsWith("mission-")&&exIds.add(ex.getString("id")),id+" id");
                for(String key:new String[]{"stage","title","hint"})
                    expect(!CYR.matcher(MissionPlan.field(ex,key,true)).find(),id+" ex translation");
                JSONArray steps=ex.getJSONArray("steps");
                expect(steps.length()>0,id);
                for(int k=0;k<steps.length();k++){
                    JSONArray event=steps.getJSONArray(k);int mask=event.getInt(0);
                    expect(mask>0&&mask<(1<<27)&&event.getInt(1)>0,id+" playable");
                }
                exercises++;
                notes+=steps.length();
                if(ex.getString("kind").equals("drums"))drums+=steps.length();
            }
            if(id.equals("start/0"))expect(list.length()==2,id+" two keyboard parts");
            MissionPlan plan=new MissionPlan(m,23,false);
            if(plan.dynamic){dynamic++;drills(m);}
            JSONArray staticRules=m.getJSONArray("checks");
            if(list.length()>0)play++;
            if(staticRules.length()>0){fixed++;if(list.length()>0)both++;}
            if(!plan.dynamic&&list.length()+staticRules.length()==0)manual++;
            int used=0;
            for(int n=0;n<staticRules.length();n++){
                JSONObject step=staticRules.getJSONObject(n);
                checks++;
                if(step.has("grid"))grids++;
                int row=step.getInt("track");
                if(row<0){
                    row=0;
                    if(step.optBoolean("different")){
                        expect(!MissionPlan.compatible(step,0,used),id+" layer reuse");
                        row=Integer.bitCount(used);
                    }
                    expect(MissionPlan.compatible(step,row,used),id+" routing");
                    if(step.has("grid"))expect(!MissionPlan.compatible(step,4,used),id+" drum conflict");
                    used|=1<<row;
                }
                challenge(id,step,row);
                expect(!CYR.matcher(MissionPlan.target(step,true)).find(),id+" translated target");
            }
        }
        for(int row=1;row<=5;row++){
            byte[] page=new byte[17];page[0]=-1;page[2]=92;page[11]=(byte)row;
            expect(MissionPlan.selected(page)==row-1,"selector");
            page[11]=0;
            try{MissionPlan.selected(page);throw new AssertionError("Accepted invalid track");}
            catch(JSONException expected){assertions++;}
        }
        expect(all.size()==353&&exercises==197&&notes==575&&drums==22&&play==182&&dynamic==3,"totals");
        System.out.println(rows.length()+" missions · "+exercises+" exercises · "+notes+" events incl. "+drums+" drums");
        System.out.println(fixed+" fixed OP17 · "+checks+" states · "+grids+" exact grids · "+both+" OP17 + keys");
        System.out.println(manual+" manual only (excluding dynamic) · "+dynamic+" generated pools");
        System.out.println("PASS · "+assertions+" assertions");
    }
}
