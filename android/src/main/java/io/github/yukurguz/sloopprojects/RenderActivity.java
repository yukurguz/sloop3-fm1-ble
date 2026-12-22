// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.app.AlertDialog;
import android.content.*;
import android.content.res.Configuration;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.*;
import android.widget.*;

import java.io.*;
import java.util.List;
import java.util.concurrent.*;

/** Local session only. No USB, BLE, audio input or changes to a selected project. */
public final class RenderActivity extends Studio {
    private static final int OPEN=80, ZIP=81, MASTER=82;
    private static final int IDLE=0,READING=1,RENDER=2,COPYING=3;
    private static final String[] MODES={"Авто","SONG","LOOP"};
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Button[] modes=new Button[MODES.length];
    private Button library,document,render,barsButton,tailButton,archive,master;
    private LinearLayout page,results;
    private TextView title,code,hint,message,summary,sizes,position;
    private ProgressBar progress;
    private ScrollView scroll;
    private int operation,mode,bars=8,seconds=8;
    private RenderBundle.Source source;
    private RenderBundle result;
    private volatile boolean cancel;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        if(!NativeRender.available()){finish();return;}
        if(state!=null){
            mode=state.getInt("mode");bars=state.getInt("bars",8);seconds=state.getInt("seconds",8);
            byte[] bytes=state.getByteArray("project");
            if(bytes!=null)try{source=new RenderBundle.Source(state.getString("name"),bytes);}
            catch(IOException ignored){/* Always validate restored projects. */}
        }
        scroll=new ScrollView(this);
        page=box(null,false);scroll.addView(page);
        LinearLayout nav=box(page,true);
        iconButton(nav,"Назад",R.drawable.trainer_back,INK,this::back);
        weight(heading(nav,"Из проекта",22));
        iconButton(nav,"О рендере",R.drawable.ic_info,SUB,this::help);
        text(page,"Телефон воспроизведёт сохранённую аранжировку .s3p без подключения FM-1. Живая игра сюда не входит.",14,SUB,false);
        LinearLayout project=box(page,false);top(project,12);
        project.setBackground(PixelDeck.chassis(density(),true));
        project.setPadding(dp(14),dp(12),dp(14),dp(14));
        title=text(project,"",16,INK,true);truncate(title,2);
        code=text(project,"",13,MINT,false);top(code,5);
        LinearLayout buttons=box(project,true);top(buttons,10);
        library=action(buttons,"Библиотека",false,this::chooseLibrary);
        document=action(buttons,"Файл .s3p",false,this::openDocument);
        for(Button button:new Button[]{library,document}){
            weight(button);button.setTextSize(13);button.setPadding(dp(3),dp(8),dp(3),dp(8));
            button.setBackground(ripple(DIM,12));
        }
        LinearLayout tabs=box(page,true);top(tabs,14);
        tabs.setPadding(dp(3),dp(3),dp(3),dp(3));tabs.setBackground(PixelDeck.chassis(density(),false));
        for(int i=0;i<modes.length;i++){
            int index=i;
            modes[i]=action(tabs,MODES[i],false,()->{
                if(operation!=IDLE || mode==index)return;
                mode=index;reset();
            });
            weight(modes[i]);
        }
        hint=text(page,"",14,SUB,false);top(hint,7);
        LinearLayout params=box(page,true);top(params,10);
        barsButton=action(params,"",false,()->number(true));weight(barsButton);
        gap(params,6);
        tailButton=action(params,"",false,()->number(false));weight(tailButton);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);page.addView(progress,-1,dp(12));top(progress,14);
        position=text(page,"",14,MINT,true);top(position,5);
        message=text(page,"",14,MINT,true);top(message,8);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        render=action(page,"",true,this::runOrCancel);top(render,12);
        results=box(page,false);top(results,10);
        summary=text(results,"",14,MINT,true);
        sizes=text(results,"",13,SUB,false);top(sizes,4);
        archive=action(results,"7 WAV в ZIP",true,()->save(ZIP));top(archive,9);
        master=action(results,"Мастер WAV",false,()->save(MASTER));top(master,5);
        for(Button button:new Button[]{archive,master})
            leading(button,R.drawable.ic_send,button==archive?DARK:INK,18);
        top(text(page,"5 дорожек и два общих эффекта, Delay и Reverb. Мастер сохраняется отдельно. Стерео PCM16, 44 118 Гц.",13,SUB,false),10);
        setContentView(scroll);insets();update();
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);insets();
    }
    private void insets(){
        int width=getResources().getConfiguration().screenWidthDp;
        int h=dp(Math.max(width<370?12:18,(width-560)/2));
        page.setPadding(h,dp(6),h,dp(24));
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        state.putInt("mode",mode);state.putInt("bars",bars);state.putInt("seconds",seconds);
        if(source!=null){state.putByteArray("project",source.project);state.putString("name",source.name);}
    }
    private void help(){
        new PixelDialog(this).setTitle("Рендер без FM-1")
                .setMessage("Используются ноты, MUTE и SOLO из сохранённого проекта. Несохранённые изменения и нажатия вживую не переносятся. Для сэмплов доступен заводской банк.\n\n"+
                        "В конце секвенсор останавливается, чтобы успели затихнуть эффекты. Хвост можно задать от 0 до 30 секунд.\n\n"+
                        "В ZIP лежат семь синхронных дорожек и manifest.txt. На дорожках 06 и 07 только эффекты. Отдельный WAV содержит обработанный мастер без метронома, ручка уровня на середине. Не добавляй его к семи дорожкам при сведении.")
                .setPositiveButton("Понятно",null).show();
    }
    private void update(){
        boolean idle=operation==IDLE;
        title.setText(source==null?"Выбери проект":source.name);
        code.setText(source==null?"SLOOP 3.4.4":"Формат "+source.project[4]+" · CRC32 "+source.code);
        enable(library,idle);enable(document,idle);
        for(int i=0;i<modes.length;i++){
            Button b=modes[i];
            b.setSelected(i==mode);enable(b,idle);
            b.setTextColor(i==mode?MINT:SUB);
            b.setBackground(ripple(i==mode?0xff3d346c:0,12));
        }
        hint.setText(mode==0?"Вся SONG, если она есть. Иначе один цикл LOOP.":
                mode==1?"SONG с начала аранжировки. Задай длину в тактах.":"Повтор LOOP с начала. Задай длину в тактах.");
        show(barsButton,mode!=0);enable(barsButton,idle);enable(tailButton,idle);
        barsButton.setText("Такты · "+bars);
        tailButton.setText("Хвост · "+seconds+" с");
        show(progress,operation==RENDER || operation==COPYING);
        show(position,operation==RENDER || operation==COPYING);
        show(render,result==null);
        boolean running=operation==RENDER;
        render.setText(running?(cancel?"Отмена…":"Отменить"):operation==READING?"Чтение…":"Рендер");
        render.setBackground(ripple(running?PINK:MINT,12));
        leading(render,running?R.drawable.trainer_stop:R.drawable.ic_wave,DARK,21);
        enable(render,running?!cancel:idle && source!=null);
        show(results,result!=null);
        enable(archive,idle);enable(master,idle);
        if(result!=null){
            summary.setText(result.summary());
            sizes.setText("Дорожки · "+result.size(false)+"   Мастер · "+result.size(true)+
                    "\nСохрани файлы до выхода с этого экрана."+
                    (result.clipped()?"\nПики достигают предела PCM16. Проверь уровень.":""));
            sizes.setTextColor(result.clipped()?GOLD:SUB);
        }
        if(idle)getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void number(boolean count){
        int min=count?1:0,max=count?NativeRender.MAX_BARS:30;
        EditText value=input(min+"–"+max);
        value.setBackground(frame(DARK,DIM));value.setInputType(InputType.TYPE_CLASS_NUMBER);
        value.setText(Integer.toString(count?bars:seconds));value.selectAll();
        AlertDialog dialog=new PixelDialog(this).setTitle(count?"Число тактов":"Хвост эффектов, с")
                .setView(value).setPositiveButton("Готово",null).setNegativeButton("Отмена",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            int n=-1;
            try{n=Integer.parseInt(value.getText().toString());}catch(NumberFormatException ignored){}
            if(n<min || n>max){value.setError("От "+min+" до "+max);return;}
            if(n!=(count?bars:seconds)){
                if(count)bars=n;else seconds=n;
                reset();
            }
            dialog.dismiss();
        });
    }
    private void reset(){
        discard();
        say("",false);update();
    }
    private void discard(){
        if(result!=null){worker.execute(result::close);result=null;}
    }
    private void say(String s,boolean warn){
        message.setTextColor(warn?GOLD:MINT);message.setText(s);show(message,!s.isEmpty());
    }
    private void chooseLibrary(){
        if(operation!=IDLE)return;
        operation=READING;update();
        worker.execute(()->{
            List<Library.Item> projects=Library.scan(new File(getFilesDir(),"projects"),
                    getSharedPreferences("library",MODE_PRIVATE).getAll());
            projects.sort((a,b)->Long.compare(b.modified,a.modified));
            runOnUiThread(()->{
                if(gone())return;
                operation=IDLE;update();
                if(projects.isEmpty()){
                    say("В библиотеке пока пусто. Открой файл .s3p.",true);
                    return;
                }
                String[] names=new String[projects.size()];
                for(int i=0;i<names.length;i++){
                    Library.Item item=projects.get(i);
                    names[i]=(item.star?"★ ":"")+(item.folder.isEmpty()?"":item.folder+" / ")+
                            item.name+"\n"+item.stamp+" · "+item.code;
                }
                new PixelDialog(this).setTitle("Проекты и автокопии")
                        .setItems(names,(dialog,index)->{
                            Library.Item chosen=projects.get(index);
                            load(()->new RenderBundle.Source(chosen.name,LiveFiles.read(chosen.file)));
                        }).setNegativeButton("Отмена",null).show();
            });
        });
    }
    private void openDocument(){
        try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),OPEN);}
        catch(RuntimeException e){say("Не удалось открыть выбор файла.",true);}
    }
    private RenderBundle.Source read(Uri uri)throws IOException{
        String name=null;
        try(Cursor cursor=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor!=null && cursor.moveToFirst())name=cursor.getString(0);
        }catch(RuntimeException ignored){/* Some providers do not supply a display name. */}
        try(InputStream stream=getContentResolver().openInputStream(uri)){
            return RenderBundle.Source.read(name,stream);
        }
    }
    private void load(Callable<RenderBundle.Source> reader){
        operation=READING;update();
        worker.execute(()->{
            try{
                RenderBundle.Source loaded=reader.call();
                runOnUiThread(()->{if(!gone()){operation=IDLE;source=loaded;reset();}});
            }catch(Exception error){failed(error);}
        });
    }
    private boolean gone(){return isFinishing() || isDestroyed();}
    private void failed(Exception error){
        String reason=error instanceof IOException && error.getMessage()!=null?error.getMessage():
                "Не удалось открыть файл. Проверь доступ и свободное место.";
        runOnUiThread(()->{
            if(gone())return;
            boolean stopped=cancel && operation==RENDER;
            operation=IDLE;say(stopped?"Рендер отменён.":reason,!stopped);update();
        });
    }
    private void start(int task){
        cancel=false;operation=task;progress.setProgress(0);
        position.setText(task==RENDER?"Подготовка…":"Сохранение…");
        say("",false);update();
    }
    private final class Meter implements RenderBundle.Progress{
        private int shown=-1;
        @Override public void update(long done,long total)throws InterruptedIOException{
            if(cancel)throw new InterruptedIOException();
            int percent=(int)Math.min(99,done*100L/total);
            if(shown==percent)return;
            shown=percent;
            runOnUiThread(()->{
                if(gone() || operation==IDLE)return;
                progress.setProgress(percent);
                position.setText(operation==RENDER?"Рендер · "+percent+"% · "+
                        RecordLibrary.time(done*1000L/NativeRender.RATE,false)+" / "+
                        RecordLibrary.time(total*1000L/NativeRender.RATE,false):"Сохранение · "+percent+"%");
            });
        }
    }
    private void runOrCancel(){
        if(operation==RENDER){cancel=true;update();return;}
        if(operation!=IDLE || source==null || result!=null)return;
        int count=mode==0?0:bars;
        boolean song=mode==1;
        int tail=(int)Math.round(seconds*(24000000d/544));
        RenderBundle.Source selected=source;
        start(RENDER);
        worker.execute(()->{
            RenderBundle data=null;
            try{
                NativeRender.loadFactory(getAssets().open("samples.bin"));
                data=new RenderBundle(getCacheDir(),selected,new Meter());
                NativeRender.render(selected.project,count,tail,song,data);
                data.finish();
                RenderBundle ready=data;
                runOnUiThread(()->{
                    if(gone()){ready.close();return;}
                    operation=IDLE;
                    if(cancel){worker.execute(ready::close);say("Рендер отменён.",false);}
                    else{
                        result=ready;say("Готово",false);
                        scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
                    }
                    update();
                });
            }catch(IOException | RuntimeException error){
                if(data!=null)data.close();
                failed(error);
            }
        });
    }
    private void save(int kind){
        if(operation!=IDLE || result==null)return;
        boolean mix=kind==MASTER;
        try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(mix?"audio/wav":"application/zip")
                .putExtra(Intent.EXTRA_TITLE,result.name(mix)),kind);}
        catch(RuntimeException error){say("Не удалось открыть выбор папки.",true);}
    }
    @Override protected void onActivityResult(int id,int resultCode,Intent data){
        super.onActivityResult(id,resultCode,data);
        if(resultCode!=RESULT_OK || data==null || data.getData()==null || operation!=IDLE)return;
        Uri uri=data.getData();
        if(id==OPEN){load(()->read(uri));return;}
        if(id!=MASTER && id!=ZIP)return;
        RenderBundle ready=result;
        if(ready==null){say("Повтори рендер перед сохранением.",true);return;}
        start(COPYING);
        worker.execute(()->{
            try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                ready.export(out,id==MASTER,new Meter());
            }catch(IOException | RuntimeException error){
                failed(new IOException("Копия не завершена. Проверь свободное место и повтори сохранение."));
                return;
            }
            runOnUiThread(()->{
                if(gone())return;
                operation=IDLE;
                say(id==MASTER?"Мастер WAV сохранён.":"Семь дорожек сохранены в ZIP.",false);update();
            });
        });
    }
    @Override public void onBackPressed(){back();}
    private void back(){
        if(operation==RENDER){runOrCancel();return;}
        if(operation==COPYING){say("Дождись сохранения файла.",false);return;}
        finish();
    }
    @Override protected void onDestroy(){
        if(operation==RENDER)cancel=true;
        discard();worker.shutdown();super.onDestroy();
    }
}
