// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.*;
import android.content.res.Configuration;
import android.os.*;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.*;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.function.Consumer;

/** Live free play. Only physical edges and manual key taps enter the coach.
 * The wheel and local previews never inject performance events. */
public final class JamActivity extends Studio implements TrainerLink.Listener {
    private static final int PHONE_BASE=53;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final TrainerKeysAudio sound=new TrainerKeysAudio();
    private SharedPreferences prefs;
    private PracticeStats.Jam stats;
    private MascotGrade grade;
    private UsbKeys usb;
    private boolean midi;
    private Jam jam;
    private Jam.Session s;
    private int style,tonic,mood,task=-1,selected=-1,base=PHONE_BASE,held;
    private int formStyle=-1,form;
    private boolean english,lights,active,wireless,syncing,blocked,bound;
    private int cue,lastBright=-1,lastDim=-1;
    private long lastEvent;
    private final RadioClock radioClock=new RadioClock();
    private int preview;
    private Intent pendingLesson;
    private LiveService live;
    private JamWheel wheel;
    private Button genre,mode,root,job,source,light,sequence;
    private TextView advice,notes,progress,goal,score;
    private ProgressBar challenge;
    private TrainerKeys keys;
    private MascotStage stage;
    private String message="";
    private final Consumer<byte[]> mix=data->{
        if(!active || !wireless)return;
        if(data==null)stage.clearMix();else stage.accept(data);
    };
    private final ServiceConnection owner=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName n,IBinder token){
            live=((LiveService.Local)token).service();
        }
        @Override public void onServiceDisconnected(ComponentName n){
            live=null;
            if(wireless)onEnd(tr("Связь с FM-1 прервана.","FM-1 disconnected."));
        }
    };
    private String tr(String ru,String en){return english?en:ru;}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        prefs=getSharedPreferences("practice",MODE_PRIVATE);
        english=prefs.getBoolean("english",false);
        lights=prefs.getBoolean("jam/lights",true);
        try(InputStream in=getAssets().open("jam.json")){
            jam=Jam.load(in,english);
        }catch(Exception unavailable){
            toast(tr("Для свободной игры нужен комплект уроков.","Free play requires the lesson pack."));
            finish();return;
        }
        usb=new UsbKeys(this,new UsbKeys.Listener(){
            @Override public void edge(int key,boolean down,int whenMs){
                if(!active || !midi)return;
                // MIDI receive time is on the nanoTime clock. Use a relative
                // delta so a wrap of the 32-bit ms field is harmless.
                int age=(int)(System.nanoTime()/1_000_000L)-whenMs;
                JamActivity.this.edge(key,down,SystemClock.elapsedRealtime()-Math.max(0,age));
                render();
            }
            @Override public void reset(int mask){
                if(!active || !midi)return;
                held=mask;rebuild();
            }
            @Override public void lost(String reason){
                if(!active || !midi)return;
                usePhone();toast(reason);
            }
            @Override public void notice(String hint){
                if(active && midi){message=hint;render();}
            }
        });
        stats=new PracticeStats.Jam(this);
        for(int i=0;i<jam.styles.length;i++)if(jam.styles[i].id.equals(stats.style()))style=i;
        for(int i=0;i<jam.tasks.length;i++)if(jam.tasks[i].id.equals(stats.task()))task=i;
        tonic=stats.tonic();mood=stats.mode();
        if(tonic<0 || tonic>=12)tonic=jam.styles[style].tonic;
        if(mood<0 || mood>=jam.moods.length)mood=jam.styles[style].mood;
        setup();
        layout();
    }
    @Override protected void onStart(){
        super.onStart();
        if(s!=null)bound=bindService(new Intent(this,LiveService.class),owner,BIND_AUTO_CREATE);
    }
    @Override protected void onResume(){
        super.onResume();
        if(s==null)return;
        active=true;
        ui.post(clock);
    }
    @Override protected void onPause(){
        active=false;
        pendingLesson=null;
        ui.removeCallbacksAndMessages(null);
        if(s!=null){
            stopPreview();
            keys.release();
            sound.stop();
            usePhone();
        }
        super.onPause();
    }
    @Override protected void onStop(){
        if(usb!=null)usb.close();
        if(bound)unbindService(owner);
        bound=false;live=null;
        super.onStop();
    }
    @Override protected void onDestroy(){
        if(usb!=null)usb.close();
        if(stats!=null)stats.close();
        super.onDestroy();
    }
    @Override public void onConfigurationChanged(Configuration cfg){
        super.onConfigurationChanged(cfg);
        if(s!=null){
            if(!wireless)keys.release();
            layout();
        }
    }
    private void setup(){
        stats.select(jam.styles[style].id,tonic,mood,task<0?"":jam.tasks[task].id);
        rebuild();
    }
    private void rebuild(){
        stopPreview();
        grade=new MascotGrade();
        stats.reanchor();
        if(stage!=null)stage.quality(-1,-1,0,MascotGrade.NONE,english);
        s=jam.session(style,tonic,mood,task,base);
        s.meter(0,0,0,0);
        selected=-1;blocked=held!=0;message="";lastEvent=0;
        lastBright=lastDim=-1;
        if(wheel!=null){labels();render();}
    }

    private void layout(){
        Configuration cfg=getResources().getConfiguration();
        int w=cfg.screenWidthDp,h=cfg.screenHeightDp;
        boolean compact=h<530,split=w>=610 || compact && w>=520;
        int edge=dp(Math.max(w<360?8:12,(w-1024)/2));
        LinearLayout page=box(null,false);
        page.setPadding(edge,dp(2),edge,dp(5));
        // On a short landscape display keep the entire wheel beside the
        // selectors and advice. Only the keys span the full width there.
        boolean side=split && h<620;
        LinearLayout left=null,main=page;
        if(side){
            LinearLayout pair=box(page,true);
            pair.setLayoutParams(new LinearLayout.LayoutParams(-1,0,1));
            left=column(pair,.45f);
            gap(pair,8);
            main=box(pair,false);
            main.setLayoutParams(new LinearLayout.LayoutParams(0,-1,.55f));
        }
        LinearLayout bar=box(main,true);
        iconButton(bar,tr("Назад","Back"),R.drawable.trainer_back,INK,this::finish);
        boolean narrow=side?w<680:w<350;
        TextView title=heading(bar,narrow?tr("Джем","Jam"):tr("Свободная игра","Free play"),narrow?17:20);
        weight(title);truncate(title,2);
        score=text(bar,"",14,GOLD,true);pixel(score);
        score.setMaxWidth(dp(narrow?104:134));truncate(score,2);
        score.setPadding(dp(5),dp(5),dp(5),dp(5));
        score.setBackground(frame(PANEL,0xff6c477a));
        score.setOnClickListener(v->details());
        iconButton(bar,tr("Как играть","How to play"),R.drawable.ic_info,CYAN,this::help);

        // The instrument remains reachable when longer task text scrolls.
        LinearLayout body=box(main,true);body.setGravity(Gravity.TOP);
        body.setLayoutParams(new LinearLayout.LayoutParams(-1,0,1));
        if(split && !side){left=column(body,.45f);gap(body,10);}
        LinearLayout right=column(body,split && !side?.55f:1);
        LinearLayout selectors=box(right,true);
        genre=choice(selectors,MINT,()->pick(0),1f);gap(selectors,5);
        mode=choice(selectors,VIOLET,()->pick(1),1.12f);gap(selectors,5);
        root=choice(selectors,GOLD,()->pick(2),.53f);
        LinearLayout tasks=box(right,true);top(tasks,5);
        job=choice(tasks,INK,()->pick(3),1);
        gap(tasks,5);
        iconButton(tasks,tr("Начать заново","Start over"),R.drawable.trainer_retry,PINK,()->{
            if(held!=0){toast(releaseText());return;}
            rebuild();
        });
        wheel=new JamWheel(this,this::choose);
        wheel.setContentDescription(tr("Квинтовый круг. Сбросить выбранный аккорд.",
                "Circle of fifths. Clear selected chord."));
        LinearLayout holder=split?left:right;
        int maxHeight=h-(side?(compact?140:160):326);
        int diameter=split?Math.max(184,Math.min(350,Math.min(maxHeight,(int)(w*.43f)))):
                Math.max(224,Math.min(w-28,Math.min(300,h-668)));
        holder.addView(wheel,new LinearLayout.LayoutParams(-1,dp(diameter)));top(wheel,5);
        LinearLayout listen=box(holder,true);
        notes=text(listen,"",15,MINT,true);pixel(notes);weight(notes);notes.setGravity(Gravity.CENTER);
        truncate(notes,2);
        iconButton(listen,tr("Послушать аккорд","Hear chord"),R.drawable.trainer_play,GOLD,this::previewChord);
        iconButton(listen,tr("Выбрать аккорд","Choose chord"),R.drawable.ic_menu,VIOLET,this::chords);
        LinearLayout panel=box(right,false);panel.setPadding(dp(11),dp(10),dp(11),dp(10));
        panel.setBackground(frame(PANEL,0xff7552af));top(panel,5);
        progress=text(panel,"",13,GOLD,true);pixel(progress);
        challenge=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        panel.addView(challenge,-1,dp(9));top(challenge,6);
        goal=text(panel,"",14,INK,false);top(goal,5);
        panel.setOnClickListener(v->details());
        LinearLayout guides=box(panel,true);top(guides,4);
        Button tip=choice(guides,VIOLET,this::details,1.58f);
        tip.setText(tr("Как играть этот стиль","How to play this style"));
        gap(guides,5);
        Button plan=choice(guides,GOLD,this::songForm,1);
        plan.setText(tr("Форма SONG","Song form"));
        stage=new MascotStage(this);
        right.addView(stage,-1,dp(compact?66:82));top(stage,6);

        sequence=action(right,"",true,this::lesson);
        leading(sequence,R.drawable.trainer_play,DARK,19);top(sequence,6);
        LinearLayout paths=box(right,true);top(paths,5);
        Button guide=action(paths,tr("Советы SLOOP","SLOOP tips"),false,this::coach);weight(guide);
        gap(paths,6);
        Button library=action(paths,tr("Каталог","Catalogue"),false,this::library);weight(library);
        leading(library,R.drawable.ic_folder,MINT,18);gap(right,10);
        LinearLayout footer=box(main,false);
        LinearLayout inputs=box(footer,true);
        source=action(inputs,"",false,this::chooseInput);weight(source);
        gap(inputs,6);
        light=action(inputs,"",false,()->{
            lights=!lights;
            prefs.edit().putBoolean("jam/lights",lights).apply();
            render();
        });weight(light);
        advice=text(footer,"",compact?13:14,INK,false);truncate(advice,2);
        advice.setLines(2);advice.setGravity(Gravity.CENTER_VERTICAL);
        advice.setPadding(dp(6),dp(1),dp(6),dp(1));
        advice.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
        advice.setOnClickListener(v->details());
        keys=new TrainerKeys(this);keys.english(english);keys.onKey(wireless||midi?null:this::tap);
        page.addView(keys,-1,dp(compact?76:h<700?90:110));
        labels();render();
        setContentView(page);
    }
    private ScrollView scrollArea(){
        ScrollView scroll=new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setScrollbarFadingEnabled(false);
        scroll.setScrollBarStyle(android.view.View.SCROLLBARS_INSIDE_INSET);
        if(Build.VERSION.SDK_INT>=29){
            android.graphics.drawable.GradientDrawable thumb=new android.graphics.drawable.GradientDrawable();
            thumb.setColor(VIOLET);thumb.setSize(dp(3),dp(24));
            scroll.setVerticalScrollbarThumbDrawable(thumb);
        }
        return scroll;
    }
    private LinearLayout column(LinearLayout body,float weight){
        ScrollView scroll=scrollArea();
        body.addView(scroll,new LinearLayout.LayoutParams(0,-1,weight));
        LinearLayout list=box(null,false);list.setGravity(Gravity.TOP);
        scroll.addView(list,-1,-2);
        return list;
    }
    private Button choice(LinearLayout parent,int color,Runnable action,float weight){
        Button b=action(parent,"",false,action);
        b.setLayoutParams(new LinearLayout.LayoutParams(0,-2,weight));
        b.setPadding(dp(5),dp(4),dp(5),dp(4));
        b.setTextColor(color);b.setTextSize(14);truncate(b,2);
        return b;
    }
    private String category(int kind){
        switch(kind){
            case 0:return tr("Стиль","Style");
            case 1:return tr("Лад","Mode");
            case 2:return tr("Тоника","Tonic");
            default:return tr("Задание","Challenge");
        }
    }
    private String free(){return tr("Без задания","No challenge");}
    private void labels(){
        Jam.Style item=jam.styles[style];
        genre.setText(item.name);mode.setText(jam.moods[mood].name);
        root.setText(Jam.NOTES[tonic]);job.setText(task<0?free():jam.tasks[task].name);
        Button[] labels={genre,mode,root,job};
        for(int i=0;i<labels.length;i++)labels[i].setContentDescription(category(i)+", "+labels[i].getText());
        leading(job,R.drawable.trainer_trophy,task<0?SUB:GOLD,17);
        stage.setStyle(item.id);
        goal.setText(task<0?s.progressionText:s.taskText);
        show(challenge,task>=0);challenge.setMax(Math.max(1,s.total));
        sequence.setText(task<0?tr("Разучить прогрессию","Practice progression"):tr("Разучить пример","Practice example"));
        source.setText(midi?"USB MIDI":wireless?"FM-1":tr("Экран","Screen"));
        leading(source,wireless?R.drawable.ic_bluetooth:midi?R.drawable.trainer_keys:R.drawable.trainer_phone,MINT,17);
    }
    private void pick(int kind){
        String[] rows;
        int index;
        if(kind==0){
            rows=new String[jam.styles.length];index=style;
            for(int i=0;i<rows.length;i++){
                Jam.Style choice=jam.styles[i];
                rows[i]=choice.name+"  ·  "+choice.minBpm+"–"+choice.maxBpm+" BPM";
            }
        }else if(kind==1){
            rows=new String[jam.moods.length];index=mood;
            for(int i=0;i<rows.length;i++)rows[i]=jam.moods[i].name;
        }else if(kind==2){rows=Jam.NOTES;index=tonic;}
        else{
            rows=new String[jam.tasks.length+1];rows[0]=free();index=task+1;
            for(int i=1;i<rows.length;i++)rows[i]=jam.tasks[i-1].name+"  +"+jam.tasks[i-1].points;
        }
        new PixelDialog(this).setTitle(category(kind)+"  ·  "+(kind==3?jam.tasks.length:rows.length)).setSingleChoiceItems(rows,index,(dialog,i)->{
            dialog.dismiss();
            if(i==index)return;
            if(kind==0){style=i;mood=jam.styles[i].mood;tonic=jam.styles[i].tonic;}
            else if(kind==1)mood=i;
            else if(kind==2)tonic=i;
            else task=i-1;
            setup();
        }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }
    private String rank(){
        return stats.rank()>=2?tr("Легенда","Legend"):stats.rank()==1?tr("Виртуоз","Virtuoso"):"";
    }
    /** A recipe to follow manually. Viewing or changing the suggested
     * arrangement has no effect on the project, transport or practice. */
    private void songForm(){
        Jam.Style genre=jam.styles[style];
        if(formStyle!=style){formStyle=style;form=JamForm.recommend(genre.id);}
        JamForm plan=new JamForm(form,genre.id,(genre.minBpm+genre.maxBpm)/2,english);
        ScrollView scroll=scrollArea();
        LinearLayout list=box(null,false);list.setGravity(Gravity.TOP);
        list.setPadding(dp(18),dp(5),dp(18),dp(12));scroll.addView(list,-1,-2);
        pixel(text(list,genre.name+" · "+plan.bpm+" BPM · ≈ "+plan.duration(),16,MINT,true));
        text(list,"LINES "+plan.lines.size()+"  ·  "+tr("Тактов ","Bars ")+plan.bars+"  ·  4/4",14,INK,true);
        TextView progression=text(list,s.progressionText,15,VIOLET,true);top(progression,5);
        TextView note=text(list,tr("Пример для ручной сборки. Проект не меняется.",
                "A manual arrangement example. Your project stays unchanged."),13,SUB,false);top(note,6);
        LinearLayout strip=box(list,true);top(strip,10);
        int[] colors={MINT,VIOLET,GOLD,PINK,CYAN,0xffff9f71,0xffb5ec70,0xff9cbcff};
        for(JamForm.Line line:plan.lines){
            android.view.View bar=new android.view.View(this);
            bar.setBackgroundColor(colors[line.pattern-1]);
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(8),line.bars);
            p.setMarginEnd(dp(1));strip.addView(bar,p);
        }
        int index=0;
        for(JamForm.Line line:plan.lines){
            String label="LINE "+(++index)+"   ·   P"+line.pattern+"   ·   BARS "+line.bars;
            TextView info=text(list,label,14,colors[line.pattern-1],true);pixel(info);top(info,10);
            TextView caption=text(list,line.start+"–"+line.end()+"   "+line.part,14,INK,false);
            top(caption,2);gap(list,6);rule(list,0);
        }
        top(heading(list,tr("Развитие","Development"),17),10);
        top(text(list,plan.tip,14,INK,false),4);
        top(heading(list,tr("На FM-1","On FM-1"),17),12);
        String steps=tr(
            "1. Выбери «Экран» в джеме. На FM-1 работай в копии проекта с выключенной записью. Подготовь указанные варианты P1–P8. На сетке 1/16 паттерн вмещает до 8 тактов и повторяется в длинной строке.\n\n"+
            "2. На TRACKS нажми SAVE один раз. Проверь SONG 2/3 и ALL. Если видно THIS TRACK, нажми 15-ю белую клавишу слева.\n\n"+
            "3. Ручкой 4 задай LINES "+plan.lines.size()+". Уменьшение LINES удаляет строки с конца. Для каждой строки задай LINE ручкой 1, PAT ручкой 2 и BARS ручкой 3.\n\n"+
            "4. Выбери LINE 1. Если видишь LOOP, переключи в SONG 13-й белой клавишей. Нажми PLAY для прослушивания.",
            "1. Choose Screen in Jam. Work in a project copy with recording off. Prepare the indicated variations P1–P8. On a 1/16 grid, a pattern holds up to 8 bars and repeats in a longer line.\n\n"+
            "2. From TRACKS press SAVE once. Check for SONG 2/3 and ALL. If it says THIS TRACK, press white key 15 from the left.\n\n"+
            "3. Use knob 4 to set LINES to "+plan.lines.size()+". Lowering LINES removes rows from the end. On each row, use knob 1 for LINE, knob 2 for PAT and knob 3 for BARS.\n\n"+
            "4. Select LINE 1. If LOOP is shown, press white key 13 to switch to SONG. Press PLAY to listen.");
        top(text(list,steps,14,SUB,false),4);
        new PixelDialog(this).setTitle(plan.title).setView(scroll)
                .setNegativeButton(tr("Сменить форму","Change form"),(dialog,which)->pickForm())
                .setPositiveButton(tr("Закрыть","Close"),null).show();
    }
    private void pickForm(){
        String[] choices=new String[JamForm.IDS.length];
        int preferred=JamForm.recommend(jam.styles[style].id);
        for(int i=0;i<choices.length;i++)choices[i]=JamForm.name(i,english)
                +(i==preferred?"  ·  "+jam.styles[style].name:"");
        new PixelDialog(this).setTitle(tr("Форма трека","Song form"))
                .setSingleChoiceItems(choices,form,(dialog,index)->{
                    dialog.dismiss();form=index;songForm();
                }).setNegativeButton(tr("Назад","Back"),(dialog,which)->songForm()).show();
    }
    private void details(){
        Jam.Style row=jam.styles[style];
        String content=(task<0?"":s.taskText+"\n"+s.why+"\n\n")+s.advice+"\n\n"+
                (s.detected.isEmpty()?"":tr("Похоже на ","Sounds like ")+s.detected+"\n\n")+
                Jam.NOTES[tonic]+" · "+jam.moods[mood].name+"\n"+jam.moods[mood].scale+"\n"+
                s.progressionText+"\n\n"+row.play+"\n\n"+row.guide+"\n\n"+
                (rank().isEmpty()?"":rank()+"  ·  ")+stats.points()+" XP\n"+
                tr("Серия ","Streak ")+stats.combo()+tr("  ·  Навыки ","  ·  Skills ")+stats.skills()+" / 7";
        new PixelDialog(this).setTitle(row.name+" · "+row.minBpm+"–"+row.maxBpm+" BPM")
                .setMessage(content).setPositiveButton(android.R.string.ok,null).show();
    }
    private void help(){
        new PixelDialog(this).setTitle(tr("Квинтовый круг","Circle of fifths"))
            .setMessage(tr("Внешний круг меняет тонику. Внутренний показывает аккорды лада. Коснись аккорда для подсветки, центра для сброса. Ромбики указывают целевые ноты.\n\nСыграй на экране или выбери FM-1. Для подсветки подключи LIVE, выйди в музыку через HOME и выбери мелодическую дорожку без ARP и CHORD. Отключи запись.\n\nКнопка ▶ играет пример на телефоне. Сыгранные примеры не влияют на счёт.",
                "Tap the outer ring to set the tonic. Tap an inner chord for a hint or the centre to clear it. Diamonds mark target notes.\n\nPlay on screen or select FM-1. For key lights, connect LIVE, press HOME to return to music, and choose a melodic track with ARP, CHORD and recording off.\n\n▶ previews a chord on the phone. Previews never affect your score."))
            .setPositiveButton(android.R.string.ok,null).show();
    }
    private void chords(){
        int[] values=new int[12];int count=0;
        for(int i=0;i<12;i++)if(s.chordMasks[i]!=0)values[count++]=i;
        String[] labels=new String[count+1];labels[0]=tr("Следовать советам","Follow suggestions");
        for(int i=0;i<count;i++){
            int pc=values[i];
            labels[i+1]=s.chords[pc]+"   ·   "+TrainerLayout.names(base,s.chordMasks[pc]);
        }
        new PixelDialog(this).setTitle(tr("Аккорды лада","Chords in this mode"))
                .setItems(labels,(dialog,i)->choose(i==0?JamWheel.Map.CENTER:12+values[i-1]))
                .setNegativeButton(tr("Отмена","Cancel"),null).show();
    }
    private void choose(int index){
        if(index==JamWheel.Map.CENTER){selected=-1;render();return;}
        if(index<12){
            if(index==tonic){selected=-1;render();return;}
            tonic=index;setup();return;
        }
        int pc=index-12;
        if(s.chordMasks[pc]==0){
            toast(tr("Нет трезвучия в этом ладу. Выбери другую ступень.",
                    "No triad on that degree. Pick a different one."));return;
        }
        selected=pc==selected?-1:pc;render();
    }

    private void library(){
        if(BundledMusic.available(this))startActivity(new Intent(this,MusicFolderActivity.class).putExtra("bundled",true));
        else startActivity(new Intent(this,DriveActivity.class));
    }
    private void coach(){
        Jam.Style j=jam.styles[style];
        startActivity(new Intent(this,ProjectCoachActivity.class).putExtra("jamBpm",s.bpm).putExtra("jamStyleIndex",style)
                .putExtra("jamStyle",j.name).putExtra("jamLow",j.minBpm).putExtra("jamHigh",j.maxBpm));
    }
    private void lesson(){
        if(pendingLesson!=null || syncing)return;
        // USB input is owned by this foreground Activity. A touch exercise
        // uses the phone's F3 origin even if MIDI calibration was shifted.
        Lesson part=midi?jam.session(style,tonic,mood,task,PHONE_BASE).lesson():s.lesson();
        if(part==null || part.steps.length==0){
            toast(tr("Выбери другой лад для упражнения.","Pick another mode for this exercise."));return;
        }
        try{
            JSONObject obj=new JSONObject().put("id",part.id).put("title",part.title).put("hint",part.hint)
                    .put("stage",part.stage).put("kind",part.kind).put("bpm",part.bpm);
            JSONArray steps=new JSONArray();
            for(int[] row:part.steps){
                JSONArray entry=new JSONArray();
                for(int value:row)entry.put(value);
                steps.put(entry);
            }
            obj.put("steps",steps);
            Intent i=new Intent(this,TrainerActivity.class).putExtra("exercise",obj.toString())
                    .putExtra("jamWireless",wireless);
            // Wait for the actual TRAIN end acknowledgement before starting
            // a second listener. Never share two simultaneous note streams.
            if(wireless && live!=null){
                pendingLesson=i;message=tr("Открываю упражнение…","Opening exercise…");
                send(0,0);live.trainEnd();render();
            }else{
                if(midi)toast(tr("Упражнение откроется на экране.","Exercise will open in touch mode."));
                startActivity(i);
            }
        }catch(JSONException invalid){
            toast(tr("Не удалось создать упражнение.","Could not create exercise."));
        }
    }

    private String releaseText(){return tr("Отпусти клавиши","Release all keys");}
    private final Runnable stop=()->{stopPreview();render();};
    private void previewChord(){
        if(preview!=0){stopPreview();render();return;}
        if(held!=0){toast(releaseText());return;}
        int notes=s.chordMasks[selected<0?tonic:selected];
        if(notes==0){
            toast(tr("Нет трезвучия. Попробуй другой лад.","No triad. Try another mode."));return;
        }
        preview=notes;
        for(int bits=notes;bits!=0;bits&=bits-1)sound.key(Integer.numberOfTrailingZeros(bits),true,base);
        ui.postDelayed(stop,900);render();
    }
    private void stopPreview(){
        ui.removeCallbacks(stop);
        if(preview!=0){preview=0;sound.stop();}
    }
    private void chooseInput(){
        if(pendingLesson!=null)return;
        String[] items={tr("Клавиши экрана","Onscreen keys"),"FM-1 · BLE LIVE","FM-1 · USB MIDI"};
        new PixelDialog(this).setTitle(tr("Источник нот","Note input"))
                .setSingleChoiceItems(items,midi?2:wireless?1:0,(d,i)->{
                    d.dismiss();
                    if(i==0 && !wireless && !midi || i==1 && wireless)return;
                    usePhone();
                    if(i==1){
                        if(live==null || !live.trainStart(this)){
                            toast(tr("Подключи FM-1 через LIVE и заверши передачу.",
                                    "Connect the FM-1 in LIVE and finish the transfer."));return;
                        }
                        wireless=syncing=true;
                        live.mixListenTraining(mix);keys.onKey(null);
                        turnOn();labels();render();
                    }else if(i==2)usb.configure(this::useUsb);
                }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }
    private void turnOn(){
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void detach(){
        if(live!=null && wireless){
            live.mixUnlisten(mix);
            live.trainDetach(this);
        }
        if(usb!=null)usb.close();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        midi=wireless=syncing=false;
    }
    private void usePhone(){
        keys.release();stopPreview();sound.stop();detach();
        stage.clear();held=0;base=PHONE_BASE;
        keys.onKey(this::tap);
        rebuild();
    }
    private void useUsb(){
        if(!active || !usb.enabled()){usb.close();return;}
        if(usb.base()==255){usb.close();melodic();return;}
        String error=usb.begin(new Lesson("jam","Jam","Jam","","free",100,new int[0][]));
        if(error!=null){usb.close();toast(error);return;}
        midi=true;keys.release();keys.onKey(null);
        base=usb.base();held=usb.held();
        turnOn();rebuild();
        toast(tr("USB MIDI. Подсветка доступна на экране.","USB MIDI. Hints appear on the screen."));
    }
    private void melodic(){
        toast(tr("Выбери мелодическую дорожку FM-1.","Choose a melodic track on the FM-1."));
    }
    private void send(int bright,int dim){
        if(!active || live==null || !wireless || syncing || bright==lastBright && dim==lastDim)return;
        live.trainCue(++cue%255,0,bright,dim,0);
        lastBright=bright;lastDim=dim;
    }
    @Override public void onEnd(String reason){
        if(!active || !wireless)return;
        Intent handoff=pendingLesson;pendingLesson=null;
        usePhone();
        if(!reason.isEmpty())toast(english?"Check LIVE and the FM-1 track settings.":reason);
        else if(handoff!=null)startActivity(handoff);
    }
    // Take one Android time anchor per snapshot, then measure intervals on
    // the instrument. BLE arrival jitter and clock-offset corrections must
    // not turn a steady beat into syncopation. TRAIN expires after 1500 ms,
    // so consecutive frames always span much less than a counter wrap.
    static final class RadioClock {
        private int previous;
        private long time,confirmed;
        void reset(int tick,long midpoint){
            previous=tick;time=confirmed=midpoint;
        }
        void receive(int tick,int count){
            time+=(tick-previous)&65535;
            previous=tick;
            // Four events fill a reply. A queued fifth key could still
            // interrupt a rest, so don't award a silence challenge yet.
            if(count<4)confirmed=time;
        }
        long event(int tick){return time+(short)(tick-previous);}
        long confirmed(){return confirmed;}
    }
    @Override public void onFrame(TrainerLink.Frame f){
        if(!active || !wireless || pendingLesson!=null)return;
        if(f.snapshot){
            syncing=false;
            if(f.baseNote==255){usePhone();melodic();return;}
            // Snapshot keys belong to a previous interaction. Wait for
            // release instead of synthesizing a chord or granting points.
            radioClock.reset(f.now,f.phoneMs);
            base=f.baseNote;held=f.held;rebuild();return;
        }
        radioClock.receive(f.now,f.edges.length);
        if(f.edges.length==0)return;
        for(TrainerLink.Edge e:f.edges)edge(e.key,e.down,radioClock.event(e.when));
        render();
    }
    private void tap(int key,boolean down){
        if(!active || wireless || midi)return;
        if(down)stopPreview();
        sound.key(key,down,base);
        edge(key,down,SystemClock.elapsedRealtime());render();
    }
    private void edge(int key,boolean down,long when){
        if(key<0 || key>=27)return;
        int bit=1<<key;
        if(down==((held&bit)!=0))return;
        if(down){
            stopPreview();message="";
            if(lastEvent!=0 && held==0 && when-lastEvent>=1000){
                boolean before=s.complete;
                s.update(0,when);
                reward(before);
            }
        }
        held=down?held|bit:held&~bit;
        if(!wireless)stage.touch(key,down);
        if(blocked){if(held==0)blocked=false;return;}
        lastEvent=Math.max(lastEvent,when);
        boolean done=s.complete;
        s.update(held,lastEvent);
        if(!down){reward(done);return;}
        int tier=s.tier(key);
        stats.stroke(base+key,held,base,tier,s.offBeat,-3,s.groove,s.chord,lastEvent);
        grade.jam(tier,stats.rhythmHit(),stats.combo());
        stage.quality(grade.notes(false),grade.rhythm(false),grade.streak,grade.cue,english);
        stage.jamMood(stats.mood(),stats.rank());
        reward(done);
    }
    private void reward(boolean done){
        s.meter(stats.combo(),stats.mood(),stats.rank(),stats.skills());
        if(task>=0 && !done && s.complete && lastEvent!=0){
            Jam.Task current=jam.tasks[task];
            int points=stats.complete(current.id,current.points);
            message=tr("Задание пройдено","Challenge complete")+(points>0?"  +"+points:"");
        }
    }
    private final Runnable clock=new Runnable(){
        @Override public void run(){
            if(!active)return;
            if(!syncing && !blocked && pendingLesson==null && lastEvent!=0){
                boolean done=s.complete;
                long confirmed=wireless?radioClock.confirmed():SystemClock.elapsedRealtime()-(midi?100:0);
                s.update(held,Math.max(lastEvent,confirmed));
                stats.tick(Math.max(lastEvent,confirmed));
                stage.jamMood(stats.mood(),stats.rank());
                reward(done);
                render();
            }
            ui.postDelayed(this,170);
        }
    };
    private static void set(TextView view,String label){
        if(!label.contentEquals(view.getText()))view.setText(label);
    }
    private void render(){
        int now=selected>=0?s.chordMasks[selected]:s.goalMask!=0?s.goalMask:s.nextMask;
        int later=selected>=0?0:(s.goalMask!=0?s.nextMask:s.harmonyMask&s.scaleMask)&~now;
        if(!lights || syncing || blocked || pendingLesson!=null)now=later=0;
        if(wireless)send(now,later);
        keys.display(base,now,later,held,0,0);
        String center=selected>=0?s.chords[selected]:s.chord.isEmpty()?s.chords[tonic]:s.chord;
        if(center.isEmpty())center=Jam.NOTES[tonic];
        String role=selected>=0?tr("Сброс","Reset"):s.chord.isEmpty()?tr("Тоника","Home"):tr("Играю","Live");
        wheel.display(s,tonic,selected,held,now|later,center,role);
        int notesMask=held!=0?held:s.chordMasks[selected>=0?selected:tonic];
        set(notes,notesMask==0?jam.moods[mood].scale:TrainerLayout.names(base,notesMask));
        set(progress,task<0?tr("Прогрессия","Progression")+"  ·  "+jam.styles[style].minBpm+
                "–"+jam.styles[style].maxBpm+" BPM":s.done+" / "+s.total+"   ·   +"+jam.tasks[task].points);
        if(task>=0 && challenge.getProgress()!=s.done)challenge.setProgress(s.done);
        String rank=rank();
        String streak=stats.combo()>1?"  ×"+stats.combo():"";
        String total=stats.points()+" XP"+streak;
        set(score,total);
        String spoken=rank.isEmpty()?total:rank+" "+total;
        if(!spoken.equals(score.getContentDescription()))score.setContentDescription(spoken);
        set(light,(lights?"✓ ":"")+tr("Подсветка","Hints"));
        light.setTextColor(lights?MINT:SUB);
        String next=syncing?tr("Подключаю FM-1…","Connecting FM-1…"):blocked?releaseText():
                preview!=0?tr("Пример на телефоне","Phone preview"):!message.isEmpty()?message:
                s.advice+(s.detected.isEmpty()?"":" · "+s.detected);
        set(advice,next);
    }
}
