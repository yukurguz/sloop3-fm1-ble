// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Read-only arrangement sketches. The 67 style assignments are exported
 * from SMK 0.14 FORM_OF. The nine FORMS are realised as playable SONG
 * entries, with one possible length chosen for every open-ended section.
 * Each P number is a role for all five tracks, never a command to the FM-1. */
final class JamForm {
    static final String[] IDS={"club","drop","song","loop","long","beat","classic","riff","jazz"};
    private static final String[] STYLES={
        "house techno trance psy tribal rave deephouse techhouse garage breaks hardtechno afro acid minimal",
        "dnb dubstep futurebass hardstyle edm psybass bigbeat gabber electrohouse tropical",
        "synthwave hyperpop nightcore eurodance chiptune disco synthpop italo bossa smooth rnb soul gospel",
        "lofi triphop vaporwave acidjazz neosoul",
        "ambient dub melodic chillout idm amapiano psydub kosmische nujazz",
        "trap phonk jersey electro drill",
        "classic ragtime",
        "metal funk fusion jazzfunk",
        "swing bebop cooljazz modal latinjazz"
    };
    private static final String[][] NAMES={
        {"Клубный грув","Кульминация и дроп","Куплет и припев","Вариации петли","Длинная дуга",
         "Бит и смена ритма","Тема и реприза","Рифф","Тема и соло"},
        {"Club groove","Build and drop","Verse and chorus","Loop variations","Long arc",
         "Beat and switch","Theme and return","Riff","Head and solos"}
    };
    // seq/seq.h, SEQ_NPAT, SEQ_SONG_BARS, SEQ_SONG
    static final int PATTERNS=8, MAX_BARS=64, MAX_LINES=96;
    static int recommend(String style){
        for(int i=0;i<STYLES.length;i++){
            for(String id:STYLES[i].split(" "))if(id.equals(style))return i;
        }
        return 0;
    }
    static String name(int form,boolean en){return NAMES[en?1:0][form];}

    static final class Line {
        final int pattern,start,bars;
        final String part;
        Line(int pattern,int start,int bars,String part){
            this.pattern=pattern;this.start=start;this.bars=bars;this.part=part;
        }
        int end(){return start+bars-1;}
    }
    final List<Line> lines=new ArrayList<>();
    final String title;
    final int bpm;
    private final boolean en;
    private final String[] parts=new String[PATTERNS+1];
    int bars;
    String tip;
    JamForm(int form,String style,int bpm,boolean english){
        en=english;this.bpm=bpm;
        title=name(form,en);
        switch(IDS[form]){
            case "club":club();break;
            case "drop":drop();break;
            case "song":song();break;
            case "loop":variations();break;
            case "long":arc();break;
            case "beat":beat();break;
            case "classic":classic();break;
            case "riff":riff();break;
            case "jazz":jazz("swing".equals(style));break;
            default:throw new IllegalArgumentException();
        }
    }
    String duration(){
        int seconds=(int)Math.round(bars*240.0/bpm);
        return String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
    }
    private String tr(String ru,String english){return en?english:ru;}
    private void roles(String[] ru,String[] english){
        String[] names=en?english:ru;
        System.arraycopy(names,0,parts,1,names.length);
    }
    private void add(int pattern,int span){
        if(pattern<1||pattern>PATTERNS||parts[pattern]==null||span<1||span>MAX_BARS||lines.size()>=MAX_LINES)
            throw new IllegalArgumentException("Invalid SONG line");
        lines.add(new Line(pattern,bars+1,span,parts[pattern]));
        bars+=span;
    }
    private void run(int span,int... patterns){for(int p:patterns)add(p,span);}

    private void club(){
        roles(new String[]{"Бочка и перкуссия","Добавь хэт","Введи бас","Бас и хлопок",
                "Главная тема","Тема с ответом","Провал без бочки","Тема с новым лидом"},
            new String[]{"Kick and percussion","Add hats","Bring in bass","Bass and clap",
                "Main theme","Theme with a reply","Kickless breakdown","Theme with new lead"});
        run(8,1,2,3,4,5,6,5,6);
        add(7,16);
        run(8,5,8,6,8,3,1);
        tip=tr("Меняй одну деталь каждые 8 тактов. Убери бочку только в P7. После возвращения темы постепенно сними партии.",
               "Change one detail every 8 bars. Drop the kick only in P7. After the theme returns, peel the layers away.");
    }
    private void drop(){
        roles(new String[]{"Вступление","Дробь и подъём","Первый дроп","Передышка","Вторая подводка","Новый ритм баса","Выход"},
            new String[]{"Intro","Roll and rise","First drop","Breather","Second build","New bass rhythm","Outro"});
        run(8,1,2);add(3,16);run(8,4,5);add(6,16);add(7,4);
        tip=tr("Сделай подводки P2 и P5 по 8 тактов. Облегчи бас и оставь последнюю долю пустой. В дропе верни низ, а в P6 смени рисунок.",
               "Make P2 and P5 eight bars long. Thin out the bass and leave the final beat empty. Bring the low end back in the drop and change its rhythm in P6.");
    }
    private void song(){
        roles(new String[]{"Вступление","Куплет из двух-трёх партий","Припев всем составом","Куплет с новой деталью","Бридж в другой краске"},
            new String[]{"Intro","Verse with two or three parts","Full chorus","Verse with a new detail","Contrasting bridge"});
        add(1,8);add(2,16);add(3,8);add(4,16);run(8,3,5);add(3,16);
        tip=tr("Подними мелодию припева, расширь аккорды и уплотни ударные. Для последнего припева повтори P3 вдвое дольше.",
               "Raise the chorus melody, open up the chords and fill out the drums. Let P3 run twice as long for the final chorus.");
    }
    private void variations(){
        roles(new String[]{"Только аккорды","Аккорды и бит","Введи бас","Ответ мелодии","Мелодия октавой выше","Фильтр открыт","Без бочки"},
            new String[]{"Chords only","Chords and beat","Bring in bass","Melodic answer","Melody up an octave","Open filter","Kick out"});
        // SMK gives minutes, not a fixed number of bars. Aim for 2:30.
        int count=Math.max(4,(int)Math.round(bpm*150.0/(240*8)));
        int[] sequence={3,4,5,6,4,7};
        run(8,1,2);
        for(int i=0;i<count-3;i++)add(sequence[i%sequence.length],8);
        add(1,8);
        tip=tr("Начни с петли на 4 или 8 тактов. Меняй по одной детали каждые 8 тактов. Последний круг оставь на одних аккордах.",
               "Start with a four- or eight-bar loop. Change a single detail every eight bars. Leave just the chords for the last round.");
    }
    private void arc(){
        roles(new String[]{"Воздух и одна нота","Входит пэд","Появляется пульс","Пульс с басом",
                "Провал почти до тишины","Все партии","Уходит бас","Долгий хвост пэда"},
            new String[]{"Air and one note","Pad enters","Pulse arrives","Pulse with bass",
                "Almost silent","Full texture","Bass falls away","Long pad tail"});
        // Target 7:30 with changes spaced 16–32 bars apart.
        int blocks=Math.max(8,(int)Math.round(bpm*450.0/(240*16)));
        int n=Math.max(8,(blocks+1)/2);
        for(int i=0;i<n;i++){
            int part;
            if(i<2)part=i+1;
            else if(i<n/2)part=3+i%2;
            else if(i==n/2)part=5;
            else if(i==n-2)part=7;
            else if(i==n-1)part=8;
            else part=(i-n/2)%2==1?6:4;
            add(part,i<blocks-n?32:16);
        }
        tip=tr("Вводи слои каждые 16–32 такта. Запиши плавное движение фильтра по шагам. После тихой середины верни весь состав и оставь длинное затухание.",
               "Bring in layers every 16–32 bars. Use filter locks for gradual movement. Return to the full texture after the quiet middle, then let the tail fade.");
    }
    private void beat(){
        roles(new String[]{"Мелодия без баса","Основной бит","Вдвое реже или без бочки","Бит с новой перкуссией"},
            new String[]{"Melody without bass","Main beat","Half-time or kick out","Beat with new percussion"});
        add(1,bpm<64?4:8);add(2,16);
        int rounds=1+Math.max(0,(int)Math.round((bpm*150.0/240-bars-24)/24));
        for(int i=0;i<rounds;i++){add(3,8);add(i%2==0?4:2,16);}
        tip=tr("В паузах оставляй мелодию одну. Верни бит и бас одновременно. В P3 прореди удары при том же BPM. Для резкой концовки останови воспроизведение после последней строки.",
               "Leave the melody alone in the gaps. Bring beat and bass back together. Space out the hits in P3 at the same BPM. Stop after the final line for a sharp ending.");
    }
    private void classic(){
        roles(new String[]{"Тема","Контрастная середина","Возврат с концом на тонике"},
            new String[]{"Theme","Contrasting middle","Return ending on tonic"});
        run(16,1,2,3);
        tip=tr("Возьми тему на 8 тактов. Повтори её дважды, смени гармонию в середине и верни тему с другим басом. Конец P3 оставь на тонике.",
               "Write an eight-bar theme. Play it twice, change harmony in the middle and return with a different bass. Land on the tonic in P3.");
    }
    private void riff(){
        roles(new String[]{"Рифф соло","Куплет на риффе","Новый рифф","Тяжёлый возврат","Брейкдаун в полтемпа","Главный рифф в финале"},
            new String[]{"Solo riff","Verse over the riff","New riff","Heavy return","Half-time breakdown","Main riff finale"});
        add(1,4);add(2,16);run(8,3,4,5,6);
        tip=tr("Смести последнюю долю риффа перед возвратом. В P5 удвой интервалы между ударами, сохранив BPM. Дай паузу перед финалом.",
               "Shift the last beat of the riff before the return. Double the spacing of the drum hits in P5 at the same BPM. Leave a gap before the finale.");
    }
    private void jazz(boolean blues){
        roles(new String[]{"Тема A","Тема B","Завершение темы","Соло над A","Соло над B","Конец соло","Ответ солиста","Ответ ударных"},
            new String[]{"Head A","Head B","Head ending","Solo over A","Solo over B","Solo ending","Soloist trades","Drums answer"});
        int span=blues?4:8;
        int[] head=blues?new int[]{1,2,3}:new int[]{1,1,2,3};
        run(span,head);
        for(int p:head)add(p+3,span);
        run(4,7,8,7,8);
        run(span,head);
        tip=tr("Сохрани гармонию P1–P3 в P4–P6 и запиши поверх соло. Начни с редких нот и поднимайся выше. Перед возвращением темы обменивайся фразами с ударными по четыре такта.",
               "Keep the P1–P3 harmony in P4–P6 and add a solo. Start sparsely, climbing higher. Trade four-bar phrases with the drums before the head returns.");
    }
}
