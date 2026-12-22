// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

/** Offline free play. Pitch classes use C=0, key masks use bit 0 for the
 * leftmost physical key, and all session times are monotonic milliseconds. */
final class Jam {
    static final String[] NOTES=TrainerLayout.NOTES;
    static final int ALL=(1<<27)-1;
    final Style[] styles;
    final Mood[] moods;
    final Task[] tasks;
    final boolean en;
    private final String[] suffix;
    private final int[][] qualities;

    static Jam load(InputStream stream,boolean en) throws Exception {
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        byte[] block=new byte[8192];
        int n;
        while((n=stream.read(block))!=-1){
            if(data.size()+n>1024*1024)throw new IOException("jam.json is too large");
            data.write(block,0,n);
        }
        return new Jam(new JSONObject(new String(data.toByteArray(),StandardCharsets.UTF_8)),en);
    }
    private Jam(JSONObject j,boolean english) throws Exception {
        if(j.getInt("schema")!=1)throw new IOException("Unknown jam schema");
        en=english;
        int l=en?1:0;
        JSONArray a=j.getJSONArray("styles");
        styles=new Style[a.length()];
        for(int i=0;i<styles.length;i++)styles[i]=new Style(a.getJSONObject(i),l);
        a=j.getJSONArray("moods");
        moods=new Mood[a.length()];
        for(int i=0;i<moods.length;i++)moods[i]=new Mood(a.getJSONObject(i),l);
        a=j.getJSONArray("tasks");
        tasks=new Task[a.length()];
        for(int i=0;i<tasks.length;i++)tasks[i]=new Task(a.getJSONObject(i),l);
        a=j.getJSONArray("chords");
        suffix=new String[a.length()];qualities=new int[a.length()][12];
        for(int q=0;q<a.length();q++){
            JSONArray row=a.getJSONArray(q);
            suffix[q]=row.getString(0);
            for(int d:ints(row.getJSONArray(1)))
                for(int pc=0;pc<12;pc++)qualities[q][pc]|=1<<((pc+d)%12);
        }
    }

    private static int[] ints(JSONArray a) throws Exception {
        int[] out=new int[a.length()];
        for(int i=0;i<out.length;i++)out[i]=a.getInt(i);
        return out;
    }
    static final class Style {
        final String id,name,play,guide;
        final int tonic,mood,minBpm,maxBpm;
        final int[] degrees;
        Style(JSONObject o,int lang) throws Exception {
            id=o.getString("id");name=o.getJSONArray("name").getString(lang);
            tonic=o.getInt("tonic");mood=o.getInt("mood");
            minBpm=o.getJSONArray("tempo").getInt(0);maxBpm=o.getJSONArray("tempo").getInt(1);
            degrees=ints(o.getJSONArray("degrees"));
            StringBuilder b=new StringBuilder();
            JSONArray tips=o.getJSONArray("play");
            for(int i=0;i<tips.length();i++){
                if(i>0)b.append('\n');
                b.append(tips.getJSONArray(i).getString(lang));
            }
            play=b.toString();
            b.setLength(0);
            b.append(lang==0?"Пример в тональности ":"Example in ").append(NOTES[tonic]);
            tips=o.getJSONArray("tips");
            JSONArray tracks=o.getJSONArray("tracks");
            for(int i=0;i<tips.length();i++){
                b.append('\n').append(lang==0?"Дорожка ":"Track ").append(tracks.getInt(i));
                b.append(" · ").append(tips.getJSONArray(i).getString(lang));
            }
            guide=b.toString();
        }
    }
    static final class Mood {
        final String name,scale;
        final int colour;
        final int[] intervals,chordScale;
        final int[] sets=new int[12];
        Mood(JSONObject o,int lang) throws Exception {
            name=o.getJSONArray("name").getString(lang);scale=o.getJSONArray("scale").getString(lang);
            intervals=ints(o.getJSONArray("intervals"));chordScale=ints(o.getJSONArray("chordScale"));
            colour=o.getInt("colour");
            for(int pc=0;pc<12;pc++)for(int d:intervals)sets[pc]|=1<<((pc+d)%12);
        }
    }
    static final class Task {
        final String id,name,goal,tip;
        final int points;
        Task(JSONObject o,int lang) throws Exception {
            id=o.getString("id");name=o.getJSONArray("name").getString(lang);
            goal=o.getJSONArray("goal").getString(lang);tip=o.getJSONArray("tip").getString(lang);
            points=o.getInt("points");
        }
    }

    // Match the bass first, then the other possible roots in source quality
    // order. A slash marks the inversion, not a second chord.
    private String identify(int pcs,int bass){
        if(Integer.bitCount(pcs)<2)return "";
        for(int q=0;q<suffix.length;q++)if(qualities[q][bass]==pcs)return NOTES[bass]+suffix[q];
        for(int q=0;q<suffix.length;q++){
            for(int roots=pcs;roots!=0;roots&=roots-1){
                int root=Integer.numberOfTrailingZeros(roots);
                if(qualities[q][root]==pcs)return NOTES[root]+suffix[q]+"/"+NOTES[bass];
            }
        }
        return "";
    }

    Session session(int style,int tonic,int mood,int task,int base){
        if(tonic<0||tonic>=12||base<0||base>127||task< -1)throw new IllegalArgumentException();
        return new Session(this,styles[style],tonic,moods[mood],mood,task<0?null:tasks[task],base);
    }
    static int low(int mask){return Integer.numberOfTrailingZeros(mask);}
    static int high(int mask){return 31-Integer.numberOfLeadingZeros(mask);}
    static int mod(int value){return Math.floorMod(value,12);}


    /** The original coach's short-term priorities. Onsets within 70 ms
     * represent one gesture. Release edges and UI polls never add notes. */
    private static final class Advice {
        private final int[] keys=new int[64],flags=new int[64];
        private final long[] at=new long[64];
        private int cursor,used,same,previous,tone;
        private long lastChord;
        private static final int SOUR=1,TRIP=2,CHORD=4;
        private static final int[] MOVES={3,4,5,1,0};
        void reset(){
            cursor=used=same=previous=tone=0;lastChord=-1;
        }
        void add(Session s,int attack,long now){
            boolean fresh=used==0||now-at[cursor]>=70;
            if(fresh){
                cursor=(cursor+1)%keys.length;
                used=Math.min(used+1,keys.length);at[cursor]=now;
                keys[cursor]=flags[cursor]=0;
            }
            keys[cursor]|=attack;
            if((attack&~s.scaleMask)!=0)flags[cursor]|=SOUR;
            if(s.offBeat)flags[cursor]|=TRIP;
            int chord=s.pcs(s.held);
            if(!s.chord.isEmpty()&&Integer.bitCount(chord)>=3
                    &&Integer.bitCount(keys[cursor])>=2&&(flags[cursor]&CHORD)==0){
                flags[cursor]|=CHORD;
                same=chord==previous&&lastChord>=0&&now-lastChord<=2000?same+1:1;
                previous=chord;lastChord=now;tone=s.pc(low(s.held));
            }
        }
        void choose(Session s,long now){
            if(used==0||now-at[cursor]>3000)return;
            int sour=0,trips=0,pitches=0,range=0,singles=0;
            for(int i=0;i<used;i++){
                int n=(cursor-i+keys.length)%keys.length;
                long age=now-at[n];
                if(age>6000)break;
                if(age<=4000){
                    if((flags[n]&SOUR)!=0)sour++;
                    if((flags[n]&TRIP)!=0)trips++;
                }
                if(Integer.bitCount(keys[n])==1){
                    if(singles<6)pitches|=1<<s.pc(low(keys[n]));
                    if(singles<10)range|=keys[n];
                    singles++;
                }
            }
            if(sour>=3){
                s.nextMask=(s.scaleMask>>s.root&4095)<<s.root;
                s.advice=s.tr("Несколько нот вне лада. Медленно сыграй ","Outside the scale. Slowly play ")+s.labels(s.nextMask);
            }else if(trips>=3){
                s.advice=s.tr("Пульс сбивается. Играй вдвое реже и считай до четырёх.",
                        "Uneven pulse. Play at half speed and count to four.");
            }else if(singles>=6&&Integer.bitCount(pitches)<=2&&Integer.bitCount(keys[cursor])==1){
                int available=s.scaleMask&~s.keys(pitches);
                if(available!=0){
                    s.nextMask=1<<s.nearest(s.last,available);
                    s.advice=s.tr("Одна-две ноты по кругу. Добавь ","One or two notes keep repeating. Add ")+s.labels(s.nextMask);
                }
            }else if(same>=3&&now-lastChord<=5000){
                StringBuilder alternatives=new StringBuilder();
                int count=0;
                for(int d:MOVES){
                    int root=(s.tonic+s.mood.chordScale[d])%12;
                    if(s.chordPcs[root]==previous)continue;
                    if(count==0)s.nextMask=s.chordMasks[root]&s.scaleMask;
                    else alternatives.append(s.tr(" или "," or "));
                    alternatives.append(s.chords[root]);
                    if(++count==2)break;
                }
                if(s.nextMask==0)s.nextMask=s.home;
                String name=s.chordPcs[tone]==previous?s.chords[tone]:s.tr("Аккорд","The chord");
                s.advice=name+s.tr(" уже звучал трижды. Попробуй "," has played three times. Try ")+alternatives;
            }else if(singles>=10&&high(range)-low(range)<=4&&(lastChord<0||now-lastChord>5000)){
                int choices=s.keys(s.chordPcs[s.tonic])&s.scaleMask;
                int upper=choices&~((1<<(high(range)+1))-1);
                s.nextMask=upper==0?Integer.highestOneBit(choices&((1<<low(range))-1)):Integer.lowestOneBit(upper);
                if(s.nextMask==0)s.nextMask=1<<s.root;
                s.advice=s.tr("Узкий диапазон. Сделай скачок на ","Narrow range. Leap to ")+s.labels(s.nextMask)
                        +s.tr(" и вернись по ступеням."," and walk back down the scale.");
            }else if(singles>=6&&(lastChord<0||now-lastChord>6000)){
                s.advice=s.tr("Попробуй мелодию над аккордом ","Try the melody over ")+s.chords[s.tonic]+
                        " · "+s.labels(s.home);
            }else if(singles==0&&lastChord>=0&&now-lastChord<4000){
                s.advice=s.tr("Разложи аккорд на отдельные ноты.","Play the chord tones one by one.");
            }else if(s.level>=3&&s.rank<2){
                s.advice=s.tr("Мастерство ","Skills ")+s.skills+"/7 · "+
                        (s.rank==0?s.tr("Удерживай 4 признака для виртуоза.","Keep 4 skills for Virtuoso.")
                            :s.tr("Удерживай 6 признаков для легенды.","Keep 6 skills for Legend."));
            }else if(s.level==2){
                s.advice=s.tr("Меняй аккорды под мелодией. Серия ","Change chords under the melody. Combo ")+s.combo;
            }else if(s.level==1){
                s.advice=s.tr("Чередуй разные ноты в ровном ритме. Серия ","Vary the notes while keeping time. Combo ")+s.combo;
            }
        }
    }

    static final class Session {
        final Jam catalog;
        final String[] chords=new String[12];
        final int[] chordMasks=new int[12],chordPcs=new int[12],progression;
        final String progressionText,taskText,why;
        final int tonic,base,scaleMask,colourMask,root,home,colour,bpm;
        final Style style;
        final Mood mood;
        final Task task;
        final String kind;
        private final int mode;
        private final JamCoach coach;
        private final Advice recent=new Advice();
        private int rank,skills,level;
        String chord="",detected="",advice="";
        int goalMask,nextMask,harmonyMask,done,total,combo,groove,held;
        boolean complete,offBeat;
        private int last,passing,heard,historyIndex,historyCount,anchor;
        private long lastAt,chordAt,pulseAt;
        private int period;
        private final int[] history=new int[12];

        Session(Jam catalog,Style style,int tonic,Mood mood,int mode,Task task,int base){
            this.catalog=catalog;this.style=style;this.tonic=tonic;this.mood=mood;
            this.mode=mode;this.task=task;this.base=base;kind=task==null?"":task.id;
            Arrays.fill(chords,"");
            root=mod(tonic-base);
            bpm=kind.equals("fast")?Math.max(120,tempo()):tempo();
            scaleMask=keys(mood.sets[tonic]);
            int[] s=mood.chordScale;
            for(int d=0;d<7;d++){
                int pc=(tonic+s[d])%12;
                int third=mod(s[(d+2)%7]-s[d]),fifth=mod(s[(d+4)%7]-s[d]);
                chords[pc]=NOTES[pc]+(fifth==6?"dim":fifth==8?"aug":third==3?"m":"");
                int key=mod(pc-base);
                if(key<4 && key+12+fifth<=26 && pc!=tonic)key+=12;
                chordMasks[pc]=((1<<third)|(1<<fifth)|1)<<key;
                chordPcs[pc]=pcs(chordMasks[pc]);
            }
            home=chordMasks[tonic];
            // Pentatonic scales have no designated colour note in SMK.
            // Give this task a real passing tone instead of an empty target.
            int passingTone=0;
            for(int d:mood.intervals)if((home&(1<<(root+d)))==0){passingTone=d;break;}
            colour=root+(mood.colour<0?passingTone:mood.colour);
            colourMask=keys(1<<pc(colour));
            progression=new int[style.degrees.length];
            StringBuilder names=new StringBuilder();
            for(int i=0;i<progression.length;i++){
                int pc=(tonic+s[style.degrees[i]])%12;
                progression[i]=chordMasks[pc];
                if(i>0)names.append(" · ");
                names.append(chords[pc]);
            }
            progressionText=names.toString();
            taskText=task==null?"":fill(task.goal);
            why=task==null?"":fill(task.tip);
            coach=new JamCoach(this);
            reset();
        }
        private int tempo(){return (style.minBpm+style.maxBpm)/2;}
        String tr(String ru,String en){return catalog.en?en:ru;}
        int pc(int key){return (base+key)%12;}
        int pcs(int keys){
            int mask=0;
            for(int k=keys;k!=0;k&=k-1)mask|=1<<pc(low(k));
            return mask;
        }
        int keys(int pcs){
            int out=0;
            for(int i=0;i<27;i++)if((pcs&(1<<pc(i)))!=0)out|=1<<i;
            return out;
        }
        int degree(int n){
            int size=mood.intervals.length;
            return root+12*Math.floorDiv(n,size)+mood.intervals[Math.floorMod(n,size)];
        }
        int triad(int d){return chordMasks[(tonic+mood.chordScale[d])%12];}
        int triadRoot(int mask){
            int p=pcs(mask);
            for(int k=0;k<12;k++)if(chordPcs[k]!=0&&chordPcs[k]==p)return k;
            return -1;
        }
        private String fill(String line){
            int one=0;
            for(int d:mood.intervals)one|=1<<(root+d);
            return line.replace("%T",NOTES[tonic]).replace("%H",labels(home))
                .replace("%S",labels(one)).replace("%C",NOTES[pc(colour)]);
        }
        private String labels(int mask){
            StringBuilder b=new StringBuilder();
            for(int k=mask;k!=0;k&=k-1){
                if(b.length()>0)b.append(" · ");
                b.append(NOTES[pc(low(k))]);
            }
            return b.toString();
        }
        int nearest(int key,int mask){
            for(int d=1;d<27;d++){
                if(key-d>=0&&(mask&(1<<(key-d)))!=0)return key-d;
                if(key+d<27&&(mask&(1<<(key+d)))!=0)return key+d;
            }
            return key;
        }
        int neighbour(int key,int direction){
            for(int k=key+direction;k>=0&&k<27;k+=direction)
                if((scaleMask&(1<<k))!=0)return k;
            return -1;
        }

        void reset(){
            held=combo=groove=period=passing=heard=historyCount=historyIndex=done=0;
            rank=skills=level=0;recent.reset();
            offBeat=complete=false;
            chord=detected="";
            last=anchor=-1;
            lastAt=chordAt=pulseAt=-1;
            harmonyMask=home;
            Arrays.fill(history,0);
            suggest(-1);
            coach.reset();
        }
        Lesson lesson(){
            String id="jam/"+style.id+"/"+tonic+"/"+mode+"/"+(task==null?"progression":kind);
            return coach.example(id);
        }

        private void detect(int attack){
            history[historyIndex]=pcs(attack);
            historyIndex=(historyIndex+1)%history.length;
            historyCount=Math.min(history.length,historyCount+1);
            int set=0;
            for(int i=0;i<historyCount;i++)set|=history[i];
            if(set==heard)return;
            heard=set;
            detected="";
            if(Integer.bitCount(set)<4)return;
            int first=low(history[historyCount<history.length?0:historyIndex]);
            int best=-1;
            for(Mood candidate:catalog.moods)for(int pc=0;pc<12;pc++){
                int scale=candidate.sets[pc];
                if((set&~scale)!=0 || (set&(1<<pc))==0)continue;
                int score=(set==scale?24:0)+(pc==first?8:0)+(pc==tonic?4:0)+(candidate==mood?2:0);
                if(score>best){best=score;detected=NOTES[pc]+" · "+candidate.scale;}
            }
        }
        int tier(int key){
            if(key<0||key>=27)return 0;
            int bit=1<<key;
            if((scaleMask&bit)==0)return 0;
            if((pcs(harmonyMask)&(1<<pc(key)))!=0)return 3;
            return (colourMask&bit)!=0?2:1;
        }
        void meter(int streak,int moodLevel,int rank,int skills){
            combo=streak;level=moodLevel;this.rank=rank;this.skills=skills;
            coach.meter(streak,moodLevel,rank,skills);
        }
        private void pulse(int attack,long now){
            long delay=pulseAt<0?0:now-pulseAt;
            if(pulseAt>=0&&delay<70)return;   // a rolled chord is one attack
            if(delay>2600){groove=period=combo=0;delay=0;}
            offBeat=period>0 && Math.abs(delay-period)>Math.max(55,period/4);
            if(delay>0)period=period==0||offBeat?(int)delay:(3*period+(int)delay)/4;
            if((attack&~scaleMask)!=0){combo=groove=0;}
            else if(offBeat){combo/=2;groove=1;}
            else {groove++;combo++;}
            pulseAt=now;
        }
        void update(int heldMask,long now){
            int old=held;
            held=heldMask&ALL;
            int attack=held&~old,release=old&~held;
            if(held!=old)chord=held==0?"":catalog.identify(pcs(held),pc(low(held)));
            if(!chord.isEmpty()&&Integer.bitCount(pcs(held))>=3){
                harmonyMask=held;chordAt=now;
            }else if(chordAt>=0&&now-chordAt>4000){
                harmonyMask=home;chordAt=-1;
            }
            if(attack!=0){
                pulse(attack,now);
                detect(attack);
                int key=high(attack);
                anchor=lastAt<0||now-lastAt>5000?-1:last;
                last=key;lastAt=now;
                passing=(pcs(harmonyMask)&(1<<pc(last)))==0?passing+1:0;
                recent.add(this,attack,now);
            }else if(last>=0&&now-lastAt>5000){
                last=-1;passing=0;detected="";
                historyCount=historyIndex=heard=0;
                recent.reset();
            }
            if(attack!=0||held!=old||lastAt>=0){
                suggest(last);
                recent.choose(this,now);
            }
            coach.accept(attack,release,now);
        }
        private void suggest(int k){
            int harmony=keys(pcs(harmonyMask))&scaleMask;
            if(harmony==0)harmony=keys(pcs(home))&scaleMask;
            String hint;
            if(k<0){
                nextMask=harmonyMask&scaleMask;
                if(nextMask==0)nextMask=home&scaleMask;
                hint=tr("Начни с опорной ноты","Start on a chord tone");
            }else{
                int down=neighbour(k,-1),up=neighbour(k,1);
                nextMask=(down<0?0:1<<down)|(up<0?0:1<<up);
                if((scaleMask&(1<<k))==0)hint=tr("Вернись в лад","Return to the scale");
                else if(anchor>=0&&Math.abs(k-anchor)>=5){
                    nextMask=1<<(k>anchor?down:up);
                    hint=tr("После скачка вернись на ступень","Step back after the leap");
                }else if((harmony&(1<<k))!=0)hint=tr("Задержись или шагни на","Hold or step to");
                else if(passing>=3||(colourMask&(1<<k))!=0){
                    nextMask=1<<nearest(k,harmony);
                    hint=tr("Разреши в опорную ноту","Resolve to a chord tone");
                }else hint=tr("Проходящая нота. Шагни на","Passing note. Move to");
            }
            advice=hint+" · "+labels(nextMask);
        }
    }
}
