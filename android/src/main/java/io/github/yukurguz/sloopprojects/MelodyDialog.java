// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.widget.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static io.github.yukurguz.sloopprojects.Studio.*;

/** Shared editor for private catalogue tracks and user-supplied MIDI.
 * Selection never plays notes. The owner starts a session after confirmation. */
final class MelodyDialog {
    static final class Choice {
        final TrainerMidi.Study study;
        final Lesson lesson;
        final List<Lesson> rows;
        final String ownId;
        final boolean repeat;
        final int from,to;
        Choice(MelodyRange r){
            study=r.study;lesson=r.lesson();rows=r.queue(lesson);ownId=r.ownId();repeat=r.repeat;
            from=r.from;to=r.to;
        }
        String ownId(Lesson row){
            if(row==lesson)return ownId;
            if(!rows.contains(row))return "";
            // Empty bars are skipped in the queue, so a list offset cannot
            // identify the original slot of a subsequent lesson.
            for(int i=0;i<8;i++)if(row.id.equals(study.prefix+"bars"+(i+1)))return "ownmelody/"+i;
            return "";
        }
    }
    static void show(Studio a,TrainerMidi.Study study,boolean en,Consumer<Choice> start){
        show(a,study,en,-1,start);
    }
    static void show(Studio a,TrainerMidi.Study study,boolean en,int ownSlot,Consumer<Choice> start){
        show(a,study,en,ownSlot,start,null);
    }
    static void show(Studio a,TrainerMidi.Study study,boolean en,int ownSlot,Consumer<Choice> start,Runnable onDismiss){
        show(a,study,en,ownSlot,-1,-1,start,onDismiss);
    }
    static void show(Studio a,TrainerMidi.Study study,boolean en,int ownSlot,int from,int to,
                     Consumer<Choice> start,Runnable onDismiss){
        new MelodyDialog(a,study,en).open(ownSlot,from,to,start,onDismiss);
    }
    private final Studio a;
    private final boolean en;
    private final String key;
    private final SharedPreferences prefs;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private MelodyRange r;
    private AlertDialog dialog;
    private Button track,voice,section,loop,prev,next;
    private final Button[] minus=new Button[4],value=new Button[4],plus=new Button[4];
    private TextView hint;
    private MelodyRoll roll;
    private boolean loading;
    private MelodyDialog(Studio host,TrainerMidi.Study study,boolean english){
        a=host;en=english;r=new MelodyRange(study);
        key="melody/"+study.storageKey();
        prefs=a.getSharedPreferences("practice",Studio.MODE_PRIVATE);
    }
    private String tr(String ru,String english){return en?english:ru;}
    private void open(int ownSlot,int from,int to,Consumer<Choice> start,Runnable onDismiss){
        ScrollView scroll=new ScrollView(a);
        LinearLayout body=a.box(null,false);scroll.addView(body);
        body.setPadding(a.dp(15),a.dp(6),a.dp(15),a.dp(8));
        TextView title=a.heading(body,r.study.name,17);a.truncate(title,2);
        title.setTextColor(GOLD);
        track=button(body,this::pickTrack);a.top(track,6);
        voice=button(body,()->source(r.study.track,!r.study.upper,r.study.transpose));
        section=button(body,this::pickSection);section.setTextColor(MINT);
        section.setBackground(a.ripple(0xff183846,8));
        roll=new MelodyRoll(a,()->refresh(""));
        body.addView(roll,-1,a.dp(72));a.top(roll,6);
        hint=a.text(body,"",13,SUB,false);a.top(hint,4);
        for(int i=0;i<3;i++)stepper(body,i);
        LinearLayout move=a.box(body,true);
        prev=button(move,()->{r.adjacent(-1);refresh("");});a.weight(prev);
        prev.setText(tr("Назад","Back"));
        Button quick=button(move,this::preset);a.weight(quick);quick.setText(tr("Длина","Length"));quick.setTextColor(GOLD);
        next=button(move,()->{r.adjacent(1);refresh("");});a.weight(next);
        next.setText(tr("Далее","Next"));
        stepper(body,3);
        loop=button(body,()->{r.repeat=!r.repeat;refresh("");});
        dialog=new PixelDialog(a).setTitle(tr("Своя мелодия","My melody")).setView(scroll)
                .setNegativeButton(tr("Отмена","Cancel"),null)
                .setPositiveButton(tr("Играть","Play"),(d,which)->{
                    if(loading)return;
                    prefs.edit().putString(key,r.save()).apply();
                    start.accept(new Choice(r));
                }).create();
        dialog.setOnDismissListener(d->{
            worker.shutdownNow();
            if(onDismiss!=null)onDismiss.run();
        });
        dialog.show();
        String saved=prefs.getString(key,null);
        refresh("");
        if(ownSlot<0 && from>=0 && to>from && to<=r.size()){
            // Editing an active exercise always starts on its own voice and
            // boundaries, even after another part was practised earlier.
            MelodyRange previous=new MelodyRange(r.study);
            if(previous.matchesSavedRange(saved,from,to))r=previous;
            else if(from!=0 || to!=r.size())r.range(from,to);
            refresh("");
            return;
        }
        if(saved!=null || ownSlot>=0)change(copy->{
            boolean restored=copy.restore(saved);
            if(ownSlot>=0){
                if(!restored)copy.source(copy.study.track,true,0);
                if(!copy.choose(ownSlot)){
                    copy.choose(MelodyRange.WHOLE);
                    return tr("В этой части нет нот. Выбрана вся мелодия.","This part has no notes. Full melody selected.");
                }
            }
            return "";
        });
    }
    private Button button(LinearLayout row,Runnable action){
        Button b=a.action(row,"",false,()->{if(!loading)action.run();});
        b.setTextSize(14);b.setPadding(a.dp(5),a.dp(5),a.dp(5),a.dp(5));return b;
    }
    private String field(int i){
        switch(i){
            case 0:return tr("A · Начало","A · Start");
            case 1:return tr("B · Конец","B · End");
            case 2:return tr("Шаги","Steps");
            default:return tr("Полутоны","Semitones");
        }
    }
    private void stepper(LinearLayout body,int i){
        LinearLayout row=a.box(body,true);
        minus[i]=button(row,()->edit(i,current(i)-1));minus[i].setText("−");
        minus[i].setLayoutParams(new LinearLayout.LayoutParams(a.dp(48),a.dp(48)));
        minus[i].setContentDescription(field(i)+tr(" минус"," minus"));
        value[i]=button(row,()->number(i));a.weight(value[i]);value[i].setTextColor(i==0?MINT:i==1?PINK:INK);
        plus[i]=button(row,()->edit(i,current(i)+1));plus[i].setText("+");
        plus[i].setLayoutParams(new LinearLayout.LayoutParams(a.dp(48),a.dp(48)));
        plus[i].setContentDescription(field(i)+tr(" плюс"," plus"));
    }
    private int min(int i){return i==1?r.from+1:i==3?-12:1;}
    private int max(int i){return i==0?r.to:i==1?r.size():i==2?r.size()-r.from:12;}
    private int current(int i){return i==0?r.from+1:i==1?r.to:i==2?r.length():r.study.transpose;}
    private void edit(int i,int n){
        if(n<min(i)||n>max(i))return;
        if(i==3){source(r.study.track,r.study.upper,n);return;}
        if(i==0)r.range(n-1,r.to);
        else r.range(r.from,i==1?n:r.from+n);
        refresh("");
    }
    private void number(int i){
        EditText field=a.input("");
        field.setGravity(Gravity.CENTER);
        field.setInputType(InputType.TYPE_CLASS_NUMBER|(i==3?InputType.TYPE_NUMBER_FLAG_SIGNED:0));
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        field.setText(Integer.toString(current(i)));field.selectAll();
        String bounds=min(i)+" … "+max(i);
        AlertDialog pick=new PixelDialog(a).setTitle(field(i)+"  ·  "+bounds).setView(field)
                .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton("OK",null).show();
        pick.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                int n=Integer.parseInt(field.getText().toString().trim());
                if(n>=min(i) && n<=max(i)){pick.dismiss();edit(i,n);return;}
            }catch(NumberFormatException ignored){}
            field.setError(bounds);
        });
    }
    private void refresh(String status){
        TrainerMidi.Study s=r.study;
        boolean drums=s.drums(s.track);
        track.setText(s.trackName(s.track));a.truncate(track,2);
        voice.setText(drums?tr("Ударные","Drums"):s.upper?tr("Верхний голос","Upper voice"):tr("Все ноты партии","All notes in part"));
        voice.setTextColor(s.upper?CYAN:VIOLET);
        section.setText(r.title());
        for(int i=0;i<4;i++){
            int n=current(i);
            value[i].setText(field(i)+"   "+(i==3 && n>0?"+":"")+n);
            boolean editable=!loading && (i!=3 || !drums);
            a.enable(minus[i],editable && n>min(i));a.enable(plus[i],editable && n<max(i));
            a.enable(value[i],editable);
        }
        a.enable(track,!loading && s.trackCount()>1);a.enable(voice,!loading && !drums);
        a.enable(prev,!loading && r.from>0);a.enable(next,!loading && r.to<r.size());
        loop.setText(r.repeat?tr("Повтор включён","Repeat on"):tr("Повтор выключен","Repeat off"));
        loop.setTextColor(r.repeat?MINT:SUB);
        hint.setText(!status.isEmpty()?status:r.length()+" / "+r.size()+
                (s.transpose!=0?tr(" шагов · Крайние ноты переносятся по октавам."," steps · Outlying notes move by octaves."):
                        tr(" шагов · Передвинь A и B или нажми число."," steps · Drag A and B or tap a number.")));
        roll.setEnabled(!loading);roll.bind(r);
        a.enable(dialog.getButton(AlertDialog.BUTTON_POSITIVE),!loading);
    }
    private interface Update {String run(MelodyRange copy)throws IOException;}
    private void change(Update update){
        loading=true;refresh(tr("Разбираю партию…","Reading part…"));
        MelodyRange copy=new MelodyRange(r.study);
        copy.restore(r.save());
        worker.execute(()->{
            String result;
            try{result=update.run(copy);}
            catch(IOException e){result=tr("Не удалось разобрать партию.","Could not read this part.");}
            String status=result;
            a.runOnUiThread(()->{
                if(!dialog.isShowing() || a.isFinishing() || a.isDestroyed())return;
                r=copy;loading=false;refresh(status);
            });
        });
    }
    private void source(int index,boolean top,int transpose){
        change(copy->{copy.source(index,top,transpose);return "";});
    }
    private void pickTrack(){
        TrainerMidi.Study s=r.study;
        String[] names=new String[s.trackCount()];
        for(int i=0;i<names.length;i++)names[i]=s.trackName(i)+(i==s.originalTrack()?tr(" · Авто"," · Auto"):"");
        new PixelDialog(a).setTitle(tr("Партия MIDI","MIDI part"))
                .setSingleChoiceItems(names,s.track,(d,i)->{d.dismiss();source(i,s.upper,s.transpose);}).show();
    }
    private void pickSection(){
        List<Integer> slots=new ArrayList<>();slots.add(MelodyRange.WHOLE);
        for(int i=0;i<8;i++)if(r.count(i)>0)slots.add(i);
        String[] names=new String[slots.size()];
        for(int i=0;i<names.length;i++)names[i]=r.sectionLabel(slots.get(i));
        new PixelDialog(a).setTitle(tr("Части по тактам","Parts by bar"))
                .setSingleChoiceItems(names,slots.indexOf(r.slot),(d,i)->{
                    d.dismiss();r.choose(slots.get(i));refresh("");
                }).show();
    }
    private void preset(){
        String[] labels=en?new String[]{"4 steps","8 steps","16 steps","1 bar","2 bars","4 bars","Full melody"}:
                new String[]{"4 шага","8 шагов","16 шагов","1 такт","2 такта","4 такта","Вся мелодия"};
        new PixelDialog(a).setTitle(tr("Длина от A","Length from A")).setItems(labels,(d,i)->{
            if(i<3)r.range(r.from,Math.min(r.size(),r.from+(4<<i)));
            else if(i<6)r.barLength(1<<(i-3));
            else r.choose(MelodyRange.WHOLE);
            refresh("");
        }).show();
    }
}
