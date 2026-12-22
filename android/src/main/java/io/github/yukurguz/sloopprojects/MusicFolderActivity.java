// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.app.Dialog;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONException;
import static android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;
import io.github.yukurguz.sloopprojects.MusicFolderIndex.*;

/** Local MIDI picker. Tree access is read-only, never shared with the BLE service. */
public final class MusicFolderActivity extends Studio {
    private static final int TREE=201, PROGRESS=202;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final List<Song> visible=new ArrayList<>();
    private SharedPreferences prefs,history,practice;
    private boolean bundled,english,openingSong;
    private int offset;
    private String anchor="";
    private Button reset,again,byArtist,resumeSong;
    private TextView feedback;
    private Uri tree;
    private MusicFolderIndex index;
    private String category="",performer="",lastError="";
    private int scroll;
    private EditText query;
    private LinearLayout tools;
    private ScrollView empty;
    private TextView summary,description,stats;
    private ListView list;
    private final Rows rows=new Rows();
    private Button open,menu,select,importButton,filter,clear;
    private boolean loading;
    private Dialog details;
    private PixelRelic library;
    private ProgressBar progress;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        history=getSharedPreferences("smk_history",MODE_PRIVATE);
        bundled=getIntent().getBooleanExtra("bundled",false);
        if(bundled){archive(state);return;}
        prefs=getSharedPreferences("music_folder",MODE_PRIVATE);
        LinearLayout page=box(null,false);
        page.setGravity(Gravity.TOP);
        page.setPadding(dp(16),dp(8),dp(16),0);
        page.setFocusableInTouchMode(true);page.requestFocus();
        LinearLayout head=box(page,true);
        iconButton(head,"Назад",R.drawable.ic_close,INK,this::finish);
        TextView heading=heading(head,"Каталог MIDI",21);weight(heading);truncate(heading,1);
        open=iconButton(head,"Выбрать папку MIDI",R.drawable.ic_folder,MINT,this::pickTree);
        menu=iconButton(head,"Ещё",R.drawable.ic_menu,SUB,this::more);
        final int height=getResources().getConfiguration().screenHeightDp;
        library=PixelRelic.banner(this,page,PixelRelic.ARCHIVE,height<645?78:108);
        tools=box(page,true);top(tools,6);
        LinearLayout field=box(tools,true);weight(field);field.setBackground(frame(PANEL,0xff65499d));
        query=input("Трек или исполнитель");leading(query,R.drawable.ic_search,VIOLET,17);
        field.addView(query);weight(query);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        query.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        clear=iconButton(field,"Очистить поиск",R.drawable.ic_close,SUB,()->query.setText(""));
        gap(tools,6);
        filter=iconButton(tools,"Выбрать категорию",R.drawable.ic_sort,MINT,this::chooseCategory);
        filter.setBackground(ripple(PANEL,14));
        summary=text(page,"",14,MINT,true);pixel(summary);top(summary,9);truncate(summary,2);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);page.addView(progress,-1,dp(6));top(progress,6);
        empty=new ScrollView(this);page.addView(empty,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout landing=box(null,false);landing.setPadding(0,dp(12),0,dp(16));empty.addView(landing);
        LinearLayout card=box(landing,false);
        card.setBackground(frame(PANEL,0xff6f519c));card.setPadding(dp(14),dp(14),dp(14),dp(14));
        LinearLayout entry=box(card,true);
        entry.addView(PixelRelic.tile(this,PixelRelic.DISC,"midi"),dp(38),dp(38));gap(entry,10);
        weight(heading(entry,"Музыка с телефона",20));
        description=text(card,"",15,INK,false);top(description,10);
        select=action(card,"Выбрать папку",true,this::pickTree);top(select,16);
        LinearLayout vault=box(landing,false);vault.setBackground(frame(0xff261938,0xff815275));top(vault,12);
        vault.setPadding(dp(14),dp(12),dp(14),dp(12));
        LinearLayout relic=box(vault,true);
        relic.addView(PixelRelic.tile(this,PixelRelic.CHEST,"SMK"),dp(40),dp(40));gap(relic,12);
        stats=text(relic,"",14,INK,false);weight(stats);
        importButton=action(vault,"Импорт прогресса SMK",false,this::showHistory);
        importButton.setBackground(ripple(0xff48305f,12));importButton.setTextColor(GOLD);top(importButton,10);
        list=new ListView(this);list.setSelector(android.R.color.transparent);list.setDivider(null);list.setDividerHeight(dp(6));list.setAdapter(rows);
        list.setOnItemClickListener((p,v,position,id)->choose(visible.get(position)));
        page.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        query.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int before,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int after){}
            @Override public void afterTextChanged(Editable e){scroll=0;refresh();}
        });
        setContentView(page);
        if(state!=null){
            category=state.getString("category","");query.setText(state.getString("query",""));
            scroll=state.getInt("scroll");
        }
        String saved=state==null?null:state.getString("tree");
        if(saved==null)saved=prefs.getString("tree",null);
        if(saved!=null)scan(Uri.parse(saved),false);else refresh();
    }

    /** Embedded compositions are independent of the document-tree picker.
     * Keep the catalogue on the back stack during practice, and also keep
     * an anchor for configuration changes, process recreation and re-entry. */
    private String tr(String ru,String en){return english?en:ru;}
    private void archive(Bundle state){
        practice=getSharedPreferences("practice",MODE_PRIVATE);
        english=practice.getBoolean("english",false);
        prefs=getSharedPreferences("bundled_music",MODE_PRIVATE);
        LinearLayout page=box(null,false);
        page.setGravity(Gravity.TOP);int pad=dp(getResources().getConfiguration().screenWidthDp<360?10:16);
        page.setPadding(pad,dp(6),pad,0);
        page.setFocusableInTouchMode(true);page.requestFocus();
        LinearLayout bar=box(page,true);
        iconButton(bar,tr("Назад","Back"),R.drawable.trainer_back,INK,this::finish);
        LinearLayout caption=box(bar,false);weight(caption);
        TextView title=heading(caption,tr("Композиции","Compositions"),21);truncate(title,1);
        title.setAutoSizeTextTypeUniformWithConfiguration(13,21,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        summary=text(caption,"",12,MINT,true);summary.setMaxLines(1);
        reset=action(bar,tr("Сброс","Reset"),false,this::clearFilters);
        reset.setTextColor(MINT);reset.setContentDescription(tr("Сбросить поиск и фильтры","Reset search and filters"));
        int height=getResources().getConfiguration().screenHeightDp;
        LinearLayout hero=box(page,true);
        library=new PixelRelic(this,PixelRelic.ARCHIVE);
        hero.addView(library,new LinearLayout.LayoutParams(0,dp(height<650?60:80),1));
        resumeSong=action(height<474?bar:hero,"",false,this::resumeLast);
        if(height>=474)resumeSong.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1.7f));
        else if(getResources().getConfiguration().screenWidthDp<450)
            resumeSong.setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48)));
        resumeSong.setTextColor(GOLD);truncate(resumeSong,2);show(resumeSong,false);
        leading(resumeSong,R.drawable.trainer_play,GOLD,15);
        if(height<474 && getResources().getConfiguration().screenWidthDp<450){
            resumeSong.setPadding(dp(16),0,0,0);resumeSong.setCompoundDrawablePadding(0);
        }
        page.addOnLayoutChangeListener((v,l,t,r,b,l0,t0,r0,b0)->show(hero,b-t>=dp(474)));
        LinearLayout field=box(page,true);field.setBackground(frame(PANEL,0xff65499d));top(field,4);
        String hint=tr("Трек, исполнитель или игра","Song, artist or game");
        query=input(hint);query.setContentDescription(hint);leading(query,R.drawable.ic_search,VIOLET,17);
        query.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        query.setOnEditorActionListener((v,action,e)->{
            if(action!=EditorInfo.IME_ACTION_SEARCH)return false;
            closeKeyboard();return true;
        });
        field.addView(query);weight(query);
        clear=iconButton(field,tr("Очистить поиск","Clear search"),R.drawable.ic_close,SUB,()->query.setText(""));
        tools=box(page,true);top(tools,7);
        filter=archiveAction("",this::chooseArchiveCategory,true);
        gap(tools,5);
        byArtist=archiveAction("",this::chooseArchiveArtist,true);
        gap(tools,5);
        Button personal=archiveAction(tr("Мои MIDI","My MIDI"),this::ownMusic,false);
        personal.setTextColor(VIOLET);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);page.addView(progress,-1,dp(6));top(progress,5);
        feedback=text(page,"",15,SUB,false);top(feedback,12);truncate(feedback,3);
        again=action(page,"",false,()->{if(index==null)readArchive();else clearFilters();});top(again,10);
        list=new ListView(this);list.setSelector(android.R.color.transparent);
        list.setDivider(null);list.setDividerHeight(dp(6));list.setAdapter(rows);
        list.setFastScrollEnabled(true);
        list.setOnItemClickListener((p,v,position,id)->choose(visible.get(position)));
        list.setOnScrollListener(new AbsListView.OnScrollListener(){
            @Override public void onScrollStateChanged(AbsListView v,int mode){
                if(mode==SCROLL_STATE_TOUCH_SCROLL && query.hasFocus())closeKeyboard();
            }
            @Override public void onScroll(AbsListView v,int first,int count,int total){}
        });
        page.addView(list,new LinearLayout.LayoutParams(-1,0,1));top(list,7);
        query.setText(state==null?prefs.getString("query",""):state.getString("query",""));
        query.setSelection(query.length());
        category=state==null?prefs.getString("category",""):state.getString("category","");
        performer=state==null?prefs.getString("artist",""):state.getString("artist","");
        scroll=state==null?prefs.getInt("scroll",0):state.getInt("scroll");
        offset=state==null?prefs.getInt("offset",0):state.getInt("offset");
        anchor=state==null?prefs.getString("anchor",""):state.getString("anchor","");
        query.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int before,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int after){}
            @Override public void afterTextChanged(Editable value){if(index!=null)archiveFilter(true);}
        });
        setContentView(page);readArchive();
    }
    private Button archiveAction(String label,Runnable run,boolean menu){
        Button button=action(tools,label,false,run);weight(button);truncate(button,menu?2:1);
        button.setPadding(dp(5),dp(6),dp(5),dp(6));
        button.setAutoSizeTextTypeUniformWithConfiguration(11,15,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        if(menu){
            leading(button,R.drawable.trainer_expand,MINT,12);
            button.setCompoundDrawablePadding(dp(3));
        }
        return button;
    }
    private void ownMusic(){
        closeKeyboard();
        startActivity(withSlot(new Intent(this,SavedMidiActivity.class)));
    }
    private Intent withSlot(Intent next){
        if(getIntent().hasExtra("ownSlot"))next.putExtra("ownSlot",getIntent().getIntExtra("ownSlot",-1));
        return next;
    }
    private void resumeLast(){
        if(index==null)return;
        Song last=index.catalog.documents.get(prefs.getString("lastSong",""));
        if(last!=null)choose(last);
    }
    private void bookmark(){
        if(index==null)return;
        Song last=index.catalog.documents.get(prefs.getString("lastSong",""));
        show(resumeSong,last!=null);
        if(last==null)return;
        String back=tr("Продолжить","Resume");
        boolean compact=getResources().getConfiguration().screenHeightDp<474;
        String label=compact?(getResources().getConfiguration().screenWidthDp<450?"":back):back+"\n"+last.title;
        resumeSong.setText(label);resumeSong.setContentDescription(back+" · "+last.displayName());
    }
    private void closeKeyboard(){
        android.view.inputmethod.InputMethodManager keyboard=getSystemService(android.view.inputmethod.InputMethodManager.class);
        if(keyboard!=null)keyboard.hideSoftInputFromWindow(query.getWindowToken(),0);
        query.clearFocus();
    }
    private void readArchive(){
        loading=true;show(list,false);show(clear,false);show(tools,false);show(again,false);
        show(feedback,true);show(progress,true);query.setEnabled(false);enable(reset,false);
        feedback.setText(tr("Открываю композиции…","Opening compositions…"));
        io.execute(()->{
            try{
                if(!BundledMusic.available(this))throw new IOException();
                MusicFolderIndex data=BundledMusic.load(this);
                if(data==null || data.songs.isEmpty())throw new IOException();
                runOnUiThread(()->{
                    if(isDestroyed() || isFinishing())return;
                    index=data;loading=false;query.setEnabled(true);
                    show(progress,false);show(tools,true);
                    category=index.catalog.restoreCategory(category);
                    performer=index.catalog.restoreArtist(category,performer);
                    archiveFilter(false);bookmark();
                });
            }catch(IOException|RuntimeException error){
                runOnUiThread(()->{
                    if(isDestroyed()||isFinishing())return;
                    loading=false;show(progress,false);show(again,true);
                    feedback.setText(tr("Не удалось открыть встроенный каталог.","The built-in library could not be opened."));
                    again.setText(tr("Повторить","Try again"));
                });
            }
        });
    }
    private String allCategories(){return tr("Все категории","All categories");}
    private void chooseArchiveCategory(){
        if(index==null)return;
        closeKeyboard();
        List<String> choices=new ArrayList<>(index.catalog.categories.keySet());
        choices.add(0,"");
        String[] labels=new String[choices.size()];
        labels[0]=allCategories()+"  ·  "+index.songs.size();
        for(int k=1;k<labels.length;k++){
            String group=choices.get(k);
            labels[k]=group+"  ·  "+index.catalog.categories.get(group);
        }
        new PixelDialog(this).setTitle(tr("Категория","Category"))
                .setSingleChoiceItems(labels,choices.indexOf(category),
                    (dialog,position)->{
                        String selected=choices.get(position);
                        if(!category.equals(selected))performer="";
                        category=selected;
                        archiveFilter(true);dialog.dismiss();
                    }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }
    private void chooseArchiveArtist(){
        if(index==null)return;
        closeKeyboard();
        Catalog data=index.catalog;
        Map<String,Integer> artists=data.artists(category);
        Dialog dialog=new Dialog(this,android.R.style.Theme_Material_NoActionBar);
        details=dialog;
        LinearLayout panel=box(null,false);panel.setGravity(Gravity.TOP);panel.setBackground(new PixelSkin.Sky(density()));
        panel.setPadding(dp(12),dp(6),dp(12),0);panel.setFocusableInTouchMode(true);panel.requestFocus();
        LinearLayout bar=box(panel,true);
        iconButton(bar,tr("Назад","Back"),R.drawable.trainer_back,INK,dialog::dismiss);
        LinearLayout caption=box(bar,false);weight(caption);
        TextView title=heading(caption,tr("Исполнитель или игра","Artist or game"),19);truncate(title,1);
        title.setAutoSizeTextTypeUniformWithConfiguration(12,19,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        TextView context=text(caption,category.isEmpty()?allCategories():category,13,VIOLET,true);truncate(context,1);
        LinearLayout line=box(panel,true);line.setBackground(frame(PANEL,0xff65499d));top(line,6);
        EditText find=input(tr("Поиск по имени","Search by name"));
        find.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        find.setImeOptions(EditorInfo.IME_ACTION_SEARCH|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        leading(find,R.drawable.ic_search,MINT,17);line.addView(find);weight(find);
        Button clearName=iconButton(line,tr("Очистить поиск","Clear search"),R.drawable.ic_close,SUB,()->find.setText(""));
        show(clearName,false);
        int total=category.isEmpty()?index.songs.size():data.categories.get(category);
        String all=tr("Все исполнители и игры","All artists and games")+"  ·  "+total;
        Button everyone=action(panel,all,false,()->{performer="";archiveFilter(true);dialog.dismiss();});
        everyone.setTextColor(performer.isEmpty()?GOLD:MINT);top(everyone,6);
        TextView none=text(panel,tr("Совпадений нет","No matches"),15,SUB,false);top(none,10);show(none,false);
        ListView results=new ListView(this);results.setDivider(null);results.setDividerHeight(dp(3));
        results.setFastScrollEnabled(true);
        List<String> names=new ArrayList<>(artists.keySet());
        BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){return names.size();}
            public String getItem(int i){return names.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View old,ViewGroup parent){
                LinearLayout row;
                if(old instanceof LinearLayout)row=(LinearLayout)old;
                else{
                    row=box(null,true);row.setMinimumHeight(dp(48));row.setPadding(dp(12),dp(8),dp(12),dp(8));
                    TextView label=text(row,"",15,INK,true);weight(label);
                    text(row,"",13,VIOLET,true).setPadding(dp(10),0,0,0);
                }
                String name=getItem(i);boolean selected=performer.equals(name);
                row.setBackground(ripple(selected?0xff343458:PANEL,10));
                TextView label=(TextView)row.getChildAt(0);
                label.setText(name);label.setTextColor(selected?GOLD:INK);
                ((TextView)row.getChildAt(1)).setText(String.valueOf(artists.get(name)));
                row.setSelected(selected);
                return row;
            }
        };
        results.setAdapter(adapter);
        results.setOnItemClickListener((v,row,i,id)->{
            performer=names.get(i);archiveFilter(true);dialog.dismiss();
        });
        find.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int before,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int after){}
            @Override public void afterTextChanged(Editable value){
                String[] terms=MusicFolderIndex.normalize(value.toString()).split(" ");
                names.clear();
                for(String name:artists.keySet())if(data.nameMatches(name,terms))names.add(name);
                adapter.notifyDataSetChanged();results.setSelection(0);
                show(none,names.isEmpty());show(clearName,value.length()>0);
            }
        });
        find.setOnEditorActionListener((v,action,e)->{
            if(action!=EditorInfo.IME_ACTION_SEARCH)return false;
            if(names.size()==1){performer=names.get(0);archiveFilter(true);dialog.dismiss();}
            else{
                android.view.inputmethod.InputMethodManager keyboard=getSystemService(android.view.inputmethod.InputMethodManager.class);
                if(keyboard!=null)keyboard.hideSoftInputFromWindow(v.getWindowToken(),0);
                panel.requestFocus();
            }
            return true;
        });
        panel.addView(results,new LinearLayout.LayoutParams(-1,0,1));top(results,6);
        dialog.setContentView(panel);dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
        if(!performer.isEmpty())results.setSelection(Math.max(0,names.indexOf(performer)));
    }
    private void clearFilters(){
        if(index==null)return;
        closeKeyboard();category=performer="";
        if(query.length()!=0)query.setText("");else archiveFilter(true);
    }
    private void archiveFilter(boolean resetPosition){
        if(resetPosition){scroll=offset=0;anchor="";}
        String[] terms=MusicFolderIndex.normalize(query.getText().toString()).split(" ");
        visible.clear();
        for(Song song:index.songs)if(song.matches(terms,category,performer)){
            if(song.documentId.equals(anchor))scroll=visible.size();
            visible.add(song);
        }
        show(clear,query.length()>0);
        enable(reset,query.length()!=0 || !category.isEmpty() || !performer.isEmpty());
        enable(filter,!index.groups.isEmpty());
        filter.setText(category.isEmpty()?tr("Раздел","Category"):category);
        filter.setTextColor(category.isEmpty()?INK:GOLD);
        filter.setContentDescription(tr("Категория","Category")+" · "+filter.getText());
        boolean narrow=getResources().getConfiguration().screenWidthDp<380;
        String prompt=narrow?tr("Артист\nили игра","Artist\nor game"):tr("Артист / игра","Artist / game");
        byArtist.setText(performer.isEmpty()?prompt:performer);
        byArtist.setTextColor(performer.isEmpty()?INK:GOLD);
        byArtist.setContentDescription(tr("Исполнитель или игра","Artist or game")+" · "+byArtist.getText());
        String total=tr(" из "," of ");
        String count=visible.size()+total+index.songs.size();
        summary.setText(count);
        boolean noResults=visible.isEmpty();
        show(feedback,noResults);show(again,noResults);show(list,!noResults);
        if(noResults){
            feedback.setText(tr("Ничего не найдено. Попробуй другое имя или сбрось фильтры.",
                                "No matches. Try a different title or clear the filters."));
            again.setText(tr("Сбросить фильтры","Clear filters"));
        }
        rows.notifyDataSetChanged();
        if(!noResults)list.setSelectionFromTop(Math.min(scroll,visible.size()-1),offset);
    }
    private void rememberPosition(){
        if(index==null || list.getChildCount()==0)return;
        int first=list.getFirstVisiblePosition();
        if(first<0 || first>=visible.size())return;
        scroll=first;offset=list.getChildAt(0).getTop();anchor=visible.get(first).documentId;
    }
    @Override protected void onPause(){
        if(bundled && index!=null){
            rememberPosition();
            prefs.edit().putString("query",query.getText().toString()).putString("category",category)
                .putString("artist",performer)
                .putString("anchor",anchor).putInt("scroll",scroll).putInt("offset",offset).apply();
        }
        super.onPause();
    }
    @Override protected void onResume(){
        super.onResume();
        if(!bundled)return;
        openingSong=false;
        if(practice.getBoolean("english",false)!=english){recreate();return;}
        bookmark();
        // Rebind only the visible counters. Replacing the adapter here would
        // lose the precise pixel offset after finishing a phrase.
        for(int i=0;i<list.getChildCount();i++){
            View child=list.getChildAt(i);
            int pos=list.getFirstVisiblePosition()+i;
            if(child instanceof Line && pos>=0 && pos<visible.size())((Line)child).phrase(visible.get(pos));
        }
    }

    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        state.putString("category",category);state.putString("query",query.getText().toString());
        if(bundled){
            state.putString("artist",performer);
            rememberPosition();state.putString("anchor",anchor);
            state.putInt("scroll",scroll);state.putInt("offset",offset);
        }else state.putInt("scroll",list.getFirstVisiblePosition());
        if(tree!=null)state.putString("tree",tree.toString());
    }
    @Override protected void onDestroy(){if(details!=null)details.dismiss();io.shutdownNow();super.onDestroy();}
    private void refresh(){
        boolean loaded=index!=null && !index.songs.isEmpty();
        for(Button b:new Button[]{open,menu,select,importButton,filter})enable(b,!loading);
        show(empty,!loaded && !loading);show(tools,loaded);show(list,loaded);show(progress,loading);
        query.setEnabled(!loading);list.setEnabled(!loading);show(clear,query.length()>0);
        importButton.setText(history.contains("count")?R.string.music_folder_history:R.string.music_folder_import);
        stats.setText(history.contains("count")?historyLabel():
                "Уже занимался в Ableton? Перенеси свои результаты из smk_trainer_progress.json.");
        description.setText(R.string.music_folder_hint);
        if(loading)return;
        if(!loaded){
            library.progress(0,0);
            summary.setText(!lastError.isEmpty()?lastError:index==null?"Локальная библиотека":
                    index.unreadable||index.truncated?"Доступна только часть папки. Выбери подпапку с MIDI.":"В этой папке нет MIDI. Выбери другую.");
            return;
        }
        String[] terms=MusicFolderIndex.normalize(query.getText().toString()).split(" ");
        visible.clear();
        for(Song song:index.songs)if(song.matches(terms,category))visible.add(song);
        int attempted=0,completed=0;
        if(history.contains("count"))for(Song song:visible)if(!song.id.isEmpty()){
            attempted++;
            if(history.getInt("best/"+song.id,0)>0)completed++;
        }
        library.progress(completed,attempted);
        rows.notifyDataSetChanged();
        list.setSelection(Math.min(scroll,Math.max(0,visible.size()-1)));scroll=0;
        String count=visible.isEmpty()?getString(R.string.music_folder_no_matches):getString(R.string.music_folder_count,visible.size(),index.songs.size());
        String warning=index.truncated?" · Выбери папку поменьше":index.unreadable?
                " · Часть папок недоступна":index.skippedIndices>0?" · Без индекса SMK":"";
        summary.setText(getString(R.string.music_folder_summary,category.isEmpty()?"Все":category,count,warning));
        filter.setBackground(ripple(category.isEmpty()?PANEL:0xff184339,14));
        filter.setContentDescription(category.isEmpty()?"Выбрать категорию":"Категория "+category);
    }
    private void busy(String label){loading=true;summary.setText(label);refresh();}
    private void info(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
    private String historyLabel(){
        return getString(R.string.music_folder_total,history.getLong("points",0),history.getInt("count",0));
    }
    private void chooseCategory(){
        if(index.groups.isEmpty()){info("В этой папке нет категорий. Ищи по названию.");return;}
        List<String> names=new ArrayList<>(index.groups);
        names.add(0,"Все категории");
        new PixelDialog(this).setTitle("Категория")
                .setSingleChoiceItems(names.toArray(new String[0]),category.isEmpty()?0:names.indexOf(category),
                        (d,i)->{category=i==0?"":names.get(i);refresh();d.dismiss();}).show();
    }
    private void more(){
        String[] actions={"Выбрать папку MIDI","Обновить список","Импорт прогресса SMK","История SMK","Отключить папку"};
        new PixelDialog(this).setTitle("Каталог MIDI").setItems(actions,(d,i)->{
            if(i==0)pickTree();
            else if(i==1){if(tree==null)pickTree();else scan(tree,false);}
            else if(i==2)pickProgress();
            else if(i==3)showHistory();
            else forget();
        }).show();
    }
    private void showHistory(){
        if(!history.contains("count")){pickProgress();return;}
        busy("Собираю историю SMK…");
        io.execute(()->{
            MusicFolderRecords records=new MusicFolderRecords(history.getAll());
            for(String file:new String[]{"lessons.json","missions.json"}){
                try{records.readTitles(getAssets().open(file));}
                catch(IOException|JSONException|ClassCastException ignored){/* Optional local course. */}
            }
            records.finish(index);
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;
                loading=false;refresh();renderHistory(records);
            });
        });
    }
    private void renderHistory(MusicFolderRecords data){
        details=new Dialog(this,android.R.style.Theme_Material_NoActionBar);
        LinearLayout panel=box(null,false);panel.setGravity(Gravity.TOP);panel.setBackground(new PixelSkin.Sky(density()));
        panel.setPadding(dp(16),dp(8),dp(16),0);
        panel.setFocusableInTouchMode(true);panel.requestFocus();
        LinearLayout header=box(panel,true);
        iconButton(header,"Закрыть историю",R.drawable.ic_close,INK,details::dismiss);
        TextView title=heading(header,"История SMK",21);weight(title);truncate(title,1);
        iconButton(header,"Баллы, импорт и удаление",R.drawable.ic_info,MINT,this::historyOptions);
        PixelRelic.banner(this,panel,PixelRelic.VAULT,78);
        TextView total=text(panel,historyLabel(),15,GOLD,true);pixel(total);top(total,8);
        EditText find=input("Урок или композиция");
        find.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        find.setImeOptions(EditorInfo.IME_ACTION_SEARCH);find.setBackground(frame(PANEL,0xff65499d));leading(find,R.drawable.ic_search,MINT,18);
        panel.addView(find,-1,-2);top(find,12);
        TextView none=text(panel,"",14,SUB,false);top(none,14);show(none,data.rows.isEmpty());
        none.setText(R.string.music_folder_no_history);
        ListView results=new ListView(this);results.setDivider(null);results.setDividerHeight(dp(6));
        ArrayAdapter<MusicFolderRecords.Record> matches=new ArrayAdapter<MusicFolderRecords.Record>(
                this,android.R.layout.simple_list_item_2,new ArrayList<>(data.rows)){
            @Override public View getView(int i,View recycled,ViewGroup parent){
                Line row=recycled instanceof Line?(Line)recycled:new Line();
                MusicFolderRecords.Record item=getItem(i);
                row.title.setText(item.title);
                row.meta.setText(item.title.equals(item.id)?item.section:getString(R.string.music_folder_item,item.section,item.id));
                show(row.score,true);
                row.score.setText(getString(R.string.music_folder_score,item.best,item.repeats));
                row.cover.bind(PixelRelic.CHEST,item.id,item.best>0);
                return row;
            }
        };
        results.setAdapter(matches);panel.addView(results,new LinearLayout.LayoutParams(-1,0,1));
        find.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int before,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int after){}
            @Override public void afterTextChanged(Editable e){
                String[] terms=MusicFolderIndex.normalize(e.toString()).split(" ");
                matches.setNotifyOnChange(false);matches.clear();
                for(MusicFolderRecords.Record row:data.rows)if(row.matches(terms))matches.add(row);
                matches.notifyDataSetChanged();results.setSelection(0);
                show(none,matches.isEmpty());
                none.setText(data.rows.isEmpty()?R.string.music_folder_no_history:R.string.music_folder_no_matches);
            }
        });
        details.setContentView(panel);
        details.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        details.show();
    }
    private void historyOptions(){
        StringBuilder lines=new StringBuilder(historyLabel());
        lines.append("\n\nИмпровизация  +").append(history.getLong("jam",0))
             .append("\nШтрафы  −").append(history.getLong("fines",0))
             .append("\n\nЭти результаты хранятся отдельно от оценок на телефоне.");
        if(history.getBoolean("mismatch",false))lines.append("\nСумма в файле отличается от пересчёта SMK.");
        new PixelDialog(this).setTitle("История SMK").setMessage(lines)
                .setNeutralButton("Закрыть",null).setPositiveButton("Импорт",(d,i)->{details.dismiss();pickProgress();})
                .setNegativeButton("Удалить",(d,i)->new PixelDialog(this)
                        .setTitle("Удалить копию истории SMK с телефона?")
                        .setMessage("Исходный файл и оценки мобильных уроков сохранятся.")
                        .setNegativeButton("Назад",null).setPositiveButton("Удалить",(a,b)->{details.dismiss();history.edit().clear().apply();refresh();}).show()).show();
    }
    private void pickTree(){
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                .putExtra(Intent.EXTRA_LOCAL_ONLY,true);
        try{startActivityForResult(pick,TREE);}catch(ActivityNotFoundException e){info("Файловый менеджер не поддерживает выбор папки.");}
    }
    private void pickProgress(){
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_LOCAL_ONLY,true)
                .addFlags(FLAG_GRANT_READ_URI_PERMISSION);
        try{startActivityForResult(pick,PROGRESS);}catch(ActivityNotFoundException e){info("Файловый менеджер недоступен.");}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        if(!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())){info("Выбери документ в системном меню.");return;}
        if(code==TREE && DocumentsContract.isTreeUri(uri))scan(uri,true);
        if(code==PROGRESS)readHistory(uri);
    }
    private void choose(Song song){
        if(bundled){
            if(openingSong || loading)return;
            openingSong=true;closeKeyboard();
            prefs.edit().putString("lastSong",song.documentId).apply();
            startActivity(withSlot(new Intent(this,TrainerActivity.class)
                    .putExtra("bundledSong",song.documentId).putExtra("name",song.displayName())
                    .putExtra("study",song.study).putExtra("studyEn",song.studyEn).putExtra("smkId",song.id)
                    .putExtra("bpm",song.bpm).putExtra("notes",song.notes)));
            return;
        }
        if(tree==null||loading)return;
        Uri file=DocumentsContract.buildDocumentUriUsingTree(tree,song.documentId);
        setResult(RESULT_OK,new Intent().setData(file).addFlags(FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra("name",song.displayName()));finish();
    }
    private void scan(Uri uri,boolean replacement){
        busy("Ищу композиции…");
        io.execute(()->{
            try{
                MusicFolderIndex data=MusicFolderIndex.scan(new TreeSource(getContentResolver(),uri),
                        DocumentsContract.getTreeDocumentId(uri));
                runOnUiThread(()->{
                    if(isDestroyed()||isFinishing())return;
                    if(replacement){remember(uri);category="";query.setText("");}
                    if(!data.groups.contains(category))category="";
                    tree=uri;index=data;lastError="";loading=false;refresh();
                });
            }catch(IOException|RuntimeException e){
                runOnUiThread(()->{
                    if(isDestroyed()||isFinishing())return;
                    lastError="Не удалось прочитать папку. Выбери её заново.";
                    if(!replacement){tree=null;index=null;}
                    loading=false;refresh();if(index!=null)info(lastError);
                });
            }
        });
    }
    private void release(String old){
        if(old==null)return;
        try{getContentResolver().releasePersistableUriPermission(Uri.parse(old),FLAG_GRANT_READ_URI_PERMISSION);}
        catch(SecurityException|IllegalArgumentException ignored){}
    }
    private void remember(Uri uri){
        String previous=prefs.getString("tree",null);
        try{
            getContentResolver().takePersistableUriPermission(uri,FLAG_GRANT_READ_URI_PERMISSION);
            prefs.edit().putString("tree",uri.toString()).apply();
        }catch(SecurityException|IllegalArgumentException e){
            info("Доступ к папке действует только в текущем сеансе.");
            prefs.edit().remove("tree").apply();
        }
        if(!uri.toString().equals(previous))release(previous);
    }
    private void forget(){
        release(prefs.getString("tree",null));prefs.edit().remove("tree").apply();
        index=null;tree=null;category="";lastError="";visible.clear();query.setText("");refresh();
    }
    private void readHistory(Uri uri){
        busy("Проверяю историю SMK…");
        io.execute(()->{
            try{
                History data=new History(getContentResolver().openInputStream(uri));
                runOnUiThread(()->{
                    if(isDestroyed()||isFinishing())return;
                    loading=false;refresh();confirmHistory(data);
                });
            }catch(IOException|JSONException|RuntimeException e){
                runOnUiThread(()->{
                    if(isDestroyed()||isFinishing())return;
                    loading=false;refresh();info("Выбери файл smk_trainer_progress.json с результатами SMK.");
                });
            }
        });
    }
    private void confirmHistory(History data){
        String message="Пройдено "+data.completed+"   ·   "+data.points+" очк.\n\n"+
                (data.points==data.calculated?"":"По записям получается "+data.calculated+" очк. Сохраним сумму из файла.\n\n")+
                (history.contains("count")?"Предыдущая копия истории SMK на телефоне заменится. ":"")+
                "Оценки мобильных уроков останутся прежними.";
        new PixelDialog(this).setTitle("Перенести результаты SMK?").setMessage(message)
                .setNegativeButton("Отмена",null).setPositiveButton("Импорт",(d,i)->{
                    SharedPreferences.Editor copy=history.edit().clear().putLong("points",data.points)
                            .putLong("jam",data.jam).putLong("fines",data.fines).putInt("count",data.completed)
                            .putBoolean("mismatch",data.points!=data.calculated);
                    for(Map.Entry<String,Integer> e:data.done.entrySet())copy.putInt("best/"+e.getKey(),e.getValue());
                    for(Map.Entry<String,Integer> e:data.reps.entrySet())copy.putInt("reps/"+e.getKey(),e.getValue());
                    copy.apply();refresh();showHistory();
                }).show();
    }
    private final class Rows extends BaseAdapter {
        public int getCount(){return visible.size();}
        public Song getItem(int i){return visible.get(i);}
        public long getItemId(int i){return i;}
        public View getView(int i,View reusable,ViewGroup parent){
            Line line=reusable instanceof Line?(Line)reusable:new Line();
            line.bind(getItem(i));return line;
        }
    }
    private final class Line extends LinearLayout {
        final TextView title,meta,score,phrases,metrics,study;
        final PixelRelic cover;
        Line(){
            super(MusicFolderActivity.this);setGravity(Gravity.CENTER_VERTICAL);setPadding(dp(10),dp(10),dp(10),dp(10));
            setBackground(ripple(PANEL,12));
            cover=new PixelRelic(getContext(),0);addView(cover,dp(44),dp(44));gap(this,12);
            LinearLayout words=box(this,false);weight(words);
            if(bundled){
                LinearLayout caption=box(words,true);
                title=text(caption,"",16,INK,true);weight(title);
                phrases=text(caption,"",12,MINT,true);
                phrases.setPadding(dp(7),dp(2),dp(5),dp(2));
                phrases.setBackground(frame(0xff17363f,0xff27615e));
            }else{
                title=text(words,"",16,INK,true);phrases=null;
            }
            truncate(title,2);
            meta=text(words,"",13,SUB,false);truncate(meta,bundled?2:1);top(meta,4);
            if(bundled){
                metrics=text(words,"",12,VIOLET,true);top(metrics,3);
                study=text(words,"",13,GOLD,false);top(study,5);
            }else{metrics=null;study=null;}
            score=text(words,"",12,VIOLET,true);top(score,3);
        }
        void phrase(Song song){
            if(phrases==null)return;
            String value=practice.getString("song/"+song.documentId,"");
            String hint=value.isEmpty()?"":tr("Пройдено фраз","Completed phrases")+" · "+value;
            int full=practice.getInt("melody/"+song.documentId,-1);
            if(full>=0){
                value=full+"%"+(value.isEmpty()?"":"\n"+value);
                hint=tr("Вся мелодия","Full melody")+" · "+full+"%  "+hint;
            }
            show(phrases,!value.isEmpty());phrases.setText(value);
            phrases.setContentDescription(hint);
        }
        void bind(Song song){
            title.setText(song.title);phrase(song);
            boolean alternate=song.alternate(category,performer);
            String artist=alternate&&!song.altArtist.isEmpty()?song.altArtist:song.artist;
            String group=alternate?song.altCategory:song.category;
            String by=artist+(artist.isEmpty()||group.isEmpty()?"":"   ·   ")+group;
            meta.setText(by.isEmpty()?"MIDI":by);
            if(bundled){
                String detail=tr(song.study,song.studyEn);
                study.setText(detail);show(study,!detail.isEmpty());
                String stats=song.bpm+tr(" BPM    ·    Нот  "," BPM    ·    Notes  ")+song.notes;
                metrics.setText(stats);show(metrics,song.bpm>0 && song.notes>0);
            }
            int best=history.getInt("best/"+song.id,0);
            show(score,best>0);
            if(best>0){
                int repeats=history.getInt("reps/"+song.id,0);
                String result=english?String.format(Locale.US,"SMK · %d pts · Repeats %d",best,repeats)
                        :getString(R.string.music_folder_best,best,repeats);
                score.setText(result);
            }
            cover.bind(Math.floorMod(song.displayName().hashCode()>>>8,8),song.displayName(),best>0);
        }
    }
    private static final class TreeSource implements Source {
        private final ContentResolver resolver;
        private final Uri tree;
        TreeSource(ContentResolver resolver,Uri tree){this.resolver=resolver;this.tree=tree;}
        @Override public List<Node> list(String directory,int limit) throws IOException {
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,directory);
            List<Node> nodes=new ArrayList<>();
            String[] columns={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE};
            try(Cursor c=resolver.query(children,columns,null,null,null)){
                if(c==null)throw new IOException("Папка недоступна.");
                while(nodes.size()<limit && c.moveToNext()){
                    String id=c.getString(0),name=c.getString(1);
                    if(id!=null && name!=null && !name.isEmpty())
                        nodes.add(new Node(id,name,Document.MIME_TYPE_DIR.equals(c.getString(2))));
                }
            }
            return nodes;
        }
        @Override public InputStream open(String documentId) throws IOException {
            return resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree,documentId));
        }
    }
}
