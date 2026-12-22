// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.json.*;

import static io.github.yukurguz.sloopprojects.SchoolMap.*;

/** One offline route through the SMK stages, played on FM-1. Only indexes
 * the built-in course. Actual lessons and checks stay in their activities. */
public final class SchoolActivity extends Studio {
    private static final String PREF="school-map";
    private static final int[] INKS={MINT,GOLD,PINK,CYAN,VIOLET};
    private SchoolMap model;
    private SharedPreferences prefs,practice,missions;
    private int expanded=-1,folded=-1;
    private boolean english,level;
    private String query="";
    private ListView list;
    private TextView count,focusLabel,focusTitle,empty;
    private Button all,route,clear,play;
    private SchoolTrail trail;
    private Rows rows;
    private int first,offset;

    public static boolean available(Context c){
        try(InputStream stream=c.getAssets().open("school.json")){return stream.read()!=-1;}
        catch(java.io.IOException absent){return false;}
    }
    private String tr(String ru,String en){return english?en:ru;}
    private String n(int human){return SchoolMap.number(human);}
    private String lessons(int total){
        if(english)return total==1?" lesson":" lessons";
        if(total%100>=11 && total%100<=14)return " уроков";
        return total%10==1?" урок":total%10>=2 && total%10<=4?" урока":" уроков";
    }

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences(PREF,MODE_PRIVATE);
        practice=getSharedPreferences("practice",MODE_PRIVATE);
        missions=getSharedPreferences("fm1-missions",MODE_PRIVATE);
        english=practice.getBoolean("english",false);
        level=prefs.getBoolean("level",false);
        if(state!=null){
            query=state.getString("query","");
            expanded=state.getInt("expanded",-1);folded=state.getInt("folded",-1);
            first=state.getInt("first");offset=state.getInt("offset");
        }
        LinearLayout loading=box(null,false);
        loading.setGravity(Gravity.CENTER);
        TextView label=heading(loading,tr("Открываю школу…","Opening school…"),19);
        setContentView(loading);
        new Thread(()->{
            try{
                SchoolMap result=readMap();
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed())return;
                    model=result;layout();
                });
            }catch(Exception invalid){
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed())return;
                    label.setText(tr("Карта уроков недоступна","School map unavailable"));
                    action(loading,tr("Назад","Back"),false,this::finish);
                });
            }
        },"School-index").start();
    }

    private SchoolMap readMap() throws Exception{
        JSONObject root=new JSONObject(new String(LessonIO.read(getAssets().open("school.json"),2<<20),
                StandardCharsets.UTF_8));
        JSONArray stages=root.getJSONArray("stages");
        if(root.getInt("version")!=1 || stages.length()!=STAGES)throw new JSONException("stages");
        SchoolMap map=new SchoolMap();
        int total=0;
        for(int j=0;j<stages.length();j++){
            JSONObject obj=stages.getJSONObject(j);
            Stage g=new Stage(j,obj.getString("id"),obj.getString("title"),obj.getString("titleEn"),
                    obj.getInt("need"),obj.getBoolean("shelf"));
            map.stages.add(g);
            JSONArray lessons=obj.getJSONArray("lessons");
            if(lessons.length()==0)throw new JSONException("empty stage");
            for(int i=0;i<lessons.length();i++){
                JSONObject row=lessons.getJSONObject(i);
                new Item(g,row.getString("id"),row.getString("type"),row.getString("title"),
                        row.getString("titleEn"),row.getString("hint"),row.getString("hintEn"),
                        row.optString("alias",""));
                total++;
            }
        }
        if(total!=LESSONS)throw new JSONException("lessons");
        return map;
    }

    private void remember(){
        if(list==null || list.getChildCount()==0)return;
        first=list.getFirstVisiblePosition();
        offset=list.getChildAt(0).getTop();
    }
    @Override protected void onSaveInstanceState(Bundle state){
        remember();super.onSaveInstanceState(state);
        state.putString("query",query);state.putInt("expanded",expanded);state.putInt("folded",folded);
        state.putInt("first",first);state.putInt("offset",offset);
    }
    @Override protected void onResume(){
        super.onResume();
        if(model==null)return;
        if(english!=practice.getBoolean("english",false)){
            remember();english=!english;layout();
        }else refresh();
    }

    private void grades(){
        for(Stage g:model.stages)for(Item l:g.items){
            l.score=l.mission?missions.getInt("score/"+l.id,-1):practice.getInt("best/"+l.id,-1);
            l.done=l.mission?missions.getBoolean("done/"+l.id,false):l.score>=0;
        }
        model.refresh(level,PracticeStats.schoolPoints(this),prefs.getString("last",""));
    }
    private void fill(View v,float fraction,boolean horizontal){
        v.setLayoutParams(new LinearLayout.LayoutParams(horizontal?0:-1,horizontal?-1:0,fraction));
    }
    private void layout(){
        Configuration cfg=getResources().getConfiguration();
        boolean wide=cfg.screenWidthDp>=600 || cfg.screenWidthDp>=470 && cfg.screenHeightDp<420;
        boolean small=cfg.screenHeightDp<630 || cfg.fontScale>=1.2f;
        // The root keeps focus when the user taps Search on the soft keyboard.
        LinearLayout root=box(null,wide);
        root.setGravity(Gravity.TOP);
        root.setPadding(dp(10),dp(4),dp(10),dp(4));
        root.setFocusableInTouchMode(true);root.requestFocus();
        LinearLayout menu=box(null,false);
        menu.setGravity(Gravity.TOP);
        if(wide){
            ScrollView rail=new ScrollView(this);
            rail.addView(menu);root.addView(rail,dp(Math.max(224,Math.min(334,cfg.screenWidthDp*43/100))),-1);
            gap(root,10);
        }else root.addView(menu,-1,-2);
        LinearLayout body=box(root,false);fill(body,1,wide);
        body.setGravity(Gravity.TOP);
        LinearLayout top=box(menu,true);
        iconButton(top,tr("Назад","Back"),R.drawable.trainer_back,INK,this::finish);
        TextView title=heading(top,tr("Школа SMK","SMK School"),cfg.screenWidthDp<350?18:21);
        weight(title);
        Button lang=action(top,english?"RU":"EN",false,()->{
            remember();english=!english;practice.edit().putBoolean("english",english).apply();layout();
        });
        lang.setMinimumWidth(dp(48));
        lang.setContentDescription(tr("На английском","Switch to Russian"));
        gap(menu,4);
        LinearLayout hero=box(menu,false);
        hero.setBackground(frame(PANEL,VIOLET));hero.setPadding(dp(12),dp(9),dp(12),dp(9));
        count=text(hero,"",13,INK,true);
        trail=new SchoolTrail(this,model);
        hero.addView(trail,-1,dp(!wide && small?30:54));top(trail,4);
        focusLabel=text(hero,"",12,GOLD,true);top(focusLabel,4);
        if(wide || !small){
            focusTitle=heading(hero,"",18);truncate(focusTitle,2);
        }else focusTitle=null;
        play=action(hero,"",true,()->open(model.next));top(play,5);
        play.setCompoundDrawables(null,null,icon(R.drawable.trainer_play,DARK,18),null);
        play.setCompoundDrawablePadding(dp(5));
        gap(menu,6);
        LinearLayout filters=box(menu,true);
        all=action(filters,tr("Все уроки","All lessons"),false,()->setLevel(false));
        weight(all);gap(filters,5);
        route=action(filters,tr("По уровню","By level"),false,()->setLevel(true));
        weight(route);
        if(!wide)gap(menu,5);
        LinearLayout search=box(body,true);search.setBackground(frame(PANEL,LINE));
        EditText input=input(tr("Поиск по школе","Search school"));
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        leading(input,R.drawable.ic_search,SUB,18);
        input.setText(query);input.setSelection(query.length());
        // In portrait, reclaim the space above search when the soft keyboard
        // leaves too little room to select an exercise. Restoring the window
        // also restores the card, even if the field keeps input focus.
        if(!wide)root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->
                show(hero,!input.hasFocus() || b-t>=dp(470)));
        search.addView(input);weight(input);
        clear=iconButton(search,tr("Очистить поиск","Clear search"),R.drawable.ic_close,SUB,()->{
            input.setText("");root.requestFocus();dismissKeyboard();
        });
        gap(body,4);
        empty=text(body,tr("Уроков не найдено","No lessons found"),16,SUB,true);
        top(empty,8);
        list=new ListView(this);body.addView(list);fill(list,1,false);
        list.setDivider(null);list.setCacheColorHint(0);list.setSelector(android.R.color.transparent);
        rows=new Rows();list.setAdapter(rows);
        list.setOnItemClickListener((parent,v,i,id)->{
            Row row=model.visible.get(i);
            if(row instanceof Stage){
                if(normalize(query).isEmpty())expanded=expanded==row.stage?-1:row.stage;
                else folded=folded==row.stage?-1:row.stage;
                filter();
                list.setSelectionFromTop(model.visible.indexOf(row),0);
            }else open((Item)row);
        });
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable s){}
            public void onTextChanged(CharSequence s,int a,int b,int count){
                query=s.toString();folded=-1;filter();list.setSelection(0);
            }
        });
        input.setOnEditorActionListener((v,id,event)->{
            if(id!=EditorInfo.IME_ACTION_SEARCH)return false;
            root.requestFocus();dismissKeyboard();return true;
        });
        setContentView(root);refresh();
        list.setSelectionFromTop(first,offset);
    }
    private void dismissKeyboard(){
        android.view.inputmethod.InputMethodManager imm=getSystemService(android.view.inputmethod.InputMethodManager.class);
        if(imm!=null)imm.hideSoftInputFromWindow(list.getWindowToken(),0);
    }
    private void setLevel(boolean value){
        if(level==value)return;
        level=value;prefs.edit().putBoolean("level",value).apply();
        refresh();
    }
    private void toggle(Button b,boolean selected){
        b.setBackground(ripple(selected?VIOLET:PANEL,8));b.setTextColor(selected?DARK:INK);
        b.setSelected(selected);
    }
    private void refresh(){
        grades();toggle(all,!level);toggle(route,level);
        Item next=model.next;
        Stage group=model.stages.get(next.stage);
        focusLabel.setText(tr("Ступень ","Stage ")+n(next.stage+1)+" · "+group.title(english)
                +(level?" · "+model.points+tr(" очк."," pts")+(PracticeStats.schoolLinked(this)?" · SMK":""):""));
        if(focusTitle!=null)focusTitle.setText(next.title(english));
        String playText=model.completed==LESSONS?tr("Повторить","Review"):
                model.completed==0?tr("Начать","Start"):tr("Продолжить","Continue");
        play.setText(playText);
        play.setContentDescription(playText+" · "+next.title(english));
        trail.invalidate();filter();
    }
    private void filter(){
        model.filter(query,expanded,folded);
        show(clear,!query.isEmpty());show(empty,model.visible.isEmpty());
        count.setText(normalize(query).isEmpty()?
                model.finishedStages+" / "+STAGES+tr(" ступени   ·   "," stages   ·   ")+
                model.completed+" / "+LESSONS+lessons(LESSONS):
                tr("Найдено уроков · ","Matching lessons · ")+model.matched);
        rows.notifyDataSetChanged();
    }
    private String reason(Item l,Stage g){
        return model.points<g.need?tr("Нужно ","Need ")+g.need+tr(" очков"," points"):
                tr("Сначала урок ","Complete lesson ")+n(l.position);
    }
    private void open(Item l){
        dismissKeyboard();
        if(!l.open){
            Toast.makeText(this,reason(l,model.stages.get(l.stage)),Toast.LENGTH_SHORT).show();
            return;
        }
        prefs.edit().putString("last",l.id).apply();
        startActivity(new Intent(this,l.mission?MissionActivity.class:TrainerActivity.class).putExtra(EXTRA,l.id));
    }
    private final class Rows extends BaseAdapter {
        @Override public int getCount(){return model.visible.size();}
        @Override public Row getItem(int index){return model.visible.get(index);}
        @Override public long getItemId(int i){return i;}
        @Override public int getViewTypeCount(){return 2;}
        @Override public int getItemViewType(int i){return getItem(i) instanceof Stage?0:1;}
        @Override public View getView(int pos,View recycled,ViewGroup parent){
            Line v=recycled==null?new Line(getItemViewType(pos)==0):(Line)recycled;
            v.bind(getItem(pos));return v;
        }
    }
    private final class Line extends LinearLayout {
        final TextView number,title,meta,hint,edge;
        final LinearLayout row;
        Line(boolean header){
            super(SchoolActivity.this);
            setOrientation(VERTICAL);
            setPadding(dp(header?0:10),0,0,dp(header?5:3));
            row=box(this,true);row.setPadding(dp(9),dp(9),dp(9),dp(9));
            row.setMinimumHeight(dp(62));
            number=heading(row,"",header?18:15);number.setGravity(Gravity.CENTER);
            number.setMinWidth(dp(36));number.setMinHeight(dp(36));
            gap(row,9);
            LinearLayout content=box(row,false);weight(content);
            title=heading(content,"",header?18:16);
            meta=text(content,"",12,SUB,true);top(meta,2);
            hint=text(content,"",13,SUB,false);top(hint,3);
            edge=text(row,"",15,SUB,true);edge.setPadding(dp(6),0,0,0);
        }
        void bind(Row entry){
            Stage g=model.stages.get(entry.stage);
            int ink=INKS[entry.stage%INKS.length];
            title.setText(entry.title(english));
            if(entry instanceof Stage){
                boolean open=normalize(query).isEmpty()?expanded==g.stage:folded!=g.stage;
                boolean locked=level && model.points<g.need && g.completed==0;
                number.setText(n(g.stage+1));number.setTextColor(locked?SUB:ink);
                number.setBackground(frame(DARK,locked?LINE:ink));
                title.setTextColor(locked?SUB:INK);
                meta.setTextColor(g.complete()?MINT:SUB);
                meta.setText(g.completed+" / "+g.items.size()+lessons(g.items.size())+
                        (level?"  ·  "+g.need+tr(" очк."," pts"):""));
                show(hint,false);edge.setText("");
                edge.setCompoundDrawables(null,null,icon(g.complete()?R.drawable.trainer_trophy:
                        open?R.drawable.trainer_expand:R.drawable.trainer_arrow,ink,20),null);
                row.setBackground(ripple(open?DIM:PANEL,8));
                setContentDescription(tr("Ступень ","Stage ")+(g.stage+1)+", "+entry.title(english)+", "+meta.getText()+
                        (open?tr(". Свернуть",". Collapse"):tr(". Раскрыть",". Expand")));
            }else{
                Item l=(Item)entry;
                number.setText(n(l.position+1));
                number.setTextColor(l.open?ink:SUB);
                number.setBackground(frame(PANEL,l==model.next?MINT:LINE));
                title.setTextColor(l.open?INK:SUB);
                String kind=l.mission?tr("Миссия","Mission"):l.midi?"MIDI":tr("Практика","Practice");
                meta.setTextColor(l.done?MINT:!l.open?GOLD:ink);
                meta.setText(!l.open?reason(l,g):l.done?kind+" · "+tr("Пройдено","Done")+
                        (l.score>=0?" · "+l.score+"%":""):kind);
                show(hint,true);hint.setText(english?l.enHint:l.ruHint);
                edge.setText("");
                edge.setCompoundDrawables(null,null,icon(l.done?R.drawable.ic_star_on:
                        l.open?R.drawable.trainer_play:R.drawable.trainer_keys,l.done?GOLD:l.open?ink:SUB,16),null);
                row.setBackground(ripple(l==model.next?DIM:DARK,8));
                setContentDescription(n(l.position+1)+" · "+title.getText()+", "+meta.getText()+". "+hint.getText());
            }
        }
    }
}
