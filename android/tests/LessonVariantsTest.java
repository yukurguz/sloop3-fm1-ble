// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.BufferedReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Standalone JDK 17 test with Lesson, TrainerPractice and LessonVariants.
 * For exact comparison also pass the TSV from export_smk.cjs ROOT --variants. */
public final class LessonVariantsTest {
    private static final String[] KINDS={
        "notes","notes","notes","chords","chords","chords","chords","bass","chords","notes","drums"
    };
    private static final int[] SIZE={12,12,10,10,8,8,8,8,10,0,16};
    private static final int[] VOICES={1,1,2,3,3,3,3,4,4,1,0};
    private static int checks;
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
        checks++;
    }
    private static Lesson original(int i){
        Lesson l=new Lesson("drill/"+i,"drills","lesson","old",KINDS[i],100,new int[][]{{1,500,0}},-1,i>=9?2:0);
        l.best=83;
        return l;
    }
    private static void play(Lesson l,boolean adaptive){
        TrainerPractice p=new TrainerPractice(l,adaptive);
        int tick=65535;
        for(int[] step:l.steps){
            check(p.current()==step[0],"guide");
            for(int bits=step[0];bits!=0;){
                int key=Integer.numberOfTrailingZeros(bits);
                bits&=bits-1;
                check(p.edge(key,true,tick)==(bits==0),"premature chord completion");
            }
            for(int bits=step[0];bits!=0;bits&=bits-1)
                check(!p.edge(Integer.numberOfTrailingZeros(bits),false,tick+10),"false release");
            tick=(tick+step[1])&65535;
        }
        check(p.done() && p.score()==100 && p.timing()==0,"performance");
    }
    private static void exercise(int d){
        Lesson base=original(d);
        check(LessonVariants.supports(base),"support "+base.id);
        Set<String> fingerprints=new HashSet<>();
        Set<Integer> unique=new HashSet<>();
        Set<String> labels=new HashSet<>();
        long seed=28;
        for(int i=0;i<1024;i++){
            seed=seed*48271%2147483647;
            Lesson ru=LessonVariants.generate(base,false,seed),en=LessonVariants.generate(base,true,seed);
            check(ru!=base && ru.best==83 && ru.bpm==100 && ru.id.equals(base.id)
                && ru.stage.equals(base.stage) && ru.kind.equals(base.kind) && ru.title.equals(base.title),"identity");
            check(!ru.hint.equals(en.hint) && !ru.hint.isEmpty() && !en.hint.isEmpty()
                && !en.hint.matches(".*[А-Яа-яЁё].*"),"translations");
            check(Arrays.deepEquals(ru.steps,en.steps) && ru.steps!=en.steps,"language or seed drift");
            int[][] seq=ru.steps;
            check(d==9 || seq.length==SIZE[d],"length");
            check(ru.rhythm==base.rhythm && en.atSpeed(25).rhythm==base.rhythm,"rhythm metadata");
            if(ru.kind.equals("chords"))check(ru.bassSteps==(d==6?255:0)
                    && en.atSpeed(75).bassSteps==ru.bassSteps,"inversion policy");
            fingerprints.add(Arrays.deepToString(seq));
            labels.add(ru.hint);
            for(int j=0;j<seq.length;j++){
                int m=seq[j][0],n=Integer.bitCount(m);
                unique.add(m);
                check(m>0 && m<(1<<27) && seq[j][1]==(d>=9?300:600) && seq[j][2]==0,"key or timing");
                check(d==10?n==1||n==2:n==VOICES[d],"voices");
                if(d<9 && j>0)check(seq[j-1][0]!=m,"adjacent repeats");
                if(d==0 || d==2)check(allWhite(m),"white keys");
                if(d==2)check(31-Integer.numberOfLeadingZeros(m)-Integer.numberOfTrailingZeros(m)<=12,"interval");
                if(d==4)check(seq[0][0]==seq[7][0] && seq[0][0]!=((1<<7)|(1<<11)|(1<<14)),"tonic");
                if(d==5)check(m==seq[j%4][0],"progression");
                if(d==6)check(31-Integer.numberOfLeadingZeros(m)-Integer.numberOfTrailingZeros(m)<12,"inversion");
                if(d==7)check((m & (m>>12))!=0,"doubled root");
                if(d==9){
                    check(m==seq[seq.length-1-j][0],"scale direction");
                    if(j>0 && j<=seq.length/2)check(m>seq[j-1][0],"scale ascending");
                }
            }
            play(i%4==0?ru.atSpeed(i%8==0?50:75):en,false);
            play(en,true);
        }
        check(fingerprints.size()>1 && labels.size()>1,"regeneration");
        switch(d){
            case 0:check(unique.size()==7,"seven white notes");break;
            case 1:check(unique.size()==12,"twelve chromatic notes");break;
            case 3:case 8:check(unique.size()==6,"all chords");break;
            case 7:
                Set<Integer> roots=new HashSet<>();
                for(int mask:unique)roots.add((Integer.numberOfTrailingZeros(mask)+53)%12);
                check(roots.size()==6 && unique.size()==8,"six roots with alternative F and G registers");
                break;
            case 5:check(fingerprints.size()==72,"all keys and patterns");break;
            case 6:check(unique.size()==12,"all inversions");break;
            case 9:check(fingerprints.size()==13 && labels.size()==13,"all scales");break;
            case 10:check(fingerprints.size()==12,"all drum patterns");break;
        }
        for(long edge:new long[]{0,1,-1,Integer.MAX_VALUE,Long.MIN_VALUE,Long.MAX_VALUE})
            play(LessonVariants.generate(base,false,edge),true);
        check(base.best==83 && base.steps.length==1 && base.steps[0][0]==1 && base.hint.equals("old"),"mutated base");
        System.out.printf("PASS %s, %d distinct phrases in 1024 seeds%n",base.id,fingerprints.size());
    }
    private static boolean allWhite(int mask){
        for(int k=0;k<27;k++)if((mask&(1<<k))!=0){
            int pc=(53+k)%12;
            if(pc==1||pc==3||pc==6||pc==8||pc==10)return false;
        }
        return true;
    }
    private static void reference(Path file) throws Exception {
        int count=0,steps=0;
        try(BufferedReader lines=Files.newBufferedReader(file)){
            for(String line;(line=lines.readLine())!=null;){
                String[] row=line.split("\t");
                int n=Integer.parseInt(row[0].substring(6));
                Lesson l=LessonVariants.generate(original(n),false,Long.parseLong(row[1]));
                check(n==count%11 && row[0].equals(l.id),"vector id");
                String[] expected=row[2].split("\\|");
                check(expected.length==l.steps.length,"reference length");
                for(int i=0;i<expected.length;i++){
                    int[] r=l.steps[i];
                    String a=r[0]+","+r[1]+","+r[2];
                    if(!a.equals(expected[i]))throw new AssertionError(l.id+" seed "+row[1]+" at "+i+" got "+a+" expected "+expected[i]);
                    steps++;
                }
                count++;
            }
        }
        check(count==512*11,"missing vectors");
        System.out.printf("PASS %d SMK JS attempts, %d steps matched including timing and continuation flags%n",count,steps);
    }
    public static void main(String[] args) throws Exception {
        for(int d=0;d<11;d++)exercise(d);
        check(!LessonVariants.supports(null),"null");
        for(String id:new String[]{"free","drill/11","drill/12","drill/13","drill/-1","drill/01","c-bass/0","midi/drill/0"}){
            Lesson l=new Lesson(id,"","","","notes",100,new int[][]{{1,600,0}});
            check(!LessonVariants.supports(l) && LessonVariants.generate(l,false,42)==l,"changed unrelated lesson");
        }
        if(args.length>0)reference(Path.of(args[0]));
        System.out.println("PASS "+checks+" checks");
    }
}
