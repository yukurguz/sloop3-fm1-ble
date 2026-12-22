// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import org.json.JSONException;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;

public final class ProjectCoachTest {
    private static int checks;
    private static final ProjectCoach.Jam NONE=new ProjectCoach.Jam(null,0,0,0);
    private static void check(boolean b){
        ++checks;
        if(!b)throw new AssertionError("check "+checks);
    }
    private static final class Peer implements Protocol.Wire {
        final byte[][] pages=new byte[6][17];
        int reads,disconnect=-1;
        byte[] out;
        Peer(int mask){
            byte[] all=pages[0];
            all[0]=-1;all[2]=100;all[5]=8;all[7]=3;all[11]=1;
            all[15]=(byte)Integer.bitCount(mask);
            for(int i=0;i<5;i++){
                byte[] row=pages[1+i];
                row[0]=(byte)i;
                row[1]=(byte)((mask>>i)&1);
                row[3]=16;row[4]=1;row[5]=(byte)(i==4?1:0);
                row[12]=35;row[13]=50;
            }
            pages[2][15]=32;pages[3][16]=45;
        }
        public void write(byte[] q)throws IOException{
            check(out==null);
            if(q[1]==1)out=new byte[]{q[0],1,0,1};
            else if(q[1]==12)out=new byte[]{q[0],12,0,1,1,0};
            else{
                check(q.length==3 && q[1]==17 && q[2]==reads-1);
                if(reads==disconnect)throw new IOException("disconnected");
                out=new byte[20];out[0]=q[0];out[1]=q[1];
                System.arraycopy(pages[reads++],0,out,3,17);
            }
        }
        public byte[] read(){byte[] p=out;out=null;return p;}
        ProjectCoach collect()throws Exception{
            ProjectCoach.Scan scan=new ProjectCoach.Scan(42,"ab","Test",true);
            Protocol wire=new Protocol(this);
            wire.auth("123456");
            for(int i=0;i<6;i++){
                ProjectCoach p=scan.accept(wire.course(new byte[]{(byte)scan.selector()}));
                check((p==null)==(i<5));
                if(p!=null){check(reads==6);return p;}
            }
            throw new AssertionError();
        }
    }
    private static void invalid(Peer peer)throws Exception{
        try{peer.collect();throw new AssertionError("bad scan completed");}
        catch(JSONException|IOException ok){checks++;}
    }
    public static void main(String[] args)throws Exception{
        for(int bits=0;bits<32;bits++){
            Peer wire=new Peer(bits);
            byte[][] original=Arrays.stream(wire.pages).map(byte[]::clone).toArray(byte[][]::new);
            ProjectCoach p=wire.collect();
            check(Arrays.deepEquals(original,wire.pages));
            check(p.count==Integer.bitCount(bits));
            String id="usb-take";
            for(int k:ProjectCoach.PARTS)if((bits&(1<<k))==0){id=ProjectCoach.part(k);break;}
            check(id.equals(p.suggest(NONE)));
        }
        for(int i=0;i<6;i++){
            Peer lost=new Peer(31);lost.disconnect=i;invalid(lost);
            Peer wrong=new Peer(31);wrong.pages[i][0]=5;invalid(wrong);
            for(int n=0;n<17;n++){
                Peer shortPage=new Peer(31);
                ProjectCoach.Scan s=new ProjectCoach.Scan(42,"ab","Test",true);
                for(int k=0;k<i;k++)check(s.accept(shortPage.pages[k])==null);
                try{s.accept(Arrays.copyOf(shortPage.pages[i],n));throw new AssertionError("short reply");}
                catch(JSONException ok){checks++;}
            }
        }
        System.out.println("PASS all 32 occupancy combinations, 6 disconnects, 6 wrong selectors, 102 truncated replies");
        ProjectCoach.Scan s=new ProjectCoach.Scan(42,"ab","Test",true);
        check(s.same(42,"ab","Test",true));
        check(!s.same(43,"ab","Test",true));
        check(!s.same(42,"cd","Test",true));
        check(!s.same(42,"ab","Next",true));
        check(!s.same(42,"ab","Test",false));
        Peer inconsistent=new Peer(31);inconsistent.pages[0][15]=4;invalid(inconsistent);
        Peer changed=new Peer(31);changed.pages[0][10]=1;invalid(changed);
        for(int i=1;i<=5;i++){
            Peer corrupt=new Peer(31);corrupt.pages[i][16]=101;invalid(corrupt);
            Peer mute=new Peer(31);mute.pages[i][6]=1;
            ProjectCoach p=mute.collect();
            check(p.suggest(NONE).equals("focus") && p.firstQuiet(true)==i);
            Peer quiet=new Peer(31);quiet.pages[i][12]=0;
            p=quiet.collect();check(p.suggest(NONE).equals("levels") && p.firstQuiet(false)==i);
        }
        Peer edge=new Peer(31);edge.pages[0][2]=44;edge.pages[0][3]=1;
        edge.pages[0][5]=-4;edge.pages[0][6]=2;edge.pages[0][7]=96;
        edge.pages[1][1]=-128;edge.pages[1][4]=8;edge.pages[1][2]=32;
        ProjectCoach p=edge.collect();
        check(p.tracks[0].notes==128 && p.tracks[0].pattern==8 && p.tracks[0].locks==32);
        check(p.bars==764 && p.lines==96 && p.bpm==300);
        check(p.suggest(new ProjectCoach.Jam("x",100,90,110)).equals("tempo"));
        check(!new ProjectCoach.Jam("x",100,90,110).outside(90));
        check(!new ProjectCoach.Jam("x",100,90,110).outside(110));
        check(!NONE.outside(300));
        Peer blank=new Peer(31);blank.pages[0][5]=0;blank.pages[0][7]=0;
        check(blank.collect().suggest(NONE).equals("song-lines"));
        Peer shortSong=new Peer(31);shortSong.pages[0][5]=4;
        check(shortSong.collect().suggest(NONE).equals("arrange"));
        Peer dry=new Peer(31);dry.pages[2][15]=0;
        check(dry.collect().suggest(NONE).equals("delay"));
        Peer echo=new Peer(31);echo.pages[3][16]=0;
        check(echo.collect().suggest(NONE).equals("reverb"));
        SloopCourse course=new SloopCourse(new FileInputStream("android/src/main/assets/sloop-course.json"));
        for(String id:new String[]{"tempo","kick","bass-grid","harmony-grid","arp-grid","bubble-line",
                "focus","levels","song-lines","arrange","delay","reverb","usb-take"}){
            SloopCourse.Unit u=course.find(id);
            check(u!=null && !u.title(false).isEmpty() && !u.title(true).isEmpty());
        }
        System.out.println("PASS 13 real lesson links, tempo, per-track MUTE/level, SONG, FX and snapshot guards");
        if(args.length>0){
            byte[] json=java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(args[0]));
            org.json.JSONArray styles=new org.json.JSONObject(new String(json,java.nio.charset.StandardCharsets.UTF_8)).getJSONArray("styles");
            for(int i=0;i<styles.length();i++){
                ProjectCoach.Jam jam=ProjectCoach.Jam.style(styles.getJSONObject(i),100);
                check(jam.styled() && jam.low>0 && jam.high>=jam.low);
                for(int mask=0;mask<32;mask++){
                    Peer peer=new Peer(mask);
                    peer.pages[0][2]=(byte)jam.low;peer.pages[0][3]=(byte)(jam.low>>8);
                    peer.pages[0][5]=0;peer.pages[0][7]=0;
                    String result=peer.collect().suggest(jam);
                    String expected="song-lines";
                    org.json.JSONArray tracks=styles.getJSONObject(i).getJSONArray("tracks");
                    for(int j=0;j<tracks.length();j++){
                        int k=tracks.getInt(j)-1;
                        check(jam.tip(k,false)!=null && jam.tip(k,true)!=null && course.find(jam.lesson(k))!=null);
                        if((mask&(1<<k))==0){expected=jam.lesson(k);break;}
                    }
                    check(expected.equals(result));
                }
            }
            System.out.println("PASS "+styles.length()+" Jam styles with both languages and 32 occupancy masks each");
        }
        System.out.println("PASS "+checks+" assertions, read-only OP17 selectors 255,0,1,2,3,4 on the existing Protocol");
    }
}
