// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.util.*;
import static io.github.yukurguz.sloopprojects.TrainerMidiTest.Track;
import static io.github.yukurguz.sloopprojects.TrainerMidiTest.smf;

/** JDK 17. All Standard MIDI Files are generated in memory. */
public final class MelodyRangeTest {
    private static int checks,runs;
    static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
        checks++;
    }
    private static int key(int p){return 1<<(p-53);}
    static void play(Lesson item){
        TrainerPractice p=new TrainerPractice(item);
        int now=65530;
        for(int i=0;i<item.steps.length;i++){
            int[] row=item.steps[i];
            int mask=row[0],hold=row[2],span=row[1];
            check(mask>0 && mask<1<<27 && mask!=hold && (mask&hold)==hold,"invalid key state");
            check(p.held==hold && p.current()==mask && p.step==i,"held at entry");
            check(span>0 && row[3]>0 && row[3]<=span,"invalid note timing");
            for(int bits=mask&~hold;bits!=0;bits&=bits-1)p.edge(Integer.numberOfTrailingZeros(bits),true,now);
            int keep=i+1<item.steps.length?item.steps[i+1][2]:0;
            for(int bits=mask&~keep;bits!=0;bits&=bits-1)p.edge(Integer.numberOfTrailingZeros(bits),false,now+span-1);
            now+=span;
        }
        check(p.done() && p.score()==100 && p.held==0 && p.errors==0,"practice");
        runs++;
    }
    private static void voices()throws Exception{
        Track bass=new Track().title("bass").event(0,145,42,65).event(720,42,0).finish();
        Track lead=new Track().title("Lead").event(0,144,60,100).event(1,72,80)
                .event(119,62,90).event(120,75,100).event(240,65,90)
                .event(60,75,0).event(240,176,123,0).finish();
        Track drums=new Track().event(0,153,36,80).event(120,36,0).finish();
        byte[] file=smf(bass,lead,drums);
        TrainerMidi.Study base=TrainerMidi.study(file,"Test",false);
        check(base.trackCount()==3 && base.track==1 && base.drums(2),"default track");
        check(base.trackName(1).endsWith("Lead"),"preserve MIDI label case");
        check(base.trackName(0).contains("2") && base.trackName(2).contains("10"),"MIDI channel");
        TrainerMidi.Study top=base.select(base.track,true,0);
        check(top.whole.steps.length==3,"highest attack, skip accompaniment");
        int[] expected={72,75,65};
        for(int i=0;i<3;i++)check(top.whole.steps[i][0]==key(expected[i]) && top.whole.steps[i][2]==0,"top note");
        check(base.whole.steps.length==5,"full polyphony changed");
        TrainerMidi.Study beat=top.select(2,true,8);
        check(beat.transpose==0 && !beat.upper && "drums".equals(beat.whole.kind),"do not retune drums");
        Set<String> ids=new HashSet<>();
        for(int n=-12;n<=12;n++){
            TrainerMidi.Study variation=top.select(1,true,n);
            for(int i=0;i<3;i++){
                int p=Integer.numberOfTrailingZeros(variation.whole.steps[i][0])+53;
                check(Math.floorMod(p-expected[i]-n,12)==0,"semitone mapping");
            }
            check(ids.add(variation.whole.id),"variant ID");
            play(variation.whole);
        }
        play(base.whole);play(beat.whole);play(beat.select(0,false,0).whole);
        check(top.select(1,false,0).whole.id.equals(base.whole.id),"return to original score");
        for(int[] v:new int[][]{{-1,0},{3,0},{1,-13},{1,13}}){
            try{top.select(v[0],true,v[1]);throw new AssertionError("invalid variant accepted");}
            catch(IOException expectedError){checks++;}
        }
        System.out.println("PASS channel selection, simultaneous notes, held accompaniment, late pickup, octave wrapping and drums");
    }
    private static MelodyRange bars(int... bars)throws Exception{
        Track lead=new Track();
        int last=0;
        for(int b:bars){
            int start=(b+2)*1920+120;
            lead.event(start-last,144,60,96).event(120,60,0);
            last=start+120;
        }
        return new MelodyRange(TrainerMidi.study(smf(lead.finish()),"Clip",true));
    }
    private static void groups()throws Exception{
        MelodyRange shortClip=bars(0);
        check(shortClip.choose(0) && !shortClip.choose(1) && !shortClip.choose(7) && shortClip.slot==0,"short clip");
        check(shortClip.queue(shortClip.lesson()).size()==1,"no empty lesson");
        shortClip.barLength(2);play(shortClip.lesson());
        MelodyRange eight=bars(0,3,4,8,12,16,20,24,28,31);
        check(eight.firstBar(0)==1 && eight.lastBar(0)==4 && eight.count(0)==2 && eight.count(7)==2,"bar boundaries");
        Set<String> ids=new HashSet<>();
        for(int i=0;i<=8;i++){
            check(eight.choose(i) && eight.ownId().equals("ownmelody/"+i),"original slot");
            Lesson current=eight.lesson();
            List<Lesson> queue=eight.queue(current);
            check(ids.add(current.id) && queue.contains(current),"selected row and stable ID");
            check(queue.size()==(i==8?1:8),"queue");
            play(current);
        }
        MelodyRange longClip=bars(0,4,7,8,32,63);
        check(longClip.lastBar(0)==8 && longClip.count(0)==3 && longClip.count(7)==1,"double section");
        check(!longClip.choose(2) && longClip.choose(4),"empty intervals");
        check(longClip.queue(longClip.lesson()).size()==4,"skip rests");
        MelodyRange giant=bars(0,256);
        check(giant.lastBar(0)==64 && giant.count(4)==1,"long clip groups");
        System.out.println("PASS nine SMK lesson slots, introductory silence, short clips, empty parts and section doubling");
    }
    private static void fragment()throws Exception{
        Track track=new Track().event(0,144,60,80).event(240,64,90).event(120,64,0)
                .event(120,67,90).event(120,67,0).event(120,60,0).event(240,60,80).event(240,60,0).finish();
        Track tempo=new Track().event(240,255,81,3,0x0f,0x42,0x40).finish();
        byte[] file=smf(track,tempo);
        TrainerMidi.Study study=TrainerMidi.study(file,"Test",false);
        MelodyRange r=new MelodyRange(study);
        check(study.whole.steps[1][2]==key(60),"original tie");
        r.range(1,3);
        Lesson cut=r.lesson();
        check(cut.steps.length==2 && cut.bpm==60 && r.ownId().isEmpty(),"fragment is not course completion");
        check(cut.steps[0][0]==key(64) && cut.steps[1][0]==key(67) && cut.steps[1][2]==0,"do not replay ties before A");
        check(cut.steps[0][1]==500 && cut.steps[1][1]==cut.steps[1][3],"tempo and last gate");
        play(cut);
        r.repeat=true;r.source(study.track,false,5);
        String saved=r.save();
        MelodyRange other=new MelodyRange(TrainerMidi.study(file,"Renamed",true));
        check(other.restore(saved) && other.save().equals(saved) && other.repeat && other.length()==2,"remember fragment");
        check(other.study.storageKey().equals(study.storageKey()) && other.lesson().id.equals(r.lesson().id),"localized IDs");
        check(new MelodyRange(r.study).matchesSavedRange(saved,1,3),"reopen selection");
        check(!new MelodyRange(r.study).matchesSavedRange(saved,0,1),"different phrase");
        check(!new MelodyRange(study).matchesSavedRange(saved,1,3),"different pitch");
        for(String broken:new String[]{null,"","0,0,0,0,8,0,4,1","1,0,0,0,-1,4,0,1","1,0,0,0,7,0,4,0","1,99,1,0,8,0,4,1"}){
            check(!other.restore(broken) && other.save().equals(saved),"invalid saved range changed state");
        }
        r.adjacent(1);check(r.from==3 && r.to==4 && r.length()==1,"last step");
        r.range(0,1);r.adjacent(-1);check(r.from==0 && r.to==1,"first step");
        r.barLength(1);check(r.length()==4,"one bar from A");
        for(int a=0;a<4;a++)for(int b=a+1;b<=4;b++){
            r.range(a,b);play(r.lesson());
        }
        check(study.whole.steps[1][2]==key(60),"source mutated");
        System.out.println("PASS A/B, changing tempo, isolated continuation, exact end, presets, repeat, localization and bad saved state");
    }
    public static void main(String[] args)throws Exception{
        voices();groups();fragment();
        System.out.println("PASS "+checks+" checks, "+runs+" graded runs using generated MIDI only");
    }
}
