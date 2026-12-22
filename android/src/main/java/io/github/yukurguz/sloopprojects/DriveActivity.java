// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.accounts.AccountManager;
import android.content.*;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Google owns the sign-in screen. Android's document picker, independently,
 * grants read access only to the file the user selects, never their Drive.
 * A stored document URI can also point to a local Downloads copy. */
public final class DriveActivity extends Studio {
    private static final int ACCOUNT=101, PICK=102, ADD_ACCOUNT=103;
    private static final int READ=Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final String GOOGLE="com.google";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private LinearLayout page;
    private TextView status;
    private ProgressBar bar;
    private boolean en;
    private volatile Job job;
    private String tr(String ru,String english){return en?english:ru;}
    private static final class Job {
        final CancellationSignal signal=new CancellationSignal();
        volatile InputStream stream;
        volatile boolean cancelled;
        void stop(){
            if(cancelled)return;
            cancelled=true;
            new Thread(()->{
                signal.cancel();
                InputStream s=stream;
                if(s!=null)try{s.close();}catch(IOException ignored){}
            },"StopMusicImport").start();
        }
    }

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences("music-link",MODE_PRIVATE);
        en=getSharedPreferences("practice",MODE_PRIVATE).getBoolean("english",false);
        drawPage("",MINT);
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);insets();
    }
    private void insets(){
        int width=getResources().getConfiguration().screenWidthDp;
        int h=dp(Math.max(width<360?12:16,(width-520)/2));
        page.setPadding(h,dp(6),h,dp(24));
    }
    private void drawPage(String message,int color){
        int count=DriveCatalog.count(this);
        boolean linked=saved()!=null;
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        page=box(null,false);page.setGravity(Gravity.TOP);scroll.addView(page);insets();
        LinearLayout head=box(page,true);
        iconButton(head,tr("Назад","Back"),R.drawable.trainer_back,INK,this::onBackPressed);
        weight(heading(head,tr("Google Диск","Google Drive"),21));
        PixelRelic.banner(this,page,PixelRelic.ARCHIVE,100);
        LinearLayout card=box(page,false);
        card.setBackground(frame(PANEL,0xff7263ae));int p=dp(14);card.setPadding(p,p,p,p);
        TextView caption=heading(card,count>0?tr("Композиции · ","Songs · ")+count:tr("Моя музыка","My music"),20);
        caption.setTextColor(MINT);
        TextView name=text(card,count>0?tr("Доступно офлайн","Available offline"):"SLOOP-Music.zip",16,GOLD,true);
        top(name,6);
        status=text(card,message,14,color,true);top(status,6);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        show(status,!message.isEmpty());
        bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        card.addView(bar,new LinearLayout.LayoutParams(-1,dp(10)));top(bar,10);
        bar.setIndeterminate(true);show(bar,job!=null);
        if(job!=null){
            Button stop=action(page,tr("Отменить","Cancel"),false,this::cancel);top(stop,12);
            stop.setTextColor(PINK);
        }else{
            if(count>0){
                Button open=action(page,tr("Открыть композиции","Open songs"),true,this::openSongs);
                leading(open,R.drawable.ic_wave,DARK,18);top(open,12);
                if(linked){
                    Button reload=action(page,tr("Обновить из файла","Reload linked file"),false,()->{
                        Uri uri=saved();if(uri!=null)download(uri,false);else pick();
                    });
                    reload.setTextColor(MINT);top(reload,6);
                }
            }
            String guide=count==0?
                tr("Выбери аккаунт Google или добавь его в Android. В меню ☰ выбери Диск с тем же аккаунтом и открой SLOOP-Music.zip.",
                   "Choose a Google account or add one in Android. In the ☰ menu choose Drive under the same account and open SLOOP-Music.zip."):
                linked?tr("Для обновления доступен только выбранный файл. Если ты выбрал копию из «Загрузок», она обновляется с телефона.",
                          "Only the selected file is linked. A copy selected from Downloads refreshes from the phone."):
                       tr("Постоянный доступ к файлу не сохранён. Для обновления выбери архив заново.",
                          "No permanent file access. Select the archive again to refresh.");
            top(text(page,guide,15,INK,false),14);
            Button google=action(page,tr("Выбрать аккаунт Google","Choose Google account"),count==0,this::account);
            top(google,12);
            Button file=action(page,tr("Выбрать ZIP","Choose ZIP"),false,this::pick);top(file,6);
            leading(file,R.drawable.ic_folder,VIOLET,18);
            top(text(page,tr("Вход выполняет Google. SLOOP не получает пароль и не запрашивает весь Диск. Если Диска нет в меню, открой приложение Google Диск или выбери скачанный ZIP.",
                "Google handles sign-in. SLOOP never receives your password or requests access to your entire Drive. If Drive is missing, open Google Drive or select a downloaded ZIP."),13,SUB,false),12);
            if(count>0 || linked){
                Button unlink=action(page,tr("Отключить каталог","Disconnect library"),false,this::confirmClear);
                top(unlink,12);unlink.setTextColor(PINK);
            }
        }
        setContentView(scroll);
    }
    private void openSongs(){
        startActivity(new Intent(this,MusicFolderActivity.class).putExtra("bundled",true)
                .putExtra("ownSlot",getIntent().getIntExtra("ownSlot",-1)));
        finish();
    }
    private void account(){
        if(job!=null)return;
        try{
            Intent choose=AccountManager.newChooseAccountIntent(null,null,new String[]{GOOGLE},
                    tr("Аккаунт для Google Диска","Account for Google Drive"),null,null,null);
            startActivityForResult(choose,ACCOUNT);
        }catch(RuntimeException unavailable){
            try{
                startActivityForResult(new Intent(Settings.ACTION_ADD_ACCOUNT)
                        .putExtra(Settings.EXTRA_ACCOUNT_TYPES,new String[]{GOOGLE}),ADD_ACCOUNT);
            }catch(RuntimeException unavailableSettings){noAccount();}
        }
    }
    private void noAccount(){
        drawPage(tr("Вход недоступен. Открой Google Диск или выбери ZIP вручную.",
                "Sign-in unavailable. Open Google Drive or select the ZIP manually."),GOLD);
    }
    private void pick(){
        if(job!=null)return;
        Intent open=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(READ|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try{startActivityForResult(open,PICK);}
        catch(RuntimeException unavailable){
            drawPage(tr("Системный выбор файлов недоступен.","The system file picker is unavailable."),PINK);
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(job!=null || isFinishing() || isDestroyed())return;
        if(request==ADD_ACCOUNT){
            if(result==RESULT_OK)pick();else noAccount();
            return;
        }
        if(request==ACCOUNT){
            if(result!=RESULT_OK)return;
            // Deliberately discard the name. Account choice is not a grant.
            if(data==null || !GOOGLE.equals(data.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE))){
                noAccount();return;
            }
            pick();return;
        }
        if(request!=PICK || result!=RESULT_OK || data==null)return;
        Uri uri=data.getData();
        if(uri==null || !"content".equals(uri.getScheme()) || DocumentsContract.isTreeUri(uri)){
            drawPage(tr("Выбери один ZIP-файл.","Select one ZIP file."),GOLD);return;
        }
        download(uri,true);
    }
    private Uri saved(){
        String id=prefs.getString("document",null);
        if(id==null)return null;
        Uri uri=Uri.parse(id);
        return "content".equals(uri.getScheme())?uri:null;
    }
    private void release(Uri uri){
        if(uri!=null)try{getContentResolver().releasePersistableUriPermission(uri,READ);}
        catch(RuntimeException revoked){/* No longer available. */}
    }
    private boolean retain(Uri uri){
        Uri old=saved();
        boolean granted=false;
        try{
            getContentResolver().takePersistableUriPermission(uri,READ);
            granted=true;
        }catch(RuntimeException transientGrant){/* Offline copy is still useful. */}
        prefs.edit().putString("document",granted?uri.toString():null).apply();
        if(!granted || !uri.equals(old))release(old);
        return granted;
    }
    private void download(Uri uri,boolean replacing){
        if(job!=null)return;
        Job task=new Job();job=task;
        drawPage(tr("Скачиваю и проверяю архив…","Downloading and checking archive…"),MINT);
        worker.execute(()->{
            String message;int color=MINT;
            try{
                ParcelFileDescriptor fd=getContentResolver().openFileDescriptor(uri,"r",task.signal);
                if(fd==null)throw new FileNotFoundException();
                try(InputStream input=new ParcelFileDescriptor.AutoCloseInputStream(fd)){
                    task.stream=input;
                    if(task.cancelled)throw new InterruptedIOException();
                    DriveCatalog.install(this,input,()->task.cancelled,n->{
                        if(n==1 || n%64==0)runOnUiThread(()->{
                            if(task==job && !task.cancelled && alive())
                                status.setText(tr("Проверено композиций · ","Songs checked · ")+n);
                        });
                    });
                }finally{task.stream=null;}
                boolean retained=!replacing || retain(uri);
                message=retained?tr("Каталог проверен и сохранён.","Library verified and saved."):
                        tr("Архив сохранён для занятий офлайн.","Archive saved for offline practice.");
            }catch(Exception failed){
                if(task.cancelled){
                    message=tr("Загрузка отменена.","Download cancelled.");color=GOLD;
                }else{
                    message=tr("Не удалось прочитать каталог. Проверь доступ к SLOOP-Music.zip и свободное место, затем выбери файл заново.",
                              "Could not read the library. Check access to SLOOP-Music.zip and free space, then select it again.");
                    color=PINK;
                }
            }
            complete(task,message,color);
        });
    }
    private boolean alive(){return !isFinishing() && !isDestroyed();}
    private void complete(Job task,String message,int color){
        runOnUiThread(()->{
            if(task!=job)return;
            job=null;
            if(alive())drawPage(message,color);
        });
    }
    private void confirmClear(){
        if(job!=null)return;
        new PixelDialog(this).setTitle(tr("Отключить каталог?","Disconnect library?"))
            .setMessage(tr("Удалится только загруженная копия в SLOOP. Файл на Диске, твои MIDI и оценки останутся.",
                "This removes the downloaded copy in SLOOP. Your Drive file, personal MIDI and scores stay intact."))
            .setNegativeButton(tr("Отмена","Cancel"),null)
            .setPositiveButton(tr("Отключить","Disconnect"),(dialog,which)->{
                if(job!=null)return;
                Job task=new Job();job=task;
                worker.execute(()->{
                    try{
                        DriveCatalog.clear(this);
                        release(saved());
                        prefs.edit().remove("document").apply();
                        complete(task,tr("Каталог отключён.","Library disconnected."),MINT);
                    }catch(IOException failed){
                        complete(task,tr("Не удалось отключить каталог.","Could not disconnect library."),PINK);
                    }
                });
            }).show();
    }
    private void cancel(){
        if(job==null)return;
        job.stop();
        status.setText(tr("Отменяю загрузку…","Cancelling…"));
    }
    @Override public void onBackPressed(){if(job!=null)cancel();else finish();}
    @Override protected void onDestroy(){
        if(job!=null)job.stop();
        worker.shutdown();
        super.onDestroy();
    }
}
