// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.Manifest;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.provider.OpenableColumns;
import java.util.List;
import java.util.ArrayList;
import java.util.TreeSet;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.animation.ValueAnimator;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;

public final class MainActivity extends Studio {
    private LiveService service;
    private boolean bound,busy,ready,connected,sessionOpen,live,transferring,cancelling,cancelAllowed;
    private String currentProject="",nextProject="",currentCode="",nextCode="",liveStage="";
    private File dir,exporting;
    private LinearLayout list;
    private TextView status,tag;
    private EditText pin;
    private ProgressBar progress;
    private Button connect,backup,add,disconnect,browse,sort;
    private final Button[] tabs=new Button[4];
    private TextView summary;
    private EditText search;
    private ScrollView scroll;
    private SharedPreferences prefs;
    private List<Library.Item> items=new ArrayList<>(),visible=new ArrayList<>();
    private boolean alphabetical,browsing;
    private int mode,limit=Library.PAGE;
    private String folder="";
    private LinearLayout desk, page, catalog, liveDeck, meter, card, controls, tools, filters;
    private ProjectLine current, upcoming;
    private boolean shortSky,tall;
    private Drawable cassette;
    private TextView tapeLabel;
    private TextView stage, percent, libraryTitle, model;
    private Button cancel, clear;
    private ScrollView side;
    private boolean split,compact;
    private int firstRow;
    private int completed;
    private final ExecutorService headers=Executors.newSingleThreadExecutor();
    private final List<TextView> markers=new ArrayList<>();
    private final android.util.LruCache<String,Integer> tempos=new android.util.LruCache<>(256);

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        dir=new File(getFilesDir(),"projects");
        prefs=getSharedPreferences("library",MODE_PRIVATE);
        alphabetical=prefs.getBoolean("sort",false);
        desk=box(null,true);
        scroll=column(1f);side=column(1.12f);side.setVisibility(View.GONE);
        page=box(null,false);page.setGravity(Gravity.TOP);scroll.addView(page);
        page.setFocusableInTouchMode(true);page.requestFocus();
        instrument();
        catalog=box(page,false);libraryControls();
        if(state!=null){
            mode=state.getInt("mode",Library.PROJECTS);
            folder=state.getString("folder","");
            search.setText(state.getString("query",""));
            limit=state.getInt("limit",Library.PAGE);
            String file=state.getString("export");
            if(file!=null && file.equals(new File(file).getName()))exporting=new File(dir,file);
        }
        setContentView(desk);layoutDesk();update();
        if(state!=null)desk.post(()->{
            scroll.scrollTo(0,state.getInt("scroll"));side.scrollTo(0,state.getInt("side"));
        });
    }

    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);
        out.putInt("mode",mode);out.putInt("limit",limit);
        out.putString("folder",folder);out.putString("query",search.getText().toString());
        out.putInt("scroll",scroll.getScrollY());out.putInt("side",side.getScrollY());
        if(exporting!=null)out.putString("export",exporting.getName());
    }

    @Override protected void onDestroy(){
        headers.shutdownNow();
        super.onDestroy();
    }

    private ScrollView column(float proportion){
        ScrollView pane=new ScrollView(this);
        pane.setVerticalScrollBarEnabled(false);
        desk.addView(pane,new LinearLayout.LayoutParams(0,-1,proportion));return pane;
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration config){
        super.onConfigurationChanged(config);layoutDesk();
    }
    private void layoutDesk(){
        int width=getResources().getConfiguration().screenWidthDp;
        boolean wide=width>=620;
        int inset=dp(wide && width<740?12:width<370?14:20);
        compact=wide && getResources().getConfiguration().screenHeightDp<480;
        tall=getResources().getConfiguration().screenHeightDp>=780;
        if(tapeLabel!=null)sizeTape();
        if(split!=wide){
            ((android.view.ViewGroup)catalog.getParent()).removeView(catalog);
            if(wide)side.addView(catalog);else page.addView(catalog);
            split=wide;
        }
        show(side,wide);
        int edge=Math.max(0,(width-1120)/2);
        desk.setPadding(dp(edge),0,dp(edge),0);
        page.setPadding(inset,dp(compact?0:6),wide?dp(8):inset,dp(compact?4:22));
        int x=dp(compact?13:17),y=dp(compact?8:16);
        card.setPadding(x,y,x,y);top(card,compact?0:8);
        landscape(compact || (ready && live && (setOn() || inRam())));
        model.setMinimumHeight(dp(compact?27:tall?47:34));
        top(liveDeck,compact?0:8);top(status,compact?5:9);
        top(controls,compact?6:13);top(meter,compact?3:10);
        current.spacing();upcoming.spacing();
        status.setLineSpacing(dp(compact?1:3),1);
        status.setTextSize(compact?13:14);
        model.setTextSize(compact?24:tall?33:29);
        // Keep both studio actions on one line in a narrow split pane, using
        // their internal whitespace before reducing any type or hit areas.
        boolean tight=wide && width<740 && getResources().getConfiguration().fontScale>1.1f;
        int pad=dp(tight?5:10);
        for(Button shortcut:new Button[]{school,record}){
            shortcut.setPadding(pad,dp(7),pad,dp(7));
            shortcut.setCompoundDrawablePadding(dp(tight?4:8));
        }
        catalog.setPadding(wide?dp(8):0,dp(wide?6:14),wide?inset:0,wide?dp(18):0);
        updateLive();
    }

    // The sky occupies the right of the FM-1 header. Collapse it with the
    // model name in Set mode, leaving the project and status text clear.
    private void landscape(boolean small){
        shortSky=small;
        card.setBackground(SignalArt.panel(density(),small,small?36:tall?70:56));
    }

    private Button school,quick,record,set;
    private LinearLayout modes;
    private TextView setHint;
    private MascotStage band;
    private final java.util.function.Consumer<byte[]> mixListener=bytes->{
        if(bytes==null)band.clear();else band.accept(bytes);
    };
    private boolean quickOn(){return service!=null && live && service.quickSupported && service.quickEnabled;}
    private boolean setAvailable(){return ready && live && service!=null && service.setLimit>0;}
    private boolean setOn(){return setAvailable() && service.setEnabled;}
    private boolean inRam(){return setAvailable() && service.setActive;}
    private boolean sameSession(long session){
        return service!=null && ready && !busy && service.sessionId()==session;
    }
    private void setToggle(){
        if(!setAvailable() || busy)return;
        boolean wasSet=setOn();
        long session=service.sessionId();
        String title=wasSet?"Выйти из Сета?":"Включить Сет на этот сеанс?";
        String message=wasSet?
                "Следующая загрузка заменит сохранённый проект FM-1."+
                        (inRam()?" Текущий проект останется в RAM до сохранения или смены.":"")+
                        (quickOn()?" Кнопка ▶ по-прежнему работает без SAVE.":""):
                "Меняй проекты до "+service.setLimit+" Б на границе такта без остановки музыки. "+
                "В списке FM-1 останутся только подходящие файлы.\n\n"+
                "Проект звучит временно в RAM. После выключения питания вернётся последний сохранённый проект. "+
                "Чтобы оставить новый проект, вернись к музыке кнопкой HOME. Затем удерживай HOME и нажми белую 5 (SAVE). Правки по-прежнему сохраняются автоматически.\n\n"+
                "Для запуска кнопкой ▶ без подтверждения на FM-1 есть отдельный режим «В одно касание».";
        new PixelDialog(this).setTitle(title).setMessage(message)
                .setNegativeButton("Отмена",null).setPositiveButton(wasSet?"Выключить":"Включить",(d,w)->{
                    if(sameSession(session) && setAvailable() && wasSet==setOn())service.setMode(!wasSet);
                }).show();
    }
    private void quickToggle(){
        if(service==null || !service.quickSupported || busy)return;
        if(service.quickEnabled){service.quickEnabled=false;update();return;}
        long session=service.sessionId();
        new PixelDialog(this).setTitle("Включить смену одним касанием?")
            .setMessage("В этом сеансе кнопка ▶ в списке сразу запустит автокопию и передачу. На ближайшем такте после проверки проект сменится без SAVE. Если музыка остановлена, он откроется сразу. До фиксации можно отменить смену. При отключении режим выключится."+
                    (setAvailable()?"\n\nВ Сете проект запустится временно в RAM. Вне Сета кнопка ▶ заменит сохранённый проект.":""))
            .setNegativeButton("Отмена",null).setPositiveButton("Включить",(d,w)->{
                if(sameSession(session) && service.quickSupported){service.quickEnabled=true;update();}
            }).show();
    }
    private void instrument(){
        LinearLayout header=box(page,true);
        TextView logo=heading(header,"SLOOP",21);logo.setLetterSpacing(.035f);
        logo.setTextColor(MINT);
        Drawable emblem=getDrawable(R.drawable.emblem).mutate();
        emblem.setBounds(0,0,dp(36),dp(36));
        logo.setCompoundDrawablePadding(dp(8));
        logo.setCompoundDrawablesRelative(emblem,null,null,null);
        logo.setMaxLines(1);
        logo.setAutoSizeTextTypeUniformWithConfiguration(10,21,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        logo.setGravity(Gravity.CENTER_VERTICAL);weight(logo);
        tag=text(header,"",13,SUB,true);tag.setGravity(Gravity.CENTER_VERTICAL);
        tag.setPadding(dp(7),dp(4),dp(7),dp(4));
        iconButton(header,"Помощь",R.drawable.ic_info,VIOLET,this::help);

        card=box(page,false);card.setClipToOutline(true);
        model=heading(card,"FM-1",29);model.setGravity(Gravity.CENTER_VERTICAL);
        stage=text(card,"",13,MINT,true);pixel(stage);
        stage.setGravity(Gravity.CENTER_VERTICAL);top(stage,2);
        liveDeck=box(card,false);
        current=new ProjectLine("На FM-1",MINT);
        upcoming=new ProjectLine("Следующий",VIOLET);
        status=text(card,"BT Core · Включи FM-1 с OCT+ и SAVE.\nОтпусти при RELEASE OCT+ SAVE.",14,INK,false);
        status.setText(instructions(status.getText().toString()));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        meter=box(card,true);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        meter.addView(progress,new LinearLayout.LayoutParams(0,dp(14),1));
        percent=text(meter,"",13,MINT,true);pixel(percent);percent.setPadding(dp(9),0,0,0);
        pin=input("Код из 6 цифр");pin.setBackground(frame(BG,VIOLET));pin.setSaveEnabled(false);
        pin.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setGravity(Gravity.CENTER);pin.setLetterSpacing(.1f);
        pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        pin.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        pin.setOnEditorActionListener((v,id,e)->{
            if(id!=android.view.inputmethod.EditorInfo.IME_ACTION_DONE || busy)return false;
            connect();return true;
        });
        card.addView(pin,new LinearLayout.LayoutParams(-1,-2));top(pin,12);
        controls=box(card,true);
        connect=action(controls,"Подключить FM-1",true,this::connect);weight(connect);
        browse=action(controls,"Листать на FM-1",true,this::browse);weight(browse);
        cancel=action(controls,"Отменить передачу",false,this::cancelTransfer);weight(cancel);
        cancel.setBackground(ripple(0xff45213d,12));cancel.setTextColor(PINK);
        disconnect=iconButton(controls,"Отключить FM-1",R.drawable.ic_power,PINK,this::endSession);
        backup=action(card,"Сохранить на телефон",false,this::backup);
        backup.setBackground(ripple(0xff28224a,12));backup.setTextColor(VIOLET);top(backup,8);
        band=new MascotStage(this);
        page.addView(band,new LinearLayout.LayoutParams(-1,dp(105)));top(band,8);
        LinearLayout studio=box(page,true);top(studio,10);
        school=action(studio,"Тренажёр",false,()->startActivity(new Intent(this,SloopCourseActivity.class)));
        school.setBackground(ripple(0xff322557,12));school.setTextColor(VIOLET);weight(school);
        leading(school,R.drawable.trainer_keys,VIOLET,18);
        gap(studio,8);
        record=action(studio,"Запись",false,()->startActivity(new Intent(this,RecordActivity.class)));
        record.setBackground(ripple(0xff402039,12));record.setTextColor(PINK);weight(record);
        leading(record,R.drawable.ic_record_take,PINK,18);
        modes=box(page,true);top(modes,8);
        quick=action(modes,"",false,this::quickToggle);weight(quick);
        set=action(modes,"",false,this::setToggle);
        LinearLayout.LayoutParams width=new LinearLayout.LayoutParams(0,-2,.72f);
        width.setMarginStart(dp(8));set.setLayoutParams(width);
        setHint=text(page,"",13,SUB,false);top(setHint,6);
    }

    private final class ProjectLine {
        final LinearLayout row;
        final TextView title, id, caption;
        final View art;
        ProjectLine(String label,int accent){
            row=box(liveDeck,true);
            row.setBackground(frame(0xe90f0e24,accent==MINT?0xff265059:0xff4a376e));
            art=new View(MainActivity.this);
            art.setClipToOutline(true);
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(40),dp(40));
            p.setMarginEnd(dp(10));row.addView(art,p);
            LinearLayout details=box(row,false);weight(details);
            LinearLayout strip=box(details,true);
            caption=text(strip,label,12,accent,true);pixel(caption);weight(caption);
            id=text(strip,"",12,SUB,false);id.setTypeface(Typeface.MONOSPACE);
            title=text(details,"",17,INK,true);title.setTypeface(Typeface.DEFAULT_BOLD);
            truncate(title,2);top(title,3);
        }
        void spacing(){
            int pad=dp(compact?4:9);
            row.setPadding(dp(10),pad,dp(10),pad);top(row,compact?4:5);
            title.setTextSize(compact?15:17);
        }
        void bind(String name,String code){
            if(!name.contentEquals(title.getText()))title.setText(name);
            if(!code.contentEquals(id.getText())){
                id.setText(code);
                art.setBackground(code.isEmpty()?null:SignalArt.cover(density(),code));
            }
            show(art,!code.isEmpty() && getResources().getConfiguration().fontScale<=1.15f);
        }
    }
    private void endSession(){
        if(!busy || !ready){close("Связь закрыта. Проверь экран FM-1 перед выключением.");return;}
        new PixelDialog(this).setTitle("Отключить FM-1?")
                .setMessage("Соединение прервётся. Если на экране SAVING, дождись конца записи и оставь питание включённым.")
                .setNegativeButton("Назад",null)
                .setPositiveButton("Отключить",(d,w)->close("Соединение закрыто. Проверь экран FM-1.")).show();
    }
    private void help(){
        new PixelDialog(this).setTitle("Подключение FM-1")
            .setMessage("BT Core · Убавь MASTER до нуля, отключи наушники и колонки. Включи FM-1 с OCT+ и SAVE. Отпусти обе кнопки при RELEASE OCT+ SAVE. Дождись CONNECT PHONE.\n\n"+
                "Включи Bluetooth, нажми «Подключить FM-1» и введи код с экрана. При OK / HOLD HOME зажми HOME и отпусти при RELEASE FOR AUDIO. Дождись READY / CONNECTED 1C. При шуме или сбросе выключи FM-1.\n\n"+
                "На странице LIVE кнопка GLO управляет воспроизведением. HOME возвращает к музыке и подсветке тренажёра. Вернуться в LIVE можно через HOME и 7-ю белую клавишу. Для временной загрузки включи «Сет». Вне Сета загрузка заменяет сохранённый проект.\n\n"+
                "На старой BLE test.2 доступен только обмен проектами. Открой HOME, дважды SAVE, на странице PROJECT 3/3 дважды поверни ручку 4 для PHONE.\n\n"+
                "Код действует один сеанс. BLE без шифрования, работай в доверенном месте.\n\n"+
                "Библиотека хранится на телефоне. Экспортируй важные проекты через меню перед удалением приложения.")
            .setPositiveButton("Понятно",null)
            .setNeutralButton("О шрифте",(d,w)->PixelDialog.license(this)).show();
    }
    private void libraryControls(){
        LinearLayout title=box(catalog,true);title.setMinimumHeight(dp(48));
        libraryTitle=heading(title,"Библиотека",23);weight(libraryTitle);
        add=action(title,"Импорт",false,()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),8));
        add.setBackground(ripple(0xff143044,12));
        add.setTextColor(MINT);leading(add,R.drawable.ic_add,MINT,20);
        tools=box(catalog,true);top(tools,7);
        LinearLayout field=box(tools,true);weight(field);field.setBackground(frame(PANEL,LINE));
        search=input("Найти проект");leading(search,R.drawable.ic_search,VIOLET,20);
        field.addView(search,new LinearLayout.LayoutParams(0,-2,1));
        clear=iconButton(field,"Очистить поиск",R.drawable.ic_close,SUB,()->search.setText(""));
        gap(tools,8);
        sort=action(tools,"Новые",false,()->{
            alphabetical=!alphabetical;prefs.edit().putBoolean("sort",alphabetical).apply();limit=Library.PAGE;render();
        });
        sort.setBackground(ripple(PANEL,13));leading(sort,R.drawable.ic_sort,CYAN,19);sort.setTextSize(14);
        filters=box(catalog,true);top(filters,6);filters.setBackground(shape(0xb4111027,9));
        String[] names={"Все","Избранное","Папки","Копии"};
        for(int i=0;i<tabs.length;i++){
            int index=i;
            tabs[i]=action(filters,names[i],false,()->{
                if(index==Library.FOLDER){chooseFolder(null);return;}
                mode=index;limit=Library.PAGE;render();
            });
            tabs[i].setTextSize(14);tabs[i].setPadding(0,0,0,0);
            tabs[i].setLayoutParams(new LinearLayout.LayoutParams(0,-2,new float[]{.75f,1.47f,1f,1f}[i]));
        }
        summary=text(catalog,"",13,VIOLET,true);top(summary,12);
        list=box(catalog,false);
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable e){limit=Library.PAGE;render();}
        });
    }
    private void update(){
        boolean login=connected && !ready;
        tag.setText(ready?"Подключён":login?"Вход":busy?"Поиск…":"Нет связи");
        int tone=ready?MINT:login || busy?GOLD:SUB;
        tag.setBackground(shape(ready?0xff12343c:login || busy?0xff392836:PANEL,7));
        tag.setTextColor(tone);leading(tag,R.drawable.ic_bluetooth,tone,18);
        show(pin,login);pin.setEnabled(!busy);
        show(connect,!ready);connect.setText(login?"Подтвердить код":busy?"Ищу FM-1…":"Подключить FM-1");
        enable(connect,!busy);
        show(backup,ready && !busy);enable(backup,!busy);
        boolean advanced=service!=null && service.quickSupported && live && ready;
        show(band,advanced);
        if(!advanced)band.clear();
        show(modes,advanced);enable(quick,!busy);enable(school,!busy);enable(record,!busy);
        show(set,setAvailable());enable(set,!busy);
        set.setText(setOn()?"✓ Сет":"Сет");set.setTextSize(14);
        set.setTextColor(setOn()?DARK:INK);
        set.setBackground(ripple(setOn()?VIOLET:PANEL,12));
        show(setHint,setOn() || inRam());
        if(setOn() || inRam()){
            String tip=setOn()?"До "+service.setLimit+" Б · Сохранить в TRACKS — HOME + белая 5.":
                    "Сейчас проект в RAM. Следующая загрузка заменит сохранённый проект.";
            setHint.setText(tip);setHint.setTextColor(setOn()?SUB:GOLD);
        }
        quick.setText(quickOn()?"✓ В одно касание":"В одно касание");
        quick.setTextSize(13);quick.setTextColor(quickOn()?DARK:INK);
        quick.setBackground(ripple(quickOn()?MINT:PANEL,12));
        boolean mirror=ready && busy;
        show(tools,!mirror);show(filters,!mirror);show(add,!mirror);
        libraryTitle.setText(mirror && browsing?"Список FM-1":"Библиотека");
        search.setEnabled(!busy);enable(clear,!busy);
        for(Button t:tabs)t.setEnabled(!busy);
        enable(sort,!busy);enable(add,!busy);
        if(busy || live)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateLive();library();
    }
    private void updateLive(){
        boolean active=ready && live;
        boolean concise=compact || setOn() || inRam();
        show(model,!active || !concise);show(liveDeck,active);show(stage,active);
        boolean smallSky=compact || (active && concise);
        if(shortSky!=smallSky)landscape(smallSky);
        if(active){
            String label=(concise?"FM-1   ·   LIVE":"LIVE")+(setOn()?"  ·  Сет":"")+
                    (liveStage.isEmpty()?"":"  ·  "+liveStage);
            if(!label.contentEquals(stage.getText())){
                stage.setMinimumHeight(dp(concise?26:0));
                stage.setTextColor(setOn()?VIOLET:MINT);
                stage.setText(label);
            }
            String kind=inRam()?"Временно · RAM":"На FM-1";
            if(!kind.contentEquals(current.caption.getText())){
                current.caption.setText(kind);
                current.caption.setTextColor(inRam()?GOLD:MINT);
                current.row.setBackground(frame(0xe90f0e24,inRam()?0xff805033:0xff265059));
                current.id.setTooltipText(inRam()?"Код файла в библиотеке. После сохранения он может измениться.":null);
            }
            current.bind(currentProject.isEmpty()?"Нет данных":currentProject,currentCode);
            upcoming.bind(nextProject,nextCode);
            show(upcoming.row,!nextProject.isEmpty());
        }
        if(ready && busy){
            if(Library.pageStart(cursor())!=firstRow)render();
            else indicate();
        }
        boolean cancelVisible=cancelAllowed || cancelling;
        show(cancel,cancelVisible);
        if(cancelling!=cancel.isSelected()){
            cancel.setSelected(cancelling);
            cancel.setText(cancelling?"Отмена…":"Отменить передачу");
        }
        enable(cancel,cancelAllowed && !cancelling);
        boolean browsingAvailable=ready && !transferring && (!busy || browsing);
        show(browse,browsingAvailable);
        show(backup,ready && !busy);
        show(disconnect,sessionOpen);
        boolean soleAction=ready && !browsingAvailable && !cancelVisible;
        if(soleAction!=disconnect.isSelected()){
            disconnect.setSelected(soleAction);
            disconnect.setText(soleAction?"Отключить FM-1":"");
            disconnect.setPadding(dp(soleAction?10:13),0,0,0);
            disconnect.setCompoundDrawablePadding(soleAction?dp(6):0);
            disconnect.setLayoutParams(new LinearLayout.LayoutParams(soleAction?-1:dp(48),dp(48)));
        }
        show(meter,busy && (transferring?completed>0:!browsing));
        updateProgress(completed);
    }
    private void updateProgress(int value){
        completed=value;
        progress.setIndeterminate(value<=0);
        if(value>0)progress.setProgress(value);
        percent.setText(value>0?value+"%":"");
    }
    // Highlight the literal legends on the instrument without changing the
    // instruction, its wrapping or the text announced by accessibility.
    private CharSequence instructions(String line){
        SpannableString text=new SpannableString(line);
        for(String legend:new String[]{"OCT+","PROJECT 3/3","LIVE","PHONE","HOME","SAVE","REC","PLAY"}){
            int from=line.indexOf(legend);
            if(from<0)continue;
            int tone=legend.equals("SAVE")?GOLD:legend.equals("REC")?PINK:legend.equals("LIVE")?MINT:CYAN;
            text.setSpan(new ForegroundColorSpan(tone),from,from+legend.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }
    private void message(String s){status.setText(s);status.setTextColor(INK);}
    private final LiveService.Listener changes=this::sync;
    private final ServiceConnection binding=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            service=((LiveService.Local)binder).service();
            service.listen(changes);service.mixListen(mixListener);sync(true);
        }
        @Override public void onServiceDisconnected(ComponentName name){
            service=null;sync(true);
        }
    };
    @Override protected void onStart(){
        super.onStart();
        // A bound idle service owns no BLE client. Scanning requires a tap.
        bound=bindService(new Intent(this,LiveService.class),binding,BIND_AUTO_CREATE);
    }
    @Override protected void onStop(){
        if(service!=null){service.unlisten(changes);service.mixUnlisten(mixListener);}
        band.clear();
        if(bound)unbindService(binding);
        bound=false;service=null;
        super.onStop();
    }
    private void sync(boolean refresh){
        LiveService s=service;
        boolean wasOpen=sessionOpen,wasBusy=busy;
        sessionOpen=s!=null && s.opened();
        ready=sessionOpen && s.ready;connected=sessionOpen && s.connected();
        live=ready && s.live;busy=sessionOpen && s.busy;browsing=busy && s.browsing;
        transferring=busy && s.transferring;
        cancelAllowed=transferring && s.cancelAllowed;cancelling=transferring && s.cancelling;
        currentProject=live?s.currentProject:"";currentCode=live?s.currentCode:"";
        nextProject=live?s.nextProject:"";nextCode=live?s.nextCode:"";
        liveStage=live?s.liveStage:"";
        if((ready || !connected) && pin.length()!=0)pin.setText("");
        if(s!=null && !s.message.isEmpty()){
            if(!status.getText().toString().equals(s.message))message(s.message);
            status.setTextColor(s.warning?GOLD:INK);
        }else if(wasOpen && !sessionOpen)message("Сеанс закончен. Проверь экран FM-1.");
        if(busy && !wasBusy)scroll.smoothScrollTo(0,0);
        completed=sessionOpen?s.percent:0;
        if(refresh)update();else updateLive();
    }
    private void close(String why){if(service!=null)service.close(why);}
    private void cancelTransfer(){if(service!=null)service.cancelTransfer();}
    private void connect(){
        if(busy || ready)return;
        if(connected){
            if(service==null)return;
            String digits=pin.getText().toString();
            if(!digits.matches("[1-9][0-9]{5}")){pin.setError("Нужны шесть цифр");return;}
            pin.setText("");service.auth(digits);
            return;
        }
        List<String> permissions=new ArrayList<>();
        if(Build.VERSION.SDK_INT>=31){
            permissions.add(Manifest.permission.BLUETOOTH_SCAN);
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT);
        }else permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if(Build.VERSION.SDK_INT>=33 && !prefs.getBoolean("askedNotification",false)){
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
            prefs.edit().putBoolean("askedNotification",true).apply();
        }
        permissions.removeIf(name->checkSelfPermission(name)==PackageManager.PERMISSION_GRANTED);
        if(!permissions.isEmpty()){requestPermissions(permissions.toArray(new String[0]),7);return;}
        try{startForegroundService(new Intent(this,LiveService.class).setAction(LiveService.CONNECT));}
        catch(RuntimeException e){message("Открой приложение и проверь разрешения Bluetooth.");}
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] results){
        super.onRequestPermissionsResult(code,names,results);
        if(code!=7 || results.length==0)return;
        for(int i=0;i<results.length;i++){
            if(Manifest.permission.POST_NOTIFICATIONS.equals(names[i]))continue;
            if(results[i]!=PackageManager.PERMISSION_GRANTED){
                message("Для связи нужно разрешить поиск устройств поблизости. На Android 8–11 также включи геолокацию.");return;
            }
        }
        connect();
    }
    private void backup(){
        EditText name=input("Название трека");
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(44)});
        new PixelDialog(this).setTitle("Сохранить проект").setView(editor(name))
          .setPositiveButton("Сохранить",(d,w)->{
              if(!ready || busy || service==null)return;
              mode=Library.PROJECTS;search.setText("");
              service.backup(name.getText().toString().trim());
          }).setNegativeButton("Отмена",null).show();
    }
    private void browse(){if(service!=null)service.browse(visible);}
    private void oversize(Library.Item item){
        if(!setOn())return;
        new PixelDialog(this).setTitle("Проект не помещается в Сет")
                .setMessage(item.name+" · "+item.setSize(service.setLimit)+".\n\n"+
                        "Выбери меньший файл. Текущий проект на FM-1 не изменился.")
                .setPositiveButton("Понятно",null).show();
    }
    private void send(Library.Item item){
        if(!ready || service==null){message("Сначала подключи FM-1.");return;}
        boolean temporary=setOn();
        if(temporary && !item.fitsSet(service.setLimit)){oversize(item);return;}
        long session=service.sessionId();
        String title=temporary?"Запустить временно в RAM?":"Загрузить на FM-1?";
        String note=temporary?"Текущий проект попадёт в «Копии». SAVE на FM-1 подтвердит временный запуск. "+
                "Чтобы сохранить проект после смены, вернись к музыке кнопкой HOME. Затем удерживай HOME и нажми белую 5 (SAVE).":
                "Текущий проект попадёт в «Копии». SAVE на FM-1 подтвердит замену сохранённого проекта.";
        new PixelDialog(this).setTitle(title).setMessage(item.info()+
            (temporary?"\n"+item.setSize(service.setLimit):"")+"\n\n"+note)
          .setNegativeButton("Отмена",null).setPositiveButton("Передать",(d,w)->{
            if(sameSession(session) && setOn()==temporary)service.send(item);
          }).show();
    }
    private byte[] read(File f) throws IOException {return LiveFiles.read(f);}
    private void keep(String name,byte[] bytes) throws IOException {LiveFiles.keep(dir,name,bytes);}
    private void library(){
        if(!browsing)items=Library.scan(dir,prefs.getAll());
        render();
    }
    // The instrument owns the cursor while browsing. The phone's list must
    // stay pinned even when a transfer has just created another local backup.
    private int cursor(){return browsing && service!=null?service.cursor:-1;}
    private void render(){
        visible=browsing && service!=null?service.mirror:
                Library.filter(items,mode,folder,search.getText().toString(),alphabetical);
        firstRow=Library.pageStart(cursor());
        show(clear,search.length()>0);
        sort.setText(alphabetical?"А → Я":"Новые");
        sort.setContentDescription(alphabetical?"По алфавиту. Сортировать по дате":"Сначала новые. Сортировать по алфавиту");
        int[] accents={MINT,GOLD,VIOLET,CYAN};
        int[] surfaces={0xff143942,0xff3e2b33,0xff362757,0xff163149};
        for(int i=0;i<tabs.length;i++){
            boolean selected=i==mode;
            tabs[i].setSelected(selected);
            tabs[i].setTextColor(selected?accents[i]:SUB);
            tabs[i].setBackground(ripple(selected?surfaces[i]:0,9));
        }
        String label=mode==Library.FOLDER?(folder.isEmpty()?"Без папки":folder):
                mode==Library.STARS?"Избранное":mode==Library.COPIES?"Автокопии":"Проекты";
        summary.setText(getString(R.string.library_summary,label,visible.size()));
        show(summary,!browsing && (mode==Library.FOLDER || search.length()>0));
        int count=setOn() && !browsing?Library.forSet(visible,service.setLimit).size():visible.size();
        browse.setText(browsing?"Закрыть список":"Листать на FM-1  ·  "+count);
        browse.setBackground(ripple(browsing?0xff312750:MINT,13));
        browse.setTextColor(browsing?VIOLET:DARK);
        enable(browse,!transferring && !cancelling && (browsing || (!busy && count>0)));
        list.removeAllViews();markers.clear();tapeLabel=null;
        if(visible.isEmpty()){
            list.setBackground(null);
            TextView empty=heading(list,items.isEmpty()?"Пока нет проектов":
                    search.length()>0?"Ничего не найдено":"Здесь пока пусто",18);
            if(items.isEmpty()){
                tapeLabel=empty;sizeTape();
            }else{
                top(empty,26);empty.setCompoundDrawables(null,icon(R.drawable.ic_folder,VIOLET,34),null,null);
            }
            empty.setCompoundDrawablePadding(dp(14));empty.setGravity(Gravity.CENTER);
            empty.getLayoutParams().width=-1;
            String tip=items.isEmpty()?"Импортируй файл .s3p или сохрани проект с FM-1 на телефон.":
                search.length()>0?"Проверь запрос или выбери другой раздел.":
                mode==Library.STARS?"Нажми на звезду рядом с проектом, чтобы добавить его в избранное.":
                mode==Library.COPIES?"Перед загрузкой здесь появится копия сохранённого проекта FM-1.":
                "Открой меню проекта и выбери «В папку».";
            TextView t=text(list,tip,14,SUB,false);t.setGravity(Gravity.CENTER);t.setPadding(dp(22),dp(8),dp(22),dp(22));
            t.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));return;
        }
        // Dim stars behind titles and dates without masking the cover art.
        if(list.getBackground()==null)list.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0x00100b22,0xb0100b22,0xbd100b22,0x86100b22,0x00100b22}));
        int i=0;
        int last=Math.min(browsing?firstRow+Library.PAGE:limit,visible.size());
        for(Library.Item item:visible.subList(firstRow,last)){
            if(i++>0)rule(list,58);
            projectRow(item);
        }
        indicate();
        if(!busy && limit<visible.size())action(list,"Показать ещё",false,()->{limit+=Library.PAGE;render();});
    }
    private void sizeTape(){
        Drawable tape=cassette();
        tape.setBounds(0,0,dp(tall?160:128),dp(tall?60:48));
        tapeLabel.setCompoundDrawables(null,tape,null,null);
        top(tapeLabel,tall?30:16);
    }
    /** A 64×24 cassette sprite. Render once per activity, never per list row. */
    private Drawable cassette(){
        if(cassette!=null)return cassette;
        Bitmap pixels=Bitmap.createBitmap(64,24,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(pixels);
        Paint ink=new Paint();
        class Sprite {
            void rect(int x,int y,int w,int h,int color){
                ink.setColor(color);canvas.drawRect(x,y,x+w,y+h,ink);
            }
            void sparkle(int x,int y,int tone){
                rect(x-2,y,5,1,tone);rect(x,y-2,1,5,tone);rect(x,y,1,1,INK);
            }
            void spool(int x){
                rect(x-2,10,5,3,GOLD);rect(x-1,9,3,5,GOLD);
                rect(x-1,10,3,3,BG);rect(x,11,1,1,PINK);
                rect(x-1,9,2,1,INK);
            }
        }
        Sprite s=new Sprite();
        int shell=0xff6843a3,shade=0xff392362;
        s.rect(20,22,24,1,shade);s.rect(15,3,34,16,shade);s.rect(16,2,32,18,shell);
        s.rect(17,1,30,1,VIOLET);s.rect(16,2,1,15,VIOLET);s.rect(18,2,24,1,INK);
        s.rect(18,4,28,11,BG);s.rect(19,4,26,2,MINT);s.rect(19,6,26,2,PINK);
        for(int x=22;x<=26;x+=3){s.rect(x,4,1,2,BG);s.rect(x-1,6,1,2,BG);}
        s.rect(29,10,6,3,shade);s.rect(29,11,4,1,CYAN);s.spool(24);s.spool(39);
        s.rect(23,16,18,3,shade);s.rect(22,17,20,3,shade);
        s.rect(24,17,16,1,VIOLET);s.rect(26,18,2,1,PINK);s.rect(36,18,2,1,PINK);
        s.rect(18,17,1,1,MINT);s.rect(45,17,1,1,MINT);
        s.sparkle(5,12,GOLD);s.sparkle(56,5,MINT);s.sparkle(52,18,VIOLET);
        s.rect(10,17,1,1,MINT);s.rect(52,11,1,1,GOLD);s.rect(3,4,1,1,VIOLET);
        cassette=new Tape(getResources(),pixels);return cassette;
    }
    /** Two notes drift in opposite phase only while the empty state is in view. */
    private static final class Tape extends BitmapDrawable implements Runnable {
        private static final int[] RISE={0,1,2,2,1,0,-1,-1};
        private final android.graphics.Rect clip=new android.graphics.Rect();
        private final Paint note=new Paint();
        Tape(android.content.res.Resources res,Bitmap bitmap){
            super(res,bitmap);setFilterBitmap(false);note.setColor(PINK);
        }
        @Override public void run(){invalidateSelf();}
        private void note(Canvas c,int x,int y){
            c.drawRect(x,y,x+1,y+6,note);
            c.drawRect(x+1,y+1,x+3,y+3,note);
            c.drawRect(x-2,y+5,x+1,y+7,note);
        }
        @Override public void draw(Canvas c){
            super.draw(c);
            Callback cb=getCallback();
            long now=SystemClock.uptimeMillis();
            boolean playing=isVisible() && cb instanceof View && ((View)cb).isShown()
                    && ((View)cb).getWindowVisibility()==View.VISIBLE && ((View)cb).getLocalVisibleRect(clip)
                    && ValueAnimator.areAnimatorsEnabled();
            int phase=playing?(int)((now/200)%RISE.length):0;
            int checkpoint=c.save();
            c.translate(getBounds().left,getBounds().top);
            c.scale(getBounds().width()/64f,getBounds().height()/24f);
            note(c,11,3-RISE[phase]);note(c,60,10-RISE[(phase+4)%RISE.length]);
            c.restoreToCount(checkpoint);
            if(playing){unscheduleSelf(this);scheduleSelf(this,now+200);}
        }
    }
    private String stamp(Library.Item item){
        String s=item.stamp;
        if(s.length()>=16 && s.charAt(4)=='-')s=s.substring(8,10)+"."+s.substring(5,7)+"."+s.substring(2,4)
                +" "+s.substring(11,16).replace('.',':');
        return s;
    }
    private void caption(TextView info,Library.Item item){
        String where=item.folder.isEmpty()?stamp(item):item.folder;
        String detail=setOn() && item.fitsSet(service.setLimit)?item.bytes+" Б   ·   "+where:where;
        Integer known=tempos.get(item.code);
        if(known!=null){info.setText(caption(known,detail));return;}
        info.setText(detail);
        // Project files are immutable. Read only listed headers, outside the
        // BLE queue, and cache the result across sort/filter changes.
        headers.execute(()->{
            int bpm=Library.tempo(item.file);
            if(bpm>0)tempos.put(item.code,bpm);
            info.post(()->info.setText(caption(bpm,detail)));
        });
    }
    private CharSequence caption(int bpm,String detail){
        if(bpm<=0)return detail;
        String tempo=bpm+" BPM";
        SpannableString label=new SpannableString(tempo+(detail.isEmpty()?"":"   ·   "+detail));
        label.setSpan(new ForegroundColorSpan(CYAN),0,tempo.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label;
    }
    private void indicate(){
        boolean shownCurrent=false,shownNext=false;
        int selected=cursor();
        for(int i=0;i<markers.size();i++){
            Library.Item item=visible.get(firstRow+i);
            TextView mark=markers.get(i);
            boolean next=selected>=0?firstRow+i==selected:
                    !shownNext && item.code.equals(nextCode) && item.name.equals(nextProject);
            boolean now=!shownCurrent && item.code.equals(currentCode) && item.name.equals(currentProject);
            shownNext|=next;shownCurrent|=now;
            if(mark.isSelected()==next && mark.isActivated()==now)continue;
            mark.setSelected(next);mark.setActivated(now);
            String label=next?"Следующий":now?(inRam()?"RAM":"На FM-1"):number(i);
            mark.setText(label);mark.setTextColor(next?VIOLET:now?(inRam()?GOLD:MINT):SUB);
            mark.setBackground(next?shape(0xff342456,7):now?shape(inRam()?0xff3c2834:0xff13333e,7):null);
        }
    }
    private String number(int i){return String.format(Locale.ROOT,"%02d",firstRow+i+1);}
    private void projectRow(Library.Item item){
        LinearLayout row=box(list,true);
        row.setPadding(0,dp(12),0,dp(12));row.setBackground(ripple(0,10));
        View art=new View(this);art.setBackground(SignalArt.cover(density(),item.code));art.setClipToOutline(true);
        row.addView(art,dp(46),dp(46));gap(row,12);
        LinearLayout description=box(row,false);weight(description);
        TextView name=text(description,item.name,16,INK,true);truncate(name,2);
        TextView info=text(description,"",12,SUB,false);top(info,5);truncate(info,1);caption(info,item);
        boolean large=setOn() && !item.fitsSet(service.setLimit);
        if(large){
            TextView warning=text(description,item.setSize(service.setLimit),12,GOLD,true);
            top(warning,4);
        }
        row.setMinimumHeight(dp(74));
        if(ready && busy){
            TextView marker=text(row,number(markers.size()),12,SUB,true);
            pixel(marker);marker.setPadding(dp(8),dp(5),dp(8),dp(5));markers.add(marker);return;
        }
        row.setOnClickListener(v->{if(!busy){if(ready)send(item);else menu(item);}});
        row.setEnabled(!busy);
        if(large){
            iconButton(row,"Не помещается в Сет · "+item.name,R.drawable.ic_info,GOLD,()->oversize(item));
        }else if(ready){
            boolean fast=quickOn(),temporary=setOn();
            long session=service==null?0:service.sessionId();
            Button send=iconButton(row,fast?"Загрузить без SAVE · "+item.name:"На FM-1",
                    fast?R.drawable.ic_launch_beat:R.drawable.ic_send,fast?DARK:MINT,()->{
                if(!fast){send(item);return;}
                if(sameSession(session) && quickOn() && temporary==setOn())service.quickSend(item);
            });
            if(fast)send.setBackground(ripple(MINT,12));
            enable(send,!busy);
        }
        Button star=iconButton(row,item.star?"Убрать из избранного":"Добавить в избранное",
                item.star?R.drawable.ic_star_on:R.drawable.ic_star,item.star?GOLD:SUB,()->{
                    prefs.edit().putBoolean("star/"+item.file.getName(),!item.star).apply();library();
                });
        enable(star,!busy);
        Button menu=iconButton(row,"Действия с проектом",R.drawable.ic_menu,SUB,()->menu(item));
        enable(menu,!busy);
    }
    private View editor(EditText field){
        LinearLayout body=box(null,false);body.setPadding(dp(20),dp(14),dp(20),dp(4));
        field.setBackground(frame(BG,VIOLET));body.addView(field,-1,-2);
        return body;
    }
    private void edit(String title,String value,java.util.function.Consumer<String> save){
        EditText edit=input("");
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(44)});
        edit.setText(value);edit.selectAll();
        new PixelDialog(this).setTitle(title).setView(editor(edit)).setNegativeButton("Отмена",null)
            .setPositiveButton("Готово",(d,w)->{
                String s=edit.getText().toString().trim();
                if(!busy && !s.isEmpty())save.accept(s);
            }).show();
    }
    private void chooseFolder(Library.Item target){
        TreeSet<String> names=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for(Library.Item i:items)if(!i.folder.isEmpty())names.add(i.folder);
        ArrayList<String> choices=new ArrayList<>();choices.add("Без папки");choices.addAll(names);
        if(target!=null)choices.add("＋ Новая папка");
        if(target==null && names.isEmpty()){
            new PixelDialog(this).setTitle("Папки").setMessage("В меню проекта ⋯ выбери «В папку», затем «Новая папка».")
                    .setPositiveButton("Понятно",null).show();return;
        }
        new PixelDialog(this).setTitle(target==null?"Открыть папку":"В папку")
            .setItems(choices.toArray(new String[0]),(d,w)->{
                if(busy)return;
                if(target!=null && w==choices.size()-1){
                    edit("Новая папка","",s->{
                        String existing=names.ceiling(s);
                        move(target,existing!=null && s.equalsIgnoreCase(existing)?existing:s);
                    });return;
                }
                String picked=w==0?"":choices.get(w);
                if(target==null){folder=picked;mode=Library.FOLDER;limit=Library.PAGE;render();}
                else move(target,picked);
            }).setNegativeButton("Отмена",null).show();
    }
    private void move(Library.Item item,String name){
        prefs.edit().putString("folder/"+item.file.getName(),name).apply();library();
        Toast.makeText(this,name.isEmpty()?"Проект убран из папки":"В папке «"+name+"»",Toast.LENGTH_SHORT).show();
    }
    private void menu(Library.Item item){
        File f=item.file;
        LinearLayout properties=box(null,true);
        properties.setPadding(dp(18),dp(18),dp(18),dp(12));
        View cover=new View(this);cover.setBackground(SignalArt.cover(density(),item.code));
        properties.addView(cover,dp(46),dp(46));gap(properties,12);
        LinearLayout meta=box(properties,false);weight(meta);
        TextView projectName=text(meta,item.name,18,INK,true);projectName.setTypeface(Typeface.DEFAULT_BOLD);
        String date=stamp(item);
        TextView details=text(meta,date.isEmpty()?item.code:date+"   ·   "+item.code,13,VIOLET,false);
        top(details,7);
        new PixelDialog(this).setCustomTitle(properties)
            .setItems(new String[]{"Переименовать","В папку","Экспорт .s3p","Удалить с телефона"},(d,w)->{
                if(busy)return;
                if(w==0)edit("Название проекта",item.name,s->{
                    prefs.edit().putString("name/"+f.getName(),s).apply();
                    if(item.copy)mode=Library.PROJECTS;
                    library();
                });
                else if(w==1)chooseFolder(item);
                else if(w==2){
                    exporting=f;
                    String name=item.name.replaceAll("[^\\p{L}\\p{N}_ .-]","_")+"-"+item.code+".s3p";
                    startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,name),9);
                }
                else new PixelDialog(this).setTitle("Удалить с телефона?").setMessage(item.info())
                    .setNegativeButton("Отмена",null).setPositiveButton("Удалить",(dia,which)->{
                        if(busy)return;
                        if(f.delete())prefs.edit().remove("name/"+f.getName()).remove("folder/"+f.getName())
                                .remove("star/"+f.getName()).apply();
                        else message("Не удалось удалить копию.");
                        library();
                    }).show();
            }).show();
    }
    private String importName(Intent intent){
        try(android.database.Cursor c=getContentResolver().query(intent.getData(),new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null && c.moveToFirst() && !c.isNull(0))
                return c.getString(0).replaceFirst("(?i)(-[0-9a-f]{8})?\\.s3p$","");
        }catch(RuntimeException ignored){}
        return "Импорт";
    }
    @Override protected void onActivityResult(int request,int result,Intent intent){
        super.onActivityResult(request,result,intent);
        if(result!=RESULT_OK || intent==null || intent.getData()==null)return;
        try{
            if(request==8){
                try(InputStream in=getContentResolver().openInputStream(intent.getData())){
                    if(in==null)throw new IOException("Файл недоступен.");
                    ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] block=new byte[2048];
                    int n;while((n=in.read(block))!=-1){
                        Protocol.check(b.size()+n<=Protocol.MAX,"Файл слишком большой.");b.write(block,0,n);
                    }
                    keep(importName(intent),b.toByteArray());mode=Library.PROJECTS;search.setText("");library();message("Проект добавлен.");
                }
            } else if(request==9 && exporting!=null){
                byte[] bytes=read(exporting);
                try(OutputStream out=getContentResolver().openOutputStream(intent.getData(),"wt")){
                    if(out==null)throw new IOException("Файл недоступен.");out.write(bytes);
                }
                message("Файл .s3p сохранён.");
            }
        }catch(Exception e){message("Проверь файл. "+e.getMessage());}
    }
}
