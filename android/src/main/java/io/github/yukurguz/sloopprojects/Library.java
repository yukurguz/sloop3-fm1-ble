// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.*;

/** File names stay immutable, including the timestamp and content checksum of v0.1. */
final class Library {
    static final int PROJECTS=0, STARS=1, FOLDER=2, COPIES=3;
    static final int PAGE=30;
    static int pageStart(int cursor){return Math.max(0,cursor)/PAGE*PAGE;}
    static final class Item {
        final File file;
        final String name,folder,stamp,code;
        final boolean star,copy;
        final long modified,bytes;
        Item(File f,Map<String,?> prefs){
            file=f;
            String key=f.getName(),base=key.substring(0,key.length()-13);
            int split=base.lastIndexOf(" · ");
            stamp=split<0?"":base.substring(split+3);
            String original=split<0?base:base.substring(0,split);
            code=key.substring(key.length()-12,key.length()-4);
            name=prefs.get("name/"+key) instanceof String?(String)prefs.get("name/"+key):original;
            folder=prefs.get("folder/"+key) instanceof String?(String)prefs.get("folder/"+key):"";
            star=Boolean.TRUE.equals(prefs.get("star/"+key));
            copy="Автокопия".equals(original) && !prefs.containsKey("name/"+key);
            modified=f.lastModified();bytes=f.length();
        }
        boolean fitsSet(int limit){return bytes>=16 && bytes<=limit;}
        String setSize(int limit){return bytes+" Б · лимит Сета "+limit+" Б";}
        String info(){
            return name+(stamp.isEmpty()?"":" · "+stamp)+" · "+code;
        }
    }
    /** .s3p v1–17: little-endian BPM after magic and version. Display only. */
    static int tempo(File f){
        try(DataInputStream stream=new DataInputStream(new FileInputStream(f))){
            byte[] head=new byte[16];
            stream.readFully(head);
            Protocol.validate(head);
            float bpm=Float.intBitsToFloat(Protocol.u32(head,5));
            return bpm>=30 && bpm<=300?Math.round(bpm):0;
        }catch(IOException ignored){return 0;}
    }
    static ArrayList<Item> scan(File dir, Map<String,?> prefs){
        ArrayList<Item> items=new ArrayList<>();
        File[] files=dir.listFiles((d,n)->n.length()>13 && n.endsWith(".s3p"));
        if(files!=null)for(File f:files)items.add(new Item(f,prefs));
        return items;
    }
    /** Keep the selected order on both screens. A set never falls back to flash. */
    static List<Item> forSet(List<Item> items,int limit){
        List<Item> result=new ArrayList<>();
        for(Item item:items)if(item.fitsSet(limit))result.add(item);
        return result;
    }
    static List<Item> filter(List<Item> all,int mode,String folder,String query,boolean alphabetical){
        List<Item> result=new ArrayList<>();
        String q=query.trim().toLowerCase(Locale.ROOT);
        for(Item item:all){
            if(mode==PROJECTS && item.copy && item.folder.isEmpty())continue;
            if(mode==STARS && !item.star)continue;
            if(mode==FOLDER && !item.folder.equals(folder))continue;
            if(mode==COPIES && !item.copy)continue;
            if(!q.isEmpty() && !(item.info()+" "+item.folder).toLowerCase(Locale.ROOT).contains(q))continue;
            result.add(item);
        }
        result.sort((a,b)->{
            int c=alphabetical?a.name.compareToIgnoreCase(b.name):0;
            if(c==0)c=Long.compare(b.modified,a.modified);
            return c!=0?c:a.file.getName().compareTo(b.file.getName());
        });
        return result;
    }
    private static final String CYR="АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ";
    private static final String[] LAT={"A","B","V","G","D","E","YO","ZH","Z","I","Y","K","L","M","N","O",
        "P","R","S","T","U","F","KH","TS","CH","SH","SCH","","Y","","E","YU","YA"};
    static String label(String name){
        StringBuilder b=new StringBuilder();
        String upper=name.toUpperCase(Locale.ROOT);
        for(int i=0;i<upper.length() && b.length()<16;i++){
            char ch=upper.charAt(i);
            int c=CYR.indexOf(ch);
            if(c>=0)b.append(LAT[c]);
            else if(ch>=33 && ch<=126)b.append(ch);
            else if(b.length()>0 && b.charAt(b.length()-1)!=' ')b.append(' ');
        }
        String s=b.substring(0,Math.min(16,b.length())).trim();
        return s.isEmpty()?"PROJECT":s;
    }
    static String[] labels(List<Item> items){
        String[] labels=new String[items.size()];
        HashSet<String> seen=new HashSet<>(),duplicates=new HashSet<>();
        for(int i=0;i<labels.length;i++){
            labels[i]=label(items.get(i).name);
            if(!seen.add(labels[i]))duplicates.add(labels[i]);
        }
        for(int i=0;i<labels.length;i++)if(duplicates.contains(labels[i])){
            String s=labels[i];
            labels[i]=s.substring(0,Math.min(11,s.length()))+" "+items.get(i).code.substring(0,4);
        }
        return labels;
    }
}
