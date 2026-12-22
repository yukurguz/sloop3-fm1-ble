// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.yukurguz.sloopprojects.SavedMidiStore.Song;

/** Explicit single-file imports. No external storage permissions or BLE session of its own. */
public final class SavedMidiActivity extends Studio {
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private SavedMidiStore store;
    private SharedPreferences practice;
    private boolean en,loading,failed;
    private int generation,first,offset;
    private final List<Song> all=new ArrayList<>(),shown=new ArrayList<>();
    private final Rows rows=new Rows();
    private LinearLayout filter;
    private EditText query;
    private TextView count,emptyText;
    private Button clear,again;
    private ListView list;
    private ScrollView empty;
    private ProgressBar waitBar;
    private String tr(String ru,String english){return en?english:ru;}

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        practice=getSharedPreferences("practice",MODE_PRIVATE);
        en=practice.getBoolean("english",false);
        store=new SavedMidiStore(getFilesDir());
        LinearLayout root=box(null,false);root.setGravity(Gravity.TOP);
        int inset=dp(Math.max(12,(getResources().getConfiguration().screenWidthDp-720)/2));
        root.setPadding(inset,dp(6),inset,0);
        root.setFocusableInTouchMode(true);root.requestFocus();
        LinearLayout nav=box(root,true);
        iconButton(nav,tr("Назад","Back"),R.drawable.trainer_back,INK,this::finish);
        TextView header=heading(nav,tr("Мои MIDI","My MIDI"),21);weight(header);
        Button add=action(nav,tr("Импорт","Import"),true,this::pick);
        leading(add,R.drawable.ic_add,DARK,16);

        filter=box(root,true);top(filter,8);filter.setBackground(frame(PANEL,LINE));
        query=input(tr("Найти мелодию","Find a melody"));
        leading(query,R.drawable.ic_search,VIOLET,18);filter.addView(query);weight(query);
        query.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        query.setOnEditorActionListener((v,id,key)->{hideKeyboard();return true;});
        clear=iconButton(filter,tr("Очистить поиск","Clear search"),R.drawable.ic_close,SUB,()->query.setText(""));
        count=text(root,"",14,MINT,true);pixel(count);top(count,8);
        waitBar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        waitBar.setIndeterminate(true);root.addView(waitBar,-1,dp(6));top(waitBar,4);
        empty=new ScrollView(this);root.addView(empty,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout landing=box(null,false);empty.addView(landing);
        landing.setPadding(0,dp(8),0,dp(16));
        PixelRelic.banner(this,landing,PixelRelic.VAULT,
                getResources().getConfiguration().screenHeightDp<480?62:114);
        LinearLayout card=box(landing,false);top(card,10);
        card.setBackground(frame(PANEL,VIOLET));card.setPadding(dp(16),dp(14),dp(16),dp(15));
        emptyText=text(card,"",16,INK,false);
        again=action(card,"",true,()->{
            if(failed)reload(null);
            else if(all.isEmpty())pick();
            else {query.setText("");hideKeyboard();}
        });
        top(again,14);

        list=new ListView(this);list.setAdapter(rows);list.setDivider(null);
        list.setDividerHeight(dp(7));list.setSelector(android.R.color.transparent);
        list.setPadding(0,dp(6),0,dp(12));list.setClipToPadding(false);
        root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        if(state!=null){
            query.setText(state.getString("query",""));
            query.setSelection(query.length());
            first=state.getInt("first");offset=state.getInt("offset");
        }
        query.addTextChangedListener(new TextWatcher(){
            @Override public void onTextChanged(CharSequence s,int st,int before,int n){}
            @Override public void beforeTextChanged(CharSequence s,int st,int n,int after){}
            @Override public void afterTextChanged(Editable s){first=offset=0;render();}
        });
        setContentView(root);
    }
    @Override protected void onStart(){
        super.onStart();
        if(en!=practice.getBoolean("english",false)){recreate();return;}
        reload(null);
    }
    @Override protected void onStop(){remember();super.onStop();}
    @Override protected void onSaveInstanceState(Bundle state){
        remember();state.putInt("first",first);state.putInt("offset",offset);
        state.putString("query",query.getText().toString());super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy(){generation++;io.shutdown();super.onDestroy();}
    private void remember(){
        if(!loading && list.getChildCount()>0){
            first=list.getFirstVisiblePosition();offset=list.getChildAt(0).getTop()-list.getPaddingTop();
        }
    }
    private void hideKeyboard(){
        query.clearFocus();
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(query.getWindowToken(),0);
    }
    private void launch(Intent request){
        if(getIntent().hasExtra("ownSlot"))request.putExtra("ownSlot",getIntent().getIntExtra("ownSlot",0));
        hideKeyboard();startActivity(request);
    }
    private void pick(){
        query.setText("");first=offset=0;
        launch(new Intent(this,TrainerActivity.class).putExtra("pickMidi",true));
    }
    private void choose(Song s){
        if(!s.valid()){askRemove(s);return;}
        launch(new Intent(this,TrainerActivity.class).putExtra("savedMidi",s.id).putExtra("name",s.title));
    }
    private void askRemove(Song s){
        new PixelDialog(this).setTitle(tr("Удалить копию?","Delete local copy?"))
                .setMessage(s.title+"\n\n"+tr("Исходный MIDI-файл и оценки сохранятся.",
                        "The original MIDI file and your scores will be kept."))
                .setNegativeButton(tr("Отмена","Cancel"),null)
                .setPositiveButton(tr("Удалить","Delete"),(d,i)->reload(s.id)).show();
    }
    private void reload(String remove){
        remember();int ticket=++generation;
        loading=true;render();
        io.execute(()->{
            boolean removed=true;
            if(remove!=null)try{store.remove(remove);}catch(IOException e){removed=false;}
            boolean warn=!removed;
            List<Song> data;
            try{data=store.list();}catch(IOException e){data=null;}
            List<Song> result=data;
            runOnUiThread(()->{
                if(ticket!=generation || isFinishing() || isDestroyed())return;
                if(warn)Toast.makeText(this,tr("Не удалось удалить копию.","Couldn’t delete the copy."),Toast.LENGTH_LONG).show();
                loading=false;failed=result==null;all.clear();
                if(!failed)all.addAll(result);
                if(all.isEmpty() && query.length()>0)query.setText("");
                render();
            });
        });
    }
    private void render(){
        show(waitBar,loading);show(filter,!all.isEmpty());show(clear,query.length()>0);
        show(list,false);show(empty,false);
        if(loading){count.setText(tr("Читаю библиотеку…","Reading library…"));return;}
        String key=SavedMidiStore.key(query.getText().toString());
        shown.clear();
        for(Song s:all)if(s.query.contains(key))shown.add(s);
        count.setText(failed?tr("Библиотека недоступна","Library unavailable"):
                (tr("На телефоне · ","On this phone · ")+(key.isEmpty()?"":shown.size()+" / ")+all.size()));
        rows.notifyDataSetChanged();
        if(!shown.isEmpty()){
            show(list,true);list.setSelectionFromTop(Math.min(first,shown.size()-1),offset);return;
        }
        show(empty,true);
        if(failed){
            emptyText.setText(tr("Не удалось прочитать локальные копии.","Couldn’t read the local copies."));
            again.setText(tr("Повторить","Retry"));
        }else if(all.isEmpty()){
            emptyText.setText(tr("Выбери файл .mid или .midi до 8 МБ. Здесь останется копия для занятий без доступа к оригиналу.",
                    "Choose a .mid or .midi file up to 8 MB. Its local copy will stay here for offline practice."));
            again.setText(tr("Выбрать MIDI","Choose MIDI"));
        }else{
            emptyText.setText(tr("Таких мелодий нет.","No matching melodies."));
            again.setText(tr("Сбросить поиск","Clear search"));
        }
    }
    private final class Rows extends BaseAdapter {
        @Override public int getCount(){return shown.size();}
        @Override public Song getItem(int i){return shown.get(i);}
        @Override public long getItemId(int i){return i;}
        @Override public View getView(int i,View old,ViewGroup parent){
            Row row=old instanceof Row?(Row)old:new Row();
            row.bind(getItem(i));return row;
        }
    }
    private final class Row extends LinearLayout {
        final View cover;
        final TextView title,info,progress;
        final Button remove;
        Row(){
            super(SavedMidiActivity.this);
            setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);
            setBackground(ripple(PANEL,10));setMinimumHeight(dp(84));setFocusable(true);
            setPadding(dp(10),dp(10),dp(2),dp(10));
            cover=new View(getContext());addView(cover,dp(42),dp(42));gap(this,10);
            LinearLayout details=box(this,false);weight(details);
            title=text(details,"",16,INK,true);truncate(title,2);
            info=text(details,"",13,SUB,false);top(info,4);
            progress=text(details,"",13,GOLD,true);top(progress,4);
            remove=iconButton(this,"",R.drawable.ic_close,PINK,()->{});
        }
        void bind(Song s){
            cover.setBackground(SignalArt.cover(density(),s.id));
            title.setText(s.title);
            String phrases=practice.getString("song/"+s.id,String.valueOf(s.phrases));
            int best=practice.getInt("melody/"+s.id,-1);
            info.setText(s.valid()?s.bpm+tr(" BPM  ·  Фраз "," BPM  ·  Phrases ")+phrases:
                    tr("Повреждённая копия","Damaged copy"));
            progress.setText(best>=0?tr("Мелодия · ","Melody · ")+best+"%":
                    tr("Партий · ","Parts · ")+s.tracks);
            show(progress,s.valid());
            setContentDescription(s.valid()?tr("Открыть ","Open ")+s.title+" · "+info.getText()+" · "+progress.getText():
                    tr("Удалить повреждённую копию ","Delete damaged copy ")+s.title);
            setOnClickListener(v->choose(s));
            remove.setContentDescription(tr("Удалить копию ","Delete copy of ")+s.title);
            remove.setOnClickListener(v->askRemove(s));
        }
    }
}
