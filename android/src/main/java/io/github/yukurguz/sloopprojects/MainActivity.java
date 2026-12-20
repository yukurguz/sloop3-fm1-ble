// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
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
    private Button connect,backup,add,disconnect;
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
        v.setMinHeight(dp(48));v.setOnClickListener(x->{if(!busy || x==disconnect)fn.run();});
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
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        LinearLayout page=box(null,false);page.setGravity(Gravity.TOP);
        page.setPadding(dp(18),dp(20),dp(18),dp(30));scroll.addView(page);
        text(page,"SLOOP   /   FM-1                                      BLE  0.1",12,MINT,true);
        text(page,"Проекты",32,INK,true);
        LinearLayout top=panel(page);
        tag=text(top,"",13,MINT,true);
        status=text(top,"На FM-1 открой PHONE или включи его с зажатыми OCT+ и SAVE. Дождись CONNECT PHONE.",16,INK,false);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);progress.setProgressTintList(android.content.res.ColorStateList.valueOf(MINT));
        top.addView(progress,new LinearLayout.LayoutParams(-1,dp(14)));
        pin=new EditText(this);pin.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        pin.setHint("6 цифр с экрана FM-1");pin.setTextColor(INK);pin.setHintTextColor(SUB);
        top.addView(pin,new LinearLayout.LayoutParams(-1,-2));
        connect=button(top,"Подключить FM-1",true,this::connect);
        backup=button(top,"Сохранить на телефон",true,this::backup);
        disconnect=button(top,"Отключить",false,()->close("Связь закрыта. Проверь экран FM-1 перед выключением."));
        TextView h=text(page,"На телефоне",21,INK,true);h.setPadding(0,dp(24),0,dp(3));
        text(page,"Копии хранятся в приложении. Экспортируй важные файлы перед удалением приложения.",13,SUB,false);
        add=button(page,"Импортировать .s3p",false,()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),8));
        list=box(page,false);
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
        radio=null;link=null;ready=false;busy=false;pin.setText("");
        message(why);update();
    }
    private void post(int id,Runnable r){runOnUiThread(()->{if(id==epoch && !isDestroyed())r.run();});}
    private void phase(int id,String s){post(id,()->{message(s);progress.setProgress(0);});}
    private Protocol.Progress monitor(int id){return n->post(id,()->progress.setProgress(n));}
    interface Task { String run(int id) throws Exception; }
    private void work(String first,Task task){
        busy=true;message(first);progress.setProgress(0);update();
        int id=epoch;
        worker.execute(()->{
            try{
                String done=task.run(id);
                post(id,()->{busy=false;message(done);update();});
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
                  return "Сохранено и проверено · "+Protocol.code(b);
              });
          }).setNegativeButton("Отмена",null).show();
    }
    private void send(File f){
        if(!ready){message("Сначала подключи FM-1.");return;}
        new AlertDialog.Builder(this).setTitle("Загрузить на FM-1?").setMessage(title(f)+
            "\n\nСначала приложение сохранит текущий проект в библиотеку. Для замены понадобится кнопка SAVE на FM-1.")
          .setNegativeButton("Отмена",null).setPositiveButton("Передать",(d,w)->{
            if(!ready || busy)return;
            Protocol p=link;
            findViewById(android.R.id.content).requestFocus();
            ((ScrollView)status.getParent().getParent().getParent()).smoothScrollTo(0,0);
            work("Сохраняю текущий проект в библиотеку…",id->{
                byte[] bytes=read(f);
                try{keep("Автокопия",p.get(monitor(id)));}
                catch(Protocol.Fault e){if(e.code!=4)throw e;}
                phase(id,"Передаю проект в память FM-1…");
                String code=p.stage(bytes,monitor(id));
                post(id,()->{message("Сверь "+code+" на FM-1. За 30 секунд нажми SAVE для записи или REC для отмены. Не выключай питание.");
                    status.setTextColor(GOLD);});
                p.confirm();
                phase(id,"Проверяю запись на FM-1…");
                Protocol.check(Arrays.equals(bytes,p.get(monitor(id))),"Проект отличается после записи. Сохрани автокопию.");
                return "Записано и проверено · "+code+". Можно выйти из режима обмена.";
            });
          }).show();
    }
    private static String title(File f){
        String s=f.getName();return s.substring(0,Math.max(0,s.length()-13));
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
        list.removeAllViews();
        File[] files=dir.listFiles((d,n)->n.endsWith(".s3p")&&n.length()>13);
        if(files==null || files.length==0){text(panel(list),"Здесь появятся твои проекты",15,SUB,false);return;}
        Arrays.sort(files,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        for(File f:files){
            LinearLayout c=panel(list);
            text(c,title(f),16,INK,true);
            String fn=f.getName();
            text(c,f.length()+" Б   ·   "+fn.substring(fn.length()-12,fn.length()-4),13,SUB,false);
            LinearLayout row=box(c,true);
            Button to=button(row,"На FM-1",true,()->send(f));
            to.setAlpha(ready&&!busy?1f:.45f);to.setEnabled(ready&&!busy);
            button(row,"Экспорт",false,()->{
                exporting=f;
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,f.getName()),9);
            });
            button(row,"Удалить",false,()->new AlertDialog.Builder(this).setTitle("Удалить с телефона?")
                .setMessage(title(f)).setNegativeButton("Отмена",null).setPositiveButton("Удалить",(d,w)->{
                    if(!busy && !f.delete())message("Не удалось удалить копию.");library();
                }).show());
        }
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
                    keep("Импорт",b.toByteArray());library();message("Проект добавлен.");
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
