// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONException;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

/** A read-only project coach. Binding does not start a radio session. */
public final class ProjectCoachActivity extends Studio {
    private boolean en,bound,reading,failed;
    private ProjectCoach.Jam jam;
    private ProjectCoach.Scan scan;
    private ProjectCoach snapshot;
    private LiveService service;
    private LinearLayout results;
    private Button check;
    private TextView state;
    private final LiveService.Listener changes=refresh->sync();
    private final ServiceConnection link=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            if(!bound)return;
            service=((LiveService.Local)binder).service();
            service.listen(changes);
            sync();
        }
        @Override public void onServiceDisconnected(ComponentName name){
            service=null;sync();
        }
    };

    private String tr(String ru,String english){return en?english:ru;}
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        Intent i=getIntent();
        int bpm=i.getIntExtra("jamBpm",0),index=i.getIntExtra("jamStyleIndex",-1);
        jam=new ProjectCoach.Jam(i.getStringExtra("jamStyle"),bpm,i.getIntExtra("jamLow",0),i.getIntExtra("jamHigh",0));
        if(index>=0)new Thread(()->{
            try{
                byte[] bytes=LessonIO.read(getAssets().open("jam.json"),1<<20);
                JSONObject style=new JSONObject(new String(bytes,StandardCharsets.UTF_8)).getJSONArray("styles").getJSONObject(index);
                ProjectCoach.Jam detailed=ProjectCoach.Jam.style(style,bpm);
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed())return;
                    jam=detailed;
                    if(bound)build();
                });
            }catch(Exception ignored){ /* The course layout also works without a local Jam pack. */ }
        },"CoachStyle").start();
    }
    @Override protected void onStart(){
        super.onStart();
        en=getSharedPreferences("practice",MODE_PRIVATE).getBoolean("english",false);
        build();
        bound=bindService(new Intent(this,LiveService.class),link,BIND_AUTO_CREATE);
    }
    @Override protected void onStop(){
        if(service!=null)service.unlisten(changes);
        service=null;scan=null;snapshot=null;reading=failed=false;
        if(bound){bound=false;unbindService(link);}
        super.onStop();
    }
    private boolean live(){
        return service!=null && service.live && service.ready && service.connected();
    }
    private boolean current(){
        return live() && scan!=null && scan.same(service.sessionId(),service.currentCode,
                service.currentProject,service.setActive) && !service.transferring && !service.browsing
                && !service.training && !service.bleRecording;
    }
    private void sync(){
        if(scan!=null && !current()){
            failed=reading;
            scan=null;snapshot=null;reading=false;
            render();
        }
        boolean connected=live();
        boolean free=connected && !service.busy && !service.training && !service.bleRecording &&
                !service.browsing && !service.transferring;
        enable(check,free && !reading);
        check.setText(reading?tr("Считываю…","Reading…"):
                tr("Проверить FM-1","Check FM-1"));
        state.setTextColor(failed?GOLD:reading?CYAN:SUB);
        state.setText(failed?tr("Не удалось сверить все пять дорожек. Проверь подключение LIVE и повтори.",
                "Could not verify all five tracks. Check LIVE and try again."):
                reading?tr("Читаю текущие паттерны. Не меняй проект.","Reading current patterns. Keep this project open."):
                !connected?tr("Для проверки подключи FM-1 в LIVE на главном экране.",
                        "Connect FM-1 in LIVE on the home screen to check."):
                !free?tr("FM-1 занят. Заверши текущее действие.","FM-1 is busy. Finish the current action first."):
                tr("Только чтение. Во время проверки оставь те же паттерны.",
                        "Read only. Keep the same patterns selected while checking."));
    }
    private void begin(){
        if(reading || !live() || service.busy || service.training || service.bleRecording ||
                service.transferring || service.browsing)return;
        snapshot=null;reading=true;failed=false;
        scan=new ProjectCoach.Scan(service.sessionId(),service.currentCode,service.currentProject,service.setActive);
        render();sync();
        if(reading)read(scan);
    }
    private void read(ProjectCoach.Scan ticket){
        service.courseRequest(new byte[]{(byte)ticket.selector()},(bytes,error)->{
            if(ticket!=scan || isFinishing() || isDestroyed())return;
            try{
                if(!current() || service.busy || error!=null || bytes==null)throw new JSONException("Read interrupted");
                snapshot=ticket.accept(bytes);
                if(snapshot==null){read(ticket);return;}
            }catch(JSONException e){
                scan=null;snapshot=null;failed=true;
            }
            reading=false;
            render();sync();
        });
    }
    private void lesson(String id){
        startActivity(new Intent(this,SloopCourseActivity.class).putExtra("courseId",id));
    }

    private void build(){
        LinearLayout page=box(null,false);page.setGravity(Gravity.TOP);
        LinearLayout nav=box(page,true);
        nav.setPadding(dp(4),dp(4),dp(8),dp(4));
        iconButton(nav,tr("Назад","Back"),R.drawable.trainer_back,INK,this::finish);
        weight(heading(nav,tr("Что добавить","What to add"),19));
        Button language=action(nav,en?"EN":"RU",false,()->{
            en=!en;
            getSharedPreferences("practice",MODE_PRIVATE).edit().putBoolean("english",en).apply();
            build();
        });
        language.setContentDescription(tr("Язык подсказок","Advice language"));
        ScrollView scroll=new ScrollView(this);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout column=box(null,false);scroll.addView(column);
        int pad=dp(12);
        column.setPadding(pad,pad,pad,dp(28));
        LinearLayout card=box(column,false);
        card.setBackground(SignalArt.panel(density(),false,52));
        card.setPadding(pad,pad,pad,pad);
        text(card,"SLOOP  /  LIVE",18,MINT,true);
        String style=jam.styleName(en);
        if(jam.low>0)text(card,(style.isEmpty()?"Jam":style)+"  ·  "+jam.target(),14,GOLD,true);
        gap(card,10);
        state=text(card,"",14,SUB,false);
        gap(card,12);
        check=action(card,"",true,this::begin);
        leading(check,R.drawable.ic_bluetooth,DARK,18);
        results=box(column,false);
        render();sync();
        setContentView(page);
    }

    private void render(){
        results.removeAllViews();
        if(reading)return;
        ProjectCoach p=snapshot;
        gap(results,14);
        if(p!=null){
            heading(results,p.bpm+" BPM   ·   "+p.count+"/5 "+tr("с нотами","with notes"),19);
            text(results,"SONG   ·   "+tr("строк ","lines ")+p.lines+"   ·   "+tr("тактов ","bars ")+p.bars,15,CYAN,true);
            gap(results,6);
            text(results,tr("Снимок текущих паттернов. После правок проверь заново.",
                    "Current patterns at check time. Check again after editing."),14,SUB,false);
            gap(results,12);
            String next=p.suggest(jam);
            LinearLayout hint=box(results,false);
            hint.setBackground(frame(PANEL,GOLD));
            hint.setPadding(dp(14),dp(12),dp(14),dp(14));
            text(hint,tr("Следующий шаг","Next step"),18,GOLD,true);
            gap(hint,6);
            text(hint,advice(next,p),15,INK,false);
            gap(hint,12);open(hint,next,true);
            gap(results,14);
            text(results,tr("Пять дорожек","Five tracks"),19,VIOLET,true);
            gap(results,4);
            text(results,tr("DLY и REV показывают базовые посылы. Эхо и хвост проверь на слух.",
                    "DLY and REV are base sends. Listen for the actual echo and tail."),14,SUB,false);
        }else{
            text(results,tr("Проверка вручную","Manual check"),19,GOLD,true);
            gap(results,6);
            text(results,tr("Показаний FM-1 пока нет. На TRACKS послушай каждый слой. Выбери идею для свободного паттерна.",
                    "No FM-1 readings yet. Listen to each layer in TRACKS and pick an idea for a spare pattern."),15,INK,false);
            gap(results,8);open(results,"tempo",false);
            if(jam.styled()){
                gap(results,12);
                int k=jam.first();
                text(results,tr("Начни с дорожки ","Start with track ")+(k+1),17,VIOLET,true);
                text(results,jam.tip(k,en),15,INK,false);
            }
        }
        gap(results,8);
        text(results,jam.styled()?tr("Роли предложены для джема. В уроках номера дорожек могут отличаться. Работай с копией.",
                "Roles are suggestions for this jam. Lessons may use different track numbers. Work on a copy."):
                tr("Роли взяты из курса. Сначала сохрани копию проекта.",
                    "Roles follow the course layout. Save a copy first."),14,SUB,false);
        for(int k=0;k<5;k++){
            gap(results,8);
            LinearLayout row=box(results,false);
            row.setPadding(dp(12),dp(10),dp(12),dp(10));
            ProjectCoach.Track t=p==null?null:p.tracks[k];
            int hue=t==null?VIOLET:t.notes==0 || t.mute || t.level==0?GOLD:MINT;
            row.setBackground(frame(PANEL,hue));
            String label=tr("Дорожка ","Track ")+(k+1);
            if(t!=null){
                label+="   ·   P"+t.pattern+"   ·   "+tr("нот ","notes ")+t.notes;
                text(row,label,17,hue,true);
                String flags=(t.mute?"   MUTE":"")+(t.arp?"   ARP":"");
                text(row,"LVL "+t.level+"   DLY "+t.delay+"   REV "+t.reverb+flags,14,INK,true);
                text(row,"CHO "+t.chorus+"   ·   "+tr("Блокировки ","Locks ")+t.locks,14,SUB,false);
                gap(row,8);
            }
            String id=jam.lesson(k);
            if(id==null)text(row,(t==null?label+"  ·  ":"")+tr("На твой выбор","Your choice"),15,SUB,true);
            else{
                Button b=open(row,id,false);
                if(t==null)b.setText(label+"  ·  "+title(id));
            }
        }
        gap(results,16);
        text(results,tr("Сверь на слух","Check by ear"),19,CYAN,true);
        for(String id:new String[]{"focus","arrange","delay","reverb","usb-take"}){
            gap(results,8);open(results,id,false);
        }
    }
    private Button open(LinearLayout parent,String id,boolean primary){
        Button b=action(parent,title(id),primary,()->lesson(id));
        b.setCompoundDrawablePadding(dp(6));
        b.setCompoundDrawables(null,null,icon(R.drawable.trainer_arrow,primary?DARK:VIOLET,18),null);
        return b;
    }
    private String title(String id){
        switch(id){
            case "tempo":return tr("Темп","Tempo");
            case "kick":return tr("Бочка","Kick drum");
            case "bass-grid":return tr("Бас между ударами","Offbeat bass");
            case "harmony-grid":return tr("Два аккорда","Two chords");
            case "arp-grid":return tr("Арпеджио","Arpeggio");
            case "bubble-line":return tr("Мелодия с паузой","Melody with a rest");
            case "focus":return tr("Слои и MUTE","Layers and MUTE");
            case "levels":return tr("Уровни","Levels");
            case "song-lines":return tr("Строки SONG","SONG lines");
            case "arrange":return tr("Форма трека","Arrangement");
            case "delay":return "Delay";
            case "reverb":return "Reverb";
            case "usb-take":return tr("Запись по USB","Record via USB");
            default:throw new IllegalArgumentException(id);
        }
    }
    private String advice(String id,ProjectCoach p){
        switch(id){
            case "tempo":return tr("Сейчас ","Current tempo ")+p.bpm+tr(" BPM. Для джема попробуй "," BPM. For this jam try ")+jam.target()+".";
            case "focus":return tr("На дорожке ","Track ")+p.firstQuiet(true)+tr(" есть ноты и включён MUTE. Сравни звучание с ней и без неё.",
                    " has notes and MUTE is on. Compare it in and out of the mix.");
            case "levels":return tr("На дорожке ","Track ")+p.firstQuiet(false)+tr(" есть ноты, но LVL равен нулю. Проверь баланс.",
                    " has notes with LVL at zero. Check the balance.");
            case "song-lines":return tr("В выбранных паттернах есть ноты. В SONG пока нет строк. Собери вступление, основную часть и возврат.",
                    "The suggested patterns have notes. SONG has no lines yet. Build an intro, a main section and a return.");
            case "arrange":return tr("Попробуй форму из трёх строк на восемь тактов. Два такта P1, четыре P2 и снова два P1.",
                    "Try eight bars across three lines. Two bars of P1, four of P2, then two of P1.");
            case "delay":return tr("Все пять базовых DLY на нуле. Попробуй короткое эхо в паузе мелодии.",
                    "All five base DLY sends are at zero. Try a short echo during a pause in the melody.");
            case "reverb":return tr("Все пять базовых REV на нуле. Сравни аккорды с небольшим посылом и без него.",
                    "All five base REV sends are at zero. Compare chords with a little reverb and without it.");
            case "usb-take":return tr("Прослушай SONG. Если слои не спорят и хвосты слышны, запиши пробный дубль.",
                    "Listen to SONG. If the layers sit well and tails are clear, record a test take.");
            default:
                int k=jam.index(id);
                if(k<0)throw new IllegalArgumentException(id);
                return tr("На дорожке ","On track ")+(k+1)+tr(" в P"," pattern P")+p.tracks[k].pattern+
                        tr(" нет нот. "," has no notes. ")+(jam.styled()?jam.tip(k,en):
                        tr("Вот идея из курса.","Try this idea from the course."));
        }
    }
}
