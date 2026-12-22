// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Run from the fork root with the local jam.json and the SMK source path.
 * Only FORM_OF keys and family names are compared, no material is copied. */
public final class JamFormTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int number(String h,String key){
        Matcher m=Pattern.compile("(?m)^#define\\s+"+key+"\\s+(\\d+)").matcher(h);
        check(m.find(),key);return Integer.parseInt(m.group(1));
    }
    private static void inspect(JamForm plan){
        int end=0;
        String[] labels=new String[9];
        check(!plan.lines.isEmpty()&&plan.lines.size()<=96,"line count");
        check(plan.tip.length()>20&&!plan.title.isEmpty(),"empty description");
        for(JamForm.Line l:plan.lines){
            check(l.start==end+1&&l.end()==end+l.bars,"bar range");
            check(l.pattern>=1&&l.pattern<=8&&l.bars>=1&&l.bars<=64,"range");
            check(l.part!=null&&!l.part.isEmpty(),"missing part");
            check(labels[l.pattern]==null||l.part.equals(labels[l.pattern]),"changed role for repeated PAT");
            labels[l.pattern]=l.part;
            end=l.end();
        }
        check(end==plan.bars&&end<65536,"total");
        check(plan.duration().matches("[0-9]+:[0-5][0-9]"),"duration");
    }
    public static void main(String[] args) throws Exception {
        String header=Files.readString(Path.of("seq/seq.h"));
        check(number(header,"SEQ_NPAT")==JamForm.PATTERNS,"pattern count");
        check(number(header,"SEQ_SONG_BARS")==JamForm.MAX_BARS,"bars per line");
        check(number(header,"SEQ_SONG")==JamForm.MAX_LINES,"song lines");
        check(number(header,"SEQ_MAXSTEPS")==128,"eight bars per pattern");
        String src=Files.readString(Path.of(args[1]));
        String assignments=src.substring(src.indexOf("var FORM_OF ="),src.indexOf("var FORMS ="));
        Matcher pairs=Pattern.compile("(\\w+):\\s*\"(\\w+)\"").matcher(assignments);
        Map<String,String> families=new HashMap<>();
        while(pairs.find())families.put(pairs.group(1),pairs.group(2));
        Set<String> set=new HashSet<>(families.values());
        check(set.size()==9&&set.equals(new HashSet<>(Arrays.asList(JamForm.IDS))),"forms");
        for(String id:JamForm.IDS)check(src.substring(src.indexOf("var FORMS =")).contains(id+": [\""),id);
        JSONArray styles=new JSONObject(Files.readString(Path.of(args[0]))).getJSONArray("styles");
        check(styles.length()==67&&families.size()==67,"styles");
        int n=0;
        for(int i=0;i<styles.length();i++){
            JSONObject style=styles.getJSONObject(i);
            String id=style.getString("id");
            int recommended=JamForm.recommend(id);
            check(JamForm.IDS[recommended].equals(families.get(id)),"mapping "+id);
            JSONArray range=style.getJSONArray("tempo");
            int bpm=(range.getInt(0)+range.getInt(1))/2;
            for(int form=0;form<9;form++){
                JamForm ru=new JamForm(form,id,bpm,false),en=new JamForm(form,id,bpm,true);
                inspect(ru);inspect(en);n+=2;
                check(ru.lines.size()==en.lines.size()&&ru.bars==en.bars,"translation length");
                for(int j=0;j<ru.lines.size();j++){
                    JamForm.Line a=ru.lines.get(j),b=en.lines.get(j);
                    check(a.pattern==b.pattern&&a.bars==b.bars,"translated row");
                }
                double seconds=240.0*ru.bars/bpm;
                switch(JamForm.IDS[form]){
                    case "long":check(seconds>=360&&seconds<=540,"long arc");break;
                    case "loop":case "beat":check(seconds>=120&&seconds<=180,"short forms");break;
                    case "club":check(ru.bars==128,"club");break;
                    case "jazz":check(ru.bars==(id.equals("swing")?52:112),"jazz");break;
                    default:break;
                }
            }
        }
        for(int bpm=30;bpm<=300;bpm++)for(int f=0;f<9;f++)inspect(new JamForm(f,"classic",bpm,false));
        System.out.println("PASS original 67 FORM_OF mappings, 9 FORMS, "+n+" RU/EN song plans, 2439 tempo boundary checks");
        System.out.println("PASS actual seq/seq.h: 8 patterns, 128 steps per pattern, 96 lines, 1-64 bars each");
    }
}
