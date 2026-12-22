// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Host JNI -> four parts -> My MIDI -> exercise. Supply a fresh output
 * directory and the Bubbles-100-Mix, Heavy-safe and Noise-safe fixtures. */
public final class ProjectMelodyTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        check(args.length==4 && NativeRender.available());
        SavedMidiStore store=new SavedMidiStore(Files.createDirectory(Path.of(args[0])).toFile());
        for(int i=1;i<=3;i++){
            byte[] p=Files.readAllBytes(Path.of(args[i])),before=p.clone();
            for(boolean en:new boolean[]{false,true}){
                List<ProjectMelody> parts=ProjectMelody.read(p,"SLOOP",en);
                check(parts.size()==4);
                for(int t=1;t<=4;t++){
                    ProjectMelody part=parts.get(t-1);
                    check(part.track==t && part.study.name.endsWith("T"+t));
                    check(part.label(en).contains(en?"Track ":"Дорожка "));
                    int expected=i==1?new int[]{0,4,2,8,4}[t]:16;
                    check(part.study.whole.steps.length==expected);
                    if(i==1)check(part.study.bpm(0)==100);
                    String id=store.keep(part.data,part.study.name,part.study);
                    int saved=store.list().size();
                    check(store.keep(part.data,"copy",part.study).equals(id) && store.list().size()==saved);
                    try(InputStream in=store.open(id)){
                        byte[] bytes=in.readAllBytes();
                        check(Arrays.equals(part.data,bytes));
                        TrainerMidi.Study reopened=TrainerMidi.study(bytes,part.study.name,en);
                        check(Arrays.deepEquals(reopened.whole.steps,part.study.whole.steps));
                        for(int[] row:reopened.whole.steps)check(row[0]>0 && row[0]<(1<<27));
                    }
                }
            }
            check(Arrays.equals(before,p));
            int n=store.list().size();
            try{ProjectMelody.read(Arrays.copyOf(p,p.length-1),"truncated",false);throw new AssertionError();}
            catch(IOException expected){check(n==store.list().size());}
        }
        System.out.println("PASS 3 projects, 4 tracks, RU/EN, 24 lesson roundtrips, duplicates and truncation, source unchanged");
    }
}
