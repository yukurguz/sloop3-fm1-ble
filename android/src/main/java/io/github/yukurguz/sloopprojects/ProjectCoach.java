// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import org.json.JSONException;
import org.json.JSONArray;
import org.json.JSONObject;

/** One foreground OP17 scan. The order is the physical TRACKS order,
 * unlike the internal file layout. A scan never requests a note grid. */
final class ProjectCoach {
    static final int[] PARTS={4,0,1,2,3};
    private static final String[] LESSONS={"bass-grid","harmony-grid","arp-grid","bubble-line","kick"};

    static final class Jam {
        final String name;
        final int bpm,low,high;
        private String[] names;
        private final String[][] tips=new String[5][2];
        private final String[] links=new String[5];
        private int[] order=PARTS;
        static Jam style(JSONObject row,int bpm)throws JSONException{
            JSONArray range=row.getJSONArray("tempo");
            Jam j=new Jam("",bpm,range.getInt(0),range.getInt(1));
            JSONArray names=row.getJSONArray("name");
            j.names=new String[]{names.getString(0),names.getString(1)};
            JSONArray tracks=row.getJSONArray("tracks"),roles=row.getJSONArray("parts"),ideas=row.getJSONArray("tips");
            if(tracks.length()<1 || tracks.length()>5 || tracks.length()!=roles.length() ||
                    ideas.length()!=tracks.length())throw new JSONException("Jam layout");
            j.order=new int[tracks.length()];
            for(int i=0;i<tracks.length();i++){
                int k=tracks.getInt(i)-1;
                if(k<0 || k>=5 || j.links[k]!=null)throw new JSONException("Jam track");
                j.order[i]=k;
                switch(roles.getString(i)){
                    case "drums":j.links[k]="kick";break;
                    case "bass":j.links[k]="bass-grid";break;
                    case "chords":j.links[k]="harmony-grid";break;
                    case "melody":j.links[k]="bubble-line";break;
                    default:throw new JSONException("Jam role");
                }
                JSONArray tip=ideas.getJSONArray(i);
                j.tips[k][0]=tip.getString(0);j.tips[k][1]=tip.getString(1);
            }
            return j;
        }
        String styleName(boolean en){return names==null?name:names[en?1:0];}
        boolean styled(){return names!=null;}
        String lesson(int k){return styled()?links[k]:part(k);}
        String tip(int k,boolean en){return tips[k][en?1:0];}
        int first(){return order[0];}
        int index(String id){
            for(int k:order)if(id.equals(lesson(k)))return k;
            return -1;
        }
        Jam(String name,int bpm,int low,int high){
            this.name=name==null?"":name.trim();
            this.bpm=bpm>=30 && bpm<=300?bpm:0;
            boolean interval=low>=30 && low<=high && high<=300;
            this.low=interval?low:this.bpm;
            this.high=interval?high:this.bpm;
        }
        boolean outside(int tempo){return low!=0 && (tempo<low || tempo>high);}
        String target(){return low==0?"":(low==high?""+low:low+"–"+high)+" BPM";}
    }
    static final class Track {
        final int notes,locks,pattern,level,chorus,delay,reverb;
        final boolean mute,arp;
        Track(byte[] row){
            notes=row[1]&255;
            locks=row[2]&255;
            pattern=row[4]&255;
            mute=(row[6]&1)!=0;
            arp=(row[6]&2)!=0;
            level=row[12]&255;
            chorus=row[14]&255;
            delay=row[15]&255;
            reverb=row[16]&255;
        }
    }
    static final class Scan {
        private final long session;
        private final String code,name;
        private final boolean temporary;
        private final Track[] tracks=new Track[5];
        private int next=-1;
        private int bpm,count,bars,lines,selected;
        private boolean arp;
        Scan(long session,String code,String name,boolean temporary){
            this.session=session;this.code=code;this.name=name;this.temporary=temporary;
        }
        boolean same(long id,String current,String project,boolean ram){
            return session==id && code.equals(current) && name.equals(project) && temporary==ram;
        }
        int selector(){
            if(next>=5)throw new IllegalStateException();
            return next==-1?255:next;
        }
        ProjectCoach accept(byte[] data)throws JSONException{
            int page=selector();
            // SloopCheck validates every field even with a single predicate.
            JSONObject min=new JSONObject().put(page==255?"bpm":"notes",page==255?30:0);
            JSONObject check=new JSONObject().put("track",page).put("min",min);
            if(!SloopCheck.test(check,data))throw new JSONException("Invalid project page");
            if(page==255){
                bpm=(data[2]&255)|((data[3]&255)<<8);
                bars=(data[5]&255)|((data[6]&255)<<8);
                lines=data[7]&255;
                count=data[15]&255;
                selected=(data[11]&255)-1;
                arp=data[10]!=0;
            }else tracks[next]=new Track(data);
            if(++next<5)return null;
            // There is no project revision on OP17. Reject observable changes.
            int filled=0;
            for(Track t:tracks)if(t.notes>0)filled++;
            if(filled!=count || tracks[selected].arp!=arp)throw new JSONException("Project changed");
            return new ProjectCoach(bpm,bars,lines,count,tracks);
        }
    }
    final int bpm,bars,lines,count;
    final Track[] tracks;
    private ProjectCoach(int bpm,int bars,int lines,int count,Track[] tracks){
        this.bpm=bpm;this.bars=bars;this.lines=lines;this.count=count;this.tracks=tracks;
    }

    /** Suggestions are examples from the course, not inferred musical roles.
     * OP17 exposes a send value, not an audible effect or a master meter. */
    String suggest(Jam jam){
        if(jam.outside(bpm))return "tempo";
        for(Track t:tracks)if(t.notes>0 && t.mute)return "focus";
        for(Track t:tracks)if(t.notes>0 && t.level==0)return "levels";
        for(int k:jam.order)if(tracks[k].notes==0)return jam.lesson(k);
        if(lines==0)return "song-lines";
        if(lines<3 || bars<8)return "arrange";
        boolean delay=false,reverb=false;
        for(Track t:tracks){delay|=t.delay>0;reverb|=t.reverb>0;}
        if(!delay)return "delay";
        if(!reverb)return "reverb";
        return "usb-take";
    }
    static String part(int k){return LESSONS[k];}
    int firstQuiet(boolean mute){
        for(int k=0;k<tracks.length;k++)if(tracks[k].notes>0 &&
                (mute?tracks[k].mute:tracks[k].level==0))return k+1;
        return 0;
    }
}
