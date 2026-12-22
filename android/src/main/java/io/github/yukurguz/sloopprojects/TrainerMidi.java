// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.CRC32;

/** Standard MIDI Files to playable FM-1 phrases. No platform MIDI ports. */
final class TrainerMidi {
    static final int MAX_BYTES=8*1024*1024;
    private static final int MAX_STEPS=16384, PHRASE=16;
    private static final int LOW=53, HIGH=79;
    // GM_IN from app/midi.c, then the FM-1's physical white key indices.
    private static final int[] GM={1,0,7,2,3,8,9,4,9,6,9,5,10,10,11,10,
            12,11,12,13,11,15,11,-1,12,14,14,14,14,14,14,14,
            15,15,13,13,-1,-1,-1,-1,7,7,7,-1,-1,15,15,13};
    private static final int[] WHITE={0,2,4,6,7,9,11,12,14,16,18,19,21,23,24,26};
    private static int pad(int pitch){
        int p=pitch<35 || pitch>82?-1:GM[pitch-35];
        return p<0?-1:WHITE[p];
    }

    private static IOException invalid(){return new IOException("Повреждённый или неполный MIDI-файл.");}

    /** A cursor never reads past its own chunk, even for malformed variable lengths. */
    private static final class Input {
        final byte[] b;
        final int end;
        int pos;
        Input(byte[] b,int pos,int end){this.b=b;this.pos=pos;this.end=end;}
        int u8() throws IOException {
            if(pos>=end)throw invalid();
            return b[pos++]&255;
        }
        int data() throws IOException { int value=u8(); if(value>127)throw invalid();return value; }
        int u16() throws IOException {return u8()<<8|u8();}
        int u32() throws IOException {return u16()<<16|u16();}
        int vlq() throws IOException {
            int v=0;
            for(int i=0;i<4;i++){
                int n=u8();v=(v<<7)|(n&127);
                if(n<128)return v;
            }
            throw invalid();
        }
        void skip(int length) throws IOException {
            if(length<0 || length>end-pos)throw invalid();
            pos+=length;
        }
        Input chunk() throws IOException {
            int n=u32(), at=pos;
            skip(n);
            return new Input(b,at,pos);
        }
    }
    private static final class Tempo {
        final long tick;
        final int us;
        double time;
        Tempo(long tick,int us){this.tick=tick;this.us=us;}
    }
    private static final class Note {
        final long start;
        long end;
        final int pitch;
        Note(long tick,int pitch){start=tick;this.pitch=pitch;}
    }
    /** Each track/channel combination is a candidate. Playing all parts of a
     * multitrack arrangement on the same 27 keys would obscure the melody. */
    private static final class Part {
        final List<Note> notes=new ArrayList<>();
        final Note[] held=new Note[128];
        final boolean drums;
        final int track,channel;
        int program;
        String name;
        Part(int track,int channel,int program){
            this.track=track;this.channel=channel;this.drums=channel==9;this.program=program;
        }
        void release(int p,long tick){
            Note n=held[p];
            if(n!=null){n.end=Math.max(n.start+1,tick);held[p]=null;}
        }
        void releaseAll(long tick){for(int p=0;p<128;p++)release(p,tick);}
        double score(){
            int changes=0, attacks=0, pitches=0, last=-1;
            long tick=-1;
            for(Note n:notes){
                if(n.start!=tick){attacks++;tick=n.start;}
                if(n.pitch!=last){changes++;last=n.pitch;}
                pitches+=n.pitch;
            }
            double score=8*Math.log(1+attacks)+10.0*changes/notes.size()
                    -Math.abs(pitches/(double)notes.size()-69)*.5;
            String lower=name.toLowerCase(Locale.ROOT);
            if(lower.matches(".*(melod|lead|vocal|theme|мелод|вокал).*"))score+=45;
            if(lower.matches(".*(bass|accomp|бас|аккомп).*") || (program>=32 && program<40))score-=20;
            return score;
        }
    }

    private final int ppq;
    private int events, notes;
    private int main;
    private String title,prefix;
    private final List<Tempo> tempos=new ArrayList<>();
    private final List<Part> parts=new ArrayList<>();
    private TrainerMidi(int ppq){this.ppq=ppq;tempos.add(new Tempo(0,500000));}

    static List<Lesson> parse(byte[] data,String name) throws IOException {
        TrainerMidi song=decode(data,name);
        return song.phrases(song.main,false,0,song.prefix,null,null);
    }

    /** Keep the original attack intervals across exercise boundaries. A
     * standalone phrase ends at note-off, which is not the next onset. */
    static final class Study {
        final List<Lesson> phrases=new ArrayList<>(),parts=new ArrayList<>();
        final Lesson whole;
        private final TrainerMidi song;
        final String name,prefix;
        final int track,transpose;
        final boolean upper,english;
        private final long[] onsets;
        private Study(TrainerMidi song,String name,boolean en,int track,boolean upper,int transpose) throws IOException {
            this.song=song;this.track=track;this.upper=upper;this.transpose=transpose;
            this.name=name;english=en;
            List<Integer> joins=new ArrayList<>();
            List<Note> timeline=new ArrayList<>();
            // The automatic part retains all pre-existing phrase and score IDs.
            prefix=song.prefix+(track==song.main && !upper && transpose==0?"":"v"+track+(upper?"u":"p")+transpose+"/");
            List<Lesson> rows=song.phrases(track,upper,transpose,prefix,joins,timeline);
            onsets=new long[timeline.size()];
            for(int i=0;i<onsets.length;i++)onsets[i]=timeline.get(i).start;
            for(int i=0;i<rows.size();i++){
                Lesson part=rows.get(i);
                String number=(en?"Phrase ":"Фраза ")+(i+1)+" / "+rows.size();
                String hint=!en?part.hint:"drums".equals(part.kind)?
                        "Choose a drum track. Play the white keys.":
                        "Play the lit keys together. Keep holding the notes shared by both chords.";
                phrases.add(new Lesson(part.id,name,number,hint,part.kind,part.bpm,part.steps));
            }
            whole=sequence(joins,0,phrases.size(),prefix+"whole",en?"Full melody":"Вся мелодия");
            int n=Math.min(8,phrases.size());
            if(n>1)for(int i=0;i<n;i++){
                int start=i*phrases.size()/n,end=(i+1)*phrases.size()/n;
                String label=(en?"Part ":"Часть ")+(i+1)+" / "+n;
                parts.add(sequence(joins,start,end,prefix+"part"+(i+1),label));
            }
        }
        int trackCount(){return song.parts.size();}
        int originalTrack(){return song.main;}
        String storageKey(){return song.prefix;}
        boolean drums(int i){return song.parts.get(i).drums;}
        String trackName(int i){
            Part p=song.parts.get(i);
            String label=p.name.replaceAll("[\\p{Cntrl}\\p{Cf}]+"," ").trim();
            if(label.isEmpty())label=p.drums?(english?"Drums":"Ударные"):"GM "+(p.program+1);
            return (english?"Track ":"Дорожка ")+p.track+(english?" · Ch ":" · Кан. ")+(p.channel+1)+" · "+label;
        }
        long units(int step){return song.units(onsets[step]);}
        int bpm(int step){return Math.max(1,Math.min(400,(int)Math.round(60000000.0/song.tempo(onsets[step]).us)));}
        Study select(int index,boolean voice,int shift) throws IOException {
            if(index<0 || index>=trackCount() || shift< -12 || shift>12)throw invalid();
            if(drums(index)){voice=false;shift=0;}
            if(index==track && voice==upper && shift==transpose)return this;
            return new Study(song,name,english,index,voice,shift);
        }
        private Lesson sequence(List<Integer> joins,int first,int end,String id,String label){
            Lesson base=phrases.get(first);
            int size=0;
            for(int i=first;i<end;i++)size+=phrases.get(i).steps.length;
            int[][] notes=new int[size][];
            int at=0;
            for(int i=first;i<end;i++){
                int[][] steps=phrases.get(i).steps;
                System.arraycopy(steps,0,notes,at,steps.length);
                at+=steps.length;
                if(i+1<end){
                    int[] last=notes[at-1]=notes[at-1].clone();
                    last[1]=joins.get(i);
                    last[3]=Math.min(last[3],last[1]);
                }
            }
            return new Lesson(id,base.stage,label,base.hint,base.kind,base.bpm,notes);
        }
    }
    static Study study(byte[] data,String name,boolean english) throws IOException {
        TrainerMidi song=decode(data,name);
        return new Study(song,name==null || name.trim().isEmpty()?song.title:name,english,song.main,false,0);
    }

    private static TrainerMidi decode(byte[] data,String name) throws IOException {
        if(data==null || data.length<14)throw invalid();
        if(data.length>MAX_BYTES)throw new IOException("Выбери MIDI-файл до 8 МБ.");
        Input file=new Input(data,0,data.length);
        if(file.u32()!=0x4D546864)throw new IOException("Нужен файл .mid формата 0 или 1.");
        Input header=file.chunk();
        int format=header.u16(),count=header.u16(),division=header.u16();
        if(format>1 || count==0 || (format==0 && count!=1) || count>256)
            throw new IOException("Поддерживаются MIDI 0 и 1 до 256 дорожек.");
        if(division==0 || division>=32768)
            throw new IOException("Нужна временная шкала PPQ. Экспортируй MIDI в долях такта.");
        TrainerMidi song=new TrainerMidi(division);
        int tracks=0;
        while(file.pos<file.end){
            int type=file.u32();
            Input chunk=file.chunk();
            if(type==0x4D54726B){
                if(++tracks>count)throw invalid();
                song.track(chunk,tracks);
            }
        }
        if(tracks!=count)throw invalid();
        CRC32 crc=new CRC32();crc.update(data);
        String title=name==null?"":name.replaceAll("[\\p{Cntrl}]+"," ").trim()
                .replaceFirst("(?i)\\.midi?$","");
        if(title.isEmpty())title="Мой MIDI";
        if(title.codePointCount(0,title.length())>72)title=title.substring(0,title.offsetByCodePoints(0,72));
        song.prefix="midi/"+Long.toHexString(crc.getValue())+"-"+data.length+"/";
        song.title=title;
        song.prepare();
        return song;
    }

    private void track(Input in,int track) throws IOException {
        Part[] channels=new Part[16];
        int[] programs=new int[16];
        String name="";
        long tick=0;
        int running=0;
        boolean terminated=false;
        while(in.pos<in.end){
            if(++events>500000)throw new IOException("Слишком много событий. Выбери фрагмент MIDI.");
            tick+=in.vlq();
            int a=in.u8();
            if(a==255){
                running=0;
                int type=in.data(),len=in.vlq();
                if(type==47){
                    if(len!=0)throw invalid();
                    terminated=true;
                    while(in.pos<in.end)if(in.u8()!=0)throw invalid();
                    break;
                }
                if(type==81){
                    if(len!=3 || tempos.size()>32768)throw invalid();
                    int us=in.u16()<<8|in.u8();
                    if(us==0)throw invalid();
                    tempos.add(new Tempo(tick,us));
                }else{
                    int start=in.pos;in.skip(len);
                    if(type==3)name=new String(in.b,start,Math.min(100,len),StandardCharsets.UTF_8);
                }
                continue;
            }
            if(a==240 || a==247){running=0;in.skip(in.vlq());continue;}
            if(a>=240)throw invalid();
            if(a>=128){running=a;a=in.data();}
            else if(running==0)throw invalid();
            int type=running>>4,ch=running&15;
            int b=type==12 || type==13?0:in.data();
            Part part=channels[ch];
            if(type==12){programs[ch]=a;continue;}
            if(type==11 && (a==120 || a==123) && part!=null)part.releaseAll(tick);
            if(type!=8 && type!=9)continue;
            if(ch==9 && pad(a)<0)continue;
            if(part!=null)part.release(a,tick);
            if(type==9 && b>0){
                if(++notes>120000)throw new IOException("Слишком много нот. Выбери фрагмент MIDI.");
                if(part==null){
                    part=channels[ch]=new Part(track,ch,programs[ch]);parts.add(part);
                }
                Note n=new Note(tick,a);
                part.held[a]=n;part.notes.add(n);
            }
        }
        if(!terminated)throw invalid();
        for(Part part:channels)if(part!=null){part.releaseAll(tick);part.name=name;}
    }

    private Tempo tempo(long tick){
        int lo=0,hi=tempos.size();
        while(lo+1<hi){
            int mid=(lo+hi)>>>1;
            if(tempos.get(mid).tick<=tick)lo=mid;
            else hi=mid;
        }
        return tempos.get(lo);
    }
    private long ms(long tick){
        Tempo t=tempo(tick);
        return Math.round(t.time+(tick-t.tick)*(double)t.us/(1000.0*ppq));
    }
    private static int duration(long ms){return (int)Math.max(60,Math.min(10000,ms));}

    private void prepare() throws IOException {
        if(parts.isEmpty())throw new IOException("В файле нет нот для клавиш или ударных FM-1.");
        double best=Double.NEGATIVE_INFINITY;
        for(int i=0;i<parts.size();i++){
            Part p=parts.get(i);
            double score=p.score()-(p.drums?1000:0);
            if(score>best){main=i;best=score;}
        }
        // Tempo events may be on a different track. Integrate every interval
        // before converting note ticks, also when a tempo change falls mid-note.
        tempos.sort(Comparator.comparingLong(t->t.tick));
        for(int i=1;i<tempos.size();i++){
            Tempo previous=tempos.get(i-1),current=tempos.get(i);
            current.time=previous.time+(current.tick-previous.tick)*(double)previous.us/(1000.0*ppq);
        }
    }
    // SMK uses twelve subdivisions of a beat for voice selection and bar
    // boundaries. Keep the original ticks to retain the MIDI performance.
    private long units(long ticks){return (ticks*12+ppq/2)/ppq;}
    private List<Note> upperVoice(List<Note> notes){
        List<Note> result=new ArrayList<>();
        Note previous=null;
        for(int i=0;i<notes.size();){
            Note highest=notes.get(i++);
            long at=units(highest.start);
            while(i<notes.size() && units(notes.get(i).start)==at){
                Note next=notes.get(i++);
                if(next.pitch>highest.pitch)highest=next;
            }
            if(previous!=null && highest.pitch<previous.pitch &&
                    at+3<=units(previous.start)+Math.max(1,units(previous.end-previous.start)))continue;
            result.add(highest);previous=highest;
        }
        return result;
    }
    private List<Lesson> phrases(int track,boolean upper,int shiftKeys,String prefix,List<Integer> joins,List<Note> timeline) throws IOException {
        Part part=parts.get(track);
        List<Note> notes=upper?upperVoice(part.notes):part.notes;
        List<Integer> attacks=new ArrayList<>();
        for(int i=0;i<notes.size();i++)if(i==0 || notes.get(i).start!=notes.get(i-1).start){
            if(attacks.size()>=MAX_STEPS)throw new IOException("Мелодия слишком длинная. Выбери фрагмент MIDI.");
            attacks.add(i);
            if(timeline!=null)timeline.add(notes.get(i));
        }
        int count=attacks.size();attacks.add(notes.size());
        List<Lesson> result=new ArrayList<>();
        for(int first=0;first<count;){
            int stop=Math.min(first+PHRASE,count);
            if(count-stop>0 && count-stop<4)stop-=4-(count-stop);
            for(int i=first+1;i<stop;i++){
                Note next=notes.get(attacks.get(i)), prev=notes.get(attacks.get(i-1));
                if(ms(next.start)-ms(prev.start)>10000){stop=i;break;}
            }
            int shift=part.drums?0:register(notes,attacks.get(first),attacks.get(stop));
            int[][] steps=new int[stop-first][];
            Note[] active=new Note[27];
            for(int j=first;j<stop;j++){
                int start=attacks.get(j),end=attacks.get(j+1);
                long at=notes.get(start).start;
                int hold=0,hit=0;
                for(int k=0;k<27;k++){
                    if(upper || part.drums || active[k]==null || active[k].end<=at)active[k]=null;
                    else hold|=1<<k;
                }
                // Group simultaneous attacks, including true repeats of held notes.
                for(int n=start;n<end;n++){
                    Note note=notes.get(n);
                    int k=part.drums?pad(note.pitch):physical(note.pitch+shift+shiftKeys,hold|hit);
                    active[k]=note;
                    hit|=1<<k;
                }
                hold&=~hit;
                // Tied fingers have their own gate (the continuation mask).
                // A sustained bass must not fill the rest in the upper voice.
                long next=j+1<stop?notes.get(end).start:Long.MAX_VALUE;
                long off=at;
                for(Note note:active)if(note!=null && (part.drums || note.end<=next))off=Math.max(off,note.end);
                if(next==Long.MAX_VALUE)next=off;
                if(off==at)off=next;
                long t=ms(at);
                int span=duration(ms(next)-t);
                int gate=Math.min(span,duration(ms(off)-t));
                steps[j-first]=new int[]{hold|hit,span,hold,gate};
            }
            int index=result.size()+1;
            if(joins!=null && stop<count){
                long from=ms(notes.get(attacks.get(stop-1)).start);
                joins.add(duration(ms(notes.get(attacks.get(stop)).start)-from));
            }
            int bpm=(int)Math.round(60000000.0/tempo(notes.get(attacks.get(first)).start).us);
            String label=count>PHRASE || stop<count || index>1?title+" · Фраза "+index:title;
            String hint=part.drums?"Ритм MIDI · Выбери дорожку ударных и играй на белых клавишах.":
                    "Мелодия MIDI · Играй выделенные ноты вместе. Удерживай общие клавиши до смены аккорда.";
            result.add(new Lesson(prefix+index,"Мои MIDI",label,hint,part.drums?"drums":"melody",
                    Math.max(1,Math.min(400,bpm)),steps));
            first=stop;
        }
        return result;
    }
    /** Move an entire phrase by octaves before folding any outlying note. */
    private static int register(List<Note> notes,int from,int to){
        int best=0,cost=Integer.MAX_VALUE;
        for(int shift=-120;shift<=120;shift+=12){
            int c=Math.abs(shift);
            for(int i=from;i<to;i++){
                int p=notes.get(i).pitch+shift;
                c+=Math.max(0,Math.max(LOW-p,p-HIGH))*16;
            }
            if(c<cost){best=shift;cost=c;}
        }
        return best;
    }
    private static int physical(int p,int occupied){
        while(p<LOW)p+=12;
        while(p>HIGH)p-=12;
        int key=p-LOW;
        if((occupied&(1<<key))!=0){
            for(int d=12;d<=24;d+=12){
                if(key>=d && (occupied&(1<<(key-d)))==0)return key-d;
                if(key+d<27 && (occupied&(1<<(key+d)))==0)return key+d;
            }
        }
        return key;
    }

    /** Shared small local synth. Neither example nor screen keys send MIDI.
     * All state belongs to one render thread. */
    private static final class Voices {
        final double[] phase=new double[27],inc=new double[27];
        final int[] age=new int[27];
        final int rate,attack;
        int noise=1234,drums;
        Voices(int rate,int attack){this.rate=rate;this.attack=attack;}
        void strike(int k,int baseNote){
            phase[k]=0;age[k]=0;
            if(baseNote==255){drums|=1<<k;return;}
            drums&=~(1<<k);
            int base=baseNote>=0 && baseNote<=101?baseNote:LOW;
            inc[k]=2*Math.PI*440*Math.pow(2,(base+k-69)/12.0)/rate;
        }
        double next(int k){
            int f=age[k];
            if(f<rate*60)age[k]++;
            double t=f/(double)rate;
            if((drums&(1<<k))!=0)return percussion(k,t)*Math.min(1,t*1200);
            double a=phase[k];
            phase[k]+=inc[k];
            if(phase[k]>2*Math.PI)phase[k]-=2*Math.PI;
            double env=Math.min(1,f/(double)attack)*(.54+.46*Math.exp(-t*(24000.0/6200)));
            // Drop overtones above Nyquist in the highest FM-1 octaves.
            double value=Math.sin(a);
            if(inc[k]*2<Math.PI)value+=.24*Math.sin(2*a);
            if(inc[k]*3<Math.PI)value+=.1*Math.sin(3*a);
            return env*value;
        }
        private double percussion(int k,double t){
            noise=noise*1664525+1013904223;
            double n=noise/2147483648.0;
            if(k==0 || k==2)return 1.4*Math.sin(2*Math.PI*((k==0?54:68)*t+3*(1-Math.exp(-52*t))))*Math.exp(-17*t);
            if(k==4 || k==6 || k==14)return (n+Math.sin(1150*t)*.56)*Math.exp(-24*t);
            if(k==16 || k==18 || k==24)return Math.sin((k==16?715:1190)*t)*Math.exp(-16*t);
            return .62*n*Math.exp((k==9 || k==19 || k==21?-13:-55)*t);
        }
    }

    /** Live screen keyboard. The attack mask preserves a very short tap
     * even if it was released before this block. Render no more than 5 ms
     * of release after a normal lift, with a short crossfade on retrigger. */
    static final class Keyboard {
        final Voices voices;
        private final int release;
        private final int[] tail=new int[27];
        private final double[] old=new double[27],last=new double[27];
        private int active;
        private double gain;
        Keyboard(int rate){voices=new Voices(rate,rate/400);release=rate/200;}
        boolean silent(){return active==0;}
        void render(short[] pcm,int strikes,int held,int baseNote){
            for(int bits=strikes&0x7ffffff;bits!=0;bits&=bits-1){
                int k=Integer.numberOfTrailingZeros(bits);
                old[k]=last[k];tail[k]=release;
                voices.strike(k,baseNote);
                active|=1<<k;
            }
            double target=.75/Math.sqrt(Math.max(1,Integer.bitCount(active)));
            if(gain==0)gain=target;
            for(int i=0;i<pcm.length;i++){
                if(active==0){Arrays.fill(pcm,i,pcm.length,(short)0);gain=0;break;}
                double sum=0;
                gain+=.01*(target-gain);
                for(int bits=active;bits!=0;bits&=bits-1){
                    int k=Integer.numberOfTrailingZeros(bits),bit=1<<k,age=voices.age[k];
                    double value=voices.next(k);
                    if(age<voices.attack)value+=old[k]*(1-age/(double)voices.attack);
                    if(((held&bit)==0 && age>=release) || ((voices.drums&bit)!=0 && age>=voices.rate)){
                        value*=--tail[k]/(double)release;
                        if(tail[k]==0)active&=~bit;
                    }
                    last[k]=value;sum+=value;
                }
                double x=sum*gain;
                pcm[i]=(short)Math.round(19660*x/(.75+Math.abs(x))); // below 60% of full scale
            }
        }
    }

    /** Deterministic local reference tones, streamed in fixed PCM blocks.
     * Holding a note carries both its envelope and oscillator across steps. */
    static final class Example {
        static final int RATE=24000;
        private final int[][] steps;
        private final int base;
        private final Voices voices=new Voices(RATE,170);
        private int step=-1,frame,frames,gate,mask,carry;
        private double gain;
        Example(Lesson lesson){this(lesson,LOW);}
        Example(Lesson lesson,int baseNote){
            base=lesson.kind.equals("drums")?255:baseNote==255?LOW:baseNote;
            steps=lesson.steps;
        }
        // Practice speed may extend a ten-second original interval.
        private static int samples(int ms){return Math.max(1,Math.min(60000,ms))*(RATE/1000);}
        private void begin(){
            int[] row=steps[step];
            frame=0;frames=samples(row[1]);
            gate=row.length>3?Math.min(frames,samples(row[3])):frames;
            mask=row[0];
            carry=step+1<steps.length?mask&steps[step+1][2]:0;
            for(int bits=mask&~row[2];bits!=0;bits&=bits-1)
                voices.strike(Integer.numberOfTrailingZeros(bits),base);
        }
        int render(short[] pcm){
            int written=0;
            while(written<pcm.length){
                if(frame>=frames){
                    if(step+1>=steps.length)break;
                    ++step;begin();
                }
                int stop=Math.min(frames,frame+pcm.length-written);
                double target=8800.0/Math.sqrt(Math.max(1,Integer.bitCount(mask)));
                if(gain==0)gain=target;
                while(frame<stop){
                    gain+=.02*(target-gain);
                    double sum=0;
                    for(int bits=mask;bits!=0;bits&=bits-1){
                        int k=Integer.numberOfTrailingZeros(bits);
                        boolean held=(carry&(1<<k))!=0;
                        if(!held && frame>=gate)continue;
                        double release=held?1:Math.min(1,(gate-frame-1)/300.0);
                        sum+=voices.next(k)*release;
                    }
                    pcm[written++]=(short)Math.max(-32767,Math.min(32767,Math.round(gain*sum)));
                    frame++;
                }
            }
            return written;
        }
    }
}
