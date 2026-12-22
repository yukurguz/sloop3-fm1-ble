// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import javax.imageio.ImageIO;

/** Host JDK 17. An optional directory points at the local --all export.
 * The ordinary response and index tests require no SMK assets. */
public final class StageBookTest {
    private static int checks;
    private static void require(boolean ok,String label){
        checks++;
        if(!ok)throw new AssertionError(label);
    }
    private static StageBook read(String rows)throws IOException{
        return new StageBook(new ByteArrayInputStream(rows.getBytes(StandardCharsets.UTF_8)));
    }
    private static void reject(String rows){
        try{read(rows);throw new AssertionError("invalid book accepted");}
        catch(IOException expected){checks++;}
    }
    private static void index()throws Exception{
        StringBuilder rows=new StringBuilder();
        for(int i=0;i<StageBook.COUNT;i++)rows.append("s").append(i).append("\t8\n");
        String valid=rows.toString();
        StageBook book=read(valid);
        require(book.find(null)==-1 && book.find("none")==-1,"unknown style");
        require(book.find("s0")==0 && book.find("s66")==66,"edge slots");
        reject(valid.replace("s0","../x"));
        reject(valid.replace("s0","s1"));
        reject(valid.replace("s0\t8","s0\t0"));
        reject(valid.substring(5));
        reject(valid+"one\t4\n");
    }
    private static void grade(){
        MascotMotion m=new MascotMotion();
        StageReaction r=new StageReaction();
        for(int i=1;i<=9;i++){
            long now=1000L*i;
            r.feedback(true,i,now);
            require(r.cue(now)==(i>=8?3:i>=4?2:1),"combo thresholds");
            require(r.pose(m.pose(1,8,now),now,true)==0 && r.panel(m,now,true)==0,"no dance on score alone");
            require(r.pose(7,now,true)==65,"short cheer");
            require(r.cue(now+700)==0,"score cue expires");
        }
        m.touch(25,true,10000);
        r.feedback(false,0,10000);
        require(r.pose(65,10000,true)==98 && r.pose(65,10210,true)==99,"hands on ears");
        require(r.pose(65,10000,false)==0,"legacy pair error fallback");
        require(r.cue(10360)==0 && r.pose(12,10360,true)==12,"error release");
        require(m.meter[4]==0 && m.kick==0 && m.left==0 && m.right==0,"no metering invented");
        r.clear();
        r.feedback(true,8,10050);
        require(r.panel(m,10050,true)>=12,"full scene lighting on real touch with a streak");
        require(r.panel(m,10100,false)==0,"reduced motion");
        require(r.panel(m,10400,true)==0,"timeout");
        r.clear();
        require(r.cue(10120)==0,"reset clears even unexpired cues");
    }
    private static void cycles(){
        for(int bpm:new int[]{120,151,180}){
            MascotMotion m=new MascotMotion();
            StageReaction r=new StageReaction();
            int panel=-1,changes=0;
            long lastChange=-1000;
            for(int halfStep=0;halfStep<420;halfStep++){
                long now=Math.round(halfStep*30000.0/bpm);
                byte[] packet={(byte)now,(byte)(now>>8),(byte)bpm,(byte)(halfStep*32),(byte)249,
                        65,65,65,66,36,12,0,0,0,0,0,0};
                require(m.accept(packet,now),"valid packet");
                int next=r.panel(m,now,true);
                if(panel!=next){
                    require(now-lastChange>=StageReaction.WAIT,"no strobe");
                    changes++;lastChange=now;panel=next;
                }
                for(int cycle:new int[]{4,8,16,24}){
                    int frame=(int)(halfStep*(bpm>150?.25:.5)*64/cycle)&63;
                    require(m.pose(0,cycle,now)==frame+1,"complete choreography and half time");
                }
            }
            require(changes>15,"active backdrop");
        }
    }
    private static BufferedImage image(Path path,int width,int height,Set<String> unique)throws Exception{
        byte[] raw=Files.readAllBytes(path);
        require(unique.add(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw))),
                "duplicated style art");
        BufferedImage img=ImageIO.read(new ByteArrayInputStream(raw));
        require(img!=null && img.getWidth()==width && img.getHeight()==height,"atlas dimensions");
        return img;
    }
    private static void assets(Path root)throws Exception{
        StageBook book=new StageBook(Files.newInputStream(root.resolve("stages.txt")));
        Set<String> styles=new HashSet<>(),pairs=new HashSet<>(),scenes=new HashSet<>();
        int[] totals=new int[25];
        for(int i=0;i<StageBook.COUNT;i++){
            String id=book.ids[i];
            require(book.find(id)==i && styles.add(id),"unique ID");
            totals[book.beats[i]]++;
            BufferedImage pair=image(root.resolve("pair"+i+".png"),512,1600,pairs);
            int[] tile=new int[4096];
            int[] rest=new int[2];
            for(int f=0;f<2*StageBook.STRIDE;f++){
                pair.getRGB(f%8*64,f/8*64,64,64,tile,0,64);
                int visible=0;
                for(int px:tile)if((px>>>24)!=0)visible++;
                require(visible>60,"nonempty pose");
                if(f%100==0)rest[f/100]=Arrays.hashCode(tile);
                if(f%100==98)require(rest[f/100]!=Arrays.hashCode(tile),"real error pose");
            }
            require(rest[0]!=rest[1],"distinct actors");
            BufferedImage scene=image(root.resolve("scene"+i+".png"),4*StageBook.SW,4*StageBook.SH,scenes);
            Set<Integer> panels=new HashSet<>();
            for(int k=0;k<16;k++){
                int[] px=scene.getRGB(k%4*StageBook.SW,k/4*StageBook.SH,
                        StageBook.SW,StageBook.SH,null,0,StageBook.SW);
                panels.add(Arrays.hashCode(px));
            }
            require(panels.size()>1,"variation per scene");
        }
        System.out.println("PASS "+pairs.size()+" pairs, "+scenes.size()+" backdrops, "+
                totals[4]+"/"+totals[8]+"/"+totals[16]+"/"+totals[24]+" cycles of 4/8/16/24 beats");
    }
    public static void main(String[] args)throws Exception{
        index();grade();cycles();
        System.out.println("PASS index validation, combo, mistakes, expiry, reduced motion, cycles and high BPM");
        if(args.length>0)assets(Path.of(args[0]));
        System.out.println("PASS "+checks+" checks on host JDK");
    }
}
