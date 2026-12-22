// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Intent;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;

/** Guided FM-1 panel work and short graded keyboard exercises. This screen
 * never opens a MIDI/BLE port and cannot change a project or send a note. */
public final class MissionActivity extends Studio {
    private static final int EXERCISE=47;
    private String ALL="Все темы";
    private boolean en,bound,checking;
    private LiveService service;
    private int requestId;
    private String feedback="";
    private boolean accepted;
    private TextView report;
    private Button checkButton;
    private MissionPlan plan;
    private int checkpoint,used;
    private final ServiceConnection link=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            service=((LiveService.Local)binder).service();
        }
        @Override public void onServiceDisconnected(ComponentName name){
            service=null;requestId++;
            if(checking)message(tr("Соединение потеряно.","Connection lost."),false);
        }
    };
    private String tr(String ru,String english){return en?english:ru;}
    @Override protected void onStart(){
        super.onStart();
        bound=bindService(new Intent(this,LiveService.class),link,BIND_AUTO_CREATE);
        if(en!=getSharedPreferences("practice",MODE_PRIVATE).getBoolean("english",false))recreate();
    }
    @Override protected void onStop(){
        requestId++;checking=false;service=null;
        if(checkButton!=null)checkButton.setEnabled(true);
        if(bound){unbindService(link);bound=false;}
        super.onStop();
    }
    private final ArrayList<Mission> items=new ArrayList<>(), filtered=new ArrayList<>();
    private final LinkedHashSet<String> sections=new LinkedHashSet<>();
    private SharedPreferences progress;
    private Mission selected;
    private String query="", section=ALL, pending="";
    private boolean unfinished;
    private int first,offset,part;
    private ListView list;
    private TextView count, empty;
    private Button filter, status;
    private PixelRelic shrine;

    static boolean available(android.content.Context context){
        try(InputStream in=context.getAssets().open("missions.json")){
            return in.read()>=0;
        }catch(java.io.IOException missing){
            return false;
        }
    }

    private static final class Mission {
        final String id,section,title,setup,action,check,notice,index;
        final JSONArray exercises;
        final JSONObject data;
        Mission(JSONObject row,boolean en) throws org.json.JSONException {
            data=row;
            id=row.getString("id");
            section=MissionPlan.field(row,"section",en);
            title=MissionPlan.field(row,"title",en);
            setup=MissionPlan.field(row,"setup",en);
            action=MissionPlan.field(row,"action",en);
            check=MissionPlan.field(row,"check",en);
            notice=MissionPlan.field(row,"notice",en);
            exercises=row.getJSONArray("exercises");
            index=normalize(title+" "+section+" "+action+" "+check+" "+row.optString("title")+" "+row.optString("titleEn"));
        }
    }
    private static String normalize(String s){
        return s.toLowerCase(Locale.ROOT).replace('ё','е').trim();
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        progress=getSharedPreferences("fm1-missions",MODE_PRIVATE);
        en=getSharedPreferences("practice",MODE_PRIVATE).getBoolean("english",false);
        ALL=tr("Все темы","All topics");section=ALL;
        if(state!=null){
            query=state.getString("query","");
            section=state.getString("section",ALL);
            first=state.getInt("first");
            offset=state.getInt("offset");
            unfinished=state.getBoolean("unfinished");
            pending=state.getString("pending","");
        }
        LinearLayout opening=panel();
        text(opening,tr("Открываю миссии…","Opening missions…"),16,SUB,false);
        setContentView(opening);
        String initial=getIntent().getStringExtra("schoolLesson");
        String id=state==null?(initial==null?"":initial):state.getString("id","");
        // A pending activity result must be attachable immediately after
        // process recreation. Only this path restores the screen synchronously.
        if(!id.isEmpty()&&state!=null)load(id);
        else new Thread(()->load(id),"FM1-Missions").start();
    }
    private void load(String id){
        try(InputStream in=getAssets().open("missions.json")){
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            byte[] chunk=new byte[8192];int n;
            while((n=in.read(chunk))>0)bytes.write(chunk,0,n);
            JSONObject doc=new JSONObject(bytes.toString("UTF-8"));
            JSONArray rows=doc.getJSONArray("missions");
            ArrayList<Mission> loaded=new ArrayList<>();
            for(int i=0;i<rows.length();i++)loaded.add(new Mission(rows.getJSONObject(i),en));
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed())return;
                sections.add(ALL);
                items.addAll(loaded);
                for(Mission m:items){
                    sections.add(m.section);
                    if(m.id.equals(id))selected=m;
                }
                if(!sections.contains(section))section=ALL;
                if(selected==null)catalog();else detail();
            });
        }catch(Exception unavailable){
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed())return;
                LinearLayout page=panel();
                header(page,tr("Миссии","Missions"));
                text(page,tr("В этой сборке нет доступных карточек FM‑1. Обычные упражнения открываются в тренажёре.","FM‑1 missions are unavailable in this build. Open the trainer for standard exercises."),16,SUB,false);
                setContentView(page);
            });
        }
    }
    private LinearLayout panel(){
        LinearLayout page=box(null,false);
        page.setGravity(Gravity.TOP);
        page.setPadding(dp(16),dp(4),dp(16),0);
        return page;
    }
    private void header(LinearLayout page,String title){
        LinearLayout row=box(page,true);
        iconButton(row,tr("Назад","Back"),R.drawable.trainer_back,INK,this::back);
        TextView h=heading(row,title,21);weight(h);truncate(h,1);
        Button lang=action(row,en?"RU":"EN",false,()->{
            getSharedPreferences("practice",MODE_PRIVATE).edit().putBoolean("english",!en).apply();recreate();
        });
        lang.setContentDescription(tr("Переключить язык","Switch language"));
        iconButton(row,tr("Что проверяется","What gets checked"),R.drawable.ic_info,SUB,this::explain);
    }
    private void explain(){
        new PixelDialog(this).setTitle(tr("Как проходят миссии","How missions work"))
            .setMessage(tr("Работай на копии. FM‑1 сохраняет изменения автоматически. REC нажимай коротко. Долгое нажатие стирает дорожку.\n\n"+
                "В LIVE тренер считывает только перечисленные параметры. Нажимай кнопку проверки на каждом этапе до перехода к следующему. Тембр, баланс и переходы оценивай на слух.\n\n"+
                "Клавиши можно сыграть на экране или на FM‑1. Результаты хранятся на телефоне.",
                "Work on a copy. The FM‑1 saves changes automatically. Tap REC briefly. A long press clears the track.\n\n"+
                "In LIVE the trainer checks only the listed settings. Check each step before moving on. Judge tone, balance and transitions by ear.\n\n"+
                "Play on screen or on the FM‑1. Results stay on your phone."))
            .setPositiveButton(tr("Понятно","OK"),null).show();
    }
    private boolean done(Mission m){return progress.getBoolean("done/"+m.id,false);}
    private void position(){
        if(list==null)return;
        first=list.getFirstVisiblePosition();
        offset=list.getChildCount()>0?list.getChildAt(0).getTop():0;
    }
    @Override protected void onSaveInstanceState(Bundle out){
        position();
        out.putString("id",selected==null?"":selected.id);
        out.putString("pending",pending);
        out.putString("query",query);out.putString("section",section);
        out.putBoolean("unfinished",unfinished);
        out.putInt("first",first);out.putInt("offset",offset);
        super.onSaveInstanceState(out);
    }
    private void back(){
        if(selected==null||getIntent().hasExtra("schoolLesson")){finish();return;}
        requestId++;checking=false;selected=null;pending="";feedback="";catalog();
    }
    @Override public void onBackPressed(){back();}
    private void catalog(){
        LinearLayout page=panel();header(page,tr("Миссии","Missions"));
        page.setFocusableInTouchMode(true);page.requestFocus();
        int screen=getResources().getConfiguration().screenHeightDp;
        shrine=PixelRelic.banner(this,page,PixelRelic.QUEST,screen<660?62:86);
        LinearLayout field=box(page,true);field.setBackground(frame(PANEL,0xff65499d));
        EditText search=input(tr("Найти тему или параметр","Find a topic or control"));
        leading(search,R.drawable.ic_search,SUB,18);field.addView(search);weight(search);
        search.setText(query);
        Button clear=iconButton(field,tr("Очистить поиск","Clear search"),R.drawable.ic_close,SUB,()->search.setText(""));
        show(clear,!query.isEmpty());
        LinearLayout tools=box(page,true);top(tools,6);
        filter=action(tools,section,false,this::chooseSection);
        weight(filter);filter.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);truncate(filter,1);
        leading(filter,R.drawable.trainer_expand,MINT,18);
        status=action(tools,tr("Осталось","To do"),false,()->{unfinished=!unfinished;refresh(true);});
        status.setContentDescription(tr("Показывать только незавершённые миссии","Show unfinished missions only"));
        count=text(page,"",14,GOLD,true);pixel(count);
        count.setPadding(dp(4),dp(6),dp(4),dp(12));
        empty=text(page,"",16,SUB,false);top(empty,10);
        list=new ListView(this);
        list.setSelector(android.R.color.transparent);list.setDivider(null);list.setDividerHeight(dp(6));
        list.setAdapter(new Rows());
        list.setOnItemClickListener((p,v,i,x)->{
            InputMethodManager im=getSystemService(InputMethodManager.class);
            if(im!=null)im.hideSoftInputFromWindow(search.getWindowToken(),0);
            position();feedback="";selected=filtered.get(i);detail();
        });
        page.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable value){
                query=value.toString();show(clear,!query.isEmpty());refresh(true);
            }
        });
        setContentView(page);refresh(false);
    }
    private void chooseSection(){
        String[] names=sections.toArray(new String[0]);
        new PixelDialog(this).setTitle(tr("Тема","Topic"))
            .setSingleChoiceItems(names,java.util.Arrays.asList(names).indexOf(section),(d,i)->{
                section=names[i];filter.setText(section);refresh(true);d.dismiss();
            }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }
    private void refresh(boolean reset){
        if(list==null)return;
        String match=normalize(query);
        int total=0,complete=0;
        filtered.clear();
        for(Mission m:items){
            if(!ALL.equals(section)&&!section.equals(m.section))continue;
            if(!match.isEmpty()&&!m.index.contains(match))continue;
            boolean passed=done(m);
            total++;if(passed)complete++;
            if(!passed||!unfinished)filtered.add(m);
        }
        status.setSelected(unfinished);
        status.setTextColor(unfinished?DARK:SUB);
        status.setBackground(ripple(unfinished?MINT:PANEL,13));
        shrine.progress(complete,total);
        count.setText(tr("Пройдено ","Completed ")+complete+" / "+total);
        show(empty,filtered.isEmpty());
        empty.setText(total==0?tr("Совпадений нет. Попробуй другое слово или выбери все темы.","No matches. Try a different word or select all topics."):
            tr("Готово! Все миссии в этой подборке пройдены.","All missions in this set are complete."));
        ((Rows)list.getAdapter()).notifyDataSetChanged();
        if(reset){first=offset=0;}
        list.setSelectionFromTop(Math.max(0,Math.min(first,filtered.size()-1)),offset);
    }
    private final class Rows extends BaseAdapter {
        @Override public int getCount(){return filtered.size();}
        @Override public Mission getItem(int position){return filtered.get(position);}
        @Override public long getItemId(int position){return position;}
        @Override public View getView(int i,View old,ViewGroup parent){
            Mission m=getItem(i);
            LinearLayout line;
            if(old==null){
                line=box(null,true);line.setPadding(dp(10),dp(10),dp(10),dp(10));
                PixelRelic art=new PixelRelic(MissionActivity.this,0);
                line.addView(art,dp(44),dp(44));gap(line,10);
                LinearLayout labels=box(line,false);weight(labels);
                text(labels,"",12,VIOLET,true);gap(labels,3);
                truncate(heading(labels,"",16),3);
                gap(line,6);
                ImageView mark=new ImageView(MissionActivity.this);
                line.addView(mark,dp(20),dp(20));
            }else line=(LinearLayout)old;
            boolean passed=done(m);
            line.setBackground(ripple(passed?0xff18343e:PANEL,12));
            int relic=passed?PixelRelic.CHEST:m.exercises.length()>0?PixelRelic.SYNTH:
                    Math.floorMod(m.section.hashCode(),5);
            ((PixelRelic)line.getChildAt(0)).bind(relic,m.id,passed);
            LinearLayout labels=(LinearLayout)line.getChildAt(2);
            TextView note=(TextView)labels.getChildAt(0);
            note.setText(passed?tr("Пройдено · ","Completed · ")+m.section:m.section);
            note.setTextColor(passed?MINT:VIOLET);
            ((TextView)labels.getChildAt(2)).setText(m.title);
            ImageView mark=(ImageView)line.getChildAt(4);
            boolean play=m.exercises.length()>0;
            mark.setImageDrawable(icon(passed?R.drawable.trainer_trophy:
                play?R.drawable.trainer_keys:R.drawable.trainer_arrow,passed?GOLD:play?MINT:SUB,20));
            mark.setContentDescription(passed?tr("Пройдено","Completed"):play?tr("Есть упражнение на клавишах","Keyboard exercise"):m.data.optJSONArray("checks")!=null&&m.data.optJSONArray("checks").length()>0?tr("Проверка FM‑1","FM‑1 check"):tr("Самопроверка","Self-check"));
            return line;
        }
    }
    private void card(LinearLayout parent,String title,String body,int accent){
        LinearLayout block=box(parent,false);block.setBackground(frame(PANEL,0xff5a4381));
        block.setPadding(dp(14),dp(10),dp(14),dp(14));top(block,10);
        LinearLayout cap=box(block,true);
        int relic=accent==VIOLET?PixelRelic.BOOK:accent==MINT?PixelRelic.SYNTH:
                accent==GOLD?PixelRelic.CRYSTAL:PixelRelic.SCROLL;
        cap.addView(PixelRelic.tile(this,relic,title),dp(29),dp(29));gap(cap,9);
        TextView chapter=text(cap,title,16,accent,true);weight(chapter);pixel(chapter);
        TextView copy=text(block,body,16,INK,false);copy.setLineSpacing(dp(4),1);top(copy,7);
    }
    private SharedPreferences.Editor resetAttempt(Mission m){
        return progress.edit().remove("part/"+m.id).remove("step/"+m.id).remove("tracks/"+m.id).remove("earned/"+m.id);
    }
    private void detail(){detail(false);}
    private void detail(boolean restore){
        list=null;report=null;checkButton=null;
        Mission m=selected;
        long seed=progress.getLong("seed/"+m.id,0);
        if(seed==0&&m.data.has("drill")){
            seed=new java.util.Random().nextLong();
            progress.edit().putLong("seed/"+m.id,seed).apply();
        }
        try{plan=new MissionPlan(m.data,seed,en);}
        catch(Exception invalid){back();return;}
        int n=m.exercises.length(),total=plan.checks.length();
        part=progress.getInt("part/"+m.id,0);
        if(part<0||part>n)part=0;
        checkpoint=progress.getInt("step/"+m.id,0);
        if(checkpoint<0||checkpoint>total)checkpoint=0;
        used=progress.getInt("tracks/"+m.id,0);
        LinearLayout page=panel();header(page,m.section);
        ScrollView scroll=new ScrollView(this);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout body=box(null,false);scroll.addView(body);
        body.setPadding(0,dp(8),0,dp(20));
        PixelRelic gateway=new PixelRelic(this,done(m)?PixelRelic.VAULT:PixelRelic.QUEST);
        if(n+total>0)gateway.progress(done(m)&&part+checkpoint==0?n+total:part+checkpoint,n+total);
        body.addView(gateway,-1,dp(getResources().getConfiguration().screenHeightDp<480?58:96));
        gap(body,12);
        TextView title=heading(body,m.title,24);title.setPadding(dp(4),0,dp(4),dp(6));
        if(done(m))text(body,tr("Уже пройдено   ·   Можно повторить","Completed   ·   Replay available"),13,MINT,true);
        LinearLayout note=box(body,true);top(note,6);
        note.setBackground(frame(0xff372137,0xff8a5147));note.setPadding(dp(10),dp(8),dp(10),dp(8));
        note.addView(PixelRelic.tile(this,PixelRelic.SCROLL,m.id),dp(26),dp(26));gap(note,8);
        weight(text(note,tr("Используй учебную копию. Работает автосохранение.","Use a practice copy. Autosave is active."),13,GOLD,false));
        card(body,tr("Подготовка","Setup"),m.setup,VIOLET);
        card(body,tr("На FM‑1","On the FM‑1"),plan.action,MINT);
        card(body,tr("Послушай и сравни","Listen and compare"),m.check,GOLD);
        if(!m.notice.isEmpty())card(body,tr("Особенности","Notes"),m.notice,SUB);
        if(plan.dynamic){
            Button reroll=action(body,tr("Новый набор","New set"),false,()->{
                new PixelDialog(this).setTitle(tr("Сменить набор?","Change set?"))
                    .setMessage(tr("Сбросятся шаги текущей попытки. Пройденные миссии сохранятся.",
                            "This resets the current attempt. Completed missions are kept."))
                    .setPositiveButton(tr("Сменить","Change"),(d,i)->{
                        requestId++;checking=false;feedback="";
                        resetAttempt(m).remove("seed/"+m.id).apply();detail();
                    }).setNegativeButton(tr("Отмена","Cancel"),null).show();
            });top(reroll,10);
        }
        boolean opening=m.id.equals("start/0");
        if(total>0){
            StringBuilder steps=new StringBuilder();
            for(int i=0;i<total;i++){
                if(i>0)steps.append("\n");
                if(i<checkpoint)steps.append("✓ ");
                else if(i==checkpoint)steps.append("→ ");
                steps.append(i+1).append(". ").append(MissionPlan.target(plan.checks.optJSONObject(i),en));
            }
            card(body,tr("Проверка FM‑1","FM‑1 check")+"   "+checkpoint+" / "+total,steps.toString(),VIOLET);
            top(text(body,opening?tr("Для первого урока PLAY и STOP можно проверить позже. Для зачёта сыграй обе части.",
                    "PLAY and STOP can be checked later. Play both keyboard parts for credit."):
                    tr("Проверяй каждый пункт в LIVE до следующего изменения. Остальное оцени на слух.",
                       "Check each setting in LIVE before moving on. Judge the rest by ear."),14,SUB,false),8);
            report=text(body,feedback,14,accepted?MINT:GOLD,true);show(report,!feedback.isEmpty());
            if(checkpoint<total){
                checkButton=action(body,tr("Проверить","Check")+"   "+(checkpoint+1)+" / "+total,true,this::check);
                top(checkButton,10);
            }
        }
        if(part<n){
            JSONObject exercise=m.exercises.optJSONObject(part);
            String label=tr("Практика","Practice")+(n==1?"":"   "+(part+1)+" / "+n);
            card(body,label,MissionPlan.field(exercise,"hint",en),MINT);
            Button go=action(body,tr("Перейти к игре","Play exercise"),true,()->{
                if(!pending.isEmpty()||checking)return;
                pending=m.id;
                startActivityForResult(new Intent(this,TrainerActivity.class)
                        .putExtra("exercise",exercise.toString()),EXERCISE);
            });top(go,12);leading(go,R.drawable.trainer_play,DARK,18);
        }else if(n>0){
            top(text(body,tr("Клавиши пройдены","Keyboard complete")+"   "+n+" / "+n,15,MINT,true),10);
        }
        if(total==0)top(text(body,tr("Действия на панели и звук проверяешь сам.",
                "Check the panel and the sound yourself."),14,SUB,false),10);
        if(part==n && (checkpoint==total || opening)){
            boolean manual=total+n==0;
            Button finish=action(body,manual?tr("Отметить вручную","Mark manually"):
                    tr("Завершить миссию","Finish mission"),true,()->complete(m));
            top(finish,12);
        }
        setContentView(page);
        if(restore)scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
    }
    private void message(String text,boolean good){
        checking=false;feedback=text;accepted=good;
        if(report!=null){show(report,true);report.setText(text);report.setTextColor(good?MINT:GOLD);}
        if(checkButton!=null)checkButton.setEnabled(true);
    }
    private void check(){
        if(checking || checkpoint>=plan.checks.length())return;
        if(service==null||!service.ready||!service.live||service.busy){
            message(service!=null&&service.busy?tr("Сеанс занят. Повтори позже.","Session busy. Try again later."):
                    tr("В проектах подключи FM‑1 в LIVE.","Connect the FM‑1 in LIVE from Projects."),false);
            return;
        }
        int ticket=++requestId;
        message(tr("Считываю…","Reading…"),false);checking=true;checkButton.setEnabled(false);
        JSONObject step=plan.checks.optJSONObject(checkpoint);
        int selector=step.optInt("track");
        read(ticket,step,selector);
    }
    private void read(int ticket,JSONObject step,int row){
        try{
            if(!MissionPlan.compatible(step,row,used)&&row>=0){
                message(tr("Выбери нужную дорожку в TRACKS. Для слоя нужна другая дорожка 1–4.",
                        "Select the requested track in TRACKS. For layers use a different track 1–4."),false);return;
            }
            JSONObject rule=row<0?null:MissionPlan.resolve(step,row);
            int selector=row<0?255:SloopCheck.track(rule);
            service.courseRequest(new byte[]{(byte)selector},(bytes,error)->{
                if(ticket!=requestId||isDestroyed()||isFinishing())return;
                if(error!=null||bytes==null){
                    message(tr("Не удалось считать настройки. Проверь LIVE и версию прошивки.",
                            "Could not read settings. Check LIVE and firmware support."),false);return;
                }
                try{
                    if(row<0){read(ticket,step,MissionPlan.selected(bytes));return;}
                    boolean ok=MissionPlan.matches(step,rule,bytes);
                    String detail=SloopCheck.detail(rule,bytes,!en);
                    if(step.optBoolean("spread"))detail+=" · VEL "+(bytes[10]&255)+"–"+(bytes[11]&255);
                    message((ok?tr("Совпало","Match"):tr("Пока не совпадает","Not matched yet"))+"\n"+detail,ok);
                    if(!ok)return;
                    String id=selected.id;
                    if(step.optInt("track")==-1)used|=1<<row;
                    SharedPreferences.Editor save=progress.edit().putInt("step/"+id,++checkpoint).putInt("tracks/"+id,used);
                    if(checkpoint==plan.checks.length())save.putBoolean("checked/"+id,true);
                    save.apply();detail(true);
                }catch(Exception invalid){invalid();}
            });
        }catch(Exception error){invalid();}
    }
    private void invalid(){message(tr("Неверный ответ FM‑1. Повтори проверку.","Invalid FM‑1 response. Check again."),false);}
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code!=EXERCISE||selected==null||!selected.id.equals(pending))return;
        pending="";
        if(result!=RESULT_OK||data==null||part>=selected.exercises.length())return;
        String id=selected.id;
        int points=data.getIntExtra("points",0);
        int earned=progress.getInt("earned/"+id,0)+Math.max(points,50);
        SharedPreferences.Editor p=progress.edit().putInt("part/"+id,++part).putInt("earned/"+id,earned);
        String key=id+"/"+part;
        for(String field:new String[]{"score","best","errors","timing","evenness","points"})
            if(data.hasExtra(field))p.putInt(field+"/"+key,data.getIntExtra(field,-1));
        if(part==selected.exercises.length())p.putBoolean("played/"+id,true);
        p.apply();
        if(id.equals("start/0")&&part==selected.exercises.length()){complete(selected);return;}
        detail(true);
    }
    private void complete(Mission m){
        if(checking||part<m.exercises.length() || checkpoint<plan.checks.length()&&!m.id.equals("start/0"))return;
        boolean manual=part==0&&checkpoint==0;
        int points=part>0?progress.getInt("earned/"+m.id,0):manual?0:m.data.optInt("points",50);
        int gain=PracticeStats.mission(this,m.id,m.title,points);
        SharedPreferences.Editor save=resetAttempt(m).putBoolean("done/"+m.id,true);
        if(manual)save.putBoolean("manual/"+m.id,true);
        save.apply();
        Toast.makeText(this,tr("Миссия пройдена","Mission complete")+(gain>0?"   +"+gain:""),Toast.LENGTH_SHORT).show();
        back();
    }
}
