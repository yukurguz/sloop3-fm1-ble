// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Iterator;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** JDK 17 with Android org.json. First argument is the output of
 * ble/tests/course_check.c. Second argument is sloop-course.json. */
public final class SloopCheckTest {
    private static int tests;
    private static final int GRID_OFFSET=129*6*17, GRID_END=GRID_OFFSET+10*34;
    private static final int[] PANEL={0,1,2,4,3};
    private static final int[] ENGINE={2,0,7,1,8};

    private static void check(boolean ok) {
        if(!ok) throw new AssertionError("OP17 check "+tests);
        tests++;
    }
    private static void invalid(JSONObject verify,byte[] reply) throws Exception {
        try {
            SloopCheck.test(verify,reply);
            throw new AssertionError("Accepted "+verify+" "+Arrays.toString(reply));
        } catch(JSONException expected) { tests++; }
    }
    private static boolean flag(int n) { return n%15!=0; } // arp on except AM_OFF
    private static int bool(boolean value) { return value ? 1 : 0; }
    private static JSONObject equal(int page,JSONObject eq) throws Exception {
        return new JSONObject().put("track",page).put("eq",eq);
    }

    private static void vector(int n,int page,byte[] reply) throws Exception {
        JSONObject eq=new JSONObject();
        if(page==255) {
            eq.put("playing",n%2).put("bpm",300-n).put("swing",n%101).put("songBars",384+n)
                    .put("songLines",1+n%96).put("songPlay",bool(n%3==1)).put("songRec",bool(n%3==2))
                    .put("arp",bool(flag(n)&&n%5!=4)).put("track",n%5+1).put("recording",bool(n%4==3))
                    .put("usbFull",n%2).put("usbRate",n%3).put("tracks",Math.min(n,5))
                    .put("switchNow",bool(n%3==0));
        } else {
            int t=PANEL[page], notes=Math.max(0,n-t);
            eq.put("notes",notes).put("locks",n%33).put("steps",1+(n+t)%128).put("pattern",1+(n+t)%8)
                    .put("engine",ENGINE[t]).put("mute",(n+t)%2).put("arp",bool(flag(n)&&page!=4))
                    .put("swing",3*t).put("quant",100-10*t).put("div",(n+t)%10)
                    .put("velocityMin",notes>0?70:0).put("velocityMax",notes>1?127:notes>0?70:0)
                    .put("level",88).put("pan",50).put("chorus",13).put("delay",25).put("reverb",75);
        }
        JSONObject verify=equal(page,eq);
        byte[] original=reply.clone();
        String rules=verify.toString();
        check(SloopCheck.track(verify)==page);
        check(SloopCheck.test(verify,reply));
        check(!SloopCheck.detail(verify,reply,true).contains("нужно"));
        check(!SloopCheck.detail(verify,reply,false).contains("target"));
        for(Iterator<String> it=eq.keys();it.hasNext();) {
            String field=it.next();
            int value=eq.getInt(field);
            JSONObject bound=new JSONObject().put(field,value);
            JSONObject range=new JSONObject().put("track",page).put("min",bound).put("max",bound);
            check(SloopCheck.test(range,reply));
            // Turn one true predicate at a time into a valid but false one.
            if(value==1 && (field.equals("pattern") || field.equals("steps") || field.equals("track")))
                eq.put(field,2);
            else eq.put(field,value==0?1:value-1);
            check(!SloopCheck.test(verify,reply));
            check(SloopCheck.detail(verify,reply,true).contains("нужно"));
            check(SloopCheck.detail(verify,reply,false).contains("target"));
            eq.put(field,value);
        }
        check(Arrays.equals(reply,original));
        check(verify.toString().equals(rules));
        for(int size=0;size<17;size++) invalid(verify,Arrays.copyOf(reply,size));
        invalid(verify,new byte[18]);
        invalid(verify,null);
        reply[0]++;
        invalid(verify,reply);
    }

    private static void malformed(byte[] reply) throws Exception {
        for(int i=-1;i<=256;i++) if(i<0 || i>4 && i!=255)
            invalid(equal(i,new JSONObject().put("notes",0)),reply);
        for(String rule:new String[]{
            "{}", "{track:0}", "{track:0,eq:{}}", "{track:0,eq:null}",
            "{track:0,max:{notes:'1'}}", "{track:0,min:{notes:-1}}", "{track:0,min:{notes:1.4}}",
            "{track:0,max:{notes:129}}", "{track:0,min:{engine:14}}", "{track:0,eq:{mute:2}}",
            "{track:0,eq:{notes:0},opt:{notes:0}}", "{track:0,eq:{notes:0,wrong:0}}",
            "{track:0,eq:{notes:0},min:{notes:0}}", "{track:0,min:{notes:2},max:{notes:1}}",
            "{track:0,eq:{playing:0}}", "{track:true,eq:{notes:0}}", "{track:'0',eq:{notes:0}}"
        }) invalid(new JSONObject(rule), reply);
        JSONObject zero=equal(0,new JSONObject().put("notes",0));
        check(SloopCheck.test(zero,reply));
        for(int i=1;i<17;i++) {
            byte[] broken=reply.clone();
            broken[i]=(byte)255;
            invalid(zero,broken);
        }
    }

    private static void worksheet(JSONObject rule, String id, byte[] data) throws Exception {
        int selector=SloopCheck.track(rule);
        byte[] good=null;
        for(int at=GRID_OFFSET;at<GRID_END;at+=34) {
            byte[] example=Arrays.copyOfRange(data,at,at+34);
            if((example[0]&255)!=(selector&127)) continue;
            if(SloopCheck.test(rule,example)) good=example;
        }
        if(good==null) throw new AssertionError("No actual passing sequencer example for "+id);
        check(SloopCheck.detail(rule,good,true).contains("Рисунок совпал"));
        check(SloopCheck.detail(rule,good,false).contains("Grid matches"));
        for(int size=0;size<34;size++) invalid(rule,Arrays.copyOf(good,size));
        for(int bit=0;bit<8;bit++) {
            byte[] changed=good.clone();
            changed[17]^=(byte)(1<<bit); // row, drum flag, or selected pattern changed
            invalid(rule,changed);
        }
        for(int step=0;step<rule.getJSONArray("grid").length();step++) {
            for(int bit=0;bit<8;bit++) {
                byte[] changed=good.clone();
                changed[18+step]^=(byte)(1<<bit); // extra/missing note including a black key
                check(!SloopCheck.test(rule,changed));
                check(SloopCheck.detail(rule,changed,true).contains("Шаг "+(step+1)+" ·"));
                check(SloopCheck.detail(rule,changed,false).contains("Step "+(step+1)+" ·"));
            }
            if(good[18+step]==0) continue;
            int bit=Integer.lowestOneBit(good[18+step]&255);
            int other=Integer.lowestOneBit(127&~good[18+step]);
            byte[] changed=good.clone();
            changed[18+step]^=(byte)(bit|other); // Same count, same step, wrong pitch or drum.
            check(!SloopCheck.test(rule,changed));
            changed=good.clone();
            changed[18+step]^=(byte)bit;
            changed[18+(step+1)%(changed[3]&255)]^=(byte)bit;
            check(!SloopCheck.test(rule,changed)); // Same pitches but wrong timing.
        }
        for(String grid:new String[]{"[]","[1]","['0']","['9']","['33']","['12345678']","[null]"}) {
            JSONObject bad=new JSONObject(rule.toString()).put("grid",new JSONArray(grid));
            invalid(bad,good);
        }
    }

    private static void course(Path path,byte[] data) throws Exception {
        JSONObject root=new JSONObject(Files.readString(path));
        JSONArray chapters=root.getJSONArray("chapters");
        int total=0, grids=0;
        for(int c=0;c<chapters.length();c++) {
            JSONArray lessons=chapters.getJSONObject(c).getJSONArray("lessons");
            for(int l=0;l<lessons.length();l++) {
                JSONObject lesson=lessons.getJSONObject(l);
                if(!lesson.has("verify")) continue;
                JSONObject rule=lesson.getJSONObject("verify");
                int page=SloopCheck.track(rule);
                if(rule.has("grid")) {
                    check(page>=128 && page<=132);
                    worksheet(rule,lesson.getString("id"),data);
                    ++grids;
                    ++total;
                    continue;
                }
                boolean matched=false, failed=false;
                for(int at=0;at<data.length;at+=17) {
                    if((data[at]&255)!=page) continue;
                    byte[] frame=Arrays.copyOfRange(data,at,at+17);
                    boolean pass=SloopCheck.test(rule,frame);
                    if(at>=GRID_OFFSET && pass) matched=true;
                    if(!pass) failed=true;
                    for(boolean ru:new boolean[]{true,false}) {
                        String message=SloopCheck.detail(rule,frame,ru);
                        check(!message.isEmpty());
                        check(pass!=message.contains(ru?"нужно":"target"));
                    }
                    frame[0]++;
                    invalid(rule,frame);
                }
                if(!matched || !failed)
                    throw new AssertionError("Missing positive or negative sequencer example for "+lesson.getString("id"));
                ++total;
            }
        }
        check(total>=38 && grids>=18);
        System.out.println("Course: "+total+" state checks using OP17, "+grids+" with step/pitch worksheets");
    }

    public static void main(String[] args) throws Exception {
        byte[] data=Files.readAllBytes(Path.of(args[0]));
        check(data.length==GRID_END+5*17);
        int p=0;
        for(int n=0;n<=128;n++) for(int page=-1;page<5;page++,p+=17)
            vector(n,page==-1?255:page,Arrays.copyOfRange(data,p,p+17));
        malformed(Arrays.copyOfRange(data,17,34));
        course(Path.of(args[1]),data);
        System.out.println("PASS OP17: "+tests+" assertions, "+data.length/17+" C replies, EN/RU and invalid inputs");
    }
}
