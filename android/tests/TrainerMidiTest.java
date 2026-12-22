// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** JVM checks. All SMFs and PCM are synthesized here, no personal libraries or devices. */
public final class TrainerMidiTest {
    private static int checks;
    static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
        checks++;
    }
    static final class Track extends ByteArrayOutputStream {
        void vlq(int n){
            for(int shift=21;shift>0;shift-=7)if(n>=(1<<shift))write(128|((n>>shift)&127));
            write(n&127);
        }
        Track event(int delta,int... data){
            vlq(delta);
            for(int v:data)write(v);
            return this;
        }
        Track title(String text){
            byte[] b=text.getBytes(StandardCharsets.UTF_8);
            event(0,255,3,b.length);writeBytes(b);
            return this;
        }
        Track finish(){return event(0,255,47,0);}
    }
    static byte[] smf(Track... tracks) throws IOException {
        ByteArrayOutputStream file=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(file);
        out.writeBytes("MThd");out.writeInt(6);out.writeShort(tracks.length==1?0:1);
        out.writeShort(tracks.length);out.writeShort(480);
        for(Track track:tracks){
            out.writeBytes("MTrk");out.writeInt(track.size());track.writeTo(out);
        }
        return file.toByteArray();
    }
    static List<Lesson> parse(Track... tracks) throws IOException {
        return TrainerMidi.parse(smf(tracks),"Demo.mid");
    }
    static void reject(byte[] input) throws Exception {
        try{TrainerMidi.parse(input,"t");throw new AssertionError("unexpected successful import");}
        catch(IOException expected){checks++;}
    }
    static int keys(int... midiNotes){
        int mask=0;
        for(int p:midiNotes)mask|=1<<(p-53);
        return mask;
    }
    static void step(Lesson l,int i,int mask,int duration,int hold,int gate){
        int[] expected={mask,duration,hold,gate};
        check(Arrays.equals(l.steps[i],expected),
                "step "+i+" got "+Arrays.toString(l.steps[i])+", expected "+Arrays.toString(expected));
    }
    static void chords() throws Exception {
        Track t=new Track().event(0,192,28).event(0,208,40)
                .event(0,144,60,100).event(0,64,90).event(0,67,80)
                .event(240,64,0).event(0,67,0).event(240,65,90).event(0,69,90)
                .event(480,128,65,0).event(0,69,0).event(0,60,0)
                .event(0,144,60,110).event(480,176,123,0).finish();
        Lesson l=parse(t).get(0);
        check(l.bpm==120 && l.steps.length==3,"SMF0");
        step(l,0,keys(60,64,67),500,0,250);
        step(l,1,keys(60,65,69),500,keys(60),500);
        step(l,2,keys(60),500,0,500);
        check(l.id.equals(TrainerMidi.parse(smf(t),"Другое имя.midi").get(0).id),"rename keeps id");
        byte[] s=smf(t);
        s[s.length-6]=120;
        check(!l.id.equals(TrainerMidi.parse(s,"Demo.mid").get(0).id),"changed music has a different id");
        System.out.println("PASS SMF0 running status, polyphony, release/retrigger, program, pressure and stable IDs");
    }
    static Lesson tempos() throws Exception {
        Track tempo=new Track().event(0,255,81,3,7,161,32).event(480,255,81,3,15,66,64).finish();
        Track lead=new Track().title("Мелодия").event(0,240,3,1,2,247).event(0,247,1,2)
                .event(0,145,69,90).event(720,69,0).event(240,72,80).event(480,72,0).finish();
        Track bass=new Track().title("Bass").event(0,192,34).event(0,144,36,110).event(1440,36,0).finish();
        Track kick=new Track().event(0,153,36,120).event(60,36,0).finish();
        Lesson l=parse(bass,lead,kick,tempo).get(0);
        check(l.bpm==120 && l.steps.length==2 && l.kind.equals("melody"),"lead channel");
        step(l,0,keys(69),1500,0,1000);
        step(l,1,keys(72),1000,0,1000);
        Lesson quick=parse(new Track().event(0,255,81,3,1,212,192)
                .event(0,144,69,90).event(480,69,0).finish()).get(0);
        check(quick.bpm==400 && quick.steps[0][1]==120,"display BPM must not change actual timing");
        System.out.println("PASS SMF1 lead selection, SysEx skipping, tempo map across tracks and mid-note tempo");
        return l;
    }
    static void songSections() throws Exception {
        Track lead=new Track();
        // At 120 BPM, each note sounds 125 ms followed by a 375 ms rest.
        for(int i=0;i<144;i++)
            lead.event(i==0?0:360,144,60+i%3,90).event(120,128,60+i%3,0);
        byte[] stream=smf(lead.finish());
        TrainerMidi.Study study=TrainerMidi.study(stream,"Test",false);
        TrainerMidi.Study en=TrainerMidi.study(stream,"English title",true);
        check(study.whole.steps.length==144 && study.phrases.size()==9 && study.parts.size()==8,
                "one melody, nine short phrases and eight sections");
        Set<String> ids=new HashSet<>();
        check(ids.add(study.whole.id) && study.whole.id.equals(en.whole.id),"localized song id");
        for(int i=0;i<144;i++)
            step(study.whole,i,keys(60+i%3),i==143?125:500,0,125);
        int i=0;
        for(Lesson part:study.parts){
            check(ids.add(part.id),"part id");
            for(int at=0;at<part.steps.length;at++)
                step(part,at,keys(60+i++%3),at==part.steps.length-1?125:500,0,125);
        }
        check(i==144,"section coverage");
        List<Lesson> old=TrainerMidi.parse(stream,"Other name");
        for(i=0;i<9;i++){
            Lesson phrase=study.phrases.get(i);
            check(ids.add(phrase.id) && phrase.id.equals(old.get(i).id) &&
                    Arrays.deepEquals(phrase.steps,old.get(i).steps),"preserve phrase progress and rhythm");
            check(phrase.steps[15][1]==125,"standalone gate unchanged");
        }
        byte[] shortInput=smf(new Track().event(0,144,60,100).event(480,128,60,0).finish());
        TrainerMidi.Study one=TrainerMidi.study(shortInput,"Short",false);
        check(one.parts.isEmpty() && Arrays.deepEquals(one.whole.steps,one.phrases.get(0).steps),
                "single attack has no redundant sections");
        System.out.println("PASS whole melody, section and phrase timing, language and stable ids");
    }
    static void placement() throws Exception {
        Track t=new Track();
        for(int i=0;i<39;i++){
            int p=24+i%7;
            t.event(0,144,p,100).event(240,p,0);
        }
        List<Lesson> phrases=parse(t.finish());
        check(phrases.size()==3,"phrase split");
        Set<String> ids=new HashSet<>();
        int n=0;
        for(Lesson l:phrases){
            check(ids.add(l.id) && l.steps.length<=16 && l.steps[0][2]==0,"phrase boundary");
            for(int[] s:l.steps){
                int pitch=53+Integer.numberOfTrailingZeros(s[0]);
                check(Integer.bitCount(s[0])==1 && pitch<=79 && pitch%12==(n++%7),"octave voicing");
            }
        }
        check(n==39,"lost attacks");
        Lesson wide=parse(new Track().event(0,144,0,100).event(0,127,100).event(240,0,0).event(0,127,0).finish()).get(0);
        check(Integer.bitCount(wide.steps[0][0])==2 && wide.steps[0][0]>>>27==0,"MIDI extrema");
        Lesson repeat=parse(new Track().event(0,144,60,100).event(120,60,110).event(120,60,0).finish()).get(0);
        check(repeat.steps[1][2]==0 && repeat.steps[1][0]==repeat.steps[0][0],"retrigger not tied");
        List<Lesson> pause=parse(new Track().event(0,144,60,100).event(480,60,0)
                .event(11000,64,100).event(240,64,0).finish());
        check(pause.size()==2 && pause.get(0).steps[0][1]==500,"long break starts another phrase");
        System.out.println("PASS phrases up to 16 attacks, octave folding, key 0..26 only, long breaks and retriggers");
    }
    static void malformed() throws Exception {
        byte[] valid=smf(new Track().event(0,144,60,100).event(960,60,0).finish());
        reject(null);reject(new byte[TrainerMidi.MAX_BYTES+1]);
        for(int i=0;i<valid.length;i++)reject(Arrays.copyOf(valid,i));
        for(int[] pair:new int[][]{{0,0},{4,255},{9,2},{11,0},{11,2},{12,255},{18,128},{24,128},{25,255}}){
            byte[] bad=valid.clone();bad[pair[0]]=(byte)pair[1];reject(bad);
        }
        reject(smf(new Track().finish()));
        reject(smf(new Track().event(0,144,60,100).event(480,60,0)));
        reject(smf(new Track().event(0,144,60,100).finish().event(0,128,60,0)));
        reject(smf(new Track().event(0,60,0).finish()));
        reject(smf(new Track().event(0,144,60,100).event(0,255,81,3,0,0,0).finish()));
        reject(smf(new Track().event(0,144,60,100).event(0,240,126,1).finish()));
        reject(smf(new Track().event(0,144,60,100).event(0,255,47,2,1,2)));
        reject(smf(new Track().event(0,144,60,100).event(0,255,1,0).event(0,61,0).finish()));
        Track vlq=new Track();vlq.writeBytes(new byte[]{-1,-1,-1,-1,0});
        reject(smf(vlq.finish()));
        Random rng=new Random(765);
        for(int i=0;i<2000;i++){
            byte[] b=valid.clone();
            for(int j=0;j<3;j++)b[rng.nextInt(b.length)]=(byte)rng.nextInt(256);
            try{TrainerMidi.parse(b,null);}catch(IOException expected){}
        }
        System.out.println("PASS all truncated prefixes, invalid chunks, data, tempo, running status, VLQ and 2000 mutated inputs");
    }
    static short[] pcm(Lesson l,int block){
        int samples=0;
        for(int[] row:l.steps)samples+=row[1]*(TrainerMidi.Example.RATE/1000);
        short[] out=new short[samples],part=new short[block];
        TrainerMidi.Example e=new TrainerMidi.Example(l);
        int n,total=0;
        while((n=e.render(part))>0){
            System.arraycopy(part,0,out,total,n);total+=n;
        }
        check(total==samples && e.render(part)==0,"PCM length");
        return out;
    }
    static int peak(short[] samples,int start,int end){
        int peak=0;
        for(int i=start;i<end;i++)peak=Math.max(peak,Math.abs((int)samples[i]));
        return peak;
    }
    static void renderer(Lesson melody) throws Exception {
        int rate=TrainerMidi.Example.RATE;
        short[] audio=pcm(melody,480);
        check(Arrays.equals(audio,pcm(melody,257)),"block-independent synthesis");
        check(peak(audio,0,rate)>1000 && peak(audio,rate,rate*3/2)==0 && peak(audio,rate*3/2,audio.length)>1000,"gate/rest");
        check(audio[0]==0 && audio[audio.length-1]==0,"zero at boundaries");
        int crossings=0;
        for(int i=1;i<rate;i++)if(audio[i-1]<=0 && audio[i]>0)crossings++;
        check(Math.abs(crossings-440)<=1,"A4 not 440 Hz");
        int a=keys(69);
        Lesson tied=new Lesson("a","","","","notes",120,new int[][]{{a,500,0},{a,500,a}});
        Lesson full=new Lesson("b","","","","notes",120,new int[][]{{a,1000,0}});
        check(Arrays.equals(pcm(tied,479),pcm(full,480)),"held note was retriggered");
        for(int oct=-3;oct<=3;oct++){
            short[] sample=new short[rate];
            check(new TrainerMidi.Example(full,53+oct*12).render(sample)==rate,"octave length");
            int hz=0;
            for(int i=1;i<rate;i++)if(sample[i-1]<=0 && sample[i]>0)hz++;
            check(Math.abs(hz-Math.scalb(440.0,oct))<=1,"wrong octave at "+oct);
        }
        Lesson slow=new Lesson("slow","","","","melody",60,new int[][]{{a,10000,0,500}}).atSpeed(50);
        audio=pcm(slow,441);
        check(audio.length==20*rate && peak(audio,rate,20*rate)==0,"slow preview gate");
        Track drums=new Track().event(0,153,36,100).event(0,42,90).event(240,41,100)
                .event(240,48,100).event(240,48,0).finish();
        Lesson drum=parse(drums).get(0);
        check(drum.kind.equals("drums") && drum.steps[0][0]==129 && drum.steps[1][0]==(1<<16)
                && drum.steps[2][0]==(1<<18),"GM kick/hat and distinct toms");
        audio=pcm(drum,480);
        int peak=peak(audio,0,audio.length);
        check(peak>1000 && peak<32767 && audio[audio.length-1]==0,"drum levels");
        System.out.printf("PASS PCM mono %d Hz, A4 %d crossings, hold, silence between gates, GM toms and drum peak %d%n",rate,crossings,peak);
    }
    static void screenKeys(){
        int max=0;
        for(int rate:new int[]{24000,44100,48000,96000}){
            int n=rate/250;
            short[] block=new short[n];
            TrainerMidi.Keyboard keys=new TrainerMidi.Keyboard(rate);
            keys.render(block,0,0,53);
            check(keys.silent() && peak(block,0,n)==0,"initial keyboard silence");
            for(int i=0;i<27;i++){
                int bit=1<<i;
                keys.render(block,bit,bit,53);
                check(peak(block,0,n)>1000 && block[0]==0,"attack "+i);
                keys.render(block,0,bit,53);
                check(peak(block,0,n)>1000,"sustain "+i);
                keys.render(block,0,0,53);
                keys.render(block,0,0,53);
                check(keys.silent() && block[n-1]==0,"release "+i);
            }
            int chord=keys(60,64,67),all=(1<<27)-1;
            keys.render(block,chord,chord,53);
            keys.render(block,0,keys(60),53);
            keys.render(block,0,keys(60),53);
            check(!keys.silent() && peak(block,0,n)>1000,"held bass disappeared");
            int last=block[n-1];
            keys.render(block,keys(60),keys(60),53);
            check(Math.abs(block[0]-last)<50,"discontinuous retrigger");
            for(int i=0;i<20;i++){
                keys.render(block,i==0?all:0,all,53);
                max=Math.max(max,peak(block,0,n));
                check(max<=19660,"screen peak above 60 percent");
            }
            keys.render(block,0,0,53);
            keys.render(block,0,0,53);
            keys.render(block,0,0,53);
            check(keys.silent() && peak(block,0,n)==0,"stuck voice");
            keys.render(block,1,0,255);
            check(peak(block,0,n)>1000,"quick tap lost");
            for(int i=0;i<3;i++)keys.render(block,0,0,255);
            check(keys.silent() && peak(block,0,n)==0,"drum after release");
            for(int i=0;i<270;i++)keys.render(block,i==0?1:0,1,255);
            check(keys.silent() && peak(block,0,n)==0,"drum timeout");
        }
        System.out.printf("PASS screen keyboard 4 sample rates, 27 notes, held chords, retrigger and drum release. Peak %d%n",max);
    }
    static void fixtures(Path dir) throws Exception {
        Files.createDirectories(dir);
        Track lead=new Track().title("Melody");
        for(int i=0;i<2;i++)for(int p:new int[]{60,62,64,67,69,67,64,62,60}){
            lead.event(0,144,p,80).event(360,p,0);
        }
        Track piano=new Track().event(0,144,60,100).event(0,64,97).event(0,67,100)
                .event(480,64,0).event(0,67,0).event(0,65,95).event(0,69,98)
                .event(480,176,123,0).finish();
        Track tempo=new Track().event(0,255,81,3,9,39,192).finish();
        Files.write(dir.resolve("Two phrases.mid"),smf(tempo,lead.finish()));
        Files.write(dir.resolve("Held chords.mid"),smf(piano));
        Files.write(dir.resolve("Broken.mid"),Arrays.copyOf(smf(piano),28));
    }
    /** Optional whole-course check. TSV contains kind, then comma-separated step rows. */
    static void course(Path source) throws Exception {
        int lessons=0,steps=0,clipped=0;
        long frames=0;
        for(String line:Files.readAllLines(source)){
            String[] fields=line.split("\\t");
            int[][] notes=new int[fields.length-1][];
            for(int i=0;i<notes.length;i++)
                notes[i]=Arrays.stream(fields[i+1].split(",")).mapToInt(Integer::parseInt).toArray();
            Lesson l=new Lesson("course","","","",fields[0],120,notes);
            short[] pcm=pcm(l,480);
            check(peak(pcm,0,pcm.length)>0,"silent lesson "+lessons);
            check(pcm[0]==0 && pcm[pcm.length-1]==0,"nonzero boundary "+lessons);
            for(short v:pcm)if(Math.abs(v)==32767)clipped++;
            lessons++;steps+=notes.length;frames+=pcm.length;
        }
        System.out.printf("PCM %d lessons, %d steps, %d frames, %d limited samples%n",lessons,steps,frames,clipped);
        check(lessons>0 && clipped==0,"course playback");
    }
    public static void main(String[] args) throws Exception {
        chords();Lesson melody=tempos();placement();songSections();malformed();renderer(melody);screenKeys();
        if(args.length>0)fixtures(Path.of(args[0]));
        if(args.length>1)course(Path.of(args[1]));
        System.out.println("PASS "+checks+" assertions. JVM only. No hardware or external MIDI.");
    }
}
