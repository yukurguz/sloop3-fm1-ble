// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.provider.OpenableColumns;
import java.util.List;
import java.util.ArrayList;
import java.util.TreeSet;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int BG=0xff0c141b, PANEL=0xff16242e, INK=0xffedf6f7, SUB=0xffb0c2ce,
            MINT=0xff68e6bd, DARK=0xff09221f, DIM=0xff283844, GOLD=0xffffcc83;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Radio radio;
    private Protocol link;
    private boolean busy,ready;
    private volatile int epoch;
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
    private volatile boolean stop;
    private int mode,limit=30;
    private String folder="";
    private int dp(int d){return (int)(d*getResources().getDisplayMetrics().density+.5f);}
    private GradientDrawable shape(int color,int r){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(r));return d;
    }
    private LinearLayout box(LinearLayout parent,boolean horizontal){
        LinearLayout b=new LinearLayout(this);
        b.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        if(parent!=null)parent.addView(b,new LinearLayout.LayoutParams(-1,-2));
        return b;
    }
    private TextView text(LinearLayout b,String s,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);
        v.setPadding(0,dp(4),0,dp(4));v.setLineSpacing(dp(2),1);
        if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        b.addView(v);return v;
    }
    private Button button(LinearLayout b,String s,boolean primary,Runnable fn){
        Button v=new Button(this);v.setText(s);v.setAllCaps(false);v.setTextSize(15);
        v.setMinWidth(0);v.setMinimumWidth(0);v.setTextColor(primary?DARK:INK);
        v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        v.setBackground(shape(primary?MINT:DIM,13));v.setPadding(dp(9),dp(9),dp(9),dp(9));
        v.setMinHeight(dp(48));v.setOnClickListener(x->{if(!busy || x==disconnect || (x==browse && browsing))fn.run();});
        boolean row=b.getOrientation()==LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(row?0:-1,-2,row?1:0);
        p.setMargins(row && b.getChildCount()>0?dp(8):0,dp(9),0,0);b.addView(v,p);return v;
    }
    private LinearLayout panel(LinearLayout b){
        LinearLayout card=box(b,false);card.setBackground(shape(PANEL,19));card.setPadding(dp(16),dp(13),dp(16),dp(16));
        ((LinearLayout.LayoutParams)card.getLayoutParams()).topMargin=dp(12);return card;
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        dir=new File(getFilesDir(),"projects");
        prefs=getSharedPreferences("library",MODE_PRIVATE);
        alphabetical=prefs.getBoolean("sort",false);
        scroll=new ScrollView(this); scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        LinearLayout page=box(null,false);page.setGravity(Gravity.TOP);
        page.setPadding(dp(18),dp(20),dp(18),dp(30));scroll.addView(page);
        text(page,"SLOOP   /   FM-1     •     BLE  0.2",12,MINT,true);
        text(page,"Проекты",32,INK,true);
        LinearLayout top=panel(page);
        tag=text(top,"",13,MINT,true);
        status=text(top,"На FM-1 открой PROJECT 3/3 → PHONE. Дождись CONNECT PHONE.",16,INK,false);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);progress.setProgressTintList(android.content.res.ColorStateList.valueOf(MINT));
        top.addView(progress,new LinearLayout.LayoutParams(-1,dp(14)));
        pin=new EditText(this);pin.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        pin.setHint("6 цифр с экрана FM-1");pin.setTextColor(INK);pin.setHintTextColor(SUB);
        top.addView(pin,new LinearLayout.LayoutParams(-1,-2));
        connect=button(top,"Подключить FM-1",true,this::connect);
        backup=button(top,"Сохранить на телефон",true,this::backup);
        browse=button(top,"Листать на FM-1",false,this::browse);
        disconnect=button(top,"Отключить",false,()->close("Связь закрыта. Проверь экран FM-1 перед выключением."));
        TextView h=text(page,"Библиотека",22,INK,true);h.setPadding(0,dp(22),0,dp(5));
        search=new EditText(this);search.setSingleLine(true);search.setHint("Название, папка или код");
        search.setHintTextColor(SUB);search.setTextColor(INK);search.setTextSize(16);
        search.setBackground(shape(PANEL,12));search.setPadding(dp(14),dp(12),dp(14),dp(12));
        page.addView(search,new LinearLayout.LayoutParams(-1,dp(50)));
        LinearLayout filters=box(page,true);
        String[] names={"Все","★","Папки","Копии"};
        for(int i=0;i<tabs.length;i++){
            int index=i;
            tabs[i]=button(filters,names[i],false,()->{
                if(index==Library.FOLDER){chooseFolder(null);return;}
                mode=index;limit=30;render();
            });
            tabs[i].setTextSize(i==1?20:14);tabs[i].setPadding(dp(3),dp(6),dp(3),dp(6));
        }
        tabs[1].setContentDescription("Избранное");
        LinearLayout actions=box(page,true);
        sort=button(actions,"",false,()->{
            alphabetical=!alphabetical;prefs.edit().putBoolean("sort",alphabetical).apply();limit=30;render();
        });
        add=button(actions,"Импорт .s3p",false,()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),8));
        summary=text(page,"",14,SUB,false);
        list=box(page,false);
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable e){limit=30;render();}
        });
        page.setFocusableInTouchMode(true);page.requestFocus();
        text(page,"Файлы хранятся на телефоне. Перед удалением приложения экспортируй важные треки.",12,SUB,false);
        text(page,"Код нужен для одного сеанса. Канал BLE без шифрования, работай в доверенном месте.",12,SUB,false);
        setContentView(scroll);update();
    }
    private void update(){
        tag.setText(ready?"●   FM-1   /   ПОДКЛЮЧЁН":link!=null?"●   ПРОВЕРКА КОДА":busy?"●   ПОИСК FM-1":"○   НЕТ СОЕДИНЕНИЯ");
        boolean login=link!=null && !ready;
        progress.setVisibility(busy?View.VISIBLE:View.GONE);
        pin.setVisibility(login?View.VISIBLE:View.GONE);pin.setEnabled(!busy);
        connect.setVisibility(ready?View.GONE:View.VISIBLE);
        connect.setText(login?"Подтвердить код":"Подключить FM-1");
        connect.setEnabled(!busy);connect.setAlpha(busy?.5f:1f);
        backup.setVisibility(ready?View.VISIBLE:View.GONE);
        backup.setEnabled(!busy);backup.setAlpha(busy?.5f:1f);
        browse.setVisibility(ready?View.VISIBLE:View.GONE);
        search.setEnabled(!busy);
        for(Button t:tabs)t.setEnabled(!busy);
        sort.setEnabled(!busy);
        disconnect.setVisibility(radio==null?View.GONE:View.VISIBLE);
        disconnect.setText(busy?"Прервать связь":"Отключить");
        add.setEnabled(!busy);add.setAlpha(busy?.5f:1f);
        if(busy)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        library();
    }
    private void message(String s){status.setText(s); status.setTextColor(INK);}
    private void close(String why){
        epoch++;
        if(radio!=null)radio.close();
        radio=null;link=null;ready=false;busy=false;browsing=false;stop=true;pin.setText("");
        message(why);update();
    }
    private void post(int id,Runnable r){runOnUiThread(()->{if(id==epoch && !isDestroyed())r.run();});}
    private void phase(int id,String s){post(id,()->{message(s);progress.setProgress(0);});}
    private Protocol.Progress monitor(int id){return n->post(id,()->progress.setProgress(n));}
    interface Task { String run(int id) throws Exception; }
    private void work(String first,Task task){
        busy=true;scroll.smoothScrollTo(0,0);message(first);progress.setProgress(0);update();
        int id=epoch;
        worker.execute(()->{
            try{
                String done=task.run(id);
                post(id,()->{busy=false;browsing=false;message(done);update();});
            }catch(Exception e){
                String s=e.getMessage();
                post(id,()->{close(s!=null?s:"Ошибка передачи. Подключись снова.");status.setTextColor(GOLD);});
            }
        });
    }
    private void connect(){
        if(link!=null){
            String digits=pin.getText().toString();
            if(!digits.matches("[1-9][0-9]{5}")){pin.setError("Нужны шесть цифр");return;}
            Protocol p=link;
            work("Проверяю код…",id->{p.auth(digits);post(id,()->{ready=true;pin.setText("");});
                return "FM-1 готов. Можно сохранить трек или отправить проект из библиотеки.";});
            return;
        }
        String[] permissions=Build.VERSION.SDK_INT>=31?new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT}:
                new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        for(String name:permissions)if(checkSelfPermission(name)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(permissions,7);return;
        }
        int session=++epoch;
        Radio r=new Radio(()->post(session,()->close("Связь прервана. Если FM-1 пишет SAVING, оставь питание до завершения.")));
        radio=r;
        work("Ищу S3 Projects рядом…",id->{r.connect(getApplicationContext());
            post(id,()->link=new Protocol(r));return "Введи одноразовый код с экрана FM-1.";});
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] results){
        super.onRequestPermissionsResult(code,names,results);
        if(code!=7 || results.length==0)return;
        for(int r:results)if(r!=PackageManager.PERMISSION_GRANTED){
            message("Для связи нужно разрешить поиск устройств поблизости. На Android 8–11 также включи геолокацию.");return;
        }
        connect();
    }
    private void backup(){
        EditText name=new EditText(this);name.setHint("Название трека");name.setSingleLine(true);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(44)});
        new AlertDialog.Builder(this).setTitle("Сохранить проект").setView(name)
          .setPositiveButton("Сохранить",(d,w)->{
              if(!ready || busy)return;
              Protocol p=link;String s=name.getText().toString().trim();
              work("Читаю сохранённый проект…",id->{
                  byte[] b=p.get(monitor(id));keep(s.isEmpty()?"Проект":s,b);
                  post(id,()->{mode=Library.PROJECTS;search.setText("");});
                  return "Сохранено и проверено · "+Protocol.code(b);
              });
          }).setNegativeButton("Отмена",null).show();
    }
    private void browse(){
        if(browsing){stop=true;browse.setEnabled(false);return;}
        if(!ready || busy || visible.isEmpty())return;
        List<Library.Item> snapshot=new ArrayList<>(visible);
        Protocol p=link;
        stop=false;browsing=true;
        work("Передаю список на FM-1…",id->{
            int index=p.browse(Library.labels(snapshot),()->stop || epoch!=id,i->phase(id,
                    (i+1)+" / "+snapshot.size()+"   ·   "+snapshot.get(i).info()+
                    "\nSELECT или OCT± листают. PLAY выбирает, REC закрывает список."));
            post(id,()->{browsing=false;browse.setEnabled(false);});
            if(index==-2)return "Для выбора на самом FM-1 нужна прошивка BLE test.2. Загрузка с телефона доступна.";
            if(index<0 || stop || id!=epoch)return "Список закрыт. Проект на FM-1 не изменён.";
            return transfer(id,p,snapshot.get(index));
        });
    }
    private void send(Library.Item item){
        if(!ready){message("Сначала подключи FM-1.");return;}
        new AlertDialog.Builder(this).setTitle("Загрузить на FM-1?").setMessage(item.info()+
            "\n\nТекущий сохранённый проект попадёт в «Копии». Для замены понадобится кнопка SAVE на FM-1.")
          .setNegativeButton("Отмена",null).setPositiveButton("Передать",(d,w)->{
            if(!ready || busy)return;
            Protocol p=link;
            work("Открываю проект…",id->transfer(id,p,item));
          }).show();
    }
    private String transfer(int id,Protocol p,Library.Item item)throws Exception{
        byte[] bytes=read(item.file);
        phase(id,"Сохраняю текущий проект в «Копии»…");
        try{keep("Автокопия",p.get(monitor(id)));}
        catch(Protocol.Fault e){if(e.code!=4)throw e;}
        phase(id,"Передаю «"+item.name+"» в память FM-1…");
        String code=p.stage(bytes,monitor(id));
        post(id,()->{message(item.name+" · сверь "+code+" на FM-1. За 30 секунд нажми SAVE для записи или REC для отмены. Не выключай питание.");
            status.setTextColor(GOLD);});
        p.confirm();
        phase(id,"Проверяю запись на FM-1…");
        Protocol.check(Arrays.equals(bytes,p.get(monitor(id))),"Проект отличается после записи. Сохрани автокопию.");
        return "Записано и проверено · "+code+". Отключись и нажми HOME на FM-1.";
    }
    private byte[] read(File f) throws IOException {
        Protocol.check(f.length()<=Protocol.MAX,"Слишком большой файл.");
        byte[] bytes=Files.readAllBytes(f.toPath());
        Protocol.validate(bytes);
        Protocol.check(f.getName().endsWith("-"+Protocol.code(bytes)+".s3p"),"Ошибка проверки локальной копии.");
        return bytes;
    }
    private void keep(String name,byte[] bytes) throws IOException {
        Protocol.validate(bytes);
        Protocol.check(dir.isDirectory()||dir.mkdirs(),"Не удалось открыть библиотеку.");
        name=name.replaceAll("[^\\p{L}\\p{N}_ .-]","_").trim();
        if(name.isEmpty())name="Проект";
        String stamp=new SimpleDateFormat("yyyy-MM-dd HH.mm.ss",Locale.ROOT).format(new Date());
        String base=name.substring(0,Math.min(44,name.length()))+" · "+stamp;
        File f=new File(dir,base+"-"+Protocol.code(bytes)+".s3p");
        for(int i=2;f.exists();i++)f=new File(dir,base+" ("+i+")-"+Protocol.code(bytes)+".s3p");
        File temp=File.createTempFile("s3p",".tmp",dir);
        try{
            try(FileOutputStream stream=new FileOutputStream(temp)){stream.write(bytes);stream.getFD().sync();}
            Protocol.check(Arrays.equals(bytes,Files.readAllBytes(temp.toPath())) && temp.renameTo(f),"Проверь свободную память телефона.");
        }finally{temp.delete();}
    }
    private void library(){
        items=Library.scan(dir,prefs.getAll());
        render();
    }
    private void render(){
        visible=Library.filter(items,mode,folder,search.getText().toString(),alphabetical);
        sort.setText(alphabetical?"А → Я  ⇅":"Новые  ⇅");
        for(int i=0;i<tabs.length;i++){
            tabs[i].setBackground(shape(i==mode?MINT:DIM,12));
            tabs[i].setTextColor(i==mode?DARK:i==1?GOLD:INK);
        }
        String label=mode==Library.FOLDER?(folder.isEmpty()?"Без папки":folder):
                mode==Library.STARS?"Избранное":mode==Library.COPIES?"Автокопии":"Проекты";
        summary.setText(label+"  ·  "+visible.size());
        browse.setText(browsing?"Закрыть список":"Листать на FM-1  ·  "+visible.size());
        browse.setEnabled(browsing || (!busy && !visible.isEmpty()));
        browse.setAlpha(browse.isEnabled()?1f:.5f);
        list.removeAllViews();
        if(visible.isEmpty()){
            String tip=items.isEmpty()?"Сохрани проект с FM-1 или импортируй файл .s3p.":
                search.length()>0?"Ничего не найдено. Проверь запрос или выбери другой раздел.":
                mode==Library.STARS?"Нажми ☆ у проекта, чтобы добавить его в избранное.":
                mode==Library.COPIES?"Перед загрузкой здесь появится копия сохранённого проекта FM-1.":
                "Открой меню проекта ⋯ и выбери «В папку».";
            text(panel(list),tip,15,SUB,false);
            return;
        }
        for(Library.Item item:visible.subList(0,Math.min(limit,visible.size()))){
            LinearLayout c=panel(list);
            LinearLayout row=box(c,true);
            TextView name=text(row,item.name,18,INK,true);
            name.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
            Button star=button(row,item.star?"★":"☆",false,()->{
                prefs.edit().putBoolean("star/"+item.file.getName(),!item.star).apply();library();
            });
            small(star,item.star?"Убрать из избранного":"Добавить в избранное");
            star.setTextColor(item.star?GOLD:SUB);
            Button menu=button(row,"⋯",false,()->menu(item));small(menu,"Действия с проектом");
            String stamp=item.stamp.replaceFirst("(\\d\\d)\\.(\\d\\d)\\.\\d\\d","$1:$2");
            text(c,(item.folder.isEmpty()?"":item.folder+"   ·   ")+stamp+"   ·   "+item.code,13,SUB,false);
            if(ready){
                Button to=button(c,"На FM-1",true,()->send(item));
                to.setEnabled(!busy);to.setAlpha(busy?.45f:1f);
            }
        }
        if(limit<visible.size())button(list,"Показать ещё",false,()->{limit+=30;render();});
    }
    private void small(Button b,String hint){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(48),dp(48));
        lp.leftMargin=dp(6);b.setLayoutParams(lp);b.setPadding(0,0,0,0);b.setTextSize(22);
        b.setContentDescription(hint);b.setEnabled(!busy);
    }
    private void edit(String title,String value,java.util.function.Consumer<String> save){
        EditText edit=new EditText(this);edit.setSingleLine(true);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(44)});
        edit.setText(value);edit.selectAll();
        new AlertDialog.Builder(this).setTitle(title).setView(edit).setNegativeButton("Отмена",null)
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
            new AlertDialog.Builder(this).setTitle("Папки").setMessage("В меню проекта ⋯ выбери «В папку», затем «Новая папка».")
                    .setPositiveButton("Понятно",null).show();return;
        }
        new AlertDialog.Builder(this).setTitle(target==null?"Открыть папку":"В папку")
            .setItems(choices.toArray(new String[0]),(d,w)->{
                if(busy)return;
                if(target!=null && w==choices.size()-1){
                    edit("Новая папка","",s->{
                        String existing=names.ceiling(s);
                        move(target,existing!=null && s.equalsIgnoreCase(existing)?existing:s);
                    });return;
                }
                String picked=w==0?"":choices.get(w);
                if(target==null){folder=picked;mode=Library.FOLDER;limit=30;render();}
                else move(target,picked);
            }).setNegativeButton("Отмена",null).show();
    }
    private void move(Library.Item item,String name){
        prefs.edit().putString("folder/"+item.file.getName(),name).apply();library();
        Toast.makeText(this,name.isEmpty()?"Проект убран из папки":"В папке «"+name+"»",Toast.LENGTH_SHORT).show();
    }
    private void menu(Library.Item item){
        File f=item.file;
        new AlertDialog.Builder(this).setTitle(item.name)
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
                else new AlertDialog.Builder(this).setTitle("Удалить с телефона?").setMessage(item.info())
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
    @Override protected void onDestroy(){
        epoch++;if(radio!=null)radio.close();worker.shutdownNow();super.onDestroy();
    }
}
