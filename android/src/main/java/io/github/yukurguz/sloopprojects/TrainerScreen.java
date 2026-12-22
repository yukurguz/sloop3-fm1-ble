// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.List;
import static io.github.yukurguz.sloopprojects.Studio.*;
import static io.github.yukurguz.sloopprojects.TrainerLayout.names;

/** Navigation and rendering only. The activity owns transport, playback and grading. */
final class TrainerScreen {
    private final TrainerActivity a;
    private final TrainerLibrary catalog;
    private Practice practice;
    private MascotStage stage;

    TrainerScreen(TrainerActivity host){
        a=host;
        catalog=new TrainerLibrary(a);
    }
    static boolean wide(Studio a){
        Configuration config=a.getResources().getConfiguration();
        return config.orientation==Configuration.ORIENTATION_LANDSCAPE && config.screenWidthDp>=590;
    }
    /** The library and result can exchange columns on rotation. A running
     * practice instead resizes its existing stage, keys and controls. */
    static LinearLayout page(TrainerActivity a,Runnable rebuild){
        boolean wasWide=wide(a);
        LinearLayout root=new LinearLayout(a){
            @Override protected void onConfigurationChanged(Configuration config){
                super.onConfigurationChanged(config);
                if(wasWide!=wide(a))post(()->{
                    if(isAttachedToWindow() && wasWide!=wide(a))rebuild.run();
                });
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        return root;
    }
    void library(List<Lesson> items,boolean connected,String status){
        dispose();
        catalog.open(items,connected,status);
    }
    private String tr(String ru,String en){return a.english()?en:ru;}
    private MascotStage dancers(){
        MascotStage view=new MascotStage(a);
        String style=a.getIntent().getStringExtra("jamStyle");
        if(style!=null && !style.isEmpty())view.setStyle(style);
        return view;
    }
    void clearQuality(){
        if(stage!=null)stage.quality(-1,-1,0,MascotGrade.NONE,a.english());
    }
    void quality(MascotGrade grade,PracticeStats.Jam jam){
        if(stage==null)return;
        stage.quality(grade.notes(false),grade.rhythm(false),grade.streak,grade.cue,a.english());
        if(jam!=null)stage.jamMood(jam.mood(),jam.rank());
    }
    void lesson(Lesson item,boolean wireless){
        dispose();
        stage=dancers();
        practice=new Practice(item,wireless);
        practice.render(0,0,0,0,-1,item.kind.equals("drums")?255:53,"");
        a.setContentView(practice);
    }
    void update(int step,int held,int wrong,int score,int timing,int base,String status){
        if(practice!=null)practice.render(step,held,wrong,score,timing,base,status);
    }
    void example(boolean playing){
        if(practice!=null)practice.example(playing);
    }
    public void mix(byte[] bytes){
        if(stage!=null){
            if(bytes==null)stage.clearMix();
            else stage.accept(bytes);
        }
    }
    void dispose(){
        catalog.savePosition();
        Practice old=practice;practice=null;
        if(old!=null)old.keys.release();
        if(stage!=null){stage.clear();stage=null;}
    }
    private String deviation(int ms){return ms<0?"—":ms+tr(" мс"," ms");}

    private LinearLayout header(LinearLayout root,String text,Runnable back){
        LinearLayout bar=a.box(root,true);
        bar.setPadding(0,a.dp(2),a.dp(4),a.dp(2));
        bar.setBackgroundColor(0xda17102f);
        a.iconButton(bar,a.song()==null?tr("К урокам","Lessons"):tr("К фразам","Phrases"),
                R.drawable.trainer_back,INK,back);
        LinearLayout names=a.box(bar,false);a.weight(names);
        TextView title=a.heading(names,text,19);
        a.truncate(title,1);
        title.setOnClickListener(v->Toast.makeText(a,text,Toast.LENGTH_LONG).show());
        return bar;
    }
    private TextView metric(LinearLayout row,String label,String value,int accent){
        LinearLayout pair=a.box(row,false);a.weight(pair);pair.setGravity(Gravity.CENTER);
        TextView number=a.text(pair,value,19,accent,true);
        a.truncate(number,1);
        TextView caption=a.text(pair,label,12,SUB,false);a.top(caption,2);
        return number;
    }
    void result(Lesson item,int score,int correct,int errors,int timing,MascotGrade performance){
        dispose();
        ScrollView scroll=new ScrollView(a);scroll.setFillViewport(true);
        boolean split=wide(a);
        LinearLayout root=page(a,()->result(item,score,correct,errors,timing,performance));scroll.addView(root);
        header(root,tr("Результат","Result"),a::library);
        LinearLayout body=a.box(root,false);
        body.setPadding(a.dp(16),a.dp(6),a.dp(16),a.dp(split?8:20));
        LinearLayout panel=a.box(body,split);
        stage=dancers();
        panel.addView(stage,new LinearLayout.LayoutParams(split?0:-1,split?-1:a.dp(162),split?1:0));
        a.gap(panel,12);
        LinearLayout card=a.box(panel,false);
        if(split)a.weight(card);
        card.setBackground(a.frame(PANEL,GOLD));
        card.setPadding(a.dp(12),a.dp(split?7:15),a.dp(12),a.dp(split?9:20));
        card.setGravity(Gravity.CENTER);
        TextView title=a.heading(card,item.title,20);title.setGravity(Gravity.CENTER);
        a.text(card,item.stage,14,SUB,false).setGravity(Gravity.CENTER);
        LinearLayout award=a.box(card,true);award.setGravity(Gravity.CENTER);
        int side=a.dp(split?44:56);
        award.addView(new Rune(a,score==100?GOLD:MINT),side,side);
        a.gap(award,6);
        TextView grade=a.heading(award,a.getString(R.string.trainer_percent,score),split?37:49);
        grade.setTextColor(MINT);a.top(award,split?2:7);
        if(item.best>=0){
            TextView best=a.text(card,tr("Лучший результат   ","Personal best   ")+Math.max(item.best,score)+"%",13,GOLD,true);
            a.leading(best,R.drawable.trainer_trophy,GOLD,16);
        }
        String reward=a.rewardLabel();
        if(reward!=null && !reward.isEmpty())
            a.text(card,reward,14,MINT,true).setGravity(Gravity.CENTER);
        a.gap(card,split?6:16);a.rule(card,0);a.gap(card,split?6:16);
        LinearLayout stats=a.box(card,true);
        metric(stats,tr("Верно","Correct"),Integer.toString(correct),MINT);
        metric(stats,tr("Ошибки","Mistakes"),Integer.toString(errors),errors==0?INK:TrainerKeys.MISS);
        metric(stats,tr("Отклонение","Timing"),deviation(timing),VIOLET);
        a.gap(body,split?10:16);
        LinearLayout actions=a.box(body,split);
        boolean returning=a.getIntent().hasExtra("exercise");
        String nextLabel=returning?(a.english()?"Return":"К уроку"):tr("Следующий урок","Next lesson");
        if(a.song()!=null)nextLabel=a.songNext();
        if(a.looping() && !returning){
            Button cancel=a.action(actions,tr("Выключить цикл","Stop loop"),false,a::loopToggle);
            if(split)a.weight(cancel);
            cancel.setOnClickListener(v->{a.loopToggle();a.show(cancel,false);});
        }
        Button next=a.action(actions,nextLabel,true,a::nextLesson);
        next.setCompoundDrawables(null,null,a.icon(R.drawable.trainer_arrow,DARK,21),null);
        a.gap(actions,split?12:6);
        Button again=a.action(actions,tr("Повторить","Retry"),false,a::retry);
        if(split){a.weight(next);a.weight(again);}
        again.setBackground(a.ripple(PANEL,12));a.leading(again,R.drawable.trainer_retry,MINT,19);
        a.setContentView(scroll);
        MascotStage finish=stage;
        finish.post(()->{
            if(stage==finish)finish.quality(performance.notes(true),performance.rhythm(true),
                    performance.streak,performance.resultCue(),a.english());
        });
    }

    private void speed(){
        int[] levels={25,50,75,100,125};
        int current=Math.max(0,Math.min(levels.length-1,a.speedPercent()/25-1));
        new PixelDialog(a).setTitle(tr("Темп упражнения","Practice speed"))
            .setSingleChoiceItems(new String[]{"25%","50%","75%","100%","125%"},current,(dialog,i)->{
                dialog.dismiss();
                if(i!=current)a.speed(levels[i]);
            }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }

    /** Resize the same views on rotation so held keys and the lesson survive. */
    private final class Practice extends LinearLayout {
        private final Lesson item;
        private final boolean free,screenInput;
        private boolean listening;
        private int previewMask;
        private final LinearLayout body,guide,controls,mini,stats,targets;
        private final TextView target,following,feedback,stepLabel,hint,scoreText,timeText,cue;
        private final TextView comboText,handCue,after,tip;
        private final TrainerKeys keys;
        private final Button play,miniPlay,loop,miniLoop;
        private final Button whyHeader,whyGuide;
        private final TrainerRibbon roll;
        private final MascotStage dancers;
        private int lastWidth,lastHeight;

        Practice(Lesson lesson,boolean wireless){
            super(a);
            item=lesson;free="free".equals(item.kind);screenInput=!wireless && !a.usbMode();
            dancers=stage;
            setOrientation(VERTICAL);
            LinearLayout bar=header(this,free?tr("Свободная игра","Free play"):item.title,a::library);
            LinearLayout title=(LinearLayout)bar.getChildAt(1);
            String source=a.usbMode()?"USB MIDI":wireless?"FM-1":tr("Экран","Screen");
            TextView info=a.text(title,free?source:source+"    ·    "+item.bpm+" BPM",12,SUB,true);
            a.leading(info,a.usbMode()?R.drawable.trainer_keys:wireless?R.drawable.ic_bluetooth:R.drawable.trainer_phone,MINT,14);
            a.truncate(info,1);a.top(info,2);
            stepLabel=a.text(bar,"",14,GOLD,true);a.pixel(stepLabel);
            stepLabel.setBackground(a.frame(PANEL,0xff69518f));
            stepLabel.setPadding(a.dp(8),a.dp(6),a.dp(8),a.dp(6));
            stepLabel.setMaxWidth(a.dp(102));a.truncate(stepLabel,1);
            String purpose=free?"":PracticeStats.why(item.id,a.english());
            whyHeader=whyButton(bar,purpose,true);
            if(!free && a.canEditFragment()){
                Button edit=a.action(bar,"A/B",false,a::editFragment);
                edit.setTextSize(14);edit.setTextColor(MINT);
                edit.setContentDescription(tr("Границы A/B","Edit A/B region"));
            }else if(!free && a.variant()){
                Button generate=a.iconButton(bar,tr("Новый вариант","New variation"),R.drawable.ic_sort,GOLD,a::nextVariant);
                generate.setTooltipText(generate.getContentDescription());
            }
            mini=a.box(bar,true);
            mini.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
            miniPlay=a.iconButton(mini,tr("Пример","Demo"),R.drawable.trainer_play,MINT,a::playExample);
            percent(mini);
            miniLoop=loopButton(mini);
            a.iconButton(mini,tr("Заново","Restart"),R.drawable.trainer_retry,SUB,a::retry);
            ScrollView scroll=new ScrollView(a);
            scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);
            addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
            body=a.box(null,false);scroll.addView(body);
            body.addView(dancers);
            guide=a.box(body,false);
            targets=a.box(guide,true);
            targets.setBackground(a.frame(0xf6221941,0xff70579b));
            LinearLayout first=a.box(targets,false);a.weight(first);
            cue=a.text(first,free?tr("Звучит","Playing"):tr("Сейчас","Now"),14,MINT,true);a.pixel(cue);
            cue.setCompoundDrawables(new Marker(MINT,false),null,null,null);cue.setCompoundDrawablePadding(a.dp(6));
            target=a.heading(first,"",34);target.setTextColor(MINT);
            View split=new View(a);split.setBackgroundColor(0xff574174);
            targets.addView(split,a.dp(1),a.dp(36));a.show(split,!free);
            LinearLayout second=a.box(targets,false);a.weight(second);a.show(second,!free);
            second.setPadding(a.dp(8),0,0,0);
            after=a.text(second,tr("Дальше","Next"),14,VIOLET,true);a.pixel(after);
            after.setCompoundDrawables(new Marker(VIOLET,true),null,null,null);after.setCompoundDrawablePadding(a.dp(6));
            following=a.text(second,"",24,VIOLET,true);
            handCue=a.text(guide,"",14,CYAN,true);
            a.top(handCue,4);
            stats=a.box(guide,true);a.show(stats,!free);
            scoreText=metric(stats,tr("Оценка","Score"),"—",GOLD);
            comboText=metric(stats,tr("Серия","Combo"),"—",MINT);
            timeText=metric(stats,tr("Отклонение","Timing"),"—",VIOLET);
            feedback=a.text(guide,"",15,INK,true);
            hint=a.text(guide,free?"":item.hint,14,SUB,false);
            hint.setBackgroundColor(0xb9150f2d);
            hint.setPadding(a.dp(8),a.dp(5),a.dp(8),a.dp(5));
            a.show(hint,free || !item.hint.isEmpty());
            whyGuide=whyButton(guide,purpose,false);
            tip=a.text(guide,tr("Зажми ▶ для двух тактов с текущей ноты. Коснись ленты для масштаба.",
                    "Hold ▶ for two bars from this note. Tap the roll to zoom."),12,SUB,false);
            a.top(tip,4);a.show(tip,!free);
            roll=new TrainerRibbon(a,item);
            addView(roll,-1,a.dp(72));a.show(roll,!free);
            controls=a.box(this,true);controls.setBackgroundColor(0xdb181130);
            controls.setPadding(a.dp(8),a.dp(4),a.dp(8),a.dp(8));
            play=a.action(controls,tr("Пример","Demo"),true,a::playExample);a.weight(play);
            play.setTextSize(14);play.setPadding(a.dp(5),0,a.dp(5),0);
            a.gap(controls,5);percent(controls);a.gap(controls,5);
            loop=loopButton(controls);a.gap(controls,5);
            Button replay=a.iconButton(controls,tr("Заново","Restart"),R.drawable.trainer_retry,SUB,a::retry);
            replay.setBackground(a.ripple(PANEL,12));
            for(Button b:new Button[]{play,miniPlay}){
                b.setOnLongClickListener(v->{if(!listening)a.listenHere();else a.playExample();return true;});
                b.setTooltipText(tip.getText());
            }
            loopState();
            keys=new TrainerKeys(a);
            keys.english(a.english());
            if(screenInput)keys.onKey((key,down)->{
                dancers.touch(key,down);
                a.key(key,down);
            });
            addView(keys);
            example(false);
        }
        private Button whyButton(LinearLayout row,String purpose,boolean header){
            if(purpose.isEmpty())return null;
            String label=tr("Зачем","Why");
            String description=tr("Зачем это упражнение","What this exercise teaches");
            Button button=a.action(row,header?label:description,false,()->
                new PixelDialog(a).setTitle(description)
                    .setMessage(item.title+"\n\n"+purpose+(item.hint.isEmpty()?"":"\n\n"+item.hint))
                    .setPositiveButton(tr("К упражнению","Back to practice"),null).show());
            button.setContentDescription(description);button.setTooltipText(description);
            button.setBackground(a.ripple(PANEL,10));button.setTextColor(MINT);
            button.setTextSize(14);button.setMinWidth(a.dp(48));
            button.setPadding(a.dp(7),a.dp(4),a.dp(7),a.dp(4));
            if(!header)a.leading(button,R.drawable.ic_info,MINT,18);
            return button;
        }
        private Button loopButton(LinearLayout row){
            Button button=a.action(row,tr("Цикл","Loop"),false,()->{a.loopToggle();loopState();});
            button.setPadding(a.dp(5),0,a.dp(5),0);button.setTextSize(13);
            button.setMinWidth(a.dp(50));
            a.show(button,!a.getIntent().hasExtra("exercise"));
            return button;
        }
        private void loopState(){
            boolean on=a.looping();
            for(Button b:new Button[]{loop,miniLoop}){
                b.setTextColor(on?DARK:VIOLET);
                b.setBackground(a.ripple(on?VIOLET:PANEL,12));b.setSelected(on);
                b.setContentDescription(on?tr("Выключить цикл","Disable loop"):tr("Включить цикл","Enable loop"));
            }
        }
        private void percent(LinearLayout row){
            Button scale=a.action(row,a.getString(R.string.trainer_percent,a.speedPercent()),false,TrainerScreen.this::speed);
            scale.setBackground(a.ripple(PANEL,12));
            scale.setTextSize(14);scale.setTextColor(GOLD);
            scale.setPadding(a.dp(7),a.dp(4),a.dp(7),a.dp(4));
            scale.setContentDescription(tr("Темп упражнения ","Practice speed ")+a.speedPercent()+"%");
            scale.setCompoundDrawables(null,null,a.icon(R.drawable.trainer_expand,SUB,18),null);
        }
        private void previewStrike(int mask,int ties){
            int off=previewMask & ~(ties & mask),on=mask & ~(ties & previewMask);
            while(off!=0){dancers.touch(Integer.numberOfTrailingZeros(off),false);off&=off-1;}
            while(on!=0){dancers.touch(Integer.numberOfTrailingZeros(on),true);on&=on-1;}
            previewMask=mask;
        }
        void example(boolean on){
            listening=on;
            if(screenInput){
                if(on)keys.release();else previewStrike(0,0);
            }
            String label=on?tr("Стоп","Stop"):tr("Пример","Demo");
            int res=on?R.drawable.trainer_stop:R.drawable.trainer_play;
            play.setText(label);
            a.leading(play,res,DARK,16);
            miniPlay.setContentDescription(label);a.leading(miniPlay,res,MINT,22);
            miniPlay.setCompoundDrawablePadding(0);
        }
        private void resize(View child,int w,int h,float weight){
            LayoutParams size=(LayoutParams)child.getLayoutParams();
            size.width=w;size.height=h;size.weight=weight;
            child.setLayoutParams(size);
        }
        private void sizeNote(TextView line,int height,int largest){
            // Large voicings and drum names may need more than two lines.
            line.setMinHeight(a.dp(height));
            if(line.getText().length()>12){
                resize(line,-1,-2,0);
                line.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
                line.setTextSize(14);line.setMaxLines(Integer.MAX_VALUE);
                return;
            }
            resize(line,-1,a.dp(height),0);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMaxLines(2);
            line.setAutoSizeTextTypeUniformWithConfiguration(12,largest,1,TypedValue.COMPLEX_UNIT_SP);
        }
        @Override protected void onMeasure(int w,int h){
            int width=MeasureSpec.getSize(w),height=MeasureSpec.getSize(h);
            if(width!=lastWidth || height!=lastHeight){
                lastWidth=width;lastHeight=height;
                boolean wide=width>height && width>=a.dp(495);
                boolean small=height<a.dp(630);
                boolean compact=wide || (height<a.dp(400) && width>=a.dp(390));
                if(whyHeader!=null){
                    // The landscape transport also lives in the header. Keep
                    // it intact on smaller screens and at large text sizes.
                    boolean room=width>=a.dp(compact?630:360) && getResources().getConfiguration().fontScale<=1.2f;
                    a.show(whyHeader,room);a.show(whyGuide,!room);
                }
                a.show(mini,compact && !free);a.show(controls,!compact && !free);
                a.show(stats,!free);
                int rollHeight=free?0:a.dp(wide?52:small?56:74);
                resize(roll,-1,rollHeight,0);
                a.show(stepLabel,!free);
                int margin=a.dp(small?8:14);
                body.setOrientation(wide?HORIZONTAL:VERTICAL);
                body.setPadding(margin,a.dp(small?4:10),margin,a.dp(small?4:8));
                int piano=Math.min(a.dp(wide?196:235),Math.max(a.dp(88),
                        Math.round(height*(wide?.345f:free?.29f:.23f))));
                resize(keys,-1,piano,0);
                if(wide){
                    int available=Math.max(a.dp(80),height-piano-rollHeight-a.dp(64));
                    resize(dancers,0,Math.min(available,a.dp(400)),free?1.5f:.8f);
                    resize(guide,0,-2,1.15f);
                    guide.setPadding(margin,0,0,0);
                }else{
                    int scene=free?Math.min(a.dp(450),Math.max(a.dp(144),height-piano-a.dp(220))):
                        Math.min(a.dp(224),Math.max(a.dp(80),Math.round(height*(small?.17f:.219f))));
                    resize(dancers,-1,scene,0);
                    resize(guide,-1,-2,0);
                    guide.setPadding(0,margin,0,0);
                }
                int x=a.dp(small?9:14),y=a.dp(wide?4:small?6:9);
                targets.setPadding(x,y,x,y);
                int noteHeight=wide?30:small?36:46;
                sizeNote(target,noteHeight,wide?25:small?32:41);
                sizeNote(following,noteHeight,wide?21:small?24:29);
                a.top(stats,small?4:8);
                a.top(feedback,wide?3:small?8:14);
                a.top(hint,wide?5:small?7:11);
                feedback.setTextSize(wide?13:15);hint.setTextSize(wide?12:14);
                if(!free)updateCounter();
            }
            super.onMeasure(w,h);
        }
        private int wrappedLabels;
        private int index;
        private void updateCounter(){
            int n=item.steps.length;
            String counter=a.getString(R.string.trainer_step,Math.min(index+1,n),n);

            stepLabel.setText(counter);
        }
        private String withChord(String title,int base,int mask){
            String chord=RibbonModel.chord(base,mask);
            return chord.isEmpty()?title:title+"  ·  "+chord;
        }
        private String freeTip(int base,int held){
            if(base==255)return tr("Играй по номерам пэдов нижнего ряда.","Play the numbered pads on the bottom row.");
            int n=Integer.bitCount(held);
            if(n==0)return tr("Попробуй до, ми и соль вместе. Затем оставь только до.",
                    "Play C, E and G together. Then keep only C.");
            if(n>1)return RibbonModel.chord(base,held).isEmpty()
                    ?tr("Отпусти верхнюю ноту и послушай интервал.","Let go of the highest note and listen to the interval.")
                    :tr("Перенеси нижнюю ноту на октаву вверх.","Move the lowest note up one octave.");
            int k=Integer.numberOfTrailingZeros(held);
            return k<=19?tr("Добавь ","Add ")+names(base,(1<<(k+4))|(1<<(k+7)))+
                    tr(" для мажорного трезвучия."," to form a major triad.")
                    :tr("Сыграй ещё ","Also play ")+names(base,(1<<(k-7))|(1<<(k-3)))+
                    tr(" для мажорного трезвучия."," to form a major triad.");
        }
        void render(int step,int held,int wrong,int points,int ms,int base,String status){
            if(base<0)base=53;
            index=Math.max(0,step);
            int[][] notes=item.steps;
            boolean training=!free && index<notes.length;
            int now=training?notes[index][0]:0;
            int next=training && index+1<notes.length?notes[index+1][0]:0;
            int sustain=training?notes[index][2]:0;
            TrainerPractice run=a.practice();
            if(training && !listening && run!=null && run.lesson==item && index==run.step){
                now=run.current();next=run.next();sustain=run.sustain();
            }
            if(listening && screenInput)previewStrike(now,sustain);
            keys.display(base,now,next,held,wrong,sustain);
            if(free){
                cue.setText(withChord(base==255?tr("Ударные","Drums"):tr("Звучит","Playing"),base,held));
                target.setText(held==0?"—":names(base,held));
                hint.setText(freeTip(base,held));
                a.show(handCue,false);
            }else{
                roll.move(index,listening);
                updateCounter();
                target.setText(now==0?"—":names(base,now));
                following.setText(next==0?"—":names(base,next));
                cue.setText(withChord(tr("Сейчас","Now"),base,now));
                after.setText(withChord(tr("Дальше","Next"),base,next));
                int left=RibbonModel.left(item.kind,now);
                String hands=left==0?"":tr("Левая ","Left ")+names(base,left)
                        +"    "+tr("Правая ","Right ")+names(base,now&~left);
                if(sustain!=0)hands+=(hands.isEmpty()?"":"\n")+tr("Держи ","Hold ")+names(base,sustain);
                handCue.setText(hands);handCue.setTextColor(sustain!=0?GOLD:CYAN);
                a.show(handCue,!hands.isEmpty());
                scoreText.setText(index<2 || listening?"—":a.getString(R.string.trainer_percent,points));
                comboText.setText(listening?"—":"×"+a.combo());
                timeText.setText(listening?"—":deviation(ms));
            }
            int wrapNow=(target.getText().length()>12?1:0)|(following.getText().length()>12?2:0);
            if(wrapNow!=wrappedLabels){wrappedLabels=wrapNow;lastWidth=0;requestLayout();}
            String message=status==null?"":status;
            if(wrong!=0)message=tr("Лишние клавиши  ","Extra keys  ")+names(base,wrong);
            else if(listening)message=tr("Слушай пример","Listen to the demo");
            feedback.setTextColor(wrong!=0?TrainerKeys.MISS:INK);
            feedback.setText(message);
            a.show(feedback,!message.isEmpty() && !message.equals(item.hint));
        }
    }

    /** Cues match the two colours used on the keys. */
    private final class Marker extends android.graphics.drawable.Drawable {
        private final Paint p=new Paint();
        private final boolean next;
        Marker(int tone,boolean next){
            p.setColor(tone);this.next=next;
            setBounds(0,0,a.dp(12),a.dp(10));
        }
        @Override public void draw(Canvas c){
            c.save();c.translate(getBounds().left,getBounds().top);
            c.scale(getBounds().width()/6f,getBounds().height()/5f);
            for(int i=0;i<5;i++){
                int d=Math.abs(2-i);
                if(next){
                    c.drawRect(2-d,i,3-d,i+1,p);c.drawRect(5-d,i,6-d,i+1,p);
                }else c.drawRect(d,i,5-d,i+1,p);
            }
            c.restore();
        }
        @Override public void setAlpha(int alpha){p.setAlpha(alpha);invalidateSelf();}
        @Override public void setColorFilter(android.graphics.ColorFilter f){p.setColorFilter(f);invalidateSelf();}
        @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
    }

    /** A tiny illuminated music crystal. Only the large crests animate. */
    static final class Rune extends View {
        private static final String[] WINGS={
            "       gg       ",
            "      gwwg      ",
            "    gggggggg    ",
            "   ggddddddgg   ",
            "wwwgdawwaaadgwww",
            " wggdaawwwwdggw ",
            "  wgdvaawwadgw  ",
            "  ggdvvaawadgg  ",
            "   gdvvvaaadg   ",
            "    gdvvvadg    ",
            "     gdvvdg     ",
            "      gddg      ",
            "       gg       "
        };
        private final Paint p=new Paint();
        private final int color;
        public Rune(android.content.Context context){this(context,MINT);}
        Rune(android.content.Context context,int color){super(context);this.color=color;}
        private void star(Canvas c,float x,float y,int color){
            p.setColor(color);c.drawRect(x-1,y,x+2,y+1,p);c.drawRect(x,y-1,x+1,y+2,p);
        }
        @Override protected void onDraw(Canvas c){
            boolean animate=ValueAnimator.areAnimatorsEnabled() && isShown() && getWindowVisibility()==VISIBLE;
            int frame=animate?(int)(SystemClock.uptimeMillis()/220%8):0;
            int scale=Math.max(1,Math.min(getWidth(),getHeight())/20);
            c.save();c.translate((getWidth()-20*scale)/2,(getHeight()-20*scale)/2);c.scale(scale,scale);
            p.setColor(0x905f388e);c.drawRect(5,18,15,19,p);
            if(frame<4)star(c,2,4,GOLD);else star(c,17,13,PINK);
            star(c,16,2,frame%4<2?INK:VIOLET);
            c.translate(2,frame>=3 && frame<=5?2:3);
            for(int y=0;y<WINGS.length;y++){
                for(int x=0;x<WINGS[y].length();x++){
                    switch(WINGS[y].charAt(x)){
                        case 'w':p.setColor(INK);break;
                        case 'v':p.setColor(0xff8553d2);break;
                        case 'a':p.setColor(color);break;
                        case 'd':p.setColor(BG);break;
                        case 'g':p.setColor(GOLD);break;
                        default:continue;
                    }
                    c.drawRect(x,y,x+1,y+1,p);
                }
            }
            c.restore();
            if(animate)postInvalidateDelayed(220);
        }
    }
}
